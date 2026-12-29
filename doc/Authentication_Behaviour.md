# Web Server Authentication: Behaviour Specification

This document describes how authentication works for the local web server (port 8080) on the host device, and lists every exception. Each rule has an ID so it can be referenced by tests.

It does not cover the remote data-sharing API (osdapi). That API uses its own login token, stored under `webApiAuthToken`, and is unrelated to the rules below.

The signature format is in `doc/NetworkDatasourcePairing.md`.

## 1. Settings

Settings are on the **Remote Access** page, a top-level settings page next to Data Source and Seizure Detector. The page is hidden when the Data Source is Network, because the web server does not run in that mode.

| Setting | Key | Default | Effect |
|---|---|---|---|
| Require Authentication | `RequireAuthentication` | **on** | When off, remote requests are not checked for a credential (see R-3). Turning it off asks for confirmation, because any device on the network can then connect. |
| Add a remote device | — | — | Asks how the device should pair. *Show a QR code* shows a code that a Network Data Source scans (see section 5.2). *Show a 6-digit PIN* opens the Connect screen, for a browser or a Network Data Source. The main menu has the same item. Shown only while Require Authentication is on (and, in the main menu, when the data source is not Network). |
| Paired devices | — | — | Lists every paired browser and Network Data Source. Tapping one, then confirming, removes it. "Log Out All" removes every device after confirmation (see T-4). |

Changing these settings takes effect on the next request. The server does not need to restart.

These keys must not appear in the XML that `SettingsUtil.getPreferenceResourceIds()` reads. If they did, `POST /config` could change them from a remote device.

## 2. Definitions

- **Local request**: a request whose source address is a loopback address (127.0.0.0/8 or `::1`). This means it comes from the host device itself.
- **Remote request**: any request that is not local.
- **Paired device**: a browser or a Network Data Source that has a device entry in the store. It holds a 256-bit key and signs each request with it. A browser and a Network Data Source are paired in the same way and are treated the same way.
- **Page**: `/`, `/index.html`, `/logfiles.html`, and the files under `/js/`, `/css/` and `/img/`, plus `/favicon.ico`. These contain no data.
- **Data**: everything else, including `/data`, `/settings`, `/spectrum`, `/logs`, `/acceptalarm` and `/config`.

## 3. Access Rules

Rules are applied in the order listed. The first rule that matches decides the result.

| ID | Condition | Result |
|---|---|---|
| R-1 | *(removed)* | There is no Enable Remote Access switch. Remote access is always possible, and Require Authentication decides whether it needs a credential. A stored `EnableRemoteAccess` value from an earlier test build is ignored. |
| R-2 | Request is local | **Allowed** for every path, without a credential. |
| R-3 | Require Authentication is off | **Allowed** for every path, without a credential. |
| R-4 | Request is remote, Require Authentication is on, and the path is `/auth/session` | **403 Forbidden** (`/auth/session` is local-only). |
| R-5 | Request is remote, Require Authentication is on, and the path is `/auth/connect` or `/auth/status` | **Allowed** without a credential. |
| R-6 | Request is remote, Require Authentication is on, and the `Authorization` value contains dots | Checked by rules S-1 to S-3. |
| R-7 | Request is remote, Require Authentication is on, and the path is a page (see section 2) | **Allowed** without a credential. The page shows the PIN form when it has no credential. |
| R-8 | Request is remote, Require Authentication is on, the path is data, and there is no valid signed credential | **401 Unauthorized** (`WWW-Authenticate: Bearer`). |

A value in the `Authorization` header that does not contain dots is not a credential. A `session_token` cookie is never checked.

The body of a POST is read only after the rules above have allowed the request, and only for a local request or when Require Authentication is off. A remote request that has not been allowed never makes the phone copy its body to a temporary file.

Every response carries an `X-OSD-Time` header with the server's clock, in seconds (see S-5).

## 4. Signed Credentials

A paired device sends `Authorization: Bearer <id>.<unixSeconds>.<nonce>.<signature>`. The signature is HMAC-SHA256 over the method, decoded path, raw query, timestamp and nonce, keyed with the device's key.

| ID | Rule |
|---|---|
| S-1 | A signed credential is accepted only if its id matches a device entry, the signature is correct, the timestamp is within 120 seconds of the server's clock, and the nonce has not been used before. |
| S-2 | Only `GET` is accepted with a signed credential. Other methods get **403**, because the signature does not cover a request body. The page only uses `GET` for data. |
| S-3 | A device entry that has not yet made a valid request (a pending QR pairing) is accepted on its first valid request. A pending entry that is not used within 10 minutes expires. |
| S-4 | A removed device gets 401 on its next request. |
| S-5 | Every response carries `X-OSD-Time`. A device whose clock is wrong uses it to correct its own clock, and retries once. |
| S-6 | The signature covers the query string as sent. The page adds a cache-busting `_=` query to `/data`, and the signature includes it. |

## 5. Pairing

There are two ways to pair. Both create a device entry in the same store, and both give a device the same key.

### 5.1 Pairing with a PIN

| ID | Rule |
|---|---|
| P-1 | Pairing starts only from the host. The host app's Connect screen calls `POST /auth/session` from the local device and displays the PIN. |
| P-2 | The PIN has 6 digits. It is generated with `SecureRandom`. |
| P-3 | A PIN is valid for 3 minutes (180 seconds) after it is created. While the Connect screen is open, the phone makes a new PIN when the old one runs out. |
| P-4 | Creating a new session replaces any previous PIN. Only one PIN is valid at a time. |
| P-5 | `POST /auth/connect` with the correct PIN ends the session and creates a device entry. The same PIN cannot be used again. |
| P-6 | `POST /auth/connect` with a wrong PIN returns **401** and counts as a failed attempt from that address. |
| P-7 | An expired PIN, or a request made when no session is active, returns **401** with `"code": "pin_expired"` and the message "That PIN has expired. Look at the phone for the new PIN." |
| P-8 | An empty or missing PIN returns **400** "PIN is required". |
| P-9 | After 5 failed attempts from one address, that address is locked out for 5 minutes. Locked-out attempts return **401**, even with the correct PIN. |
| P-10 | Starting a new session clears all failed-attempt counts. |
| P-11 | `GET /auth/status` reports whether a session is active and, if so, the seconds remaining. It does not reveal the PIN. |
| P-12 | Pairing works even when Require Authentication is off. |
| P-13 | The response to a correct PIN contains `id` and `key` (base64url, 32 bytes). The key is returned once. No cookie is set, and the response is not cached. |
| P-14 | The name in the body (`"name"`) labels the device. Without one it is labelled `Web browser <address>`. |
| P-15 | After 10 wrong PINs in total, from any addresses, the session ends and its PIN no longer works, even for the correct PIN. A new session (P-1) is then needed. |
| P-16 | `POST /auth/connect` with a `Content-Length` over 1024 bytes returns **400** without the body being read. |
| P-17 | A wrong PIN returns **401** with `"code": "wrong_pin"` ("That PIN is not right. Check the 6 digits shown on the phone."). An address that has made too many wrong tries (P-9) gets **401** with `"code": "locked_out"`. |
| P-18 | The name of a device is cleaned before it is stored: control characters are removed, spaces are tidied, and it is cut to 64 characters. The browser page suggests a name (for example "Firefox on Windows") that the person can change. |
| P-19 | When a device pairs (by PIN, or by the first signed request after a QR code), the phone shows a notification "New device paired" with the device name. |

### 5.2 Pairing by QR code

| ID | Rule |
|---|---|
| Q-1 | Pairing starts from "Add a remote device" on the Remote Access page (or the main menu), choosing "Show a QR code". The host shows a QR code containing the host address, port, device id and key. |
| Q-2 | The QR code is valid for 10 minutes. It becomes an active device entry on its first valid request. |
| Q-3 | The receiving phone shows the name and address from the code and asks for confirmation before using it. |

## 6. Keys and Storage

| ID | Rule |
|---|---|
| T-1 | Each successful pairing creates a new, separate device entry. |
| T-2 | All device entries are stored on the host in one encrypted store (`PairedDeviceStore`), in its own preferences file (`osd_paired_devices`). Keys are encrypted with an Android Keystore key. |
| T-3 | Entries never expire. An entry stays valid until it is removed (T-4). |
| T-4 | Removing one device, or "Log Out All", deletes the matching entries after the user confirms. |
| T-5 | Keys and PINs are never written to the log. The `Authorization` and `Cookie` headers are logged as `[redacted]`. |
| T-6 | Pairing does not change the remote data-sharing token (`webApiAuthToken`). |
| T-7 | Removing one device does not affect any other device. |

## 7. Clients

| Client | How it pairs | Where the credential is kept |
|---|---|---|
| Browser (remote) | Enters the PIN on the page. The page stores the id and key, and signs every data request. | `localStorage` key `osd_credential`. It is not a cookie: JavaScript cannot read an HttpOnly cookie, and an ordinary cookie would be sent with every request and so would send the key itself. |
| Network Data Source (Android app) | Pairs by QR code, or by PIN. Signs every request. | `osd_pairing_credential` on the receiving phone (`ClientCredentialStore`), encrypted. |
| Host app (Connect screen) | Does not need a credential. It is a local request (R-2). | Nothing. |
| Watch (Garmin) | Does not need a credential. It is a local request (R-2). | Nothing. |

## 8. Exceptions Summary

The following requests are allowed without a valid credential. Any other remote request needs one.

1. Local requests (R-2).
2. All requests when Require Authentication is off (R-3).
3. `POST /auth/connect` and `GET /auth/status` from remote devices (R-5).
4. The page and its files (R-7).

Two requests are refused even when they would otherwise be allowed:

1. `POST /auth/session` from any remote device (R-4).
2. A signed credential used with a method other than `GET` (S-2).

## 9. Known Gaps

These are current behaviour that the tests should document rather than assume is correct.

- Any app on the host device can reach the server without a credential, because local requests are exempt (R-2).
- Traffic is plain HTTP. A signed request cannot be replayed (S-1), but a PIN exchange sends the device key once, in the clear, and responses are not authenticated.
- Devices never expire (T-3).
- The page is served without a credential (R-7). It contains no data, but anyone on the network can read its code.
- A browser's key is stored in `localStorage`, so any script running on the page's origin could read it. The page loads no third-party scripts.
- `crypto.subtle` is not available to a page on plain HTTP. The page therefore implements SHA-256 and HMAC itself, and its tests compare them with Node's `crypto` module.

## 10. Test Checklist

The tests are in `SdWebServerAuthTest`, `PairedDeviceStoreTest`, `ClientCredentialStoreTest`, `RequestSignerTest`, `RequestVerifierTest` and `ConnectSessionManagerTest`, and in `app/src/test/js`. The bracketed rule IDs are the ones being tested.

- [x] A stored `EnableRemoteAccess=false` from an earlier build does not refuse anything [R-1]
- [x] Local requests need no credential [R-2]
- [x] Remote requests with Require Authentication off need no credential [R-3]
- [x] Remote `POST /auth/session` gets 403 [R-4]
- [x] Remote `GET /auth/status` and `POST /auth/connect` need no credential [R-5]
- [x] The page and its files are served to a remote browser with no credential [R-7]
- [x] Data endpoints refuse remote requests with no credential, with `WWW-Authenticate: Bearer` [R-8]
- [x] A value without dots in `Authorization` is not a credential [R-8]
- [x] Correct PIN returns id and key, no token and no cookie [P-13]
- [x] The paired key signs a `GET /data` that is accepted [S-1]
- [x] The PIN cannot be used twice [P-5]
- [x] Wrong PIN returns 401 [P-6]
- [x] PIN with no active session returns 401 [P-7]
- [x] Empty PIN returns 400 [P-8]
- [x] Five wrong PINs lock out that address, even with the correct PIN [P-9]
- [x] Another address is not locked out [P-9]
- [x] A new session replaces the previous PIN [P-4]
- [x] `GET /auth/status` does not contain the PIN [P-11]
- [x] Pairing works with Require Authentication off [P-12]
- [x] The device name is stored; the default name is the browser's address [P-14]
- [x] Signed POST is refused [S-2]
- [x] Signature made with another key is refused [S-1]
- [x] Stale timestamp is refused [S-1]
- [x] Replayed request is refused [S-1]
- [x] Unknown device id is refused [S-1]
- [x] Revoked device is refused [S-4]
- [x] Pending QR device is accepted on its first request and becomes active [S-3]
- [x] Unused pending device expires after 10 minutes [S-3]
- [x] Query string is part of the signature [S-6]
- [x] Path is checked after decoding [S-6]
- [x] Ten wrong PINs from different addresses end the session; nine do not; a new session resets the count [P-15]
- [x] An oversized `/auth/connect` body is refused [P-16]
- [x] A wrong PIN, an expired PIN and a locked-out address are told apart [P-7, P-17] (`ConnectSessionManagerTest`)
- [x] A PIN lasts 3 minutes [P-3]
- [x] Device names are cleaned [P-18] (`DeviceNamesTest`); the browser sends the name it is given (`osd_auth_pairing_test.js`) and suggests one (`osd_auth_signing_test.js`)
- [x] Every response carries `X-OSD-Time` [S-5]
- [x] Two devices both work [T-1]
- [x] Removing one device leaves the others working [T-4, T-7]
- [x] "Log Out All" refuses every device [T-4]
- [x] Keys are stored encrypted, not as plain text [T-2]
- [x] Pairing does not modify `webApiAuthToken` [T-6]
- [x] The Java and JavaScript signers agree with the same known-answer vectors [S-1]
- [x] The page's pairing and signed requests work against a server that checks signatures as the phone does (`osd_auth_pairing_test.js`) [Q-1, P-13]
