#!/bin/sh
# Signs the unsigned release APK that the "Android app" workflow built. The key is outside this public repository.
# Usage: android/sign.sh app-release-unsigned.apk <folder with gowelmart.p12 and password.txt> app/GoWelMart-GPS-Camera.apk
# Needs apksigner and zipalign (Ubuntu: apt-get install apksigner zipalign)
set -e
zipalign -c 4 "$1"
apksigner sign --ks "$2/gowelmart.p12" --ks-pass "file:$2/password.txt" --ks-key-alias gowelmart --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --out "$3" "$1"
rm -f "$3.idsig"
apksigner verify --print-certs "$3"
