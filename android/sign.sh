#!/bin/sh
# Signs an unsigned release APK that the "Android app" workflow built and writes the version.json beside it. The key is outside this public repository.
# Usage: android/sign.sh <unsigned.apk> <folder with gowelmart.p12 and password.txt> <min>
# The app's own id decides where it goes: app/ (camera), purchase/, warehouse/ or stock/.
# min = the oldest versionCode that may still be used: the new versionCode = everybody must update; an older one = the update is only offered.
# Needs apksigner, zipalign and aapt (Ubuntu: apt-get install apksigner zipalign aapt)
set -e
: "${3:?min is missing}"; R="$(cd "$(dirname "$0")/.." && pwd)"; B="$(aapt dump badging "$1" 2>/dev/null | head -1)"
case "$B" in
  *"'in.gowelmart.gpscamera'"*) A="$R/app"; F=GoWelMart-GPS-Camera.apk;;
  *"'in.gowelmart.purchase'"*) A="$R/purchase"; F=GoWelMart-Purchase.apk;;
  *"'in.gowelmart.warehouse'"*) A="$R/warehouse"; F=GoWelMart-Warehouse.apk;;
  *"'in.gowelmart.stock'"*) A="$R/stock"; F=GoWelMart-Stock-Reports.apk;;
  *) echo "unknown app"; exit 1;;
esac
O="$A/$F"; C="$(echo "$B" | sed "s/.*versionCode='\([0-9]*\)'.*/\1/")"; N="$(echo "$B" | sed "s/.*versionName='\([^']*\)'.*/\1/")"
[ "$3" -le "$C" ] || { echo "min is higher than the new version"; exit 1; }
zipalign -c 4 "$1"
apksigner sign --ks "$2/gowelmart.p12" --ks-pass "file:$2/password.txt" --ks-key-alias gowelmart --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --out "$O" "$1"
rm -f "$O.idsig"
# a wrong key would lock every phone out of updates
apksigner verify --print-certs "$O" | grep -q fb3b630f6b694fda696787f50a11d9b1fd7b6b4c25eab5f732fa2a84a1dbae33 || { echo "WRONG KEY"; exit 1; }
# "v" is shown by the updater since January 2027. The ones before can hang on "Installing" and show "name", so the way out stands in it
H="$N is ready. If it stays on Installing for a minute: open gowelmart-factoryprice.github.io/camera/$(basename "$A") in Chrome, download the app there and install it over this one. Do not uninstall. Version $N"
printf '{ "code": %s, "min": %s, "v": "%s", "name": "%s", "apk": "%s", "sha256": "%s" }\n' "$C" "$3" "$N" "$H" "$F" "$(sha256sum "$O" | cut -c1-64)" > "$A/version.json"
sed -i "s/Version [0-9.]*</Version $N</" "$A/index.html"
cat "$A/version.json"
