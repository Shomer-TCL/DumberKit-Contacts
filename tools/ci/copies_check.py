"""Opens Contacts by every way in, one after the other, and looks for screens that are there twice.

copies_check.py <contacts.apk> <caller.apk> [look]. With "look" it only tells; without it a copy fails the check.
Everything goes through adb, so it runs on any build, also on the one people have now.
"""
import itertools
import os
import re
import subprocess
import sys
import time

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


def run(steps, picture):
    sh(f"input keyevent HOME; am force-stop {PKG}; am force-stop test.caller")
    time.sleep(0.4)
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
    word = "COPY-IN-ONE-LIST" if in_a_task else "COPY-ELSEWHERE" if len(set(screens)) < len(screens) else "ok"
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
if not LOOK:
    assert set(told) == {"ok"}, told
