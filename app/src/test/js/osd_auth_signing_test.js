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
// suggested device names
const uaCases = [
  ['Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:121.0) Gecko/20100101 Firefox/121.0', 'Firefox on Windows'],
  ['Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36', 'Chrome on Windows'],
  ['Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36 Edg/120.0.0.0', 'Edge on Windows'],
  ['Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36', 'Chrome on Android'],
  ['Mozilla/5.0 (Linux; Android 13; SAMSUNG SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/23.0 Chrome/115.0.0.0 Mobile Safari/537.36', 'Samsung Internet on Android'],
  ['Mozilla/5.0 (iPhone; CPU iPhone OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.2 Mobile/15E148 Safari/604.1', 'Safari on iPhone'],
  ['Mozilla/5.0 (iPhone; CPU iPhone OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/120.0.6099.119 Mobile/15E148 Safari/604.1', 'Chrome on iPhone'],
  ['Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.2 Safari/605.1.15', 'Safari on Mac'],
  ['Mozilla/5.0 (X11; Linux x86_64; rv:121.0) Gecko/20100101 Firefox/121.0', 'Firefox on Linux'],
  ['', 'Web browser'],
  [undefined, 'Web browser'],
];
for (const [ua, want] of uaCases) check('device name for ' + String(ua).slice(0, 40), A.guessDeviceName(ua) === want);
console.log(n + ' checks, ' + fails + ' failures');
process.exit(fails ? 1 : 0);
