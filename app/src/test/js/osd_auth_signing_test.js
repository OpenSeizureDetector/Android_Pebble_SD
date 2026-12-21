const fs = require('fs'), vm = require('vm'), nodeCrypto = require('crypto');
const src = fs.readFileSync(require('path').join(__dirname, '../../main/assets/www/js/osd_auth.js'), 'utf8');
const store = {};
const ctx = {
  document: { readyState: 'complete', addEventListener() {} },
  localStorage: { getItem: k => (k in store ? store[k] : null), setItem: (k, v) => { store[k] = String(v); }, removeItem: k => { delete store[k]; } },
  location: { href: 'http://192.168.0.10:8080/index.html' },
  console, TextEncoder, URL, crypto: globalThis.crypto, Uint8Array, DataView, Headers: undefined, fetch: undefined
};
vm.createContext(ctx);
vm.runInContext(src + '\nthis.OsdAuth = OsdAuth;', ctx);
const A = ctx.OsdAuth;
let fails = 0, n = 0;
function check(name, ok) { n++; if (!ok) { fails++; console.log('FAIL', name); } }
// hashes at block boundaries and several sizes
for (const len of [0, 1, 3, 55, 56, 57, 63, 64, 65, 119, 120, 127, 128, 200, 1000]) {
  const m = nodeCrypto.randomBytes(len);
  const want = nodeCrypto.createHash('sha256').update(m).digest();
  check('sha256 len ' + len, Buffer.from(A.sha256(new Uint8Array(m))).equals(want));
}
for (const klen of [0, 1, 16, 32, 63, 64, 65, 100]) {
  const k = nodeCrypto.randomBytes(klen), m = nodeCrypto.randomBytes(77);
  const want = nodeCrypto.createHmac('sha256', k).update(m).digest();
  check('hmac key ' + klen, Buffer.from(A.hmacSha256(new Uint8Array(k), new Uint8Array(m))).equals(want));
}
// base64url round trip
for (let len = 0; len < 40; len++) {
  const b = nodeCrypto.randomBytes(len);
  const enc = A.base64urlEncode(new Uint8Array(b));
  check('b64 enc ' + len, enc === b.toString('base64url'));
  check('b64 dec ' + len, Buffer.from(A.base64urlDecode(enc)).equals(b));
}
// full signed request, compared with a canonical string built the way the Java RequestSigner builds it
const key = nodeCrypto.randomBytes(32);
const keyB64 = key.toString('base64url');
const cases = [
  ['/data?_=1700000000000', 'GET'],
  ['/logs/Data%20log%202026-12-21.csv', 'GET'],
  ['/settings', 'GET'],
  ['/acceptalarm', 'GET'],
];
for (const [url, method] of cases) {
  const ts = 1800000000, nonce = 'AbCdEfGh_123-xyz';
  const tok = A.signRequest('0123456789abcdef', new Uint8Array(key), method, url, ts, nonce);
  const path = decodeURIComponent(new URL(url, ctx.location.href).pathname);
  const q = url.includes('?') ? url.split('?')[1] : '';
  const canonical = 'OSD1\n' + method + '\n' + path + '\n' + q + '\n' + ts + '\n' + nonce;
  const sig = nodeCrypto.createHmac('sha256', key).update(canonical).digest('base64url');
  check('signed ' + url, tok === '0123456789abcdef.' + ts + '.' + nonce + '.' + sig);
  console.log(url, '->', tok);
}
console.log(n + ' checks, ' + fails + ' failures');
process.exit(fails ? 1 : 0);
