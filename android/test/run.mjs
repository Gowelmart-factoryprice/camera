// Drives the debug build on an emulator, against the live page. Usage: node run.mjs <app.apk> <folder for screenshots> [newer.apk: tests the update instead]
import { execFileSync as X } from 'node:child_process';
import fs from 'node:fs';
const [apk, dir, newer] = process.argv.slice(2), TEAM = process.env.TEAM || '', PK = TEAM ? 'in.gowelmart.' + { p: 'purchase', q: 'warehouse', s: 'stock' }[TEAM] : 'in.gowelmart.gpscamera', ACT = PK + '/in.gowelmart.gpscamera.Main', res = [];
fs.mkdirSync(dir, { recursive: true });
const adb = (...a) => X('adb', a, { maxBuffer: 1e9 }), sh = c => adb('shell', c).toString(), nap = s => new Promise(r => setTimeout(r, s * 1000));
const shot = n => fs.writeFileSync(`${dir}/${n}.png`, adb('exec-out', 'screencap', '-p'));
const ok = (n, v, more = '') => { res.push([!!v, n]); console.log(v ? 'PASS' : 'FAIL', n, more); };
const dump = () => { try { sh('uiautomator dump /sdcard/u.xml'); return sh('cat /sdcard/u.xml'); } catch { return ''; } };
// the virtual phone's own home screen sometimes hangs, and its question covers the app: only that question is closed, never one about our app
const ui = () => { let u = dump(); for (let i = 0; i < 4 && /(Launcher|System UI|Google|Chrome)[^"]* (isn.t responding|keeps stopping)/.test(u); i++) { const b = u.match(/text="(?:Wait|Close app)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]/); if (!b) break; console.log('the virtual phone itself hangs:', (u.match(/text="([^"]*(?:responding|stopping))"/) || [])[1]); sh(`input tap ${(+b[1] + +b[3]) >> 1} ${(+b[2] + +b[4]) >> 1}`); u = dump(); } return u; };
async function press(re, tries = 8) {
  for (; tries--;) { for (const m of ui().matchAll(/<node [^>]*>/g)) { const t = (m[0].match(/ text="([^"]*)"/) || [])[1], d = (m[0].match(/content-desc="([^"]*)"/) || [])[1]; if (re.test(t) || re.test(d)) { const [a, b, c, e] = m[0].match(/bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/).slice(1).map(Number); sh(`input tap ${(a + c) >> 1} ${(b + e) >> 1}`); return t || d; } } await nap(1); }
  return '';
}
const top = () => (sh('dumpsys activity activities').match(/(?:topResumedActivity|mResumedActivity)[^\n]*/) || [''])[0];
let sock, id = 0; const wait = {};
async function page() {
  // the virtual phone's Google services sometimes restart and Android then closes every app that used their fonts: open it again. A crash of the app itself still counts
  try { sh(`pidof ${PK}`); } catch { const c = adb('logcat', '-d', '-b', 'crash').toString(); if (c.includes(PK)) throw new Error('the app crashed: ' + c.slice(-1500)); console.log('Android had closed the app, opened again'); sh(`am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n ${ACT}`); await nap(4); }
  const pid = sh(`pidof ${PK}`).trim(); adb('forward', 'tcp:9333', `localabstract:webview_devtools_remote_${pid}`);
  let t; for (let i = 0; i < 10 && !t; i++) { try { t = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(p => p.type === 'page' && !/^(about:blank|data:)/.test(p.url)); } catch { } if (!t) await nap(2); }      // a slow virtual phone is not ready at once
  sock?.close(); sock = new WebSocket(t.webSocketDebuggerUrl); await new Promise((a, b) => { sock.onopen = a; sock.onerror = b; });
  sock.onmessage = e => { const m = JSON.parse(e.data); if (m.method === 'Fetch.requestPaused') sheet(m.params); if (wait[m.id]) wait[m.id](m); };
  if (TEAM && TEAM !== 's') cdp('Fetch.enable', { patterns: [{ urlPattern: 'https://script.google.com/*' }] });
  return t.url;
}
const js = (e) => new Promise((a, b) => { const n = ++id, t = setTimeout(() => b(new Error('slow: ' + e)), 30000); wait[n] = m => { clearTimeout(t); m.result?.exceptionDetails ? b(new Error(JSON.stringify(m.result.exceptionDetails))) : a(m.result?.result?.value); }; sock.send(JSON.stringify({ id: n, method: 'Runtime.evaluate', params: { expression: e, awaitPromise: true, returnByValue: true, userGesture: true } })); });
const until = async (e, s = 30) => { for (; s-- > 0;) { if (await js(e)) return true; await nap(1); } return false; };
// a real finger tap on an element of the page
async function tap(sel) { await until(`!!document.querySelector('${sel}')`, 15); const [x, y] = JSON.parse(await js(`(function(){var r=document.querySelector('${sel}').getBoundingClientRect();return JSON.stringify([(r.left+r.width/2)*devicePixelRatio,(r.top+r.height/2)*devicePixelRatio])})()`)), b = ui().match(/class="android.webkit.WebView"[^>]*bounds="\[(\d+),(\d+)\]/); sh(`input tap ${Math.round(x + (b ? +b[1] : 0))} ${Math.round(y + (b ? +b[2] : 0))}`); }
const saved = () => sh('ls /sdcard/Download/ 2>/dev/null').split(/\s+/).filter(f => /^GoWelMart-/.test(f));

const cdp = (method, params) => sock.send(JSON.stringify({ id: ++id, method, params }));
// a made-up purchase Sheet: nothing of the test reaches the real one, and no real link is used
const LINK = 'AKfycbTESTTESTTESTTESTTEST.' + 'ab12'.repeat(8), LINK2 = 'AKfycbOTHEROTHEROTHER.' + 'cd34'.repeat(8); let own = null, refuse = '', side = TEAM, heard = () => { };
const day = new Date(Date.now() + 198e5).toISOString().slice(0, 10);
function sheet(p) {
  const u = new URL(p.request.url); let b = {}; try { b = JSON.parse(p.request.postData || '{}'); } catch { } let o = { ok: false }; heard(b);
  if (u.searchParams.get('p')) o = refuse || !(u.pathname.includes(LINK.split('.')[0]) && b.tok === LINK.split('.')[1]) ? { ok: false, error: refuse || 'bad link' } : b.action === 'list' ? { ok: true, side, view: 1, many: 1, qc: 1, set: { pl: [] }, today: day, from: '2026-12-01', start: '2026-12-01', all: 2, names: { hw: ['TESTER'], qp: ['TESTER'] }, note: '', rows: ['901', '902'].map((s, i) => ({ s, d: day, mr: 'MR' + s, sup: 'TEST SUPPLIER ' + (i + 1), q: String(5 + i), t: '10:2' + i + ':00', rp: 'TESTER', v: side === 'q' ? { qd: '', qt: '', qp: '', qs: '', st: '', nt: '' } : { hd: '', ht: '', hw: '', cm: '' } })) }
    : b.action === 'items' ? { ok: true, one: '', from: '2026-12-01', I: { 901: [['1', 'CODE1', 'TEST PHONE 8GB 128GB', 5]], 902: [['2', 'CODE2', 'TEST CABLE', 6]] }, K: {}, at: Date.now() } : { ok: true, side };
  if (own && b.action) { const x = own(b); if (x) o = x; }
  cdp('Fetch.fulfillRequest', { requestId: p.requestId, responseCode: 200, responseHeaders: [{ name: 'Access-Control-Allow-Origin', value: '*' }, { name: 'Content-Type', value: 'application/json' }], body: Buffer.from(JSON.stringify(o)).toString('base64') });
}
async function team() {
  const scheme = 'gowelmart-' + PK.split('.').pop(), start = async () => { sh(`am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n ${ACT}`); await nap(3); }, view = async l => { sh(`am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d '${scheme}://link/${l}' ${PK}`); await nap(3); };
  const list = () => until(`/MR90[13]/.test(document.body.innerText)`, 25), again = async () => { await page(); await js('location.reload(),1').catch(() => 0); await nap(3); return list(); };
  adb('logcat', '-G', '16M'); adb('install', '-r', apk); await start(); const first = await sees(/Open your link once|One update is needed/); shot('40-first');
  if (/One update is needed/.test(ui())) { ok('phone with an old WebView is told to update it', /Open Play Store/.test(ui())); return; }
  ok('first start asks for the link', first);
  const part = process.env.PART || 'link photo update';
  if (part.includes('link')) { await press(/^Paste the link$/); await nap(2); ok('without a copied link nothing happens', /Open your link once/.test(ui())); }
  if (part.includes('scan')) {      // the virtual phone's camera looks at test/qr.png: the made-up link the way the Sheet shows it, with a one-time ticket
    let sent = ''; heard = b => { if (b.t) sent = b.t; };
    shot('55-choices'); await press(/^Scan QR code$/); console.log('asked:', await press(/^(While using the app|Only this time)$/i, 5)); await nap(3); shot('56-scan'); ok('the scan goes on to the page', await sees(/MR901|Purchase list|Reload the list/, 25) && !/Point the camera/.test(ui())); await nap(3); shot('57-after-scan'); await page(); ok('the scanned link is the right one', await js(`localStorage.gwq_link==='${LINK}'`)); ok('the ticket was handed to the page', await js(`(localStorage.gwq_tk||'').indexOf('0f3c0f3c')>0||location.href.indexOf('0f3c0f3c')>0`) || sent); ok('the list is there', await again());
    sh(`am force-stop ${PK}`); await start(); ok('still signed in after closing', await again());
    sh(`am start -a in.gowelmart.CHANGE_LINK -n ${ACT}`); await nap(2); await press(/^Scan QR code$/); await nap(1); sh('input keyevent BACK'); await nap(2); shot('58-back'); console.log('after back:', /Point the camera/.test(ui()) ? 'still scanning' : 'closed');
    sh(`pm revoke ${PK} android.permission.CAMERA`); await nap(1); return;
  }
  await view(LINK); ok('link from the download page: asks no more', !/Open your link once/.test(ui())); ok('the list is there', await again()); shot('41-list');
  if (part.includes('link')) {
  ok('page knows the app', await js(`navigator.standalone===true&&document.getElementById('ins').hidden`)); console.log('light / dark:', await js(`document.documentElement.dataset.theme`));
  const bars = () => (sh('dumpsys window').match(/mCurrentAppearance[^\n]*|LIGHT_STATUS_BARS/g) || []).join(' '), px = () => { const b = adb('exec-out', 'screencap'), w = b.readUInt32LE(0), o = b.length - w * b.readUInt32LE(4) * 4, i = o + (w * 20 + 540) * 4; return b.subarray(i, i + 3).toString('hex'); };
  for (const [t, c] of [['dark', '0b1220'], ['light', 'f4f6f9'], ['dark', '0b1220']]) { for (let i = 0; i < 2 && await js(`document.documentElement.dataset.theme`) !== t; i++) { await tap('#th'); await nap(2); } shot('41-' + t); ok(`${t} page, ${t} bar`, px() === c, px() + ' ' + bars().slice(0, 100)); ok(`and light signs only on dark`, /LIGHT_STATUS_BARS/.test(bars()) === (t === 'light')); }
  sh(`am force-stop ${PK}`); await start(); shot('41-dark-again'); for (let i = 0; i < 10 && px() !== '0b1220'; i++) await nap(.5); ok('dark is kept', px() === '0b1220', px()); ok('still signed in after closing', await again());
  await view(LINK2); ok('another link asks first', /Change to another link/.test(ui())); shot('42-other-link'); await press(/^Keep the old one$/); ok('keeps the old one', await again());
  await js(`navigator.clipboard.writeText('Your link: https://gowelmart-factoryprice.github.io/x/qc/#${LINK}')`); await nap(1); sh(`am start -a in.gowelmart.CHANGE_LINK -n ${ACT}`); await nap(2); ok('Change the link', /Change the link/.test(ui())); await press(/^Paste the link$/); await nap(3); ok('pasted link works', !/Paste the link/.test(ui()) && await again());
  refuse = 'bad link'; await js('location.reload(),1'); ok('a stopped link is told', await sees(/This link has stopped/)); shot('43-stopped'); refuse = ''; await press(/^Back$/); ok('and goes on when it works again', await again());
  }
  if (part.includes('line')) {      // barcode only: the red line of 1.8 on test/kinds.png, five level kinds of barcodes one below the other and an upright one beside them
    const hang = f => adb('emu', 'virtualscene-image', 'wall', new URL('./' + f, import.meta.url).pathname), all = ['ROW-ONE-1', '8901234567890', '0012345678', 'SHELF 42', 'BIN93A', 'UP7'];
    sh(`pm grant ${PK} android.permission.CAMERA`); await start(); await again();
    await js(`window.EY={s:[],n:0,c:{},m:[]};window.GWCodesOn=function(id,c,i){var e=window.EY;e.n++;e.i=i;e.l=c;e.m.push(i.ms);var y=i.line;if(y>=0)c.forEach(function(x,k){var q=x[5],a=Math.min(q[1],q[3],q[5],q[7]),b=Math.max(q[1],q[3],q[5],q[7]);if(a-.004<=y&&b+.004>=y){if(k&&!e.ok)e.late=(e.late||0);e.c[x[0]]=[x[1],a,b,y,k,e.n]}else if(!k&&c.length>1&&c.some(function(z){var q=z[5];return Math.min(q[1],q[3],q[5],q[7])<=y-.01&&Math.max(q[1],q[3],q[5],q[7])>=y+.01}))e.bad=(e.bad||0)+1})};window.GWTextOn=function(id,l,i){window.EY.x=[l,i]};window.GWCamState=function(id,s,m){window.EY.s.push(id+' '+s+' '+JSON.stringify(m||{}))},1`);
    hang('kinds.png'); await js(`GWScanCamApp.open(1,12,90,innerWidth-24,330,{r:18,light:true}),1`); ok('open', await until(`/1 up/.test(window.EY.s.join())`, 25)); await nap(5);
    await js('window.EY.n=0,window.EY.m=[],1'); await nap(6); console.log('LOAD without the line: pictures a second', await js('(window.EY.n/6).toFixed(1)'), 'middle ms', await js('window.EY.m.sort(function(a,b){return a-b})[window.EY.m.length>>1]'), 'corners there:', await js('!window.EY.l.length||window.EY.l[0][5].length===8'));
    await js('GWScanCamApp.line(.5),1'); ok('the line is told in every picture', await until('window.EY.i&&window.EY.i.line===.5', 10), await js('JSON.stringify(window.EY.i)')); shot('a0-line');
    await js('window.EY.n=0,window.EY.m=[],1'); await nap(6); console.log('LOAD with the line: pictures a second', await js('(window.EY.n/6).toFixed(1)'), 'middle ms', await js('window.EY.m.sort(function(a,b){return a-b})[window.EY.m.length>>1]'));
    for (let y = .05; y < .96; y += .025) { await js(`window.EY.n=0,GWScanCamApp.line(${y.toFixed(3)}),1`); await until('window.EY.n>4', 6); }
    const C = JSON.parse(await js('JSON.stringify(window.EY.c)')); console.log('crossed:', JSON.stringify(C)); ok('every kind is read when the line crosses it', all.every(k => C[k]), Object.keys(C).join()); ok('nothing else', Object.keys(C).every(k => all.includes(k)), Object.keys(C).join()); ok('a crossed code comes first', !await js('window.EY.bad'), await js('window.EY.bad||0'));
    const mid = k => (C[k][1] + C[k][2]) / 2, top0 = +(ui().match(/class="android.webkit.WebView"[^>]*bounds="\[(\d+),(\d+)\]/) || [0, 0, 0])[2], dp = await js('devicePixelRatio'), Y = f => Math.round(top0 + (90 + 330 * f) * dp), X = Math.round(150 * dp);
    if (C['ROW-ONE-1'] && C['BIN93A']) {
      await js(`GWScanCamApp.line(${mid('ROW-ONE-1')}),1`); await nap(3); ok('the first code', await js(`(window.EY.l[0]||[])[0]`) === 'ROW-ONE-1', await js('JSON.stringify(window.EY.l)')); await js('window.EY.s=[],1');
      sh(`input swipe ${X} ${Y(mid('ROW-ONE-1'))} ${X} ${Y(mid('BIN93A'))} 900`); await nap(3); const st = await js('window.EY.s.join(" | ")'); ok('a finger moves the line, and the page is told', /1 line .*"end":false.*1 line .*"end":true/.test(st), st.slice(0, 400)); ok('the code under the new place', await js(`(window.EY.l[0]||[])[0]`) === 'BIN93A', await js('JSON.stringify([window.EY.i.line,window.EY.l])')); shot('a1-moved');
      await js('window.EY.s=[],1'); sh(`input tap ${X} ${Y(mid('SHELF 42'))}`); await nap(3); ok('a tap puts the line there', /"end":true/.test(await js('window.EY.s.join()')) && await js(`(window.EY.l[0]||[])[0]`) === 'SHELF 42', await js('JSON.stringify([window.EY.s,window.EY.i.line,window.EY.l])'));
      await js(`GWScanCamApp.place(1,12,60,innerWidth-24,420,{r:18,light:true,line:${mid('0012345678')}}),1`); await nap(3); ok('another size keeps reading at the line', await js(`(window.EY.l||[]).length`) > 0 && await js('window.EY.i.line') > 0, await js('JSON.stringify([window.EY.i.line,window.EY.l])')); shot('a2-size');
    }
    // a shorter line between two codes that stand side by side: only the one over it comes first
    if (C['UP7'] && C['0012345678']) { await js(`GWScanCamApp.place(1,12,90,innerWidth-24,330,{r:18,light:true}),1`); for (const [a, b, k] of [[.6, .85, 'UP7'], [.1, .5, '0012345678'], [0, 1, '']]) { await js(`GWScanCamApp.line(${mid('0012345678')},${a},${b}),1`); await nap(1); const got = {}; for (let i = 0; i < 12; i++) { const t = await js(`(function(){var x=window.EY.l&&window.EY.l[0],q=x&&x[5],y=window.EY.i.line;return q&&Math.min(q[1],q[3],q[5],q[7])<=y+.004&&Math.max(q[1],q[3],q[5],q[7])>=y-.004?x[0]:''})()`); got[t] = (got[t] || 0) + 1; await nap(.3); } if (k) ok(`the line from ${a} to ${b}`, got[k] > 0, JSON.stringify(got)); else console.log('whole line:', JSON.stringify(got)); shot('a2-short' + a); } }
    await js('window.EY.x=0,GWScanCamApp.read(1),1'); ok('no print with the line', await until('window.EY.x', 5) && await js('window.EY.x[0].length===0&&window.EY.x[1].line>=0'));
    await js('GWScanCamApp.line(-1),window.EY.x=0,1'); ok('off: as before', await until('window.EY.i.line===undefined', 8)); hang('label.png'); await nap(2); let t = ''; for (let i = 0; i < 5 && !/TESTPHONE/.test(t); i++) { await js('window.EY.x=0,GWScanCamApp.read(1),1'); await until('window.EY.x', 25); t = await js('JSON.stringify(window.EY.x)'); } ok('and print is read again', /TESTPHONE/.test(t), t.slice(0, 200)); shot('a3-off');
    console.log(sh('logcat -d -s GoWelMart').split('\n').filter(x => / line|picture:/.test(x)).slice(0, 8).join('\n')); await js('GWScanCamApp.close(1),1'); await nap(2);
    // the live page's own switch: Test camera, "Barcode only", a tap on the picture, and the code stands there
    hang('kinds.png'); await js('location.reload(),1').catch(() => 0); await nap(4); await again(); { const o = JSON.parse(fs.readFileSync(new URL('./office/run.json', import.meta.url))).open[0]; await until(`!!document.querySelector(${JSON.stringify(o)})`, 20); await js(`document.querySelector(${JSON.stringify(o)}).click(),1`); await until('!!window.GWBox', 25); } await js('GWBox.open(),1'); ok('Test camera of the page', await until(`!!document.getElementById('gbl')`, 15)); await nap(8); await js(`document.getElementById('gbl').click(),1`); await nap(3); shot('a4-page');
    const R = JSON.parse(await js(`(function(){var r=document.querySelector('.gwv').getBoundingClientRect();return JSON.stringify([r.left,r.top,r.width,r.height])})()`)), seen = []; for (let f = .1; f < .95; f += .07) { sh(`input tap ${Math.round((R[0] + R[2] * .2) * dp)} ${Math.round(top0 + (R[1] + R[3] * f) * dp)}`); await nap(2); const u = await js(`(document.getElementById('gbr')||{}).innerText||''`), k = all.find(x => u.includes(x)); if (k && !seen.includes(k)) { seen.push(k); console.log('page:', u.replace(/\s+/g, ' ').slice(0, 160)); } }
    ok('"Barcode only" of the page gives the codes under the line', seen.length > 1, seen.join()); shot('a5-page'); return;
  }
  if (part.includes('order')) {      // orders in which the details of one box could go to the next one, in "Scan for the PC" and in Scan QC, with the live page
    const at = new URL('./office/', import.meta.url).pathname, plan = JSON.parse(fs.readFileSync(at + 'run.json')); own = (await import(at + 'sheet.mjs')).answer;
    const hang = f => adb('emu', 'virtualscene-image', 'wall', `${at}labels/${f}.png`), A = /REDMI|6\/128|MIST/i, B = /VIVO[^|]*\|8\/128\|SILK ?GREEN/i; hang('box01');
    sh(`pm grant ${PK} android.permission.CAMERA`); await start(); await again(); await until(`!!document.querySelector(${JSON.stringify(plan.open[0])})`, 20); await js(`document.querySelector(${JSON.stringify(plan.open[0])}).click(),1`); ok('the PC page part is there', await until('!!(window.GWPcs&&window.GWPipe)', 20));
    // what the PC would be told, ten times a second, every different state once
    await js(`GWQ.put('gwq_pcr','abcdefghij0123456789.abcdefghijklmnopqrstuv'),GWPcs.open(),window.LG=[],setInterval(function(){var o=GWPcs.test.told(),t=o?[(o.r||[]).join('+'),o.nm||'',o.v||'',o.c||'',o.s,o.ask?'asks':''].join('|'):'-';if(LG[LG.length-1]!==t)LG.push(t)},100),1`);
    await js(`(function(){var A=window.TX=[],z=Date.now(),t=window.GWTextOn,r=GWScanCamApp.read;GWScanCamApp.read=function(i){A.push(Math.round((Date.now()-z)/100)/10+' asks');return r.call(this,i)};window.GWTextOn=function(k,l,i){var v=t.apply(this,arguments),n=GWBox.run.now();A.push(Math.round((Date.now()-z)/100)/10+' text '+i.ms+' '+(l||[]).map(function(x){return x[0]+' '+x[1]}).join(',').slice(0,90)+' -> '+JSON.stringify([n.name,n.variant,n.colour]).slice(0,260));return v}})(),1`);
    const log = async () => JSON.parse(await js('JSON.stringify(LG.splice(0))')), now = () => js(`(function(){var o=GWPcs.test.told();return o?[(o.r||[]).join('+'),o.nm||'',o.v||'',o.c||'',o.s].join('|'):'-'})()`), wait = async (re, s) => { let t = ''; for (const e = Date.now() + s * 1000; Date.now() < e; await nap(.2)) if (re.test(t = await now())) return [true, t]; return [false, t]; };
    const full = i => new RegExp(`^(?=.*${i})[\\d+]+\\|(VIVO Y91T 5G)?\\|8/128\\|SILK ?GREEN\\|`, 'i'), a1 = /^8699000110002\d+\+\d+\|(REDMI NOTE 95 5G)?\|6\/128\|MIST ?BLUE\|/i;      // the made-up names are not in the real item list, so the page may leave the name empty
    const r0 = await wait(a1, 100); ok('PC: box A whole', ...r0); let all = []; const see = async n => { const L = await log(); all.push(...L); console.log('STATES', n, L.slice(0, 14).join(' ; ').slice(0, 900)); console.log('TEXT', n, '\n  ' + (await js(`TX.splice(0).join('\\n  ')`)).slice(0, 3000)); };
    await see('A'); all = [];
    hang('imei17'); await nap(14); ok('PC: only the IMEI of B after A: B has no details of A', /^869900021003/.test(await now()) && !A.test(await now()), await now()); await see('only IMEI');
    hang('box01'); await wait(a1, 40); await nap(2); hang('front17'); await nap(9); hang('box17'); const r1 = await wait(full('869900021003406'), 45); ok('PC: front of B, then its label', ...r1); await see('front, label');
    hang('text01'); await nap(12); hang('imei18'); await nap(12); ok('PC: details of A without IMEI, then only the IMEI of B', /^869900021003/.test(await now()) && !A.test(await now()), await now()); await see('details, only IMEI');
    hang('box18'); const r2 = await wait(full('869900021003604'), 45); ok('PC: the whole label makes it right', ...r2); await see('label');
    const mix = all.filter(t => /^8699000210/.test(t) && A.test(t) || /^8699000110/.test(t) && /VIVO|8\/128|SILK/i.test(t)); ok('PC: never details of another box at an IMEI, not even for a moment', !mix.length, mix.join(' ; ')); console.log('asked "same box?":', all.filter(t => /asks/.test(t)).length); shot('a8-pc');
    sh('input keyevent BACK'); await nap(2); await again().catch(() => 0);
    // the same in Scan QC
    hang('box01'); await nap(2); for (const q of plan.open) { await until(`!!document.querySelector(${JSON.stringify(q)})`, 20); await js(`document.querySelector(${JSON.stringify(q)}).click(),1`); await nap(1); }
    const box = () => js(`((document.getElementById('srs')||{}).innerText||'').replace(/\\s+/g,' ')`), qc = async (re, s) => { let t = ''; for (const e = Date.now() + s * 1000; Date.now() < e; await nap(.2)) if (re.test(t = await box())) return [true, t.slice(0, 200)]; return [false, t.slice(0, 200)]; }, green = /^✓/;
    ok('QC: box A', ...await qc(/✓ REDMI NOTE 95 5G\(6\/128\)MISTBLUE-FR.*Box 1 of 6/, 100)); hang('imei17'); await nap(12); { const t = await box(); ok('QC: only the IMEI of B is not counted', !/✓ (VIVO|REDMI)[^]*Box [2-6]|✓ VIVO/.test(t), t.slice(0, 200)); }
    hang('box02'); ok('QC: box A2', ...await qc(/✓ REDMI NOTE 95 5G\(6\/128\)MISTBLUE-FR.*Box 2 of 6/, 45)); hang('front17'); await nap(9); hang('box17'); ok('QC: front of B, then its label', ...await qc(/✓ VIVO Y91T 5G\(8\/128\)SILKGREEN.*Box 1 of 4/, 45));
    hang('text01'); await nap(10); hang('imei18'); await nap(12); { const t = await box(); ok('QC: details of A, then only the IMEI of B: not counted, nothing wrong said', !/Box 2 of 4|Wrong/.test(t), t.slice(0, 200)); }
    hang('box18'); ok('QC: the whole label makes it right', ...await qc(/✓ VIVO Y91T 5G\(8\/128\)SILKGREEN.*Box 2 of 4/, 45)); shot('a9-qc');
    return;
  }
  if (/office|mix/.test(part)) {      // a whole made-up purchase with the real Scan QC page: the labels hang in front of the virtual phone one after the other (test/office)
    const at = new URL('./office/', import.meta.url).pathname, plan = JSON.parse(fs.readFileSync(at + 'run.json')); own = (await import(at + 'sheet.mjs')).answer;
    if (part.includes('mix')) {      // the same purchase with another product after every box, a counted box shown for a moment in between, and a pause in the middle
      const G = {}; for (const x of plan.steps) { const k = (x.what || '').match(/^(.*), piece \d/); if (k) (G[k[1]] = G[k[1]] || []).push(x); }
      const L = Object.values(G), M = []; for (let i = 0; L.some(g => g[i]); i++) for (const g of L) if (g[i]) M.push(g[i]);
      M.forEach((x, i) => { if (i > 5 && i % 2) x.first = M[i - 2].label; }); if (!part.includes('old')) M[9].pause = 1; plan.steps = M; plan.end = []; plan.check = '';
    }
    const poster = f => { const m = adb('emu', 'virtualscene-image', 'wall', `${at}labels/${f}`).toString().trim(); if (!/OK/.test(m)) console.log('poster:', m); }, box = () => js(`(document.getElementById('srs')||{}).innerText||''`), times = [];
    sh(`pm grant ${PK} android.permission.CAMERA`); await start(); await again(); poster(plan.steps[0].label);
    for (const q of plan.open) { await until(`!!document.querySelector(${JSON.stringify(q)})`, 20); await js(`document.querySelector(${JSON.stringify(q)}).click(),1`); await nap(1); }
    await nap(3); ok('the phone\'s own camera runs', /^Zoom$|content-desc="Zoom"/m.test(ui())); shot('a0-open');
    await js(`(function(){var A=window.LG=[],z=Date.now(),t=window.GWTextOn,r=GWScanCamApp.read;GWScanCamApp.read=function(i){A.push((Date.now()-z)+' asks');return r.call(this,i)};window.GWTextOn=function(k,l,i){A.push((Date.now()-z)+' text '+i.ms+' ms '+(l||[]).map(function(x){return x[0]+' '+x[1]}).join('|').slice(0,150));return t.apply(this,arguments)}})(),1`);
    for (const [i, p] of plan.steps.entries()) {
      if (p.pause) { adb('emu', 'virtualscene-image', 'wall', new URL('./blank.png', import.meta.url).pathname); let u = '', k = 0; for (; k < 18 && !/Tap to go on/.test(u); k++) { await nap(4); u = ui(); } ok('paused in the middle of the purchase', /Tap to go on/.test(u), k * 4 + ' s'); await nap(15); shot('a-pause'); ok('and the page still waits for it', /Tap to go on/.test(ui())); await press(/Tap to go on/, 3); }
      if (p.first) { poster(p.first); await nap(.8); }
      if (i) poster(p.label); const t0 = Date.now(), re = new RegExp(p.expect, 'i'); let t = ''; while (Date.now() - t0 < Math.max(40, p.wait || 0) * 1000 && !re.test(t = await box())) await nap(.1);
      const ms = Date.now() - t0; ok(`${p.label} ${p.what || ''}`, re.test(t), `${ms} ms: ${t.replace(/\s+/g, ' ').slice(0, 200)}`); if (re.test(t)) times.push(ms); if (!re.test(t) || i < 3 || p.shot) shot('a' + (i + 1) + '-' + p.label.replace(/\.png/, ''));
      if (i < 3) console.log('TEXT', p.label, await js(`window.LG.splice(0).join(' ; ')`));
      for (const q of [].concat(p.tap || [])) { const there = await until(`!!document.querySelector(${JSON.stringify(q)})`, p.tapwait || 10); if (there) await js(`document.querySelector(${JSON.stringify(q)}).click(),1`); else ok('button ' + q, false); await nap(.5); }
      if (p.then) { const u = await until(`new RegExp(${JSON.stringify(p.then)},'i').test((document.getElementById('srs')||{}).innerText||'')`, 15); ok('then ' + p.then, u, (await box()).replace(/\s+/g, ' ').slice(0, 200)); }
    }
    console.log('from hanging up the label to the answer, ms:', times.join(' ')); console.log('page:', await js(`(document.getElementById('stm')||{}).textContent`)); shot('b0-end');
    for (const q of plan.end || []) { await js(`document.querySelector(${JSON.stringify(q)})&&document.querySelector(${JSON.stringify(q)}).click(),1`); await nap(1); } if (plan.check) ok('at the end', await until(plan.check, 20), await js('document.body.innerText.slice(0,400)')); shot('b1-finished');
    return;
  }
  if (part.includes('eye')) {      // Scan QC with the phone's own camera; the virtual phone looks at test/label.png, a made-up box label
    const arm = () => js(`window.EY={s:[],n:0,c:{},t:[],i:null};window.GWCodesOn=function(id,c,i){var e=window.EY;e.n++;e.i=i;e.t.push(i.ms);if(!e.t0)e.t0=Date.now();e.t1=Date.now();c.forEach(function(x){e.c[x[0]]=x});e.most=Math.max(e.most||0,c.length);if(c.length)e.last=c};window.GWCamState=function(id,s,m){window.EY.s.push(id+' '+s+' '+JSON.stringify(m||{}))},1`);
    const box = `12,90,innerWidth-24,330`, st = () => js(`window.EY.s.join(' | ')`), busy = () => ((sh('dumpsys media.camera').match(/Active Camera Clients:([\s\S]*?)\]/) || [])[1] || '').includes(PK);
    const want = ['490154203237518', '356938035643809', '8901234567890', '001234122612', 'GOWELMART-TEST-QR'], good = `${JSON.stringify(want)}.every(function(k){return window.EY.c[k]})`;
    ok('the page finds the phone\'s own camera', await js(`window.GWScanCamApp&&GWScanCamApp.v()`) >= 1); await arm();
    await js(`GWScanCamApp.open(1,${box}),1`); await nap(10); ok('the page knows that the question is open', /^1 asking/.test(await st()), await st()); shot('90-asks');
    console.log('asked:', await press(/^(While using the app|Only this time)$/i, 4)); ok('the camera is there after a late answer', await until(`/1 up/.test(window.EY.s.join())`, 25), await st());
    const read = await until(good, 30); shot('91-open'); ok('all five codes of the label', read, await js(`JSON.stringify(window.EY.c)`)); console.log('most codes in one picture:', await js('window.EY.most'), 'formats:', await js(`Object.values(window.EY.c).map(function(x){return x[1]}).join()`));
    ok('positions are inside', await js(`Object.values(window.EY.c).every(function(x){return x[2]>0&&x[2]<1&&x[3]>0&&x[3]<1})`));
    await js(`window.EY.n=0;window.EY.t=[];window.EY.t0=0,1`); await nap(6); console.log('load', sh('cat /proc/loadavg').trim(), 'pictures a second:', await js(`(window.EY.n/((window.EY.t1-window.EY.t0)/1000)).toFixed(1)`), 'ms for one, middle:', await js(`window.EY.t.sort(function(a,b){return a-b})[window.EY.t.length>>1]`), await js('JSON.stringify(window.EY.i)'));
    for (let i = 0; i < 2; i++) { await js(`window.EY.x=0;window.GWTextOn=function(id,l,i){window.EY.x=1;window.EY.l=l;window.EY.xi=i};window.EY.n=0;window.EY.a=Date.now();GWScanCamApp.read(1),1`); ok('text is read', await until('window.EY.x', 20) && /TESTPHONE X15/.test(await js('JSON.stringify(window.EY.l)'))); shot('91-text' + i); console.log(await js(`JSON.stringify([window.EY.xi,window.EY.l,'pictures meanwhile '+window.EY.n])`)); }
    console.log(adb('emu', 'virtualscene-image', 'wall', new URL('./logo.png', import.meta.url).pathname).toString().trim()); await nap(3); await js(`window.EY.x=0;GWScanCamApp.read(1),1`); ok('a big tilted name on a dark lid is read', await until('window.EY.x', 25) && /NOVA\s*F7/i.test(await js('JSON.stringify(window.EY.l)')), await js('JSON.stringify([window.EY.xi,window.EY.l])')); shot('92-logo'); adb('emu', 'virtualscene-image', 'wall', new URL('./label.png', import.meta.url).pathname); await nap(2);
    await js(`GWScanCamApp.mark('#22c55e',2500),1`); shot('92-green');
    await js(`GWScanCamApp.place(1,12,-100,innerWidth-24,330),1`); await nap(1); shot('93-cut'); await js(`GWScanCamApp.place(1,0,0,0,0),1`); await nap(1); shot('94-hidden');
    await js(`GWScanCamApp.place(1,${box}),1`); await nap(1); const b = ui().match(/class="android.webkit.WebView"[^>]*bounds="\[(\d+),(\d+)\]/), dp = await js('devicePixelRatio'); sh(`input tap ${Math.round(180 * dp)} ${Math.round(+(b ? b[2] : 0) + 250 * dp)}`); shot('95-aim');
    const z0 = (ui().match(/text="([\d.]+x)"/) || [])[1]; for (const z of ['a', 'b', 'c', 'd']) { await press(/^Zoom$/, 3); await nap(1); shot('96-zoom-' + z); } ok('zoom button goes round', !!z0 && ui().includes(`text="${z0}"`), z0);
    await js(`GWScanCamApp.place(1,6,70,innerWidth-12,innerHeight-90,{r:18,light:true,shape:true}),1`); await nap(2); shot('96-tall'); await press(/^Shape$/, 3); ok('shape button is told', await until(`/1 shape/.test(window.EY.s.join())`, 8), await st()); await js('window.EY.c={},1'); ok('reads in a tall picture', await until(good, 25)); await js(`GWScanCamApp.place(1,${box}),1`);
    await js('window.EY.c={},1'); ok('reads on after all that', await until(good, 20));
    const hang = f => adb('emu', 'virtualscene-image', 'wall', new URL('./' + f, import.meta.url).pathname);
    hang('label180.png'); await nap(2); await js('window.EY.c={},1'); ok('a label upside down is told as that', await until(`Object.values(window.EY.c).length>2&&Object.values(window.EY.c).every(function(x){return Math.abs(x[4])>165})`, 25), await js('JSON.stringify(window.EY.c)'));
    hang('worn.png'); await nap(2); await js('window.EY.c={},1'); const w0 = Date.now(), wr = await until(`window.EY.c['490154203237518']&&window.EY.c['356938035643809']`, 40); shot('96-worn'); console.log('sharp bars since, ms:', await js('window.EY.i.sharp'));console.log('worn IMEI bar:', wr ? (Date.now() - w0) + ' ms' : 'not read', await js('Object.keys(window.EY.c).join()')); ok('a worn bar: nothing wrong is read', await js(`Object.keys(window.EY.c).every(function(k){return ${JSON.stringify(want)}.indexOf(k)>=0})`));
    await js('window.EY.i=null,1');const look = async re => { let b = '', n = 0; for (; n < 6 && !re.test(b); n++) { await js(`window.EY.x=0;GWScanCamApp.read(1),1`); await until('window.EY.x', 25); b = await js('JSON.stringify([window.EY.l,window.EY.xi])'); } return [re.test(b), n + ' looks ' + b]; };
    hang('worn.png'); await nap(2); { const [y, b] = await look(/"imei":\[\["(490154203237518|356938035643809)"/); console.log('IMEI from the print of a worn label:', y, b); }
    hang('blot.png'); await nap(5); await js('window.EY.c={},1'); { const [y, b] = await look(/"imei":\[\["490154203237518".*"strip":true/); ok('IMEI digits under broken bars, from a quick look at only the bars', y, b); ok('broken bars give no number', await js(`Object.keys(window.EY.c).every(function(k){return k.length<15||/^[A-Z]/.test(k)})`), await js('Object.keys(window.EY.c).join()')); }
    for (const [f, re] of [['front.png', /"K61"/], ['front90.png', /C61/], ['front270.png', /C61/]]) { hang(f); await nap(2); const [y, b] = await look(re); shot('96-' + f); ok('a name as big as the picture is read: ' + f, y, b); if (y) console.log('the next look at the same side:', JSON.stringify(await look(re))); }
    hang('label180.png'); await nap(2); { const [y, b] = await look(/TESTPHONE X15/); ok('print upside down is read', y, b); }
    hang('blank.png'); await nap(6); sh('logcat -c'); hang('side.png'); await nap(2); { const [y, b] = await look(/TESTPHONE X15/); ok('print is read when the bars lie another way', y && /128\+4/.test(b), b); console.log(sh('logcat -d -s GoWelMart:I').split('\n').filter(x => /no print/.test(x)).join('\n')); }
    hang('label.png'); await nap(2);
    // turning the phone while it scans
    sh('settings put system accelerometer_rotation 0'); sh('settings put system user_rotation 1'); await nap(3); await js(`GWScanCamApp.place(1,12,70,innerWidth-24,innerHeight-80),1`); await js('window.EY.c={},1'); await nap(1); shot('96-turned'); ok('reads with the phone on its side', await until(`Object.values(window.EY.c).some(function(x){return Math.abs(Math.abs(x[4])-90)<15})`, 25), await js('JSON.stringify(window.EY.c)'));
    sh('settings put system user_rotation 0'); await nap(3); await js(`GWScanCamApp.place(1,${box}),1`); await js('window.EY.c={},1'); ok('and upright again', await until(good, 25));
    await js('GWScanCamApp.light(true),1'); await nap(1); console.log('states:', await st());
    await js('GWScanCamApp.close(1),1'); await nap(2); ok('closed: camera free', !busy()); shot('97-closed'); await js('window.EY.n=0,1'); await nap(2); ok('no pictures after closing', await js('window.EY.n') === 0);
    for (let i = 2; i < 6; i++) { await js(`GWScanCamApp.open(${i},${box}),1`); await nap(i % 2 ? 1 : 0.1); await js(`GWScanCamApp.close(${i}),1`); } await js(`window.EY.c={},GWScanCamApp.open(9,${box}),1`); ok('opens again after quick opening and closing', await until(good, 25), await st());
    sh('input keyevent HOME'); await nap(3); for (let i = 0; i < 8 && busy(); i++) await nap(1); ok('in the background: camera free', !busy()); sh(`am start -n ${ACT}`); await nap(3); if (await js('!!window.EY')) ok('the page is told', /9 end/.test(await st()), await st()); else { console.log('the page has loaded its new version on coming back'); await again(); await arm(); }
    await js(`window.EY.c={},GWScanCamApp.open(10,${box}),1`); ok('opens again after coming back', await until(good, 25)); ok('the camera is in use now', busy());
    // the page's own camera (Take photo) still holds it when the scan camera is opened: the app waits for it and does not leave the page with the slow web camera
    await js('GWScanCamApp.close(10),1'); await nap(2); await js(`window.HC=0,navigator.mediaDevices.getUserMedia({video:{facingMode:'environment'}}).then(function(s){window.HS=s;window.HC=1},function(e){window.HC=String(e)}),1`); await until('window.HC', 15); console.log('held by the page:', await js('String(window.HC)'), busy());
    await js(`window.EY.s=[],window.EY.c={},GWScanCamApp.open(11,${box}),setTimeout(function(){window.HS&&window.HS.getTracks().forEach(function(t){t.stop()})},2500),1`); ok('opens although the page held the camera', await until(good, 30) && !/busy/.test(await st()), await st()); console.log(sh('logcat -d -s GoWelMart').split('\n').filter(x => /camera (again|state)/.test(x)).slice(-6).join('\n'));
    await js(`setTimeout(function(){location.reload()},30),1`); await nap(4); ok('a reload closes it', !busy()); await again(); shot('98-reloaded');
    sh(`pm revoke ${PK} android.permission.CAMERA`); await start(); await again(); await arm(); await js(`GWScanCamApp.open(1,${box}),1`); await nap(3); await press(/^Don.t allow$/i, 4); ok('refused is told', await until(`/denied/.test(window.EY.s.join())`, 10), await st());
    return;
  }
  if (part.includes('save')) {      // battery saver: looks and processor time, new box, pause, heat
    const hang = f => adb('emu', 'virtualscene-image', 'wall', new URL('./' + f, import.meta.url).pathname), box = `12,90,innerWidth-24,330`, st = () => js(`window.EY.s.join(' | ')`), busy = () => ((sh('dumpsys media.camera').match(/Active Camera Clients:([\s\S]*?)\]/) || [])[1] || '').includes(PK);
    const arm = () => js(`window.EY={s:[],n:0,c:{},p:0};window.GWCodesOn=function(id,c,i){var e=window.EY;if(i.pause||i.hid){e.p++;return}e.n++;e.i=i;c.forEach(function(x){if(!e.c[x[0]])e.c[x[0]]=Date.now()})};window.GWCamState=function(id,s,m){window.EY.s.push(id+' '+s)},1`);
    const cpu = () => { const p = sh(`pidof ${PK}`).trim().split(' ')[0], a = sh(`cat /proc/${p}/stat`).replace(/^.*\) /, '').split(' '); return (+a[11] + +a[12]) / 100; };
    const parts = () => { const o = {}, p = sh(`pidof ${PK}`).trim().split(' ')[0]; for (const l of sh(`cat /proc/${p}/task/*/stat 2>/dev/null`).split('\n')) { const m = l.match(/^(\d+) \((.*)\) (.*)/); if (m) { const a = m[3].split(' '); o[m[1] + ' ' + m[2]] = +a[11] + +a[12]; } } return o; };
    const load = async (name, s = 10) => { await js('window.EY.n=0,1'); const P = parts(), a = Date.now(), c = cpu(); await nap(s); const t = (Date.now() - a) / 1000, Q = parts(), r = { read: Object.keys(Q).filter(k => / pool-/.test(k)).reduce((x, k) => x + Q[k] - (P[k] || 0), 0) / t, looks: Math.round(await js('window.EY.n') / t * 60), cpu: Math.round((cpu() - c) / t * 100) }; console.log('LOAD', name, 'looks a minute', r.looks, 'processor %', r.cpu, 'by thread:', Object.entries(Q).map(([k, v]) => [k.replace(/^\d+ /, ''), Math.round((v - (P[k] || 0)) / t)]).sort((x, y) => y[1] - x[1]).slice(0, 6).map(x => x.join(' ')).join(', ')); return r; };
    hang('label.png'); await arm(); await js(`GWScanCamApp.open(1,${box}),1`); await nap(6); await press(/^(While using the app|Only this time)$/i, 4); ok('open', await until(`/1 up/.test(window.EY.s.join())`, 25)); ok('reads', await until('Object.keys(window.EY.c).length>3', 30)); await nap(12);
    ok('on by itself', await js('window.EY.i.saver') === true); const R = {};
    for (const on of [false, true]) { const k = on ? 'on' : 'off'; await js(`GWScanCamApp.saver(${on}),1`); hang('label.png'); await nap(7); R[k] = await load('saver ' + k + ', box read'); hang('blank.png'); await nap(7); R[k + '0'] = await load('saver ' + k + ', nothing there');
      const T = []; for (let i = 0; i < 4; i++) { hang('blank.png'); await nap(5); await js('window.EY.c={},1'); const a = +(await js('Date.now()')); hang('label.png'); await until(`window.EY.c['490154203237518']`, 20); T.push(await js(`(window.EY.c['490154203237518']||0)-${a}`)); } console.log('LOAD saver', k, 'a box comes, ms until its first IMEI', T.join(' ')); R[k + 'T'] = T; ok('a new box is read, saver ' + k, T.every(x => x > 0), T.join()); }
    await js(`window.EY.f=[];(function(o){window.GWCodesOn=function(id,c,i){if(i.fresh)window.EY.f.push(Date.now());o(id,c,i)}})(window.GWCodesOn),1`); hang('label.png'); await nap(8); await js('window.EY.f=[],1'); await nap(6); console.log('LOAD fresh told while the same box stays, in 6 s:', await js('window.EY.f.length')); await js('window.EY.f=[],1'); hang('front.png'); await nap(3); const fr = await js('window.EY.f.length'); ok('another side without bars is told', fr > 0 && fr < 12, fr); hang('label.png'); await nap(4);
    ok('fewer looks at a read box', R.on.looks < R.off.looks * .7, JSON.stringify(R)); ok('less work for reading', R.on.read < R.off.read * .75 && R.on0.read < R.off0.read * .75, JSON.stringify(R));
    await js(`GWScanCamApp.done(false),window.RD=setInterval(function(){GWScanCamApp.read(1)},700),1`); await nap(5); await load('the page still misses something', 8); await js(`clearInterval(window.RD),GWScanCamApp.done(true),1`); await nap(6); const wd = await load('and now it has all', 8); ok('rests when all is read', wd.looks < R.off.looks * .8, wd.looks);
    await js(`GWScanCamApp.place(1,0,0,0,0),1`); await nap(2); const h = await load('scrolled away', 6); ok('no looks while it is scrolled away', h.looks === 0); ok('the page hears from it', await js('window.EY.p') > 3); await js(`GWScanCamApp.place(1,${box}),1`);
    console.log(sh('cmd thermalservice override-status 3').trim()); await nap(3); const w = await load('phone hot', 8); ok('hot is told and slower', await js('window.EY.i.hot') === 3 && w.looks < 300, await js('JSON.stringify(window.EY.i)')); sh('cmd thermalservice reset'); await nap(2); ok('cool again', await js('window.EY.i.hot') === 0);
    await js('window.EY.c={},1'); ok('reads after the heat', await until('Object.keys(window.EY.c).length>3', 25));
    hang('blank.png'); ok('pauses after a minute without a box', await until(`/1 pause/.test(window.EY.s.join())`, 80), await st()); await nap(3); ok('paused: camera free', !busy()); shot('96-paused'); await load('paused', 6);
    hang('label.png'); await js('window.EY.c={},1'); ok('the pause can be tapped away', await press(/Tap to go on/, 5)); ok('goes on', await until(`/1 go/.test(window.EY.s.join())&&Object.keys(window.EY.c).length>3`, 30), await st()); shot('96-goes-on');
    hang('blank.png'); await nap(1); await js(`GWScanCamApp.saver(false),1`); await nap(70); ok('no pause with the saver off', !/pause.*pause/.test(await st()), await st());
    await js('GWScanCamApp.close(1),1'); await nap(3); await load('closed', 6); ok('closed: camera free', !busy());
    await js(`GWScanCamApp.open(2,${box}),1`); await nap(6); ok('the choice is remembered', await js('window.EY.i.saver') === false);
    sh('input keyevent HOME'); await nap(4); const b0 = cpu(); await nap(6); console.log('LOAD in the background, processor %', Math.round((cpu() - b0) / 6 * 100)); ok('in the background: camera free', !busy());
    return;
  }
  if (part.includes('tiny')) {      // print as small as Moto's storage line
    const hang = f => adb('emu', 'virtualscene-image', 'wall', new URL('./' + f, import.meta.url).pathname); hang('tiny1.png');
    await js(`window.EY={s:[],c:{},x:0};window.GWCodesOn=function(id,c,i){c.forEach(function(x){window.EY.c[x[0]]=x})};window.GWTextOn=function(id,l,i){window.EY.x=1;window.EY.l=l;window.EY.xi=i};window.GWCamState=function(id,s,m){window.EY.s.push(id+' '+s)},1`);
    await js(`GWScanCamApp.open(1,12,90,innerWidth-24,330),1`); await nap(6); await press(/^(While using the app|Only this time)$/i, 4); ok('open', await until(`/1 up/.test(window.EY.s.join())`, 25)); await nap(15);
    // a tiny storage line, sharp to blurred: read or not read, but never wrong
    for (const f of ['tiny1.png', 'tiny2.png', 'tiny3.png']) { hang(f); await nap(2); let right = 0, wrong = [], how = []; for (let i = 0; i < 10; i++) { await js(`window.EY.x=0;window.EY.l=null;GWScanCamApp.read(1),1`); await until('window.EY.x', 25); const [l, x] = JSON.parse(await js('JSON.stringify([window.EY.l||[],window.EY.xi||{}])')), s = l.map(y => y[0]).filter(y => /\d ?G|[+] ?\d{2}/i.test(y)); how.push((x.fine ? 'close ' : x.strip ? 'strip ' : 'all ') + x.ms + ' ' + s.join('/') + ' {' + l.map(y => y[0] + ' ' + y[1]).join('|').slice(0, 170) + '}'); for (const y of s) { const z = y.match(/\b(\d{1,2}) ?(GB)? ?[+\/] ?(\d{2,3}) ?[GT]B/i); if (z) z[1] + '/' + z[3] === '8/128' ? right++ : wrong.push(y); } } shot('96-' + f); console.log(f, 'storage right', right, 'of 10;', how.join('; ')); ok('tiny storage is never wrong: ' + f, !wrong.length, wrong.join()); if (f === 'tiny1.png') ok('tiny storage is read', right > 0); }
    return;
  }
  if (part.includes('long')) {      // minutes of scanning with text, zoom, shapes: no growing memory, no stop
    await js(`window.EY={s:[],n:0,c:{},x:0,bad:0,e:0};window.GWCodesOn=function(id,c,i){var e=window.EY;e.n++;e.i=i;c.forEach(function(x){e.c[x[0]]=x})};window.GWTextOn=function(id,l,i){window.EY.x++;if(!l)window.EY.bad++;window.EY.l=l;window.EY.xi=i;setTimeout(function(){GWScanCamApp.read(1)},300)};window.GWCamState=function(id,s,m){window.EY.s.push(id+' '+s)},1`);
    await js(`GWScanCamApp.open(1,12,90,innerWidth-24,330),1`); await nap(6); await press(/^(While using the app|Only this time)$/i, 4); ok('open', await until(`/1 up/.test(window.EY.s.join())`, 25)); await nap(8); await js('GWScanCamApp.read(1),1');
    const mem = () => +(sh(`dumpsys meminfo ${PK}`).match(/TOTAL PSS:\s+(\d+)/) || [])[1], M = []; let least = 1e9;
    for (let i = 0; i < 12; i++) { await js('window.EY.n=0,1'); await nap(20); if (i % 3 === 1) await press(/^Zoom$/, 3); if (i % 3 === 2) { await js(`GWScanCamApp.place(1,6,80,innerWidth-12,${i % 2 ? 330 : 560},{r:16,light:true,shape:true}),1`); } if (i % 5 === 4) { sh('input keyevent HOME'); await nap(2); sh(`am start -n ${ACT}`); await nap(3); await js(`GWScanCamApp.open(1,12,90,innerWidth-24,330),1`); await nap(3); await js('GWScanCamApp.read(1),1'); } M.push(Math.round(mem() / 1024)); least = Math.min(least, await js('window.EY.n')); }
    console.log('MB:', M.join(' '), 'fewest pictures in 20 s:', least, 'texts', await js('window.EY.x'), 'without answer', await js('window.EY.bad'), JSON.stringify(await js('JSON.stringify(window.EY.xi)'))); ok('memory stays', Math.max(...M.slice(8)) < Math.max(...M.slice(1, 5)) * 1.25 + 30); ok('never stops', least > 5); ok('still reads', await js('window.EY.c={},1') && await until('Object.keys(window.EY.c).length>2', 25)); shot('99-long');
    return;
  }
  if (part.includes('photo')) {
  // photos
  // "Take photo" is the camera page in a frame (#cm). First the camera is refused and the phone's own one is used, then it is allowed: live view, shutter, phone's Back
  const asks = async cam => { const L = []; for (let i = 0; i < 5; i++) { const u = ui(); if (/take pictures/.test(u)) { L.push('camera'); await press(cam ? /^(While using the app|Only this time)$/i : /^Don.t allow$/i, 2); } else if (/location\?/.test(u)) { L.push('location'); await press(/^While using the app$/i, 2); } await nap(2); } return L.join(', '); };
  const F = `document.querySelector('#cm iframe').contentDocument`, open = `document.getElementById('cm').className!=='off'`, imgs = `document.querySelectorAll('.sec img').length`, screen = `!document.getElementById('ed').hidden`;
  // the list still moves when the Sheet's answer comes in
  const photos = async () => { for (let i = 0; i < 4 && !(await js(`!!document.getElementById('hcl')`)); i++) { await nap(2); await tap('#hp'); await nap(2); } };
  const live = () => until(`(function(){try{var v=${F}.getElementById('v');return v.videoWidth>0&&!v.paused&&!${F}.getElementById('sh').disabled}catch(e){return false}})()`, 25);
  const take = async () => { for (let i = 0; i < 3; i++) if (!(await press(/^(While using the app|Next|Allow|Got it|Skip|No thanks)$/i, 1))) break; await press(/^(Shutter|Take photo|Shutter button)$/i, 3); await nap(4); await press(/^(Done|OK|Confirm)$/i, 3); await nap(9); };
  const own = async () => { console.log('own camera:', await press(/^Use the phone.s own camera$/, 5)); console.log('asked:', await asks(1)); await nap(3); };
  adb('emu', 'geo', 'fix', '80.2501', '13.0601'); await photos(); shot('44-photo-screen'); await tap('#hcl'); await nap(3); console.log('asked:', await asks(0)); shot('45-refused'); ok('refused camera is explained', /The camera is not allowed/.test(ui()));
  await own(); shot('46-own-camera'); const cam = top(); ok('the phone\'s own camera opens', /camera/i.test(cam.replace(/in\.gowelmart\S*/g, '')), cam);
  await take(); shot('47-photo-in'); ok('its photo is in the page', await until(imgs + '>0', 25), await js(`document.getElementById('hpic')&&document.getElementById('hpic').innerText.slice(0,200)`));
  sh(`am force-stop ${PK}`); await start(); await again(); await photos(); adb('emu', 'geo', 'fix', '80.2501', '13.0601'); await tap('#hcl'); console.log('asked:', await asks(1)); ok('live view in the frame', await live()); adb('emu', 'geo', 'fix', '80.2501', '13.0601'); await nap(8); shot('47b-live'); console.log('panel:', await js(`${F}.getElementById('inf').innerText+' | '+${F}.getElementById('lc').innerText`));
  const at = () => js(`(function(){var f=document.querySelector('#cm iframe'),a=f.getBoundingClientRect(),r=f.contentDocument.getElementById('sh').getBoundingClientRect();return JSON.stringify([(a.left+r.left+r.width/2)*devicePixelRatio,(a.top+r.top+r.height/2)*devicePixelRatio])})()`);
  const press1 = async () => { const [x, y] = JSON.parse(await at()), b = ui().match(/class="android.webkit.WebView"[^>]*bounds="\[(\d+),(\d+)\]/); sh(`input tap ${Math.round(x + (b ? +b[1] : 0))} ${Math.round(y + (b ? +b[2] : 0))}`); };
  await press1(); ok('shutter: the photo is on the photo screen', await until(`!(${open})&&${screen}&&${imgs}===1`, 15)); await nap(10); shot('47c-taken'); console.log('photo:', await js(`document.getElementById('hpic').innerText.slice(0,300)`));
  ok('with the place', await until(`/Position only|Chennai/.test(document.getElementById('hpic').innerText)`, 15));      // the made-up Sheet gives no address
  await tap('#hcl'); ok('live view again', await live()); await nap(1); sh('input keyevent BACK'); ok('Back closes only the camera', await until(`!(${open})&&${screen}&&${imgs}===1`, 8)); shot('47d-back');
  await tap('#hcl'); await live(); sh('input keyevent HOME'); await nap(3); sh(`am start -n ${ACT}`); ok('live view goes on after leaving the app', await live()); sh('input keyevent BACK'); await nap(2);
  await tap('#hf').catch(() => 0); await js(`document.getElementById('hf2')&&document.getElementById('hf2').click()`); await nap(5); shot('48-choose'); ok('Choose photo opens the phone\'s photos', !top().includes(PK), top()); sh('input keyevent BACK'); await nap(2); sh(`am start -n ${ACT}`); await nap(2);
  // shared from another app
  const f = await js(`new Promise(function(ok){var c=document.createElement('canvas');c.width=1200;c.height=1600;var q=c.getContext('2d');q.fillStyle='#386';q.fillRect(0,0,1200,1600);for(var i=0;i<4000;i++){q.fillStyle='hsl('+i+',60%,50%)';q.fillRect(Math.random()*1200,Math.random()*1600,30,30)}c.toBlob(function(b){window.TP=b;var a=document.createElement('a');a.href=URL.createObjectURL(b);a.download='shared test.jpg';document.body.appendChild(a);a.click();ok(b.size)},'image/jpeg',.95)})`); await nap(4);
  const q = sh('content query --uri content://media/external/images/media --projection _id:_display_name').split('\n').filter(l => /shared test/.test(l)).pop() || '', mid = (q.match(/_id=(\d+)/) || [])[1]; ok('a photo can be saved', mid, f + ' ' + q);
  // csv
  await js(`(function(){var a=document.createElement('a');a.href=URL.createObjectURL(new Blob(['\ufeffa,b'],{type:'text/csv'}));a.download='QC MR901 ${day}.csv';document.body.appendChild(a);a.click();a.remove()})()`); await nap(3); ok('CSV is in Downloads', /QC MR901.*\.csv/.test(sh('ls /sdcard/Download/')), sh('ls /sdcard/Download/').replace(/\n/g, ' | '));
  // Signal
  if (process.env.SIGNAL) { adb('install', process.env.SIGNAL); sh('monkey -p org.thoughtcrime.securesms -c android.intent.category.LAUNCHER 1'); await nap(10); sh(`am start -n ${ACT}`); await nap(3); await js(`navigator.share({files:[new File([window.TP],'a.jpg',{type:'image/jpeg'})],text:'TEST'}),1`); await nap(7); ok('share goes straight to Signal', /thoughtcrime/.test(top()), top()); sh('am force-stop org.thoughtcrime.securesms'); }
  sh(`am force-stop ${PK}`);
  sh(`am start -a android.intent.action.SEND -t image/jpeg --eu android.intent.extra.STREAM content://media/external/images/media/${mid} --grant-read-uri-permission ${ACT}`); await nap(6); await page(); ok('a shared photo opens the photo screen', await until(`!document.getElementById('ed').hidden&&document.querySelectorAll('.sec img').length===1`, 40)); shot('49-shared');
  sh('input keyevent BACK'); await nap(2); shot('50-back'); 
  // Android closes the app while the phone's camera is open (small old phones)
  sh('settings put global always_finish_activities 1'); sh(`am force-stop ${PK}`); sh(`pm revoke ${PK} android.permission.CAMERA`); sh(`pm clear-permission-flags ${PK} android.permission.CAMERA user-set user-fixed`); await start(); await again(); await photos(); await tap('#hcl'); await nap(3); console.log('asked:', await asks(0)); await own(); console.log(top()); await take(); await nap(5); await page().catch(e => console.log(String(e))); ok('photo is kept when Android had closed the app', await until(`!document.getElementById('ed').hidden&&document.querySelectorAll('.sec img').length>0`, 40)); shot('51-kept'); sh('settings put global always_finish_activities 0');
  }
  if (part.includes('link')) {
  // the other team's link
  sh(`am force-stop ${PK}`); await start(); await page(); side = TEAM === 'p' ? 'q' : 'p'; await js('location.reload(),1'); ok('link of the other team is refused', await sees(/Link of the other team/)); shot('52-other-team'); side = TEAM; await view(LINK); ok('right link again', await again());
  await js(`setTimeout(function(){location.href='https://example.com/'},50),1`); await nap(4); ok('other sites open outside', !top().includes(PK), top());
  }
  // the update keeps the link
  if (process.env.NEWER && part.includes('update')) {
    const www = `${dir}/www`; fs.mkdirSync(www, { recursive: true }); fs.copyFileSync(process.env.NEWER, `${www}/app.apk`); fs.writeFileSync(`${www}/version.json`, JSON.stringify({ code: 99, min: 99, name: '1.1', apk: 'app.apk', sha256: X('sha256sum', [process.env.NEWER]).toString().slice(0, 64) }));
    let off = true; const http = await import('node:http'), srv = http.createServer((q, a) => { try { if (off && /apk/.test(q.url)) throw 0; const b = fs.readFileSync(www + '/' + q.url.split('?')[0].replace(/[^a-z.]/g, '')); a.writeHead(200, { 'Content-Length': b.length }); a.end(b); } catch { a.writeHead(404); a.end(); } }).listen(8000);
    sh(`am force-stop ${PK}`); await start(); ok('update is asked for', await sees(/Update needed/)); shot('53-update'); await press(/^Update now$/); if (await sees(/One switch first/, 6)) { await press(/^Open the switch$/); await nap(3); await press(/^Allow from this source$/); await nap(2); sh('input keyevent BACK'); for (let i = 0; i < 8 && top().includes(PK); i++) await nap(1); if (!top().includes(PK)) { console.log('Android closed the app at the switch'); await start(); } }
    ok('no internet: told, with ways out', await sees(/did not work/, 20) && /Download in Chrome/.test(ui()) && /Go on without/.test(ui())); shot('53-offline'); off = false; await press(/^Try again$/);
    ok('the phone asks', await sees(/text="(Update|Install)"/i, 20)); shot('53-asks'); await press(/^Cancel$/i); ok('not stuck after Cancel', await sees(/Nothing happens/, 8) && /Try again/.test(ui()) && /Download in Chrome/.test(ui()) && code() !== 99); shot('53-wait');
    await press(/^Try again$/); ok('second way asks, too', await sees(/text="(Update|Install)"/i, 20)); sh('input keyevent HOME'); await nap(1); await start(); await nap(2); console.log('question left alone:', top()); if (/text="(Update|Install)"/i.test(ui())) sh('input keyevent BACK'); await nap(2); shot('53-left'); ok('not stuck after leaving the question', /Try again|Update now/.test(ui())); await press(/^(Try again|Update now)$/); await sees(/text="(Update|Install)"/i, 20);
    console.log('Android asked:', (await press(/^(Update|Install)$/i, 5)) || 'nothing'); for (let i = 0; i < 20 && code() !== 99; i++) await nap(1); ok('updated', code() === 99, 'version ' + code()); await start(); ok('still signed in after the update', !/Open your link once|Update needed/.test(ui()) && await again()); shot('54-after'); srv.close();
  }
}
// the main stock site: only what everybody may see, no password is typed here
async function stock() {
  const start = async () => { sh(`am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n ${ACT}`); await nap(4); }, here = () => top().includes(PK), root = 'https://gowelmart-factoryprice.github.io/gowelmart.github.io-gowelmart-smartphone-status-/';
  const open = async p => { await js(`setTimeout(function(){location.href='${root}${p}'},30),1`); await nap(3); await page(); return until(`document.readyState==='complete'&&location.href.indexOf('${root}${p}')===0`, 40); }, dl = () => sh('ls /sdcard/Download/ 2>/dev/null').trim().split('\n').filter(Boolean), saved = async re => { for (let i = 0; i < 15; i++) { if (dl().some(f => re.test(f))) return true; await nap(1); } return false; };
  const back = async () => { await press(/^(Cancel|Close)$/i, 1); for (let i = 0; i < 4 && !here(); i++) { sh('input keyevent BACK'); await nap(2); } if (!here()) { sh(`am start -n ${ACT}`); await nap(2); } };
  adb('logcat', '-G', '16M'); adb('install', '-r', apk); await start(); await page(); ok('opens the site at once', await until(`document.readyState==='complete'&&location.href.indexOf('${root}')===0`, 60)); await nap(4); shot('60-start');
  if ((process.env.PART || '').includes('update')) {
    await js(`localStorage.setItem('test-kept','yes')`); await nap(2); const www = `${dir}/www`; fs.mkdirSync(www, { recursive: true }); fs.copyFileSync(process.env.NEWER, `${www}/app.apk`); fs.writeFileSync(`${www}/version.json`, JSON.stringify({ code: 99, min: 99, name: '1.1', apk: 'app.apk', sha256: X('sha256sum', [process.env.NEWER]).toString().slice(0, 64) }));
    const http = await import('node:http'), srv = http.createServer((q, a) => { try { const b = fs.readFileSync(www + '/' + q.url.split('?')[0].replace(/[^a-z.]/g, '')); a.writeHead(200, { 'Content-Length': b.length }); a.end(b); } catch { a.writeHead(404); a.end(); } }).listen(8000);
    sh(`am force-stop ${PK}`); await start(); ok('update is asked for', await sees(/Update needed/)); shot('61-update'); await press(/^Update now$/); if (await sees(/One switch first/, 6)) { await press(/^Open the switch$/); await nap(3); await press(/^Allow from this source$/); await nap(2); sh('input keyevent BACK'); await nap(2); if (/Update now/.test(ui())) await press(/^Update now$/); }
    await press(/^(Update|Install)$/i, 5); for (let i = 0; i < 20 && code() !== 99; i++) await nap(1); ok('updated', code() === 99, 'version ' + code()); await start(); await page(); ok('settings kept after the update', await until(`localStorage.getItem('test-kept')==='yes'`)); srv.close(); return;
  }
  ok('menu: Reload page, no Install', await until(`!!document.getElementById('gwApp')&&document.getElementById('gwApp').textContent==='Reload page'`, 20)); ok('no camera or location is asked', !/permission\.(CAMERA|ACCESS_FINE)/.test(sh(`dumpsys package ${PK}`)));
  const bad = []; for (const p of ['featurephone/', 'accessories/', 'electronics/', 'factoryprice/', 'fpstock/', 'eol/', 'uncategorized/', 'overview/', 'summary/', 'search/', 'reorder/', 'watchlist/', 'buy/', 'sales/', 'moves/', 'analysis/', 'unbilled/', 'returns/', 'purchaseprv/', 'salesprv/', 'itemlist/', 'emi/']) { const t = Date.now(), y = await open(p); const n = await js(`document.body.innerText.length`); if (!y || n < 150 || !here()) bad.push(p); console.log('  ' + p, y, n, (Date.now() - t) / 1000 + ' s'); if (/overview|buy|search/.test(p)) { await nap(3); shot('62-' + p.replace('/', '')); } } ok('every page opens inside the app', !bad.length, bad.join(' '));
  // back
  await open('overview/'); await open('sales/'); sh('input keyevent BACK'); await nap(4); await page(); ok('back goes to the page before', await until(`location.href.indexOf('/overview/')>0`, 15));
  // dark and light
  for (const t of ['dark', 'light']) { await js(`document.documentElement.setAttribute('data-theme','${t}'),1`); await nap(2); shot('63-' + t); }
  // downloads
  await js(`(function(){var a=document.createElement('a');a.href=URL.createObjectURL(new Blob(['\\ufeffa,b'],{type:'text/csv'}));a.download='Test (1).csv';document.body.appendChild(a);a.click();setTimeout(function(){a.remove();URL.revokeObjectURL(a.href)},1500)})()`); ok('CSV is in Downloads', await saved(/^Test.*\.csv$/), dl().join(' | '));
  // EMI: a made-up 3112 file goes in, the Excel file comes out
  const csv = `${dir}/emi-test.csv`; fs.writeFileSync(csv, 'Sales Report from 01-Dec-2026 to 02-Dec-2026\nS.No,TYPE OF MATERIAL,Bill Remarks,Item Code,IMEI NO 1\n1,M-SMARTPHONE,12345 TEST,1001,860000000000001\n'); adb('push', csv, '/sdcard/Download/emi-test.csv'); sh('content call --uri content://media --method scan_volume --arg external_primary'); await open('emi/');
  await js(`document.getElementById('pick').click(),1`); await nap(5); shot('64-choose'); ok('choosing a file opens the phone\'s files', !here(), top()); if (!(await press(/emi-test/, 4))) { await press(/Show roots/, 2); await nap(2); await press(/^Downloads$/, 3); await nap(2); shot('64b-downloads'); await press(/emi-test/, 5); } await nap(4); await page(); ok('the Excel file is in Downloads', await saved(/EMI_upload.*\.xlsx$/), dl().join(' | ')); shot('65-emi'); if (!here()) await back();
  // print and share an order, WhatsApp, other sites
  await open('overview/'); await js(`(function(){var w=window.open('','_blank');w.document.write('<html><head><title>PO TEST</title></head><body><h1>PURCHASE ORDER</h1></body></html>');w.document.close();setTimeout(function(){w.print()},400)})()`); await nap(8); shot('66-print'); ok('print window', /printspooler/.test(top()), top()); await back(); await page(); ok('the page is still there after printing', await js(`location.href.indexOf('/overview/')>0`));
  await js(`navigator.share({title:'PO',text:'TEST ORDER'}),1`); await nap(4); ok('share menu', /resolver|Chooser/i.test(top()), top()); await back();
  await js(`window.open('https://wa.me/?text=TEST','_blank'),1`); await nap(5); ok('WhatsApp opens outside', !here(), top()); await back(); await page(); ok('the page is still there', await js(`location.href.indexOf('/overview/')>0`));
  await js(`setTimeout(function(){window.QQ=confirm('TEST QUESTION')},50),1`); await nap(3); ok('questions show', /TEST QUESTION/.test(ui())); await press(/^OK$/i); await nap(1); ok('and are answered', await js('window.QQ===true'));
  // full screen on a wide screen (phone turned, tablet), with a page change and a download inside
  sh('settings put system accelerometer_rotation 0'); sh('settings put system user_rotation 1'); await nap(4); const fs1 = await js(`document.fullscreenEnabled+' '+innerWidth+' '+!!document.getElementById('gwFs')`); console.log('full screen button:', fs1); shot('67-wide');
  if (await js(`!!document.getElementById('gwFs')&&!document.getElementById('gwFs').hidden`)) { await js(`window.GWFS.toggle(),1`); await nap(3); console.log('Android explains full screen:', await press(/^Got it$/, 3)); await nap(1); shot('68-full'); ok('full screen', await js(`!!document.fullscreenElement`)); await js(`GWFS.go('${root}sales/'),1`); await nap(10); shot('69-full-next'); const fr = await js(`!!document.querySelector('iframe[name=gwfs]')&&!!document.fullscreenElement`); ok('next page stays in full screen', fr);
    if (fr) { await js(`(function(){var w=document.querySelector('iframe[name=gwfs]').contentWindow;w.eval("var a=document.createElement('a');a.href=URL.createObjectURL(new Blob(['x']));a.download='Inside.csv';document.body.appendChild(a);a.click()")})()`); ok('download works in full screen', await saved(/^Inside/)); } sh('input keyevent BACK'); await nap(3); ok('back ends full screen', await js(`!document.fullscreenElement`)); }
  sh('settings put system user_rotation 0'); await nap(3);
  // what the page keeps stays (saved login, settings), and without internet no old numbers are shown
  await js(`localStorage.setItem('test-kept','yes')`); await nap(3); sh(`am force-stop ${PK}`); await start(); await page(); ok('settings and saved login stay', await until(`localStorage.getItem('test-kept')==='yes'`));
  sh(`am force-stop ${PK}`); sh('cmd connectivity airplane-mode enable'); await nap(3); await start(); await nap(3); shot('70-no-internet'); ok('without internet it says so at the start', /The stock numbers always come fresh/.test(ui())); sh('cmd connectivity airplane-mode disable'); await nap(12); await page(); ok('goes on by itself', await until(`document.readyState==='complete'&&!!document.getElementById('gwApp')`, 40) && !/No internet/.test(ui())); shot('71-back');
  sh('cmd connectivity airplane-mode enable'); await nap(6); shot('72-lost'); ok('says so when the internet goes while a page is open', /These numbers can be old/.test(ui())); sh('cmd connectivity airplane-mode disable'); await nap(12); ok('and the line goes away again', !/These numbers can be old/.test(ui()));
}
async function main() {
  adb('logcat', '-G', '16M');
  adb('install', '-r', apk); adb('emu', 'geo', 'fix', '80.2501', '13.0601');
  sh(`am start -n ${ACT}`); await nap(4); shot('01-first-question');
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
  await js(`setTimeout(function(){location.href='https://example.com/'},50),1`); await nap(4); ok('other sites open outside', !top().includes(PK) || /camera\//.test(await js('location.href')), top()); sh(`am start -n ${ACT}`); await nap(3); ok('camera page still there', /\/camera\//.test(await js('location.href')));
  // real Signal
  if (process.env.SIGNAL) { adb('install', process.env.SIGNAL); sh('monkey -p org.thoughtcrime.securesms -c android.intent.category.LAUNCHER 1'); await nap(10); sh(`am start -n ${ACT}`); await nap(3); await tap('#th'); await nap(2); await tap('#sr'); await nap(6); shot('13-signal'); ok('one photo goes straight to Signal', /thoughtcrime/.test(top()), top());
    sh('am force-stop org.thoughtcrime.securesms'); sh(`am start -n ${ACT}`); await nap(2); await tap('#se'); await nap(1); await js(`(function(){var b=document.querySelectorAll('#row button');for(var i=0;i<b.length;i++)if(!/on/.test(b[i].className))b[i].click()})()`); await nap(1); await tap('#sr'); await nap(6); shot('14-signal-several'); ok('several go straight to Signal', /thoughtcrime/.test(top()), top());
    sh('am force-stop org.thoughtcrime.securesms'); }
  // no internet
  sh('cmd connectivity airplane-mode enable'); sh(`am force-stop ${PK}`); await nap(2); sh(`am start -n ${ACT}`); await nap(10); shot('15-no-internet'); await page(); ok('opens without internet', await until(`document.getElementById('v').videoWidth>0`)); sh('cmd connectivity airplane-mode disable');
}
const code = () => +(sh(`dumpsys package ${PK}`).match(/versionCode=(\d+)/) || [])[1], sees = async (re, s = 20) => { for (; s-- > 0;) { if (re.test(ui())) return true; await nap(1); } return false; };
async function update() {
  const www = `${dir}/www`; fs.mkdirSync(www, { recursive: true }); fs.copyFileSync(newer, `${www}/app.apk`);
  const sum = X('sha256sum', [newer]).toString().slice(0, 64), put = o => fs.writeFileSync(`${www}/version.json`, JSON.stringify({ code: 99, min: 99, name: '1.1', apk: 'app.apk', sha256: sum, ...o }));
  const http = await import('node:http'); const srv = http.createServer((q, a) => { try { const b = fs.readFileSync(www + '/' + q.url.split('?')[0].replace(/[^a-z.]/g, '')); console.log('  site:', q.url.split('?')[0]); a.writeHead(200, { 'Content-Length': b.length }); a.end(b); } catch { a.writeHead(404); a.end(); } }).listen(8000);
  const open = async () => { sh(`am force-stop ${PK}`); sh(`am start -n ${ACT}`); await nap(4); };
  adb('install', '-r', apk); for (const p of ['CAMERA', 'ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION']) sh(`pm grant ${PK} android.permission.${p}`);
  await open(); await nap(6); ok('no version file on the site: camera works', !/Update needed|New version/.test(ui()));
  const oldW = /One update is needed/.test(ui()); if (oldW) { shot('19-old-webview'); console.log('old WebView: message shown'); } else await page();
  if (!oldW) { await js(`localStorage.setItem('test-kept','yes')`); await until(`!document.getElementById('sh').disabled`); await tap('#sh'); await until(`!document.getElementById('sr').disabled&&!document.getElementById('vw').hidden`, 45); await nap(3); }
  put({ min: 1 }); await open(); ok('small update is only offered', await sees(/New version/) && /Later/.test(ui())); shot('20-offered'); await press(/^Later$/); await nap(1); ok('Later goes on to the camera', !/New version/.test(ui())); await open(); await nap(4); ok('not asked again the same day', !/New version/.test(ui()));
  put({ sha256: '0'.repeat(64) }); await open(); ok('needed update covers the camera', await sees(/Update needed/) && !/Later/.test(ui())); shot('21-needed'); sh('input keyevent BACK'); await nap(2); sh(`am start -n ${ACT}`); await nap(2); ok('back does not get past it', /Update needed/.test(ui()));
  await press(/^Update now$/); ok('asks for the switch', await sees(/One switch first/)); shot('22-switch'); await press(/^Open the switch$/); await nap(3); shot('23-setting'); await press(/^Allow from this source$/); await nap(2); sh('input keyevent BACK');
  ok('wrong file is refused', await sees(/The update did not work/)); shot('24-refused'); await press(/^Go on without it for now$/); await nap(1); ok('then the camera can be used', !/did not work/.test(ui()) && code() === 1);
  put({}); await open(); await sees(/Update needed/); await press(/^Update now$/); await nap(4); shot('25-installing'); const q = await press(/^(Update|Install)$/i, 6); console.log('Android asked:', q || 'nothing'); for (let i = 0; i < 20 && code() !== 99; i++) await nap(1); await nap(2); shot('26-after');
  ok('updated to the newer version', code() === 99, 'version ' + code()); await open(); await nap(5); ok('no question any more', !/Update needed|New version/.test(ui())); if (oldW) { srv.close(); return; } await page(); ok('settings kept', await js(`localStorage.getItem('test-kept')==='yes'`)); await tap('#th'); await nap(2); shot('27-kept'); ok('photo kept', await js(`!document.getElementById('vw').hidden && document.querySelectorAll('#row button').length===1`));
  srv.close();
}
// how the position behaves on a first start, three times
async function place() {
  // first start without internet, which then comes
  adb('install', '-r', apk); for (const p of ['CAMERA', 'ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION']) sh(`pm grant ${PK} android.permission.${p}`); sh('cmd connectivity airplane-mode enable'); await nap(2); sh(`am start -n ${ACT}`);
  ok('first start without internet says so', await sees(/No internet/)); shot('29-no-internet'); sh('cmd connectivity airplane-mode disable'); ok('goes on by itself when it is there', await sees(/Take photo/, 40));
  const ask = () => js(`new Promise(function(ok){navigator.geolocation.getCurrentPosition(function(g){ok('got '+g.coords.latitude+' r'+g.coords.accuracy)},function(e){ok('error '+e.code+' '+e.message)},{enableHighAccuracy:true,maximumAge:0,timeout:12000})})`);
  for (let i = 0; i < 3; i++) {
    try { adb('uninstall', PK); } catch { } adb('install', '-r', apk); console.log('enabled:', sh('cmd location is-location-enabled').trim()); sh(`am start -n ${ACT}`); await nap(3);
    for (let k = 0; k < 2; k++) { console.log('asked:', await press(/^(While using the app)$/i)); await nap(2); }
    await nap(4); adb('emu', 'geo', 'fix', '80.2501', '13.0601'); await page(); const t = () => js(`document.getElementById('lc').hidden+' '+document.getElementById('i2').textContent`);
    console.log(i, 'page:', await t()); console.log(i, 'asked by hand:', await ask()); await nap(3); console.log(i, 'page:', await t()); await shot('30-place' + i);
    sh('input keyevent HOME'); await nap(2); sh(`am start -n ${ACT}`); await nap(5); const e = await t(); ok('first start ' + (i + 1) + ' finds the place', /^true .*Chennai/.test(e), e);
  }
  sh('cmd location set-location-enabled false'); console.log('enabled:', sh('cmd location is-location-enabled').trim()); await nap(1); console.log('off, asked by hand:', await ask());
  sh(`am force-stop ${PK}`); sh(`am start -n ${ACT}`); await nap(8); await page(); ok('card when location is off', await until(`!document.getElementById('lc').hidden`, 20)); shot('31-off'); await tap('#lc .go').catch(e => console.log(String(e))); await nap(4); shot('32-switch'); ok('its button opens the switch', /settings/i.test(top()), top());
  sh('cmd location set-location-enabled true'); sh('input keyevent BACK'); await nap(2); adb('emu', 'geo', 'fix', '80.2501', '13.0601'); ok('place found after switching on', await until(`/Chennai/.test(document.getElementById('i2').textContent)&&document.getElementById('lc').hidden`, 30)); shot('33-on');
}
(TEAM === 's' ? stock() : TEAM ? team() : newer === 'place' ? place() : newer ? update() : main()).catch(e => { ok('ran to the end', false, e.stack); try { shot('99-stopped'); } catch { } }).finally(() => { fs.writeFileSync(`${dir}/log.txt`, Buffer.concat([adb('logcat', '-d', '-b', 'crash'), adb('logcat', '-d', '-s', 'ActivityTaskManager:I', 'AndroidRuntime:E'), adb('logcat', '-d', '-t', '6000')])); const bad = res.filter(r => !r[0]); console.log(`${res.length - bad.length} of ${res.length} passed`); process.exit(bad.length ? 1 : 0); });
