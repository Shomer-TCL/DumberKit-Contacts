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


def main():
    assert_installed()
    hide_soft_keyboard()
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
    print("PASS: installed Contacts, saved a synthetic contact, restarted the app and found the saved row")


if __name__ == "__main__":
    main()
