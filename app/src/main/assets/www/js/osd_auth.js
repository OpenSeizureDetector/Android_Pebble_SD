/**
 * Open Seizure Detector - request signing for the web page.
 *
 * A browser pairs with the PIN shown on the phone.  The phone then gives it a device id and a
 * 256-bit key.  The key is kept in localStorage, and every data request is signed with it:
 *
 *   Authorization: Bearer <id>.<unix seconds>.<nonce>.<signature>
 *   signature = base64url(HMAC-SHA256(key, "OSD1\n" + METHOD + "\n" + path + "\n" + query + "\n" + seconds + "\n" + nonce))
 *
 * This is the same credential and signature the Network Data Source uses (see
 * doc/NetworkDatasourcePairing.md).  crypto.subtle is not available to a page served over plain
 * HTTP, so SHA-256 and HMAC are implemented here.  crypto.getRandomValues is available over HTTP.
 *
 * The key is kept in localStorage rather than a cookie: JavaScript cannot read an HttpOnly cookie,
 * and a normal cookie would be sent with every request, which would send the key itself.
 */
const OsdAuth = (() => {
    const CREDENTIAL_KEY = 'osd_credential';   // JSON {"id": "...", "key": "<base64url>"}
    const TOKEN_VERSION = 'OSD1';
    const SERVER_TIME_HEADER = 'X-OSD-Time';

    let clockOffset = 0;      // server seconds minus local seconds, from X-OSD-Time

    // ---- credential storage ----------------------------------------------------------------

    function readCredential() {
        try {
            const text = localStorage.getItem(CREDENTIAL_KEY);
            if (!text) return null;
            const c = JSON.parse(text);
            if (!c || !c.id || !c.key) return null;
            return { id: c.id, key: base64urlDecode(c.key) };
        } catch (e) {
            console.warn('[OsdAuth] cannot read stored credential:', e);
            return null;
        }
    }

    function hasCredential() {
        return readCredential() !== null;
    }

    function saveCredential(id, keyB64) {
        localStorage.setItem(CREDENTIAL_KEY, JSON.stringify({ id: id, key: keyB64 }));
    }

    function clearCredential() {
        try {
            localStorage.removeItem(CREDENTIAL_KEY);
        } catch (e) {
            console.warn('[OsdAuth] cannot clear stored credential:', e);
        }
    }

    // ---- signing ---------------------------------------------------------------------------

    /** Learn the server's clock from a response, so a wrong phone clock cannot lock the page out. */
    function noteServerTime(headerValue) {
        const serverSeconds = parseInt(headerValue, 10);
        if (!isNaN(serverSeconds)) {
            clockOffset = serverSeconds - Math.floor(Date.now() / 1000);
        }
    }

    /**
     * The value of the Authorization header for one request, or null if there is no credential.
     * @param method   "GET" (the only method the page uses for data)
     * @param url      the request URL as it is sent, relative or absolute
     */
    function authorizationFor(method, url) {
        const credential = readCredential();
        if (!credential) return null;
        const seconds = Math.floor(Date.now() / 1000) + clockOffset;
        const nonce = base64urlEncode(randomBytes(12));
        return 'Bearer ' + signRequest(credential.id, credential.key, method, url, seconds, nonce);
    }

    /**
     * Build the credential for one request.  The path is the decoded path, because the server
     * decodes it before checking; the query is the raw query string, exactly as it is sent.
     */
    function signRequest(id, key, method, url, seconds, nonce) {
        const absolute = new URL(url, location.href);
        const hash = url.indexOf('#');
        const withoutHash = hash >= 0 ? url.slice(0, hash) : url;
        const q = withoutHash.indexOf('?');
        const query = q >= 0 ? withoutHash.slice(q + 1) : '';
        const path = decodeURIComponent(absolute.pathname);
        const canonical = TOKEN_VERSION + '\n' + method.toUpperCase() + '\n' + path + '\n' + query + '\n' +
                          seconds + '\n' + nonce;
        const signature = base64urlEncode(hmacSha256(key, utf8(canonical)));
        return id + '.' + seconds + '.' + nonce + '.' + signature;
    }

    // ---- pairing ---------------------------------------------------------------------------

    /**
     * Pair this browser with the PIN shown on the phone.
     * @param pin        the 6-digit PIN
     * @param onSuccess  called with no arguments once the credential is stored
     * @param onError    called with a message for the user
     * @param name       optional name for this browser, shown in the phone's list of paired devices
     */
    function pair(pin, onSuccess, onError, name) {
        if (!/^\d{6}$/.test(pin)) {
            onError('The PIN is 6 digits.');
            return;
        }
        fetch('/auth/connect', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(name ? { pin: pin, name: String(name).slice(0, 64) } : { pin: pin })
        })
        .then(function (resp) {
            noteServerTime(resp.headers.get(SERVER_TIME_HEADER));
            return resp.text().then(function (text) {
                let data = null;
                try { data = JSON.parse(text); } catch (e) { /* not JSON */ }
                if (resp.status === 200 && data && data.id && data.key) {
                    saveCredential(data.id, data.key);
                    onSuccess();
                } else if (resp.status === 401) {
                    onError((data && data.message) || 'The PIN is wrong or has expired. Check the PIN on the phone.');
                } else if (resp.status === 400) {
                    onError('Enter the PIN shown on the phone.');
                } else if (resp.status === 403) {
                    onError('The phone refused the request (HTTP 403).');
                } else {
                    onError('The phone did not accept the PIN (HTTP ' + resp.status + ').');
                }
            });
        })
        .catch(function () {
            onError('Cannot reach the phone. Check the address and the Wi-Fi connection.');
        });
    }

    // ---- requests --------------------------------------------------------------------------

    /** fetch() for the page's own requests, signed when there is a credential. */
    function signedFetch(url, options) {
        const opts = Object.assign({ cache: 'no-store' }, options || {});
        const method = (opts.method || 'GET').toUpperCase();
        const headers = new Headers(opts.headers || {});
        const authorization = authorizationFor(method, url);
        if (authorization) headers.set('Authorization', authorization);
        opts.headers = headers;
        return fetch(url, opts).then(function (resp) {
            noteServerTime(resp.headers.get(SERVER_TIME_HEADER));
            return resp;
        });
    }

    /**
     * jQuery: sign every $.ajax() call, and learn the server clock from its responses.
     * Call once, after jQuery has loaded.
     */
    function setupAjaxInterceptor() {
        if (typeof jQuery === 'undefined' && typeof $ === 'undefined') {
            console.warn('[OsdAuth] jQuery not available, skipping AJAX interceptor');
            return;
        }
        const jq = typeof jQuery !== 'undefined' ? jQuery : $;
        jq.ajaxSetup({
            beforeSend: function (xhr, settings) {
                const authorization = authorizationFor('GET', settings.url);
                if (authorization) {
                    xhr.setRequestHeader('Authorization', authorization);
                }
            },
            complete: function (xhr) {
                noteServerTime(xhr.getResponseHeader(SERVER_TIME_HEADER));
            }
        });
    }

    // ---- helpers ---------------------------------------------------------------------------

    function randomBytes(n) {
        const b = new Uint8Array(n);
        crypto.getRandomValues(b);
        return b;
    }

    function utf8(text) {
        return new TextEncoder().encode(text);
    }

    function concat(a, b) {
        const out = new Uint8Array(a.length + b.length);
        out.set(a, 0);
        out.set(b, a.length);
        return out;
    }

    const B64URL = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';

    function base64urlEncode(bytes) {
        let out = '';
        let i = 0;
        for (; i + 2 < bytes.length; i += 3) {
            const n = (bytes[i] << 16) | (bytes[i + 1] << 8) | bytes[i + 2];
            out += B64URL[(n >> 18) & 63] + B64URL[(n >> 12) & 63] + B64URL[(n >> 6) & 63] + B64URL[n & 63];
        }
        const rest = bytes.length - i;
        if (rest === 1) {
            const n = bytes[i] << 16;
            out += B64URL[(n >> 18) & 63] + B64URL[(n >> 12) & 63];
        } else if (rest === 2) {
            const n = (bytes[i] << 16) | (bytes[i + 1] << 8);
            out += B64URL[(n >> 18) & 63] + B64URL[(n >> 12) & 63] + B64URL[(n >> 6) & 63];
        }
        return out;
    }

    function base64urlDecode(text) {
        const out = [];
        let bits = 0;
        let value = 0;
        for (const ch of text) {
            const v = B64URL.indexOf(ch);
            if (v < 0) continue;
            value = (value << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.push((value >> bits) & 0xff);
            }
        }
        return new Uint8Array(out);
    }

    // SHA-256 (FIPS 180-4) on byte arrays.
    const K256 = new Uint32Array([
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
    ]);

    function rotr(x, n) {
        return (x >>> n) | (x << (32 - n));
    }

    function sha256(msg) {
        const len = msg.length;
        const padded = new Uint8Array(((len + 9 + 63) >> 6) << 6);
        padded.set(msg, 0);
        padded[len] = 0x80;
        const view = new DataView(padded.buffer);
        view.setUint32(padded.length - 8, Math.floor(len / 0x20000000));
        view.setUint32(padded.length - 4, (len * 8) >>> 0);

        const H = new Uint32Array([0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
                                   0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19]);
        const W = new Uint32Array(64);
        for (let off = 0; off < padded.length; off += 64) {
            for (let i = 0; i < 16; i++) W[i] = view.getUint32(off + 4 * i);
            for (let i = 16; i < 64; i++) {
                const s0 = rotr(W[i - 15], 7) ^ rotr(W[i - 15], 18) ^ (W[i - 15] >>> 3);
                const s1 = rotr(W[i - 2], 17) ^ rotr(W[i - 2], 19) ^ (W[i - 2] >>> 10);
                W[i] = (W[i - 16] + s0 + W[i - 7] + s1) >>> 0;
            }
            let a = H[0], b = H[1], c = H[2], d = H[3], e = H[4], f = H[5], g = H[6], h = H[7];
            for (let i = 0; i < 64; i++) {
                const S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
                const ch = (e & f) ^ (~e & g);
                const t1 = (h + S1 + ch + K256[i] + W[i]) >>> 0;
                const S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
                const maj = (a & b) ^ (a & c) ^ (b & c);
                const t2 = (S0 + maj) >>> 0;
                h = g; g = f; f = e;
                e = (d + t1) >>> 0;
                d = c; c = b; b = a;
                a = (t1 + t2) >>> 0;
            }
            H[0] = (H[0] + a) >>> 0; H[1] = (H[1] + b) >>> 0; H[2] = (H[2] + c) >>> 0; H[3] = (H[3] + d) >>> 0;
            H[4] = (H[4] + e) >>> 0; H[5] = (H[5] + f) >>> 0; H[6] = (H[6] + g) >>> 0; H[7] = (H[7] + h) >>> 0;
        }
        const out = new Uint8Array(32);
        const outView = new DataView(out.buffer);
        for (let i = 0; i < 8; i++) outView.setUint32(4 * i, H[i]);
        return out;
    }

    function hmacSha256(key, msg) {
        const k = new Uint8Array(64);
        k.set(key.length > 64 ? sha256(key) : key, 0);
        const ipad = new Uint8Array(64);
        const opad = new Uint8Array(64);
        for (let i = 0; i < 64; i++) {
            ipad[i] = k[i] ^ 0x36;
            opad[i] = k[i] ^ 0x5c;
        }
        return sha256(concat(opad, sha256(concat(ipad, msg))));
    }

    /**
     * A readable name for this browser, such as "Firefox on Windows", from its user-agent text.
     * Only used as a suggestion that the person can change before pairing.
     */
    function guessDeviceName(userAgent) {
        const ua = String(userAgent || '');
        let browser = 'Web browser';
        if (/Edg(e|A|iOS)?\//.test(ua)) browser = 'Edge';
        else if (/OPR\/|Opera/.test(ua)) browser = 'Opera';
        else if (/SamsungBrowser\//.test(ua)) browser = 'Samsung Internet';
        else if (/Firefox\/|FxiOS\//.test(ua)) browser = 'Firefox';
        else if (/Chrome\/|CriOS\//.test(ua)) browser = 'Chrome';
        else if (/Safari\//.test(ua)) browser = 'Safari';
        let os = '';
        if (/Windows/.test(ua)) os = 'Windows';
        else if (/Android/.test(ua)) os = 'Android';
        else if (/iPhone/.test(ua)) os = 'iPhone';
        else if (/iPad/.test(ua)) os = 'iPad';
        else if (/CrOS/.test(ua)) os = 'ChromeOS';
        else if (/Mac OS X|Macintosh/.test(ua)) os = 'Mac';
        else if (/Linux|X11/.test(ua)) os = 'Linux';
        return os ? browser + ' on ' + os : browser;
    }

    function init() {
        // Nothing to restore: the credential is read from localStorage when it is needed.
    }

    return {
        init,
        hasCredential,
        clearCredential,
        pair,
        signedFetch,
        setupAjaxInterceptor,
        noteServerTime,
        authorizationFor,
        guessDeviceName,
        // Exposed for tests of the signature.
        signRequest,
        sha256,
        hmacSha256,
        base64urlEncode,
        base64urlDecode
    };
})();

if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', () => OsdAuth.init());
} else {
    OsdAuth.init();
}
