# KumaDroid

KumaDroid is a native Android app for [Uptime Kuma](https://github.com/louislam/uptime-kuma).
It connects directly to your Uptime Kuma server over Socket.IO. You do not need a proxy, a plugin,
or a separate backend.

The app uses Kotlin and Jetpack Compose. It runs on Android 8.0 (API 26) or later and targets
Android 15 (API 35).

<p align="center">
  <img src="docs/screenshots/showcase.png" alt="KumaDroid monitor dashboard, push monitor and public status page" width="100%">
</p>

<p align="center">
  <sub><a href="docs/screenshots/dashboard.png">Dashboard</a> ·
  <a href="docs/screenshots/production-group.png">Monitor details</a> ·
  <a href="docs/screenshots/push-monitor.png">Push monitor</a> ·
  <a href="docs/screenshots/status-page.png">Status page</a></sub>
</p>

## Download

Download a signed APK from [GitHub Releases](https://github.com/artempavlov/kumadroid/releases).

## Features

- Set up the server connection on first launch. The app supports TOTP two-factor authentication
  and can save your session so you stay signed in.
- See live monitor status on the dashboard, browse by group or tag, and search for monitors.
  Pause or resume a monitor, or send a manual heartbeat.
- Check heartbeat history, a ping chart, uptime, response data, and TLS and domain details.
  Push monitors show the push URL and commands you can run. Real browser monitors show screenshots.
- View or clear monitor events, or filter the list to show only important events. You can also
  delete a monitor.
- Create manual, one-time, recurring, or cron-based maintenance windows. Set the time window and
  time zone, select monitors and status pages, or copy an existing window.
- Preview public status pages, including monitor groups, page logo, tags, certificate expiry,
  last-heartbeat mode, footer and one-sided maintenance dates. Edit their groups, theme, logo URL,
  custom CSS, analytics, footer, and domain names.
- Post, edit, resolve, pin, or delete incidents.
- Manage tags, Docker hosts, proxies, and remote browsers. Configure notification providers and
  send test messages. Settings has sections for appearance, general preferences, data, and
  security. It also includes a reverse proxy guide and an About screen.
- Change your password, turn TOTP on or off, and manage server-side API keys.

### Monitor editor

The editor supports all Uptime Kuma monitor types: HTTP, keyword, JSON query, TCP, ping, DNS,
Docker, system service, PM2, real browser, WebSocket, SFTP, push, manual, group, gRPC, Kafka,
MQTT, NTP, RabbitMQ, SIP, SMTP, SNMP, Tailscale, GameDig, Steam, SQL Server, MongoDB, MySQL,
Oracle, PostgreSQL, Radius, and Redis.

The fields depend on the monitor type. They include authentication, TLS, proxies, accepted status
codes, keywords, JSON paths, DNS records, database queries, SNMP, GameDig games, and notification
bindings.

## Known limitations

- The native public status page preview cannot execute a page's custom CSS or analytics scripts
  and does not apply its theme or RSS title. It does render logo, tags, certificate expiry,
  last-heartbeat mode, footer, one-sided maintenance dates and recurring time ranges.
- Status pages can be edited but not unpublished from the app: Uptime Kuma 2.5.5 keeps the
  server-side `published` value unchanged when the page is saved.
- SNMPv3 is not supported: the Uptime Kuma 2.5.5 monitor protocol does not persist or return the
  SNMPv3 username. The editor supports SNMP v1 and v2c.
- Monthly maintenance supports the server's "last day of month" (`lastDay1`) option only; the
  server does not generate rules for `lastDay2`–`lastDay4` yet.
- Polling of non-important monitor event history is bounded by the server's period response;
  only important events are paginated.
- Password checks require at least 6 characters and two character classes (letters, digits or
  symbols), matching the server's `check-password-strength` minimum. The server remains
  authoritative and may reject an edge-case password by message.

## Requirements

- JDK 17
- Android SDK platform 35 and build-tools 35.0.0
- An Uptime Kuma 2.x server reachable from the device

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
validation, JSON normalization, monitor defaults, push-token generation, model mapping, and
monitor-type contracts. They are unit/model/helper tests; there is no instrumented or fake-server
integration suite. GitHub Actions runs the same checks on pull requests and before publishing
releases.

## Release

On each push to `main`, GitHub Actions publishes a release with a signed APK. The tag format is
`v<latest-stable>-main.<commit>` (for example `v1.0.0-main.25c6348`).

Push a version tag to publish a stable release:

```bash
git tag v1.0.1
git push origin v1.0.1
```

The workflow uses the release version from the tag as `versionName`. It uses the workflow run
number as `versionCode` so newer builds can install over older ones. The workflow attaches the APK
as `kumadroid-<version>.apk`.

## Run

Install and start the app:

```bash
adb install -r mobile/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n org.kumadroid.app/.MainActivity
```

On first launch, enter your server URL (for example, `https://kuma.example.com`). Then sign in.
The app accepts HTTP for local testing and sets `usesCleartextTraffic=true` globally so
self-hosted LAN servers can be reached; use HTTPS in production. The server address, session
token and certificate preference are stored in plain SharedPreferences (no password is stored).
Anyone with device backup/root access could read them, so rely on device encryption and a
trusted device; prefer HTTPS to protect the token in transit. `refreshAll()` re-authenticates
with the saved token to replay the server's full post-login lists.

## Architecture

| Path | Responsibility |
| --- | --- |
| `data/KumaSocket.kt` | Implements the Socket.IO/Engine.IO client. Handles authentication and request acknowledgments, distributes events, and replies to heartbeats automatically. |
| `data/KumaRepository.kt` | Keeps session and server state, handles Socket.IO events and REST calls, and sends changes to the server. |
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

## Mobile MCP / emulator

`opencode.json` configures `@mobilenext/mobile-mcp`. For development and manual testing, the MCP
server connects to a redroid/Android emulator over ADB. See `AGENTS.md` for the local test workflow.

## License

KumaDroid is free software: you can redistribute it and/or modify it under the terms of the GNU
General Public License as published by the Free Software Foundation, either version 3 of the
License, or (at your option) any later version.

KumaDroid is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without
even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
[LICENSE](LICENSE) file for the full text.
