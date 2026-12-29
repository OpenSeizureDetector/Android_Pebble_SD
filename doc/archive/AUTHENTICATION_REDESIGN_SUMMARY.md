# Authentication Redesign Summary

## What Was Wrong

The initial Bearer token authentication implementation had a **critical security flaw**:

**The `/connect` endpoint publicly displayed the authentication PIN to anyone on the network.**

```
Current (Flawed):
  Any device on network:
  ├─ GET http://192.168.1.100:8080/connect
  │
  └─ Received in HTTP response:
     ├─ PIN: 482917 (shown in HTML)
     ├─ QR code (encodes PIN)
     ├─ Input field for manual entry
     
  Result: Anyone can read PIN and authenticate
```

This violates the fundamental security principle: **authentication credentials should only be visible to the host device owner.**

## What Was Identified

You correctly pointed out:

> "If I connect to the host system via a web browser and do a GET on /connect, will it just tell me the PIN? Surely the PIN has to only be visible on the host system so that the owner of the host system can control which devices can know the PIN?"

This is exactly right. The PIN must be:
- Generated on the host device
- Displayed only on the host device's screen
- Never transmitted in network responses
- Only shared by the host owner with trusted people

## What Was Delivered

I've created **1,713 lines of comprehensive documentation** (65KB) analyzing the security flaws and proposing a proper solution:

### 1. **RECOMMENDATION.md** (9.4KB)
   - Executive summary and decision framework
   - Compares three design options (current, proposed, alternative)
   - Recommends: **Option B - Host-Initiated Pairing Flow**
   - Risk/mitigation analysis
   - Success criteria and checklist
   - **ACTION**: Read this first to understand the recommendation

### 2. **SECURE_Authentication_Design.md** (16KB)
   - Detailed technical specification of the new secure system
   - High-level architecture diagrams
   - Security flows for browser access and Network Data Source
   - New endpoints: `/auth/session`, `/auth/connect`, `/auth/status`
   - `ConnectSessionManager` class design
   - Brute-force protection and rate limiting
   - **ACTION**: Technical reference for implementation

### 3. **Authentication_Implementation_Plan.md** (29KB)
   - Step-by-step implementation roadmap
   - 5 phases: Backend (4-6h), UI (2-3h), Network DS (2-3h), Testing (3-4h), Docs (1-2h)
   - Complete Java code examples for all new classes
   - Android UI layouts and activities
   - Testing checklist
   - **Total effort: 12-18 hours**
   - **ACTION**: Detailed guide for developers implementing the solution

### 4. **Security_Analysis_Current_vs_Proposed.md** (11KB)
   - Threat analysis of current implementation
   - Attack scenarios (network snooping, brute force, social engineering)
   - Security properties table
   - Why proposed design is secure
   - Comparison of attack vectors (old vs new)
   - **ACTION**: For security review and validation

## The Proposed Solution

### How It Works (Secure Flow)

```
Step 1: Remote User Attempts Access
  Browser: GET http://192.168.1.100:8080/
  Server:  Returns form: "Enter PIN" (no PIN shown!)

Step 2: Host Device Owner Initiates Pairing
  Host:    Taps [Connect] button in app
  Server:  Creates session with 6-digit PIN
  Host UI: Shows Dialog with:
           ├─ Large PIN: 482917
           ├─ QR code
           ├─ Countdown: "Expires in 60s"
           └─ [Dismiss] button

Step 3: Host Owner Shares Credential with Trusted Person
  Host Owner:  "The PIN is 482917" (verbal)
       OR     Shows QR code to scan

Step 4: Remote Device Enters PIN
  Browser:  Types "482917" in form
  Browser:  POST /auth/connect with { "pin": "482917" }
  Server:   Validates PIN against active session
  Server:   Returns bearer token (valid for 24+ hours)

Step 5: Future Access Uses Token
  Browser:  GET /data with Authorization: Bearer <token>
  Server:   Returns seizure data
```

### Key Security Features

✅ **Host Controls Access**
- Host must click [Connect] button (host explicitly initiates)
- Attacker cannot create session remotely
- Clear user experience

✅ **PIN Never Broadcast**
- PIN shown only in host app Dialog
- Not transmitted in HTTP responses
- Prevents passive eavesdropping

✅ **Time-Limited PIN**
- PIN expires after 60 seconds
- Forces immediate action
- Prevents "capture and use later" attacks

✅ **Rate Limiting**
- 5 failed attempts per IP → 5 minute lockout
- Prevents brute force (1M combinations × 5min = weeks)
- Protects against automated discovery

✅ **Works for Both Use Cases**
- Browser users: See PIN entry form, enter PIN from host
- Network Data Source: One-time setup with PIN, then auto-token
- Both start the same way: host clicks [Connect]

✅ **Host Maintains Control**
- Host can revoke access (clear app data or future settings UI)
- Host sees who's trying to connect (future: approval UI)
- No permanent backdoor (token is temporary)

## Why This Design is Better

| Aspect | Current | Proposed |
|--------|---------|----------|
| Who discovers credentials? | Attacker (via /connect) | Only host owner |
| Is brute force possible? | Yes | No (rate limited) |
| Can attacker passively sniff? | Yes (HTTP unencrypted) | Yes, but PIN already expired/used |
| Is host aware of pairing? | No | Yes (must click button) |
| Can host revoke access? | No | Yes |
| **Is it secure?** | **❌ No** | **✅ Yes** |

## Implementation Roadmap

**Phase 1 (Backend):** Create ConnectSessionManager, new /auth/* endpoints
- **Effort:** 4-6 hours
- **Risk:** Low

**Phase 2 (UI):** New ConnectActivity with PIN + QR display
- **Effort:** 2-3 hours
- **Risk:** Low

**Phase 3 (Network DataSrc):** PIN entry dialog on first run
- **Effort:** 2-3 hours
- **Risk:** Low

**Phase 4 (Testing):** Unit and integration tests
- **Effort:** 3-4 hours
- **Risk:** Medium

**Phase 5 (Docs):** Update API documentation
- **Effort:** 1-2 hours
- **Risk:** Low

**Total: 12-18 hours** (2-3 days focused development)

## What Needs to Happen Now

### Option 1: Reject Initial Implementation ✅ RECOMMENDED
- Remove/revert the flawed `/connect` endpoint code currently in `SdWebServer.java`
- Implement the proper secure design from the documentation
- **Why**: Current code is not secure for a medical device

### Option 2: Use as Reference Architecture
- Acknowledge current code is insecure
- Use these documents as specification for a future security overhaul
- **Why**: Allows time for planned redesign

### Option 3: Mark as Deprecated
- Keep current code but mark `/connect` as "deprecated - insecure"
- Return HTTP 410 Gone when accessed
- Publish these documents so users understand the issue
- **Why**: Gradual transition

## Key Files to Review

**Start here:**
1. `doc/RECOMMENDATION.md` - Executive summary and recommendation
2. `doc/SECURE_Authentication_Design.md` - What to build

**Deep dive:**
3. `doc/Authentication_Implementation_Plan.md` - How to build it
4. `doc/Security_Analysis_Current_vs_Proposed.md` - Why it's better

## Conclusion

The proposed secure authentication system solves the fundamental problem: **the host device owner now has full control over who can access their device.**

Instead of "first to discover the PIN," it's now "host explicitly authorizes pairing." This is appropriate for a local network medical device where:
- The network is relatively trusted (home/hospital)
- Users are non-adversarial (family/caregivers)
- Privacy of health data is important
- Simple and intuitive setup is critical

The design is **secure, implementable, and practical** for Open Seizure Detector.

---

## Document Map

```
doc/
├─ RECOMMENDATION.md ← START HERE (executive summary)
├─ SECURE_Authentication_Design.md ← Technical specification
├─ Authentication_Implementation_Plan.md ← Implementation guide with code
└─ Security_Analysis_Current_vs_Proposed.md ← Threat analysis
```

All documents are cross-referenced and can be read independently or as a series.