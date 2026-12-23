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
    where = quoted(f"_display_name='{IMPORT_FILE}'")
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        found = rows(content("query", "--uri", "content://media/external/file", "--projection", "_id", "--where", where))
        if found:
            media_id = re.search(r"_id=(\d+)", found[-1]).group(1)
            return "content://media/external/file/" + media_id
        shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://" + path)
        time.sleep(2)
    raise AssertionError("The pushed vCard never appeared in MediaStore")


def imported_phone_rows():
    where = quoted("data1 LIKE '20255510%'")
    return rows(content("query", "--uri", "content://com.android.contacts/data/phones",
                        "--projection", "display_name:data1", "--where", where))


def tap_dialog_button(nodes, name="button1"):
    button, = resource(nodes, name)
    bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", button.get("bounds", ""))
    left, top, right, bottom = map(int, bounds.groups())
    shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def shows_imported(nodes):
    return any(node.get("text", "").startswith("Aaa01") for node in nodes)


def import_vcard_and_find_it():
    local = os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), IMPORT_FILE)
    with open(local, "w", encoding="utf-8", newline="") as out:
        out.write(fixture_vcard())
    device_path = "/sdcard/Download/" + IMPORT_FILE
    adb("push", local, device_path)
    uri = media_uri(device_path)
    print("vCard:", uri, flush=True)
    assert not imported_phone_rows(), "Imported fixture unexpectedly exists before the import"
    start("-a", "android.intent.action.VIEW", "-d", uri, "-t", "text/x-vcard", "--grant-read-uri-permission",
          "-n", PACKAGE + "/com.shomer.contacts.activities.MainActivity")
    confirm = wait_until("vCard import confirmation", lambda ui: resource(ui, "button1") and any(
        "Add contacts from this vCard" in node.get("text", "") for node in ui))
    tap_dialog_button(confirm)
    deadline = time.monotonic() + 180
    while len(imported_phone_rows()) < IMPORT_COUNT and time.monotonic() < deadline:
        time.sleep(2)
    found = imported_phone_rows()
    assert len(found) == IMPORT_COUNT, f"Provider holds {len(found)} of {IMPORT_COUNT} imported mobile numbers"
    done = wait_until("finished import status", lambda ui: resource(ui, "button1") and not any(
        "Add contacts from this vCard" in node.get("text", "") for node in ui) and any(
        str(IMPORT_COUNT) in node.get("text", "") for node in ui), seconds=60)
    print("import status:", [node.get("text") for node in done if node.get("text")], flush=True)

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

    tap_dialog_button(done)
    wait_until("imported contacts in the Contacts list", lambda ui: shows_imported(ui) and not has_text(
        ui, "No contacts found"))
    shell("am", "force-stop", PACKAGE)
    launcher()
    wait_until("imported contacts after process restart", shows_imported)
    print(f"PASS: imported {IMPORT_COUNT} account-less contacts with the MediaTek local account row present; "
          "the Contacts list and Phone/PhoneLookup queries see them", flush=True)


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


if __name__ == "__main__":
    main()
