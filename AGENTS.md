# AGENTS.md

Guidance for coding agents working on this repository. User-facing documentation lives in
`README.md`.

## Commands

```sh
./gradlew assembleDebug                      # build
./gradlew testDebugUnitTest                  # JVM unit tests
./gradlew lint                               # Android lint, must report no errors
./gradlew assembleDebug testDebugUnitTest lint   # what must pass before a change is done
```

Gradle needs JDK 17+ (AGP requirement). Point `JAVA_HOME` (or `-Dorg.gradle.java.home=…`) at a
suitable JDK in your shell; do not commit a JDK path. `local.properties` holds `sdk.dir` and is not
committed.

## Releasing

1. Set `versionName` (MAJOR.MINOR.PATCH) and `versionCode` (= MAJOR·10000 + MINOR·100 + PATCH) in
   `app/build.gradle.kts`, and write `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`
   (at most 500 bytes).
2. `scripts/check-release.sh vX.Y.Z` must pass; commit.
3. Push the tag `vX.Y.Z`. `.github/workflows/release.yml` checks it again, builds and signs the APK
   with the `OMA_*` repository secrets, verifies the signing certificate and publishes the GitHub
   release. Never sign with any other key: the certificate SHA-256 is pinned in the workflow and the
   README.

## Layout

Single Gradle module `:app`, package `io.github.alexbarcelo.openmobilealerts`. Versions live only in
`gradle/libs.versions.toml`. Room schemas are exported to `app/schemas/` and must be committed.

| Package | Responsibility |
|---|---|
| `protocol` | Push payload models and `OmaParser` (JSON → `OmaMessage`). No Android dependencies. |
| `push` | `OmaPushService` (UnifiedPush `PushService`; instance name = profile id) and `RegistrationManager` (UnifiedPush register with the bridge VAPID key, bridge device registration). |
| `alerts` | Room database (`profiles`, `profile_state`, `alerts`), `AlertRepository` (apply pushes, reconcile), `ProfileRepository`. |
| `notify` | `AlertNotifier`: channels, posting/cancelling, group summaries, stable ids (`NotificationIds`). |
| `heartbeat` | `BridgeCheckMonitor` (periodic bridge check: renew registration, request a heartbeat push, deadline on `AlarmManager.setAndAllowWhileIdle`; Watchdog state from heartbeats; pipeline notification), `CheckPolicy` and `BridgeLeasePolicy` (pure), deadline and boot receivers. |
| `connection` | `ConnectionPolicy` (pure mode logic: the mode gates the internal URL only) and `ConnectionResolver` (network snapshot, probing, fallback, browser URL). |
| `setup` | `SetupLink`: parser of the bridge's `openmobilealerts://setup?v=1&token=…[&external=…][&internal=…]` QR/deep link (pure). |
| `api` | OkHttp clients for Alertmanager API v2 and the bridge device API. |
| `sync` | `SyncEngine` (pull path), `SyncWorker` and `SyncScheduler` (WorkManager). |
| `settings` | DataStore-backed app settings. |
| `ui` | Compose screens, one subpackage per area; `OmaApp` holds navigation. |

`AppContainer` wires everything by hand (no DI framework); `OmaApplication.container` is the single
instance.

## Protocol

The wire protocol (push payload and bridge HTTP API) is owned by the bridge project and specified in
<https://github.com/alexbarcelo/openmobilealerts-bridge/blob/main/docs/protocol.md>. Do not change
field names or semantics here; change the specification there first. Keep `OmaParser` tolerant:
unknown fields are ignored, and messages with an unknown `v` are dropped without error.

## Invariants

- **Idempotent, ordered apply.** Alerts are keyed by (profile id, fingerprint). Each row stores the
  `sent` (epoch ms) of the last applied update; an update whose `sent` is not newer is ignored.
  Duplicate and out-of-order pushes must stay harmless. Each message is applied on its own; parts
  are never reassembled.
- **Reconcile against a snapshot time.** `AlertRepository.reconcile` receives the time taken *before*
  the Alertmanager request. Rows it touches get that time as `lastSent`, and rows with a newer
  `lastSent` are left alone, so pushes and syncs cannot undo each other.
- **Watchdog alerts are not alerts.** Heartbeats carry no items. The bridge sends them on request
  (`hb.reason: request`), on (re)registration (`register`) and when its Watchdog evaluation changes
  (`change`); there are no periodic heartbeats since 0.3. They carry the Watchdog state the bridge
  evaluated (`hb.wd.st`: `firing`, `silent`, `resolved`, `unknown`), which the app uses as is (no
  local grace factor). The Watchdog fingerprints in `hb.wd.fps` are recorded and excluded from
  reconciliation.
- **The bridge check is phone-initiated.** Every `bridgeCheckInterval` the app registers with the
  bridge and requests a heartbeat push (`POST /api/v1/devices/{id}/heartbeat`). *Any* heartbeat
  received while one is awaited completes the check (pending heartbeats coalesce at the bridge and
  push server, so `req` is not matched). A missed heartbeat is retried once before `PUSH_FAILED`;
  network failures must span 15 minutes before `BRIDGE_UNREACHABLE`; refusals (401/403/…) are
  `BRIDGE_REJECTED` at once. A check the connection mode cannot run stays due, without alarming.
  `CheckPolicy` holds these rules; keep them there.
- **Stable identities.** Profile id (also the UnifiedPush instance) and bridge device id are UUIDs
  generated once and never changed. Notification ids are hashes of (profile, fingerprint); see
  `NotificationIds`.
- **Bridge registrations are leases.** The bridge keeps them in memory only and forgets them when
  they expire or the bridge restarts (protocol §4.3.1). Registering is an idempotent upsert: never
  skip it because `isBridgeRegistered` is true. The app registers on endpoint change and at every
  check unconditionally, on every sync unless the same endpoint was registered less than 10 minutes
  ago (`BridgeLeasePolicy.shouldRegisterOnSync`), and from `BridgeCheckMonitor.onHeartbeat` once
  half the lease passed.
- **Pull path is optional.** Nothing in the push path may depend on reaching Alertmanager or the
  bridge. Network failures on the pull path are recorded in `profile_state` and retried on the next
  sync, never thrown at the user.
- **Profile config vs. runtime state.** The editor writes `profiles`; push, sync and heartbeat code
  write `profile_state` via `ProfileRepository.updateState`. Do not mix them.
- **F-Droid compatible.** No Google Play Services, Firebase or other proprietary dependencies; only
  the `google()` and `mavenCentral()` repositories.
- **Reproducible release builds.** The unsigned release APK must be byte-identical across machines
  and checkout paths: no timestamps, git metadata or build-machine values in the build, and
  `versionCode`/`versionName` stay literals in `app/build.gradle.kts` (F-Droid reads them there).
  Signing comes only from the `OMA_*` environment variables.

## Conventions

- Kotlin official code style, trailing commas, no wildcard imports.
- Setup QR scanning uses `zxing-android-embedded` + `zxing:core` (Apache-2.0, no Google Play
  Services); never ML Kit. Scans use `MIXED_SCAN` so QR codes printed inverted on dark terminals
  decode too.
- UI uses stock Material 3 components; settings-like screens use ComposePreference
  (`me.zhanghai.compose.preference`). Do not build custom widget frameworks.
- All user-visible text in `res/values/strings.xml`.
- Business logic that can be tested on the JVM stays free of Android types (see `protocol`,
  `ConnectionPolicy`, `HeartbeatPolicy`, `BridgeLeasePolicy`, and `AlertRepository` and
  `HeartbeatMonitor` with fakes in tests).
- Bump the Room database version and add a migration for every schema change.
