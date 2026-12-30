// Drives the debug build on an emulator, against the live page. Usage: node run.mjs <app.apk> <folder for screenshots> [newer.apk: tests the update instead]
import { execFileSync as X } from 'node:child_process';
import fs from 'node:fs';
const [apk, dir, newer] = process.argv.slice(2), PK = 'in.gowelmart.gpscamera', res = [];
fs.mkdirSync(dir, { recursive: true });
const adb = (...a) => X('adb', a, { maxBuffer: 1e9 }), sh = c => adb('shell', c).toString(), nap = s => new Promise(r => setTimeout(r, s * 1000));
const shot = n => fs.writeFileSync(`${dir}/${n}.png`, adb('exec-out', 'screencap', '-p'));
const ok = (n, v, more = '') => { res.push([!!v, n]); console.log(v ? 'PASS' : 'FAIL', n, more); };
const ui = () => { try { sh('uiautomator dump /sdcard/u.xml'); return sh('cat /sdcard/u.xml'); } catch { return ''; } };
async function press(re, tries = 8) {
  for (; tries--;) { for (const m of ui().matchAll(/<node [^>]*>/g)) { const t = (m[0].match(/ text="([^"]*)"/) || [])[1], d = (m[0].match(/content-desc="([^"]*)"/) || [])[1]; if (re.test(t) || re.test(d)) { const [a, b, c, e] = m[0].match(/bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/).slice(1).map(Number); sh(`input tap ${(a + c) >> 1} ${(b + e) >> 1}`); return t || d; } } await nap(1); }
  return '';
}
const top = () => (sh('dumpsys activity activities').match(/(?:topResumedActivity|mResumedActivity)[^\n]*/) || [''])[0];
let sock, id = 0; const wait = {};
async function page() {
  const pid = sh(`pidof ${PK}`).trim(); adb('forward', 'tcp:9333', `localabstract:webview_devtools_remote_${pid}`);
  const L = await (await fetch('http://127.0.0.1:9333/json')).json(), t = L.find(p => p.type === 'page');
  sock?.close(); sock = new WebSocket(t.webSocketDebuggerUrl); await new Promise((a, b) => { sock.onopen = a; sock.onerror = b; });
  sock.onmessage = e => { const m = JSON.parse(e.data); if (wait[m.id]) wait[m.id](m); };
  return t.url;
}
const js = (e) => new Promise((a, b) => { const n = ++id, t = setTimeout(() => b(new Error('slow: ' + e)), 30000); wait[n] = m => { clearTimeout(t); m.result?.exceptionDetails ? b(new Error(JSON.stringify(m.result.exceptionDetails))) : a(m.result?.result?.value); }; sock.send(JSON.stringify({ id: n, method: 'Runtime.evaluate', params: { expression: e, awaitPromise: true, returnByValue: true, userGesture: true } })); });
const until = async (e, s = 30) => { for (; s-- > 0;) { if (await js(e)) return true; await nap(1); } return false; };
// a real finger tap on an element of the page
async function tap(sel) { const [x, y] = JSON.parse(await js(`(function(){var r=document.querySelector('${sel}').getBoundingClientRect();return JSON.stringify([(r.left+r.width/2)*devicePixelRatio,(r.top+r.height/2)*devicePixelRatio])})()`)), b = ui().match(/class="android.webkit.WebView"[^>]*bounds="\[(\d+),(\d+)\]/); sh(`input tap ${Math.round(x + (b ? +b[1] : 0))} ${Math.round(y + (b ? +b[2] : 0))}`); }
const saved = () => sh('ls /sdcard/Download/ 2>/dev/null').split(/\s+/).filter(f => /^GoWelMart-/.test(f));

async function main() {
  adb('logcat', '-G', '16M');
  adb('install', '-r', apk); adb('emu', 'geo', 'fix', '80.2501', '13.0601');
  sh(`am start -n ${PK}/.Main`); await nap(4); shot('01-first-question');
  for (let i = 0; i < 2; i++) { console.log('asked:', await press(/^(While using the app|Allow only while using the app)$/i)); await nap(2); }
  await nap(8); adb('emu', 'geo', 'fix', '80.2501', '13.0601'); console.log(await page(), await js('navigator.userAgent'));
  ok('installed-app mode', await js('navigator.standalone===true'));
  ok('camera picture', await until(`document.getElementById('v').videoWidth>0`), await js(`document.getElementById('v').videoWidth+'x'+document.getElementById('v').videoHeight`));
  console.log(await js(`JSON.stringify({ic:!!window.ImageCapture,mr:!!window.MediaRecorder,mp4:window.MediaRecorder&&MediaRecorder.isTypeSupported('video/mp4;codecs=avc1.42E01F,mp4a.40.2'),ve:!!window.VideoEncoder,perm:!!navigator.permissions,geo:'HTMLGeolocationElement' in window,wl:!!navigator.wakeLock,sw:!!navigator.serviceWorker})`));
  await until(`!/Finding|Looking/.test(document.getElementById('i2').textContent)`, 40); shot('02-camera');
  // photo
  await tap('#sh'); ok('photo made', await until(`!document.getElementById('vw').hidden && !document.getElementById('sr').disabled`, 45), await js(`document.getElementById('say').textContent`));
  await nap(3); shot('03-photo'); let F = saved(); ok('photo saved in Downloads', F.some(f => /jpg$/.test(f)), F.join(' '));
  if (F[0]) adb('pull', '/sdcard/Download/' + F[0], `${dir}/photo.jpg`);
  ok('in the gallery', /GoWelMart-/.test(sh('content query --uri content://media/external/images/media --projection _display_name')));
  await tap('#sr'); await nap(4); shot('04-share-menu'); ok('share menu without Signal', /Chooser|Resolver/i.test(top()), top()); sh('input keyevent BACK'); await nap(2);
  sh('input keyevent BACK'); await nap(2); ok('back closes the photo', await js(`document.getElementById('vw').hidden`) && top().includes(PK));
  // menu
  await tap('#mb'); await nap(1); shot('05-menu'); ok('no Install in the menu', !(await js(`/Install as app/.test(document.getElementById('mn').textContent)`)));
  sh('input keyevent BACK'); await nap(1); ok('back closes the menu', await js(`document.getElementById('mn').hidden`));
  // video
  await tap('#md [data-v="1"]'); await nap(3); console.log('asked:', await press(/^(While using the app|Allow only while using the app)$/i)); await nap(4);
  await js(`(function(){var M=window.MediaRecorder,L=window.GWLOG=[];window.MediaRecorder=function(s,o){var m=new M(s,o);L.push(o.mimeType);['start','stop','error'].forEach(function(k){m.addEventListener(k,function(e){L.push(k+(e.error?' '+e.error.name+' '+e.error.message:''))})});return m};MediaRecorder.isTypeSupported=function(k){return M.isTypeSupported(k)}})()`);
  let streams = '';
  // the emulator's H.264 encoder can fail although the browser offers it: then once more with the next kind
  for (let i = 0; i < 2 && !/Video:/.test(streams); i++) {
    if (i) { await js(`localStorage.setItem('gwcam_novid','video/mp4;codecs=avc1,mp4a.40.2|video/mp4;codecs=avc1.42E01F,mp4a.40.2|video/mp4;codecs=avc1.42E01F,opus|video/webm;codecs=h264,opus|video/mp4')`); sh('input keyevent BACK'); await nap(3); }
    const had = saved(); await until(`!document.getElementById('sh').disabled`); await tap('#sh'); await nap(7); shot('06-recording' + i); const t = await js(`document.getElementById('rt').textContent`); if (await js(`document.getElementById('vw').hidden`)) await tap('#sh');
    await until(`!document.getElementById('vw').hidden && !document.getElementById('sr').disabled`, 90); await nap(5); shot('07-video' + i);
    F = saved().filter(f => /mp4$|webm$/.test(f) && !had.includes(f)); if (F[0]) { adb('pull', '/sdcard/Download/' + F[0], `${dir}/video${i}.mp4`); try { streams = X('sh', ['-c', `ffprobe -hide_banner ${dir}/video${i}.mp4 2>&1`]).toString().split('\n').filter(l => /Stream|Duration/.test(l)).join(' '); } catch (e) { streams = String(e.stdout); } }
    console.log('video', i, t, F.join(' '), streams, await js(`JSON.stringify(window.GWLOG)`), await js(`document.getElementById('say').textContent`));
  }
  if (/Video:/.test(streams) || !/encoding failed/.test(await js(`JSON.stringify(window.GWLOG)`))) ok('video with picture saved in Downloads', /Video:/.test(streams)); else console.log('SKIP picture of the video: this virtual phone has no working encoder'); ok('video has sound', /Audio:/.test(streams));
  sh('input keyevent BACK'); await nap(1); await tap('#md [data-v="0"]'); await nap(4);
  // phone's own camera: only the hand-over
  await tap('#mb'); await nap(1); await tap('#mn input[data-own]'); await nap(6); shot('08-own-camera'); ok('phone\'s own camera opens', /camera/i.test(top().replace(PK, '')), top());
  for (const r of [/^(While using the app|Next|NEXT|Allow|Got it|Skip|No thanks)$/i]) for (let i = 0; i < 3; i++) if (!(await press(r, 1))) break;
  await nap(1); await press(/^(Shutter|Take photo|Shutter button)$/i, 2); await nap(4); shot('09-own-taken'); await press(/^(Done|OK|Confirm)$/i, 2); await nap(8); shot('10-own-result');
  ok('own-camera photo comes back', await js(`!document.getElementById('vw').hidden`), top());
  for (let i = 0; i < 3 && (!top().includes(PK) || !(await js(`document.getElementById('vw').hidden && document.getElementById('mn').hidden`).catch(() => false))); i++) { sh('input keyevent BACK'); await nap(1); }
  // other addresses leave the app
  await js(`setTimeout(function(){location.href='https://example.com/'},50),1`); await nap(4); ok('other sites open outside', !top().includes(PK) || /camera\//.test(await js('location.href')), top()); sh(`am start -n ${PK}/.Main`); await nap(3); ok('camera page still there', /\/camera\//.test(await js('location.href')));
  // real Signal
  if (process.env.SIGNAL) { adb('install', process.env.SIGNAL); sh('monkey -p org.thoughtcrime.securesms -c android.intent.category.LAUNCHER 1'); await nap(10); sh(`am start -n ${PK}/.Main`); await nap(3); await tap('#th'); await nap(2); await tap('#sr'); await nap(6); shot('13-signal'); ok('one photo goes straight to Signal', /thoughtcrime/.test(top()), top());
    sh('am force-stop org.thoughtcrime.securesms'); sh(`am start -n ${PK}/.Main`); await nap(2); await tap('#se'); await nap(1); await js(`(function(){var b=document.querySelectorAll('#row button');for(var i=0;i<b.length;i++)if(!/on/.test(b[i].className))b[i].click()})()`); await nap(1); await tap('#sr'); await nap(6); shot('14-signal-several'); ok('several go straight to Signal', /thoughtcrime/.test(top()), top());
    sh('am force-stop org.thoughtcrime.securesms'); }
  // no internet
  sh('cmd connectivity airplane-mode enable'); sh(`am force-stop ${PK}`); await nap(2); sh(`am start -n ${PK}/.Main`); await nap(10); shot('15-no-internet'); await page(); ok('opens without internet', await until(`document.getElementById('v').videoWidth>0`)); sh('cmd connectivity airplane-mode disable');
}
const code = () => +(sh(`dumpsys package ${PK}`).match(/versionCode=(\d+)/) || [])[1], sees = async (re, s = 20) => { for (; s-- > 0;) { if (re.test(ui())) return true; await nap(1); } return false; };
async function update() {
  const www = `${dir}/www`; fs.mkdirSync(www, { recursive: true }); fs.copyFileSync(newer, `${www}/app.apk`);
  const sum = X('sha256sum', [newer]).toString().slice(0, 64), put = o => fs.writeFileSync(`${www}/version.json`, JSON.stringify({ code: 2, min: 2, name: '1.1', apk: 'app.apk', sha256: sum, ...o }));
  const http = await import('node:http'); const srv = http.createServer((q, a) => { try { const b = fs.readFileSync(www + '/' + q.url.split('?')[0].replace(/[^a-z.]/g, '')); console.log('  site:', q.url.split('?')[0]); a.writeHead(200, { 'Content-Length': b.length }); a.end(b); } catch { a.writeHead(404); a.end(); } }).listen(8000);
  const open = async () => { sh(`am force-stop ${PK}`); sh(`am start -n ${PK}/.Main`); await nap(4); };
  adb('install', '-r', apk); for (const p of ['CAMERA', 'ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION']) sh(`pm grant ${PK} android.permission.${p}`);
  await open(); await nap(6); ok('no version file on the site: camera works', !/Update needed|New version/.test(ui()));
  const oldW = /One update is needed/.test(ui()); if (oldW) { shot('19-old-webview'); console.log('old WebView: message shown'); } else await page();
  if (!oldW) { await js(`localStorage.setItem('test-kept','yes')`); await until(`!document.getElementById('sh').disabled`); await tap('#sh'); await until(`!document.getElementById('sr').disabled&&!document.getElementById('vw').hidden`, 45); await nap(3); }
  put({ min: 1 }); await open(); ok('small update is only offered', await sees(/New version/) && /Later/.test(ui())); shot('20-offered'); await press(/^Later$/); await nap(1); ok('Later goes on to the camera', !/New version/.test(ui())); await open(); await nap(4); ok('not asked again the same day', !/New version/.test(ui()));
  put({ sha256: '0'.repeat(64) }); await open(); ok('needed update covers the camera', await sees(/Update needed/) && !/Later/.test(ui())); shot('21-needed'); sh('input keyevent BACK'); await nap(2); sh(`am start -n ${PK}/.Main`); await nap(2); ok('back does not get past it', /Update needed/.test(ui()));
  await press(/^Update now$/); ok('asks for the switch', await sees(/One switch first/)); shot('22-switch'); await press(/^Open the switch$/); await nap(3); shot('23-setting'); await press(/^Allow from this source$/); await nap(2); sh('input keyevent BACK');
  ok('wrong file is refused', await sees(/The update did not work/)); shot('24-refused'); await press(/^Use the camera for now$/); await nap(1); ok('then the camera can be used', !/did not work/.test(ui()) && code() === 1);
  put({}); await open(); await sees(/Update needed/); await press(/^Update now$/); await nap(4); shot('25-installing'); const q = await press(/^(Update|Install)$/i, 6); console.log('Android asked:', q || 'nothing'); for (let i = 0; i < 20 && code() !== 2; i++) await nap(1); await nap(2); shot('26-after');
  ok('updated to version 2', code() === 2, 'version ' + code()); await open(); await nap(5); ok('no question any more', !/Update needed|New version/.test(ui())); if (oldW) { srv.close(); return; } await page(); ok('settings kept', await js(`localStorage.getItem('test-kept')==='yes'`)); await tap('#th'); await nap(2); shot('27-kept'); ok('photo kept', await js(`!document.getElementById('vw').hidden && document.querySelectorAll('#row button').length===1`));
  srv.close();
}
// how the position behaves on a first start, three times
async function place() {
  // first start without internet, which then comes
  adb('install', '-r', apk); for (const p of ['CAMERA', 'ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION']) sh(`pm grant ${PK} android.permission.${p}`); sh('cmd connectivity airplane-mode enable'); await nap(2); sh(`am start -n ${PK}/.Main`);
  ok('first start without internet says so', await sees(/No internet/)); shot('29-no-internet'); sh('cmd connectivity airplane-mode disable'); ok('goes on by itself when it is there', await sees(/Take photo/, 40));
  const ask = () => js(`new Promise(function(ok){navigator.geolocation.getCurrentPosition(function(g){ok('got '+g.coords.latitude+' r'+g.coords.accuracy)},function(e){ok('error '+e.code+' '+e.message)},{enableHighAccuracy:true,maximumAge:0,timeout:12000})})`);
  for (let i = 0; i < 3; i++) {
    try { adb('uninstall', PK); } catch { } adb('install', '-r', apk); console.log('enabled:', sh('cmd location is-location-enabled').trim()); sh(`am start -n ${PK}/.Main`); await nap(3);
    for (let k = 0; k < 2; k++) { console.log('asked:', await press(/^(While using the app)$/i)); await nap(2); }
    await nap(4); adb('emu', 'geo', 'fix', '80.2501', '13.0601'); await page(); const t = () => js(`document.getElementById('lc').hidden+' '+document.getElementById('i2').textContent`);
    console.log(i, 'page:', await t()); console.log(i, 'asked by hand:', await ask()); await nap(3); console.log(i, 'page:', await t()); await shot('30-place' + i);
    sh('input keyevent HOME'); await nap(2); sh(`am start -n ${PK}/.Main`); await nap(5); const e = await t(); ok('first start ' + (i + 1) + ' finds the place', /^true .*Chennai/.test(e), e);
  }
  sh('cmd location set-location-enabled false'); console.log('enabled:', sh('cmd location is-location-enabled').trim()); await nap(1); console.log('off, asked by hand:', await ask());
  sh(`am force-stop ${PK}`); sh(`am start -n ${PK}/.Main`); await nap(8); await page(); ok('card when location is off', await until(`!document.getElementById('lc').hidden`, 20)); shot('31-off'); await tap('#lc .go').catch(e => console.log(String(e))); await nap(4); shot('32-switch'); ok('its button opens the switch', /settings/i.test(top()), top());
  sh('cmd location set-location-enabled true'); sh('input keyevent BACK'); await nap(2); adb('emu', 'geo', 'fix', '80.2501', '13.0601'); ok('place found after switching on', await until(`/Chennai/.test(document.getElementById('i2').textContent)&&document.getElementById('lc').hidden`, 30)); shot('33-on');
}
(newer === 'place' ? place() : newer ? update() : main()).catch(e => { ok('ran to the end', false, e.stack); try { shot('99-stopped'); } catch { } }).finally(() => { fs.writeFileSync(`${dir}/log.txt`, Buffer.concat([adb('logcat', '-d', '-b', 'crash'), adb('logcat', '-d', '-s', 'ActivityTaskManager:I', 'AndroidRuntime:E'), adb('logcat', '-d', '-t', '6000')])); const bad = res.filter(r => !r[0]); console.log(`${res.length - bad.length} of ${res.length} passed`); process.exit(bad.length ? 1 : 0); });
