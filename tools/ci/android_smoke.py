"""Black-box Android 11 smoke on the ephemeral CI device, not a handset."""
import json
import os
import re
import subprocess
import time
import traceback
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


def raw_snapshot():
    shell("rm", "-f", DUMP_PATH)
    shell("uiautomator", "dump", DUMP_PATH)
    return [node.attrib for node in ET.fromstring(adb("exec-out", "cat", DUMP_PATH)).iter("node")]


def snapshot():
    return [node for node in raw_snapshot() if node.get("package") == PACKAGE]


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
    """Ask for this one file by name: the scan broadcast waits in line behind the scan of the whole storage,
    which on the emulator can stay unfinished from the start of the phone to the end of the test."""
    where = quoted(f"_display_name='{os.path.basename(path)}'")
    real = path.replace("/sdcard/", "/storage/emulated/0/")
    answers = []
    for attempt in range(20):
        found = rows(content("query", "--uri", "content://media/external/file", "--projection", "_id", "--where", where))
        if found:
            media_id = re.search(r"_id=(\d+)", found[-1]).group(1)
            return "content://media/external/file/" + media_id
        # A scan that hangs must not hang the test, so each one gets ten seconds; then the row is added by hand.
        if attempt < 3:
            ask = ("call", "--uri", "content://media", "--method", "scan_file", "--arg", real)
        else:
            ask = ("insert", "--uri", "content://media/external/file", "--bind", "_data:s:" + real,
                   "--bind", "mime_type:s:text/x-vcard")
        answers.append(shell("timeout", "10", "content", *ask, "2>&1", "||", "true").strip()[-300:])
        time.sleep(1)
    raise AssertionError(f"The pushed vCard never appeared in MediaStore: {answers}")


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


def show_notification(title):
    """Pictures of the notification and what the keys do in stock Android's shade. This reports and never fails: the
    TCL has a shade of its own, which the emulator can't show. That the app said the right words is asserted apart."""
    def in_shade():
        for _ in range(4):
            try:
                shell("rm", "-f", DUMP_PATH)
                shell("uiautomator", "dump", DUMP_PATH)
                nodes = [n.attrib for n in ET.fromstring(adb("exec-out", "cat", DUMP_PATH)).iter("node")]
                break
            except (ET.ParseError, subprocess.SubprocessError):
                time.sleep(0.5)
        else:
            return "the screen could not be read"
        front = sorted({n.get("package") for n in nodes})
        words = [(n.get("text"), n.get("bounds")) for n in nodes
                 if n.get("text") and n.get("package") == "com.android.systemui"]
        focus = [(n.get("package"), n.get("resource-id"), n.get("bounds")) for n in nodes if n.get("focused") == "true"]
        return f"front {front} focus {focus} title there {any(title in w for w, _ in words)} words {words}"

    try:
        shell("cmd", "statusbar", "expand-notifications")
        time.sleep(2)
        for step in range(9):
            print("shade at 240x320 after", step, "presses of Down:", in_shade(), flush=True)
            if step in (0, 1, 2, 4, 8):
                screenshot(f"shade-{step}")
            key("DPAD_DOWN")
            time.sleep(0.7)
        # As wide as the phone but taller, so that the words the app gives are seen as they are drawn.
        shell("cmd", "statusbar", "collapse")
        shell("wm", "size", "240x640")
        time.sleep(3)
        shell("cmd", "statusbar", "expand-notifications")
        time.sleep(2)
        print("shade at 240x640:", in_shade(), flush=True)
        screenshot("shade-tall")
    except Exception as error:
        print("REPORT ONLY: the shade could not be looked at:", type(error).__name__, error, flush=True)
    finally:
        shell("cmd", "statusbar", "collapse")
        shell("wm", "size", "240x320")
        time.sleep(3)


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
    confirm_import_and_wait(prefix, count, seconds)


def confirm_import_and_wait(prefix, count, seconds):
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
    # Import preserves the old viewport. Toolbar Up deliberately does nothing,
    # so use the existing keypad Back jump-to-first only if first row is absent.
    imported_ui = wait_until("imported contacts in the Contacts list", lambda ui: (
        has_text(ui, "Contacts") and any(
            re.fullmatch(r"Aaa\d{2} Imported", n.get("text", "")) for n in resource(ui, "item_contact_name"))
        and not has_text(ui, "No contacts found")))
    try:
        if not shows_imported(imported_ui):
            key("BACK")
            wait_until("physical Back jumps to exact Aaa01 without leaving list",
                       lambda ui: has_text(ui, "Contacts") and focused_contact_row(ui) == "Aaa01 Imported")
        else:
            # If the first row is already visible, reach it using real D-pad
            # focus movement (Down from toolbar, Up from a later list row).
            for _ in range(IMPORT_COUNT + 3):
                focused = focused_contact_row(steady_snapshot())
                if focused == "Aaa01 Imported":
                    break
                key("DPAD_UP" if focused else "DPAD_DOWN")
            else:
                raise AssertionError("Exact visible Aaa01 never got D-pad focus")
        key("DPAD_DOWN")
        wait_until("Down advances to exact second imported contact",
                   lambda ui: focused_contact_row(ui) == "Aaa02 Imported")
        key("DPAD_UP")
        wait_until("Up returns to exact first imported contact",
                   lambda ui: focused_contact_row(ui) == "Aaa01 Imported")
    except Exception:
        print("Import keypad failure focus and viewport:", [(n.get("resource-id"), n.get("text"), n.get("bounds"))
              for n in steady_snapshot() if n.get("focused") == "true" or n.get("text")], flush=True)
        print("Privacy-safe list focus diagnostics:", shell("logcat","-d","-s","ContactListTiming:D")[-3000:], flush=True)
        screenshot("import-keypad-failure")
        raise
    shell("am", "force-stop", PACKAGE)
    shell("logcat", "-c")
    launcher()
    list_ui=wait_until("imported contacts after process restart", shows_imported)
    tab_labels=[n.get("text") for n in resource(list_ui,"tab_item_label")]
    assert {"Contacts","Favorites","Groups"}.issubset(set(tab_labels)), tab_labels
    assert has_text(list_ui,"Menu") and has_text(list_ui,"Back"), "Shomer soft keys missing"
    deadline=time.monotonic()+20
    while time.monotonic()<deadline:
        if "search_index_prewarmed=true" in shell("logcat","-d","-s","ContactListTiming:D"):
            break
        time.sleep(.2)
    else:
        raise AssertionError("Complete contact search index was not warmed after first rows")
    # The app itself must hold the numbers, not only the names: find one card by its second number.
    wanted = fixture_numbers(36)[1][1]
    for typed in range(1, len(wanted) + 1):
        key(wanted[typed - 1])
        wait_until(f"{wanted[:typed]} in the search field", lambda ui: any(
            node.get("text") == wanted[:typed] for node in resource(ui, "main_search_input")))
    wait_until("the one imported contact with the typed number", lambda ui: {
        match.group() for node in resource(ui, "item_contact_name")
        if (match := re.match(r"Aa[ab]\d+", node.get("text", "")))} == {"Aaa36"})
    assert "search_index_warm=true" in shell("logcat","-d","-s","ContactListTiming:D")
    print("PASS: the Contacts list finds an imported contact by its number using its pre-warmed complete search index", flush=True)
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

    # Three or four readable names can fit on a 240×320 screen; a five-key
    # batch can move past an intermediate name between UI dumps. Observe at
    # most two physical row steps at a time, without using provider/search
    # results as evidence that a contact was actually reachable in the list.
    missing = {f"Aab{i:03d}" for i in range(1, LARGE_COUNT + 1)}
    step = 0
    last = None
    for direction in ("DPAD_DOWN", "DPAD_UP"):
        # A bounded reverse traversal is only needed if some names weren't
        # observed on descent. It must remain on the exact same real list.
        still = 0
        previous = None
        for _ in range(750):
            if not missing or still >= 8:
                break
            step += 1
            shell("input", "keyevent", *["KEYCODE_" + direction] * 2)
            time.sleep(0.2)
            try:
                nodes = snapshot()
                texts = [n.get("text") for n in nodes if n.get("text")]
            except (ET.ParseError, subprocess.SubprocessError):
                continue
            still = still + 1 if texts == previous else 0
            previous = last = texts
            missing -= {match.group() for n in resource(nodes, "item_contact_name")
                        if (match := re.match(r"Aab\d{3}", n.get("text", "")))}
            if step % 20 == 1:
                print(f"scroll {direction} step {step}: {LARGE_COUNT - len(missing)} of {LARGE_COUNT} seen; on screen:",
                      texts[:8], flush=True)
        if not missing:
            break
        print(f"{direction} traversal reached its bound; still missing: {sorted(missing)}", flush=True)
    if missing:
        print("Large-list failure focus and viewport:", [(n.get("resource-id"), n.get("text"), n.get("bounds"))
              for n in steady_snapshot() if n.get("focused") == "true" or n.get("text")], flush=True)
        screenshot("large-list-traversal-failure")
        raise AssertionError(f"{len(missing)} of {LARGE_COUNT} imported contacts never appeared after {step} steps: "
                             f"{sorted(missing)}; on screen: {last}")
    print(f"PASS: imported {LARGE_COUNT} more contacts and saw every one of them in the Contacts list", flush=True)
    # Independent far jump after complete list loading and physical traversal.
    # This is not the import dialog restoration path exercised by core-backup.
    wait_until("long-list actual focused nonfirst row", lambda ui: bool(
        focused_contact_row(ui) and focused_contact_row(ui) != "Aaa01 Imported"))
    key("BACK")
    wait_until("one Back from long-list far row jumps to exact first", lambda ui:
               focused_contact_row(ui) == "Aaa01 Imported")
    key("DPAD_DOWN")
    wait_until("long-list ordinary adjacent Down", lambda ui:
               focused_contact_row(ui) == "Aaa02 Imported")
    key("DPAD_UP")
    wait_until("long-list ordinary adjacent Up", lambda ui:
               focused_contact_row(ui) == "Aaa01 Imported")
    # Traversal intentionally takes several minutes and leaves the viewport at
    # Aab300. Establish a fresh cold process + top-of-list snapshot before
    # testing the distinct same-process warm path within its two-minute TTL.
    shell("am", "force-stop", PACKAGE)
    launcher()
    wait_until("fresh cold list after complete 300-row traversal", shows_imported)
    # Warm reopen must create a new MainActivity in the same process; HOME
    # alone can legitimately resume the exact old Activity without any read.
    # Actual Back from the first focused row exits the list, not the process.
    walk_to("Aaa01 Imported")
    shell("logcat", "-c")
    original_pid = shell("pidof", PACKAGE)
    assert original_pid, "Contacts not running"
    key("BACK")
    wait_until("first-row Back leaves the Contacts list", lambda ui: not resource(ui, "main_title"))
    assert shell("pidof", PACKAGE) == original_pid, "Back unexpectedly killed the warm process"
    launcher()
    wait_until("warm visit uses actual imported contact rows", shows_imported)
    assert shell("pidof", PACKAGE) == original_pid, "warm fixture unexpectedly lost its process"
    log = shell("logcat", "-d", "-s", "ContactListTiming:D")
    assert "warm=true" in log and "first_rows_ms=" in log, log[-1500:]
    # Mutation from a second app/provider while Contacts is backgrounded
    # must discard the warm snapshot. Separate exact Android provider proof,
    # observer/fresh-read proof, and actual focused row visibility.
    print("PASS: same-PID warm list reopen used the retained snapshot", flush=True)
    def verify_inserted_number(name, number):
        hit=rows(content("query","--uri","content://com.android.contacts/phone_lookup/"+number,
                         "--projection","display_name"))
        assert hit and ("display_name="+name) in hit[0], (name,hit)

    def await_fresh_preview(what):
        deadline=time.monotonic()+30
        observed=""
        while time.monotonic()<deadline:
            observed=shell("logcat","-d","-s","ContactListTiming:D")
            if "provider_invalidated=true" in observed and re.search(r"preview_ms=\d+ ready=true",observed):
                print(what, ": observer and fresh preview verified", flush=True)
                return
            time.sleep(.5)
        raise AssertionError(f"{what}: observer/fresh preview missing: {observed[-2500:]}")

    def fresh_visible(ui):
        return any(n.get("text") == "Aaa00Fresh" for n in resource(ui, "item_contact_name"))
    try:
        shell("logcat","-c")
        key("HOME")
        adb("root")
        adb("wait-for-device")
        add_contact("Aaa00Fresh", "2025590999")
        verify_inserted_number("Aaa00Fresh","2025590999")
        launcher()
        assert shell("pidof", PACKAGE)==original_pid,"background mutation test lost its warm process"
        await_fresh_preview("background provider insert")
        nodes=wait_until("retained viewport after fresh provider preview",lambda ui:fresh_visible(ui) or shows_imported(ui))
        # A fresh row may sort immediately above the intentionally retained
        # Aaa01 viewport. Use the real Back jump, never a forced reload.
        if not fresh_visible(nodes):
            key("BACK")
            wait_until("Back reveals exact newly inserted first row after refresh",
                       lambda ui: focused_contact_row(ui)=="Aaa00Fresh")
        else:
            for _ in range(6):
                focused=focused_contact_row(steady_snapshot())
                if focused=="Aaa00Fresh":
                    break
                key("DPAD_UP" if focused else "DPAD_DOWN")
            else:
                raise AssertionError("Exact newly inserted row visible but never obtained D-pad focus")
        wait_until("provider mutation visible and focused after warm reopen",
                   lambda ui:fresh_visible(ui) and focused_contact_row(ui)=="Aaa00Fresh")

        # SAME foreground Activity; leave unchanged exact row focused while
        # a second committed provider insert replaces its snapshot. No scroll,
        # restart, or refocusing is allowed before long-OK activation.
        shell("logcat","-c")
        add_contact("Aaa00Next","2025590998")
        verify_inserted_number("Aaa00Next","2025590998")
        await_fresh_preview("foreground provider insert")
        wait_until("second mutation published beside the unchanged focused row",lambda ui:any(
            n.get("text")=="Aaa00Next" for n in resource(ui,"item_contact_name")))
        wait_until("unchanged exact row retains focus after refresh",
                   lambda ui:focused_contact_row(ui)=="Aaa00Fresh")
        shell("input","keyevent","--longpress","KEYCODE_DPAD_CENTER")
        wait_until("unchanged refreshed row opens its actual action menu",lambda ui:(
            has_text(ui,"Edit contact") and has_text(ui,"Share")))
        key("BACK")
    except Exception:
        print("Provider mutation failure focus and viewport:",[(n.get("resource-id"),n.get("text"),n.get("bounds"))
              for n in steady_snapshot() if n.get("focused")=="true" or n.get("text")],flush=True)
        print("Privacy-safe provider and focus diagnostics:",shell("logcat","-d","-s","ContactListTiming:D")[-4000:],flush=True)
        screenshot("provider-mutation-failure")
        raise
    # Return to ordinary shell before subsequent URI-grant fixtures.
    adb("unroot")
    time.sleep(3)
    adb("wait-for-device")
    print("PASS: warm process reuse and provider invalidation of the retained list",flush=True)

    verify_denied_read_contacts("Aaa00Fresh","Aaa00Next")


CONTACT_GROUP_PERMISSIONS=(
    "android.permission.READ_CONTACTS",
    "android.permission.WRITE_CONTACTS",
    "android.permission.GET_ACCOUNTS",
)


def runtime_permissions_granted(permissions):
    # Actual Android 11 per-user runtime grants from the package manager.
    report=shell("dumpsys","package",PACKAGE)
    result={}
    for permission in permissions:
        matches=re.findall(r"^\s*"+re.escape(permission)+r":\s+granted=(true|false)\b",report,re.M)
        assert len(matches)==1,("Permission grant state missing/ambiguous",permission,matches)
        result[permission]=matches[0]=="true"
    return result


def read_contacts_granted():
    return runtime_permissions_granted(CONTACT_GROUP_PERMISSIONS[:1])[CONTACT_GROUP_PERMISSIONS[0]]


def contact_grant_evidence(stage):
    grants=runtime_permissions_granted(CONTACT_GROUP_PERMISSIONS)
    print("Android CONTACTS grant evidence",stage,":"," ".join(
        p.rsplit(".",1)[-1]+"="+str(grants[p]).lower() for p in CONTACT_GROUP_PERMISSIONS),flush=True)
    return grants


def denied_read_evidence(stage):
    grants=contact_grant_evidence(stage)
    if grants[CONTACT_GROUP_PERMISSIONS[0]]:
        raise AssertionError("ANDROID READ_CONTACTS REGRANTED: genuine denial setup not achieved at "+stage)
    return grants


def denied_ui_observation(stage):
    # Verify READ on both sides of the actual observed UI. A controller
    # implicit grant must be classified separately from a real privacy leak.
    before=denied_read_evidence("before "+stage)
    observed=raw_snapshot()
    after=denied_read_evidence("after "+stage)
    app_nodes=[n for n in observed if n.get("package")==PACKAGE]
    old_rows=resource(app_nodes,"item_contact_name")
    if old_rows:
        raise AssertionError(("PRIVACY REGRESSION: READ_CONTACTS false before and after UI, but rows visible",
                              [(n.get("text"),n.get("bounds")) for n in old_rows]))
    assert not any(before.values()) and not any(after.values()),(
        "Android CONTACTS group was not fully denied during UI observation",before,after)
    return observed,app_nodes


def verify_denied_read_contacts(expected_name,*other_names):
    # Android 11 PermissionController maps READ, WRITE and GET_ACCOUNTS to
    # the same CONTACTS group; its grant request auto-grants a requested
    # permission if a sibling is granted. Deny all three as a real user
    # denying the Contacts group would, then check actual grant state on
    # either side of the UI observation. Never infer denial from pm exit alone.
    initial=contact_grant_evidence("initial granted warm list")
    assert initial[CONTACT_GROUP_PERMISSIONS[0]],"READ_CONTACTS was not granted in warm fixture"
    old_pid=shell("pidof",PACKAGE)
    assert old_pid,"No warmed Contacts process"
    expected_names=(expected_name,)+other_names
    wait_until("granted warm list before revoke",lambda ui:all(has_text(ui,name) for name in expected_names))
    try:
        for permission in CONTACT_GROUP_PERMISSIONS:
            if initial[permission]:
                shell("pm","revoke","--user","0",PACKAGE,permission)
                print("PASS: real Android revoke",permission.rsplit(".",1)[-1],flush=True)
        before_launch=denied_read_evidence("all three immediately before launch")
        assert not any(before_launch.values()),("CONTACTS group not fully revoked",before_launch)
        for _ in range(20):
            if shell("pidof",PACKAGE,"||","true")!=old_pid:
                break
            time.sleep(.25)
        else:
            raise AssertionError("Android did not end the old granted process on permission revoke")
        launcher()
        post_launch=denied_read_evidence("immediately after actual app launch")
        # If a sibling was unexpectedly granted but READ is still false,
        # inspect the real UI under the checked READ state so a leak is not
        # mistaken for a setup error.
        print("App launch CONTACTS group fully denied:",not any(post_launch.values()),flush=True)
        deadline=time.monotonic()+40
        denied_prompt=False
        observed=[]
        observation=0
        while time.monotonic()<deadline:
            observation+=1
            try:
                observed,app_nodes=denied_ui_observation("observation "+str(observation))
            except (ET.ParseError,subprocess.SubprocessError):
                time.sleep(.4)
                continue
            if has_text(app_nodes,"No contacts found"):
                break
            controller=[n for n in observed if n.get("package","").endswith(".permissioncontroller")]
            if controller:
                message=" ".join(n.get("text","") for n in controller).lower()
                deny=[n for n in controller if n.get("resource-id","").endswith((":id/permission_deny_button",":id/permission_deny_and_dont_ask_again_button"))
                      and n.get("enabled")=="true" and n.get("clickable")=="true"]
                if deny:
                    assert "access your contacts" in message,("unexpected permission prompt",message)
                    assert not denied_prompt,"Android unexpectedly requested permission again"
                    assert len(deny)==1,deny
                    l,t,r,b=box(deny[0])
                    assert r>l and b>t,deny[0]
                    # Actual system permission controller, not a fabricated
                    # app-side flag. Deny exactly this verified Contacts prompt.
                    shell("input","tap",str((l+r)//2),str((t+b)//2))
                    denied_prompt=True
                    print("PASS: declined actual Android Contacts permission dialog",flush=True)
            time.sleep(.4)
        else:
            raise AssertionError(f"Denied Contacts did not reach an actual empty resting list: {observed}")
        _,nodes=denied_ui_observation("final denied resting list")
        assert has_text(nodes,"No contacts found"),nodes
        print("PASS: denied READ_CONTACTS never resurrects prior system phonebook rows",flush=True)
        # Let a subsequent real visit reflect the restored grant; do not force
        # a process restart or clear any cache/app data.
        key("HOME")
    finally:
        # Restore the exact original states even after a failed observation.
        current=contact_grant_evidence("before exact grant restoration")
        for permission in CONTACT_GROUP_PERMISSIONS:
            if initial[permission]!=current[permission]:
                shell("pm","grant" if initial[permission] else "revoke","--user","0",PACKAGE,permission)
        assert contact_grant_evidence("restored original grant states")==initial,(
            "CONTACTS group original grant restoration failed",initial)
    launcher()
    wait_until("original granted provider rows still available after regrant",
               lambda ui:all(has_text(ui,name) for name in expected_names))
    assert contact_grant_evidence("after original rows restored")==initial
    print("PASS: original provider rows restored after genuine Android regrant",flush=True)


def set_fixture_adb_mode(uid,command):
    # Device-only synthetic fixture. Android emulator adbd may briefly close
    # its transport while changing UID; require the actual UID and bound retries.
    for _ in range(6):
        try:
            if shell("id","-u")==str(uid):
                return
        except subprocess.SubprocessError:
            pass
        try:
            adb(command)
        except subprocess.SubprocessError as error:
            print("adb mode transition; waiting for emulator:",error,flush=True)
        time.sleep(3)
        try:
            adb("wait-for-device")
        except subprocess.SubprocessError:
            pass
    assert shell("id","-u")==str(uid),f"emulator adb did not reach UID {uid}"


def seed_privacy_contacts():
    # adb shell assembles arguments into a shell command. Use no-space names
    # and explicit StructuredName DATA2 plus number data; identify each exact
    # newly inserted raw row, never guess by maximum ID.
    raw_uri="content://com.android.contacts/raw_contacts"
    data_uri="content://com.android.contacts/data"
    def raw_ids():
        found=rows(content("query","--uri",raw_uri,"--projection","_id","--where","deleted=0"))
        return {int(re.search(r"\b_id=(\d+)",row).group(1)) for row in found}
    def checked_insert(uri,*binds):
        output=content("insert","--uri",uri,*binds)
        assert not re.search(r"\b(?:Error|Exception|Usage)\b",output,re.I),output
    baseline=raw_ids()
    raw_contact_ids=set()
    aggregate_ids=set()
    fixtures=(("Aaa01Privacy","2025590901"),("Aaa02Privacy","2025590902"))
    for name,number in fixtures:
        assert re.fullmatch(r"[A-Za-z0-9]+",name) and re.fullmatch(r"[0-9]+",number)
        before=raw_ids()
        checked_insert(raw_uri,"--bind","starred:i:0")
        after=raw_ids()
        fresh=after-before
        assert before<=after and len(fresh)==1,(before,after)
        raw=fresh.pop()
        assert raw not in raw_contact_ids
        raw_contact_ids.add(raw)
        checked_insert(data_uri,"--bind","raw_contact_id:i:"+str(raw),"--bind","mimetype:s:vnd.android.cursor.item/name",
                       "--bind","data1:s:"+name,"--bind","data2:s:"+name)
        checked_insert(data_uri,"--bind","raw_contact_id:i:"+str(raw),"--bind","mimetype:s:vnd.android.cursor.item/phone_v2",
                       "--bind","data1:s:"+number,"--bind","data2:i:2")
        exact=rows(content("query","--uri",data_uri,"--projection","raw_contact_id:mimetype:data1:data2",
                           "--where","raw_contact_id="+str(raw)))
        assert len(exact)==2,exact
        assert sum("mimetype=vnd.android.cursor.item/name" in row and "data1="+name in row and "data2="+name in row for row in exact)==1,exact
        assert sum("mimetype=vnd.android.cursor.item/phone_v2" in row and "data1="+number in row for row in exact)==1,exact
        # Wait for Android contact aggregation; require the actual PhoneLookup
        # result to contain precisely one distinct aggregate with exact name
        # and number, and never have another synthetic number share that ID.
        deadline=time.monotonic()+15
        hit=[]
        while time.monotonic()<deadline:
            hit=rows(content("query","--uri","content://com.android.contacts/phone_lookup/"+number,
                             "--projection","_id:display_name:number"))
            if hit and all(re.search(r"\bdisplay_name="+re.escape(name)+r"(?:,|$)",row) and
                           re.search(r"\bnumber="+re.escape(number)+r"(?:,|$)",row) for row in hit):
                ids={int(re.search(r"\b_id=(\d+)",row).group(1)) for row in hit}
                if len(ids)==1:
                    aggregate=ids.pop()
                    assert aggregate not in aggregate_ids,hit
                    aggregate_ids.add(aggregate)
                    break
            time.sleep(.3)
        else:
            raise AssertionError(f"synthetic provider name/number not verified: {name}, {hit}")
    assert len(raw_contact_ids)==len(aggregate_ids)==2
    assert raw_ids()==baseline|raw_contact_ids,(baseline,raw_contact_ids,raw_ids())
    print("PASS: exactly two distinct newly inserted raw contacts, exact name/number rows and distinct PhoneLookup aggregates",flush=True)


def privacy_only_fixture():
    # This exact retained-APK scenario needs warmed system rows, not another
    # full 300-row traversal. The previous full run's substantive traversal,
    # far jump, mutation and unchanged-row activation results are verified
    # independently before this specialized fixture is admitted.
    assert_installed()
    hide_soft_keyboard()
    shell("wm","size","240x320")
    shell("wm","density","120")
    set_fixture_adb_mode(0,"root")
    add_mediatek_local_account_row()
    seed_privacy_contacts()
    set_fixture_adb_mode(2000,"unroot")
    assert read_contacts_granted()
    launcher()
    wait_until("actual granted synthetic contacts",lambda ui:has_text(ui,"Aaa01Privacy") and has_text(ui,"Aaa02Privacy"))
    walk_to("Aaa01Privacy")
    pid=shell("pidof",PACKAGE)
    assert pid
    shell("logcat","-c")
    key("BACK")
    wait_until("fresh visit Back leaves Contacts list",lambda ui:not resource(ui,"main_title"))
    assert shell("pidof",PACKAGE)==pid,"Back killed the warm process"
    launcher()
    wait_until("same-PID warm synthetic list",lambda ui:has_text(ui,"Aaa01Privacy") and has_text(ui,"Aaa02Privacy"))
    assert shell("pidof",PACKAGE)==pid
    log=shell("logcat","-d","-s","ContactListTiming:D")
    assert "warm=true" in log and "first_rows_ms=" in log,log[-2000:]
    print("PASS: synthetic same-PID warm list populated before permission revoke",flush=True)
    verify_denied_read_contacts("Aaa01Privacy","Aaa02Privacy")



# Automatic backup: everything on the phone unless the owner unticked it.
OLD_TICKS = "approved_backup_accounts_v2"  # what 0.1.2 and older saved: only the accounts ticked back then
PREFS = "shared_prefs/Prefs.xml"
SHOTS = os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), "backup-screens")


def screenshot(name):
    os.makedirs(SHOTS, exist_ok=True)
    with open(os.path.join(SHOTS, name + ".png"), "wb") as out:
        subprocess.run(("adb", "exec-out", "screencap", "-p"), stdout=out, check=True, timeout=25)


def phone_total():
    return len(rows(content("query", "--uri", "content://com.android.contacts/raw_contacts", "--projection", "_id",
                            "--where", quoted("deleted=0"))))


def number_total():
    return len(rows(content("query", "--uri", "content://com.android.contacts/data/phones", "--projection", "_id")))


def box(node):
    return tuple(map(int, re.findall(r"-?\d+", node["bounds"])))


def focused_contact_row(ui):
    # Focus may be on the row container or a child. Match the visible
    # contact frame, never the whole list or a guessed ordinal.
    def contains(a, b):
        l, t, r, btm = box(a)
        x, y, z, w = box(b)
        return l <= x and t <= y and r >= z and btm >= w
    for frame in resource(ui, "item_contact_frame"):
        if any(n.get("focused") == "true" and contains(frame, n) for n in ui):
            return next((n.get("text") for n in resource(ui, "item_contact_name")
                         if contains(frame, n)), None)
    return None


def move_to(what, wanted, limit=40):
    """Walk down with the D-pad until the focused view satisfies wanted(focused, all nodes)."""
    for _ in range(limit):
        try:
            nodes = snapshot()
        except (ET.ParseError, subprocess.SubprocessError):
            time.sleep(0.4)
            continue
        if any(wanted(node, nodes) for node in nodes if node.get("focused") == "true"):
            return nodes
        key("DPAD_DOWN")
        time.sleep(0.3)
    wait_until("D-pad focus on " + what, lambda ui: False, seconds=1)


def ticks(nodes):
    return {node.get("text"): node.get("checked") == "true" for node in resource(nodes, "filter_contact_source_checkbox")}


def focus_mark(nodes):
    return [(node.get("resource-id", ""), node.get("bounds"), tuple(ticks(nodes))) for node in nodes
            if node.get("focused") == "true"]


def steady_snapshot():
    for _ in range(5):
        try:
            return snapshot()
        except (ET.ParseError, subprocess.SubprocessError):
            time.sleep(0.5)
    return snapshot()


def to_dialog_top():
    """Up from the buttons, where the dialog starts, through the list to the first field."""
    last, same = None, 0
    for _ in range(40):
        nodes = steady_snapshot()
        mark = focus_mark(nodes)
        same = same + 1 if mark == last else 0
        if same == 2:
            return
        last = mark
        key("DPAD_UP")
        time.sleep(0.3)


def walk_dialog(shot):
    """Every row the keys reach, from the top of the dialog down to its buttons."""
    to_dialog_top()
    reached, seen = [], {}
    for step in range(25):
        nodes = steady_snapshot()
        seen.update(ticks(nodes))
        on = [node for node in nodes if node.get("focused") == "true"]
        names = [node.get("resource-id", "").rsplit("/", 1)[-1] for node in on]
        print(shot, "step", step, "focus", names, "rows on screen", ticks(nodes), flush=True)
        screenshot("%s-%02d" % (shot, step))
        if names and names[0].startswith("button"):
            break
        reached += [text for text in ticks(nodes) if any(account_row(text)(node, nodes) for node in on)]
        key("DPAD_DOWN")
        time.sleep(0.3)
    return list(dict.fromkeys(reached)), seen


def account_row(start_of_text):
    def wanted(focused, nodes):
        left, top, right, bottom = box(focused)
        if focused.get("resource-id", "").rsplit("/", 1)[-1] != "filter_contact_source_holder":
            return False
        return any(node.get("text", "").startswith(start_of_text) and top <= box(node)[1] and box(node)[3] <= bottom
                   for node in resource(nodes, "filter_contact_source_checkbox"))
    return wanted


def with_id(name):
    return lambda focused, nodes: focused.get("resource-id", "").endswith(":id/" + name)


def confirm_backup_dialog():
    for _ in range(30):
        nodes = snapshot()
        focused = {node.get("resource-id", "").rsplit("/", 1)[-1] for node in nodes if node.get("focused") == "true"}
        if "button1" in focused:
            key("DPAD_CENTER")
            wait_until("the backup dialog to close", lambda ui: not resource(ui, "backup_contacts_folder"))
            return
        key("DPAD_RIGHT" if focused & {"button2", "button3"} else "DPAD_DOWN")
        time.sleep(0.3)
    wait_until("D-pad focus on the backup dialog's OK", lambda ui: False, seconds=1)


def open_app_settings():
    shell("am", "force-stop", PACKAGE)
    start("-n", PACKAGE + "/com.shomer.contacts.activities.SettingsActivity")
    wait_until("the app's settings", lambda ui: any(node.get("focused") == "true" for node in ui) or ui)


def backup_sets():
    return set(shell("find", "/sdcard/", "-name", quoted("*.contacts-set.json")).split())


def wait_for_backup(before, what, seconds=120):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        made = backup_sets() - before
        if made:
            marker, = made
            names = [part["file"] for part in json.loads(shell("cat", quoted(marker)))["parts"]]
            folder = os.path.dirname(marker)
            text = "".join(adb("exec-out", "cat", folder + "/" + name) + "\r\n" for name in names)
            print(what + ":", folder, names, text.count("BEGIN:VCARD"), "contacts", flush=True)
            return text
        time.sleep(2)
    raise AssertionError(f"No backup file appeared: {what}")


def next_automatic_backup():
    """The app's own catch-up of a missed backup: Force stop, last backup long ago, then opened."""
    before = backup_sets()
    shell("am", "force-stop", PACKAGE)
    write_prefs(re.sub(r'\s*<long name="last_auto_backup_time"[^>]*/>', "", read_prefs()))
    launcher()
    text = wait_for_backup(before, "missed backup made on opening")
    wait_pref("last_auto_backup_time")
    return text


def wait_pref(wanted, seconds=20):
    deadline = time.monotonic() + seconds
    while wanted not in read_prefs():
        assert time.monotonic() < deadline, f"{wanted} not in the app's settings:\n{read_prefs()}"
        time.sleep(1)


def backup_alarm():
    """The daily alarm as Android holds it, not what the app thinks."""
    lines = shell("dumpsys", "alarm").splitlines()
    return [" ".join(line.split()) + " | " + " ".join(lines[i + 1].split()) for i, line in enumerate(lines[:-1])
            if "Alarm{" in line and PACKAGE in line and "AutomaticBackupReceiver" in lines[i + 1]]


def kept_intents():
    return [line.strip() for line in shell("dumpsys", "activity", "intents").splitlines()
            if "PendingIntentRecord" in line and PACKAGE in line and "broadcastIntent" in line]


def evidence(picture="failed"):
    """Everything needed to tell why, in one run."""
    def lines(what, output, keep=lambda line: True, limit=120):
        found = [line.rstrip() for line in output.splitlines() if keep(line)]
        print(f"--- {what} ({len(found)} lines)", *found[-limit:], sep="\n", flush=True)

    for what, collect in {
        "clock": lambda: lines("clock", shell("date")),
        "log": lambda: lines("log", adb("logcat", "-d", "-v", "time"), lambda line: any(word in line for word in (
            "ContactsBackup", "WM-", "AndroidRuntime", PACKAGE)), 200),
        "alarm": lambda: lines("alarm", shell("dumpsys", "alarm"), lambda line: PACKAGE in line),
        "kept intents": lambda: print("--- kept intents", kept_intents(), flush=True),
        "jobs": lambda: lines("jobs", shell("dumpsys", "jobscheduler", PACKAGE), limit=150),
        "settings": lambda: lines("settings", read_prefs()),
        "files": lambda: lines("files", shell("ls", "-lR", "/sdcard/Download"), limit=40),
        "screen": lambda: lines("screen", "\n".join(str({k: node.get(k) for k in (
            "resource-id", "text", "focused", "checked", "bounds")}) for node in snapshot())),
        "picture": lambda: screenshot(picture),
    }.items():
        try:
            collect()
        except Exception as error:
            print("---", what, "not readable:", type(error).__name__, error, flush=True)


def daily_alarm_makes_a_backup():
    """The real thing: the app is closed, the clock reaches six in the morning, nobody opens anything."""
    before = backup_sets()
    key("HOME")
    time.sleep(2)
    shell("am", "kill", PACKAGE)
    time.sleep(2)
    print("running before six:", subprocess.run(("adb", "shell", "pidof", PACKAGE), text=True, capture_output=True,
                                                timeout=25).stdout.strip() or "no", flush=True)
    shell("settings", "put", "global", "auto_time", "0")
    now = int(shell("date", "+%s"))
    today = shell("date", "+%H%M")
    day = shell("date", "-d", "@" + str(now if today < "0555" else now + 86400), "+%m%d")
    year = shell("date", "-d", "@" + str(now if today < "0555" else now + 86400), "+%Y")
    shell("date", f"{day}0559{year}.30")
    print("clock set to", shell("date"), "alarm", backup_alarm(), flush=True)
    text = wait_for_backup(before, "daily backup by the alarm", 240)
    print("made by", shell("date"), "next alarm", backup_alarm(), flush=True)
    assert backup_alarm(), "The next day's alarm was not set"
    return text


def read_prefs():
    return adb("exec-out", "run-as", PACKAGE, "cat", PREFS)


def write_prefs(xml):
    subprocess.run(("adb", "shell", f"run-as {PACKAGE} sh -c 'cat > {PREFS}'"), input=xml, text=True, check=True, timeout=25)
    assert read_prefs().strip() == xml.strip()


def add_contact(name, number, *account):
    uri = "content://com.android.contacts/raw_contacts"
    content("insert", "--uri", uri, *(account or ("--bind", "starred:i:0")))
    found = rows(content("query", "--uri", uri, "--projection", "_id"))
    raw = str(max(int(re.search(r"_id=(\d+)", row).group(1)) for row in found))
    for kind, value in (("name", name), ("phone_v2", number)):
        content("insert", "--uri", "content://com.android.contacts/data", "--bind", "raw_contact_id:i:" + raw,
                "--bind", "mimetype:s:vnd.android.cursor.item/" + kind, "--bind", "data1:s:" + value)


def a_failed_backup_is_told(total):
    # A backup that can't be written is told on the screen, and the next good one takes the message away.
    good_prefs = read_prefs()
    shell("am", "force-stop", PACKAGE)
    bad, changed = re.subn(r'(<string name="auto_backup_folder">)[^<]*', r"\1/system/no-such-place", read_prefs())
    assert changed == 1, good_prefs
    folder = re.search(r'<string name="auto_backup_folder">([^<]*)', good_prefs).group(1)
    write_prefs(re.sub(r'\s*<long name="last_auto_backup_time"[^>]*/>', "", bad))
    launcher()
    wait_pref('name="automatic_backup_problem" value="true"', 60)
    records = shell("dumpsys", "notification", "--noredact").split("mArchive")[0].split("NotificationRecord(")
    told = [record for record in records if PACKAGE in record.splitlines()[0] and "id=433" in record.splitlines()[0]]
    assert len(told) == 1, "The failed backup was not told"
    print("told:", [line.strip() for line in told[0].splitlines() if "android.title" in line or "android.text" in line
                    or "android.bigText" in line], flush=True)
    assert re.search(r"android\.title=.*Contacts backup failed", told[0]), told[0][:1500]
    assert re.search(r"android\.text=.*Your contacts were not saved", told[0]), told[0][:1500]
    show_notification("Contacts backup failed")
    open_app_settings()
    move_to("the failed backup row", with_id("settings_manage_automatic_backups_holder"), 60)
    screenshot("failed-row")
    assert any("last backup failed" in node.get("text", "") for node in snapshot())
    shell("am", "force-stop", PACKAGE)
    write_prefs(read_prefs().replace("/system/no-such-place", folder))
    assert next_automatic_backup().count("BEGIN:VCARD") == total
    wait_pref('name="automatic_backup_problem" value="false"')
    active = [line for line in shell("dumpsys", "notification", "--noredact").split("mArchive")[0].splitlines()
              if "NotificationRecord(" in line and PACKAGE in line and "id=433" in line]
    assert not active, active
    open_app_settings()
    move_to("the last backup row", with_id("settings_manage_automatic_backups_holder"), 60)
    screenshot("last-saved-row")
    assert any("last saved" in node.get("text", "") for node in snapshot())
    print("PASS: a failed backup is told by a notification and in Settings, and both clear after a good one", flush=True)


def empty_the_phone_book():
    shell("am", "force-stop", PACKAGE)
    content("delete", "--uri", quoted("content://com.android.contacts/raw_contacts?caller_is_syncadapter=true"),
            "--where", quoted("_id>0"))
    assert phone_total() == 0, phone_total()


def restore_the_backup(everything, count):
    """Restore the full backup onto an emptied phone book, twice: the way an owner does it, and opened from another app."""
    numbers = number_total()
    # Android passes on no right to read a file when root starts the app, so go back to the ordinary shell user.
    adb("unroot")
    time.sleep(3)
    adb("wait-for-device")
    assert shell("id", "-u") == "2000", shell("id")

    run_each(lambda: restore_from_settings(count, numbers), lambda: restore_from_another_app(everything, count, numbers))


def run_each(*parts):
    """Every part runs whatever the ones before it did, so that one run shows all of them; any fault still fails."""
    faults = []
    for part in parts:
        try:
            part()
        except Exception as error:
            traceback.print_exc()
            evidence("failed-" + time.strftime("%H%M%S"))
            faults.append(f"{type(error).__name__}: {error}")
    assert not faults, f"{len(faults)} of {len(parts)} parts failed:\n" + "\n".join(faults)


def restore_from_settings(count, numbers):
    empty_the_phone_book()
    if not choose_backup_in_settings(count):
        return
    confirm_import_and_wait("", count, 240)
    assert number_total() == numbers, (number_total(), numbers)
    screenshot("restored-from-settings")
    press_dialog_button("restore status")
    print(f"PASS: Contacts settings, Import contacts restored the backup file: {count} contacts, {numbers} numbers", flush=True)


def restore_from_another_app(everything, count, numbers):
    empty_the_phone_book()
    key("HOME")  # whatever the first way left in front, Android's file chooser included
    shell("wm", "size", "reset")
    shell("wm", "density", "reset")
    import_vcard("shomer-ci-restore.vcf", everything, "", count, 240)
    assert number_total() == numbers, (number_total(), numbers)
    press_dialog_button("restore status")
    shell("am", "force-stop", PACKAGE)
    print(f"PASS: the automatic backup restored all {count} contacts and {numbers} numbers", flush=True)


def choose_backup_in_settings(count):
    """Pick the app's own backup file with the keys. The file chooser is Android's: if the keys can't be driven through
    it here, that is reported and False comes back; everything on our side of it must work."""
    name = None
    for path in sorted(shell("find", "/sdcard/Download/", "-name", quoted("Contacts_*.vcf")).split(), reverse=True):
        if shell("grep", "-c", "BEGIN:VCARD", path, "||", "true") == str(count):
            name = os.path.basename(path)
            media_uri(path)
            break
    assert name, "No backup file with all contacts on the phone"
    open_app_settings()
    move_to("Import contacts", with_id("contacts_import_holder"), 80)
    key("DPAD_CENTER")
    ui = wait_until("the import choices", lambda ui: has_text(ui, "One vCard file") or resource(ui, "button3"))
    if not has_text(ui, "One vCard file"):  # the last import's result comes first
        press_dialog_button("import another", "button3")
        wait_until("the import choices", lambda ui: has_text(ui, "One vCard file"))
    screenshot("import-choices")
    walk_to("One vCard file")
    key("DPAD_CENTER")
    time.sleep(4)
    screenshot("file-chooser")
    try:
        walk_to(name)
    except AssertionError as error:
        screenshot("file-chooser-stuck")
        print("REPORT ONLY: Android's file chooser could not be walked with the keys here:", error, flush=True)
        return False
    screenshot("file-chosen")
    key("DPAD_CENTER")
    return True


def walk_to(text):
    """Down until the row with this text has the focus, whichever app draws it."""
    seen, tree = [], ET.Element("nothing")
    for step in range(40):
        try:
            shell("rm", "-f", DUMP_PATH)
            shell("uiautomator", "dump", DUMP_PATH)
            tree = ET.fromstring(adb("exec-out", "cat", DUMP_PATH))
        except (ET.ParseError, subprocess.SubprocessError):
            time.sleep(0.5)
            continue
        for node in tree.iter("node"):
            if node.get("focused") == "true":
                left, top, right, bottom = box(node.attrib)
                words = [part.get("text") for part in node.iter("node") if part.get("text")]
                seen.append((node.get("resource-id"), words[:4]))
                if node.get("scrollable") != "true" and bottom - top < 200 and any(text in word for word in words):
                    return
        key("TAB" if step in (15, 28) else "DPAD_DOWN")
        time.sleep(0.4)
    raise AssertionError(f"{text!r} never got the focus; focus went through {seen}; on screen "
                         f"{[node.get('text') for node in tree.iter('node') if node.get('text')]}")


def automatic_backup_saves_everything():
    adb("root")
    adb("wait-for-device")
    adb("logcat", "-G", "4M")
    shell("wm", "size", "240x320")
    shell("wm", "density", "120")

    # Turned on the way an owner does it: every account is ticked without touching the list.
    open_app_settings()
    move_to("Enable automatic backups", with_id("settings_enable_automatic_backups_holder"), 60)
    key("DPAD_CENTER")
    wait_until("the backup dialog", lambda ui: resource(ui, "backup_contacts_folder"))
    reached, seen = walk_dialog("dialog")
    before = backup_sets()
    confirm_backup_dialog()
    first = wait_for_backup(before, "backup on turning it on")
    total = phone_total()
    assert total > IMPORT_COUNT, total
    assert first.count("BEGIN:VCARD") == total, (first.count("BEGIN:VCARD"), total)
    wait_pref("last_auto_backup_time")
    print(f"PASS: turning it on saved all {total} contacts at once", flush=True)

    # Force stop takes the alarm away while Android still knows the app's intent; opening the app must set it again.
    print("before Force stop: alarm", backup_alarm(), "intent", kept_intents(), flush=True)
    assert backup_alarm(), "No daily alarm after turning it on"
    shell("am", "force-stop", PACKAGE)
    time.sleep(1)
    print("after Force stop: alarm", backup_alarm(), "intent", kept_intents(), flush=True)
    assert not backup_alarm()
    launcher()
    wait_until("the contacts list", lambda ui: resource(ui, "main_title"))
    print("opened again: alarm", backup_alarm(), flush=True)
    assert backup_alarm(), "The daily alarm did not come back after a Force stop"
    daily = daily_alarm_makes_a_backup()
    assert daily.count("BEGIN:VCARD") == total, (daily.count("BEGIN:VCARD"), total)
    print(f"PASS: the daily alarm saved all {total} contacts with the app closed", flush=True)

    # A phone set up by an older version: only the MediaTek "Phone" account was ticked, not the imported contacts.
    shell("am", "force-stop", PACKAGE)
    name, kind = MTK_LOCAL
    old = f'<set name="{OLD_TICKS}"><string>raw:v1:{len(name)}:{name}:{kind}</string></set>'
    prefs = re.sub(r'\s*<set name="backup_left_out_accounts_v3"\s*/>', "", read_prefs())
    assert "backup_left_out" not in prefs, prefs
    write_prefs(prefs.replace("</map>", old + "\n</map>"))
    saved = next_automatic_backup()
    assert saved.count("BEGIN:VCARD") == total, (saved.count("BEGIN:VCARD"), total)
    assert all(f"Aaa{i:02d}" in saved for i in range(1, IMPORT_COUNT + 1))
    print(f"PASS: with the old ticks, automatic backup saved all {total} contacts, imported ones included", flush=True)

    # Contacts added after the backup was set up, on the phone and in an account that is new, are saved on their own.
    add_contact("LaterOnPhone", "2025550177")
    total += 1
    add_contact("LaterFixture", "2025550188", "--bind", "account_name:s:NewBook", "--bind", "account_type:s:org.example.newbook")
    assert phone_total() == total + 1
    everything = next_automatic_backup()
    assert everything.count("BEGIN:VCARD") == total + 1 and "LaterFixture" in everything and "LaterOnPhone" in everything
    print(f"PASS: all {total + 1} contacts saved, the two added later included, one of them in a new account", flush=True)

    # Leaving one out is still possible, and only that one goes.
    open_app_settings()
    move_to("Manage automatic backups", with_id("settings_manage_automatic_backups_holder"), 60)
    key("DPAD_CENTER")
    wait_until("the backup dialog", lambda ui: resource(ui, "backup_contacts_folder"))
    to_dialog_top()
    move_to("the NewBook account", account_row("NewBook"))
    key("DPAD_CENTER")
    wait_until("NewBook unticked", lambda ui: any(
        text.startswith("NewBook") and not on for text, on in ticks(ui).items()), seconds=10)
    screenshot("left-out")
    confirm_backup_dialog()
    without = next_automatic_backup()
    assert without.count("BEGIN:VCARD") == total and "LaterFixture" not in without, without.count("BEGIN:VCARD")
    print("PASS: an unticked account is left out, the rest is saved", flush=True)

    # Each of these two runs whatever the other did, so that one run shows both.
    run_each(lambda: a_failed_backup_is_told(total), lambda: restore_the_backup(everything, total + 1))

    # Looked at last, so that a fault in the list doesn't hide what the files showed.
    local = [text for text in seen if re.fullmatch(r"Phone storage \(\d+\)", text)]
    assert local == [f"Phone storage ({first.count('BEGIN:VCARD')})"] and all(seen.values()), seen
    assert set(reached) == set(seen), (reached, seen)
    print("PASS: the keys reach every row of the list, all ticked:", reached, flush=True)


def seed_imports_for_independent_group(group):
    """Reproduce the imported phonebook used by the former sequential group.

    The same import entry point creates the same card/number data. The native
    core-backup lane still executes its complete import and backup assertions;
    this lane only reconstructs the prerequisites on its own wiped emulator.
    """
    assert_installed()
    hide_soft_keyboard()
    add_mediatek_local_account_row()
    launcher()
    wait_until("the initial Contacts list", lambda ui: resource(ui, "main_title"))
    import_vcard(IMPORT_FILE, fixture_vcard(), "Aaa", IMPORT_COUNT, 180)
    press_dialog_button("fixture import status")
    wait_until("fixture contacts in the Contacts list", shows_imported)
    adb("root")
    adb("wait-for-device")
    shell("wm", "size", "240x320")
    shell("wm", "density", "120")
    add_contact(NAME, PHONE)
    add_contact("LaterOnPhone", "2025550177")
    add_contact("LaterFixture", "2025550188", "--bind", "account_name:s:NewBook", "--bind", "account_type:s:org.example.newbook")
    # The synthetic provider inserts need root, but externally supplied vCards
    # must arrive with Android's real read-URI grant. As in restore_the_backup,
    # return to the ordinary shell before the next ACTION_VIEW: root does not
    # pass this grant, and Contacts correctly refuses the imported URI.
    adb("unroot")
    time.sleep(3)
    adb("wait-for-device")
    assert shell("id", "-u") == "2000", shell("id")
    shell("am", "force-stop", PACKAGE)
    print("Independent import fixture: ordinary shell restored for URI permission grant", flush=True)
    if group == "large-list":
        import_large_vcard_and_scroll_it()
    elif group == "copies-fixture":
        import_vcard(LARGE_FILE, "".join(large_card(i) for i in range(1, LARGE_COUNT + 1)), "Aab", LARGE_COUNT, 420)
        press_dialog_button("large fixture import status")
        assert imported_count("Aaa") == IMPORT_COUNT
        assert imported_count("Aab") == LARGE_COUNT
    else:
        raise AssertionError(f"Unknown independent fixture group {group}")


def main():
    group = os.environ.get("SHOMER_CONTACTS_GROUP", "all")
    if group=="privacy-only":
        privacy_only_fixture()
        return
    if group in ("large-list", "copies-fixture"):
        seed_imports_for_independent_group(group)
        return
    assert group in ("all", "core-backup"), group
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
    try:
        automatic_backup_saves_everything()
    except BaseException:
        evidence()
        raise
    if group == "all":
        import_large_vcard_and_scroll_it()


if __name__ == "__main__":
    main()
