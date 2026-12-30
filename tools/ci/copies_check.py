"""Opens Contacts by every way in, one after the other, and looks for screens that are there twice.

copies_check.py <contacts.apk> <caller.apk> [look]. With "look" it only tells; without it a copy fails the check.
Everything goes through adb, so it runs on any build, also on the one people have now.
"""
import itertools
import os
import re
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APK, CALLER, LOOK = sys.argv[1], sys.argv[2], sys.argv[3:] == ["look"]
SHOTS = os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), "copies")
os.makedirs(SHOTS, exist_ok=True)


def sh(line, check=True):
    done = subprocess.run(("adb", "shell", line), text=True, timeout=60, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    assert not check or done.returncode == 0, f"{line}: {done.stdout}"
    return done.stdout


for apk in (APK, CALLER):
    print(subprocess.run(("adb", "install", "-r", "-g", apk), text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout)
PKG = next(p for p in ("com.shomer.contacts", "com.shomer.contacts.debug") if f"package:{p}\n" in sh("pm list packages") + "\n")
print(PKG, sh(f"dumpsys package {PKG} | grep -m1 versionName").strip())
LAUNCHER = next(line.strip() for line in sh(
    f"cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER {PKG}").splitlines()
    if line.strip().startswith(PKG + "/"))


def person(name, phone):
    """A contact in Android's own list, and its lookup address."""
    raw = "content://com.android.contacts/raw_contacts"
    if name not in sh("content query --uri content://com.android.contacts/contacts --projection display_name"):
        sh(f"content insert --uri {raw} --bind account_type:n: --bind account_name:n:")
        rows = re.findall(r"_id=(\d+)", sh(f"content query --uri {raw} --projection _id"))
        for item, value in (("name", name), ("phone_v2", phone)):
            sh(f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{max(map(int, rows))} "
               f"--bind mimetype:s:vnd.android.cursor.item/{item} --bind data1:s:{value}")
        time.sleep(2)
    row = next(line for line in sh("content query --uri content://com.android.contacts/contacts --projection _id:lookup:display_name")
               .splitlines() if name in line)
    return "content://com.android.contacts/contacts/lookup/" + re.search(r"lookup=([^,]+)", row).group(1)


ONE, TWO = person("Aaron", "2025550101"), person("Berel", "2025550102")
sh("printf 'BEGIN:VCARD\\nVERSION:2.1\\nN:Card;Test\\nTEL:2025550103\\nEND:VCARD\\n' > /sdcard/Download/one.vcf")
LAUNCH = f"-a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {LAUNCHER}"
ITEM = "vnd.android.cursor.item/contact"


def call(act, data=None, kind=None, *more):
    """From another app. A new task of that app each time, as if it were Phone once and Messages the next time."""
    return " ".join(["-f 0x18000000 -n test.caller/.Caller", f"--es pkg {PKG} --es act {act}",
                     f"--es data {data}" if data else "", f"--es type {kind}" if kind else "", *more])


WAYS = {
    "icon": f"{LAUNCH} -f 0x10200000",  # as Shomer Launcher sends it
    "open": f"{LAUNCH} -f 0x10000000 -p {PKG}",  # the Open button of Store and Settings: names the package too
    "view": call("android.provider.action.QUICK_CONTACT", ONE, ITEM),  # Phone: a person's details
    "view-other": call("android.intent.action.VIEW", TWO, ITEM),
    "add": call("android.intent.action.INSERT", None, "vnd.android.cursor.dir/contact", "--es phone 2025550199"),
    "add-to": call("android.intent.action.INSERT_OR_EDIT", None, ITEM, "--es phone 2025550199"),
    "pick": call("android.intent.action.PICK", None, "vnd.android.cursor.dir/contact", "--ez result true"),
    "card": call("android.intent.action.VIEW", "file:///sdcard/Download/one.vcf", "text/x-vcard"),
    "settings": call("android.intent.action.APPLICATION_PREFERENCES"),
}
MIXES = ["icon +DPAD_CENTER open", "icon +DPAD_CENTER icon", "icon view open add icon", "view view-other icon view", "pick icon pick open"]


def tasks():
    """The screens of Contacts, bottom to top, in every task that holds any; "caller" where another app is under them."""
    found = {}
    for line in sh("dumpsys activity activities").splitlines():
        seen = re.search(r"^\s*\* Hist\s+#\d+: ActivityRecord\{\S+ \S+ (\S+)/(\S+) t(\d+)( f\})?", line)
        if seen and not seen.group(4) and seen.group(1) in (PKG, "test.caller"):
            name = "caller" if seen.group(1) != PKG else seen.group(2).split(".")[-1]
            found.setdefault(seen.group(3), []).insert(0, name)
    return [screens for screens in found.values() if screens != ["caller"]]


def top():
    for line in sh("dumpsys activity activities").splitlines():
        if "mResumedActivity" in line:
            return re.search(r" (\S+/[^\s}]+)", line).group(1)
    return ""


def shot(name):
    with open(os.path.join(SHOTS, name + ".png"), "wb") as picture:
        picture.write(subprocess.check_output(("adb", "exec-out", "screencap", "-p"), timeout=30))


def enter(way):
    if way.startswith("+"):
        sh("input keyevent " + way[1:])
    else:
        sh("input keyevent HOME")
        time.sleep(0.6)
        out = sh("am start -W " + WAYS[way], check=False)
        assert "Error" not in out and "Exception" not in out, out
    time.sleep(1.5)


def base(name):
    return name.replace("External", "")


def fresh():
    sh(f"input keyevent HOME; am force-stop {PKG}; am force-stop test.caller")
    time.sleep(0.4)


def run(steps, picture):
    fresh()
    for step in steps:
        enter(step)
    end = tasks()
    if picture:
        shot("-".join(steps).replace("+", "key-"))
    screens = [base(s) for task in end for s in task if s != "caller"]
    in_a_task = any(len({base(s) for s in task}) < len(task) for task in end)
    path = []
    while len(path) < 8 and (now := top()).startswith(PKG + "/"):
        path.append(now.split(".")[-1])
        sh("input keyevent BACK")
        time.sleep(0.8)
    # After the last Back: the app it was opened from, or the home screen. The add form comes filled in by the other app and
    # asks before it closes; Back on that question means "stay", so there it never gets out.
    asked = path and base(path[-1]) == "EditContactActivity"
    last = [step for step in steps if not step.startswith("+")][-1]
    home = asked or ("test.caller/" in now) == (last not in ("icon", "open"))
    word = ("COPY-IN-ONE-LIST" if in_a_task else "COPY-ELSEWHERE" if len(set(screens)) < len(screens) else
            "TWO-LISTS" if len(end) > 1 else "ok" if LOOK or home else f"BACK-LED-TO {now}")
    print(f"{word}: {' > '.join(steps)} | {end} | {len(path)} Back: {' > '.join(path)}", flush=True)
    return word


orders = [[way] for way in WAYS] + [list(pair) for pair in itertools.product(WAYS, repeat=2)] + [mix.split() for mix in MIXES]
told = {}
for order in orders:
    try:
        word = run(order, len(order) != 2)
    except (subprocess.SubprocessError, AssertionError, AttributeError) as error:
        word = "FAILED"
        print(f"FAILED: {order}: {error}", flush=True)
    told[word] = told.get(word, 0) + 1
print("TOTAL", len(orders), told, flush=True)
if LOOK:
    sys.exit()


def screen():
    """What is on the screen: all texts, and those in the focused view."""
    for _ in range(8):
        try:
            sh("rm -f /data/local/tmp/copies.xml; uiautomator dump /data/local/tmp/copies.xml")
            tree = ET.fromstring(sh("cat /data/local/tmp/copies.xml"))
            break
        except (ET.ParseError, AssertionError):
            time.sleep(0.5)
    focused = [n for n in tree.iter("node") if n.get("focused") == "true"]
    return ([n.get("text") for n in tree.iter("node") if n.get("text")],
            [n.get("text") for f in focused for n in f.iter("node") if n.get("text")] if focused and focused[0].get("scrollable") != "true" else [])


def press(name):
    sh("input keyevent " + name)
    time.sleep(1)


def wait_for(what, there=True):
    for _ in range(10):
        texts = screen()[0]
        if any(what in text for text in texts) == there:
            return
        time.sleep(0.7)
    raise AssertionError(f"{what!r} {'not ' if there else 'still '}on the screen: {texts}")


def walk_to(what, *keys):
    seen = []
    for name in (*keys, None):
        seen.append(screen()[1])
        if any(what.lower() == text.lower() for text in seen[-1]):
            return
        if name:
            sh("input keyevent " + name)
            time.sleep(0.4)
    raise AssertionError(f"{what!r} never had the focus: {seen}")


def told_the_caller():
    time.sleep(1.5)
    return re.findall(r"RESULT (\S+) (\S+)", sh("logcat -d -s Caller:I"))


def only(*names):
    assert [[base(s) for s in task if s != "caller"] for task in tasks()] == [list(names)], tasks()


QUESTION = "not saved yet"
ADD_FOR_RESULT = WAYS["add"] + " --ez result true"


def write(name, way="add"):
    enter(way)
    sh("input text " + name)
    wait_for(name)


def half_written():
    write("Zelda")
    enter("icon")
    wait_for(QUESTION)
    shot("unsaved-question")
    walk_to("Go back", "DPAD_RIGHT", "DPAD_DOWN")
    press("DPAD_CENTER")
    wait_for("Zelda")
    shot("unsaved-back")
    only("EditContactActivity")
    # the same from another app, and Back is "go back" too
    enter("view")
    wait_for(QUESTION)
    press("BACK")
    wait_for("Zelda")
    only("EditContactActivity")
    # a second new contact, which another app waits for: that app gets a plain "canceled"
    sh("logcat -c")
    WAYS["add-result"] = ADD_FOR_RESULT
    enter("add-result")
    wait_for(QUESTION)
    press("DPAD_CENTER")
    wait_for("Zelda")
    only("EditContactActivity")
    enter("view")
    wait_for(QUESTION)
    walk_to("Discard edits", "DPAD_LEFT", "DPAD_UP", "DPAD_DOWN", "DPAD_RIGHT", "DPAD_DOWN")
    press("DPAD_CENTER")
    wait_for("Aaron")
    only("ViewContactActivity")
    # gone for good: not asked again
    enter("icon")
    time.sleep(1)
    wait_for(QUESTION, there=False)
    only("MainActivity")


def untouched_form():
    enter("add")
    enter("icon")
    wait_for(QUESTION, there=False)
    only("MainActivity")


def saved_for_the_caller():
    sh("logcat -c")
    WAYS["add-result"] = ADD_FOR_RESULT
    write("Yocheved", "add-result")
    walk_to("Save", *["DPAD_DOWN"] * 25)
    press("DPAD_CENTER")
    assert [r for r, _ in told_the_caller()] == ["-1"], told_the_caller()
    assert "Yocheved" in sh("content query --uri content://com.android.contacts/contacts --projection display_name")


def picked(long_press=False):
    sh("logcat -c")
    enter("pick")
    # Other tests import hundreds of contacts before this one; Aaron is not
    # necessarily among the first visible rows. Select the first actual visible
    # provider contact, then confirm that exact contact is returned to the caller.
    names = {line.split("display_name=", 1)[1] for line in
             sh("content query --uri content://com.android.contacts/contacts --projection display_name").splitlines()
             if "display_name=" in line}
    expected = None
    for _ in range(10):
        texts, _ = screen()
        expected = next((name for name in texts if name in names), None)
        if expected:
            break
        time.sleep(0.7)
    assert expected, f"No visible provider contact: {texts}"
    walk_to(expected, *["DPAD_DOWN"] * 6)
    if long_press:
        sh("input keyevent --longpress DPAD_CENTER")
    else:
        press("DPAD_CENTER")
    got = told_the_caller()
    assert len(got) == 1 and got[0][0] == "-1" and got[0][1].startswith("content://"), got
    assert top().startswith("test.caller/"), top()
    returned = sh("content query --uri " + shlex.quote(got[0][1]) + " --projection display_name")
    assert any(line.split("display_name=", 1)[1] == expected for line in returned.splitlines()
               if "display_name=" in line), (expected, returned)


def picked_long_ok():
    picked(long_press=True)
    print("PASS: held OK in the Android picker selects the exact row without main-list actions",flush=True)


def grouped_contact():
    title="ShomerQAGroup"
    groups_uri="content://com.android.contacts/groups"
    data_uri="content://com.android.contacts/data"
    sh(f"content insert --uri {groups_uri} --bind account_name:n: --bind account_type:n: --bind title:s:{title} --bind auto_add:i:0 --bind favorites:i:0")
    groups=sh(f"content query --uri {groups_uri} --projection _id:title")
    group_ids=[int(m.group(1)) for line in groups.splitlines() if title in line and (m:=re.search(r"_id=(\d+)",line))]
    assert len(group_ids)==1,groups
    group_id=group_ids[0]
    phone=sh(f"content query --uri content://com.android.contacts/data/phones --projection raw_contact_id:display_name")
    raw=next(int(m.group(1)) for line in phone.splitlines() if "display_name=Aaron" in line and (m:=re.search(r"raw_contact_id=(\d+)",line)))
    sh(f"content insert --uri {data_uri} --bind raw_contact_id:i:{raw} --bind mimetype:s:vnd.android.cursor.item/group_membership --bind data1:i:{group_id}")
    member=sh(f"content query --uri {data_uri} --projection raw_contact_id:mimetype:data1")
    assert any(f"raw_contact_id={raw}" in line and "group_membership" in line and f"data1={group_id}" in line for line in member.splitlines()),"Group provider fixture missing"
    enter("icon")
    wait_for("Contacts")
    press("DPAD_DOWN")
    press("DPAD_RIGHT")
    press("DPAD_RIGHT")
    wait_for(title)
    walk_to(f"{title} (1)", *["DPAD_DOWN"]*5)
    press("DPAD_CENTER")
    wait_for("Aaron")
    assert "GroupContactsActivity" in top(),top()
    walk_to("Aaron", *["DPAD_DOWN"]*5)
    press("DPAD_CENTER")
    wait_for("Aaron")
    assert "ViewContactActivity" in top(),top()
    press("BACK")
    wait_for("Aaron")
    assert "GroupContactsActivity" in top(),top()
    print("PASS: exact projected group opens its actual provider contact and returns to the group",flush=True)


def picker_tree():
    """Native accessibility hierarchy; retain parent relationships for physical focus."""
    for _ in range(5):
        try:
            sh("rm -f /data/local/tmp/picker-focus.xml; uiautomator dump /data/local/tmp/picker-focus.xml")
            return ET.fromstring(sh("cat /data/local/tmp/picker-focus.xml"))
        except (ET.ParseError, AssertionError):
            time.sleep(0.4)
    raise AssertionError("The add-number picker hierarchy is unreadable")


def by_resource(tree, name):
    return [node for node in tree.iter("node") if node.get("resource-id", "").endswith(":id/" + name)]


def owns_focus(tree, name):
    return any(node.get("focused") == "true" for parent in by_resource(tree, name)
               for node in parent.iter("node"))


def focused_contact_name(tree):
    for node in tree.iter("node"):
        if node.get("focused") == "true" and node.get("scrollable") != "true":
            names = by_resource(node, "item_contact_name")
            if len(names) == 1:
                return names[0].get("text", "")
    return ""


def wait_picker(what, condition, seconds=25):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        tree = picker_tree()
        if condition(tree):
            return tree
        time.sleep(0.3)
    raise AssertionError(f"{what}: top={top()}, focus="
                         + repr([(n.get("resource-id"), n.get("text")) for n in tree.iter("node")
                                 if n.get("focused") == "true"]))


def add_number_picker_navigation():
    """Real ACTION_INSERT_OR_EDIT from the separate caller, on disposable API30 only."""
    assert os.environ.get("ANDROID_SERIAL") == "emulator-5554"
    assert sh("getprop ro.kernel.qemu").strip() == "1"
    assert sh("getprop ro.build.version.sdk").strip() == "30"
    assert "240x320" in sh("wm size")
    number = "2025550199"

    def open_picker():
        enter("add-to")
        tree = wait_picker(
            "the add-number picker with an actual provider contact",
            lambda t: "InsertOrEditContactActivity" in top() and
            bool(by_resource(t, "new_contact_holder")) and bool(by_resource(t, "item_contact_name")))
        # Some Android builds initially choose the create row; establish the toolbar
        # focus with real keys, not a tap or an internal activity call.
        for _ in range(4):
            if owns_focus(tree, "insert_edit_menu"):
                break
            press("DPAD_UP")
            tree = picker_tree()
        assert owns_focus(tree, "insert_edit_menu"), "D-pad could not reach the picker toolbar"

    def move_down_to_create():
        press("DPAD_DOWN")
        wait_picker("one Down from toolbar to Create new contact",
                    lambda t: owns_focus(t, "new_contact_holder"), seconds=6)

    def move_down_to_first_existing():
        press("DPAD_DOWN")
        tree = wait_picker("one Down from Create new contact to an actual contact",
                           lambda t: bool(focused_contact_name(t)), seconds=6)
        actual = focused_contact_name(tree)
        first = by_resource(tree, "item_contact_name")[0].get("text", "")
        assert actual == first, (actual, first)
        return actual

    def check_prefill():
        tree = wait_picker("internal editor with the exact add-number prefill",
                           lambda t: "EditContactActivity" in top() and any(
                               re.sub(r"[^0-9]", "", n.get("text", "")) in (number, "1" + number)
                               for n in by_resource(t, "contact_number")))
        return tree

    open_picker()
    move_down_to_create()
    expected = move_down_to_first_existing()
    # Each direction has exactly one press; the old stuck toolbar cannot pass.
    press("DPAD_UP")
    wait_picker("one Up from first existing row to Create", lambda t: owns_focus(t, "new_contact_holder"), seconds=6)
    press("DPAD_UP")
    wait_picker("one Up from Create to toolbar", lambda t: owns_focus(t, "insert_edit_menu"), seconds=6)
    move_down_to_create()
    press("DPAD_CENTER")
    check_prefill()
    shot("add-number-picker-create-prefill")

    # Never save these forms. Re-enter through the independent caller and confirm
    # choosing the existing row likewise opens an editor and carries the number.
    fresh()
    open_picker()
    move_down_to_create()
    assert move_down_to_first_existing() == expected
    press("DPAD_CENTER")
    check_prefill()
    shot("add-number-picker-existing-prefill")
    print("PASS: real add-number picker D-pad transitions, reverse navigation and both editor prefills", flush=True)


def pick_interrupted():
    sh("logcat -c")
    enter("pick")
    # This test follows two successful picks, one with held OK. Logcat can
    # contain a late record from the preceding (force-stopped) caller.
    # Identify the newly launched caller process and prove its picker is open
    # before interruption; never discard a result from this caller.
    assert top().endswith("/com.shomer.contacts.activities.InsertOrEditContactActivity"), top()
    pid=sh("pidof test.caller").strip()
    assert re.fullmatch(r"[1-9]\d*",pid), f"Expected one fresh caller process, got {pid!r}"
    def current_results():
        return re.findall(r"RESULT (\S+) (\S+)",sh(f"logcat -d --pid={pid} -s Caller:I"))
    assert current_results()==[], ("Fresh picker returned before interruption",pid,current_results())
    enter("icon")
    only("MainActivity")
    sh("am start -W -f 0x10000000 -n test.caller/.Caller")
    time.sleep(1.5)
    assert sh("pidof test.caller").strip()==pid, "Caller process changed before its result was observed"
    got=current_results()
    assert got==[("0","null")], (pid,got,"All caller logs",told_the_caller())
    print(f"PASS: interrupted picker returned exactly one cancellation and no URI to fresh caller PID {pid}",flush=True)


failed = {word: n for word, n in told.items() if word != "ok"}
for check in (half_written, untouched_form, saved_for_the_caller, picked, picked_long_ok, pick_interrupted, add_number_picker_navigation, grouped_contact):
    fresh()
    try:
        check()
        print("ok:", check.__name__, flush=True)
    except (subprocess.SubprocessError, AssertionError, AttributeError) as error:
        failed[check.__name__] = str(error)
        shot("failed-" + check.__name__)
        print(f"FAILED: {check.__name__}: {error}\n  {tasks()}", flush=True)
assert not failed, failed
