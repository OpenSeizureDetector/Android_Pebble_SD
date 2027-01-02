# Proposal: Refactoring `SdServer.java` into Smaller, Testable Components

**Status:** Proposal only — no production code changes are proposed in this document.
**Scope:** `app/src/main/java/uk/org/openseizuredetector/SdServer.java` (3,335 lines)
**Audience:** maintainers of the Open Seizure Detector Android app

---

## 1. Why this refactor is needed

`SdServer` is a single `Service` class that currently owns at least eleven distinct
responsibilities:

| # | Responsibility | Representative members |
|---|---------------|------------------------|
| 1 | Android service lifecycle & foreground-service plumbing | `onCreate`, `onDestroy`, `resolveForegroundServiceTypeForDataSource()`, wake lock |
| 2 | Data-source wiring & restart (SD, BLE, Network, Garmin) | `mSdDataSource`, watchdog restart logic, 60 s restart throttle |
| 3 | Watchdog (stalled data detection, heartbeat) | `WatchdogThread`, `mLastDataReceivedMillis`, `mLastWatchdogHeartbeatMillis` |
| 4 | Alarm-state machine handling | `onSdDataReceived()` → per-`AlarmState` blocks (ALARM / FALL / HR / SpO2 / WARNING / MUTE / OK / FAULT) |
| 5 | SMS alert sending & inhibiting | `sendSMSAlarm()`, `sendFalseAlarmSMS()`, `smsEpisodeAllowsSend()`, inner `SmsTimer`, `mSmsEpisodeActive`, `SMS_EPISODE_TIMEOUT_MS` |
| 6 | Phone-alarm broadcast | `sendPhoneAlarm()` |
| 7 | Notifications (channels, 15 s re-post, beep loop) | `NOTCH_OK`, per-level channels, `FAULT_BEEP_PERIOD_MS` loop, `FaultTimer` |
| 8 | Preference loading | `updatePrefs()` (~100 fields) |
| 9 | Embedded web server | status page handlers |
| 10 | ML model updates | periodic model-refresh timer (default 86400 s) |
| 11 | UI side effects | `showMainActivity()`, toasts |

The symptoms this causes:

* **Testing is reflection-based and fragile.** `SdServerTest` has to reach into
  private fields with `setField(...)`, reflectively construct the *non-static* inner
  class `SmsTimer`, and rely on Robolectric shadows to observe SMS sends. Every test
  pays the full Android-service startup cost even when it only wants to check
  "should an SMS be sent?".
* **Timing logic is hard to control.** `smsEpisodeAllowsSend()` calls
  `System.currentTimeMillis()` directly; `SmsTimer` and `FaultTimer` use real
  `CountDownTimer`s. Tests must use `ShadowLooper` idiomatically, and two tests in
  `SdServerTest` are marked *"EXPECTED TO FAIL on the alpha branch"*
  (`alarmWithinOneMinuteIsRateLimited`, `alarmAfterOneMinuteSendsSmsAgain`) because
  rate limiting via `mSMSTimeMillis` was never implemented — evidence that the
  send/inhibit behaviour has no home where it can be pinned down by tests.
* **Concurrency is hand-rolled.** `mFaultTimerLock`, `mFaultBeepLock`,
  `mIsDestroying`, watchdog fields all coordinate threads inside one class.
* **Duplicated blocks.** The alarm-state handler repeats the same
  "beep → notification → maybe show activity → maybe SMS → set episode" sequence for
  ALARM, FALL, HR and SpO2 (roughly six copies of the `DisplayMainActivityOnAlarm`
  try/catch alone).

---

## 2. Design principles

1. **Pure logic out of the Service.** Anything that is a decision ("should I send an
   SMS?") becomes a plain class with no `Context`, no `Service`, no `Handler`. It is
   constructed with everything it needs and can be unit-tested on the JVM without
   Robolectric.
2. **Inject time and scheduling.** Replace `System.currentTimeMillis()`,
   `CountDownTimer`, and `Handler.postDelayed` with small injected abstractions
   (`Clock`, `Scheduler`). Production wires real implementations; tests wire fake
   ones with manually-advanced time — no `ShadowLooper`, no sleeps.
3. **One component, one test file.** Each extracted class gets a matching
   `...Test.java` that exercises it directly.
4. **`SdServer` shrinks to orchestration.** After the refactor it keeps only Android
   lifecycle, wiring, and delegation — thin enough that its remaining tests can use
   plain Robolectric without reflection.
5. **Incremental extraction.** Each component can be extracted in its own PR with no
   behaviour change, so risk is spread out and review stays tractable.

---

## 3. Proposed components

### 3.1 `SmsAlertManager` — *the headline component*

Encapsulates **sending and inhibiting** SMS alert messages — the concern the user
specifically called out. It owns all SMS-episode policy today scattered across
`sendSMSAlarm()`, `smsEpisodeAllowsSend()`, `sendFalseAlarmSMS()`, `acceptAlarm()`,
the MUTE branch of `onSdDataReceived()`, and inner class `SmsTimer`.

```java
/** Pure decision logic + send orchestration; no Android Service. */
public class SmsAlertManager {

    public interface SmsGateway {          // implemented by SdServer (SmsManager.sendTextMessage wrapper)
        void send(String destination, String text);
    }

    public SmsAlertManager(SmsGateway gateway, Clock clock, Config config, ToastSink toasts);

    /** Called when an alarm condition is handled. Returns true if an SMS was queued/sent. */
    public boolean onAlarm();               // replaces smsEpisodeAllowsSend() + mSmsEpisodeActive juggling

    /** Watch mute button / acceptAlarm() / MUTE state → episode ends, next alarm sends fresh. */
    public void endEpisode();

    /** Delayed alarm SMS (the SmsTimer path): schedule via Scheduler, send via gateway. */
    public void scheduleAlarmSmsIfAllowed(long delayMs);

    /** False-alarm SMS path (sendFalseAlarmSMS). */
    public void sendFalseAlarm(String text);
}
```

Behaviour it must pin down (and therefore test):

* One SMS per episode; episode ends on `endEpisode()` (MUTE/accept) **or** after
  `SMS_EPISODE_TIMEOUT_MS` (1 min) with no alarm — the #387 flapping rule
  (`SdServer.java:1364-1369`, `2160-2173`).
* Episode does **not** end on a transient dip back to OK (#249 comment).
* **Rate limiting** (`mSMSTimeMillis`, currently unused in production): the two
  expected-to-fail tests describe "alarm within 1 minute of last send is rate
  limited; after 1 minute it sends again". The policy should be implemented *here*,
  with an explicit `lastSentMillis` and a unit test — this fixes a real defect,
  not just test hygiene.
* `mCancelAudible` suppression and `mSMSAlarm` enablement are config inputs, not
  branches owned by the service.

**Tests** (`SmsAlertManagerTest`, plain JVM): fake `Clock` advanced by hand;
recording `SmsGateway`; assert send/no-send for every combination of
episode-active, timeout elapsed, mute-cancel, disabled, and rate-limit window.
These map directly onto today's `SdServerTest` cases but without Robolectric or
reflection.

### 3.2 `AlertDispatcher` — alarm-state → effects

The per-state blocks in `onSdDataReceived()` (lines ~1326–1620) become one
dispatcher with an effects interface:

```java
public class AlertDispatcher {
    public interface Effects {
        void beep();  void stopBeep();
        void notifyOk(); void notifyAlarm(AlarmLevel level);
        void showMainActivityIfAllowed();
        boolean onAlarmEpisode();   // delegates to SmsAlertManager.onAlarm()
    }
    public void handle(SdData data);
}
```

The duplicated "beep → notify → maybe show activity → maybe SMS" sequence for
ALARM/FALL/HR/SpO2 collapses into one method parameterised by `AlarmLevel`. Tests
verify each `AlarmState` produces the expected effect sequence with a mock
`Effects` — pure JVM, milliseconds to run.

### 3.3 `FaultNotifier` — fault beeps + `FaultTimer` inhibition

Owns `FAULT_BEEP_PERIOD_MS` loop, `mFaultBeepLock`, `mFaultBeepLoopRunning`,
`FaultTimer` (CountDownTimer at `SdServer.java:2894`), and
`mFaultTimerCompleted` inhibition. Injected `Scheduler` replaces `CountDownTimer`
and the beep-loop `Handler`. The manual lock discipline disappears because the
component is confined to a single executor. Tests: beep starts/stops, inhibition
window suppresses beeps, completion re-enables them — with a fake scheduler that
ticks on demand.

### 3.4 `NotificationManager` (proposed name `OsdNotifications`)

Channel creation (`NOTCH_OK`, per-alarm-level), the 15 s re-post, and shutdown-reason
tracking. Keeps the only `Context`-heavy code that remains near the service boundary,
but its *policy* (which channel for which state, when to re-post) is testable via a
thin `NotificationSink` interface.

### 3.5 `Watchdog` + `DataSourceFactory`

* `Watchdog` owns heartbeat timestamps, stall detection, and the 60 s restart
  throttle, with an injected `Clock` and `DataSourceFactory`.
* `DataSourceFactory.create(String name, ...)` isolates
  `resolveForegroundServiceTypeForDataSource()` and the permission checks — testable
  with a mock `Context`/package manager rather than booting the service.

### 3.6 Small support abstractions (used by all of the above)

```java
public interface Clock   { long millis(); }          // SystemClock + test FakeClock
public interface Scheduler {                          // single-thread executor semantics
    Handle postDelayed(Runnable r, long delayMs);
    void cancel(Handle h);
}                                                    // Handler-based impl + test FakeScheduler (advance())
```

These two interfaces are the keystone: without them every extracted component still
depends on wall-clock time and therefore on `ShadowLooper`.

### 3.7 Later / optional

* **Web server handlers** → extract per-endpoint handlers taking a status snapshot
  object (a `ServerStatus` DTO built by `SdServer`).
* **ML model update timer** → `ModelUpdateJob` with injected scheduler; partially
  covered by `MlModelManagerTest` already.
* **`updatePrefs()`** → a `PrefsSnapshot` value object loaded once; components take
  the snapshot instead of ~100 mutable fields.

---

## 4. Test strategy

| Layer | Tooling | What it covers |
|-------|---------|----------------|
| Pure logic (`SmsAlertManager`, `AlertDispatcher`, `FaultNotifier`, `Watchdog`) | Plain JUnit + fakes (`FakeClock`, `FakeScheduler`, recording fakes) | All send/inhibit, beep/inhibit, stall/restart policy. Fast, no Robolectric. |
| Android glue (remaining `SdServer`, `OsdNotifications`) | Existing Robolectric setup | Lifecycle, channel registration, FGS types. No reflection, no private-field access. |
| Existing helpers | `RecordingSmsManagerShadow`, `SmsText` (already referenced by `SdServerTest`) | Keep as-is; `SmsText.alarm()`/`location()` remain the assertion vocabulary. |

Concretely, the current pain points are resolved as follows:

* Reflective construction of inner `SmsTimer` → `SmsAlertManager` is a top-level
  class with a public constructor; tests just `new` it.
* `setField` on ~8 private fields → constructor injection.
* `ShadowLooper.idle()` gymnastics → `FakeScheduler.advance(ms)` runs pending
  callbacks deterministically.
* The two expected-to-fail rate-limit tests become passing tests **with specified
  behaviour** in `SmsAlertManager` (see 3.1) — the refactor should land the missing
  `mSMSTimeMillis` policy or delete the tests deliberately; both options are
  explicit rather than a dormant "known failure".

---

## 5. Migration plan (each step is an independent, behaviour-preserving PR)

1. **PR 1 — Support types.** Add `Clock`, `FakeClock`, `Scheduler`, `FakeScheduler`.
   No behaviour change; nothing wires them yet.
2. **PR 2 — `SmsAlertManager` extraction.** Move episode/rate-limit/suppression
   logic out of `SdServer`; service delegates. Port `SdServerTest` SMS cases to
   `SmsAlertManagerTest`; implement (or consciously drop) the rate-limit policy.
3. **PR 3 — `FaultNotifier` + `AlertDispatcher`.** Extract beep loop, `FaultTimer`,
   and the state→effects duplication.
4. **PR 4 — `Watchdog` + `DataSourceFactory`.**
5. **PR 5 — `OsdNotifications` + `PrefsSnapshot`.** Shrink `updatePrefs()` surface.
6. **PR 6 — Clean-up.** Delete now-unreachable private fields/methods in `SdServer`;
   target < 1,000 lines.

Ordering rationale: SMS first because it is the highest-value, highest-risk logic
(the user's stated concern) and its tests already exist in skeleton form.

## 6. Risks & mitigations

* **Behaviour drift during extraction** — each PR must be behaviour-preserving;
  port existing tests *before* moving logic, then extend.
* **Threading assumptions** — current code assumes callbacks on the
  `HandlerThread`; extracted components should document their threading contract and
  be confined to one executor where possible (removing most `synchronized` blocks).
* **Over-extraction** — keep the boundary at "decisions", not "objects". Web server
  and ML code can wait (step 3.7).
* **FGS type resolution** must stay in the service layer (needs real manifest/
  permissions); only the *policy* of which type maps to which source moves.

## 7. Success criteria

* `SdServer.java` < 1,000 lines, containing no SMS-episode or fault-inhibition logic.
* Zero reflective field access / inner-class construction in `SdServerTest`.
* All SMS policy covered by JVM unit tests with fake time (episode, mute,
  cancel-audible, rate limit, false-alarm, delayed-send paths).
* The two "EXPECTED TO FAIL" tests either pass against specified behaviour or are
  removed with an issue reference.
* Existing CI test suite stays green at every step (no big-bang merge).