# Secure Authentication Design for SdWebServer

## Problem Statement

The current implementation has a critical flaw: anyone who accesses the web server on port 8080 can GET `/connect` and immediately receive the information (PIN/token) needed to authenticate. This violates the security principle that **authentication credentials should only be visible to the host device owner**.

## Requirements

1. **Host controls access** - Only the host device owner can decide which remote devices are allowed to connect
2. **PIN/QR visible only on host** - Authentication credentials are never transmitted over the network or shown to unauthorized users
3. **Two distinct flows**:
   - **Browser/Web page**: User accesses `/` from remote device, must enter PIN from host before they can see anything
   - **Network Data Source**: One-time pairing; after first setup, automatic token-based auth
4. **Secure for local network** - Bearer token with reasonable entropy (6-digit PIN ~ 1M combinations)

## Proposed Solution

### High-Level Architecture

```
┌─────────────────────────────────────────────────────────────────┐
│                    Host Device (Phone)                          │
├─────────────────────────────────────────────────────────────────┤
│  Open Seizure Detector App                                      │
│  ┌────────────────────────────────────────────────────────────┐ │
│  │ Main UI                                                    │ │
│  │  - Shows current seizure detection status                │ │
│  │  - [Connect] button (new)                                │ │
│  └────────────────────────────────────────────────────────────┘ │
│                                                                  │
│  ┌────────────────────────────────────────────────────────────┐ │
│  │ Connect Dialog (new)                                       │ │
│  │  - Shows 6-digit PIN: 482917                             │ │
│  │  - Shows QR code (encodes: "osd://482917")              │ │
│  │  - Shows: "PIN expires in: 59 seconds"                 │ │
│  │  - [Dismiss] button                                     │ │
│  └────────────────────────────────────────────────────────────┘ │
│                                                                  │
│  SdWebServer (port 8080)                                       │
│  - Stores active PIN in memory                                │
│  - Expires PIN after 60-120 seconds if not used              │
└─────────────────────────────────────────────────────────────────┘
                              │
              ┌───────────────┼───────────────┐
              │               │               │
              ▼               ▼               ▼
        ┌──────────┐    ┌──────────┐   ┌──────────┐
        │ Browser  │    │ Browser  │   │ Network  │
        │ (Chrome) │    │(Different)   │ DataSrc │
        │   User   │    │  Device  │   │  (Java) │
        └──────────┘    └──────────┘   └──────────┘
         (Remote)        (Remote)       (Remote or
                                         Localhost)
```

### State Model

The host device maintains an **active session** with one PIN:

```
┌─────────────────────────────────────┐
│   ConnectSession State              │
├─────────────────────────────────────┤
│ activePin: "482917"                │
│ expiresAt: 1704067260 (epoch ms)  │
│ createdAt: 1704067200             │
│ attempts: {                        │
│   "192.168.1.50": 0  (failed)     │
│   "192.168.1.51": 1  (failed)     │
│ }                                   │
│ maxAttempts: 5                     │
│ locked: false                       │
└─────────────────────────────────────┘
```

## Security Flows

### Flow 1: Remote Browser Access (Web Page)

```
Step 1: Remote User Navigates to http://192.168.1.100:8080
   Remote Browser             Host Server
   │                          │
   ├─ GET /                   │
   │                          │
   │◄─ 401 Unauthorized       │
   │   (HTML form: "Enter PIN") │
   │                          │

Step 2: Host Owner Clicks "Connect" on Their Phone
   Host App                   Host Server (SdWebServer)
   │                          │
   ├─ User taps [Connect]     │
   │                          │
   ├─ Show Dialog:            │
   │  PIN: 482917             │
   │  QR code                 │
   │  "Expires in 60s"        │
   │                          │
   │                          │◄─ POST /auth/session
   │                          │   (creates activePin session)
   │                          │
   │                          ├─ Store PIN in memory
   │                          ├─ Set expiry = now + 60s

Step 3: Remote User Enters PIN into Form
   Remote Browser             Host Server
   │                          │
   ├─ POST /auth/connect      │
   │   { "pin": "482917" }    │
   │                          │
   │                          ├─ Validate PIN
   │                          ├─ Check expiry
   │                          ├─ Check attempts
   │                          │
   │◄─ 200 OK                 │
   │   { token: "abc123..." } │
   │                          │
   │ (Store token locally)    │
   │                          │

Step 4: Remote User Can Now Access Web
   Remote Browser             Host Server
   │                          │
   ├─ GET / index.html        │
   │  Header: Authorization: │
   │          Bearer abc123   │
   │                          │
   │◄─ 200 OK (HTML page)    │
```

### Flow 2: Network Data Source (One-Time Setup + Auto-Auth)

```
Step 1: First Run - User Configures Network Data Source
   Android UI                 Host Phone
   │                          │
   ├─ User enters: ServerIP = 192.168.1.100
   ├─ Taps: "Setup Connection"
   │                          │
   │                          ├─ User clicks [Connect] on host
   │                          │
   │                          ├─ Show Dialog:
   │                          │  PIN: 482917
   │                          │  QR code
   │                          │
   ├─ Show PIN Entry Form     │
   ├─ User types PIN: 482917  │
   │                          │
   ├─ POST http://192.168.1.100:8080/auth/connect
   │   { "pin": "482917" }    │
   │                          │
   │◄─ 200 OK                 │
   │   { token: "xyz789..." } │
   │                          │
   ├─ Store token in          │
   │  SharedPreferences       │
   │  ("webApiAuthToken")     │
   │                          │

Step 2: Subsequent Runs - Automatic Token Auth
   Network DataSrc            Host Server
   │                          │
   ├─ Timer: Download data    │
   │                          │
   ├─ GET /data               │
   │  Header: Authorization:  │
   │          Bearer xyz789   │
   │                          │
   │◄─ 200 OK (JSON data)    │
   │                          │
   (Repeat every N seconds, token is reused)
```

## Implementation Details

### New Endpoints

| Endpoint | Method | Purpose | Auth | Response |
|----------|--------|---------|------|----------|
| `/` | GET | Root page | Requires PIN via form | HTML form or redirect |
| `/auth/session` | POST | Create new pairing session | Local only (127.0.0.1) | `{ "sessionId": "...", "expiresIn": 60 }` |
| `/auth/connect` | POST | Submit PIN to authenticate | None required | `{ "token": "...", "expiresIn": 3600 }` or error |
| `/auth/status` | GET | Check session status | None required | `{ "hasActiveSession": bool, "expiresIn": N }` |
| `/data` | GET/POST | Seizure data | Bearer token required | JSON data |
| `/settings` | GET/POST | App settings | Bearer token required | JSON config |
| (others) | | All existing endpoints | Bearer token required | As before |

### New Files/Classes

```
uk.org.openseizuredetector.webserver/
├── SdWebServer.java (modified)
│   - Remove /connect endpoint
│   - Add /auth/* endpoints
│   - Add ConnectSession class (inner class)
│
├── ConnectSessionManager.java (new)
│   - Manages active PIN sessions
│   - Handles PIN expiry
│   - Tracks failed attempts
│   - Prevents brute force
│
└── AuthenticationInterceptor.java (new)
    - Checks Bearer token on protected endpoints
    - Returns 401 if no token or token invalid
    - Logs failed auth attempts

uk.org.openseizuredetector.activity/
└── ConnectActivity.java (new)
    - Dialog showing PIN and QR code
    - Countdown timer (60 seconds)
    - [Dismiss] button
    - Displays on top of main UI
```

### PIN Session Lifecycle

```
Timeline:
t=0s     - User clicks [Connect]
         - PIN generated (e.g., 482917)
         - ConnectSession created with expiry = t+60s
         - Dialog shown on host

t=0-60s  - Remote device has 60 seconds to enter PIN
         - Each POST /auth/connect validates PIN against activeSession
         - Successful POST: returns token, clears activeSession
         - Failed POST: increments attempt counter

t=60s    - PIN expires if not used
         - ConnectSession is deleted
         - Any POST /auth/connect with this PIN returns 401 "PIN expired"

t=61s+   - User clicks [Connect] again (if needed)
         - New PIN generated
         - New ConnectSession created
         - Cycle repeats
```

### Brute Force Protection

```java
ConnectSession {
    String activePin;
    long expiresAt;
    Map<String, Integer> failedAttempts;  // IP -> count
    static final int MAX_ATTEMPTS = 5;
    static final long LOCKOUT_DURATION_MS = 300000;  // 5 min
    
    boolean validatePin(String pin, String clientIp) {
        if (System.currentTimeMillis() > expiresAt) {
            return false;  // Expired
        }
        int attempts = failedAttempts.getOrDefault(clientIp, 0);
        if (attempts >= MAX_ATTEMPTS) {
            // Check if lockout has expired
            if (lockoutExpiredFor(clientIp)) {
                attempts = 0;
            } else {
                return false;  // Still locked out
            }
        }
        if (!pin.equals(activePin)) {
            failedAttempts.put(clientIp, attempts + 1);
            return false;
        }
        return true;  // Success
    }
}
```

### New UI: ConnectActivity

```
┌──────────────────────────────────┐
│   Open Seizure Detector          │
│                                  │
│   Pairing Request                │
│   ───────────────────────────────│
│                                  │
│   Show PIN to remote device:     │
│                                  │
│        ┌──────────────┐          │
│        │   482917     │          │
│        └──────────────┘          │
│                                  │
│   Or scan QR code:               │
│        ┌──────────────┐          │
│        │ [QR code]    │          │
│        │ image here   │          │
│        └──────────────┘          │
│                                  │
│   PIN expires in: 00:45          │
│                                  │
│           [Dismiss]              │
│                                  │
└──────────────────────────────────┘
```

## Security Properties

| Property | Achieved? | How |
|----------|-----------|-----|
| **Credentials only on host** | ✅ Yes | PIN shown only in host app dialog, not sent over network |
| **Host controls access** | ✅ Yes | Host must click [Connect], then PIN only valid for 60s |
| **Remote must enter PIN** | ✅ Yes | Form requires PIN before any authentication token issued |
| **No password transmission** | ✅ Yes | PIN is only used to authenticate once; token is bearer token |
| **Brute force protected** | ✅ Yes | 5 failed attempts → 5 min lockout per IP |
| **PIN expires** | ✅ Yes | 60 second window; must re-initiate if PIN not used |
| **Token expires** | ✅ Future | Token can have expiry time for future enhancement |
| **Works with Network DataSrc** | ✅ Yes | One-time setup with PIN, then automatic token-based auth |

## Backwards Compatibility

- **Initial state**: No PIN stored → all requests allowed (like current)
- **After first connect**: PIN stored → all remote requests need Bearer token
- **Localhost (127.0.0.1)**: Always allowed without token
- **Existing code**: Network Data Source updated to handle PIN entry during setup, then automatic token auth
- **Web page**: First load shows "Enter PIN" form; after auth, shows normal web UI

## Comparison: Old vs New Design

| Aspect | Old Design | New Design |
|--------|-----------|-----------|
| **Who sees PIN** | Anyone GET /connect | Only host device |
| **How is auth credentials shared** | Server sends them | Host shows them, user enters them |
| **Is /connect protected** | No (public) | No, but only shows countdown/status |
| **Does remote need PIN to auth** | Yes, but it's publicly available | Yes, obtained from host device |
| **Can multiple devices auth simultaneously** | Yes, with same PIN | Only one PIN active at a time |
| **Is brute force possible** | Yes | No (rate limiting, timeout) |
| **Does host control access** | No | Yes (host clicks button, 60s window) |

## Migration Path

1. **Phase 1**: Implement new `/auth/*` endpoints alongside old `/connect` (deprecated)
2. **Phase 2**: Keep old `/connect` returning HTTP 410 Gone with message "Use PIN entry form at / instead"
3. **Phase 3**: Remove old `/connect` endpoint
4. **Throughout**: New Network Data Source always uses PIN entry → auto-token flow

## Future Enhancements

- Token expiry (e.g., token valid for 24 hours, then need to re-enter PIN)
- Multi-factor (PIN + biometric confirmation on host)
- Revocation (host can revoke all issued tokens)
- Audit log (who connected when, from which IP)
- Multiple concurrent PINs for different clients
