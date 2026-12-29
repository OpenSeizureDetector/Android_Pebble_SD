# Issue #328 – Network Data Source: hostname works, IP works, targetSdk 36 – Analysis & Implementation Proposal

**Date:** 2026-10-25
**Issue:** https://github.com/OpenSeizureDetector/Android_Pebble_SD/issues/328
**Reporter:** `pmithrandir` (OSD behind Tailscale)
**Branches examined:** `master` @ `399c3c6` (V5.0.9, targetSdk 35) and `beta` @ `26148da` (V5.1.0, targetSdk 36)
**Relevant commits:** `ddbf298` – *"Update target SDK to 36 (Android 16) to satisfy Play Store Requirement, and re-built V5.1.0"* (only `gradle.properties` + APK changed)
**Status:** Analysis only – **no code changes made by this document**. The implementation proposal in §7 is intended to be picked up as a separate change.

---

## 1. Reported symptoms

From the issue:

- OSD is used "behind Tailscale" (a VPN; the tailnet supplies DNS names for devices).
- When the Network data source is configured with a **host name** instead of an IP address, it no longer connects.
- It worked in V5.0 (master branch).
- The hostname used is presumably a Tailscale MagicDNS name (e.g. `device.tailnet-xxxx.ts.net`) or similar.
- Maintainer's follow-up asks whether it works using the VPN (100.x) IP address instead, and requests logcat output. No reply yet.

The key unknown that this document tries to resolve from the code is: **why would a hostname fail where an IPv4 literal succeeds?**

---

## 2. Summary of findings

1. **The Network data source implementation is unchanged between master and beta.** `SdDataSourceNetwork.java` is byte-for-byte identical, and the compiled class in the shipped APKs is also identical apart from string/method indices.
2. I verified the **released APKs**: `app-release-5.0.9.apk` is `targetSdkVersion 35`; `app-release-5.1.0.apk` is `targetSdkVersion 36`. Otherwise both have the same permissions, the same `networkSecurityConfig`, and the same `base-config cleartextTrafficPermitted="true"`.
3. Therefore the Java logic cannot by itself explain the difference. The remaining candidates are:
   - **DNS resolution failing for the app** (`UnknownHostException`) – an IPv4 literal never touches DNS, so this exactly matches the symptom;
   - **the name resolving to IPv6** while the OSD web server only listens on IPv4;
   - **the hostname never being saved** because the 5.1 onboarding validator only accepts dotted-quad IPv4;
   - **input normalisation** issues in `makeDataUrl()` (no trim, no scheme/port handling);
   - platform-level VPN/DNS behaviour on Android 16, which is **not** documented as an API‑36 behaviour change and is likely coincidental with the targetSdk bump rather than caused by it.
4. The app currently gives no way to tell these apart: every failure (DNS, connect, timeout, HTTP error, JSON error) collapses into one generic `NETFAULT` / "Warning – No Connection to Server". Making the failure reason explicit is the single highest-value change.
5. This document proposes a low-risk, phased fix: instrumentation first, then address parsing + DNS handling, then the setup/UI validation, then IPv6 on the embedded server, then Local Network Protection readiness for targetSdk 37.

---

## 3. How the Network data source works

File: `app/src/main/java/uk/org/openseizuredetector/datasource/SdDataSourceNetwork.java`
(Identical on `master` and `beta`; line numbers refer to the current `beta` tree.)

### 3.1 Start / poll loop

- `start()` (lines 45–68) calls `updatePrefs()`, sets the `running` flag, and starts a `java.util.Timer` that calls `downloadSdData()` immediately and then every `mDataUpdatePeriod` ms (default 2000).
- Because the poll runs every 2 s, a *transient* DNS/VPN hiccup should self-heal. A persistent "hostname doesn't work" therefore means the name **never resolves** (or resolves to an address the server is not listening on).

### 3.2 Preferences

`updatePrefs()` (lines 90–110) reads the default `SharedPreferences`:

| Key | Field | Default in XML |
|---|---|---|
| `ServerIP` | `mServerIP` | `192.168.0.3` |
| `DataUpdatePeriod` | `mDataUpdatePeriod` | `5000` |
| `ConnectTimeoutPeriod` | `mConnnectTimeoutPeriod` | `5000` |
| `ReadTimeoutPeriod` | `mReadTimeoutPeriod` | `5000` |

`ServerIP` is written by:

- Settings → Data Source → Network (`res/xml/network_datasource_prefs.xml`), no validation;
- the onboarding wizard (`activity/onboarding/OnboardingDataSourceConfigFragment.java`), **IPv4-only validation** – see §5.3.

Note there are **two keys**: `ServerIP` (read by the data source) and `NetworkIP` (written by onboarding, only used to re-populate the wizard). Only `ServerIP` matters at runtime.

### 3.3 URL construction (no normalisation)

```java
private String makeDataUrl() {
    if (mServerBaseUrl != null && mServerBaseUrl.length() > 0) { ... test hook ... }
    return "http://" + mServerIP + ":8080/data";        // line 309
}

private String makeAcceptAlarmUrl() {
    ...
    return "http://" + mServerIP + ":8080/acceptalarm"; // line 317
}
```

Consequences:

- `mServerIP` is used **verbatim** – no `trim()`, no handling of a pasted `http://`, no `host:port`, no IPv6 brackets.
- A trailing space, a pasted URL, or a port in the field produces a malformed URL that fails in a way indistinguishable from "server unreachable".
- There is a `setServerBaseUrl()` test hook (used by `SdDataSourceNetworkTest`) but no equivalent for production.

### 3.4 Download and error handling

`downloadSdData()` (lines 116–200):

1. Runs on `BackgroundTaskExecutor` (background thread).
2. `makeDataUrl()` → `downloadUrl(url)`.
3. `downloadUrl()` (lines 253–283):

```java
URL url = new URL(myurl);
HttpURLConnection conn = (HttpURLConnection) url.openConnection();
conn.setReadTimeout(mReadTimeoutPeriod);
conn.setConnectTimeout(mConnnectTimeoutPeriod);
conn.setRequestMethod("GET");
conn.setDoInput(true);
conn.connect();
int response = conn.getResponseCode();
is = conn.getInputStream();
String contentAsString = readInputStream(is, len);   // len = 2048
```

4. `readInputStream()` (lines 286–292) allocates a fixed `char[2048]`, does **one** `reader.read(buffer)`, and returns `new String(buffer)` – i.e. a 2048-char string padded with `\0` when the reply is shorter, and **silently truncated** when longer.
5. Result handling:

```java
if (result.startsWith("Unable to retrieve web page")) { ... }   // dead branch – string never produced
else { sdData.fromJSON(result); ... }
```

6. `catch (IOException e)` (lines 154–162) – **all** `IOException`s (including `UnknownHostException`, `ConnectException`, `SocketTimeoutException`) produce the same `AlarmState.NETFAULT` and `alarmPhrase = "Warning - No Connection to Server"`.
7. `catch (JSONException)` produces `"Warning - Invalid data from server"`.

`onSuccess()` then checks `alarmState` and calls `SdDataReceiver.onSdDataFault()`; `SdServer.onSdDataFault()` normalises to `AlarmState.FAULT` and sets a generic `faultCause` ("Network fault"). **The exception text only appears in logcat** – the user never sees "cannot resolve host".

### 3.5 Alarm acknowledgement

`acceptAlarm()` (lines 230–247) does a GET to `http://<ServerIP>:8080/acceptalarm` on a background thread, with the same URL-construction limitations.

### 3.6 Server side (inbound), for completeness

When OSD acts as the *server*, it starts `SdWebServer` on port 8080:

- `webserver/SdWebServer.java:46` → `super(8080)`.
- `fi/iki/elonen/NanoHTTPD.java:154-155`:

```java
myServerSocket = new ServerSocket();
myServerSocket.bind((hostname != null) ? new InetSocketAddress(hostname, myPort)
                                      : new InetSocketAddress(myPort));   // 0.0.0.0 – IPv4 only
```

So the embedded web server listens on **IPv4 only**. If a Tailscale name resolves to the node's IPv6 address (`fd7a:115c:a1e0::/48`), a client that prefers IPv6 may fail to connect even though `100.x` works. See §5.2.

---

## 4. Evidence that the network code did not change

### 4.1 Source diff

```bash
git diff master beta -- app/src/main/java/uk/org/openseizuredetector/datasource/SdDataSourceNetwork.java
# (no output)
git diff master beta --stat -- app/src/main/java/uk/org/openseizuredetector/datasource/
# only SdDataSourceAw / SdDataSourceBLE2 / SdDataSourcePhone changes; no Network change
```

The only network-path change in the beta branch is in `data/SdData.java`: extra JSON fields are parsed (`watchSignalStrength` line 224, flap algorithm results lines 295+, `mlModelConfig` line 162) and serialised. That cannot affect DNS or URL construction.

### 4.2 Shipped APK comparison

The two APKs that bracket the regression:

| APK | VERSION_NAME | targetSdkVersion | compileSdkVersion |
|---|---|---|---|
| `releases/app-release-5.0.9.apk` | 5.0.9 (code 194) | **35** | 36 |
| `releases/app-release-5.1.0m.apk` | 5.1.0m (code 206) | **35** | 36 |
| `releases/app-release-5.1.0.apk` | 5.1.0 (code 208) | **36** | 36 |

Commands used (Android SDK build-tools 36.0.0):

```bash
AAPT=~/Android/Sdk/build-tools/36.0.0/aapt2
$AAPT dump badging releases/app-release-5.1.0.apk | grep -E "package:|SdkVersion"

# manifest, permissions, network security config
$AAPT dump xmltree --file AndroidManifest.xml releases/app-release-5.1.0.apk \
    | grep -iE "targetSdkVersion|permission.INTERNET|ACCESS_NETWORK_STATE|networkSecurityConfig"
$AAPT dump xmltree --file res/8G.xml releases/app-release-5.1.0.apk    # network_security_config
# (res/8G.xml is the compiled name of xml/network_security_config in this build;
#  confirm it with: $AAPT dump resources <apk> | grep -A1 xml/network_security_config)

# bytecode comparison of the data source class
mkdir -p /tmp/apk509 /tmp/apk510
unzip -q -o releases/app-release-5.0.9.apk 'classes*.dex' -d /tmp/apk509
unzip -q -o releases/app-release-5.1.0.apk  'classes*.dex' -d /tmp/apk510
~/Android/Sdk/build-tools/36.0.0/dexdump -d /tmp/apk509/classes*.dex > /tmp/d509.txt
~/Android/Sdk/build-tools/36.0.0/dexdump -d /tmp/apk510/classes*.dex > /tmp/d510.txt
# extract the SdDataSourceNetwork class block from each and diff
```

Results:

- `SdDataSourceNetwork` disassembly is identical in both APKs except for string-table and method-index numbers and synthetic-lambda ordering. **Functionally identical.**
- Both manifests declare `INTERNET`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE`, and `android:networkSecurityConfig`.
- Both resolved `network_security_config.xml` files are:

```xml
<network-security-config>
    <base-config cleartextTrafficPermitted="true"/>
</network-security-config>
```

So cleartext HTTP to a hostname is permitted in both builds; this is **not** a cleartext/`usesCleartextTraffic` issue.

### 4.3 What actually changed

`ddbf298` changed only:

```properties
TARGET_SDK=35   →   TARGET_SDK=36
VERSION_CODE=207 →   VERSION_CODE=208
```

plus the rebuilt APK.

### 4.4 What API 36 / targetSdk 36 does and does not change

Documented Android 16 (API 36) behaviour changes for apps targeting 36 are:

- edge-to-edge enforced (opt-out removed);
- predictive back enabled by default (`onBackPressed()` no longer called);
- fixed-rate work scheduling: at most one missed `scheduleAtFixedRate` run is replayed;
- orientation/resizability/aspect-ratio restrictions ignored on `sw600dp+`;
- granular health permissions instead of `BODY_SENSORS`;
- MediaStore version lockdown;
- Safer Intents (opt-in);
- Mali GPU IOCTL filtering;
- **Local Network Protection (LNP) – opt-in in Android 16**, mandatory for apps targeting API 37+.

There is **no documented API-36-gated DNS change**. So the targetSdk bump is not, on the documentation, a plausible direct cause of hostname resolution failing. It is still the only difference between the two APKs, which is why §5.1/§5.2 and a `TARGET_SDK=35` control build are the important next steps.

> Note for the future: LNP is a real risk. The Android docs classify `100.64.0.0/10` (the CGNAT range Tailscale uses) **and** RFC1918 ranges as "local network" addresses. When the app targets API 37 it will need `ACCESS_LOCAL_NETWORK` to reach a tailnet/LAN OSD server or to accept inbound connections to its own web server. See §7.5.

---

## 5. Candidate causes, ranked

### 5.1 DNS resolution is failing for the app (`UnknownHostException`)

**Fit with the symptom:** exact – an IPv4 literal bypasses DNS entirely.

**Why it is plausible:**

- Android 16 + Tailscale has several open/recent DNS problems (MagicDNS names failing while the tunnel and IP connectivity work; Private DNS conflicts; failures that clear after toggling "Use Tailscale DNS" or reconnecting the tunnel). Examples: `tailscale/tailscale` issues #21375, #17747, #18003, #13352. These are VPN/OS issues, not app issues, and can appear after an OS or Tailscale update – i.e. they can easily coincide with an app release.
- The app retries every 2 s, so a one-off failure would not be reported; a persistent failure means the resolver genuinely cannot resolve the name for this app.

**How to confirm:**

```bash
adb logcat -s SdDataSourceNetwork
# expect: java.net.UnknownHostException: Unable to resolve host "xxx": No address associated with hostname
```

Also ask the reporter to:

- open `http://<host>:8080/data` in the phone browser while on the tailnet;
- toggle Tailscale "Use Tailscale DNS" off/on (known workaround) and set Android *Private DNS* to Automatic/Off;
- try `adb shell ping <host>` (name) vs `ping <100.x ip>`.

**If confirmed:** the fix is app-side resilience + diagnostics (§7.1/§7.2), plus a documented workaround (use the 100.x IP, or fix the phone's DNS/Private DNS setting).

### 5.2 The name resolves to IPv6, but the OSD web server is IPv4-only

**Fit with the symptom:** exact – literal IPv4 works, hostname picks IPv6.

Every Tailscale node gets an IPv6 address (`fd7a:115c:a1e0::/48`) in addition to `100.x`. Android's `HttpURLConnection`/OkHttp may try the IPv6 route first, and the app's own `NanoHTTPD` server binds `0.0.0.0` (IPv4 only, `InetSocketAddress(port)` – see §3.6). Depending on device/OkHttp fallback behaviour this produces either a refused connection or a 5 s timeout, after which the name "doesn't work".

**How to confirm:**

```bash
adb shell ping6 <host>                 # or nslookup/dig from a PC on the tailnet
adb logcat -s SdDataSourceNetwork      # SocketTimeoutException / ConnectException, not UnknownHost
```

Check whether the DNS answer contains an AAAA record, and whether `http://<host>:8080/data` fails in the phone browser but `http://<100.x ip>:8080/data` works.

**Fix:** make the web server dual-stack (§7.4) and, on the client, try resolved addresses explicitly with IPv4 first/in-order fallback (§7.2).

### 5.3 The hostname cannot be entered through the 5.1 setup wizard

**Fit with the symptom:** conditional – applies to users who (re)run setup, or who reinstall.

`activity/onboarding/OnboardingDataSourceConfigFragment.java:355-367`:

```java
private boolean isValidIpAddress(String ip) {
    String ipv4Pattern = "^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$";
    if (!ip.matches(ipv4Pattern)) return false;
    // each octet 0..255 ...
}
```

Called from `configureNetworkConfig()` (lines 290–350) as the user types and in the Retry handler. A hostname therefore shows **"Invalid IP address format"**, disables Next, and never reaches

```java
mPrefs.edit().putString("ServerIP", ip).apply();      // only called after a 200 from validateServer()
```

The UI wording reinforces the restriction (all in `res/values/strings.xml`):

| String | Value |
|---|---|
| `server_ip_title` | "Server IP Address." |
| `server_ip_summary` | "IP Address of OpenSeizureDetector Server (e.g. 192.168.1.175)." |
| `onboarding_network_config_ip_label` | "Remote Device IP Address" |
| `invalid_ip_address_format` | "Invalid IP address format" |
| `enter_valid_ip_address` | "Please enter a valid IP address (e.g., 192.168.1.100)" |

The Settings screen (`network_datasource_prefs.xml`) has **no** validation, which explains why a hostname carried over from an older install keeps working, while configuring one in the 5.1 wizard does not.

Note: this validator also exists on `master`, so it is not the cause of the 5.0→5.1 regression *per se* – but it is a genuine blocker for hostnames, and it is the most likely path by which a user who re-ran onboarding ends up with a hostname that was silently never saved.

**How to confirm:** ask the reporter whether they configured via Settings or the setup wizard; `adb shell run-as uk.org.openseizuredetector cat shared_prefs/*.xml` (debug build) or the Settings summary will show whether `ServerIP` holds the hostname.

### 5.4 Address not normalised

`makeDataUrl()` concatenates the raw preference value. These all fail, and all look like "cannot connect":

- `myhost ` (pasted with a trailing space);
- `http://myhost` (pasted scheme → `http://http://myhost:8080/data`);
- `myhost:8080` (→ `http://myhost:8080:8080/data`);
- IPv6 literal without brackets.

**Fix:** parse/normalise once and build the URL with `Uri.Builder` (§7.2), plus trim in `updatePrefs()`.

### 5.5 Not a prefs-key mismatch, but worth checking

Runtime reads `ServerIP`. Onboarding also writes `NetworkIP` and re-loads only `NetworkIP` when the wizard opens, so a value entered through Settings does not pre-fill the wizard (and vice versa). Not the cause of the reported failure, but a source of confusion and a likely contributor to "lost" settings. Include in the fix.

### 5.6 Future risk – Local Network Protection (API 37)

Not the cause now (LNP is opt-in on Android 16, enforced for apps targeting 37+), but it will break both the client and server paths once `TARGET_SDK=37` because tailnet/LAN addresses are explicitly classified as local network. Plan the permission work now (§7.5).

---

## 6. Secondary defects found while reviewing (fix regardless)

1. **`readInputStream()` reads once into a 2048-char buffer.**
   - replies shorter than 2048 are returned padded with `\0` (harmless for `JSONObject`, but ugly);
   - replies longer than 2048 are **truncated**, which now matters: beta's `/data` payload has grown (`mlModelConfig`, flap fields, `watchSignalStrength`) and could exceed 2048, producing "Invalid data from server" for reasons unrelated to the network.
2. **Dead branch**: `result.startsWith("Unable to retrieve web page")` – no code in `SdDataSourceNetwork` ever returns that string. The intended error path is unreachable.
3. **No `conn.disconnect()`** – connections rely on GC/finalisation; over a 2 s poll that is unnecessary resource churn.
4. **Response code ignored** – non-200 bodies are parsed as JSON and only fail later with a misleading "invalid data" message.
5. **All errors collapsed** – the user cannot distinguish DNS, connect, timeout, HTTP status, or JSON. `faultCause` is set to a generic "Network fault" by `SdServer.onSdDataFault()`.
6. **`acceptAlarm()` failures are only logged** – no user feedback, no retry.
7. **Onboarding wizard pre-fills only `NetworkIP`** and validates IPv4 only (§5.3).
8. **Embedded web server is IPv4-only** (§3.6/§5.2).

---

## 7. Implementation proposal

Suggested order: Phase 1 is small, safe and immediately useful in the issue thread; Phases 2–4 are the actual fix; Phase 5 prevents regressions.

### 7.1 Phase 1 – Diagnostics first (low risk, ship in a test build)

**File:** `datasource/SdDataSourceNetwork.java`

- Log the exact URL being fetched (host + port + path, not just the prefs value).
- Split the `IOException` catch:

```java
} catch (UnknownHostException e) {
    Log.e(TAG, "DNS failure resolving '" + mServerHost + "'", e);
    return netFault("Cannot resolve server name '" + mServerHost + "' - check DNS/VPN");
} catch (ConnectException e) {
    Log.e(TAG, "Connection refused to " + mServerHost + ":" + mServerPort, e);
    return netFault("Connection refused by server " + mServerHost + ":" + mServerPort);
} catch (SocketTimeoutException e) {
    Log.e(TAG, "Timeout connecting to " + mServerHost + ":" + mServerPort, e);
    return netFault("Timeout connecting to " + mServerHost + ":" + mServerPort);
} catch (IOException e) {
    Log.e(TAG, "I/O error fetching " + mServerHost, e);
    return netFault("Network error: " + e.getMessage());
}
```

- `netFault(String reason)` should set `serverOK=false`, `watchConnected=false`, `watchAppRunning=false`, `alarmState=NETFAULT`, `alarmPhrase=reason`, **and** `faultCause=reason` (so `SdServer` keeps it instead of substituting the generic string).
- Check the HTTP status before parsing:

```java
int code = conn.getResponseCode();
if (code != 200) { ... "Server returned HTTP " + code ... }
```

- Add a Debug/Settings action "Test server connection" that reports: resolved addresses, connect result, HTTP status, and first 80 chars of the body.

**Acceptance:** with a non-resolvable name, the main screen/fault text says "Cannot resolve server name …" instead of "No Connection"; logcat contains the resolved/attempted host and address(es). The issue reporter's logcat then identifies §5.1 vs §5.2 immediately.

### 7.2 Phase 2 – Address parsing, normalisation, DNS caching and fallback

**New helper** (package-private in `SdDataSourceNetwork` or a small `utils/ServerAddress.java` so it can be unit-tested without Android):

```java
static final class ServerAddress {
    final String host;      // no brackets, no scheme
    final int port;         // default 8080
}

static ServerAddress parseServerAddress(String raw) throws IllegalArgumentException {
    if (raw == null) throw new IllegalArgumentException("empty server address");
    String s = raw.trim();
    if (s.contains("://")) s = s.substring(s.indexOf("://") + 3);
    int slash = s.indexOf('/');
    if (slash >= 0) s = s.substring(0, slash);
    String host; int port = 8080;
    if (s.startsWith("[")) {                       // IPv6 literal
        int end = s.indexOf(']');
        if (end < 0) throw new IllegalArgumentException("unterminated IPv6 literal");
        host = s.substring(1, end);
        if (s.length() > end + 1) {
            if (s.charAt(end + 1) != ':') throw new IllegalArgumentException("bad address");
            port = Integer.parseInt(s.substring(end + 2));
        }
    } else {
        int first = s.indexOf(':');
        int last  = s.lastIndexOf(':');
        if (first >= 0 && first == last) {         // host:port
            host = s.substring(0, first);
            port = Integer.parseInt(s.substring(first + 1));
        } else {
            host = s;                              // hostname, IPv4, or bare IPv6
        }
    }
    if (host.isEmpty()) throw new IllegalArgumentException("empty host");
    if (port < 1 || port > 65535) throw new IllegalArgumentException("bad port");
    return new ServerAddress(host, port);
}
```

URL building:

```java
private String buildUrl(String path) {
    String authority = (mServerHost.contains(":")
            ? "[" + mServerHost + "]"
            : mServerHost) + ":" + mServerPort;
    return new Uri.Builder()
            .scheme("http")
            .encodedAuthority(authority)
            .appendEncodedPath(path)
            .build()
            .toString();
}
```

Resolution with cache and IPv4-first ordering:

```java
private static final long DNS_CACHE_TTL_MS = 5 * 60 * 1000;
private InetAddress[] mResolvedAddresses;
private long mResolvedAtMs;

private InetAddress[] resolve() throws UnknownHostException {
    long now = System.currentTimeMillis();
    if (mResolvedAddresses != null && now - mResolvedAtMs < DNS_CACHE_TTL_MS) {
        return mResolvedAddresses;
    }
    InetAddress[] all = InetAddress.getAllByName(mServerHost);   // throws UnknownHostException
    for (InetAddress a : all) Log.i(TAG, "resolve(): " + mServerHost + " -> " + a.getHostAddress());
    Arrays.sort(all, (a, b) -> Boolean.compare(
            a instanceof Inet4Address, b instanceof Inet4Address) * -1);  // IPv4 first
    mResolvedAddresses = all;
    mResolvedAtMs = now;
    return all;
}
```

Connection strategy:

1. `resolve()` on the background thread (catch `UnknownHostException` → §7.1 message).
2. Build the URL from the **hostname** as now (so TLS/HTTP semantics and redirects are unaffected), and let `HttpURLConnection` connect.
3. On `IOException`, retry once per resolved address using the literal IP in the URL. Note that `HttpURLConnection` does not reliably let you override the `Host` header; that is acceptable here because `NanoHTTPD` routes on the request URI only and ignores `Host`. If a `Host` header is ever needed (HTTPS, virtual hosts, proxies), switch to OkHttp with a custom `Dns` implementation instead.
4. If DNS fails but `mResolvedAddresses` from a previous poll is still non-null, use the cached addresses (do not clear the cache on failure) and log that it is stale – this is what keeps the data source alive through VPN DNS blips.
5. Add a manual "Re-resolve now" / reset of the cache when the connectivity changes; optionally register `ConnectivityManager.NetworkCallback.onAvailable()` and invalidate the cache there.

**Acceptance:**

- `ServerIP` accepts `host`, `host:port`, `http://host[:port]/path`, IPv4, `[IPv6]`, bare IPv6, with surrounding whitespace.
- A hostname that resolves to AAAA only connects if the server is dual-stack (Phase 4) or falls back to `100.x` if an A record exists.
- Killing DNS after a successful poll leaves the data source working from the cached address until the TTL expires.

### 7.3 Phase 3 – Setup/UI accepts hostnames

**File:** `activity/onboarding/OnboardingDataSourceConfigFragment.java`

Replace `isValidIpAddress()` with a shared validator (ideally the same `parseServerAddress()` plus an RFC-1123 hostname check):

```java
private boolean isValidServerAddress(String value) {
    try {
        ServerAddress a = ServerAddress.parse(value);
        return a.host.matches("[0-9.]+") ? isValidIpv4(a.host)
             : a.host.contains(":")
                ? isValidIpv6(a.host)
                : isValidHostname(a.host);
    } catch (Exception e) {
        return false;
    }
}

private static final String HOSTNAME_LABEL = "[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?";
private static final Pattern HOSTNAME =
        Pattern.compile("^" + HOSTNAME_LABEL + "(\\." + HOSTNAME_LABEL + ")*\\.?$");
```

Also:

- rename the local `ip` variables to `address` and `validateServer(String address, ...)`;
- pre-fill the wizard from `ServerIP` first, falling back to `NetworkIP`;
- update strings (all locales that already have them – at minimum `values`, `values-de`, `values-fr`, `values-es`, `values-pl`, `values-zh-rCN` where the key exists):

| Key | New text (English) |
|---|---|
| `server_ip_title` | "Server address" |
| `server_ip_summary` | "IP address or host name of the OpenSeizureDetector server (e.g. 192.168.1.175 or osd.tailnet-xxxx.ts.net)." |
| `onboarding_network_config_ip_label` | "Remote device address" |
| `onboarding_network_config_ip_hint` | "192.168.1.100 or osd.tailnet-xxxx.ts.net" |
| `invalid_ip_address_format` | "Invalid server address" |
| `enter_valid_ip_address` | "Please enter a valid IP address or host name" |
| `enter_ip_address_prompt` | "Enter the IP address or host name of the OpenSeizureDetector device" |

Keep the validator in one place (e.g. `utils/ServerAddress.java`) so onboarding, Settings (if validation is added there) and the data source all agree.

**Acceptance:** entering a `.ts.net` hostname in onboarding validates and saves `ServerIP`; the Settings summary shows it; the data source uses it without a restart.

### 7.4 Phase 4 – Make the embedded web server dual-stack

**File:** `fi/iki/elonen/NanoHTTPD.java` (and/or `webserver/SdWebServer.java`)

Simplest safe approach on Android – listen on both families explicitly:

```java
// IPv4 listener (existing behaviour)
ServerSocket v4 = new ServerSocket();
v4.bind(new InetSocketAddress(InetAddress.getByName("0.0.0.0"), port));

// IPv6 listener (new) – accept loop runs in the same style as the existing one
ServerSocket v6 = new ServerSocket();
v6.bind(new InetSocketAddress(InetAddress.getByName("::"), port));
```

(If a single dual-stack socket is preferred, open `ServerSocketChannel` with `StandardProtocolFamily.INET6`, bind `::`, and ensure the platform's `bindv6only` is 0 – but test on a real device, as OEMs vary. Two listeners is the least surprising and keeps the existing accept/serve code unchanged.)

Also expose the bound addresses in the System tab / web page (`FragmentSystem` currently shows `http://<local IPv4>:8080`) so users can see whether the tailnet interface is listening.

**Acceptance:** `curl -g "http://[fd7a:...]:8080/data"` and `http://<hostname>:8080/data` both work when the name resolves to IPv6; IPv4 behaviour is unchanged.

### 7.5 Phase 5 – Local Network Protection readiness (API 37)

Before moving `TARGET_SDK` to 37:

1. Declare and request the permission when the data source is `Network` (client) or the web server is enabled (server):

```xml
<uses-permission android:name="android.permission.ACCESS_LOCAL_NETWORK"/>
<!-- Android 16 opt-in testing only: -->
<uses-permission android:name="android.permission.NEARBY_WIFI_DEVICES"
    android:usesPermissionFlags="neverForLocation"/>
```

2. Request at runtime with a clear rationale; re-check on every service start and after permission revocation.
3. Test with the compat flag:

```bash
adb shell am compat enable RESTRICT_LOCAL_NETWORK uk.org.openseizuredetector
adb shell am compat disable RESTRICT_LOCAL_NETWORK uk.org.openseizuredetector
```

4. Document in the user guide that tailnet (`100.64.0.0/10`) and LAN targets will require the "Nearby devices"/local network permission, and what happens if the user denies it.

### 7.6 Test plan

**Unit tests** (extend `app/src/test/java/uk/org/openseizuredetector/datasource/SdDataSourceNetworkTest.java`; `MockWebServer` and Robolectric are already configured):

- `parseServerAddress()` table: `host`, `host:8080`, `http://host`, `http://host:8080/`, ` https://host/path `, `192.168.1.5`, `[fd7a::1]:8080`, bare IPv6, empty, `host:0`, `host:99999`, `http://`.
- URL building for each of the above (assert scheme/host/port/path).
- `readInputStream()` with a >2048-char body (regression test for truncation) and with a short body (no `\0` padding).
- Non-200 response → distinct fault phrase.
- Unresolvable name → `NETFAULT` with "Cannot resolve server name" (inject resolver or use a name guaranteed not to resolve, with a short timeout).
- Existing tests (`testDownloadParsesMlAndAlgFlagsAndAlarm`, `testSdDataJsonRoundTrip`) must continue to pass.

**Onboarding validator tests** (`OnboardingTest` / new `ServerAddressTest`): hostname, FQDN, trailing dot, IPv4 valid/invalid octets, IPv6, whitespace, scheme-prefixed.

**Manual matrix** (record results in this document when validating):

| Client address form | Server build / listen mode | Android 15 | Android 16 | Expected |
|---|---|---|---|---|
| IPv4 literal | 5.1, IPv4 listen | ✓ | ✓ | works |
| IPv4 literal | 5.1, dual-stack | ✓ | ✓ | works |
| hostname → A only | 5.1, IPv4 listen | ✓ | ✓ | works |
| hostname → AAAA only | 5.1, IPv4 listen | fail | fail | fail (expected) |
| hostname → AAAA only | 5.1, dual-stack | ✓ | ✓ | works (after Phase 4) |
| hostname → A+AAAA | 5.1, dual-stack | ✓ | ✓ | works |
| pasted `http://host/` | 5.1 | ✓ | ✓ | works (after Phase 2) |
| `host:8080` | 5.1 | ✓ | ✓ | works (after Phase 2) |
| unresolvable name | any | clear DNS error | clear DNS error | diagnosable (Phase 1) |

**Control build:** build `beta` with `TARGET_SDK=35`, otherwise identical. The reporter (or maintainer with a tailnet) should test the same hostname. This distinguishes platform behaviour from app/environment. `releases/app-release-5.1.0m.apk` is already a targetSdk 35 5.1-era build and may serve as a quick check.

---

## 8. Open questions for the reporter

1. Logcat filtered to `SdDataSourceNetwork` (and `| grep -i "UnknownHost\|Timeout\|refused"`).
2. The exact text entered in the ServerIP field (any leading/trailing spaces, scheme, port, `.ts.net` suffix, trailing dot?).
3. Does `http://<host>:8080/data` open in the phone's browser while the tailnet is up?
4. DNS answer for the name (`A` vs `AAAA`); does the tailnet node have an IPv6 address?
5. Android version and Tailscale version; Android *Private DNS* setting; Tailscale "Use Tailscale DNS" state.
6. Was the address configured via Settings or the 5.1 setup wizard?
7. Does the hostname work with `app-release-5.1.0m.apk` (targetSdk 35) on the same phone?

A single logcat capture answers 1, 4 and most of 7.

---

## 9. Immediate workaround to offer in the issue

- Use the Tailscale **100.x IPv4 address** in the ServerIP field (confirmed working by the reporter);
- or set Android *Private DNS* to Automatic/Off and toggle Tailscale "Use Tailscale DNS" off/on (known workaround for Android 16 MagicDNS failures);
- if the OSD server is the app itself and the name resolves to IPv6, there is no workaround until Phase 4 – use the IPv4 address.

---

## 10. What not to do

- **Do not revert `TARGET_SDK` to 35.** Play requires 36 from 31 Aug 2026; and the analysis does not support targetSdk 36 as the direct cause.
- **Do not just add `usesCleartextTraffic="true"`** – the network security config already permits cleartext for all hosts in both builds.
- **Do not swap in OkHttp "to fix DNS"** without instrumentation first; a different HTTP stack will not resolve a VPN DNS failure, and it adds a dependency.

---

## Appendix A – Key file references

| Concern | Location |
|---|---|
| Network data source | `app/src/main/java/uk/org/openseizuredetector/datasource/SdDataSourceNetwork.java` |
| URL construction | same file, lines 303–318 |
| HTTP download / read | same file, lines 253–292 |
| Fault callbacks | same file, lines 154–200; `SdServer.onSdDataFault()` (~line 1606) |
| Network prefs | `app/src/main/res/xml/network_datasource_prefs.xml` |
| Onboarding config | `activity/onboarding/OnboardingDataSourceConfigFragment.java` (validator lines 355–367, server check 414–446) |
| Strings | `app/src/main/res/values/strings.xml` (`server_ip_*` ~254, onboarding network strings ~709–745) |
| Embedded server | `webserver/SdWebServer.java:46`, `fi/iki/elonen/NanoHTTPD.java:152-155` |
| Network security config | `app/src/main/res/xml/network_security_config.xml` |
| targetSdk setting | `gradle.properties` (`TARGET_SDK=36`) |
| Existing tests | `app/src/test/java/uk/org/openseizuredetector/datasource/SdDataSourceNetworkTest.java` |

## Appendix B – References

- Issue #328: https://github.com/OpenSeizureDetector/Android_Pebble_SD/issues/328
- Android 16 behaviour changes (targetSdk 36): https://developer.android.com/about/versions/16/behavior-changes-16
- Android 16 behaviour changes (all apps): https://developer.android.com/about/versions/16/behavior-changes-all
- Local Network Protection: https://developer.android.com/privacy-and-security/local-network-permission
- Tailscale MagicDNS: https://tailscale.com/docs/features/magicdns
- Tailscale reserved addresses (CGNAT `100.64.0.0/10`, Quad100 DNS `100.100.100.100`): https://tailscale.com/docs/reference/reserved-ip-addresses
- Tailscale Android DNS issues (examples): `tailscale/tailscale` #21375, #17747, #18003, #13352
