#!/bin/sh
# Installs the signed files, opens them and looks for the first screen of each
mkdir -p signed; exec > signed/out.txt 2>&1; set -x
one() {      # <file> <package> <text on its first screen>
  adb install "$1" || return 1
  for q in CAMERA ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do adb shell pm grant $2 android.permission.$q; done
  adb shell am start -n $2/in.gowelmart.gpscamera.Main; r=1
  for i in $(seq 1 20); do
    sleep 4; adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1 || continue; adb shell cat /sdcard/u.xml > signed/$2.xml
    if grep -q "$3" signed/$2.xml; then if grep -qE 'Update needed|New version' signed/$2.xml; then echo "$2 asks for an update"; else echo "$2 is open"; r=0; fi; break; fi
  done
  adb exec-out screencap -p > signed/$2.png; return $r
}
bad=0
one app/GoWelMart-GPS-Camera.apk in.gowelmart.gpscamera 'Take photo' || bad=1
one purchase/GoWelMart-Purchase.apk in.gowelmart.purchase 'Open your link once' || bad=1
one warehouse/GoWelMart-Warehouse.apk in.gowelmart.warehouse 'Open your link once' || bad=1
one stock/GoWelMart-Stock-Reports.apk in.gowelmart.stock 'STOCK OVERVIEW' || bad=1
# only once the install pages are live
if curl -fso /dev/null https://gowelmart-factoryprice.github.io/camera/warehouse/; then for a in purchase warehouse; do node android/test/connect.mjs $a || bad=1; adb exec-out screencap -p > signed/connect-$a.png; done; fi
for a in purchase warehouse; do node android/test/live-update.mjs $a 94dab7bfd9e7de2f2cd87b29286ecccfe1a247e6 || bad=1; adb exec-out screencap -p > signed/update-$a.png; done
adb logcat -d -t 4000 > signed/log.txt; echo "result $bad"; exit $bad
