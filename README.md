# GoWelMart GPS Camera
https://gowelmart-factoryprice.github.io/camera/

Our own GPS camera: the photo gets a panel inside the picture with date, time, address (Geoapify) and GPS position. Photos stay on the phone. No key is in this repository and none may be added: it is public.

## Video
`mux.js` = Mediabunny (Mozilla Public License 2.0, unchanged, bundled with esbuild from the npm package). It turns the browser's recording into a plain mp4 on the phone, so Signal, WhatsApp and galleries take it. Rebuild: `npm i mediabunny esbuild`, a file `e.js` with `export {Input,Output,Conversion,BlobSource,BufferTarget,Mp4OutputFormat,MP4,WEBM,MATROSKA,canEncodeAudio,canEncodeVideo} from 'mediabunny'`, then `npx esbuild e.js --bundle --minify --format=iife --global-name=GWMux --target=es2020 --legal-comments=inline --outfile=mux.js`.

## Date and time
From the internet only: the Date of a fresh answer of this website, then counted on with `performance.now()`, which does not follow the phone's clock (functions `tChk`, `when`, `clk`). Always Indian time. After every pause of the page it is asked for again. Without an answer the phone's time is shown in yellow with "Time not checked", and the file name ends in `-time-not-checked`.

## Inside the purchase page
The purchase page (`qc/` of the main site) shows this page in a frame, `./?in=1`, for its Take photo: same picture, panel, address and time, without gallery, menu and video. It talks to it through `window.GWCam` (warm, show, hide, rest) and gets the finished photo from there; `GWCamOn` of the purchase page is called when the frame is ready. Change them together.
