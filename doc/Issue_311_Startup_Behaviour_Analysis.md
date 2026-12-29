# Issue #311 – Incorrect Start-Up Behaviour on 5.1.0k – Analysis

Date: 2026-10-16
Issue: https://github.com/OpenSeizureDetector/Android_Pebble_SD/issues/311
Phone app: `Android_Pebble_SD`, `beta` @ `5.1.0k` (`VERSION_NAME=5.1.0k`)
Watch app: `../PineTimeSD`, `develop` (V0.7 -> V0.9 delta examined)

## 1. Reported sequence

1. Working install of V5.0.9 (basic mode disabled).
2. System started correctly using PineTime V0.7 firmware, BLE2 data source.
3. Main UI showed 'basic mode' UI because of the change to basic/advanced mode handling (expected).
4. Switched to Advanced mode – system re-started correctly, advanced mode shown.
5. Settings -> Data Source -> Select BLE Device – selected a different PineTime watch (newly installed V0.9 firmware).
6. New watch connected and time updated (GATT link proven), but phone stalled at start-up screen – no data or settings received.
7. Restarting phone app skipped the start-up screen and went straight to main screen. `Watch Connected` toast seen, but no data received.
8. Force-stop + retry several times – same: startup skipped, main screen shown, no data.
9. Phone reboot – same.
10. Watch reboot + phone force-stop + restart – worked correctly: start-up screen displayed, system running.

Reporter notes: if it were purely a watch issue, the phone should have stalled on the start-up screen as in step 6. Going straight to `MainActivity` is a phone app issue.

## 2. Phone-app fault (load-bearing bug)

### 2.1 Startup bypass

`app/src/main/java/uk/org/openseizuredetector/activity/startup/StartupActivity.java:175-182`:

```java
if (mUtil.isServerRunning()) {
    // skip startup, open MainActivity2 directly
}
```

Introduced in `c0d1465` ("Fixed issue with system restarting if main launcher
icon is selected when it is already running") to handle launcher taps while
monitoring is active.

It bypasses all health gates in the same file:

- `StartupActivity.java:680-695` – `watchConnected()`
- `StartupActivity.java:701-716` – `hasSdData()`
- `StartupActivity.java:722-737` – `hasSdSettings()`
- `StartupActivity.java:742-778` – `allOk` -> `MainActivity2`

So once `SdServer` exists, even in a wedged state, the user never sees the
stall screen from step 6 again. Steps 7-9 match this exactly.

`onStart():361-367` already handles the "server already running" case by
binding and continuing checks – the `onCreate` early-exit makes that dead code
on relaunch.

### 2.2 Misleading "Watch Connected" toast

`app/src/main/java/uk/org/openseizuredetector/datasource/SdDataSourceBLE2.java:930`
toasts in `onConnectedPeripheral()` – i.e. on bare GATT connect, before
service discovery, subscription, or any acceleration burst (`:1289`).

The watch clock updating proves only the GATT link (via `CurrentTimeService`
as GATT server, `SdDataSourceBLE2.java:484`), not the OSD data path.
The toast therefore reports success in exactly the failure state of #311.

### 2.3 `watchConnected` flag is meaningless for BLE2

`app/src/main/java/uk/org/openseizuredetector/datasource/SdDataSource.java:407`
sets `mSdData.watchConnected = true` unconditionally in `getStatus()`.
Only Pebble/Network datasources ever set it false. The startup
`WatchConnectedOk` indicator cannot distinguish a healthy link from a
silent one.

### 2.4 Stale `haveData` / `haveSettings` can survive a device switch

`SdServer.onStartCommand():537-587,661` stops the old datasource and creates
a new `SdDataSourceBLE2`, but `SdServer.mSdData` (`:1575-1577`, assigned only
in `onSdDataReceived` / `onSdDataFault`) is not reset.

If the service process is reused rather than destroyed, flags from the old
watch mask the new-watch failure. `SdDataSourceBLE2` only sets
`haveSettings=true` on battery notification (`:1316`) and `haveData` via
`doAnalysis()` after a full 125-sample burst – correct behaviour, but fragile
if a stale `true` persists.

### 2.5 `MainActivity2` has no data-health guard

`MainActivity2.java:236-264`: if the server runs it just binds (or starts +
binds). A silent connection shows a live-looking UI.
`FragmentCommon.java:117` already computes `dataTimeMillis` staleness for
display, but nothing routes back to `StartupActivity`.

### 2.6 Restart timing race

BLE-device change path (`activity/settings/PrefActivity.java:102-116,387-390,
445-451` -> `OsdUtil.shutdownApp():678-732`, 200 ms + 1500 ms delayed
stop/start) races with the early-exit: if `StartupActivity` launches before
`stopService`/`onDestroy` completes, `isServerRunning()` is still true and the
UI jumps to `Main` on the dying service.

Basic/advanced mode handling (steps 3-4) restarted correctly and is treated as
a red herring, not causal.

## 3. Watch-app side (probable stall, not proven without logs)

V0.7 -> V0.9 delta:

- Advertising self-heal (`NimbleController.cpp:ResetConnectionState`,
  `StartAdvertising` return-code handling, `SystemTask.cpp` ~1 s advertising
  watchdog).
- `MotionService.cpp:OnNewMotionValues` rework: MTU-sized `notify_custom`,
  `lastMotionValues` snapshot, mbuf-leak fix.
- BMA421 FIFO handling changes.

Time updating while OSD data/settings never arrive fits: link up, CTS works,
but OSD discovery/subscribe/notify never delivers. Reboot fixing it points at
watch BLE state rather than phone prefs.

Note V0.9's watchdog only covers **advertising while disconnected** – there is
no recovery for **connected-but-silent** (notify queue wedged,
`motionNotifyFailCount` climbing silently).

Confirm with `BLE2DIAG` syslog before changing firmware: `STATE-DUMP`,
`onConnectedPeripheral` with no following `acc burst #`,
`CONNECTED-BUT-SILENT`, `SCAN-STALLED` / `SCAN-DEAD`, `ZOMBIE CALLBACK`, and
whether `onServicesDiscovered` found the OSD service.

## 4. Recommended phone changes (for V5.1 milestone)

1. Gate the early-exit on health: only skip `StartupActivity` if the service
   runs **and** `haveData && haveSettings && dataTimeMillis < ~15 s old`.
   Otherwise stop the service and run the full startup sequence.
   Touches `StartupActivity.java:175-182`.
2. Fix toasts: `onConnectedPeripheral` -> `Watch connected (waiting for
   data)`; toast `Watch data flowing` only on first acc burst.
   `SdDataSourceBLE2.java:898-931,1289`.
3. Make `watchConnected` real for BLE2: drive it from
   `mConnectionState == CONNECTED && mServicesDiscovered`, clear on
   disconnect/teardown. Fixes `SdDataSource.java:407`.
4. Reset `mSdData.haveData / haveSettings / dataTimeMillis` on
   `SdServer.onStartCommand` datasource switch and on `SdDataSource.start()`,
   and log old vs new `BLE_Device_Addr` on BLE2 `start()`.
5. Add stale-data redirect in `MainActivity2.onStart / onResume`: if bound and
   `dataTimeMillis` is older than `FaultTimerPeriod + margin`, route to
   `StartupActivity` instead of showing dead tabs.
6. Optional: surface BLE2 supervisor state (`CONNECTED-BUT-SILENT`,
   `CONNECT-STALLED`) as `faultCause` so the existing `SdServer` fault-restart
   fires visibly.

## 5. Recommended watch changes

1. Add connected-but-silent watchdog: if connected and `motionNotifyFailCount`
   grows or no successful notify for ~60 s, disconnect / restart advertising
   (mirror the existing advertising watchdog).
2. Expose `motionNotifyFailCount` + `lastMotionValuesCount` for diagnostics
   (log or readable characteristic).
3. Audit `requestMtu(185)` / `requestConnectionPriority(HIGH)` /
   `setPreferredPhy(LE_CODED)` ordering in `onServicesDiscovered` – if any
   stalls subscription on some phones, defer until after `setNotify` succeeds.

Minimal fix for #311 is phone items 1-4; items 5-6 and the watch watchdog
prevent the next silent dead-UI recurrence.

## 6. Key file references

- `app/src/main/java/uk/org/openseizuredetector/activity/startup/StartupActivity.java:175-182,361-367,680-737,742-778`
- `app/src/main/java/uk/org/openseizuredetector/datasource/SdDataSourceBLE2.java:484,898-931,1289,1316`
- `app/src/main/java/uk/org/openseizuredetector/datasource/SdDataSource.java:119-167,366,407`
- `app/src/main/java/uk/org/openseizuredetector/SdServer.java:537-587,661,1575-1577`
- `app/src/main/java/uk/org/openseizuredetector/activity/settings/PrefActivity.java:102-116,387-390,445-451`
- `app/src/main/java/uk/org/openseizuredetector/activity/main/MainActivity2.java:236-264`
- `app/src/main/java/uk/org/openseizuredetector/activity/main/FragmentCommon.java:117`
- `app/src/main/java/uk/org/openseizuredetector/client/SdServiceConnection.java:74-113`
- `app/src/main/java/uk/org/openseizuredetector/utils/OsdUtil.java:199-226,678-732`
- `PineTimeSD: src/components/ble/NimbleController.cpp, src/components/ble/MotionService.cpp, src/systemtask/SystemTask.cpp`

## 7. Follow-up – force-stop question (no syslog available)

Method used was launcher long-press -> App info -> Force stop, i.e. a real
force-stop (same as Settings -> Apps -> Force stop). Production-device syslog
is unavailable, so the entry path cannot be confirmed from logs.

Revised assessment (corrected – launcher entry confirmed, no notification
visible): entry was via the launcher, i.e. through `StartupActivity`, not via
recents or the notification (whose tap targets `MainActivity2` at
`SdServer.java:1142-1146`). After a genuine force-stop the service should be
dead, so the `onCreate` early-exit at `StartupActivity.java:175-182` should
not have fired – and the `serverStatusRunnable` allOk path
(`StartupActivity.java:742-778`) requires `haveData` + `haveSettings` +
bound, which a fresh wedged service cannot satisfy. Since the skip was still
observed, the remaining explanations are: (a) `isServerRunning()`
(`OsdUtil.java:169-194`, deprecated `getRunningServices()`) returned a
false-positive – e.g. a dying/restarting service record or OEM quirk; note
"no notification visible" does not prove the service dead, since Android 13+
allows dismissing foreground notifications and `SdServer` only re-posts on a
15 s interval; or (b) the force-stop did not fully complete before relaunch.
This cannot be settled without logs from the production device.

Cross-process note: an in-app hung BLE thread cannot outlive a genuine
force-stop – force-stop SIGKILLs the whole process, so all app threads,
Handlers, Timers and blessed callbacks die with it, and the relaunch is a new
VM with fresh statics. What can survive is state outside the app process:
(a) the phone's system Bluetooth stack / controller link state, and (b) the
watch firmware state. Phone reboot alone did not fix #311 while watch reboot
did, which implicates (b) over (a) and rules out a resurrecting app thread
(which would more likely have produced a crash report than a silent hang).

Action: gate `MainActivity2` entry on the same health check as
`StartupActivity` (recent `dataTimeMillis`, `haveData`, `haveSettings`);
do not rely on syslog confirmation from the production device.
