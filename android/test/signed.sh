#!/bin/sh
# Installs the signed file, opens it and looks for the camera page's own buttons
set -e
mkdir -p signed; exec > signed/out.txt 2>&1; set -x
trap 'adb exec-out screencap -p > signed/last.png; cp u.xml signed/u.xml 2>/dev/null; adb logcat -d -t 4000 > signed/log.txt' EXIT
P=in.gowelmart.gpscamera
adb install app/GoWelMart-GPS-Camera.apk
for q in CAMERA ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do adb shell pm grant $P android.permission.$q; done
adb shell am start -n $P/.Main
for i in $(seq 1 20); do
  sleep 4; adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1 || continue; adb shell cat /sdcard/u.xml > u.xml
  if grep -q 'Take photo' u.xml; then if grep -qE 'Update needed|New version' u.xml; then echo "asks for an update"; exit 1; fi; echo "the camera page is open"; exit 0; fi
done
echo "the camera page did not open"; exit 1
