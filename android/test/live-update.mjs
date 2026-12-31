// The published older app updates itself from the live site to the published newer one, with a link kept. Usage: node live-update.mjs purchase|warehouse <commit that has the older file>
import { execFileSync as X } from 'node:child_process';
import fs from 'node:fs';
const [app, old] = process.argv.slice(2), PK = 'in.gowelmart.' + app, sh = c => X('adb', ['shell', c]).toString(), nap = s => new Promise(r => setTimeout(r, s * 1000)), v = JSON.parse(fs.readFileSync(app + '/version.json'));
const ui = () => { try { sh('uiautomator dump /sdcard/u.xml'); return sh('cat /sdcard/u.xml'); } catch { return ''; } }, code = () => +(sh(`dumpsys package ${PK}`).match(/versionCode=(\d+)/) || [])[1];
const sees = async (re, s = 20) => { for (; s-- > 0;) { if (re.test(ui())) return true; await nap(1); } return false; };
const press = async (t, s = 8) => { for (; s-- > 0;) { const m = ui().match(new RegExp(`text="(?:${t})"[^>]*bounds="\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]"`, 'i')); if (m) { const [a, b, c, d] = m.slice(1).map(Number); sh(`input tap ${(a + c) >> 1} ${(b + d) >> 1}`); return true; } await nap(1); } return false; };
const live = await (await fetch(`https://gowelmart-factoryprice.github.io/camera/${app}/version.json?${Date.now()}`)).json(); if (live.code !== v.code) { console.log('not live yet:', live.code); process.exit(0); }
X('git', ['fetch', '-q', '--depth=1', 'origin', old]); fs.writeFileSync('/tmp/old.apk', X('git', ['show', `${old}:${app}/${v.apk}`], { maxBuffer: 1e8 }));
try { X('adb', ['uninstall', PK]); } catch { } X('adb', ['install', '/tmp/old.apk']); const from = code();
sh(`am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d 'gowelmart-${app}://link/AKfycbTESTTESTTESTTESTTEST.${'ab12'.repeat(8)}' ${PK}`);
const asked = await sees(/Update needed/, 30); await press('Update now'); if (await sees(/One switch first/, 6)) { await press('Open the switch'); await nap(3); await press('Allow from this source'); await nap(2); sh('input keyevent BACK'); await nap(2); await press('Update now', 2); }
await press('Update|Install', 5); for (let i = 0; i < 30 && code() !== v.code; i++) await nap(1); const to = code(); await nap(3); sh(`am start -n ${PK}/in.gowelmart.gpscamera.Main`); await nap(6); const kept = !/Open your link once|Update needed/.test(ui());
const good = asked && from < v.code && to === v.code && kept; console.log(good ? 'PASS' : 'FAIL', 'live update', app, from, '->', to, 'link kept', kept); process.exit(good ? 0 : 1);
