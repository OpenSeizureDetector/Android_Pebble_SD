# Web Server API

This document describes the built-in HTTP endpoints served by the app's NanoHTTPD server (`SdWebServer`) on port 8080.

## Base

- Default port: `8080`
- Default base URL: `http://<device-ip>:8080`
- Default response MIME type: `application/json` unless noted otherwise

---

## Authentication

Authentication is described in full in `doc/Authentication_Behaviour.md` (rules and tests) and
`doc/NetworkDatasourcePairing.md` (the signature). This section summarises the endpoints.

Requests from the host itself (loopback address, `127.0.0.0/8` or `::1`) never need a credential.
Remote requests need one for the data endpoints when *Require Authentication* is on, which is the
default. There is no switch that refuses remote requests altogether.

The page (`/`, `/index.html`, `/logfiles.html`, `/js/`, `/css/`, `/img/`) is served without a credential.
It shows a PIN form until the browser is paired.

Every paired device, whether a web browser or a Network Data Source, signs its requests:

```
Authorization: Bearer <id>.<unix seconds>.<nonce>.<signature>
signature = base64url(HMAC-SHA256(key, "OSD1\n" + METHOD + "\n" + path + "\n" + query + "\n" + seconds + "\n" + nonce))
```

`path` is the decoded path, and `query` is the raw query string as sent. Only `GET` is accepted with
this header. The key is given once, by the PIN (or the QR code), and is never sent again.

### Pairing flow

1. **Host initiates pairing:** the Connect screen calls `POST /auth/session` from localhost.
2. **Host displays PIN:** 6-digit PIN, valid for 3 minutes.
3. **Device submits PIN:** `POST /auth/connect` with `{"pin": "..."}` (a browser) or `{"pin": "...", "name": "..."}` (a Network Data Source). Both receive the same response.
4. **Future requests** are signed with the returned key.

A Network Data Source can also pair by scanning the QR code shown by *Add a remote device* (*Show a QR code*). QR pairing does not
use these endpoints.

### Endpoints

#### `POST /auth/session`

Creates a new pairing session with a 3-minute (180-second) validity window.

**Access:** Localhost only (127.0.0.1). Remote access is rejected with HTTP 403.

**Request:** None (POST body ignored)

**Response (HTTP 200):**
```json
{
  "status": "ok",
  "pin": "482917",
  "expiresIn": 180
}
```

- `pin`: 6-digit random PIN (100000-999999), generated with `SecureRandom`
- `expiresIn`: Seconds until PIN expires

**Security:**
- One session at a time (new session invalidates old PIN)
- PIN is single-use (cleared after validation)

---

#### `POST /auth/connect`

Submits the PIN to pair a browser or a Network Data Source.

**Access:** Any IP address (not restricted)

**Request body (JSON):**
```json
{
  "pin": "482917",
  "name": "Tablet"
}
```

`name` is optional. It labels the device on the Paired devices page. Without it, the label is the
address of the requesting device.

**Response (HTTP 200 on success):**
```json
{
  "status": "ok",
  "id": "0123456789abcdef",
  "key": "<base64url, 32 bytes>"
}
```

- `key` is returned once. It is not cached and no cookie is set. The device stores it encrypted (a
  Network Data Source) or in `localStorage` (a browser).

**Response (HTTP 401 on failure):**
```json
{
  "status": "error",
  "code": "wrong_pin",
  "message": "That PIN is not right. Check the 6 digits shown on the phone.",
  "expiresIn": 45
}
```

`code` is `wrong_pin`, `pin_expired` (no PIN is active: it ran out, was used, or was given up after too many wrong tries) or `locked_out` (this address must wait). `message` is written for the person typing the PIN.

**Rate Limiting:**
- 5 failed attempts per IP → 5-minute lockout
- After lockout, all requests from that IP fail (even with correct PIN)
- Lockout is per-IP (other IPs unaffected)
- Lockout persists across sessions

**Security:**
- PIN must match active session
- PIN must not be expired
- IP must not be locked out
- Exact case-sensitive match required
- A successful PIN cannot be used again

---

#### `GET /auth/status`

Check if a pairing session is currently active.

**Access:** Any IP address (not restricted)

**Request:** None

**Response (HTTP 200):**
```json
{
  "hasActiveSession": true,
  "expiresIn": 45
}
```

**Response when no session:**
```json
{
  "hasActiveSession": false
}
```

---

### Protected Endpoints

With *Require Authentication* on, a remote request to any of these needs a signed credential:

- `GET /data`
- `POST /data`
- `GET /settings`
- `POST /config`
- `GET /config`
- `GET /spectrum`
- `GET /logs`
- `GET /logs/<filename>`
- `GET /acceptalarm`

**Responses to remote data requests without a valid credential:**
- HTTP 401 with `WWW-Authenticate: Bearer`. The page shows "Not paired" and the PIN form.
- A signed credential used with a method other than GET: HTTP 403.

**Localhost bypass:** requests from the loopback address need no credential.

**Every response** carries `X-OSD-Time`, the server's clock in seconds, which a device uses to correct its own clock.

---

## Endpoints

#### `POST /auth/session`

Creates a new pairing session with a 3-minute (180-second) validity window.

**Access:** Localhost only (127.0.0.1). Remote access is rejected with HTTP 403.

**Request:** None (POST body ignored)

**Response (HTTP 200):**
```json
{
  "status": "ok",
  "pin": "482917",
  "expiresIn": 180
}
```

- `pin`: 6-digit random PIN (100000-999999), generated with `SecureRandom`
- `expiresIn`: Seconds until PIN expires

**Security:**
- One session at a time (new session invalidates old PIN)
- PIN is single-use (cleared after validation)

---

#### `POST /auth/connect`

Submits the PIN to pair a browser or a Network Data Source.

**Access:** Any IP address (not restricted)

**Request body (JSON):**
```json
{
  "pin": "482917",
  "name": "Tablet"
}
```

`name` is optional. It labels the device on the Paired devices page. Without it, the label is the
address of the requesting device.

**Response (HTTP 200 on success):**
```json
{
  "status": "ok",
  "id": "0123456789abcdef",
  "key": "<base64url, 32 bytes>"
}
```

- `key` is returned once. It is not cached and no cookie is set. The device stores it encrypted (a
  Network Data Source) or in `localStorage` (a browser).

**Response (HTTP 401 on failure):**
```json
{
  "status": "error",
  "code": "wrong_pin",
  "message": "That PIN is not right. Check the 6 digits shown on the phone.",
  "expiresIn": 45
}
```

**Rate Limiting:**
- 5 failed attempts per IP → 5-minute lockout
- After lockout, all requests from that IP fail (even with correct PIN)
- Lockout is per-IP (other IPs unaffected)
- Lockout persists across sessions

**Security:**
- PIN must match active session
- PIN must not be expired
- IP must not be locked out
- Exact case-sensitive match required
- A successful PIN cannot be used again

---

#### `GET /auth/status`

Check if a pairing session is currently active.

**Access:** Any IP address (not restricted)

**Request:** None

**Response (HTTP 200):**
```json
{
  "hasActiveSession": true,
  "expiresIn": 45
}
```

**Response when no session:**
```json
{
  "hasActiveSession": false
}
```

---

### Protected Endpoints

With *Require Authentication* on, a remote request to any of these needs a valid credential:

- `GET /` (root web page)
- `GET /index.html`
- `GET /data`
- `POST /data`
- `GET /settings`
- `POST /config`
- `GET /config`
- `GET /logs`
- `GET /logs/<filename>`
- `GET /acceptalarm`
- static files under `/js/`, `/css/`, `/img/` and `/favicon.ico`

**Authentication header:**
```
Authorization: Bearer <token or signed credential>
```

**Localhost bypass:**
Requests from the loopback address bypass authentication.

**Responses to remote requests without a valid credential:**
- `/`, `/index.html`: HTTP 401 with the PIN entry form. The browser stores its token in localStorage and sends it in future requests.
- Anything else: HTTP 401 with `WWW-Authenticate: Bearer`.
- A signed credential used with a method other than GET: HTTP 403.

**Every response** carries `X-OSD-Time`, the server's clock in seconds, which a Network Data Source uses to correct its own clock.

---

## Endpoints

#### `POST /auth/session`

Creates a new pairing session with a 3-minute (180-second) validity window.

**Access:** Localhost only (127.0.0.1). Remote access is rejected with HTTP 403.

**Request:** None (POST body ignored)

**Response (HTTP 200):**
```json
{
  "status": "ok",
  "pin": "482917",
  "expiresIn": 180
}
```

- `pin`: 6-digit random PIN (100000-999999)
- `expiresIn`: Seconds until PIN expires

**Security:**
- One session at a time (new session invalidates old PIN)
- PIN is single-use (cleared after validation)
- Cannot be reused even within validity window

---

#### `POST /auth/connect`

Remote device submits PIN to authenticate and receive bearer token.

**Access:** Any IP address (not restricted)

**Request body (JSON):**
```json
{
  "pin": "482917"
}
```

**Response (HTTP 200 on success):**
```json
{
  "status": "ok",
  "token": "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4",
  "expiresIn": 86400
}
```

- `token`: 32-character hex bearer token (128 bits)
- `expiresIn`: Token validity in seconds (24 hours)

**Response (HTTP 401 on failure):**
```json
{
  "status": "error",
  "code": "wrong_pin",
  "message": "That PIN is not right. Check the 6 digits shown on the phone.",
  "expiresIn": 45
}
```

**Rate Limiting:**
- 5 failed attempts per IP → 5-minute lockout
- After lockout, all requests from that IP fail (even with correct PIN)
- Lockout is per-IP (other IPs unaffected)
- Lockout persists across sessions

**Security:**
- PIN must match active session
- PIN must not be expired
- IP must not be locked out
- Exact case-sensitive match required

---

#### `GET /auth/status`

Check if a pairing session is currently active.

**Access:** Any IP address (not restricted)

**Request:** None

**Response (HTTP 200):**
```json
{
  "hasActiveSession": true,
  "expiresIn": 45
}
```

**Response when no session:**
```json
{
  "hasActiveSession": false
}
```

---

### Protected Endpoints

The following endpoints require bearer token authentication when any token is stored:

- `GET /` (root web page)
- `GET /index.html`
- `GET /data`
- `POST /data`
- `GET /settings`
- `POST /config`
- `GET /config`
- `GET /logs`
- `GET /logs/<filename>`

**Authentication header:**
```
Authorization: Bearer <token>
```

**Localhost Bypass:**
Requests from `127.0.0.1` (localhost) bypass authentication even when token is stored.

**PIN Entry Form:**
If token is stored but request lacks valid bearer token:
- Returns HTTP 401 (Unauthorized)
- Returns HTML form for PIN entry
- User enters PIN to get token
- Browser stores token in localStorage
- Automatically sends token in future requests

---

## Endpoints

### `GET /data`

Returns the current `SdData` payload as JSON (produced by `SdData.toDataString()`).

See **`Data_Formats.md` § SdData JSON Reference** for the full field list. Key fields include:

> **Note:** Raw accelerometer arrays (`rawData`, `rawData3D`) are **not** included. `SdData.toDataString()` never serialises them regardless of the `includeRawData` parameter (which is currently unused/dead code).

```json
{
  "dataTime": "08-05-2026 12:34:56",
  "alarmState": 0,
  "alarmPhrase": "OK",
  "alarmCause": "",
  "specPower": 1234,
  "roiPower": 56,
  "hr": 72.0,
  "o2Sat": 98.0,
  "pSeizure": 0.02,
  "mlNumModels": 1,
  "mlModelNames": ["OSD v3"],
  "mlModelProbs": [0.02],
  "mlModelStates": [0],
  "mlModelActive": [true],
  "simpleSpec": [0, 12, 44, 23, 8, 3, 1, 0, 0, 0],
  "watchConnected": true,
  "batteryPc": 85,
  "phoneBatteryPc": 72
}
```

---

### `POST /data`

Accepts data updates from the Garmin watch app. If the configured data source is not `Garmin`, the payload is silently ignored.

**Request body** (either `dataObj` form field or raw POST body):
```json
{
  "dataType": "raw",
  "HR": 72.0,
  "O2sat": 98.0,
  "Mute": 0,
  "data": [1000.0, 1001.0, ...]
}
```

`data` values are in **milli-g** (1000 = 1 g). `data3D` (optional) provides X, Y, Z triplets in **milli-g**.

**Response:** string returned by `SdDataSource.updateFromJSON()`.

---

### `GET /settings`

Returns the current settings snapshot as JSON (produced by `SdData.toSettingsJSON()`).

Key fields include:

```json
{
  "dataTime": "08-05-2026 12:34:56",
  "batteryPc": 85,
  "phoneBatteryPc": 72,
  "alarmState": 0,
  "alarmPhrase": "OK",
  "alarmCause": "",
  "faultCause": "",
  "sdMode": 0,
  "sampleFreq": 25,
  "analysisPeriod": 5,
  "alarmFreqMin": 1,
  "alarmFreqMax": 10,
  "alarmThresh": 500,
  "alarmRatioThresh": 60,
  "osdAlarmActive": true,
  "cnnAlarmActive": true,
  "hrAlarmActive": false,
  "hrThreshMin": 40.0,
  "hrThreshMax": 150.0,
  "adaptiveHrAlarmActive": false,
  "averageHrAlarmActive": false,
  "o2SatAlarmActive": false,
  "o2SatThreshMin": 80.0,
  "dataSourceName": "BLE2",
  "phoneAppVersion": "5.0.0",
  "watchManuf": "PINE64",
  "watchPartNo": "PineTime",
  "watchSerNo": "AA:BB:CC:DD:EE:FF",
  "watchSdName": "InfiniTime",
  "watchFwVersion": "1.14.0",
  "watchSdVersion": "1.14.0",
  "watchSignalStrength": -65.0
}
```

---

### `POST /settings`

Accepts settings updates and forwards them to the current data source via `SdDataSource.updateFromJSON()`.

**Request body** (either `dataObj` form field or raw POST body): JSON object with settings fields (same format as Garmin settings POST in `Data_Formats.md`).

**Response:** string returned by `updateFromJSON()`.

---

### `GET /spectrum`

Returns the simplified frequency spectrum from the current `SdData`.

**Response:**
```json
{
  "simpleSpec": [0, 12, 44, 23, 8, 3, 1, 0, 0, 0]
}
```

The array has 10 elements representing spectral power in 1 Hz bins.

---

### `POST /acceptalarm`

Accepts (clears) the current alarm by calling `SdServer.acceptAlarm()`.

**Response:**
```json
{"msg": "Alarm Accepted"}
```

---

### `GET /config`

Returns the current `SharedPreferences` values (allowlisted by the XML preference files via `SettingsUtil.getPreferencesAsJson()`).

**Response:**
```json
{
  "DataSource": "BLE2",
  "LogData": true,
  "AlarmThresh": "500",
  "HRThreshMin": "40"
}
```

String preferences are returned as strings; boolean preferences as booleans.

---

### `POST /config`

Updates one or more `SharedPreferences` values from the JSON payload. Keys must exist in the XML preference files; unknown keys are ignored. A `null` value removes the preference key. If any key is updated or cleared, `SdServer` is restarted automatically after the response is sent (after ~1.5 s delay).

**Request body:**
```json
{
  "DataSource": "Phone",
  "LogData": false,
  "UnknownPref": "ignored"
}
```

**Response:**
```json
{
  "updatedKeys": ["DataSource", "LogData"],
  "clearedKeys": [],
  "ignoredKeys": ["UnknownPref"],
  "failedKeys": []
}
```

If the JSON payload is malformed, returns HTTP `400` with a plain-text error message.

---

### `GET /logs`

Lists available log files from both the rotating data log and the persistent system log.

**Response** (MIME `text/html`):
```json
{
  "logFileList": ["osd_data_2026-05-08.txt", "osd_sys.log"]
}
```

---

### `GET /logs/<filename>`

Returns the contents of the named log file.

**Response:** file stream (MIME `text/html`).

Path traversal is rejected (filenames containing `/` or `..` return an error).

---

### Static Assets

The following paths serve files from the app `assets/www/` folder:

- `/index.html`
- `/logfiles.html`
- `/favicon.ico`
- `/js/*`
- `/css/*`
- `/img/*`

---

## Error Handling

| Situation | Response |
|---|---|
| Unknown URI | `{"msg": "Unknown URI: <path>"}` (HTTP 200) |
| Malformed JSON on `POST /config` | Plain-text error message (HTTP 400) |
| Internal server error | Plain-text error message (HTTP 500) |
| Log file not found | Plain-text error string (HTTP 200) |
