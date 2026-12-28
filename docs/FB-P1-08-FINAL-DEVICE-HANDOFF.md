# FB-P1-08 — Final short device handoff (GATE F remains FAIL)

**Current status:** `FB-P1-08` remains OPEN and Gate F remains FAIL. This document establishes no current Gate F device-acceptance protocol or physical-device authorization.

**Historical recipe scope:** Redmi Note 13 Pro 5G / Android 16 / HyperOS, Domestic channel, v1.1.0 supported-scope only. The device-specific steps below preserve an older test plan; they are **not** a current Redmi requirement or evidence of success.

## Candidate update — 2026-12-28

The current implementation reconciles usage against the targets captured at rest start, checks the interval up to native confirmation, retries interrupted cancellations by session ID and preserves manual rest when monitoring is paused. See [testing evidence](TESTING.md) for exact build identities and scope. These changes do not establish the cause of the historical Redmi failure. The device-specific instructions below remain historical. Do not expand the sanitized diagnostic export.

The current trial rebuilds foreground detection after a clock rollback, checks for stalled usage and failed checkpoints, and binds a fresh restart from a blocker to the interrupted session. [Trial 15 on Android 13](TESTING.md#android-13-人工停顿复查) caught the interrupted rest after a deliberate process pause spanning at least 33 seconds of clock use. [Android 16](TESTING.md#第-15-版计时与后台检查) also showed a session-matched interruption. These isolated emulator checks cannot reconstruct the missing Redmi timeline or certify OEM scheduling. No timed soak or loan of a daily phone is requested.

## Acceptance policy update — 2026-10-25

The product owner removed the fixed 24-hour acceptance prerequisite (`FIXED_24H_ACCEPTANCE=NOT_REQUIRED`); stability feedback now comes from everyday use without a minimum duration. Historical `NOT_EXECUTED` records remain unchanged and are not PASS. The Redmi-specific procedure and 24-hour wording below are historical only: neither a Redmi loan nor a timed soak is a current prerequisite. Any future device test requires separate owner authorization, must use a candidate that actually supports the selected device, and must record the exact device, OS and source-bound build; no particular model or minimum duration is prescribed here. The current vivo/iQOO runtime rejection is not a successful compatibility test. `FB-P1-08` remains OPEN and Gate F remains FAIL for the unresolved real failure; see [current acceptance scope](RELEASE.md).

## Current applicability — 2026-10-25

**HISTORICAL_RECIPE / CURRENT_DIAGNOSTIC_CONTRACT_NOT_READY.** Sections 0–4 preserve the 2026-10-10 PR #29 recipe; they are not an executable acceptance protocol for the current master or PR #29 integration candidate. PR #31 has merged. The in-app `getDiagnostics()` bridge returns on-device `runtimeTracking`, which can include `restCheatEvidence`; the visible diagnostics page shows only selected health summaries. The sanitized `shareDiagnostics()` output uses an explicit allowlist and **excludes the entire `runtimeTracking` object**. Therefore the historical recipe cannot collect its detailed counters through the current visible page or shared JSON. Counter implementation and deterministic tests do not prove device behavior.

Do not run the historical recipe expecting `runtimeTracking.restCheatEvidence` in the shared export, infer zero observations from absent fields, or widen the diagnostic sharing allowlist to satisfy the recipe. A future device run first needs a source-bound, privacy-reviewed way to observe the required fields without expanding user-shared diagnostics. Use only verified current fields and report missing evidence as `INCONCLUSIVE` / `NOT_EXECUTED`. Full local data export is broader and is not a substitute for sanitized diagnostics.

This document records the connected device as vivo V2073A / Android 13 / OriginOS 3. v1.1.0 explicitly does not support vivo/iQOO runtime protection, so this device cannot provide a supported-scope Gate F device PASS. A Play Debug install attempt returned the literal error `INSTALL_FAILED_ABORTED: User rejected permissions`; installation did not complete. The app was not launched, permissions were not changed, the existing `com.flowbreak.app.cn` app was untouched, and the message does not establish whether the user, system, or installer rejected the attempt. PR #42 has merged; PR #29 remains a separate engineering change and does not certify device behavior. The fixed-duration prerequisite was removed on 2026-10-25; see the acceptance update above.

## 0. Historical no-phone work prepared (2026-10-10)

- PR #29: native REST UI reconciliation; asynchronous BEGIN_REST acknowledgment; passive, package-free native anti-cheat diagnostic counters and persisted REST status; deterministic Robolectric UsageEvents integration tests for approximately 33 seconds of Bilibili foreground usage.
- PR #31: patched Capacitor 8.4.3 security upgrade; subsequently merged with CI evidence recorded in the repository history.
- Validation-only PR #32 was a historical PR #29 + PR #31 dependency-validation branch. **Its CI success was not Gate F device approval.**
- Historical UI path: Profile → 效果验证与运行诊断 → 导出脱敏诊断. The old PR #29 candidate's plugin API was `shareDiagnostics()`; do not assume its historical fields are in the current allowlisted export.
- **Never treat** `assemblePlayDebugAndroidTest` as executed instrumentation tests; it only assembles an APK.

## 1. Historical preconditions for an eventual true-device run

The following recipe preserved an earlier Redmi/Xiaomi test plan and is not a current model requirement or authorization. If the owner separately authorizes a future device session, use the actual device selected for that session only when the current candidate supports it; record its model, OS and source-bound package. No fixed device model or timed soak is required by the current acceptance policy.

Do not use the currently connected vivo V2073A for supported-scope protection testing. The historical procedure assumed booking a short slot on a supported Redmi/Xiaomi device; that is not a current model restriction. Any new owner-authorized device test follows the current acceptance policy above and uses a candidate that supports the selected device:

1. Confirm the *exact approved source commit* and recorded CI run, including PR #29 changes and patched Capacitor dependencies. Verify `sourceGitSha` / artifact-manifest, APK web-asset provenance, binary version and package identity all refer to that source. A PR32 **unsigned** artifact is not installable as a production replacement.
2. **Historical production-signing step; not an authorization.** Any future use of the final production signing identity requires explicit owner approval and the then-current Gate G/release authorization. Only after that approval may an authorized operator sign the Domestic APK and verify its certificate SHA-256 with `apksigner verify --print-certs` against both the already-installed application's certificate and the repository's signing allowlist. This handoff does not authorize signing; never upload the key, passwords, recovery archive, or signing environment to this repo, chats or a public CI job.
3. Check installed versionCode and new versionCode; use a legitimate non-downgrading, same-package replacement. Preserve Room and SharedPreferences. **Do not** `adb uninstall`, `pm clear`, `adb install -r -d`, or change user permissions/security/target-app configuration to make a test pass.
4. Keep raw local device evidence outside GitHub. Only include minimized redacted diagnostic fields and observed state transitions in an issue comment.

If any precondition fails, result = `NOT_EXECUTED`, not PASS.

## 2. Historical short, user-authorized device session

Record the device time and APK SHA/certificate. Note the existing list of selected target apps, particularly whether `tv.danmaku.bili` is present. Confirm Usage Access, overlay permissions and service/runtime health without changing them.

1. Open FlowBreak, begin a *verified* native REST session; only count the test once `state == RESTING`, `persistedBlockState == RESTING` and `persistedRestSessionPresent == true`.
2. Capture a baseline sanitized diagnostics export and the REST countdown (timestamps).
3. While still resting, open Bilibili as the actual foreground app for **at least 15 seconds** (33 seconds can be used to reproduce the original failure). Return to FlowBreak and immediately capture the visible state and a new sanitized diagnostics export.
4. For cumulative behavior, perform a *fresh* rest: target app → safe non-target foreground for a real interval → target app again, totaling more than 5 seconds of target-foreground observations. Record the observed native cancellation and export, not merely the UI countdown.
5. Recheck prior Gate F scenarios (screen off, keyguard, safe non-target interval, Usage Access fail-closed) only if required by the separately authorized current test plan. **Historical acceptance text (superseded 2026-10-25):** the earlier plan described a 24-hour stability PASS based on real elapsed, device-backed evidence. A fixed-duration soak is no longer a current acceptance criterion; historical `NOT_EXECUTED` remains unchanged, and automated CI still cannot establish device behavior.

The run may be split into separately documented device sessions rather than monopolizing the user's phone. Stop immediately if the user needs the device or any installation/permission check cannot be satisfied.

## 3. Historical evidence interpretation (not the current export schema)

The historical PR #29 candidate export was expected to include `state`, `persistedBlockState`, `persistedRestSessionPresent`, `serviceAlive`, `monitoringEnabled`, `targetCount` and `runtimeTracking`. This is **not** the current sanitized export schema.

Within `runtimeTracking`, inspect:
- `tickCount`, `monitorThreadAlive`, `heartbeatFresh`, `scheduler`, `lastLiveUsageQuerySucceeded`: was the monitor actually running reliably?
- `runtimeTargetsMatchPersisted`, `reasonCounters.foregroundInRuntimeTargetTickCount`, `reasonCounters.classifierFalseForegroundInRuntimeTargetCount`: was Bilibili in the real runtime target set and actually classified?
- `restCheatEvidence.sessionObservations`, `sessionPausedObservations`, `sessionTargetObservations`, `lastForegroundInTargets`, `lastIsTarget`: did the *paused vs active* REST inspection path see it?
- `restCheatEvidence.lastAccumulatedMs`, `maxAccumulatedMs`, `thresholdMs` (expected 5000), `sessionHistoricalReplayMs`: did cumulative verified time reach the threshold?
- `restCheatEvidence.cancellationCount`, `lastCancelledAccumulatedMs`, `lastCancellationAt`: did the native cancel path run?

Use **changes relative to the baseline** to avoid accidentally attributing an older session's lifetime cancellation counter to the current run. This diagnostic is in-memory process-local, not a persistent forensic journal; if the process is restarted, record that as an integrity/liveness event rather than claiming that zero counters prove no prior cancellation.

| Observation | Next owner / action |
| --- | --- |
| Missing/stale monitoring ticks or unsuccessful UsageEvents query | Monitor lifecycle / Android scheduler / usage permissions; don't accuse tracker |
| Healthy ticks but Bilibili not recognized or runtime targets differ | ForegroundUsageDetector / target snapshot / configuration |
| Foreground belongs to runtime targets but target classifier false | TargetAppClassifier / channel-specific branch |
| Repeated target observations but cumulative stays below 5000 | Observation timestamps, paused/normal path and execution gaps |
| Cumulative reaches 5000, cancellation count does not advance, REST remains persisted | RestCheatReplay → BlockStateMachine → Service cancellation integration |
| Native cancellation advances and persisted state leaves RESTING, but old countdown is visible | WebView REST UI and resume reconciliation |
| Data unavailable, test not signed with approved key, or results ambiguous | `INCONCLUSIVE`; collect a second short run, **never PASS by inference** |

## 4. Historical release decision

After actual device revalidation, attach a signed-source SHA, exact installed binary SHA-256 and certificate comparison, minimized diagnostic deltas, short timeline and scenario-by-scenario PASS/FAIL/NOT_EXECUTED table to Issue #28. **Only with real accepted evidence** may the release commander reconsider `FB-P1-08` and GATE F. Do not merge PR #29, publish to a store, or declare GATE F complete based on this handoff or Android JVM/CI tests.

The decision recorded on 2026-10-10 was `GATE_F=FAIL`, `PR29_MERGE=WAIT_FOR_COMMANDER`, `PRODUCTION_RELEASE=NOT_APPROVED`. Current engineering PR status is separate; the live acceptance scope is in `RELEASE.md`. The fixed-duration prerequisite was removed on 2026-10-25, not executed or passed; the unresolved real failure and its core-scenario revalidation remain open.
