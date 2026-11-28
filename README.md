# OpenMobileAlerts

Android notifications for [Prometheus Alertmanager](https://prometheus.io/docs/alerting/latest/alertmanager/),
processed through a custom bridge ([OpenMobileAlerts-bridge](https://github.com/alexbarcelo/OpenMobileAlerts-bridge)),
and delivered over [UnifiedPush](https://unifiedpush.org/). Free software, no Google services.

- **Alerts as notifications.** Firing alerts show up as notifications, with one channel per
  severity (`critical`, `warning`, everything else) so you can choose sound and importance for each.
  When an alert resolves, its notification disappears and the alert stays in the history.
- **Dead man's switch.** The bridge sends a heartbeat at a fixed interval, reporting whether your
  monitoring's always-firing `Watchdog` alert still arrives. If something breaks, you get a
  persistent alarm saying which part, so a silent phone really means "nothing is wrong" and not
  "the pipeline is broken".
- **Sync with Alertmanager.** When the phone can reach Alertmanager, the app compares its list with
  the active alerts there and fixes anything a lost push left behind.
- **Silences.** Silence an alert from its detail screen for a chosen duration.
- **Several servers**, each with its own URLs, credentials and connection rules.

## How it works

Alertmanager sends its notifications to the
[OpenMobileAlerts bridge](https://github.com/alexbarcelo/openmobilealerts-bridge), a small service
running next to it. The bridge encrypts them and sends them as Web Push messages to your UnifiedPush
distributor, which wakes up the app. The phone never needs to reach Alertmanager to get notified.

Reaching Alertmanager directly (on your LAN, over a VPN or through a public URL) is optional. It is
used to catch up on missed pushes and to create silences. The phone does need to reach the bridge
from time to time to keep its registration alive (see [Bridge registration](#bridge-registration)).

## Requirements

- Android 8.0 or newer.
- A UnifiedPush distributor app on the phone, for example [ntfy](https://ntfy.sh/),
  NextPush or Sunup. See the [list of distributors](https://unifiedpush.org/users/distributors/).
- The OpenMobileAlerts bridge deployed next to Alertmanager, with Alertmanager and Prometheus
  configured as described in the
  [bridge documentation](https://github.com/alexbarcelo/openmobilealerts-bridge). Have its URL and API
  token at hand.

## Installing

Download the APK from the [GitHub releases](https://github.com/alexbarcelo/openmobilealerts/releases),
or add `https://github.com/alexbarcelo/openmobilealerts` to [Obtainium](https://obtainium.imranr.dev/)
to get updates automatically.

Releases are signed with this certificate (SHA-256):

```
cd:bf:15:0c:10:22:53:13:bf:04:c9:53:2f:65:3c:c0:95:38:a3:30:b5:01:15:be:e7:10:79:6f:75:f5:2c:cf
```

Check a downloaded APK with `apksigner verify --print-certs openmobilealerts-vX.Y.Z.apk`.

## Setting up the phone

1. Install a UnifiedPush distributor and complete its own setup.
2. Install OpenMobileAlerts and open it. A setup checklist guides you through the next steps.
3. **Allow notifications.**
4. **Choose the distributor** that should deliver pushes to this app.
5. **Add your server:**
   - *Name*: how the server appears in the app and in notifications.
   - *Alertmanager internal / external URL*: for example `http://alertmanager.lan:9093` and
     `https://alertmanager.example.org`. Either may be empty. Pick the authentication your
     Alertmanager expects (none, basic or bearer token).
   - *Bridge internal / external URL* and *API token*: used to fetch the bridge key and register
     this phone. At least one URL must be reachable while you set things up.
   - *Connection mode*: when the app may contact your servers directly.

     | Mode | Behaviour |
     |---|---|
     | Automatic | Quickly checks the internal URL when not on mobile data, then the external one. |
     | Wi-Fi only | Only on Wi-Fi or Ethernet. |
     | VPN only | Only while a VPN is active. |
     | Always | Tries the internal URL, then the external one, on any network. |

     Pushes arrive regardless of this setting; it only affects sync, silences and registration.
6. **Send a test push.** A *Test notification received* notification confirms that the whole push
   path works.

The **Status** tab shows, per server, whether push registration and bridge registration succeeded
(and when the bridge registration expires), the bridge heartbeat and the `Watchdog` state. Problems such as a missing distributor or disabled notifications are shown
there as well.

## Heartbeat

The bridge sends the phone a heartbeat every 15 minutes (bridge default). Each heartbeat also says
when the bridge last received your Prometheus's always-firing alert (commonly called `Watchdog`),
which Alertmanager re-sends about every 15 minutes with the recommended route. Together they show
that Prometheus, Alertmanager, the bridge, the push server and the distributor all work.

- Until the first heartbeat arrives, the server shows *Waiting for first heartbeat* and nothing is
  monitored.
- After each heartbeat, the app arms an alarm at *interval × grace factor*. The grace factor is 4 by
  default and can be changed per server, so with the defaults you are alarmed about **one hour**
  after something breaks.
- No heartbeat in time: **Lost contact with &lt;server&gt;** (bridge, push server, distributor or
  the phone's connection, or the bridge restarted and forgot this phone). While contact is lost the
  app registers with the bridge again every heartbeat interval; see below.
- Heartbeats arrive, but the `Watchdog` is older than its interval × grace factor: **Alertmanager
  silent** (Alertmanager down, or no longer delivering to the bridge).
- The `Watchdog` resolved: Prometheus stopped evaluating rules. The bridge reports it right away and
  the app alarms immediately with **Prometheus not reporting**.
- A heartbeat reporting everything OK clears the alarm. Alarms survive reboots and app updates.

Android may delay the alarm by a few minutes while the phone is idle. Exempting the app (and your
distributor) from battery optimisation makes delivery more reliable.

## Bridge registration

The bridge keeps no state on disk. A phone's registration is a lease (72 hours by bridge default)
that the bridge forgets when it runs out or when the bridge restarts. The app renews it:

- on every sync (every 15 minutes when Android allows it), on app start, after a reboot and after an
  app update;
- whenever a heartbeat arrives and half of the lease has passed;
- as soon as contact is lost, and again every heartbeat interval while it stays lost.

The bridge answers a new registration with an immediate heartbeat, so contact is restored, and the
alarm cleared, right after the bridge restarts and the phone registers again. Alerts pushed in the
meantime are not queued for the phone. With Alertmanager access configured, the app reconciles them
as soon as contact is back. Without it, firing alerts come back on Alertmanager's `repeat_interval`,
but an alert that resolved in the gap stays shown until it fires and resolves again, or you dismiss
it.

## Privacy

The app talks only to the servers you configure and to your distributor. It needs no location
permission and contains no analytics or proprietary libraries. Credentials are stored in the app's
private storage and are excluded from backups.

## Building

Requirements: JDK 17 or newer and the Android SDK (set `sdk.dir` in `local.properties` or
`ANDROID_HOME`).

```sh
./gradlew assembleDebug          # app/build/outputs/apk/debug/
./gradlew testDebugUnitTest lint
./gradlew assembleRelease        # unsigned release APK
```

Release builds are reproducible: building the same tag with the same JDK gives a byte-identical
unsigned APK, so F-Droid can verify and ship the APK published on GitHub. To sign locally, set
`OMA_KEYSTORE` (path), `OMA_KEYSTORE_PASSWORD`, `OMA_KEY_ALIAS` and `OMA_KEY_PASSWORD` before
`assembleRelease`; without them the APK stays unsigned.

The debug build installs next to a release build (application id suffix `.debug`).

## License

Copyright © the OpenMobileAlerts contributors.

This program is free software: you can redistribute it and/or modify it under the terms of the GNU
General Public License as published by the Free Software Foundation, either version 3 of the
License, or (at your option) any later version. See [LICENSE](LICENSE).
