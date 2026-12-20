# Web Server Authentication: Behaviour Specification

This document describes how authentication works for the local web server (port 8080) on the host device, and lists every exception. Each rule has an ID so it can be referenced by tests.

It does not cover the remote data-sharing API (osdapi). That API uses its own login token, stored under `webApiAuthToken`, and is unrelated to the rules below.

The network protocol for Network Data Source pairing is in `doc/NetworkDatasourcePairing.md`.

## 1. Settings

Settings are on the **Remote Access** page, a top-level settings page next to Data Source and Seizure Detector. The page is hidden when the Data Source is Network, because the web server does not run in that mode.

| Setting | Key | Default | Effect |
|---|---|---|---|
| Require Authentication | `RequireAuthentication` | **on** | When off, remote requests are not checked for a credential (see R-3). |
| Enable Remote Access | `EnableRemoteAccess` | **on** | When off, every remote request is refused (see R-1). |
| Connect | — | — | Opens the Connect screen, which shows a PIN. |
| Add a phone | — | — | Shows a QR code that a Network Data Source scans to pair (see section 4). |
| Paired devices | — | — | Lists every paired web browser and Network Data Source. Tapping one, then confirming, removes it. "Log Out All" removes every entry after confirmation (see T-4). |

Changing these settings takes effect on the next request. The server does not need to restart.

These keys must not appear in the XML that `SettingsUtil.getPreferenceResourceIds()` reads. If they did, `POST /config` could change them from a remote device.

## 2. Definitions

- **Local request**: a request whose source address is a loopback address (127.0.0.0/8 or `::1`). This means it comes from the host device itself.
- **Remote request**: any request that is not local.
- **Browser entry**: a web browser that entered a PIN. It holds a random token.
- **Device entry**: a Network Data Source that paired by QR code or by PIN. It holds a 256-bit key that signs each request.
- **Paired**: having a browser entry or a device entry in the store.

## 3. Access Rules

Rules are applied in the order listed. The first rule that matches decides the result.

| ID | Condition | Result |
|---|---|---|
| R-1 | Request is remote and Enable Remote Access is off | **403 Forbidden** for every path, including `/auth/*`. |
| R-2 | Request is local | **Allowed** for every path, without a credential. Localhost is always exempt from authentication. |
| R-3 | Require Authentication is off | **Allowed** for every path, without a credential. |
| R-4 | Request is remote, Require Authentication is on, and the path is `/auth/session` | **403 Forbidden** (`/auth/session` is local-only). |
| R-5 | Request is remote, Require Authentication is on, and the path is `/auth/connect` or `/auth/status` | **Allowed** without a credential. |
| R-6 | Request is remote, Require Authentication is on, the `Authorization` value contains dots (a signed device credential) | Checked by rules S-1 to S-4. |
| R-7 | Request is remote, Require Authentication is on, and the path starts with `/js/`, `/css/`, `/img/` or `/favicon` | **401 Unauthorized** without a valid browser token. Static files are protected in the same way as data. |
| R-8 | Request is remote, Require Authentication is on, the path is `/` or `/index.html`, and there is no valid credential | **401 Unauthorized** with the PIN entry form. |
| R-9 | Request is remote, Require Authentication is on, the path is any other path, and there is no valid credential | **401 Unauthorized** (`WWW-Authenticate: Bearer`). |
| R-10 | Request is remote, Require Authentication is on, and a valid browser token is supplied | **Allowed**. |

A browser token is supplied either as an `Authorization: Bearer <token>` header or as a `session_token` cookie. If the header is present, it is used; the cookie is only checked when there is no Bearer header.

A browser token is valid only if it matches a browser entry (see T-2).

Every response carries an `X-OSD-Time` header with the server's clock, in seconds (see S-5).

## 4. Signed Device Credentials (Network Data Source)

A Network Data Source sends `Authorization: Bearer <id>.<unixSeconds>.<nonce>.<signature>`. The signature is HMAC-SHA256 over the method, path, query, timestamp and nonce, keyed with the device's key.

| ID | Rule |
|---|---|
| S-1 | A signed credential is accepted only if its id matches a device entry, the signature is correct, the timestamp is within 120 seconds of the server's clock, and the nonce has not been used before. |
| S-2 | Only `GET` is accepted with a signed credential. Other methods get **403**, because the signature does not cover a request body. |
| S-3 | A device entry that has not yet made a valid request (a pending QR pairing) is accepted on its first valid request. A pending entry that is not used within 10 minutes expires. |
| S-4 | A removed device gets 401 on its next request. |
| S-5 | Every response carries `X-OSD-Time`. A device whose clock is wrong uses it to correct its own clock, and retries once. |

## 5. Pairing

There are two ways to pair. Both create a device entry or a browser entry in the same store.

### 5.1 Pairing with a PIN

| ID | Rule |
|---|---|
| P-1 | Pairing starts only from the host. The host app's Connect screen calls `POST /auth/session` from the local device and displays the PIN. |
| P-2 | The PIN has 6 digits. It is generated with `SecureRandom`. |
| P-3 | A PIN is valid for 60 seconds after it is created. |
| P-4 | Creating a new session replaces any previous PIN. Only one PIN is valid at a time. |
| P-5 | `POST /auth/connect` with the correct PIN ends the session and creates an entry. The same PIN cannot be used again. |
| P-6 | `POST /auth/connect` with a wrong PIN returns **401** and counts as a failed attempt from that address. |
| P-7 | An expired PIN, or a request made when no session is active, returns **401** "Invalid or expired PIN". |
| P-8 | An empty or missing PIN returns **400** "PIN is required". |
| P-9 | After 5 failed attempts from one address, that address is locked out for 5 minutes. Locked-out attempts return **401**, even with the correct PIN. |
| P-10 | Starting a new session clears all failed-attempt counts. |
| P-11 | `GET /auth/status` reports whether a session is active and, if so, the seconds remaining. It does not reveal the PIN. |
| P-12 | Pairing works even when Require Authentication is off. |
| P-13 | The body `{"pin": "...", "client": "device", "name": "..."}` creates a **device** entry. The response contains `id` and `key` (base64url). The key is returned once, and the response is not cached. |
| P-14 | The body `{"pin": "..."}` (no `client`, or any other value) creates a **browser** entry. The response contains `token` and sets the `session_token` cookie. |

### 5.2 Pairing by QR code

| ID | Rule |
|---|---|
| Q-1 | Pairing starts from "Add a phone" on the Remote Access page. The host shows a QR code containing the host address, port, device id and key. |
| Q-2 | The QR code is valid for 10 minutes. It becomes an active device entry on its first valid request. |
| Q-3 | The receiving phone shows the name and address from the code and asks for confirmation before using it. |

## 6. Tokens, Keys and Storage

| ID | Rule |
|---|---|
| T-1 | Each successful pairing creates a new, separate entry. |
| T-2 | All entries are stored on the host in one encrypted store (`PairedDeviceStore`), in its own preferences file (`osd_paired_devices`). Device keys are encrypted with an Android Keystore key. Browser tokens are stored only as SHA-256 hashes. |
| T-3 | Entries never expire. An entry stays valid until it is removed (T-4). |
| T-4 | Removing one entry, or "Log Out All", deletes the matching entries after the user confirms. |
| T-5 | Tokens, keys and PINs are never written to the log. Authorization and cookie headers are logged as `[redacted]`. |
| T-6 | Pairing does not change the remote data-sharing token (`webApiAuthToken`). |
| T-7 | Removing one entry does not affect any other entry. |
| T-8 | Old browser tokens from the previous `webRemoteClients` preference are imported once, hashed, and the old preference is removed. |

## 7. Clients

| Client | How it authenticates | Where the credential is kept |
|---|---|---|
| Browser (remote) | Enters the PIN on the form at `/`. Sends the browser token as Bearer header or cookie. | Cookie `session_token` (set by the server), plus `localStorage` key `osd_token`. |
| Network Data Source (Android app) | Pairs by QR code or by PIN. Sends a signed credential in the Authorization header. | `osd_pairing_credential` on the receiving phone (`ClientCredentialStore`). |
| Host app (Connect screen) | Does not need a credential. It is a local request (R-2). | Nothing. |
| Watch (Garmin) | Does not need a credential. It is a local request (R-2). | Nothing. |

## 8. Exceptions Summary

The following requests are allowed without a valid credential. Any other remote request needs one.

1. Local requests (R-2).
2. All requests when Require Authentication is off (R-3).
3. `POST /auth/connect` and `GET /auth/status` from remote devices (R-5).

Two requests are refused even when they would otherwise be allowed:

1. Every remote request while Enable Remote Access is off (R-1).
2. `POST /auth/session` from any remote device (R-4).

## 9. Known Gaps

These are current behaviour that the tests should document rather than assume is correct.

- Any app on the host device can reach the server without a credential, because local requests are exempt (R-2).
- Traffic is plain HTTP. A browser token, a PIN, and a signed request can be read or copied by anyone on the network. A signed request cannot be replayed (S-1), but a PIN exchange sends the device key once, in the clear.
- Browser entries do not expire (T-3).
- Browsers cannot sign requests, because `crypto.subtle` is not available over plain HTTP. Browsers therefore keep the PIN and token.

## 10. Test Checklist

Each line is covered by one or more tests in `SdWebServerAuthTest`, `PairedDeviceStoreTest`, `ClientCredentialStoreTest`, `RequestVerifierTest` or `ConnectSessionManagerTest`. The bracketed rule ID is the one being tested.

- [x] Remote request with Enable Remote Access off gets 403 for `/`, `/data`, `/auth/status` and static files, even with a valid token [R-1]
- [x] Local request with Enable Remote Access off is allowed [R-1, R-2]
- [x] Local request with no credential is allowed for `/data` and `/` [R-2]
- [x] Remote request with Require Authentication off is allowed without a credential [R-3]
- [x] Remote `POST /auth/session` gets 403 [R-4]
- [x] Remote `GET /auth/status` and `POST /auth/connect` are allowed without a credential [R-5]
- [x] Remote request for `/js/...` without a credential returns 401 [R-7]
- [x] Remote `GET /` without a credential returns 401 with the PIN form [R-8]
- [x] Remote `GET /data` without a credential returns 401 [R-9]
- [x] Remote `GET /data` with a valid Bearer token is allowed [R-10]
- [x] Remote request with a valid `session_token` cookie and no Bearer header is allowed [R-10]
- [x] A Bearer token matching no entry returns 401 [R-9]
- [x] With no entries, any remote Bearer token is rejected [T-2]
- [x] Correct PIN returns a browser token; a second use of the same PIN returns 401 [P-5]
- [x] Wrong PIN returns 401 [P-6]
- [x] PIN with no active session returns 401 [P-7]
- [x] Empty PIN returns 400 [P-8]
- [x] Five wrong PINs from one address lock that address out for 5 minutes, even with the correct PIN [P-9]
- [x] A new session clears failed-attempt counts [P-10]
- [x] A new session replaces the previous PIN [P-4]
- [x] `GET /auth/status` does not contain the PIN [P-11]
- [x] Pairing works with Require Authentication off [P-12]
- [x] PIN with `"client": "device"` returns id and key, not a token; the key signs a valid request; the PIN cannot be reused [P-13, P-5]
- [x] PIN without `client` returns a browser token [P-14]
- [x] Signed GET from a paired device is accepted [S-1]
- [x] Signed POST is refused [S-2]
- [x] Signature made with another key is refused [S-1]
- [x] Stale timestamp is refused [S-1]
- [x] Replayed request is refused [S-1]
- [x] Unknown device id is refused [S-1]
- [x] Revoked device is refused [S-4]
- [x] Pending QR device is accepted on its first request and becomes active [S-3]
- [x] Unused pending device expires after 10 minutes [S-3]
- [x] A browser token is not accepted as a signing key [T-2]
- [x] Every response carries `X-OSD-Time` [S-5]
- [x] Two pairings give two working tokens [T-1]
- [x] After "Log Out All", previously valid credentials return 401 [T-4]
- [x] Removing one entry leaves the others working [T-4, T-7]
- [x] Browser tokens are stored only as hashes [T-2]
- [x] Device keys are stored encrypted (not as plain text in the store) [T-2]
- [x] Old `webRemoteClients` tokens are imported as hashes [T-8]
- [x] Pairing does not modify `webApiAuthToken` [T-6]
- [x] Signed header from a QR-paired phone is accepted by the server verifier, and PIN-paired phones store the same credential [Q-1, P-13]
