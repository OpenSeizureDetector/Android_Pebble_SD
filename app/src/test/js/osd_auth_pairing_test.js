const fs = require('fs'), vm = require('vm'), http = require('http'), nodeCrypto = require('crypto');
const src = fs.readFileSync(require('path').join(__dirname, '../../main/assets/www/js/osd_auth.js'), 'utf8');
const devices = {};            // id -> key
let pin = '482917', pinUsed = false;
const pairBodies = [];        // the body of every request that paired a device
const server = http.createServer((req, res) => {
  let body = '';
  req.on('data', c => body += c);
  req.on('end', () => {
    res.setHeader('X-OSD-Time', String(Math.floor(Date.now() / 1000) + 30));   // phone clock 30 s ahead
    if (req.method === 'POST' && req.url === '/auth/connect') {
      const parsedBody = JSON.parse(body);
      const pinOk = parsedBody.pin === pin && !pinUsed;
      if (!pinOk) { res.writeHead(401, {'Content-Type':'application/json'}); return res.end('{"status":"error","message":"Invalid or expired PIN"}'); }
      pinUsed = true;
      pairBodies.push(parsedBody);
      const id = '0123456789abcdef', key = nodeCrypto.randomBytes(32);
      devices[id] = key;
      res.writeHead(200, {'Content-Type':'application/json'});
      return res.end(JSON.stringify({status:'ok', id, key: key.toString('base64url')}));
    }
    // Verify a signed GET the way SdWebServer does.
    const auth = req.headers['authorization'] || '';
    const m = /^Bearer ([0-9a-f]+)\.(\d+)\.([A-Za-z0-9_-]+)\.([A-Za-z0-9_-]+)$/.exec(auth);
    const u = new URL(req.url, 'http://x');
    const path = decodeURIComponent(u.pathname), query = u.search ? req.url.split('?')[1] : '';
    let ok = false;
    if (m && devices[m[1]]) {
      const canonical = 'OSD1\nGET\n' + path + '\n' + query + '\n' + m[2] + '\n' + m[3];
      const want = nodeCrypto.createHmac('sha256', devices[m[1]]).update(canonical).digest('base64url');
      const skew = Math.abs(Math.floor(Date.now()/1000) - Number(m[2]));
      ok = want === m[4] && skew <= 120;   // (the phone itself is 30 s ahead; the page must correct for it)
      if (!ok) console.log('server: refused', {skew, sigMatch: want === m[4]});
    }
    if (!ok) { res.writeHead(401, {'WWW-Authenticate':'Bearer'}); return res.end('Unauthorized'); }
    res.writeHead(200, {'Content-Type':'application/json'});
    res.end('{"alarmPhrase":"OK"}');
  });
});
server.listen(0, '127.0.0.1', async () => {
  const port = server.address().port;
  const store = {};
  const ctx = {
    document: { readyState: 'complete', addEventListener() {} },
    localStorage: { getItem: k => (k in store ? store[k] : null), setItem: (k, v) => { store[k] = String(v); }, removeItem: k => { delete store[k]; } },
    location: { href: `http://127.0.0.1:${port}/index.html` },
    console, TextEncoder, URL, crypto: globalThis.crypto, Headers, Uint8Array, DataView,
    fetch: (u, o) => fetch(new URL(u, `http://127.0.0.1:${port}/index.html`), o)
  };
  vm.createContext(ctx);
  vm.runInContext(src + '\nthis.OsdAuth = OsdAuth;', ctx);
  const A = ctx.OsdAuth;
  const log = (...a) => console.log(...a);
  // 1. unpaired: /data is refused
  let r = await A.signedFetch('/data?_=1');
  log('unpaired /data ->', r.status, '(expect 401)');
  // 2. wrong PIN
  await new Promise(res => A.pair('000000', () => { log('wrong PIN: paired?!'); res(); }, msg => { log('wrong PIN ->', msg); res(); }));
  // 3. right PIN
  await new Promise(res => A.pair(pin, () => { log('right PIN -> paired, stored:', A.hasCredential()); res(); }, msg => { log('error', msg); res(); }));
  // 4. signed /data, with the cache-busting query jQuery adds
  r = await A.signedFetch('/data?_=1700000000000');
  log('paired /data ->', r.status, await r.text(), '(expect 200)');
  // 5. PIN cannot be reused
  await new Promise(res => A.pair(pin, () => { log('reused PIN: paired?!'); res(); }, msg => { log('reused PIN ->', msg); res(); }));
  // 6. path with a space, as /logs/<name> uses
  r = await A.signedFetch('/logs/Data%20log.csv');
  log('signed /logs/Data log.csv ->', r.status, '(expect 200: the mock accepts any correctly signed path)');
  // 7. a device name is sent when one is given, and left out when not
  pin = '111111'; pinUsed = false;
  await new Promise(res => A.pair(pin, () => res(), msg => { log('named pairing failed:', msg); res(); }, "Anna's tablet"));
  let fails = 0;
  const check = (name, ok) => { log((ok ? 'ok   ' : 'FAIL ') + name); if (!ok) fails++; };
  check('no name sent when none given', pairBodies.length >= 1 && !('name' in pairBodies[0]));
  check('name sent when given', pairBodies.length >= 2 && pairBodies[1].name === "Anna's tablet");
  server.close();
  process.exit(fails ? 1 : 0);
});
