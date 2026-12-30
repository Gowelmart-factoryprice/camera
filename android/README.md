# Android app (APK)
A small shell around the live page https://gowelmart-factoryprice.github.io/camera/, for phones where Chrome does not install it. Install page: https://gowelmart-factoryprice.github.io/camera/app/

- Changes to the page show in the app by themselves. A new APK is needed only when something in `android/` changes.
- `Main.java`: camera, microphone and location permission, saving to Downloads, sending straight to Signal, the phone's own camera, back button. `assets/bridge.js` gives the page `navigator.share`, downloads, clipboard and wake lock, which a WebView does not have. The page itself has no code for the app.
- Only `/camera/` opens inside the app; every other address opens in the browser.

## Updates
`Update.java` reads `app/version.json` when the app is opened (at most every 30 minutes). Installed version below `min`: the camera is covered until the update is in. Below `code`: offered once a day, with Later. Without internet, or if anything goes wrong, the camera can be used. The `update` jobs of the workflow try a real update from version 1 to 2.

## New version
1. Change `versionCode` (+1) and `versionName` in `app/build.gradle`, then push. The workflow "Android app" builds it and tries it on virtual phones (`test/run.mjs`).
2. Take `build.zip` from the draft release `android-build` (unsigned APK, screenshots, test results) and run `sign.sh` on `apk/release/app-release-unsigned.apk`: it writes `app/GoWelMart-GPS-Camera.apk`, `app/version.json` and the version on the page. The key is NOT in this repository and must never be: it is public. With a different key every phone has to uninstall first.
3. Merge to `main`: phones ask for the update at the next opening.
