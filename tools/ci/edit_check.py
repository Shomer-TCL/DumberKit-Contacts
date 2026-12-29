"""Changes contacts that are already on the phone, and one that is being made, and compares everything Android has about them.

edit_check.py <contacts.apk> [old]. "old" is for 0.1.4, whose form crashes on a contact without a number, email, IM or
event: there the crash itself is what must be seen.
"""
import os
import re
import shlex
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zlib

APK, OLD = sys.argv[1], sys.argv[2:] == ["old"]
RUN = "old" if OLD else "new"
SHOTS = os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), "edit")
os.makedirs(SHOTS, exist_ok=True)
RAW, DATA, ALL = ("content://com.android.contacts/" + t for t in ("raw_contacts", "data", "contacts"))
problems = []


def sh(line):
    return subprocess.run(("adb", "shell", line), text=True, timeout=90, stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout


def key(name):
    sh("input keyevent KEYCODE_" + name)
    time.sleep(0.5)


def write(text):
    sh("input text " + text)
    time.sleep(1)


def shot(name):
    with open(os.path.join(SHOTS, f"{RUN}-{name}.png"), "wb") as picture:
        picture.write(subprocess.check_output(("adb", "exec-out", "screencap", "-p"), timeout=30))


def ui():
    return [n.attrib for n in tree().iter("node")]


def by_id(nodes, name):
    return [n for n in nodes if n.get("resource-id", "").endswith(":id/" + name)]


def values(name):
    return [n["text"] for n in by_id(ui(), name)]


def until(what, condition, seconds=30):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        found = condition()
        if found:
            return found
        time.sleep(0.5)
    raise AssertionError(f"timed out: {what}; in front {front()}; on the screen: {[n['text'] for n in ui() if n.get('text')]}; crash: {crashes()[:600]}")


def tree():
    for _ in range(5):
        sh("rm -f /sdcard/w.xml; uiautomator dump /sdcard/w.xml")
        try:
            return ET.fromstring(sh("cat /sdcard/w.xml"))
        except ET.ParseError:
            time.sleep(1)
    return ET.Element("nothing")


def tap(what, find, steps=25):
    """Goes to it with the keys, down and up again, and presses OK: the phone has no touch screen to speak of."""
    seen = []
    for step in range(2 * steps):
        at = next((n for n in tree().iter("node") if n.get("focused") == "true"), None)
        if at is not None and at.get("class", "").endswith("ListView"):   # the ring is on the list, the row is the selected one
            at = next((n for n in at.iter("node") if n.get("selected") == "true"), None)
        inside = [n.attrib for n in at.iter("node")] if at is not None else []
        if find(inside):
            key("DPAD_CENTER")
            time.sleep(1)
            return
        seen.append(" ".join(n["text"] for n in inside if n.get("text")))
        # Two buttons side by side at the end: the key down stays on the first, the key to the right goes to the other.
        stuck = len(seen) > 1 and seen[-1] and seen[-1] == seen[-2] and step % 2
        key("DPAD_RIGHT" if stuck else "DPAD_DOWN" if step < steps else "DPAD_UP")
    raise AssertionError(f"the keys don't reach {what}: {seen}; in front {front()}; crash: {crashes()[:600]}")


def text(pattern):
    return lambda nodes: [n for n in nodes if re.fullmatch(pattern, n.get("text", ""))]


def front():
    return " ".join(re.findall(r"mResumedActivity: ActivityRecord\{\S+ u\d+ (\S+)", sh("dumpsys activity activities")))


def crashes():
    out = sh("logcat -b crash -d -v raw")
    return out[out.index("FATAL"):] if "FATAL" in out and PKG in out else ""


def need(good, what):
    print(("PASS: " if good else "FAIL: ") + what, flush=True)
    if not good:
        problems.append(what)
        shot(f"fail-{len(problems)}")


# ---- what Android has -----------------------------------------------------------------------------------------------

def rows(where):
    """Every row of a contact, with all its columns, but not the picture's bytes."""
    columns = ":".join(["mimetype"] + [f"data{i}" for i in range(1, 15)] + ["is_primary", "is_super_primary"])
    out = sh(f"content query --uri {DATA} --projection {columns} --where {shlex.quote(where)}")
    return sorted(re.sub(r"^Row: \d+ ", "", line) for line in out.splitlines() if line.startswith("Row"))


def sql(line):
    return sh("sqlite3 /data/data/com.android.providers.contacts/databases/contacts2.db " + shlex.quote(line)).strip()


def face():
    """A small picture: 96 by 96, red."""
    piece = lambda kind, data: struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    return (b"\x89PNG\r\n\x1a\n" + piece(b"IHDR", struct.pack(">IIBBBBB", 96, 96, 8, 2, 0, 0, 0))
            + piece(b"IDAT", zlib.compress((b"\0" + b"\xc0\x20\x20" * 96) * 96)) + piece(b"IEND", b""))


def give_picture(raw):
    """Straight into Android's own table, because adb's "content" can't hand over a picture."""
    kind = "vnd.android.cursor.item/photo"
    out = sql(f"insert or ignore into mimetypes(mimetype) values('{kind}'); insert into data(mimetype_id, raw_contact_id, is_primary, is_super_primary, data15) "
              f"values((select _id from mimetypes where mimetype='{kind}'), {raw}, 1, 1, X'{face().hex()}'); "
              f"update contacts set photo_id=(select max(_id) from data where raw_contact_id={raw}) where _id=(select contact_id from raw_contacts where _id={raw});")
    assert not out, out


def picture(raw):
    return sql(f"select hex(data15) from data where raw_contact_id={raw} and data15 is not null;")


def head(raw):
    return picture(raw) + " " + sh(f"content query --uri {RAW} --projection starred:custom_ringtone:send_to_voicemail:account_type:account_name:deleted --where _id={raw}").strip()


def insert(uri, **columns):
    binds = " ".join("--bind " + shlex.quote(f"{name}:{'i' if isinstance(value, int) else 's'}:{value}") for name, value in columns.items())
    out = sh(f"content insert --uri {uri} {binds}")
    assert "Error" not in out and "Exception" not in out, out


def last(uri):
    return max(map(int, re.findall(r"_id=(\d+)", sh(f"content query --uri {uri} --projection _id"))))


def person(given, *items, **name):
    sh(f"content insert --uri {RAW} --bind account_type:n: --bind account_name:n:")
    raw = last(RAW)
    for kind, columns in (("name", {"data2": given, **name}), *items):
        kind = kind if "/" in kind else "vnd.android.cursor.item/" + kind
        insert(DATA, raw_contact_id=raw, mimetype=kind, **columns)
    return raw


def number(value, **more):
    return "phone_v2", {"data1": value, "data2": 2, **more}


def make_contacts():
    insert("content://com.android.contacts/groups", title="Cousins")
    group = last("content://com.android.contacts/groups")
    everything = person(
        "Everett", number("+12025550131", is_primary=1, is_super_primary=1), number("2025550132", data2=3), number("2025550133", data2=0, data3="Barn"),
        ("email_v2", {"data1": "everett@example.com", "data2": 1}), ("email_v2", {"data1": "work@example.com", "data2": 0, "data3": "Shul"}),
        ("postal-address_v2", {"data4": "5 Main Street", "data7": "Lakewood", "data8": "NJ", "data9": "08701", "data10": "USA", "data2": 1}),
        ("im", {"data1": "everett.im", "data2": 3, "data5": 3}), ("contact_event", {"data1": "1980-04-05", "data2": 3}),
        ("contact_event", {"data1": "2004-06-07", "data2": 1}), ("note", {"data1": "Keep this note"}),
        ("organization", {"data1": "Example Works", "data4": "Baker", "data2": 1}), ("website", {"data1": "example.com/everett", "data2": 7}),
        ("nickname", {"data1": "Ev", "data2": 1}), ("relation", {"data1": "Sister Name", "data2": 13}),
        ("sip_address", {"data1": "everett@sip.example.com", "data2": 1}), ("group_membership", {"data1": group}),
        ("vnd.android.cursor.item/vnd.example.other", {"data1": "another app's own row"}),
        data3="Everything", data4="Dr", data5="Middle", data6="Jr")
    give_picture(everything)
    sh(f"content update --uri {RAW} --bind starred:i:1 --bind custom_ringtone:s:content://settings/system/ringtone --bind send_to_voicemail:i:1 --where _id={everything}")
    people = {
        "only a number": (person("Nora", number("2025550121")), "Nora"),
        "only an email": (person("Emma", ("email_v2", {"data1": "emma@example.com", "data2": 1})), "Emma"),
        "no number": (person("Olga", ("postal-address_v2", {"data1": "7 Oak Street", "data2": 1}), ("website", {"data1": "example.org", "data2": 7}),
                             ("note", {"data1": "No number"})), "Olga"),
        "everything": (everything, "Everett"),
    }
    time.sleep(4)
    before = rows(f"raw_contact_id={everything}")
    assert len(before) == 19 and picture(everything) == face().hex().upper(), (before, picture(everything))
    return people


# ---- the form -------------------------------------------------------------------------------------------------------

def in_form():
    return "EditContactActivity" in front()


def open_form(raw):
    """As a user: the contact's page, then Edit contact."""
    contact = re.search(r"contact_id=(\d+)", sh(f"content query --uri {RAW} --projection contact_id --where _id={raw}"))[1]
    sh(f"am force-stop {PKG}; logcat -b crash -c")
    sh(f"am start -W -f 0x10008000 -a android.intent.action.VIEW -d {ALL}/{contact} -p {PKG}")
    tap("Edit contact", lambda nodes: by_id(nodes, "dpad_row_edit"))


def on_first_name(value):
    until(f"the form with {value}", lambda: in_form() and any(value in ("", n["text"]) and n["focused"] == "true" for n in by_id(ui(), "contact_first_name")))
    time.sleep(1)


def save():
    key("MENU")
    tap("Save in the menu", text("Save"))
    until("the form to close", lambda: not in_form())
    time.sleep(2)


def add_field(title):
    key("MENU")
    tap("Add field", text("Add field"))
    tap(title, text(title))


IM = r"Instant messaging \(IM\)"


def add_im():
    """A form doesn't offer an IM address until it is turned on, by the menu, among the fields to show."""
    key("MENU")
    tap("Add field", text("Add field"))
    offered = [n["text"] for n in ui() if n.get("text")]
    need("Phone numbers" in offered and not text(IM)(ui()), f"at first Add field has no IM: {offered}")
    key("BACK")
    key("MENU")
    tap("the fields to show", text("Manage shown contact fields"))
    tap("the box for IM", text(IM))
    shot("im-turned-on")
    need(any(n["checked"] == "true" for n in text(IM)(ui())), "the box for IM is on")
    tap("OK", text("(?i)OK"))
    add_field(IM)


def change(what, raw, given):
    was, was_head = rows(f"raw_contact_id={raw}"), head(raw)
    open_form(raw)
    if OLD and what != "everything":
        crash = until(f"0.1.4 to crash on a contact with {what}", crashes)
        shot("crash-" + what.replace(" ", "-"))
        need("NullPointerException" in crash and "EditContactActivity" in crash and rows(f"raw_contact_id={raw}") == was,
             f"0.1.4 crashes when a contact with {what} is changed: " + " / ".join(crash.splitlines()[:4])[:400])
        return
    on_first_name(given)
    shot("form-" + what.replace(" ", "-"))
    key("MOVE_END")
    write("X")
    save()
    now, now_head = rows(f"raw_contact_id={raw}"), head(raw)
    name = [r for r in now if "item/name," in r]
    old_name = [r for r in was if "item/name," in r]
    need(len(name) == 1 and f"data2={given}X," in name[0] and not crashes(), f"a contact with {what}: changed and saved, no crash: {name}")
    kept = [r for r in was if r not in old_name] == [r for r in now if r not in name]
    need(kept and now_head == was_head, f"a contact with {what}: everything else is as it was, {len(was) - 1} rows")
    parts = lambda row: re.findall(r"data[3-9]=([^,]*)", row)
    need(parts(name[0]) == parts(old_name[0]), f"a contact with {what}: the other parts of the name too: {parts(name[0])}")
    if not kept or now_head != was_head:
        print("\n".join(["before:", was_head, *was, "after:", now_head, *now]), flush=True)


def fill(raw, given, what, steps, kind, value):
    """The rows that were not there before: written in, saved, and nothing else changed."""
    was = rows(f"raw_contact_id={raw}")
    open_form(raw)
    on_first_name(given)
    steps()
    write(value)
    shot("filled-" + kind)
    save()
    now = rows(f"raw_contact_id={raw}")
    new = [r for r in now if r not in was]
    if kind == "phone_v2":
        new = [re.sub(r"[ ()-]", "", r) for r in new]
    need(not [r for r in was if r not in now] and len(new) == 1 and kind in new[0] and f"data1={value}," in new[0] and not crashes(),
         f"{what}: {new}; lost: {[r for r in was if r not in now]}")


def to_number():
    for _ in range(12):
        key("DPAD_DOWN")
        if any(n["focused"] == "true" for n in by_id(ui(), "contact_number")):
            return
    raise AssertionError(f"the keys reach no number field: {[n['text'] for n in ui()]}")


def still(why, given, phone=None):
    try:
        until("the form", in_form, 15)
        time.sleep(3)
        seen = values("contact_first_name"), values("contact_number")
        good = seen[0] == [given] and (phone is None or any(phone == re.sub(r"\D", "", shown) for shown in seen[1]))
    except AssertionError as error:
        seen, good = str(error)[:300], False
    if OLD:
        print(f"SEEN: 0.1.4, {why}: {'kept' if good else 'LOST'}: {seen}", flush=True)
        shot("typing-" + re.sub(r"\W+", "-", why))
    else:
        need(good, f"{why}: what was typed is still there: {seen}")


def ime_shown():
    # Android 11 InputMethodManagerService's actual on-screen-input visibility.
    # mShowRequested/mInputMethodWindow existence alone are not proof of a visible IME.
    values = re.findall(r"\bmInputShown=(true|false)\b", sh("dumpsys input_method"))
    assert values and len(set(values)) == 1, ("ambiguous IME visibility", values)
    return values[0] == "true"


def interruptions(given, phone):
    if not OLD:
        # Emulator input text can leave a visible software keyboard on the
        # number field even after disabling IMEs. Isolate the actual editor
        # Back test from that system UI, without retrying an editor Back.
        editor = front()
        assert in_form() and editor.startswith(PKG + "/"), editor
        draft = values("contact_first_name"), values("contact_number")
        assert draft[0] == [given] and (phone is None or any(
            phone == re.sub(r"\D", "", shown) for shown in draft[1])), draft
        visible = ime_shown()
        print("Editor Back fixture: IME visibly shown before Back:", visible, flush=True)
        if visible:
            key("BACK")
            until("verified visible IME dismissed", lambda: not ime_shown(), 10)
            assert front() == editor and in_form(), front()
            assert not text("(?i)Discard edits")(ui()), "IME dismissal unexpectedly opened a discard prompt"
            assert (values("contact_first_name"), values("contact_number")) == draft, "draft changed on IME dismissal"
            print("Editor Back fixture: visible IME dismissed; exact same editor and draft", flush=True)
        assert not ime_shown(), "Editor Back requires the software keyboard already hidden"
    key("BACK")
    until("the question about saving", lambda: text("(?i)Discard edits")(ui()))
    shot("typing-back")
    key("BACK")
    still("Back, then back to the form", given, phone)
    sh("am start -W -a android.settings.SETTINGS")
    time.sleep(2)
    key("BACK")
    still("another app in front for a moment", given, phone)
    key("SLEEP")
    time.sleep(2)
    key("WAKEUP")
    sh("wm dismiss-keyguard")
    still("the phone closed and opened", given, phone)
    # What a car does when its screen starts and stops.
    for night in ("yes", "no"):
        sh(f"cmd uimode night {night}")
        still(f"night colors {night}", given, phone)
        if not values("contact_first_name") == [given]:
            return False
    return True


def a_new_contact():
    sh(f"am force-stop {PKG}; logcat -b crash -c")
    sh(f"am start -W -f 0x10008000 -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact -p {PKG}")
    on_first_name("")
    write("Nathan")
    to_number()
    write("2025550141")
    shot("typing-new")
    if interruptions("Nathan", "2025550141") or not OLD:
        save()
        saved = sh(f"content query --uri {DATA} --projection mimetype:data1 --where \"display_name='Nathan'\"")
        need("data1=Nathan" in saved and "2025550141" in re.sub(r"\D", "", saved) and not crashes(), f"a new contact is saved: {saved.splitlines()}")
    sh("cmd uimode night no")


def a_new_contact_with_im():
    """The same steps to a first IM in 0.1.4, in a new contact, as its form crashes on one that is there."""
    sh(f"am force-stop {PKG}; logcat -b crash -c")
    sh(f"am start -W -f 0x10008000 -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact -p {PKG}")
    on_first_name("")
    write("Ira")
    add_im()
    write("ira.im")
    shot("filled-im")
    save()
    saved = sh(f"content query --uri {DATA} --projection mimetype:data1 --where \"display_name='Ira'\"")
    need("item/im, data1=ira.im" in saved and not crashes(), f"a new contact with an IM is saved: {saved.splitlines()}")


def an_old_contact_being_changed(raw, given):
    open_form(raw)
    on_first_name(given)
    key("MOVE_END")
    write("Typed")
    interruptions(given + "Typed", None)
    if not OLD:
        save()
        need(any(f"data2={given}Typed," in r for r in rows(f"raw_contact_id={raw}")), "and it is saved")
    sh("cmd uimode night no")


def each(what, action, *args):
    """Every part says its own result."""
    try:
        action(*args)
    except Exception as error:
        need(False, f"{what}: {type(error).__name__}: {error}"[:1500])


for _ in range(6):   # just after the start the emulator's adb may drop the connection once
    subprocess.run(("adb", "root"), timeout=60)
    time.sleep(4)
    subprocess.run(("adb", "wait-for-device"), check=True, timeout=60)
    if subprocess.run(("adb", "shell", "id -u"), text=True, stdout=subprocess.PIPE, timeout=60).stdout.strip() == "0":
        break
assert sh("id -u").strip() == "0", "adb is not root"
sh("pm uninstall com.shomer.contacts; settings put secure show_ime_with_hard_keyboard 0")
for ime in sh("ime list -s").split():
    sh("ime disable " + ime)
print(subprocess.run(("adb", "install", "-r", "-g", APK), text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout)
installed = sh("pm list packages").split()
PKG = next(p for p in ("com.shomer.contacts", "com.shomer.contacts.debug") if f"package:{p}" in installed)
print(RUN, PKG, sh(f"dumpsys package {PKG} | grep -m1 versionName").strip(), flush=True)
sh(f"content delete --uri '{RAW}?caller_is_syncadapter=true'")
people = make_contacts()
for what, (raw, given) in people.items():
    each(what, change, what, raw, given)
each("typing in a new contact", a_new_contact)
each("typing in a contact that is there", an_old_contact_being_changed, people["everything"][0], "EverettX")
if OLD:
    each("a first IM in a new contact", a_new_contact_with_im)
else:
    raw = people["no number"][0]
    each("a first number", fill, raw, "OlgaX", "a contact without a number gets one", to_number, "phone_v2", "2025550151")
    each("a first email", fill, raw, "OlgaX", "and an email", lambda: add_field("Emails"), "email_v2", "olga@example.com")
    each("a first IM", fill, raw, "OlgaX", "and an IM address", add_im, "im", "olga.im")
print(f"{RUN}: {len(problems)} problem(s)")
for problem in problems:
    print(" -", problem)
sys.exit(1 if problems else 0)
