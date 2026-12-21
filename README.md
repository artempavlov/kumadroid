# KumaDroid

KumaDroid is a native Android app for [Uptime Kuma](https://github.com/louislam/uptime-kuma).
It connects directly to your Uptime Kuma server over HTTPS using the server's Socket.IO and REST
APIs. It requires no plugin or separate application backend.

The app uses Kotlin and Jetpack Compose. It runs on Android 8.0 (API 26) or later and targets
Android 15 (API 35).

<p align="center">
  <img src="docs/screenshots/showcase.png" alt="KumaDroid monitor dashboard, saved server connections and public status page preview" width="100%">
</p>

<p align="center">
  <sub><a href="docs/screenshots/dashboard.png">Dashboard</a> ·
  <a href="docs/screenshots/production-group.png">Monitor details</a> ·
  <a href="docs/screenshots/push-monitor.png">Push monitor</a> ·
  <a href="docs/screenshots/status-page.png">Status page</a> ·
  <a href="docs/screenshots/servers.png">Saved servers</a></sub>
</p>

## Download

Download the signed APK from the [latest stable release](https://github.com/artempavlov/kumadroid/releases/latest).
Development builds are listed as prereleases on [GitHub Releases](https://github.com/artempavlov/kumadroid/releases).

## Connect to Uptime Kuma

1. Enter your server's HTTPS URL, for example `https://kuma.example.com`, and tap **Connect**.
2. Sign in with your Uptime Kuma account. Enter your TOTP code if two-factor authentication is enabled.
3. To connect another instance, open **Settings → Servers → Add server**. Tap a saved server to
   switch to it and sign in again if prompted.

HTTP-only connections are not supported. For a trusted server with a self-signed certificate,
**Allow insecure TLS** disables certificate and hostname verification for that server profile.
KumaDroid stores the username and session token separately for each server and encrypts them with
Android Keystore. It does not store your password.

## Features

- Save and switch between multiple Uptime Kuma instances. Login and initial account setup support
  Android password-manager autofill.
- See live monitor status on the dashboard, browse by group or tag, and search for monitors.
  Pause or resume a monitor, or send a manual heartbeat.
- Check heartbeat history, a ping chart, uptime, response data, and TLS and domain details.
  Push monitors show the push URL and commands you can run. Real browser monitors show screenshots.
- View or clear monitor events, or filter the list to show only important events. You can also
  delete a monitor.
- Create manual, one-time, recurring, or cron-based maintenance windows. Set the time zone, select
  monitors and status pages, or copy an existing window. Existing date/time precision and offsets
  are preserved, and naive dates are interpreted in the window's effective timezone (the server
  timezone for `SAME_AS_SERVER`). Maintenance timezones accept UTC or IANA region IDs only, and
  recurring daily start and end times must differ.
- Preview public status pages, including monitor groups, page logo, tags, certificate expiry,
  last-heartbeat mode, footer and scheduled maintenance times. Edit their groups, theme, logo URL,
  custom CSS, analytics, footer, and domain names. The preview decodes base64 and percent-encoded
  SVG data-URL logos and offers Retry after a load error. Group details aggregate child statuses
  like the server, ignoring paused children.
- Post, edit, resolve, pin, or delete incidents. Incident and monitor timestamps are converted from
  the server's UTC values to the device timezone.
- Manage tags, Docker hosts, proxies, and remote browsers (WebSocket `ws://`/`wss://` endpoints).
  Configure notification providers and send test messages. Settings has sections for appearance,
  general preferences, data, and security. Clearing statistics in Data permanently deletes
  heartbeat history and calculated uptime and ping statistics. Settings also includes a reverse
  proxy guide and an About screen.
- Change your password, turn TOTP on or off, manage server-side API keys, and delete saved server
  profiles with confirmation.

### Monitor editor

The editor includes HTTP, keyword, JSON query, TCP, ping, DNS, Docker, system service, PM2,
real browser, WebSocket upgrade, SFTP, push, manual, group, Globalping, gRPC, Kafka,
MQTT, NTP, RabbitMQ, SIP, SMTP, SNMP, Tailscale, GameDig, Steam, SQL Server, MongoDB, MySQL,
Oracle, PostgreSQL, Radius, and Redis.

The fields depend on the monitor type. They include authentication, TLS, proxies, accepted status
codes, keywords, JSON paths, gRPC metadata, DNS records, database queries, SNMP, GameDig games, and
notification bindings. Non-ping timeouts accept decimals and `0`; ping timeouts are rounded to whole
seconds. Numeric limits, accepted status code ranges, Radius fields, MongoDB JSON queries and
Globalping subtype, protocol, HTTP method, authentication, response check, DNS record and ping
fields are validated against Uptime Kuma 2.5.5 before saving; `responsecheck` is kept through
validation and stripped from the outgoing payload only after validation succeeds. Changing a
monitor's type resets the timeout to the target type's default and resets the interval only when
switching to NTP (300 seconds); it converts or replaces accepted status codes when the target
family differs. Group detail uses Uptime Kuma's direct-child
aggregate: inactive children are ignored, the worst direct child beat wins (Down over Pending over
Up), maintenance is ignored, an empty group is Pending and all-inactive children stay Up.

## Known limitations

- The native public status page preview cannot execute a page's custom CSS or analytics scripts
  and does not apply its theme or RSS title. It does render logo, tags, certificate expiry,
  last-heartbeat mode, footer and scheduled maintenance times.
- Status pages can be edited but not unpublished from the app: Uptime Kuma 2.5.5 keeps the
  server-side `published` value unchanged when the page is saved.
- Uptime Kuma 2.5.5's public status page API omits a monitor's `url` when `sendUrl` is off and
  exposes no admin API for the hidden `custom_url`. Saving a status page rebuilds all monitor
  groups, so the app warns before saving when a page has send-URL-disabled monitors; a hidden
  custom URL cannot be recovered and is cleared if that save is confirmed.
- Status page logos accept server-relative paths, absolute HTTPS URLs, or PNG data URLs. Uploaded
  PNG data URLs are never placed in saved instance state; the editor reloads if a restored state
  contains only an omission sentinel. The public preview also displays SVG data URLs stored by the
  server. Image and public status page downloads reject HTTP redirects and are streaming-limited
  to 5 MiB for images and 8 MiB for status page responses.
- The notification editor exposes no Active switch because Uptime Kuma 2.5.5 ignores that field
  and never persists `active` changes. Provider and name are also recovered from notification JSON
  exports that omit top-level `type`/`name`. Stale metadata (`active`, `isDefault`, `applyExisting`,
  IDs, type/name) is stripped from provider config before saving; Discord message templates and the
  deprecated Slack/Rocket.Chat legacy webhook fields are supported. Guided fields validate required
  values and http(s) URLs (SMTP needs at least one of To, CC or BCC), prefill PagerDuty's Events API URL and auto-resolve mode and Slack's
  include-group-name default, and support multiline SMTP DKIM and other multiline secrets. Raw JSON
  strips metadata. The full notification draft (including secrets) is retained in an in-memory
  ViewModel across rotation and cleared on save, discard or back. Switching providers keeps
  fields compatible with the target schema, preserves
  the stripped configuration when the target only supports raw JSON, and asks for confirmation
  before discarding meaningful incompatible fields.
- Uptime Kuma 2.5.5 always stores proxies as active, so the app has no proxy Active switch.
  Proxy authentication requires both username and password.
- API key expiry is converted from the device timezone to the server timezone and therefore
  requires loaded server time information. Without it, only non-expiring keys can be created. A
  newly created one-time key is kept in encrypted per-profile storage until copied, so returning to
  the screen after rotation or process recreation does not lose it; copying clears it. API key
  management is hidden until server settings load successfully and when server authentication is
  disabled, and a failed settings load shows an error with Retry instead of key actions.
- The editor exposes SNMPv3 fields, but Uptime Kuma 2.5.5 does not persist or return the
  SNMPv3 username. Use SNMP v1 or v2c for that server version.
- Monthly maintenance supports the server's "last day of month" (`lastDay1`) option only; the
  server does not generate rules for `lastDay2`–`lastDay4` yet. Legacy values are retained and
  flagged on edit so they are not silently discarded.
- Polling of non-important monitor event history is bounded by the server's period response;
  important events are paginated and the first page is requested when the monitor detail screen
  opens, because Uptime Kuma 2.5.5 does not include them in the login burst. Loads are serialized
  and stale responses discarded; loading more snapshots live important events under the same lock
  and accounts for rows inserted ahead of the oldest fetched row so offset-based pages do not
  repeat or skip entries.
- The notification editor provides guided fields for common providers; other providers and
  remaining advanced fields stay editable as raw JSON.
- When setting a new password, the app checks for at least six characters and two character
  classes (lowercase, uppercase, digits or symbols). The server makes the final decision.
- Non-secret form state survives process recreation, while passwords, tokens, provider configs
  with secrets, and raw browser WebSocket URLs are intentionally kept in memory only. The full
  monitor draft (including secrets) is retained in memory across configuration changes; after
  process death only a sanitized non-secret draft is restored and secret fields are rehydrated from
  the server/base data or defaults. Saved navigation state for popped routes is cleared as the stack
  changes. Incident mutations and pagination are serialized, and stale loads cannot overwrite newer
  mutations. Maintenance validation no longer silently defaults blank/invalid durations, intervals
  or times, and stale daily time ranges are removed when cleared.

## Requirements

- JDK 17
- Android SDK platform 35 and build-tools 35.0.0
- An Uptime Kuma server reachable from the device over HTTPS. The reference server version is
  [Uptime Kuma 2.5.5](https://github.com/louislam/uptime-kuma/tree/2.5.5).

## Build

To build the debug APK, you only need JDK 17 and the Android SDK. Run:

```bash
cd mobile
./gradlew assembleDebug
```

Gradle writes the APK to `mobile/app/build/outputs/apk/debug/app-debug.apk`.

## Test and lint

```bash
cd mobile
./gradlew test lint
```

Unit tests cover status/count precedence, maintenance badge labels, password and settings
validation, server and image URL validation, notification route serialization, JSON normalization,
malicious logo URL and PNG data-URL checks, timestamp/timezone conversion, maintenance date
precision and offset handling, monitor defaults and numeric limits, accepted status code ranges,
push-token generation, model mapping, and monitor-type contracts. They are unit/model/helper tests;
there is no instrumented or fake-server integration suite. GitHub Actions runs the same checks on
pull requests and before publishing releases.

## Release

On each push to `main`, GitHub Actions publishes a signed APK as a prerelease, tagged
`v<latest-stable>-main.<short-sha>` (for example `v1.0.1-main.f0d9633`).

Push a version tag to publish a stable release:

```bash
git tag vX.Y.Z
git push origin vX.Y.Z
```

Replace `X.Y.Z` with the release version. Stable release tags must be exactly `vMAJOR.MINOR.PATCH`
(no prerelease suffix); the workflow uses the tag without its leading `v` as `versionName` and the
workflow run number as `versionCode`. It attaches `kumadroid-<version>.apk`. When changing the app,
also increment both defaults in `mobile/app/build.gradle.kts`.

## Run

Install and start the app:

```bash
adb install -r mobile/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n org.kumadroid.app/.MainActivity
```

## Architecture

| Path | Responsibility |
| --- | --- |
| `data/KumaSocket.kt` | Implements the Socket.IO/Engine.IO client. Handles authentication and request acknowledgments, distributes events, and replies to heartbeats automatically. |
| `data/KumaRepository.kt` | Keeps session and server state, handles Socket.IO events and REST calls, and sends changes to the server. |
| `data/SecretStore.kt` | Encrypts stored usernames and session tokens with an Android Keystore key. |
| `data/MonitorDefaults.kt` | Defines server-compatible defaults for every monitor type and generates push tokens. |
| `data/KumaModels.kt` | Provides typed views of the original JSON and handles variations in the values the server returns. |
| `ui/Nav.kt` | Manages the screen stack and provides formatting helpers. |
| `ui/*Screen.kt` | Defines the Compose screens. Each screen reads repository state and calls repository actions. |

KumaDroid sends changes through the same Socket.IO events and REST endpoints as the official web
UI. The app keeps the original JSON from the server. When you edit a monitor, the app edits a deep
copy and sends the complete object, including fields the editor does not display.

Uptime Kuma 2.5.5 is the version used to verify the Socket.IO protocol and server behavior.
When you upgrade the server, check the corresponding upstream `socket-handlers/` and `model/`
code again.

## Manual testing

For manual testing, install the debug APK on an Android emulator or redroid device over ADB.
See [AGENTS.md](AGENTS.md#verification) for the local test workflow.

## License

KumaDroid is free software: you can redistribute it and/or modify it under the terms of the GNU
General Public License as published by the Free Software Foundation, either version 3 of the
License, or (at your option) any later version.

KumaDroid is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without
even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
[LICENSE](LICENSE) file for the full text.
