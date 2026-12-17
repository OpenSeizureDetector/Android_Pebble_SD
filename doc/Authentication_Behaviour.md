# Web Server Authentication: Behaviour Specification

This document describes how authentication works for the local web server (port 8080) on the host device, and lists every exception. Each rule has an ID so it can be referenced by tests.

It does not cover the remote data-sharing API (osdapi). That API uses its own login token, stored under `webApiAuthToken`, and is unrelated to the rules below.

## 1. Settings

Settings are on the **Remote Access** page, a top-level settings page next to Data Source and Seizure Detector. The page is hidden when the Data Source is Network, because the web server does not run in that mode.

| Setting | Key | Default | Effect |
|---|---|---|---|
| Require Authentication | `RequireAuthentication` | on | When off, remote requests are not checked for a token (see R-3). |
| Disable Remote Access | `RemoteAccessDisabled` | off | When on, every remote request is refused (see R-1). |
| Connect (PIN for Remote Access) | — | — | Opens the Connect screen, which shows a PIN. |
| Paired Remote Devices | — | — | Lists paired devices. Tapping one, then confirming, removes only that device's token. "Log Out All" removes every token after confirmation (see T-4). |

Changing these settings takes effect on the next request. The server does not need to restart.

## 2. Definitions

- **Local request**: a request whose source address is a loopback address (127.0.0.0/8 or `::1`). This means it comes from the host device itself.
- **Remote request**: any request that is not local.
- **Paired device**: a device that has successfully entered a PIN and holds a token issued by the host.
- **Token**: a 32-character hexadecimal string, sent as `Authorization: Bearer <token>`.

## 3. Access Rules

Rules are applied in the order listed. The first rule that matches decides the result.

| ID | Condition | Result |
|---|---|---|
| R-1 | Request is remote and Disable Remote Access is on | **403 Forbidden** for every path, including `/auth/*`. |
| R-2 | Request is local | **Allowed** for every path, without a token. Localhost is always exempt from authentication. |
| R-3 | Require Authentication is off | **Allowed** for every path, without a token. |
| R-4 | Request is remote, Require Authentication is on, and the path is `/auth/session` | **403 Forbidden** (`/auth/session` is local-only). |
| R-5 | Request is remote, Require Authentication is on, and the path is `/auth/connect` or `/auth/status` | **Allowed** without a token. |
| R-6 | Request is remote, Require Authentication is on, and the path starts with `/js/`, `/css/`, `/img/` or `/favicon` | **401 Unauthorized** without a valid token. Static files are protected in the same way as data. |
| R-7 | Request is remote, Require Authentication is on, the path is `/` or `/index.html`, and there is no valid token | **401 Unauthorized** with the PIN entry form. |
| R-8 | Request is remote, Require Authentication is on, the path is any other path, and there is no valid token | **401 Unauthorized** (`WWW-Authenticate: Bearer`). |
| R-9 | Request is remote, Require Authentication is on, and a valid token is supplied | **Allowed**. |

A token is supplied either as an `Authorization: Bearer <token>` header or as a `session_token` cookie. If the header is present, it is used; the cookie is only checked when there is no Bearer header.

A token is valid only if it matches a paired device (see T-2). When no devices are paired, every token is invalid.

## 4. Pairing with a PIN

| ID | Rule |
|---|---|
| P-1 | Pairing starts only from the host. The host app's Connect screen calls `POST /auth/session` from the local device and displays the PIN. |
| P-2 | The PIN has 6 digits. |
| P-3 | A PIN is valid for 60 seconds after it is created. |
| P-4 | Creating a new session replaces any previous PIN. Only one PIN is valid at a time. |
| P-5 | `POST /auth/connect` with the correct PIN returns a new token and ends the session. The same PIN cannot be used again. |
| P-6 | `POST /auth/connect` with a wrong PIN returns **401** and counts as a failed attempt from that address. |
| P-7 | An expired PIN, or a request made when no session is active, returns **401** "Invalid or expired PIN". |
| P-8 | An empty or missing PIN returns **400** "PIN is required". |
| P-9 | After 5 failed attempts from one address, that address is locked out for 5 minutes. Locked-out attempts return **401**, even with the correct PIN. |
| P-10 | Starting a new session clears all failed-attempt counts. |
| P-11 | `GET /auth/status` reports whether a session is active and, if so, the seconds remaining. It does not reveal the PIN. |
| P-12 | Pairing works even when Require Authentication is off. |

## 5. Tokens

| ID | Rule |
|---|---|
| T-1 | Each successful pairing issues a new, separate token. |
| T-2 | Tokens are stored on the host in the preference `webRemoteClients`. Each record holds an id, the token, a label (the client's address) and the creation time. |
| T-3 | Tokens never expire. A token stays valid until it is removed by T-4. |
| T-4 | Removing a device, or "Log Out All", deletes the matching token(s) after the user confirms. The device must then pair again with a PIN. |
| T-7 | Removing one device does not affect the tokens of other devices. |
| T-5 | Tokens are never written to the log. |
| T-6 | Pairing does not change the remote data-sharing token (`webApiAuthToken`). |

## 6. Clients

| Client | How it authenticates | Where the token is kept |
|---|---|---|
| Browser (remote) | Enters the PIN on the form at `/`. The server returns the token and sets a `session_token` cookie. | Cookie, plus `localStorage` key `osd_token` (no expiry). |
| Network Data Source (Android app) | Enters the PIN in settings or onboarding. Sends `Authorization: Bearer` on each request. | Preference `networkDataSourceAuthToken` on the client device. |
| Host app (Connect screen) | Does not need a token. It is a local request (R-2). | Nothing. |

## 7. Exceptions Summary

The following requests are allowed without a valid token. Any other remote request needs one.

1. Local requests (R-2).
2. All requests when Require Authentication is off (R-3).
3. `POST /auth/connect` and `GET /auth/status` from remote devices (R-5).

Two requests are refused even when they would otherwise be allowed:

1. Every remote request while Disable Remote Access is on (R-1).
2. `POST /auth/session` from any remote device (R-4).

## 8. Known Gaps

These are current behaviour that the tests should document rather than assume is correct.

- PINs are written to the log file. Tokens are not (T-5).
- The PIN and the tokens are generated with `java.util.Random`, which is not a cryptographically secure generator.
- Any app on the host device can reach the server without a token, because local requests are exempt (R-2).
- The Network Data Source does not handle a 401 response. It shows an error instead of asking the user to pair again.
- Paired devices are identified only by their IP address. A device that changes address appears as a new entry.

## 9. Test Checklist

Each line can be written as one or more tests. The bracketed rule ID is the one being tested.

- [ ] Remote request with Disable Remote Access on gets 403 for `/`, `/data`, `/auth/status` and `/auth/connect` [R-1]
- [ ] Local request with Disable Remote Access on is allowed [R-1, R-2]
- [ ] Local request with no token is allowed for `/data` and `/` [R-2]
- [ ] Remote request with Require Authentication off is allowed without a token [R-3]
- [ ] Remote `POST /auth/session` gets 403 [R-4]
- [ ] Remote `GET /auth/status` and `POST /auth/connect` are allowed without a token [R-5]
- [ ] Remote request for `/js/...` without a token returns 401 [R-6]
- [ ] Remote request for `/js/...` with the `session_token` cookie is allowed [R-6, R-9]
- [ ] Remote `GET /` without a token returns 401 with the PIN form [R-7]
- [ ] Remote `GET /data` without a token returns 401 [R-8]
- [ ] Remote `GET /data` with a valid Bearer token is allowed [R-9]
- [ ] Remote `GET /data` with a valid `session_token` cookie and no Bearer header is allowed [R-9]
- [ ] Remote `GET /data` with a Bearer token that matches no paired device returns 401 [R-8, T-2]
- [ ] With no paired devices, any remote Bearer token is rejected [T-2]
- [ ] Correct PIN returns a token; a second use of the same PIN returns 401 [P-5]
- [ ] Wrong PIN returns 401 [P-6]
- [ ] PIN older than 60 seconds returns 401 [P-3, P-7]
- [ ] Empty PIN returns 400 [P-8]
- [ ] Five wrong PINs from one address lock that address out for 5 minutes, even with the correct PIN [P-9]
- [ ] A new session clears failed-attempt counts [P-10]
- [ ] A new session replaces the previous PIN [P-4]
- [ ] `GET /auth/status` returns `hasActiveSession` and does not contain the PIN [P-11]
- [ ] Pairing works with Require Authentication off [P-12]
- [ ] Two pairings produce two different tokens, and both work [T-1]
- [ ] Token still works after an hour and a day (no expiry) [T-3]
- [ ] After "Log Out All", previously valid tokens return 401 [T-4]
- [ ] Removing one device makes only that device's token return 401 [T-4, T-7]
- [ ] Removing a device whose list entry was cancelled at the confirmation step does not change the store [T-4]
- [ ] The paired-devices list shows one entry per paired device, with its address and pairing time [T-2]
- [ ] Pairing does not modify `webApiAuthToken` [T-6]
- [ ] Tokens do not appear in the log output [T-5]
