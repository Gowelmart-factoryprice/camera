#!/bin/sh
# Signs the unsigned release APK that the "Android app" workflow built and writes app/version.json. The key is outside this public repository.
# Usage: android/sign.sh app-release-unsigned.apk <folder with gowelmart.p12 and password.txt> <min>
# min = the oldest versionCode that may still be used: the new versionCode = everybody must update; an older one = the update is only offered.
# Needs apksigner, zipalign and aapt (Ubuntu: apt-get install apksigner zipalign aapt)
set -e
A="$(cd "$(dirname "$0")/../app" && pwd)"; O="$A/GoWelMart-GPS-Camera.apk"; : "${3:?min is missing}"
zipalign -c 4 "$1"
apksigner sign --ks "$2/gowelmart.p12" --ks-pass "file:$2/password.txt" --ks-key-alias gowelmart --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --out "$O" "$1"
rm -f "$O.idsig"
# a wrong key would lock every phone out of updates
apksigner verify --print-certs "$O" | grep -q fb3b630f6b694fda696787f50a11d9b1fd7b6b4c25eab5f732fa2a84a1dbae33 || { echo "WRONG KEY"; exit 1; }
B="$(aapt dump badging "$O" 2>/dev/null | head -1)"; C="$(echo "$B" | sed "s/.*versionCode='\([0-9]*\)'.*/\1/")"; N="$(echo "$B" | sed "s/.*versionName='\([^']*\)'.*/\1/")"
[ "$3" -le "$C" ] || { echo "min is higher than the new version"; exit 1; }
printf '{ "code": %s, "min": %s, "name": "%s", "apk": "GoWelMart-GPS-Camera.apk", "sha256": "%s" }\n' "$C" "$3" "$N" "$(sha256sum "$O" | cut -c1-64)" > "$A/version.json"
sed -i "s/Version [0-9.]*</Version $N</" "$A/index.html"
cat "$A/version.json"
