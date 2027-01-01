#!/usr/bin/env bash
set -euo pipefail
trap 'echo "android-e2e.sh: line $LINENO failed: $BASH_COMMAND" >&2' ERR

# Use a fresh, non-Google AOSP device. Do not point this check at a physical phone.
image='system-images;android-30;default;x86_64'
sdkmanager 'emulator' "$image"
echo no | avdmanager create avd --name shomer-e2e --package "$image" --device pixel_2 --force
# Runner disks vary (4-7 GB free) and the emulator needs about 7.4 GB for its default
# data partition; drop preinstalled toolchains this job never uses.
sudo rm -rf /usr/share/dotnet /opt/ghc /usr/local/.ghcup /usr/local/share/boost "$AGENT_TOOLSDIRECTORY/CodeQL"; df -h /
test -c /dev/kvm
sudo chgrp "$(id -gn)" /dev/kvm
sudo chmod g+rw /dev/kvm

export ANDROID_SERIAL=emulator-5554
emulator -avd shomer-e2e -port 5554 -accel on -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -memory 2048 -no-snapshot -wipe-data >"$RUNNER_TEMP/emulator.log" 2>&1 &
emulator_pid=$!
diagnostics() {
  status=$?
  trap - EXIT
  if [[ $status != 0 ]]; then
    tail -n 100 "$RUNNER_TEMP/emulator.log" >&2 || true
    timeout 10s adb logcat -d -t 400 AndroidRuntime:E VCardImport:V WM-WorkerWrapper:V WM-SystemJobService:W \
      ActivityManager:W ContactsProvider:W '*:S' >&2 || true
  fi
  kill "$emulator_pid" 2>/dev/null || true
  exit "$status"
}
trap diagnostics EXIT

timeout 180s adb wait-for-device
for ((try=0; try<120; try++)); do
  if [[ $(adb shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; then
    break
  fi
  sleep 2
done
[[ $(adb shell getprop sys.boot_completed | tr -d '\r') == 1 ]]
[[ $(adb shell getprop ro.build.version.sdk | tr -d '\r') == 30 ]]
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb shell settings put global "$setting" 0
done

if [[ -n ${CONTACTS_PROFILE_CAPTURE_APK:-} ]]; then
  [[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
  adb shell wm size 240x320
  adb shell wm density 120
  adb shell svc data disable
  adb shell svc wifi disable
  adb install -g "$CONTACTS_PROFILE_CAPTURE_APK"
  python3 tools/ci/profile_capture.py
  exit 0
fi

# Each selected group runs on a fresh emulator and uses the checked shared APKs.
# Keep the earlier local/specialized invocation paths when no shared input is given.
if [[ -n ${QA_INPUTS:-} ]]; then
  case "${SHOMER_CHECKS:?}" in
    core-backup)
      adb install -g "$QA_INPUTS/debug.apk"
      SHOMER_CONTACTS_GROUP=core-backup python3 tools/ci/android_smoke.py
      ;;
    large-list)
      adb install -g "$QA_INPUTS/debug.apk"
      SHOMER_CONTACTS_GROUP=large-list python3 tools/ci/android_smoke.py
      ;;
    privacy-only)
      adb install -g "$QA_INPUTS/debug.apk"
      SHOMER_CONTACTS_GROUP=privacy-only python3 tools/ci/android_smoke.py
      ;;
    copies)
      adb install -g "$QA_INPUTS/debug.apk"
      SHOMER_CONTACTS_GROUP=copies-fixture python3 tools/ci/android_smoke.py
      adb shell wm size 240x320; adb shell wm density 120
      python3 tools/ci/copies_check.py "$QA_INPUTS/debug.apk" "$QA_INPUTS/caller.apk"
      ;;
    edit-debug)
      adb shell wm size 240x320; adb shell wm density 120
      python3 tools/ci/edit_check.py "$QA_INPUTS/debug.apk"
      ;;
    copies-old)
      adb shell wm size 240x320; adb shell wm density 120
      python3 tools/ci/copies_check.py "$QA_INPUTS/old.apk" "$QA_INPUTS/caller.apk" look
      ;;
    edit-old)
      adb shell wm size 240x320; adb shell wm density 120
      python3 tools/ci/edit_check.py "$QA_INPUTS/old.apk" old
      ;;
    edit-release)
      adb shell wm size 240x320; adb shell wm density 120
      python3 tools/ci/edit_check.py "$QA_INPUTS/release-test.apk"
      ;;
    *) echo "Unknown Contacts QA group: $SHOMER_CHECKS" >&2; exit 1 ;;
  esac
  exit 0
fi

# On the version people have: look only.
if [[ -n ${SHOMER_OLD_APK:-} ]]; then
  adb shell wm size 240x320; adb shell wm density 120
  bash tools/ci/caller/build.sh "$RUNNER_TEMP/caller.apk"
  python3 tools/ci/copies_check.py "$SHOMER_OLD_APK" "$RUNNER_TEMP/caller.apk" look
  exit 0
fi

# Changing contacts: 0.1.4 as published, then this build made as it is released, on the same phone.
if [[ -n ${SHOMER_EDIT_OLD:-} ]]; then
  adb shell wm size 240x320; adb shell wm density 120
  failed=0
  python3 tools/ci/edit_check.py "$SHOMER_EDIT_OLD" old || failed=1
  python3 tools/ci/edit_check.py "$SHOMER_EDIT_NEW" || failed=1
  exit "$failed"
fi

shopt -s nullglob
apks=(app/build/outputs/apk/foss/debug/*.apk)
(( ${#apks[@]} == 1 ))
adb install -g "${apks[0]}"
# all checks always run, whatever the first one says
failed=0
python3 tools/ci/android_smoke.py || failed=1
adb shell wm size 240x320; adb shell wm density 120
bash tools/ci/caller/build.sh "$RUNNER_TEMP/caller.apk"
python3 tools/ci/copies_check.py "${apks[0]}" "$RUNNER_TEMP/caller.apk" || failed=1
python3 tools/ci/edit_check.py "${apks[0]}" || failed=1
exit "$failed"
