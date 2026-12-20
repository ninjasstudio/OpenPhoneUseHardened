#!/usr/bin/env bash
set -euo pipefail
pkg=com.phoneuse.hardened
uid=$(adb shell pm list packages -U "$pkg" | sed -n "s/^package:$pkg uid:\([0-9]*\).*/\1/p")
[[ $uid =~ ^[0-9]+$ ]]
report=build/network.txt
phase() {
  echo "$1" | tee -a "$report"
  for tool in iptables ip6tables; do
    counts=$(adb shell "$tool -nvxL OPUCHECK")
    echo "$counts" | tee -a "$report"
    grep -Eq '^[[:space:]]*0[[:space:]]+0[[:space:]]+DROP' <<< "$counts"
  done
}
wait_phase() {
  for _ in {1..100}; do
    if adb logcat -d -s AuditPhase:I | grep -q "$1"; then return; fi
    kill -0 "$instrument" || return 1
    sleep 1
  done
  return 1
}
verify_storage() {
  adb shell "cat /data/user/0/$pkg/shared_prefs/routines.xml" > build/records.xml
  grep -q OPENAI.task build/records.xml
  grep -q OPENAI.result build/records.xml
  adb logcat -d > build/logs.txt
  if grep -Eq 'PRIVATE_(PASSWORD|MESSAGE|ACCOUNT)|FAKE_TOKEN_45|DRAFT_19|RESULT_78|PRIOR_56' build/{logs.txt,records.xml}; then
    echo 'Synthetic data detected in logs or storage' >&2
    exit 1
  fi
}
adb install build/audit.apk
adb shell settings put system screen_off_timeout 1800000
adb shell input keyevent 82
sleep 60
phase 'Idle after cold start'
adb logcat -c
python3 ci/device/mock.py &
server=$!
trap 'wc -l build/events; kill "$server" || true; adb logcat -d -s AuditPhase:I AndroidRuntime:E; cat build/instrument.txt || true' EXIT
adb reverse tcp:18443 tcp:18443
component=org.example.audit/com.phoneuse.hardened.Audit
adb shell am instrument -w "$component" > build/instrument.txt &
instrument=$!
wait_phase READY
adb shell settings put secure enabled_accessibility_services "$pkg/$pkg.Screen"
adb shell settings put secure accessibility_enabled 1
adb shell am start -W -n org.example.audit/.Fixture
sleep 1
adb shell dumpsys accessibility | grep -iE 'phoneuse|bound services|enabled services' | cut -c1-300 || true
wait_phase ACCESSIBLE
phase 'Accessibility enabled'
adb shell iptables -I OPUCHECK 1 -p tcp -d 127.0.0.1 --dport 18443 -j ACCEPT
wait_phase STOP
phase 'Prompt injection and Stop'
wait_phase TAPS_OK
phase 'Two approved taps'
wait_phase SCHEDULED
sleep 3
[[ $(wc -l < build/events) == 5 ]]
adb shell cmd jobscheduler run -f "$pkg" 100
sleep 5
adb shell cmd jobscheduler get-job-state "$pkg" 100
adb shell dumpsys jobscheduler > build/job-state.txt
grep -E "PERIODIC:|PERSISTED|Required constraints:" build/job-state.txt | head -6 || true
wait "$instrument"
grep -q 'audit=PASS' build/instrument.txt
sleep 3
verify_storage
phase 'Background job and encrypted storage'
kill -0 "$server"
[[ $(wc -l < build/events) == 7 && ! -e build/mock-failure ]]
tee -a "$report" < build/events
adb shell iptables -D OPUCHECK 1
phase 'Mock closed'
adb shell settings put secure accessibility_enabled 0
adb shell settings delete secure enabled_accessibility_services
adb reboot
adb wait-for-device
adb root
adb wait-for-device
until [[ $(adb shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; do sleep 2; done
for tool in iptables ip6tables; do
  adb shell "$tool -N OPUCHECK"
  adb shell "$tool -A OPUCHECK -j DROP"
  adb shell "$tool -I OUTPUT 1 -m owner --uid-owner $uid -j OPUCHECK"
done
adb shell input keyevent 82
sleep 15
adb shell dumpsys jobscheduler > build/jobs.txt
grep -F "$pkg/.Routine" build/jobs.txt
verify_storage
adb shell am instrument -w -e reboot yes "$component" | tee build/reboot.txt
grep -q 'audit=PASS' build/reboot.txt
phase 'Post-reboot recovery and cancellation'
