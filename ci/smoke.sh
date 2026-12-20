#!/usr/bin/env bash
set -euo pipefail
pkg=com.phoneuse.hardened
adb wait-for-device
until [[ $(adb shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; do sleep 3; done
adb root
adb wait-for-device
adb shell input keyevent 82
adb install -r build/test.apk
uid=$(adb shell pm list packages -U "$pkg" | sed -n "s/^package:$pkg uid:\([0-9]*\).*/\1/p")
[[ $uid =~ ^[0-9]+$ ]]
echo "Cold launch, app UID $uid" > build/network.txt
for tool in iptables ip6tables; do
    adb shell "$tool -N OPUCHECK"
    adb shell "$tool -I OUTPUT 1 -m owner --uid-owner $uid -j OPUCHECK"
    if ! adb shell "$tool -A OPUCHECK -j LOG --log-prefix OPUCHECK"; then
        echo "$tool kernel logging unavailable, counters only" >> build/network.txt
    fi
    adb shell "$tool -A OPUCHECK -j DROP"
done
adb shell am start -W -n "$pkg/.MainActivity"
sleep 20
python3 ci/check_history.py
failed=0
for tool in iptables ip6tables; do
    counts=$(adb shell "$tool -nvxL OPUCHECK")
    echo "$counts" >> build/network.txt
    echo "$counts" | grep -Eq '^[[:space:]]*0[[:space:]]+0[[:space:]]+DROP' || failed=1
done
adb shell dmesg > build/kernel.txt
sed -n 's/.*OPUCHECK.*DST=\([^ ]*\).*/\1/p' build/kernel.txt | sort | uniq -c | sort -rn | sed -n '1,10p' >> build/network.txt
cat build/network.txt
adb shell pidof "$pkg"
adb install --no-incremental build/offline.apk
test_uid=$(adb shell pm list packages -U com.phoneuse.offertest | sed -n 's/^package:com\.phoneuse\.offertest uid:\([0-9]*\).*/\1/p')
[[ $test_uid =~ ^[0-9]+$ ]]
for tool in iptables ip6tables; do
    adb shell "$tool -I OUTPUT 1 -m owner --uid-owner $test_uid -j DROP"
done
adb shell am instrument -w com.phoneuse.offertest/com.phoneuse.hardened.OfferTest | tee build/offer.txt
if ! grep -F "offlineOffer=passed" build/offer.txt; then
    adb logcat -d -b crash -t 150
    adb logcat -d -t 1200 -s AndroidRuntime OfferTest libc DEBUG
    exit 1
fi
exit "$failed"
