# AGENTS.md

Operating notes for agents working in this repository.

## Project

KumaDroid is a native Android client for Uptime Kuma. It is intentionally a thin client over the
server's own Socket.IO and REST APIs. There is no application backend and no local database.

- `mobile/` — Android app (Kotlin, Compose, OkHttp).
- `.github/workflows/android.yml` — unit tests, lint, and debug APK build for pull requests.
- `.github/workflows/release.yml` — signed release on each `main` push and on `v*` tags.
- `opencode.json` — local `mobile-mcp` server configuration.

## Versioning

Bump the app version on every update in the same task: increment `versionCode` and `versionName`
in `mobile/app/build.gradle.kts`, and bump the release tag/CI version when publishing. Never ship
app changes under the previous version.

## Commands

Run from the repository root with JDK 17 and Android SDK 35 installed:

```bash
cd mobile
./gradlew test lint assembleDebug
```

Install the debug build:

```bash
adb install -r mobile/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n org.kumadroid.app/.MainActivity
```

Build a signed release APK locally (requires the keystore described below):

```bash
cd mobile
./gradlew test lint assembleRelease
```

Use `.tmp/` for generated files, captures, and research. It is ignored by Git. Do not write
absolute paths into project configuration.

## Protocol rules

- Uptime Kuma 2.5.5 is the reference implementation. Check the upstream `server/client.js`,
  `server/socket-handlers/`, and `server/model/` files before adding an event or field.
- Socket.IO acknowledgements are consumed in `KumaRepository`'s event handler. Add new events
  there, not in screens.
- Monitor edits must keep working on a deep copy and send the complete JSON object back.
  `MonitorCatalog.draft()` preserves unknown fields; do not replace it with a narrow DTO.
- Uptime Kuma 2.5.5 `editMonitor` ignores the `active` flag. When editing an existing monitor,
  apply an active-state change with the dedicated `pauseMonitor`/`resumeMonitor` events after
  the edit succeeds.
- Add new monitor types to `MonitorCatalog.types`, `label()`, capability helpers, defaults,
  edit-screen fields, and validation together.
- The server may return SQLite booleans as `1`/`0` or strings. Use the tolerant helpers in
  `KumaModels.kt` instead of `JSONObject.getBoolean()`.
- Push monitors need a 32-character `pushToken`; the server does not generate one for clients.
- A session token belongs to one server. `KumaRepository.configureServer` clears the stored token
  when the server address changes, so it is never replayed against a different host.
- `KumaSocket` uses an unbounded event channel so `afterLogin` bursts on servers with many monitors
  never drop initial lists (`monitorList`, `statusPageList`, `notificationList`, `maintenanceList`).
- Load editable status page config from Socket.IO `getStatusPage` (`toJSON`), not only
  `/api/status-page/:slug` (`toPublicJSON`), because the public endpoint omits `domainNameList`.
- SFTP key authentication expects `sshAuthMethod = "privateKey"`, TCP `port` defaults
  `smtpSecurity` to `"nostarttls"`, remote browsers use WebSocket endpoints (`ws://`/`wss://`), and
  non-expiring API keys must send `expires: null` rather than `""`.

## UI conventions

- Compose screens receive `KumaRepository` and `Navigator`; navigation is a simple stack in
  `ui/Nav.kt`.
- Destructive actions use `ConfirmDialog`.
- Loading states use the shared components in `ui/Components.kt`.
- Login and setup fields set Compose `ContentType` semantics (`Username`, `Password`, `NewUsername`,
  `NewPassword`) on `Field`/`PasswordField` so password managers such as Bitwarden can autofill
  them. Keep the Compose BOM at 2025.06.01 or newer for semantic autofill support.
- Keep UI text in English to match the rest of the app, unless a screen is explicitly localized.
- Update `README.md` and this file when adding a feature, command, or protocol constraint.

## Launcher icon

The adaptive icon is layered from `drawable/ic_launcher_background.xml`,
`drawable/ic_launcher_foreground.xml`, and `drawable/ic_launcher_monochrome.xml`; the
`mipmap-anydpi-v26` files only reference them. Keep the foreground inside the 66dp safe zone of
the 108dp viewport (the visible area is the center 72dp), otherwise circular launcher masks clip
the ears. The monochrome layer must stay a single solid silhouette; its eye holes rely on
counter-clockwise winding under the default `nonZero` fill rule.

## Release signing

Release builds are signed with a private keystore. Locally, `mobile/keystore.properties` points to
`mobile/keystore/release.jks`; both files are ignored by Git. The environment variables
`KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` override the properties.

GitHub Actions reads the same values from the `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
and `KEY_PASSWORD` repository secrets. Never commit the keystore or its passwords. Losing the key
breaks upgrades for every installed copy.

Every push to `main` publishes a release tagged `v<base>-main.<short sha>`. Pushing a `vX.Y.Z`
tag publishes a stable release. The workflow injects `versionName` from the tag and `versionCode`
from the workflow run number through the `kumadroid.versionName` and `kumadroid.versionCode` Gradle
properties.

## Verification

The intended end-to-end path is:

1. Start a disposable Uptime Kuma instance and complete the setup wizard.
2. Start a redroid/Android emulator visible to `mobile-mcp`.
3. Install the debug APK and drive the real UI through all changed screens.
4. Verify server-side effects (monitor rows, heartbeats, status pages, maintenance windows) as
   well as the UI.
5. Delete test data, then run `./gradlew test lint assembleDebug`.

Local test instance used during development (example values; keep real connection details out of
the repository):

- Uptime Kuma: `http://<host>:<port>`
- Login: `admin` / `<test password>`
- Device: redroid exposed at `localhost:40050`

This instance is disposable and contains test data only. Do not put production credentials in
the repository.

## Known lint warnings

Gradle dependency warnings are expected: the pinned Compose/AndroidX versions are intentional and
should be upgraded as one tested change. `ObsoleteSdkInt` for
`mipmap-anydpi-v26` is an AAPT requirement for adaptive icons; moving those files to
`mipmap-anydpi` breaks resource linking. `AuthLeak` for connection-string placeholders and
`CustomX509TrustManager` for the opt-in self-signed mode are suppressed narrowly with comments.
Do not remove TLS verification or password fields to silence warnings.

## Repository layout

The application source is published on GitHub. Keep the repository to the Android app, its
documentation, and CI configuration; the build must work with a plain Gradle setup.

## Git

The repository uses one commit per logical task. Write commit messages in the repository's
existing style once a history exists. Do not commit `.tmp/`, APKs, local SDK paths, keystores, or
secrets.
