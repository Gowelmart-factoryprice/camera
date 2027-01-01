// The made-up purchase MR903 of 20 phones: what the Sheet would say. Nothing here is real. How scans are put together is the page's own fold (lib/scan/core.js)
import fs from 'node:fs';
import vm from 'node:vm';
const day = new Date(Date.now() + 198e5).toISOString().slice(0, 10), Q = JSON.parse(fs.readFileSync(new URL('./sheet.json', import.meta.url), 'utf8').replaceAll('DAY', day));
const src = await (await fetch('https://gowelmart-factoryprice.github.io/gowelmart.github.io-gowelmart-smartphone-status-/lib/scan/core.js')).text(), a = src.indexOf('function foldNew'), fold = vm.runInNewContext(src.slice(a, src.indexOf('// :fold', a)) + ';({ fold, foldNew })');
const z = fold.foldNew(), ids = []; let v = 0;
export function answer(b) {
  if (b.action === 'list') return Q.list;
  if (b.action === 'items') return b.s ? Q.one : Q.items;
  if (b.action !== 'scan') return { ok: true, side: 'p' };
  if (b.all) return Q.all;
  let dup = 0; const e = b.e || [];
  if (e.length && !ids.includes(b.id)) { ids.push(b.id); v++; for (const x of e) if (!/[lg]/.test(x.k) && fold.fold(z, x, b.me, b.by || '', Date.now()) === 'dup') dup++; }
  const o = { ok: true, v, who: [], z }; if (dup) o.dup = dup; if (b.full) { o.E = {}; o.G = Q.scan.G; } return o;
}
export const counted = () => z.b.length;
