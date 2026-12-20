# Security Analysis: Current vs Proposed Authentication System

## Executive Summary

The current implementation is **not secure** because anyone with network access to port 8080 can:
1. GET `/connect` and immediately receive the PIN
2. Use that PIN to generate a bearer token
3. Access all protected endpoints

The proposed design ensures that **only the host device owner can initiate pairing** and **authentication credentials are never transmitted over the network**.

## Current Implementation (Flawed)

### Architecture

```
Any remote device:
├─ GET http://192.168.1.100:8080/connect
│  │
│  └─ Receives HTML with:
│     ├─ PIN: 482917 (displayed in plain text)
│     ├─ QR code (encodes PIN)
│     ├─ Input field for manual PIN entry
│
├─ POST /auth/connect with { "pin": "482917" }
│
└─ Receives token: "abc123..."
   (now has full access)
```

### Security Vulnerabilities

| Vulnerability | Severity | Description | Attack Scenario |
|----------------|----------|-------------|-----------------|
| **Unauthenticated endpoint** | 🔴 Critical | `/connect` requires no authentication | Attacker scans network, finds port 8080, GETs `/connect` |
| **Credentials in HTML** | 🔴 Critical | PIN displayed in plain text in HTTP response | Attacker reads PIN from HTML, posts to `/auth/connect` |
| **No rate limiting** | 🔴 Critical | Unlimited attempts to guess/brute-force PIN | Attacker can try 1 million combinations quickly |
| **No time window** | 🟠 High | PIN doesn't expire if not used | Attacker has infinite time to use captured PIN |
| **Network sniffing** | 🟠 High | All traffic is HTTP (unencrypted) | Attacker sniffs PIN from network if on same LAN |
| **No host control** | 🔴 Critical | Host has no say in who gets the credentials | Attacker can connect without host knowing |
| **Single static credential** | 🟠 High | Once PIN is used to generate token, token is reused for 24+ hours | One compromised client can access indefinitely |

### Attack Scenarios

**Scenario 1: Passive Network Snooping**
```
Attacker on LAN sees OSD broadcast on port 8080
├─ Scans all hosts on port 8080
├─ Finds Open Seizure Detector running
├─ GET http://192.168.1.100:8080/connect
├─ Receives: PIN "482917", QR code
├─ POST /auth/connect with PIN
└─ Gains full access to real-time seizure data
   (Potential privacy/security concern)
```

**Scenario 2: Brute Force Attack**
```
Attacker tries all 6-digit PINs:
├─ Script POSTs /auth/connect with "000000"
├─ Script POSTs /auth/connect with "000001"
├─ Script POSTs /auth/connect with "000002"
├─ ...etc (1 million combinations)
├─ No rate limiting means attacks complete in minutes
└─ 1 successful POST grants 24-hour access
```

**Scenario 3: Social Engineering**
```
Attacker calls host owner:
├─ "I'm setting up your remote monitoring"
├─ "What PIN are you seeing?"
└─ Host owner reads PIN from web page (which shows it in plain text)
   (Victim doesn't realize they're giving access to stranger)
```

## Proposed Implementation (Secure)

### Architecture

```
Step 1: Remote User Attempts Access
  Any remote device:
  ├─ GET http://192.168.1.100:8080/
  │  │
  │  └─ Receives: HTML form asking for PIN
  │     (No PIN shown, no credentials transmitted)

Step 2: Host Device Owner Initiates Pairing
  Host device owner:
  ├─ Opens app
  ├─ Taps [Connect] button
  │  │
  │  └─ App shows AlertDialog:
  │     ├─ Large: PIN: 482917
  │     ├─ QR code
  │     ├─ Countdown: "Expires in 60 seconds"
  │     ├─ [Dismiss] button

Step 3: Host Owner Shares PIN Verbally or QR Code
  Host device owner:
  ├─ Reads PIN to authorized person
  │  OR
  ├─ Shows QR code to authorized person to scan

Step 4: Remote Device Enters PIN
  Authorized remote device:
  ├─ Sees form from Step 1
  ├─ Types PIN: 482917
  ├─ POST http://192.168.1.100:8080/auth/connect
  │  (over HTTPS if available)
  │  { "pin": "482917" }
  │
  └─ Receives token only if:
     ├─ PIN is correct (matches active session)
     ├─ PIN hasn't expired (60 second window)
     ├─ IP hasn't exceeded 5 failed attempts
     ├─ All above verified on host device

Step 5: Subsequent Access Uses Token
  Remote device:
  └─ All future requests include:
     Authorization: Bearer <token>
```

### Security Properties

| Property | Implementation | Strength |
|----------|----------------|----------|
| **Host control** | Host must click [Connect], PIN only valid 60s | ✅ Strong - host explicitly initiates |
| **Credentials on network** | Only after host shows them verbally/QR | ✅ Strong - no network transmission |
| **Remote discovers credentials** | Must be shown by host device owner | ✅ Strong - no self-service access |
| **Rate limiting** | 5 failed attempts → 5 min lockout per IP | ✅ Strong - prevents brute force |
| **Time window** | PIN expires after 60 seconds | ✅ Strong - forces action window |
| **Token rotation** | Token lasts 24 hours; can implement refresh | ⚠️ Medium - still benefit from HTTPS |
| **Multiple clients** | Each needs separate PIN (can retry) | ✅ Strong - one PIN per client pairing |
| **Host revocation** | Host can clear all tokens in app settings | ✅ Strong - host maintains control |

## Attack Scenarios (Proposed Design)

**Scenario 1: Attempted Unauthorized Access**
```
Attacker discovers Open Seizure Detector on network
├─ GET http://192.168.1.100:8080/
├─ Receives: "Enter PIN" form (no PIN shown)
├─ POST /auth/connect with guessed PIN "482917"
└─ FAILED - no active session created by host device
   (Attack blocked)
```

**Scenario 2: Brute Force Attack**
```
Attacker tries all 6-digit PINs:
├─ POST /auth/connect with "000000"
├─ POST /auth/connect with "000001"
├─ ...5 failed attempts from same IP
├─ IP is locked out for 5 minutes
└─ Attacker cannot continue (rate limiting works)
```

**Scenario 3: Social Engineering**
```
Attacker calls host owner:
├─ "I'm setting up your remote monitoring"
├─ "Can you send me the PIN you're seeing?"
├─ Host owner should see:
│  "If you didn't authorize this request, say NO"
│  "Only share PIN with trusted people"
│
├─ Smart host owner refuses
└─ Attack blocked (host controls access)
```

**Scenario 4: Network Snooping**
```
Attacker sniffs HTTP traffic on LAN
├─ Sees POST to /auth/connect
├─ Captures: { "pin": "482917" }
├─ Tries to reuse captured PIN
│
├─ Check 1: PIN already used? ✅ Yes → Session cleared
├─ Check 2: Time expired? ✅ Probably (60s window)
├─ Check 3: Too many attempts? ✅ Maybe
│
└─ Attack fails because:
   - PIN was single-use
   - 60-second expiration
   - Already successfully authenticated elsewhere
   - (Future: Use HTTPS to prevent sniffing entirely)
```

## Comparison Table

| Criterion | Current | Proposed |
|-----------|---------|----------|
| **Host must approve pairing** | ❌ No | ✅ Yes |
| **Credentials visible on network** | ✅ Yes (bad) | ❌ No |
| **Anyone can access /connect** | ✅ Yes (bad) | ❌ No |
| **Rate limiting on failed attempts** | ❌ No | ✅ Yes |
| **PIN expires if unused** | ❌ No | ✅ Yes (60s) |
| **Remote must have credentials** | ✅ Already shown publicly | ✅ Must be given by host |
| **Single-use PIN** | ❌ No (reusable) | ✅ Yes (token is permanent) |
| **Brute force protection** | ❌ No | ✅ Yes |
| **Host can revoke access** | ❌ No | ✅ Yes |
| **Token expiry** | ❌ No | ✅ Future (24h+) |

## Why This Design is Secure

### 1. Host Controls Access

The host device owner must **actively click a button** to initiate pairing. This means:
- Attacker cannot create a pairing session remotely
- Attacker must somehow convince host owner to click [Connect]
- Clear user experience: "Only click when you're authorizing a connection"

### 2. Limited Time Window

The PIN is only valid for **60 seconds**. This means:
- Attacker must discover and use PIN quickly
- If network is sniffed, PIN likely already expired
- Reduces window for brute force attacks

### 3. Rate Limiting

After **5 failed attempts**, the IP is **locked out for 5 minutes**. This means:
- Brute force attacks become impractical (1M combinations × 5min lockout = weeks)
- Legitimate users have 5 chances to get PIN right
- Prevents automated discovery of PIN

### 4. Credentials Never Broadcast

The PIN is:
- Generated on host device
- Shown in host device UI only
- **Never sent in HTTP responses to remote clients**
- Only transmitted when remote device chooses to send it
- Prevents passive eavesdropping

### 5. Host Approval Per Client

Each remote device must:
- Wait for host to click [Connect]
- Receive a unique PIN for that session
- Use PIN within 60 seconds
- If two devices try simultaneously, one succeeds, other fails and must retry

This prevents "one PIN for all devices" vulnerability.

## Recommendations for Deployment

### Minimum (MVP - Secure)
- Implement PIN-based pairing as proposed
- Use rate limiting and 60-second expiry
- Hostname check (no /connect from non-localhost)

### Recommended (Production)
- All of above, plus:
- HTTPS support (encrypt token transmission)
- Token expiry (24-hour tokens, refresh mechanism)
- Audit logging (track who connected when)
- Settings UI to revoke tokens

### Optimal (Enterprise)
- All of above, plus:
- Multi-factor (PIN + biometric confirmation on host)
- Different permission levels (read-only vs full access)
- IP whitelisting option
- WebAuthn/FIDO2 support

## Conclusion

The proposed design transforms authentication from a **completely open system** (anyone can access) to a **controlled pairing system** (host explicitly authorizes each connection).

The security improvement comes from shifting control from "attacker-initiated discovery" to "host-initiated authorization":

| Aspect | Old | New |
|--------|-----|-----|
| Who discovers credentials? | Attacker (via /connect endpoint) | Host owner (shows to authorized person) |
| Who controls access? | First person to find the PIN | Host device owner (via [Connect] button) |
| Is brute force possible? | Yes | No (rate limited) |
| Can attacker passively sniff? | Yes (HTTP unencrypted) | Yes, but PIN already expired/used |
| Is host aware of pairing? | No | Yes (must click button) |

This design is **appropriate for a local network medical device** where security-through-obscurity and local trust are reasonable assumptions.