# OpenMobileAlerts

Android notifications for [Prometheus Alertmanager](https://prometheus.io/docs/alerting/latest/alertmanager/),
processed through a custom bridge ([OpenMobileAlerts-bridge](https://github.com/alexbarcelo/OpenMobileAlerts-bridge)),
and delivered over [UnifiedPush](https://unifiedpush.org/). Free software, no Google services.

- **Alerts as notifications.** Firing alerts show up as notifications, with one channel per
  severity (`critical`, `warning`, everything else) so you can choose sound and importance for each.
  When an alert resolves, its notification disappears and the alert stays in the history.
- **Pipeline monitoring.** The bridge watches your monitoring's always-firing `Watchdog` alert and
  pushes a warning as soon as Alertmanager or Prometheus stops reporting. The app checks the bridge
  and the push path itself at an interval you choose. If something breaks, you get a persistent
  notification saying which part, so a silent phone really means "nothing is wrong" and not "the
  pipeline is broken".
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
used to catch up on missed pushes, to create silences and to open alerts in a browser. The phone
does need to reach the bridge from time to time, to keep its registration alive and to check the
push path (see [Monitoring](#monitoring) and [Bridge registration](#bridge-registration)).

**Version compatibility:** app 0.3 needs bridge 0.3 or newer (the bridge no longer sends periodic
heartbeats; the app checks the bridge instead).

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
   - *Bridge internal / external URL* and *API token*: used to fetch the bridge key, register this
     phone and check the bridge. At least one URL must be reachable while you set things up.
     **Scan setup QR code** fills them in from the QR code the bridge prints at start-up (or with
     `omabridge qr`); **Paste setup link** accepts the same `openmobilealerts://setup?…` link as
     text, and opening such a link on the phone starts a new server with it. If the bridge has no
     URL configured, the code carries only the API token and you type the URL. Nothing is saved
     until you tap save.
   - *Internal URLs reachable* (connection mode): when the **internal** URLs may be used. External
     URLs are used on any network, after the internal one when both are set. A server may have
     only an internal or only an external URL.

     | Mode | Internal URL used |
     |---|---|
     | Auto-detect | When not on mobile data, or a VPN is active; probed quickly first. |
     | Only on Wi-Fi or Ethernet | On Wi-Fi or Ethernet. |
     | Only over VPN | While a VPN is active. |
     | Always | On any network. |

     With only an internal URL, the server is not contacted when the mode does not allow it. Pushes
     arrive regardless of this setting; it only affects sync, silences, links, registration and
     bridge checks.
   - *Check the bridge*: every 1 hour, 4 hours, 8 hours (default), 1 day, 2 days, 4 days or 1 week.
6. **Send a test push.** A *Test notification received* notification confirms that the whole push
   path works.

The **Status** tab shows, per server, whether push registration and bridge registration succeeded
(and when the bridge registration expires), the last bridge check (with **Check now**) and the
`Watchdog` state. Problems such as a missing distributor or disabled notifications are shown there
as well.

Alert details have **Open in Alertmanager** (the Alertmanager web UI filtered to the alert, using
the URL the connection mode allows), **Open source (Prometheus)** for alerts seen through sync, and
tappable links for annotations such as `runbook_url`. They open in your browser.

## Monitoring

Two mechanisms show that Prometheus, Alertmanager, the bridge, the push server and the distributor
all work.

**Watchdog, evaluated by the bridge.** Your Prometheus has an always-firing alert (commonly called
`Watchdog`) that Alertmanager re-sends about every 15 minutes. The bridge tracks it and pushes a
heartbeat to every phone as soon as its state changes:

- not received within the bridge's `watchdog.timeout` (1 hour by default): **Alertmanager down for
  &lt;server&gt;** (Alertmanager down, or no longer delivering to the bridge);
- resolved (Prometheus stopped evaluating rules): **Prometheus not reporting for &lt;server&gt;**;
- received again: the notification clears.

**Bridge check, by the app.** At the chosen interval (8 hours by default), and right after you save
a server, the app renews its registration with the bridge and asks it for a heartbeat push:

- the heartbeat arrives within 10 minutes: OK;
- it does not, twice in a row: **Push notifications from &lt;server&gt; are not arriving** (push
  server, distributor, or the bridge's delivery);
- the bridge cannot be reached for 15 minutes although the connection mode allows it: **Bridge
  &lt;server&gt; unreachable**;
- the bridge refuses the request (API token, proxy): **Bridge &lt;server&gt; refused this phone**.

While a problem lasts, the app checks again every hour (or every interval, if shorter). When the
connection mode allows no bridge URL (for example *Only over VPN* without a VPN), the check waits
until it does; the Status tab says so but no notification is raised.

A bridge that is down entirely cannot push anything, so the phone notices only at its next check.
For faster detection, let the bridge ping an external monitor such as healthchecks.io (see the
bridge documentation). Notifications survive reboots and app updates. Android may delay checks by a
few minutes while the phone is idle; exempting the app (and your distributor) from battery
optimisation makes delivery more reliable.

## Bridge registration

The bridge keeps no state on disk. A phone's registration is a lease (14 days by bridge default)
that the bridge forgets when it runs out or when the bridge restarts. The app renews it:

- on every sync (every 15 minutes when Android allows it and the bridge is reachable), at most once
  every 10 minutes; on app start, after a reboot and after an app update;
- at every bridge check;
- whenever a heartbeat arrives and half of the lease has passed.

So after a bridge restart, a phone that can reach the bridge is registered again within about 15
minutes; one that cannot (for example away from the VPN) only at its next contact. Alerts pushed in
the meantime are not queued for the phone. With Alertmanager access configured, the next sync with
Alertmanager reconciles them. Without it, firing alerts come back on Alertmanager's `repeat_interval`,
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
