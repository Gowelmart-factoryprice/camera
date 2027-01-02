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

## Scan QC with the phone's own camera (Purchase, Warehouse)
`src/eye`: `Eye.java` shows the camera (CameraX) on top of the page, in the rectangle that the page gives, and reads barcodes with ZXing-C++, the same reader as the page's own. `Read.java` reads print (ML Kit, model inside the app) when the page asks. Nothing is saved or sent, and ML Kit's usage reports are taken out in the manifest. The app only reads; the page decides, makes the sounds and wants every code twice.
- The page's side: `window.GWScanCamApp` (v, open, place, read, light, saver, done, line, mark, close) in `bridge.js`; the answers go to `GWCodesOn`, `GWTextOn`, `GWCamState`. The page's description is in the site's `lib/scan/README.txt`.
- If the camera does not start, the page is told `busy` and uses the web camera. An app that ended twice while opening the camera (`eyeBad<version>`) does not try again until the next version; the same for print (`...t`).
- A phone that needs more than 260 ms for a full search reads smaller pictures from then on (`calm2`).
- The IMEI has the finest bars, so it comes first: every second picture is searched only for level Code 128, and while the IMEI is missing, one place with unread bars is looked at again, sharpened (`again`). Only a 15-digit number with the right check digit is taken from that.
- Focus: continuous, a tap, and by itself on the bars or the densest print when the picture stays blurred. Too near for the lens = "Move back a little". The first zoom is chosen from the lens's nearest distance (`fits`). In the dark the light goes on once by itself.
- Print: the part with the label and, for letters that fill the picture, a small copy of the whole picture. Every request gets one answer, at the latest after 2 s (15 s on 4 cores or fewer).
- `looks` = 1: open and place take `{ r, light, shape }`: round corners and the app's own round buttons.
- 1.7: `done(false)` = something of the box is missing (no rest), `done(true)` = all is read. When the camera does not open, the app asks for it again about 4 times and says `busy` with `why` only after that: a page that got `busy` at once stayed on the slow web camera. `asking` comes at every opening, `busy` after 9 s without a picture. `age` of an answer about print is counted from the moment its picture came. One look at print at a time. After two looks without print the focus is looked after even when bars can be read.
- 1.8: `line(y)` (1.9: `line(y, x1, x2)`, a shorter line, only codes whose middle is over it come first) = barcode only, like a laser scanner: a red line that a finger moves (state `line`), continuous focus and brightness measured around it (focus areas of Camera2), all kinds of barcodes, in every picture a strip around the line, in every third one also a higher part in every direction; no print reading and no sharpened IMEI look. Every code has its four corners as sixth value.
- Battery saver (`saver(on)`, or `saver` in `open` / `place`; on unless switched off, kept on the phone): every camera picture is compared cheaply with the last one; it is read only when something changed, bars are unread or print is wanted, else about 5 times a second. After 60 s without a box, or 2 minutes without anything new, the camera pauses (states `pause`, `go`; meanwhile an empty `GWCodesOn` with `i.pause` every second). Always, also with the saver off: no reading while the picture is scrolled away (`i.hid`), slower when Android says that the phone is hot (`i.hot` 2 or 3). `i.fresh` = the picture became another one. Test: `-save`.
- The other two apps have the empty `src/noeye` and stay small.
- Tests: `-eye` (test/label.png, logo.png), `-office` (a made-up purchase of 20 phones with the live page, test/office). `-mix` = the same purchase with another product after every box, glimpses of counted boxes and a pause. Virtual phones show no focus, no sharpness and no real speed.

## Updates
`Update.java` reads `version.json` of the app's install folder when the app is opened (at most every 30 minutes). Installed version below `min`: the page is covered until the update is in. Below `code`: offered once a day, with Later. Without internet, or if anything goes wrong, the app can be used. The tests try a real update, also without internet, cancelled and left half way.
The file goes to the phone's own installer, like a download from Chrome, because the quiet way (PackageInstaller) hung on a real Xiaomi phone and hid its warnings; that way is only the second try. While installing there are always Try again, Download in Chrome and Go on without it. Updaters up to Purchase / Warehouse 1.3 and Camera / Stock 1.0 still have the old way: they show `name` of `version.json`, so the way out stands in it. `v` is the plain number for the newer ones.

## New version
1. Change the version code (+1) and name of that app in `app/build.gradle`, then push to a branch. The workflow "Android app" builds all four and tries them on virtual phones (`test/run.sh`).
2. Take `build.zip` from the draft release `android-build-<run>` (unsigned APKs, screenshots, test results) and run `sign.sh` on `apk/<app>-unsigned.apk`: it writes the APK, `version.json` and the version on the install page. The key is NOT in this repository and must never be: it is public. With a different key every phone has to uninstall first.
3. Merge to `main`: phones ask for the update at the next opening.
