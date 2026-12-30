// "Connect the app" on the live install page, pressed in the phone's real Chrome with a made-up link. Usage: node connect.mjs purchase|warehouse
import { execFileSync as X } from 'node:child_process';
const app = process.argv[2], sh = c => X('adb', ['shell', c]).toString(), nap = s => new Promise(r => setTimeout(r, s * 1000));
const url = `https://gowelmart-factoryprice.github.io/camera/${app}/`, LINK = 'AKfycbTESTTESTTESTTESTTEST.' + 'ab12'.repeat(8);
sh(`echo "_ --disable-fre --no-default-browser-check --no-first-run" > /data/local/tmp/chrome-command-line; chmod 644 /data/local/tmp/chrome-command-line; am set-debug-app --persistent com.android.chrome; am force-stop com.android.chrome`);
sh(`am start -a android.intent.action.VIEW -d '${url}' com.android.chrome`); await nap(12);
X('adb', ['forward', 'tcp:9333', 'localabstract:chrome_devtools_remote']);
const t = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(x => x.type === 'page' && x.url.startsWith(url)); if (!t) throw new Error('page not open');
const s = new WebSocket(t.webSocketDebuggerUrl); await new Promise(r => s.onopen = r); let id = 0; const w = {}; s.onmessage = e => { const m = JSON.parse(e.data); w[m.id]?.(m); };
const js = e => new Promise(r => { w[++id] = r; s.send(JSON.stringify({ id, method: 'Runtime.evaluate', params: { expression: e, returnByValue: true, userGesture: true } })); });
await js(`localStorage.gwq_link='${LINK}';localStorage.gwq_data='{"j":{"side":"${app[0] === 'p' ? 'p' : 'q'}"}}';location.reload()`); await nap(5);
console.log('button shown:', JSON.stringify((await js(`!document.getElementById('c1').hidden`)).result.result.value)); js(`document.getElementById('co').click()`); await nap(10);
sh('uiautomator dump /sdcard/u.xml'); const u = sh('cat /sdcard/u.xml'), top = (sh('dumpsys activity activities').match(/(topResumedActivity|mResumedActivity).*/) || [''])[0];
// the made-up link is refused by Google, so the app shows it was taken: the page itself or its "stopped" message, not "Open your link once"
const good = top.includes('in.gowelmart.' + app) && !u.includes('Open your link once'); console.log(good ? 'PASS' : 'FAIL', 'Connect the app', app, top, [...u.matchAll(/text="([^"]+)"/g)].map(m => m[1]).slice(0, 6).join(' | ')); process.exit(good ? 0 : 1);
