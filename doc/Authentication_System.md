# Authentication System for SdWebServer

## Overview

This document describes the authentication system implemented for the `SdWebServer` embedded HTTP server in the Open Seizure Detector app. The system provides Bearer token-based authentication for remote connections while maintaining full backwards compatibility with local (localhost) access.

## Problem

The `SdWebServer` served data over HTTP on port 8080 with **no authentication whatsoever**. This meant:

- Any device on the local network could access the web interface
- The Network Data Source could send data to any reachable server
- No way to distinguish authorized from unauthorized clients

The goal was to add authentication for non-localhost requests while keeping the setup intuitive for non-technical users.

## Solution Design

After evaluating several options (API keys, OAuth, username/password, JWTs), a **PIN + QR code "connect" flow** was chosen because:

- ✅ **Intuitive for non-technical users** - similar to Wi-Fi setup
- ✅ **No technical configuration required** - no API keys, usernames, or passwords to manage
- ✅ **Works across all client types** - browsers and Java apps can both scan QR codes or enter PINs
- ✅ **Secure enough for local network use** - Bearer token prevents casual snooping
- ✅ **Backwards compatible** - existing local workflows unchanged

## Architecture

### Token Flow

1. **No token stored** → All requests allowed (backwards compatible mode)
2. **Token stored** → All remote requests must include `Authorization: Bearer <token>`
3. **Localhost (127.0.0.1)** → Always allowed without token

### Components

| Component | Role |
|-----------|------|
| **`/connect` endpoint** | Generates PIN/token, stores it, returns QR code HTML |
| **SharedPreferences** | Persists the Bearer token across app restarts |
| **`isValidToken()`** | Validates incoming Bearer tokens against stored token |
| **`downloadUrl()`** | Adds `Authorization: Bearer` header for Network Data Source |
| **Web page** | Displays QR code for user scanning; PIN not shown in plain text |

## Usage Flow

### First-time Setup (Host Phone)

1. Start the app → web server starts on port 8080
2. Remote user opens `http://<device-ip>:8080` in a browser
3. Since no token is stored, the page shows: **"Authentication enabled. Please authenticate on this device."**
4. User clicks the **"Connect"** button
5. A page appears with a **QR code** linking to the authentication token
   - The PIN is **not displayed in plain text** on this page (for security)
   - The PIN is stored in the app's SharedPreferences and can be viewed
     on the host phone's main screen via the app's UI
   - The QR code encodes the PIN for scanning

### Client Device (Browser or App)

**Option A - Scan QR code (recommended):**
- Use any QR code scanner (or the device's camera)
- The QR code encodes the authentication token
- The client automatically authenticates using the token
- This is the primary and most secure method

**Option B - Manual PIN entry (less secure, for advanced use):**
- On the host phone, the PIN can be viewed via the app's main UI
- The host owner can read the PIN from their phone and enter it on the client device
- The client types the PIN and submits it
- *Note: Manual entry exposes the PIN during transmission; QR code scanning is preferred*

### Token Storage

- The 6-digit PIN becomes the **Bearer token**
- It's stored in `SharedPreferences` under key `webApiAuthToken`
- **Subsequent sessions**: Token is automatically sent with every request
- **Localhost**: Still works without any token
- The token persists across app restarts (until app data is cleared)

### Network Data Source (Java-based)

The `SdDataSourceNetwork` now automatically:

1. Reads the stored token from SharedPreferences
2. Adds `Authorization: Bearer <token>` header to HTTP requests
3. This affects `/data` and `/acceptalarm` endpoints

No user-side configuration is needed - it "just works" once the token is stored.

## Technical Implementation

### SdWebServer.java Changes

- **`isValidToken(String token)`**: Now checks token against `SharedPreferences["webApiAuthToken"]`
- **`/connect` GET**: Returns HTML with PIN and QR code, stores token
- **`/connect` POST**: Accepts PIN from client, stores as token
- **`storeToken(String token)`**: Persists token to SharedPreferences

```java
// Validation logic (excerpt)
private boolean isValidToken(String token) {
    String storedToken = getStoredToken();
    if (storedToken == null || storedToken.isEmpty()) {
        // No token stored - authentication not enabled
        return true;  // Backwards compatible
    }
    return storedToken.equals(token);  // Exact match
}
```

### SdDataSourceNetwork.java Changes

- **`downloadUrl()`**: Adds `Authorization: Bearer <token>` header when token is available

```java
// Excerpt from downloadUrl()
String token = getAuthToken();
if (token != null && !token.isEmpty()) {
    conn.setRequestProperty("Authorization", "Bearer " + token);
}
```

### Token Format

- **Currently**: 6-digit PIN (e.g., `482917`)
- **Stored as**: Plain string in SharedPreferences
- **Sent as**: `Authorization: Bearer <pin>` HTTP header
- **Future**: Could be replaced with JWT or other token format without UI changes

## Endpoints Affected

| Endpoint | Auth Required? | Notes |
|----------|----------------|-------|
| `GET /data` | Yes (remote), No (localhost) | Returns current seizure data |
| `POST /data` | Yes (remote), No (localhost) | Forwards data to data source |
| `GET /settings` | Yes (remote), No (localhost) | Returns app settings |
| `POST /settings` | Yes (remote), No (localhost) | Updates settings |
| `GET /spectrum` | Yes (remote), No (localhost) | Returns frequency spectrum |
| `POST /acceptalarm` | Yes (remote), No (localhost) | Clears active alarm |
| `GET /config` | Yes (remote), No (localhost) | Returns SharedPreferences |
| `POST /config` | Yes (remote), No (localhost) | Updates preferences |
| `GET /logs` | Yes (remote), No (localhost) | Lists log files |
| `GET /connect` | **No** | Generates PIN/QR for auth setup |
| Static files (`/index.html`, etc.) | **No** | Served as before |

## Backwards Compatibility

| Scenario | Behavior |
|----------|----------|
| **App first start, no token** | All requests work as before (no auth) |
| **Token stored, remote request** | Bearer token required |
| **Token stored, localhost request** | No token needed (exempt) |
| **Token stored, app restart** | Token persists in SharedPreferences |
| **Clearing app data** | Token is lost, auth flow restarts |
| **Network Data Source** | Automatically includes token if stored |

## Security Considerations

| Aspect | Assessment |
|--------|------------|
| **Token strength** | 6-digit PIN (1M combinations) - sufficient for local network |
| **Token transmission** | Over HTTP (same as before); consider HTTPS for production |
| **Token storage** | SharedPreferences - device-local, not transmitted |
| **Localhost exemption** | Intentional - needed for development/debugging |
| **Session timeout** | Token persists until app data is cleared or token is reset |
| **Network exposure** | Same as before - port 8080 on local network |

## How to Reset/Disable Authentication

To reset the authentication token (e.g., to re-enable open access):

1. Go to Android Settings → Apps → Open Seizure Detector → Storage → Clear data
2. Or uninstall/reinstall the app
3. The next time the web page is accessed, the "Connect" flow will appear again

Alternatively, a future UI option could be added to the app's settings to clear the stored token.

## Future Enhancements

| Idea | Priority | Description |
|------|----------|-------------|
| **HTTPS support** | Medium | Serve over HTTPS instead of HTTP for encrypted connections |
| **Longer/PIN+letters** | Low | Increase PIN length or allow alphanumeric tokens |
| **Token expiration** | Low | Add expiry time to stored token |
| **Multiple users** | Low | Support different tokens for different clients |
| **QR code localization** | Low | Display QR code with local language instructions |
| **Admin UI** | Low | Web-based interface to manage tokens |

## Conclusion

This authentication system provides a practical balance between security and usability for the Open Seizure Detector app. The PIN + QR code flow is intuitive for non-technical users while providing meaningful protection for remote connections. The Network Data Source automatically benefits from the token mechanism with no additional user configuration.

The design remains fully backwards compatible - existing local workflows continue to work without any changes, and the token mechanism can be enhanced or replaced in the future without breaking existing functionality.