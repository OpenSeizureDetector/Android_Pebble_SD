# Remote Access Authentication: Comparison and Merge Plan

> **Update (scanner patch):** scanning the pairing QR code no longer uses Google Play services.
> The `play-services-code-scanner` dependency was replaced by `com.journeyapps:zxing-android-embedded:4.3.0`
> (Apache 2.0). Statements below that pairing depends on Play services (for example P7) describe the
> earlier state. The scanner asks for the CAMERA permission when it is first opened; the typed-code
> route is offered if the phone has no camera or the permission is refused.
>
> **Update (Remote Access page):** *Enable Remote Access* was removed, and *Connect* and *Add a phone* were
> combined into *Add a remote device* (QR code or PIN). The pairing items are hidden while *Require
> Authentication* is off. Statements below about *Enable Remote Access* or the separate items describe
> the earlier state.

This document compares the two authentication implementations for the host phone's web server
(port 8080), and plans how to merge the better parts of the Peter implementation into the
`network_auth` branch without losing existing behaviour.

## 0. Status and decisions

This is revision 2 of the document. The decisions below were taken after revision 1.

| ID | Question | Decision |
|---|---|---|
| D1 | Require Authentication default | **On.** |
| D2 | Network Data Source: PIN, QR, or both? | **Both, but one underlying credential.** PIN and QR are two ways of *delivering* the same device credential. There is no second authentication method. See section 6.1. |
| D3 | Is the Connect-screen QR code needed if the Network Data Source uses Peter's QR pairing? | **No.** Peter's QR code covers the Network Data Source. A browser cannot scan Peter's `osdpair://` code, and the browser PIN is only six digits, so the Connect-screen QR (which was a non-functional placeholder) has been removed. |
| D4 | Merge the token stores into one encrypted store? | **Yes** (section 6.3). |
| D5 | Pairing controls on the Remote Access page? | **Yes** (section 6.5). |
| D6 | Clean-up | **Done in Phase 0** (section 7). |

Phase 0 was implemented on `network_auth` (commit `76cefef`). The merge (Phases 1 to 6) is implemented on
`network_auth_merge`, as described in section 12.

## 1. Sources

| Name | Location | Head | Authentication design |
|---|---|---|---|
| **Current** | `Android_Pebble_SD` (branch `network_auth`) | `78a5a8e` | PIN pairing, then a random bearer token for browsers and the Network Data Source |
| **Peter** | `../Android_Pebble_SD_Peter` (branch `QR-code-authorisation`) | `4d31c25` "Add QR pairing" | QR-code pairing, then HMAC-signed requests for the Network Data Source |

Both branches share history. The common ancestor is `0dd0da9` (Merge PR #378). Peter's
authentication work is a single commit (`4d31c25`, 21 files, +1575/-43). The current branch has
26 commits on top of the ancestor (52 files, +8284/-595), including documentation and tests.

This analysis was done by reading the code. I did not build the apps or run the tests.

### What "current behaviour" means here

The behaviour that must survive the merge, as stated in the request:

1. **Localhost needs no authentication.** Watch traffic and the host's own app arrive as local requests.
2. **Browsers keep a token.** A remote browser pairs with a PIN and then keeps its token (cookie and `localStorage`, key `osd_token`). It sends the token on every request.
3. **Network Data Source sends the token in an HTTP header.** It pairs with a PIN and sends `Authorization: Bearer <token>` on `/data` and `/acceptalarm`.

The current branch's own specification is `doc/Authentication_Behaviour.md` (rules R-1 to R-9, P-1 to P-12, T-1 to T-7). Those rules are the regression baseline.

---

## 2. The current implementation (`network_auth`)

### 2.1 Features

| Feature | Where it lives |
|---|---|
| Access rules R-1 to R-9: local bypass, remote kill switch, Require Authentication toggle, protected static files, PIN form on `/` | `webserver/SdWebServer.java` `serve()` |
| Local request test covers the whole loopback range (`127.0.0.0/8`, `::1`) | `SdWebServer.isLocalhostAddress()` |
| PIN pairing: `POST /auth/session` (localhost only), `POST /auth/connect`, `GET /auth/status` | `SdWebServer.java`, `ConnectSessionManager.java` |
| PIN is 6 digits, valid 60 s, one active PIN at a time, single use | `ConnectSessionManager.java` |
| Brute-force protection: 5 failed attempts from one IP locks that IP out for 5 minutes | `ConnectSessionManager.java` |
| Bearer token (32 hex characters) issued on successful PIN entry, returned in JSON and in an `HttpOnly` `session_token` cookie | `SdWebServer.handleAuthConnectPost()` |
| Token store: list of `{id, token, label = IP, createdAt}` in the default preferences under `webRemoteClients` | `webserver/RemoteClientStore.java` |
| Browser: PIN entry form served for `/`; token kept in `localStorage` and injected into every jQuery AJAX call | `assets/www/js/osd_auth.js`, `SdWebServer.serveAuthForm()` |
| Network Data Source: PIN dialog (`PinEntryDialog`) calls `NetworkAuthenticationHelper.authenticateWithPin()`, token stored in `networkDataSourceAuthToken`, sent as `Authorization: Bearer` | `activity/main/PinEntryDialog.java`, `webserver/NetworkAuthenticationHelper.java`, `datasource/SdDataSourceNetwork.downloadUrl()` |
| Onboarding asks for a PIN when no token is stored | `activity/onboarding/OnboardingDataSourceConfigFragment.java` |
| Host "Connect" screen: starts a session through `127.0.0.1`, shows the PIN, counts down 60 s, reports when a remote device has paired | `activity/main/ConnectActivity.java` |
| Remote Access settings page: Require Authentication (default **on**), Disable Remote Access, Connect, list of paired devices with per-device and "Log Out All" removal | `res/xml/remote_access_prefs.xml`, `activity/settings/PrefActivity.java` (`RemoteAccessPrefsFragment`) |
| Redaction: `Authorization` and `Cookie` values are logged as `[redacted]` in the request handler | `SdWebServer.redactHeaders()` |
| Tests: `SdWebServerAuthTest` (32 tests, maps to R- and P- rules), `ConnectSessionManagerTest` (10), `RemoteClientStoreTest` (8), `AuthenticationIntegrationTest` (8), `NetworkAuthenticationHelperTest` (3) | `app/src/test/.../webserver/` |

### 2.2 Problems found in the current implementation

| ID | Severity | Problem | Evidence |
|---|---|---|---|
| C1 | High | **PIN written to the log.** The full PIN is logged when a session starts, when the PIN dialog runs, and when `/auth/connect` parses its body (the body contains the PIN). | `ConnectSessionManager.java:42`, `activity/main/PinEntryDialog.java:129`, `SdWebServer.java:550` and `:561` |
| C2 | High | **Random values come from `java.util.Random`.** PINs and tokens are not cryptographically secure. `java.util.Random` has a 48-bit internal state, so the output is predictable once the state is known. | `ConnectSessionManager.java:143`, `SdWebServer.java:670` |
| C3 | High | **The host's QR code is a placeholder.** `generateQRCode()` draws a white box with a black border. It is not a QR code and cannot be scanned. | `activity/main/ConnectActivity.java:124-156` |
| C4 | Medium | **Tokens are stored in plain text** in the default preferences file (`webRemoteClients`). Anyone who can read the app's data (adb backup, rooted device) gets every token. | `webserver/RemoteClientStore.java` |
| C5 | Medium | **The Network Data Source does not handle 401.** `downloadUrl()` calls `getInputStream()`, which throws `IOException` on 401. The user sees a generic "no connection" or "error downloading data" message, and is never asked to pair again. This is the known gap in `Authentication_Behaviour.md` section 8. | `datasource/SdDataSourceNetwork.java` (~L322-350) |
| C6 | Medium | **Onboarding always requires a PIN** when no token is stored, even when the host has Require Authentication turned off. The client cannot tell what the host requires. | `OnboardingDataSourceConfigFragment.java:545` |
| C7 | Medium | **Brute-force limit depends on the IP address.** Lockout is per remote address. A 6-digit PIN with 5 tries per address per session is adequate on a home LAN, but weaker than a high-entropy secret. | `ConnectSessionManager.java` |
| C8 | Low | **Regression in test coverage.** `SdWebServerConfigTest.java` (tests for `GET/POST /config` and `/logs`, which were in the base branch) was deleted in commit `05467fc` "Implement Phase 5". This is not an authentication feature, so the deletion looks accidental. | `git show 0dd0da9:app/src/test/.../SdWebServerConfigTest.java` |
| C9 | Low | **Stale and contradictory documentation.** `Authentication_System.md` says the token is stored under `webApiAuthToken` (it is `webRemoteClients`). `SECURE_Authentication_Design.md`, `Security_Analysis_Current_vs_Proposed.md` and `RECOMMENDATION.md` describe the earlier design, where `/connect` showed the PIN to anyone. There are also phase summaries and index files at the repo root. | Repo root and `doc/` |
| C10 | Low | **Scratch files committed on this branch:** `prompt.txt`, `settings` and `data` contain a development prompt and sample JSON. They are not part of the feature. | `git show network_auth:prompt.txt` |
| C11 | Low | **Stale comment** in `ConnectActivity.java` (a "host token" comment with no code under it). | `ConnectActivity.java:99-102` |

### 2.3 Strengths to keep

* Clear, numbered access rules (R-1 to R-9) with 32 tests that check them.
* Localhost check covers the full loopback range, including `::1`.
* Kill switch ("Disable Remote Access") that refuses every remote request, including `/auth/*`.
* Require Authentication toggle, so the server can run open on a trusted network.
* PIN flow works without any setup for browsers and for the Network Data Source.
* Per-device removal and "Log Out All", with confirmation.
* Headers are redacted in logs (Peter's branch does not do this).

---

## 3. The Peter implementation (`QR-code-authorisation`)

### 3.1 Features

| Feature | Where it lives |
|---|---|
| Opt-in **"Only allow paired phones"** switch (`RequirePairedDevices`, default **off**) under General settings, "Secure access" | `res/xml/general_prefs.xml`, `PrefActivity.setupPairingPreferences()` |
| **Add a phone**: asks for a name, then shows a real QR code (ZXing) with `osdpair://v1?h=<ip>&p=8080&id=<16 hex>&k=<256-bit key>&n=<name>` | `pairing/PairDeviceDialog.java`, `pairing/PairingPayload.java` |
| Pending pairing expires after 10 minutes if the phone does not use it. The pairing becomes active on the first correctly signed request. | `pairing/PairedDeviceStore.java` (`createPending`, `markUsed`) |
| **Manage paired phones**: lists devices with name and last-seen time, removes one or all | `pairing/PairedDevicesDialog.java`, `PairedDeviceStore.revoke/revokeAll` |
| **Network Data Source "Pair with server"**: scan the QR code (Google code scanner, Play services), or type the code. The client shows the name and host and asks for confirmation. It then sets `ServerIP` to the host. | `pairing/PairWithServerPreference.java` |
| **Request signing**: `Authorization: Bearer <id>.<unixSeconds>.<nonce>.<sig>`, where `sig = base64url(HMAC-SHA256(key, "OSD1\n" + METHOD + "\n" + path + "\n" + query + "\n" + ts + "\n" + nonce))` | `pairing/RequestSigner.java` |
| **Verification**: known device, correct signature (constant-time compare), timestamp within ±120 s, nonce not seen before (in-memory cache of 4096 entries) | `pairing/RequestVerifier.java` |
| **Only GET is accepted** from paired phones, because the signature does not cover a body | `SdWebServer.checkPairedDevice()` |
| **Clock correction**: every response carries `X-OSD-Time`. The client uses it to correct its own clock and retries once if the server rejects a request because of time. | `SdWebServer.serve()`, `pairing/ClientCredentialStore.noteServerTime()`, `SdDataSourceNetwork.downloadUrl()` |
| **Encrypted secrets**: AES-256-GCM with a non-exportable Android Keystore key. Stored in `osd_paired_devices` (host) and `osd_pairing_credential` (client), separate from the normal settings. | `pairing/KeystoreSecretCipher.java`, `PairedDeviceStore`, `ClientCredentialStore` |
| **Named failures**: `NotAuthorisedException` shows "Not paired with server (Settings - Data Source - Pair with server)" | `SdDataSourceNetwork.downloadSdData()` |
| Tests: `RequestVerifierTest` (8), `PairingPayloadTest` (3). These are plain JVM tests with no Android dependency. | `app/src/test/.../pairing/` |
| Documentation: `doc/NetworkDatasourcePairing.md` | |
| Dependencies added: `com.google.zxing:core:3.5.3`, `com.google.android.gms:play-services-code-scanner:16.1.0` | `app/build.gradle` |

### 3.2 What Peter's implementation does not do

| ID | Problem | Evidence |
|---|---|---|
| P1 | **Browsers cannot authenticate at all.** There are no `/auth/*` routes, no PIN form and no login. With "Only allow paired phones" on, the paired-device check runs before routing, so `/`, `/js/*` and `/data` all return 401. The web page cannot be used remotely. | `checkPairedDevice()` runs before `switch (uri)` in `SdWebServer.serveInternal()`; `grep` finds no `/auth` routes |
| P2 | **No Disable Remote Access switch**, and no PIN form. | `grep` for `RemoteAccessDisabled` finds nothing |
| P3 | **Request headers are logged unredacted.** `Authorization` values, which are signed credentials, are written to the log. The signed values expire within 120 s, so the risk is low, but the logging is inconsistent with the current branch. | `SdWebServer.java:156` (`Object value = header.get(key)`) |
| P4 | **Local check compares the exact string `127.0.0.1`.** `::1` and the rest of `127.0.0.0/8` are treated as remote. That matters when Require Paired Devices is on. | `SdWebServer.java:164` |
| P5 | **Only GET is accepted** from paired phones, so a paired phone cannot POST settings or data. | `checkPairedDevice()` |
| P6 | **Replay cache is in memory.** After an app restart, a captured request can be replayed within its 120 s window. | `RequestVerifier.mSeenNonces` |
| P7 | **Pairing depends on Google Play services** for scanning. The typed-code fallback exists, but a phone without Play services has no QR scan. | `PairWithServerPreference.scan()` |
| P8 | **Off by default.** A new install is unprotected until the user turns the switch on. This is safe for upgrades, but protection is opt-in. | `general_prefs.xml` |

### 3.3 Strengths to keep

* **Credential never crosses the network.** The 256-bit key stays on the two phones. Only an HMAC signature is sent.
* **Replay protection**: timestamp window plus nonce cache. Captured requests cannot be reused after two minutes.
* **Forgery needs the key.** The server verifies with constant-time comparison.
* **Pending expiry**: an unused QR code stops working after 10 minutes.
* **Per-device identity and revocation**, with last-seen time, which the current branch lacks.
* **Encrypted at rest** with a Keystore key.
* **Clock correction** through `X-OSD-Time`, so a phone with the wrong time can still pair.
* **Real QR codes** and a scan-to-pair flow that sets the host address automatically.
* **Testable core**: the crypto and parsing code have no Android dependency.

---

## 4. Side-by-side comparison

| Aspect | Current (`network_auth`) | Peter (`QR-code-authorisation`) |
|---|---|---|
| Overall model | PIN pairing → bearer token | QR pairing → HMAC-signed request per call |
| Localhost exempt | Yes, full loopback range | Yes, but only the exact string `127.0.0.1` |
| Remote kill switch | Yes (`RemoteAccessDisabled`) | No |
| Require authentication switch | `RequireAuthentication`, **default on** | `RequirePairedDevices`, **default off** |
| Browser access | PIN form, then token in cookie and `localStorage` | Open when pairing is off. When pairing is on, browsers get 401 for everything, and there is no way for a browser to pair. |
| Network Data Source pairing | PIN typed into the app | QR scan, or typed code |
| Network Data Source credential on the wire | Bearer token (reusable) | Signed per request (not reusable after 120 s) |
| Replay protection | None | Timestamp window and nonce cache |
| Allowed methods for remote clients | All | GET only (when enabled) |
| Brute-force protection | PIN attempts per IP, 5 min lockout | Not needed: 256-bit key |
| Credential strength | 128 bits claimed, but from `java.util.Random` (C2) | 256-bit key from `SecureRandom` |
| Credential lifetime | Until removed | Until removed; pending QR offers expire after 10 min |
| Storage | Plain text in default preferences | AES-GCM with Keystore key, in separate preference files |
| Secrets in logs | PIN logged (C1). Headers redacted. | Headers logged unredacted (P3) |
| Host QR code | Placeholder, not a QR code (C3) | Real QR code (ZXing) |
| Device list | IP address label, per-device removal, Log Out All | Name, last-seen, per-device removal, Revoke All |
| Clock handling | Not needed | `X-OSD-Time` correction and one retry |
| Network Data Source 401 handling | Generic error (C5) | Named "not paired" message |
| Onboarding | Always PIN when no token (C6) | No pairing step in onboarding |
| Play services dependency | No | Yes, for scanning |
| Tests | 61 auth-related tests, JVM and Robolectric | 11 pure JVM tests, no server tests |
| Docs | Many, several stale (C9) | One short page, `NetworkDatasourcePairing.md` |
| Changes outside auth | Large `PrefActivity` refactor (738 lines) | Small edits to `PrefActivity` (50 lines) |

---

## 5. Which parts of Peter's work are better

Peter's branch is better in these areas, and the merge should take them:

1. **Signed requests and replay protection** for the Network Data Source (`RequestSigner`, `RequestVerifier`).
2. **Encrypted storage** of secrets with a Keystore key (`KeystoreSecretCipher`, `SecretCipher`).
3. **Separate preference files** for secrets (`osd_paired_devices`, `osd_pairing_credential`).
4. **Real QR codes**, and the scan-to-pair flow that fills in the host address (`PairDeviceDialog`, `PairWithServerPreference`).
5. **Device identity and management**: names, last-seen time, pending expiry, Revoke All (`PairedDeviceStore`, `PairedDevicesDialog`).
6. **Clock correction** through `X-OSD-Time` (`ClientCredentialStore.noteServerTime`).
7. **Named "not paired" errors** on the Network Data Source (`NotAuthorisedException`).
8. **Pure JVM unit tests** for the crypto and parsing code (`RequestVerifierTest`, `PairingPayloadTest`).

The current branch is better in these areas, and the merge must keep them:

1. **Browser access** (PIN form, token in cookie and `localStorage`). Peter has nothing here.
2. **Localhost detection** over the full loopback range.
3. **Disable Remote Access** kill switch.
4. **PIN flow** for the Network Data Source (so existing behaviour is unchanged).
5. **Rule-based specification and 32 tests** for the access rules.
6. **Header redaction** in logs.
7. **Require Authentication** on by default (decision D1 below).

---

## 6. Target design after the merge

### 6.1 Credential types

| Client | Credential | Sent as | Created by | Stored on the host | Stored on the client |
|---|---|---|---|---|---|
| Host app (watch, own UI) | none | (local request) | n/a | n/a | n/a |
| Remote browser | browser token | cookie `session_token` and `Authorization: Bearer <token>` | PIN (`/auth/connect`) | encrypted store, kind `browser` | `localStorage` `osd_token` (cookie is set by the server) |
| Network Data Source (PIN **or** QR, same result) | signed device credential `id.ts.nonce.sig` | `Authorization: Bearer <id>.<ts>.<nonce>.<sig>` (GET only) | PIN (`PinEntryDialog`) or QR scan (`PairWithServerPreference`) | encrypted store, kind `device`, with HMAC key | `osd_pairing_credential` (`ClientCredentialStore`) |

The Network Data Source has **one** credential and one authorisation path. PIN and QR are two ways of
delivering that credential to the phone:

* **QR:** the transmitter shows Peter's `osdpair://` code. The key is shown on screen and never crosses the network.
* **PIN:** the receiver sends the PIN to `POST /auth/connect` with `"client": "device"`. The server creates a `device`
  entry and returns its id and key once. After that the PIN is not needed again.

The PIN route sends the key over plain HTTP once, inside the 60-second PIN window. A passive observer who captures
that response could sign requests with it. That is the same exposure as the current bearer token, which an observer
could also reuse indefinitely. The QR route avoids it, so QR is the recommended way to pair. The PIN route is kept
so that existing workflows still work.

Browsers do not use this credential. They keep the PIN and bearer token: `crypto.subtle` (needed to sign requests in JavaScript)
exists only in secure contexts (HTTPS or `localhost`). A browser on `http://192.168.x.x` does not have it, so a
browser cannot compute an HMAC signature without a pure-JavaScript implementation. Browsers therefore keep the
PIN and bearer token. The QR (signed) mode is for the Java Network Data Source.

The server must tell the two bearer forms apart. A bearer token is 32 hex characters and has no dots. A signed
credential has three dots. The server treats a value with three dots as a signed credential, and any other
value as a bearer token.

### 6.2 Server decision order (`SdWebServer.serve()`)

Current rules R-1 to R-9 keep their order, with the signed-credential check added:

| Step | Condition | Result | Source |
|---|---|---|---|
| 1 | Remote and Disable Remote Access is on | 403 for every path | R-1 (current) |
| 2 | Local request (loopback range) | Allowed | R-2 (current) |
| 3 | Require Authentication off | Allowed | R-3 (current) |
| 4 | `POST /auth/session` from remote | 403 | R-4 (current) |
| 5 | `POST /auth/connect`, `GET /auth/status` | Allowed | R-5 (current) |
| 6 | `Authorization` value has three dots (signed credential) | Verify with `RequestVerifier`. If OK, allow GET only. Otherwise 401 or 403 (POST). | Peter `checkPairedDevice()`, new in merge |
| 7 | Bearer token or `session_token` cookie matches a browser entry in the store | Allowed (any method) | R-9 (current), using the new store |
| 8 | Static file under `/js/`, `/css/`, `/img/`, `/favicon` without a valid credential | 401 | R-6 (current) |
| 9 | `/` or `/index.html` without a valid credential | PIN form, 401 | R-7 (current) |
| 10 | Anything else without a valid credential | 401, `WWW-Authenticate: Bearer` | R-8 (current) |

`X-OSD-Time` is added to every response by a wrapper around `serve()` (Peter). It is harmless to
browsers and needed for signed clients.

### 6.3 Storage

One encrypted store, `PairedDeviceStore` (from Peter), with a new `kind` field:

* `kind = "device"`: a Network Data Source. Created by a QR scan (pending until its first valid request, as in Peter's design) or by a PIN exchange (active at once). Has an id, a name, a 256-bit HMAC key (encrypted), `createdAt`, `lastSeen`, and `pending`.
* `kind = "browser"`: a browser token. Has an id, a label (the IP address, as now), `createdAt`, `lastSeen`, and a **SHA-256 hash of the token** (no HMAC key). The hash is used for lookup. The plain token is never stored, which is better than the current branch.

Rules:

* `RequestVerifier.KeyLookup.getKey()` returns keys only for `kind = "device"` entries. Browser entries must never be usable as HMAC keys.
* Migrate the old `webRemoteClients` entries once: hash the token, create a `browser` entry, then remove the old key. If the old key is absent, do nothing.
* `RemoteClientStore` is then removed. `RemoteClientStoreTest` tests move to `PairedDeviceStoreTest`.
* "Log Out All" calls `revokeAll()`, which removes both kinds. "Remove" removes one entry.

Preference files are separate from the normal settings. Keep `RemoteAccessDisabled`, `RequireAuthentication` and the new store out of the XML lists used by `SettingsUtil.getPreferenceResourceIds()`. Today `remote_access_prefs.xml` is not in that list, so `/config` cannot read or change those switches. That is what keeps a paired device from turning off authentication through `POST /config`. The merge must not add that XML to the list without a guard.

### 6.4 Client behaviour (`SdDataSourceNetwork.downloadUrl`)

1. Send the stored device credential (`ClientCredentialStore`) if there is one. Otherwise send no header.
2. Use Peter's retry: if the server's clock is wrong, correct it from `X-OSD-Time` and retry once.
3. On 401 or 403, throw `NotAuthorisedException` with a message that tells the user what to do. This fixes C5.
4. The Network Data Source only uses GET, so the GET-only rule does not affect it.

PIN pairing and QR pairing both call `ClientCredentialStore.save()`. Pairing by either method replaces any earlier
credential for the same host. The `networkDataSourceAuthToken` preference is no longer used. The branch is not
released, so no migration is needed.

### 6.5 Host UI

The Remote Access page (`remote_access_prefs.xml`) becomes:

* Require Authentication (default on, decision D1)
* Disable Remote Access
* Connect (PIN shown as large text, no QR code, see D3)
* Add a phone (Peter's `PairDeviceDialog`, signed credential for the Network Data Source)
* Paired devices (Peter's `PairedDevicesDialog` extended to list browser and device entries, with Revoke and Revoke All)

The duplicate device list in `RemoteAccessPrefsFragment` is replaced by `PairedDevicesDialog`. Keep the current rule that hides the page when the Data Source is Network.

### 6.6 Network Data Source UI

`network_datasource_prefs.xml` keeps the current **Authenticate** entry (PIN) and adds Peter's
`PairWithServerPreference` (scan or type code, remove). Both lead to the same device credential. `ServerIP` is set
from the scanned host, as Peter does. After a PIN pairing the host address is already known, so `ServerIP` is left as it is.

Onboarding (C6): try `GET /data` without a credential first. If the host answers 200, skip the PIN step. If it answers 401, show the PIN button as now. This needs only a small change in `OnboardingDataSourceConfigFragment`.

---

## 7. Implementation plan

Each phase ends with a green build and tests. Do not start a phase until the previous one is green.

### Phase 0: Clean up the current branch (no Peter code yet)

Status: **done** on `network_auth`.

1. Restored `SdWebServerConfigTest.java` from `0dd0da9` (C8).
2. Removed the PIN from all log output (C1): `ConnectSessionManager`, `PinEntryDialog`, and the body and PIN logs in `SdWebServer.handleAuthConnectPost()`.
3. Replaced `java.util.Random` with `java.security.SecureRandom` for PINs and tokens (C2). The PIN is still 6 digits and the token still 32 hex characters.
4. Removed the scratch files `prompt.txt`, `settings` and `data`, which were committed on this branch and are not part of the feature (C10).
5. Moved the superseded documents (C9) into `doc/archive/`, with a README explaining why. Rewrote `doc/Authentication_System.md` to match the code, and updated the known-gaps list in `Authentication_Behaviour.md`.
6. Removed the placeholder QR code from the Connect screen (C3, decision D3): the layout element, the drawing code, and the unused `qr_code_desc` string. The PIN is shown as large text.
7. Removed the stale comment in `ConnectActivity` (C11).

**Exit test: passed.** `SdWebServerAuthTest` (32), `ConnectSessionManagerTest` (10), `RemoteClientStoreTest` (8), `AuthenticationIntegrationTest` (8), `NetworkAuthenticationHelperTest` (3), `SdDataSourceNetworkTest` (2), `ServiceConnectedActivityTest` (9) and `SdWebServerConfigTest` (4) all pass (76 auth-related tests).

The restored `SdWebServerConfigTest` failed at first with 401, because it was written before authentication and its requests did not come from localhost. Its test helper now sets `remote-addr` to `127.0.0.1`, which matches how the host app calls these endpoints. No production code was changed for this.

The full unit suite has one failure, `PrefActivityTest.testPebbleSettingsOnlyVisibleForPebbleDataSource`. It also fails on the committed branch without these changes, so it is pre-existing and was not touched here.

### Phase 1: Bring in Peter's pairing package (no behaviour change)

Peter's change is one commit on the same base, so it can be cherry-picked. Expect conflicts only in the
files the current branch has also changed.

```
git switch -c network_auth_merge network_auth
git cherry-pick 4d31c25        # resolve conflicts (see below)
```

Expected conflicts and how to resolve them:

| File | Resolution |
|---|---|
| `webserver/SdWebServer.java` | Take the current version. Add the Peter changes in Phase 2. |
| `datasource/SdDataSourceNetwork.java` | Take the current version. Add the Peter changes in Phase 4. |
| `activity/settings/PrefActivity.java` | Take the current version. Re-apply the Peter changes by hand in Phase 5 (the file is now split into fragments and was heavily refactored on this branch). |
| `res/values/strings.xml` | Keep both sets of strings. |
| `CHANGELOG.md` | Keep both entries. |
| `app/build.gradle` | Keep Peter's two dependencies. |

If the cherry-pick is awkward, the same result comes from `git checkout 4d31c25 -- app/src/main/java/uk/org/openseizuredetector/pairing app/src/test/java/uk/org/openseizuredetector/pairing doc/NetworkDatasourcePairing.md`, followed by hand edits.

Files that come across without change: `RequestSigner`, `RequestVerifier`, `PairingPayload`, `SecretCipher`, `KeystoreSecretCipher`, `ClientCredentialStore`, `PairedDeviceStore` (to be extended in Phase 3), `PairDeviceDialog`, `PairedDevicesDialog`, `PairWithServerPreference`, and their tests.

**Exit test:** the project compiles. `RequestVerifierTest` and `PairingPayloadTest` pass. The app behaves exactly as before, because nothing calls the new code yet.

### Phase 2: Accept signed credentials on the server

Edit `SdWebServer.serve()` by adding step 6 of section 6.2, using Peter's `checkPairedDevice()` logic.

1. Replace the exact `"127.0.0.1"` check with the current `isLocalhostAddress()`. Do not change the current behaviour (P4).
2. Add the signed check after the Disable Remote Access check, and after the Require Authentication check, so that the existing rules keep their order.
3. Keep "signed = GET only" (P5, decision D6).
4. Add `X-OSD-Time` through Peter's `serve()` wrapper.
5. Redact `Authorization` in the header logging loops (fixes P3). Use the current `redactHeaders()` helper.
6. Keep the browser bearer and cookie checks, now using the store from Phase 3. For this phase they can still use `RemoteClientStore`.

**Tests to add to `SdWebServerAuthTest`:**

* Valid signed GET from remote is allowed when Require Authentication is on.
* Signed POST from remote is refused with 403.
* Bad signature, stale timestamp, replayed nonce and unknown device each return 401.
* A pending device becomes active after its first valid request (`markUsed`).
* A revoked device returns 401.
* Signed credential is ignored when Require Authentication is off (still allowed).
* Browser bearer token still works when signed credentials are enabled.
* `/` with a valid signed credential serves the page.
* `X-OSD-Time` is present on responses.
* Local request with no credential is still allowed (R-2).

**Exit test:** all Phase 1 tests, all existing R- and P- rule tests, and the new tests pass.

### Phase 3: Use one encrypted store for all remote credentials

1. Extend `PairedDeviceStore` with `kind` (`device` or `browser`), a SHA-256 token hash for browser entries, and `findBrowserByToken(String token)`. Lookup must use a constant-time comparison on the hash.
2. Restrict `getKey()` to `device` entries (see section 6.3).
3. Add `addBrowser(label)` (returns the plain token once, to be sent back to the browser), used by `handleAuthConnectPost()`.
4. Replace the `RemoteClientStore` calls in `SdWebServer` and `RemoteAccessPrefsFragment` with `PairedDeviceStore`.
5. Migrate `webRemoteClients` once (section 6.3), then delete the old key.
6. Generate tokens with `SecureRandom` (done in Phase 0, reuse the same helper as `RequestSigner.randomBytes`).
7. Use a fake `SecretCipher` in Robolectric tests, because the Keystore is not available there.

**Tests:** `RemoteClientStoreTest` moves to `PairedDeviceStoreTest`, with the same cases plus: hash storage (the plain token is not in the stored JSON), migration, browser entries are not returned by `getKey()`, `revokeAll` removes both kinds, and `Log Out All` (T-4) still removes browser tokens.

**Exit test:** the behaviour spec T-1 to T-7 all pass.

### Phase 4: Network Data Source uses signed credentials, with PIN as fallback

1. Replace `downloadUrl()` in `SdDataSourceNetwork` with Peter's version (`ClientCredentialStore.authorizationHeader`, clock retry, `NotAuthorisedException`). This is the only credential the client sends.
2. Server: `POST /auth/connect` accepts `"client": "device"` (plus a `name`). For a valid PIN it creates an active `device` entry and returns `{"status":"ok","id":...,"key":...}`. Without `"client"` it behaves as now and returns a browser token. This is the only server change in this phase.
3. `NetworkAuthenticationHelper.authenticateWithPin()` sends `"client": "device"` and stores the result with `ClientCredentialStore.save()`, instead of writing `networkDataSourceAuthToken`.
4. Make the 401 or 403 message say what to do (fixes C5). Use Peter's wording.
5. Onboarding change (C6): probe `/data` without a credential first.

**Tests:** `SdDataSourceNetworkTest` covers: credential sent when paired by QR; credential sent when paired by PIN; no header when not paired; 401 gives `NotAuthorisedException`; clock retry runs once. Server tests in `SdWebServerAuthTest` cover `"client": "device"` (creates a device entry, returns key once, PIN cannot be reused).

**Exit test:** the Network Data Source can read `/data` and call `/acceptalarm` from a paired host with Require Authentication on, after pairing by QR and after pairing by PIN. Both leave the same stored credential type.

### Phase 5: Host UI

1. Port Peter's "Secure access" items into the Remote Access page (`remote_access_prefs.xml` and `RemoteAccessPrefsFragment`), as in section 6.5. Keep the existing visibility rule for the Network data source.
2. The Connect screen has no QR code (decision D3; placeholder removed in Phase 0). Peter's QR is only shown by "Add a phone", using `PairDeviceDialog.makeQr`.
3. Replace `RemoteAccessPrefsFragment`'s device dialog with `PairedDevicesDialog`.
4. Re-apply Peter's `PrefActivity` changes by hand, in the fragment structure the branch now has.
5. Add English strings from Peter's `values/strings.xml` block. Translations can follow later; Android falls back to English.

**Exit test:** manual test on two phones (section 8).

### Phase 6: Documentation

1. Rewrite `doc/Authentication_Behaviour.md` with the new rules. Add rules S-1 to S-n for signed credentials, and P/T rules for `device` entries.
2. Update `doc/NetworkDatasourcePairing.md` so that it describes the merged flow, including PIN fallback.
3. Update `doc/WEB_SERVER_API.md` with `X-OSD-Time` and the `Authorization` forms.
4. Update `CHANGELOG.md`.

---

## 8. Test plan

Automated (run on each phase):

* JVM: `RequestVerifierTest`, `PairingPayloadTest`, `RequestSignerTest` (new, if needed).
* Robolectric: `SdWebServerAuthTest` (all rules), `PairedDeviceStoreTest`, `SdDataSourceNetworkTest`, `SdWebServerConfigTest`.

Manual, on two phones (transmitter with the watch, receiver on Network source):

1. Fresh install, Require Authentication on: the browser on another device shows the PIN form. The PIN works once. The browser then loads `/data` and keeps working after an app restart.
2. Watch still sends data while the transmitter is locked down (localhost).
3. Network source: QR pairing, then `/data` works. Remove the device on the transmitter, and the receiver shows the "not paired" message.
4. Network source: PIN pairing still works (existing behaviour).
5. Disable Remote Access: every remote request fails, and the host's own Connect screen still works.
6. Require Authentication off: remote browser and Network source work without credentials.
7. Change the phone's clock by 10 minutes on the receiver: it still pairs (clock correction).
8. QR code not used within 10 minutes: the receiver gets "not paired".

---

## 9. Risks

| Risk | Effect | Mitigation |
|---|---|---|
| Keystore key lost (restore from backup, factory reset) | Encrypted credentials become unreadable. Devices must pair again. | Treat as "not paired". Document it. Browser tokens are lost too, so users must PIN again. |
| Play services not present | No QR scan on the receiver | Typed code fallback (Peter's design). |
| `PrefActivity` conflicts | Lost changes, or broken fragments | Re-apply Peter's changes by hand in Phase 5, then review against the branch's fragment structure. |
| Clock skew | Signed requests rejected | `X-OSD-Time` correction and one retry (Peter). |
| Two credential types confuse users | Unclear which is in use | Only one credential per host is kept (section 6.4). The Remote Access list shows the type of each entry. |
| Plain HTTP | Browser tokens and PIN can be read on the LAN | Unchanged from both branches. Known limitation. Future: TLS with a pinned certificate in the QR code (Peter's QR format is versioned for this). |
| Localhost is trusted | Any app on the host device can use the server without a credential | Unchanged, per requirement. Note in the user documentation. |

---

## 10. Decisions needed

| ID | Question | Status |
|---|---|---|
| D1 | Require Authentication default | **Decided: on.** |
| D2 | Network Data Source: PIN, QR, or both | **Decided: both, one credential** (section 6.1). QR is recommended because the key never crosses the network. |
| D3 | Is the Connect-screen QR needed? | **Decided: no.** Removed in Phase 0. |
| D4 | One store or two | **Decided: one encrypted store** (`PairedDeviceStore`, Phase 3). |
| D5 | Where pairing controls live | **Decided: Remote Access page.** |
| D6 | Clean-up | **Decided and done** (Phase 0). |
| D7 | Keep "signed credentials are GET only" | Open. Recommended: yes for now. Add body signing later if remote POST from the Network Data Source is needed. |
| D8 | Create the merge branch `network_auth_merge` now | Open. Phase 1 (cherry-pick of Peter's pairing commit) starts it. |
| D9 | Signed credential as the single Network Data Source credential (section 6.1) | Open. This is my reading of decision D2. The alternative is to keep a bearer token for the Network Data Source, with QR only transporting the PIN. That keeps the current header format but gives up the replay protection and the key-based design. |

---

## 11. Appendix: file mapping

| File | Current (`network_auth`) | Peter (`QR-code-authorisation`) | Merge action |
|---|---|---|---|
| `webserver/SdWebServer.java` | PIN and bearer auth, 826 lines | Signed check, 465 lines | Merge (Phase 2) |
| `webserver/ConnectSessionManager.java` | PIN sessions | none | Keep. Fix C1, C2 (Phase 0). |
| `webserver/NetworkAuthenticationHelper.java` | PIN client, token in prefs | none | Keep for PIN fallback. Clear QR credential on success (Phase 4). |
| `webserver/RemoteClientStore.java` | Plain-text token list | none | Replace with `PairedDeviceStore` (Phase 3) |
| `pairing/*` | none | 10 classes | Take as-is (Phase 1). Extend `PairedDeviceStore` (Phase 3). |
| `datasource/SdDataSourceNetwork.java` | Bearer header only | Signed header, clock retry, `NotAuthorisedException` | Merge (Phase 4) |
| `activity/main/ConnectActivity.java` | PIN screen (placeholder QR removed in Phase 0) | none | Keep. |
| `activity/main/PinEntryDialog.java` | PIN dialog | none | Keep. Fix log (Phase 0). |
| `activity/onboarding/OnboardingDataSourceConfigFragment.java` | PIN step when no token | none | Keep. Add probe (Phase 4). |
| `activity/settings/PrefActivity.java` | Fragment-based, 738-line diff | 50-line addition | Re-apply Peter's changes by hand (Phase 5) |
| `res/xml/remote_access_prefs.xml` | Require Auth, Disable, Connect, Devices | none | Add Add-device and Paired-devices items (Phase 5) |
| `res/xml/general_prefs.xml` | none | "Secure access" category | Move the items to the Remote Access page (D5) |
| `res/xml/network_datasource_prefs.xml` | PIN "Authenticate" entry | Pair-with-server entry | Keep both (Phase 4) |
| `assets/www/js/osd_auth.js` | Token store and jQuery injection | none | Keep. |
| `app/build.gradle` | none | ZXing and code scanner | Take Peter's two dependencies (Phase 1) |
| Tests | 61 auth tests | 11 pairing tests | Keep all. Add tests per phase. |
| Docs | Many, some stale | `NetworkDatasourcePairing.md` | Consolidate (Phase 6) |

## 12. Implementation status

The merge is on branch `network_auth_merge`. It follows sections 6 and 7, with the changes below.

| Phase | Status |
|---|---|
| 0. Clean-up | Done (`network_auth`, `76cefef`) |
| 1. Cherry-pick Peter's pairing commit (`4d31c25`) | Done. The three conflicting files were taken from the current branch and Peter's changes re-applied by hand. Peter's "Secure access" section in `general_prefs.xml` was not taken (D5). |
| 2. Signed device credentials on the server | Done (`SdWebServer.serve()`, `checkDeviceCredential()`) |
| 3. One encrypted store | Done. `PairedDeviceStore` holds browser entries (hashed tokens) and device entries (encrypted keys). `RemoteClientStore` was removed. Old tokens are imported once. |
| 4. Network Data Source uses one credential | Done. QR and PIN both save the credential with `ClientCredentialStore`. `/auth/connect` accepts `"client": "device"`. Onboarding no longer asks for a PIN when the host answers `/data` with 200. |
| 5. Host UI | Done. Remote Access page: Require Authentication, Enable Remote Access, Connect, Add a phone, Paired devices. |
| 6. Documentation | Done. `Authentication_Behaviour.md`, `NetworkDatasourcePairing.md`, `Authentication_System.md`, `WEB_SERVER_API.md`, and the CHANGELOG entry have been updated. |

### Differences from the plan

* **Enable Remote Access replaces Disable Remote Access**, as requested. Default on. The key is `EnableRemoteAccess`.
* **Connect screen:** the PIN is shown as text, with no QR code (decision D3).
* **Network Data Source PIN route:** the PIN exchange returns the device id and key (section 6.1). The alternative, a bearer token for the Network Data Source, was not built (decision D9 was not contested).
* **Onboarding QR pairing:** the onboarding wizard now offers *Scan QR code* and *Type pairing code*, as well as the PIN, when the host needs a credential. This was missing from the first implementation. The scan, type-in and confirmation steps are shared with the settings preference in `ServerPairing`.
* **Onboarding:** the existing `validateServer()` probe already reached `/data` without a credential. It now also sends the stored credential, so a paired host is not asked for a PIN again.
* **Test seams:** `PairedDeviceStore.setInstanceForTest()` and `ClientCredentialStore.setInstanceForTest()` replace the Keystore cipher in Robolectric tests. `FakeSecretCipher` is in the test sources.
* **`ClientCredentialStore.saveCredential(host, id, key, name)`** was added. Peter's `save(PairingPayload)` now calls it.
* **Peter's unused strings** for the old "Only allow paired phones" switch were removed.

### Test results

* `SdWebServerAuthTest` 45 (32 existing, 13 new for signed credentials and the device PIN route)
* `PairedDeviceStoreTest` 13 (new)
* `ClientCredentialStoreTest` 5 (new)
* `RequestVerifierTest` 8, `PairingPayloadTest` 3, `ConnectSessionManagerTest` 10, `AuthenticationIntegrationTest` 8, `NetworkAuthenticationHelperTest` 3, `SdWebServerConfigTest` 4, `SdDataSourceNetworkTest` 2
* Full unit suite: 226 tests, one failure: `PrefActivityTest.testPebbleSettingsOnlyVisibleForPebbleDataSource`. It also fails on the committed branch without these changes.
* `:app:assembleDebug` succeeds.

### Not yet done

* Real-device testing (section 8, manual tests 1 to 8) has not been carried out.
* Translations of the new strings are English only.
* Lowest priority: the phone-side `PairedDevicesDialog` shows browser entries by their IP label. It has not been checked on a device.

### Browser signing (revision 4)

The web page now uses the same signed credential as the Network Data Source. This was not in the plan above.

* A browser pairs with the PIN and receives a device id and key. The browser token and the `session_token` cookie were removed, along with the legacy `webRemoteClients` import (the branch was never released).
* The page is served without a credential, and shows the PIN form until it is paired. Data endpoints need a signed request.
* `crypto.subtle` is not available to a page on plain HTTP (checked in headless Chrome: `isSecureContext` is false on a LAN address). The page implements SHA-256 and HMAC itself, and `app/src/test/js` checks it against Node's `crypto` module.
* The key is kept in `localStorage`, not a cookie: JavaScript cannot read an HttpOnly cookie, and an ordinary cookie would be sent with every request, which would send the key itself.

