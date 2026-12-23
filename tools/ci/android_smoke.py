"""Black-box Android 11 smoke on the ephemeral CI device, not a handset."""
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.shomer.contacts.debug"
DUMP_PATH = "/data/local/tmp/shomer-e2e.xml"
assert os.environ.get("ANDROID_SERIAL") == "emulator-5554"


def adb(*args):
    return subprocess.check_output(("adb", *args), text=True, timeout=25).strip()


def shell(*args):
    return adb("shell", *args)


def start(*args):
    output = shell("am", "start", "-W", *args)
    assert "Status: ok" in output and "Error:" not in output, output


def key(name):
    shell("input", "keyevent", "KEYCODE_" + name)


def snapshot():
    shell("rm", "-f", DUMP_PATH)
    shell("uiautomator", "dump", DUMP_PATH)
    return [
        node.attrib for node in ET.fromstring(adb("exec-out", "cat", DUMP_PATH)).iter("node")
        if node.get("package") == PACKAGE
    ]


def resource(nodes, name):
    return [node for node in nodes if node.get("resource-id", "").endswith(":id/" + name)]


def wait_until(what, condition, seconds=30):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        try:
            nodes = snapshot()
        except (ET.ParseError, subprocess.SubprocessError):
            time.sleep(0.4)
            continue
        if condition(nodes):
            return nodes
        time.sleep(0.4)
    try:
        print("resumed:", [line.strip() for line in shell("dumpsys", "activity", "activities").splitlines()
                           if "ResumedActivity" in line][:2])
        shell("rm", "-f", DUMP_PATH)
        print(shell("uiautomator", "dump", DUMP_PATH))
        for node in ET.fromstring(adb("exec-out", "cat", DUMP_PATH)).iter("node"):
            if node.get("text") or node.get("resource-id"):
                print("screen:", node.get("package", ""), node.get("resource-id", "").rsplit("/", 1)[-1],
                      node.get("class", "").rsplit(".", 1)[-1], repr(node.get("text", "")[:60]))
    except Exception as error:
        print("screen not readable:", error)
    raise AssertionError(f"Timed out waiting for {what}")


def launcher():
    # The launcher entries are activity-aliases without CATEGORY_DEFAULT, so an implicit
    # "am start -p" cannot resolve them; ask the package manager for the component instead.
    found = shell("cmd", "package", "resolve-activity", "--brief",
                  "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", PACKAGE)
    components = [line.strip() for line in found.splitlines() if line.strip().startswith(PACKAGE + "/")]
    assert components, "No launcher activity for " + PACKAGE + ":\n" + found
    start("-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-n", components[-1])


def hide_soft_keyboard():
    # TCL flip phones type on a hardware keypad and have no on-screen keyboard. The emulator's
    # soft keyboard takes most of a small screen and pushes the lower fields out of the dump.
    shell("settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
    for ime in shell("ime", "list", "-s").split():
        shell("ime", "disable", ime)
    print("enabled input methods after disable:", shell("ime", "list", "-s") or "none", flush=True)


def assert_installed():
    assert shell("pm", "path", PACKAGE).startswith("package:"), f"Missing APK: {PACKAGE}"


NAME = "ShomerCIFixture"
PHONE = "2025550107"


def has_text(nodes, expected):
    return any(node.get("text", "").strip() == expected for node in nodes)


# The TCL Flip 2's MediaTek contacts provider keeps a settings row for its own local account and
# stores account-less raw contacts (every vCard import) under it. Fossify Commons then drops the
# account-less "Phone storage" source, which hid every imported contact. Recreate that row here.
MTK_LOCAL = ("Phone", "Local Phone Account")
IMPORT_COUNT = 60
IMPORT_FILE = "shomer-ci-import.vcf"


def content(*args):
    return shell("content", *args)


def rows(output):
    return [line for line in output.splitlines() if line.startswith("Row: ")]


def quoted(text):
    assert '"' not in text
    return '"' + text + '"'


def add_mediatek_local_account_row():
    name, kind = MTK_LOCAL
    where = quoted(f"account_name='{name}' AND account_type='{kind}'")
    if not rows(content("query", "--uri", "content://com.android.contacts/settings", "--where", where)):
        content("insert", "--uri", "content://com.android.contacts/settings",
                "--bind", "account_name:s:" + name, "--bind", "account_type:s:" + quoted(kind),
                "--bind", "ungrouped_visible:i:1", "--bind", "should_sync:i:1")
    found = rows(content("query", "--uri", "content://com.android.contacts/settings", "--where", where))
    assert found, "Could not add the MediaTek local account settings row"
    print("settings row:", found[0], flush=True)


def fixture_numbers(i):
    numbers = [("CELL", f"20255510{i:02d}"), ("HOME", f"20255520{i:02d}")]
    if i % 3 == 0:
        numbers.append(("WORK", f"20255530{i:02d}"))
    return numbers


def fixture_vcard():
    cards = []
    for i in range(1, IMPORT_COUNT + 1):
        lines = ["BEGIN:VCARD", "VERSION:3.0", f"N:Imported;Aaa{i:02d};;;", f"FN:Aaa{i:02d} Imported"]
        lines += [f"TEL;TYPE={kind}:{number}" for kind, number in fixture_numbers(i)]
        if i % 10 == 0:
            lines.append(f"EMAIL;TYPE=INTERNET:aaa{i:02d}@example.com")
        lines.append("END:VCARD")
        cards.append("\r\n".join(lines))
    return "\r\n".join(cards) + "\r\n"


def media_uri(path):
    where = quoted(f"_display_name='{os.path.basename(path)}'")
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        found = rows(content("query", "--uri", "content://media/external/file", "--projection", "_id", "--where", where))
        if found:
            media_id = re.search(r"_id=(\d+)", found[-1]).group(1)
            return "content://media/external/file/" + media_id
        shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://" + path)
        time.sleep(2)
    raise AssertionError("The pushed vCard never appeared in MediaStore")


def imported_count(prefix):
    return len(rows(content("query", "--uri", "content://com.android.contacts/raw_contacts", "--projection", "_id",
                            "--where", quoted(f"deleted=0 AND display_name LIKE '{prefix}%'"))))


def press_dialog_button(what, name="button1"):
    # The app ignores touch unless the owner turns it on, so press buttons the way the phone does: D-pad and OK.
    def focused(ui):
        return any(node.get("focused") == "true" for node in resource(ui, name))

    for move in (None, "DPAD_RIGHT", "DPAD_RIGHT", "DPAD_DOWN", "DPAD_DOWN", "DPAD_LEFT", "DPAD_LEFT", "DPAD_UP"):
        if move:
            key(move)
            time.sleep(0.5)
        try:
            ready = focused(snapshot())
        except (ET.ParseError, subprocess.SubprocessError):
            ready = False
        if ready:
            key("DPAD_CENTER")
            return
    wait_until(f"{what}: D-pad focus on {name}", focused, seconds=2)
    key("DPAD_CENTER")


def shows_imported(nodes):
    return any(node.get("text", "").startswith("Aaa01") for node in nodes)


def import_vcard(file_name, vcard, prefix, count, seconds):
    """Import through the app's own dialogs and require that every card was added."""
    local = os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), file_name)
    with open(local, "w", encoding="utf-8", newline="") as out:
        out.write(vcard)
    device_path = "/sdcard/Download/" + file_name
    adb("push", local, device_path)
    uri = media_uri(device_path)
    print("vCard:", uri, flush=True)
    assert imported_count(prefix) == 0, "Imported fixture unexpectedly exists before the import"
    start("-a", "android.intent.action.VIEW", "-d", uri, "-t", "text/x-vcard", "--grant-read-uri-permission",
          "-n", PACKAGE + "/com.shomer.contacts.activities.MainActivity")
    wait_until("vCard import confirmation", lambda ui: resource(ui, "button1") and any(
        "Add contacts from this vCard" in node.get("text", "") for node in ui))
    press_dialog_button("import confirmation")

    wanted = f"Import finished. {count} added, 0 failed, 0 uncertain, 0 already present."
    shown = None
    began = time.monotonic()
    while time.monotonic() - began < seconds:
        try:
            texts = [node.get("text") for node in snapshot() if node.get("text")]
        except (ET.ParseError, subprocess.SubprocessError):
            texts = shown
        if texts != shown:
            shown = texts
            print(f"import screen after {time.monotonic() - began:.0f}s:", [text[:160] for text in texts[:12]], flush=True)
        if any(wanted in text for text in shown or ()):
            break
        time.sleep(1)
    else:
        raise AssertionError(f"Import did not report {wanted!r}; the provider holds {imported_count(prefix)} of {count}")
    assert imported_count(prefix) == count, f"Provider holds {imported_count(prefix)} of {count} imported contacts"


def import_vcard_and_find_it():
    import_vcard(IMPORT_FILE, fixture_vcard(), "Aaa", IMPORT_COUNT, 180)

    # Stored the way the handset stores them: no account, which MediaTek maps to its local account.
    accounts = rows(content("query", "--uri", "content://com.android.contacts/raw_contacts",
                            "--projection", "account_name:account_type",
                            "--where", quoted("deleted=0 AND display_name LIKE 'Aaa%'")))
    assert len(accounts) == IMPORT_COUNT, accounts[:3]
    assert all("account_name=NULL" in row and "account_type=NULL" in row for row in accounts), accounts[:3]

    # What the Phone app reads: every number through ContactsContract Phone and PhoneLookup.
    phones = rows(content("query", "--uri", "content://com.android.contacts/data/phones",
                          "--projection", "display_name:data1",
                          "--where", quoted("display_name LIKE 'Aaa% Imported'")))
    expected = sum(len(fixture_numbers(i)) for i in range(1, IMPORT_COUNT + 1))
    assert len(phones) == expected, f"Phone query found {len(phones)} of {expected} numbers"
    emails = rows(content("query", "--uri", "content://com.android.contacts/data/emails",
                          "--projection", "display_name:data1", "--where", quoted("data1 LIKE 'aaa%@example.com'")))
    assert len(emails) == IMPORT_COUNT // 10, emails
    for i in (1, 30, IMPORT_COUNT):
        for _, number in fixture_numbers(i):
            hit = rows(content("query", "--uri", "content://com.android.contacts/phone_lookup/" + number,
                               "--projection", "display_name"))
            assert hit and f"Aaa{i:02d} Imported" in hit[0], (number, hit)

    press_dialog_button("import status")
    wait_until("imported contacts in the Contacts list", lambda ui: shows_imported(ui) and not has_text(
        ui, "No contacts found"))
    shell("am", "force-stop", PACKAGE)
    launcher()
    wait_until("imported contacts after process restart", shows_imported)
    # The app itself must hold the numbers, not only the names: find one card by its second number.
    wanted = fixture_numbers(36)[1][1]
    for typed in range(1, len(wanted) + 1):
        key(wanted[typed - 1])
        wait_until(f"{wanted[:typed]} in the search field", lambda ui: any(
            node.get("text") == wanted[:typed] for node in resource(ui, "main_search_input")))
    wait_until("the one imported contact with the typed number", lambda ui: {
        match.group() for node in resource(ui, "item_contact_name")
        if (match := re.match(r"Aa[ab]\d+", node.get("text", "")))} == {"Aaa36"})
    print("PASS: the Contacts list finds an imported contact by its number", flush=True)
    shell("am", "force-stop", PACKAGE)
    print(f"PASS: imported {IMPORT_COUNT} account-less contacts with the MediaTek local account row present; "
          "the Contacts list and Phone/PhoneLookup queries see them", flush=True)


# A real phone book: a few hundred cards, mixed number formats, Hebrew and Yiddish names, and old vCard 2.1 cards.
LARGE_COUNT = 300
LARGE_FILE = "shomer-ci-large.vcf"
SURNAMES = ("Klein", "כהן", "Weiss-Gross", "פרידמאן", "O'Neil", "ראָזענבערג")


def large_card(i):
    given, surname = f"Aab{i:03d}", SURNAMES[i % len(SURNAMES)]
    number = (f"202556{i:04d}", f"+1 (202) 556-{i:04d}", f"202-556-{i:04d}", f"+1202556{i:04d}")[i % 4]
    if i % 5 == 0:
        def qp(text):
            return "".join(f"={byte:02X}" for byte in text.encode("utf-8"))
        text = ";CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:"
        lines = ["BEGIN:VCARD", "VERSION:2.1", f"N{text}{qp(surname)};{qp(given)};;;",
                 f"FN{text}{qp(given + ' ' + surname)}", f"TEL;CELL:{number}"]
    else:
        lines = ["BEGIN:VCARD", "VERSION:3.0", f"N:{surname};{given};;;", f"FN:{given} {surname}",
                 f"TEL;TYPE=CELL:{number}"]
    return "\r\n".join(lines + ["END:VCARD"]) + "\r\n"


def import_large_vcard_and_scroll_it():
    import_vcard(LARGE_FILE, "".join(large_card(i) for i in range(1, LARGE_COUNT + 1)), "Aab", LARGE_COUNT, 420)
    for i in range(1, 21):
        hit = rows(content("query", "--uri", f"content://com.android.contacts/phone_lookup/202556{i:04d}",
                           "--projection", "display_name"))
        name = f"Aab{i:03d} {SURNAMES[i % len(SURNAMES)]}"
        assert hit and name in hit[0], (name, hit)
    press_dialog_button("large import status")
    shell("am", "force-stop", PACKAGE)
    launcher()
    wait_until("the list before scrolling", shows_imported)

    # Walk the whole list with the D-pad: every imported contact must appear as a row.
    # The names before them (the first import) come first, so stop only when the screen no longer moves.
    missing = {f"Aab{i:03d}" for i in range(1, LARGE_COUNT + 1)}
    last, still, step = None, 0, 0
    while missing and still < 8 and step < 450:
        step += 1
        shell("input", "keyevent", *["KEYCODE_DPAD_DOWN"] * 5)  # fewer than a screenful of rows
        time.sleep(0.2)
        try:
            texts = [node.get("text") for node in snapshot() if node.get("text")]
        except (ET.ParseError, subprocess.SubprocessError):
            continue
        still = still + 1 if texts == last else 0
        last = texts
        missing -= {match.group() for text in texts if (match := re.match(r"Aab\d{3}", text))}
        if step % 20 == 1:
            print(f"scroll step {step}: {LARGE_COUNT - len(missing)} of {LARGE_COUNT} seen; on screen:", texts[:8], flush=True)
    assert not missing, (f"{len(missing)} of {LARGE_COUNT} imported contacts never appeared after {step} steps: "
                         f"{sorted(missing)[:10]}; on screen: {last}")
    print(f"PASS: imported {LARGE_COUNT} more contacts and saw every one of them in the Contacts list", flush=True)


def main():
    assert_installed()
    hide_soft_keyboard()
    add_mediatek_local_account_row()
    launcher()
    before = wait_until("Contacts list", lambda ui: resource(ui, "main_title"))
    assert not has_text(before, NAME), "Synthetic contact unexpectedly exists before the test"
    start("-a", "android.intent.action.INSERT", "-t", "vnd.android.cursor.dir/contact",
          "-n", PACKAGE + "/com.shomer.contacts.activities.ExternalEditContactActivity",
          "--es", "name", NAME, "--es", "phone", PHONE)
    wait_until("synthetic name in the edit form", lambda ui: any(
        row.get("text") == NAME for row in resource(ui, "contact_first_name")
    ))
    key("MENU")
    def save_item(ui):
        return [row for row in resource(ui, "title") if row.get("text") == "Save"]

    menu = wait_until("edit popup's Save action", save_item)
    item, = save_item(menu)
    bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", item.get("bounds", ""))
    assert bounds, "Save action is not visible"
    left, top, right, bottom = map(int, bounds.groups())
    assert left < right and top < bottom
    x, y = (left + right) // 2, (top + bottom) // 2
    shell("input", "tap", str(x), str(y))
    try:
        wait_until("the edit popup to close after tapping Save", lambda ui: not save_item(ui), seconds=6)
    except AssertionError:
        # The flip phone is driven by its keypad; when the tap leaves the popup open,
        # move the highlight onto Save with the D-pad and press OK.
        def save_highlighted(ui):
            for node in ui:
                if node.get("focused") == "true" or node.get("selected") == "true":
                    m = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
                    if m:
                        l, t, r, b = map(int, m.groups())
                        # The row around Save, not the whole list (which also holds focus).
                        if l <= x <= r and t <= y <= b and b - t <= 3 * (bottom - top):
                            return True
            return False
        for _ in range(8):
            key("DPAD_DOWN")
            time.sleep(0.5)
            if save_highlighted(snapshot()):
                break
        else:
            raise AssertionError("D-pad never highlighted Save in the edit popup")
        key("DPAD_CENTER")
    wait_until("synthetic contact in list after Save", lambda ui: has_text(ui, NAME))
    shell("am", "force-stop", PACKAGE)
    launcher()
    wait_until("persisted synthetic contact after process restart", lambda ui: has_text(ui, NAME))
    print("PASS: installed Contacts, saved a synthetic contact, restarted the app and found the saved row", flush=True)
    import_vcard_and_find_it()
    import_large_vcard_and_scroll_it()


if __name__ == "__main__":
    main()
