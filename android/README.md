# Android apps (APK)
One small shell, four apps, for phones where Chrome does not install the pages. All of them show the live pages.

| App | Page | Install page |
|---|---|---|
| `camera` in.gowelmart.gpscamera | /camera/ | https://gowelmart-factoryprice.github.io/camera/app/ |
| `purchase` in.gowelmart.purchase | qc/ of the site | https://gowelmart-factoryprice.github.io/camera/purchase/ |
| `warehouse` in.gowelmart.warehouse | qc/ of the site | https://gowelmart-factoryprice.github.io/camera/warehouse/ |
| `stock` in.gowelmart.stock | the main stock site (not qc/) | https://gowelmart-factoryprice.github.io/camera/stock/ |

- Changes to the pages show in the apps by themselves. A new APK is needed only when something in `android/` changes.
- `Main.java`: permissions, saving to Downloads, sending straight to Signal, the phone's own camera, back button. `assets/bridge.js` gives the page `navigator.share`, downloads, clipboard and wake lock, which a WebView does not have. The pages themselves have no code for the apps.
- Only the app's own page opens inside it; every other address opens in the browser.

## The stock site
`SITE` in `Main.java` and `bridge.js`: any file can be chosen (CSV, Excel), every download goes to Downloads, a printed order opens the phone's print window, the colour behind the phone's bars follows light / dark of the page, and `(display-mode: standalone)` is answered with yes, so the menu shows "Reload page" in place of "Install as app". In full screen the site shows its pages in a frame (`gwfs`); the bridge works there through the first page. Nothing is kept for offline use. It asks for no camera and no location.

## The private link (Purchase, Warehouse)
**It must never be in this repository, in an APK or on a page: all of them are public.** Each phone gets it once: from "Connect the app" on the install page (only when that browser already has it), or in the app with "Scan QR code" (the code that the purchase Sheet shows under Phone page link; `Scan.java`, `Code.java`, read on the phone itself) or "Paste the link". It stays in the app's own memory, which is left out of backups, also after updates. A different link is only taken after a question. Long press on the app's icon: "Change the link". Tests use a made-up link and a made-up Sheet (`sheet()` in `test/run.mjs`).

## Updates
`Update.java` reads `version.json` of the app's install folder when the app is opened (at most every 30 minutes). Installed version below `min`: the page is covered until the update is in. Below `code`: offered once a day, with Later. Without internet, or if anything goes wrong, the app can be used. The tests try a real update from version 1 to 2.

## New version
1. Change the version code (+1) and name of that app in `app/build.gradle`, then push to a branch. The workflow "Android app" builds all four and tries them on virtual phones (`test/run.sh`).
2. Take `build.zip` from the draft release `android-build-<run>` (unsigned APKs, screenshots, test results) and run `sign.sh` on `apk/<app>-unsigned.apk`: it writes the APK, `version.json` and the version on the install page. The key is NOT in this repository and must never be: it is public. With a different key every phone has to uninstall first.
3. Merge to `main`: phones ask for the update at the next opening.
