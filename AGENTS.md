# AGENTS.md

Operating notes for agents working in this repository.

## Project

KumaDroid is a native Android client for Uptime Kuma. It is intentionally a thin client over the
server's own Socket.IO and REST APIs. There is no application backend and no local database.

- `mobile/` — Android app (Kotlin, Compose, OkHttp).
- `.github/workflows/android.yml` — unit tests, lint, and debug APK build for pull requests.
- `.github/workflows/release.yml` — signed release on each `main` push and on `v*` tags.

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
- A session token belongs to one server profile. `KumaRepository` loads only the active
  profile's token when connecting or switching servers. Compare profile URLs with
  `sameServerUrl`: scheme/host are case-insensitive, while URL paths are case-sensitive.
  `SecretStore` encrypts credentials with Android Keystore AES/GCM using provider-generated IVs
  (`cipher.init(ENCRYPT_MODE, key)` + `cipher.iv`) because KeyStore rejects caller-supplied IVs
  under default randomized encryption. Entering server editing from Setup/Connecting/Login
  snapshots profiles via `beginServerEditing(clearCurrentUrl = false)` so canceling restores the
  previous profile.
- `KumaSocket` uses an unbounded event channel so `afterLogin` bursts on servers with many monitors
  never drop initial lists (`monitorList`, `statusPageList`, `notificationList`, `maintenanceList`).
- Reply to the server's `initServerTimezone` event with the device's IANA time zone ID
  (`ZoneId.systemDefault().id`); the server uses it when its time zone is not configured yet.
- Uptime Kuma `clearStatistics` permanently deletes heartbeat history as well as calculated uptime
  and ping statistics. The confirmation text must say so, and the repository clears its local
  heartbeat/statistics maps after the acknowledgement.
- Uptime Kuma 2.5.5 never sends `importantHeartbeatList` during login. The monitor detail screen
  requests the first page via `monitorImportantHeartbeatListPaged` and updates
  `importantBeats`; `clearEvents` removes event messages and important flags but keeps heartbeat
  rows, and the UI wording must match that behavior.
- Treat the server's `refresh` event as informational only: Uptime Kuma emits it immediately
  before disconnecting; do not issue a refresh request from that event because reconnect/token
  login reloads the snapshot. On an invalid/rejected token login or refresh-all, clear cached
  server state before transitioning to `LoggedOut`; on logout, set `loggedIn` false before
  reconnecting the socket so late events cannot flash the authenticated shell.
- Notification edit routes store only the notification ID in saveable navigation state. Load the
  notification from repository state (`notifications`/`notificationsLoaded`); never serialize a
  provider draft with secrets into `rememberSaveable` or `Nav` JSON.
- Uptime Kuma 2.5.5 `Notification.save` never persists the `active` column; notifications are
  effectively always active. Do not expose an Active switch or write `active` in notification
  config. The `notification` table has columns `id`, `name`, `active`, `user_id`, `is_default`,
  `config` and no `type` column, so the provider type lives in the config JSON (`name` is a
  column and wins when present). Server columns override stale metadata found in old config
  JSON, and `applyExisting` is reset to false after save. Strip notification metadata from
  provider config; raw mode edits provider JSON only. Notification exports may omit top-level
  `type`/`name`; recover them from the config JSON only when the row values are missing or
  blank, and always remove `config` after flattening. Defaults include
  Slack `slackIncludeGroupName = true`, PagerDuty `https://events.pagerduty.com/v2/enqueue`, and
  PagerDuty `autoResolve = "0"`. Guided fields validate required values and http(s) URLs,
  multiline secrets (such as SMTP DKIM) must not be forced single-line. SMTP requires at least
  one recipient across `smtpTo`, `smtpCC` and `smtpBCC` (matching upstream `SMTP.vue`). When
  switching providers,
  use `planNotificationProviderSwitch`: keep target-compatible fields and apply target defaults;
  for a raw-only target preserve the whole metadata-stripped config in raw mode; before dropping
  meaningful incompatible keys, require confirmation. Keep the pending switch in memory only
  (never `rememberSaveable`). The notification editor retains its raw and full draft in an
  activity-scoped ViewModel (`NotificationEditRetainedStore`) across rotation and clears it on
  save/discard/back; saved state keeps only non-secret guided fields.
- Validate server URLs with `normalizeServerUrl` (HTTPS, valid host, no credentials/query/fragment)
  and image URLs with `resolveImageUrl` (relative paths on the server or absolute HTTPS only).
  Image downloads and public status page API reads must not follow redirects, must check the HTTP
  status before reading the body, and are streaming-limited to 5 MiB (images) or 8 MiB (status
  page responses/heartbeats). Status page logos use `validateStatusPageLogo`: server-relative path,
  absolute HTTPS, or an exact lowercase `data:image/png;base64,` payload with valid non-empty
  base64. Public previews decode both base64 and percent-encoded SVG data URLs (Uptime Kuma can
  store uploaded SVGs as percent-encoded data URLs).
- Load editable status page config from Socket.IO `getStatusPage` (`toJSON`), not only
  `/api/status-page/:slug` (`toPublicJSON`), because the public endpoint omits `domainNameList`.
  It also omits `custom_url` when `sendUrl` is disabled; that hidden URL cannot be recovered via
  Uptime Kuma 2.5.5 APIs, so never derive it from monitor URL or overwrite it with a blank URL.
  Warn and require confirmation before saving a page whose groups contain send-URL-disabled
  monitors, because `saveStatusPage` rebuilds all `monitor_group` rows. Preserve the original
  `/icon.svg` icon when the logo field was not edited, and use the edited normalized slug for
  Preview/Incidents. Never save data-URL logos or loaded config icon/logo data URLs into saved
  instance state: use the omission sentinel savers, and reload whenever any restored field still
  contains the sentinel so it can never be uploaded or saved.
- Monitor validation in `MonitorRules.kt` must mirror 2.5.5 limits: non-ping `timeout` is a
  non-negative double (0.1 steps, 0 disables), ping `timeout` is rounded to a whole second
  (1..300, and not below `ping_per_request_timeout`), `packetSize` 1..65500, `ping_count` 1..100,
  per-request timeout 1..60, `responseMaxLength` 0..1048576, interval/retry at least 1,
  real-browser `screenshot_delay` >=0 and below half the interval in ms, valid accepted HTTP
  (100..599) / WebSocket (1000..4999) status codes/ranges, Radius credentials/station IDs,
  Globalping hostname rules, `system-service`/`pm2` name rules, and gRPC metadata editing. Use
  strict RFC 8259 JSON validation (`isValidJson`/`isValidJsonObject`) rather than lenient
  `JSONTokener` parsing for HTTP JSON body, HTTP headers, and MongoDB `databaseQuery`. Scope
  ping-only and NTP-only numeric bounds checks in `MonitorEditScreen` to applicable monitor types,
  and diff monitor tags by `(tagId, value)` pair so monitors with multiple values for the same tag
  keep all of them intact. Use WHATWG-style URL checks (allow
  underscores/Unicode hosts, validate port 0..65535, reject whitespace/control chars and unbracketed
  IPv6 colons). MongoDB `databaseQuery` must be valid JSON. Globalping validates subtype/protocol,
  TCP/DNS ports, HTTP method HEAD/GET/OPTIONS, auth none/basic/bearer/oauth2-cc (including OAuth
  fields), response checks (`keyword` is optional in the web editor; `json-query` requires
  `jsonPath`/`jsonPathOperator`/`expectedValue`), DNS record type list/regex, and ping count
  1..100. Keep `responsecheck` on the payload through validation and strip it only after
  validation succeeds (use `validateMonitorPayloadBeforeSend`). Switching monitor type resets
  the timeout to the target default and resets `interval` only when switching to NTP (300s),
  matching upstream `EditMonitor.vue`; it
  converts or validates accepted status codes for the target HTTP/WebSocket family; GameDig ports
  allow 0 and are read from game options.
- Monitor editing details: load the latest heartbeat into `manual_status` for existing manual
  monitors, and omit `manual_status` when no 0/1 heartbeat exists so the draft default (Up) does
  not overwrite a stored Down/unknown state. Keep `forceInactive` on the form but strip it from the
  payload; disable the Active switch when the parent is paused or `forceInactive` is true. After an
  edit, apply pause/resume only when the effective active state actually changed, the monitor is
  not forced inactive, and its parent group is not paused. Warn before moving a monitor out of a
  group, trim submitted text, compare dirty state against a canonical snapshot, and snapshot the
  payload/active/tags/oldTags/catalog before launching save. `createdMonitorId` must be saveable so
  creation followed by rotation does not create a duplicate or wrongly enter clone mode. Retain the
  full monitor draft, initial snapshot and initial active state in an activity-scoped ViewModel
  (`MonitorEditRetainedStore`) across configuration changes; never put secrets in saved state.
  Persist only `sanitizeMonitorDraft` output with `rememberSaveable` and on process recreation merge
  it over the freshly loaded server/base draft via `restoreMonitorDraft` (keeping base secrets,
  including nested Kafka SASL credentials). Restore tags with their savers plus a saveable
  `tagsInitialized` flag, compare dirty state against the unmerged base snapshot, and clear both
  retained and saved draft state on save, discard and back exit. The screen must handle every
  back gesture (including a clean form) so the retained ViewModel entry is cleared; if a retained
  form survives a route pop without saveable tags, reload it instead of saving stale tags.
- Maintenance date strings preserve full seconds/fractions and offsets; naive dates are
  interpreted in the maintenance timezone (or server timezone for `SAME_AS_SERVER`). Reject
  naive dates when the effective timezone is unknown instead of shifting them. Preserve legacy
  `lastDay2`–`lastDay4` values and warn instead of silently dropping them; unsupported day tokens
  must be removed before saving. Do not silently default blank/invalid times, durations or
  intervals; build payloads with `buildMaintenancePayload` (removing stale `timeRange` when daily
  times are cleared and omitting invalid duration/interval instead of substituting defaults) and
  validate with `validateMaintenanceForm`. Maintenance timezones
  accept only UTC or IANA region IDs (reject `GMT+3`, `UTC+03:00`, numeric offsets); recurring
  daily start and end times must differ; disabling all status pages clears the selected pages;
  snapshot payload and selected monitor/page IDs before saving. After acknowledging a maintenance
  pause/resume, keep the row busy until repository state reports the target active value (with a
  timeout error) so a second tap cannot race the first.
- Important monitor events use offset-based pagination; because live important events can arrive
  while scrolling, adjust the next request offset by live rows newer than the oldest fetched row
  that are not already fetched, dedupe with canonical event identity, and only report `hasMore`
  when a non-empty page has a trailing sentinel. Serialize monitor event loads with a Mutex and
  generation token, snapshot fetched and live rows before computing the offset, and only apply
  loading/error updates from the newest request. Group detail and nested group rows use Uptime Kuma
  2.5.5 `server/monitor-types/group.js` direct-child semantics: inactive groups are paused (-1); only direct children
  are inspected using each child's own last beat (not descendant leaves); empty direct child list
  is Pending; inactive children are skipped; missing beat turns Up into Pending; Down wins;
  Pending wins over Up; Up and Maintenance are otherwise ignored; all-inactive children stay Up.
  Incident loads and mutations are serialized with a Mutex and generation token; mutations guard
  duplicate actions, disable/guard busy actions, and stale pagination responses are dropped.
- Server-created monitor and incident timestamps are UTC; display them via `formatKumaTimestamp`
  in the device timezone (same idea as `Beat.timeLabel`) rather than raw `take(16)`.
- SFTP key authentication expects `sshAuthMethod = "privateKey"`, TCP `port` defaults
  `smtpSecurity` to `"nostarttls"`, remote browsers use WebSocket endpoints (`ws://`/`wss://`), and
  non-expiring API keys must send `expires: null` rather than `""`. API key expiration is sent as
  local `yyyy-MM-dd HH:mm:ss` (the UI accepts `yyyy-MM-dd HH:mm` with optional seconds), converted
  from the device timezone to the server timezone. Require known server timezone for non-empty
  expiry, show the converted value with its zone, and hide API key management until server
  settings load successfully and when `disableAuth` is true. Keep a newly created one-time API key
  in encrypted per-profile storage (`pending_api_key_<profileId>` via `SecretStore`) until copied,
  not in saved instance state; restore it on screen entry, clear both state and storage on copy, and
  remove it when deleting the profile. Settings load state needs explicit loading/failed/error with
  Retry; failed/unknown settings must never expose Add/Create or the add dialog.
- Uptime Kuma 2.5.5 always persists proxies with `active = true`; do not expose an Active switch.
  Proxy authentication requires username and password when enabled.
- `disconnectOtherSocketClients` disconnects other Socket.IO browser/app sessions only; it does
  not revoke API keys. Keep the security settings wording limited to browsers and app sessions.
- Password strength requires at least six characters with at least two character types (lowercase,
  uppercase, digits or symbols); keep validation messages and supporting text consistent.
- `KumaSocket` emits `Connected` only after the Socket.IO handshake namespace packet (`0`) arrives,
  not on WebSocket open.
- General server settings save only non-secret edited keys in `rememberSaveable` and merge them
  over fresh `getSettings` after rotation; `steamAPIKey` and `globalpingApiToken` are never saved
  in instance state and always come from the server (or unsaved input re-entered after rotation).
- Use `rememberSaveable`/savers for non-secret form fields so they survive process death. Never
  put passwords, TOTP codes, session/API tokens, cloudflared tokens, provider configs containing
  secrets, or remote browser WebSocket URLs with tokens into saved instance state. Monitor drafts
  persist only sanitized non-secret fields across process death; the full draft is retained in
  memory across rotation and secrets are rehydrated from the server/base draft or defaults.

## UI conventions

- Compose screens receive `KumaRepository` and `Navigator`; navigation is a simple stack in
  `ui/Nav.kt`.
- Destructive actions use `ConfirmDialog`.
- Loading states use the shared components in `ui/Components.kt`.
- Clear saved screen state (`StateHolder.removeState`) for route keys that leave the navigator stack.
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

Every push to `main` publishes a prerelease tagged `v<base>-main.<short sha>`. Pushing a `vX.Y.Z`
tag publishes a stable release; stable tag validation is exactly `^v[0-9]+\.[0-9]+\.[0-9]+$` (no
prerelease suffix on the ref). The workflow injects `versionName` from the tag and `versionCode`
from the workflow run number through the `kumadroid.versionName` and `kumadroid.versionCode` Gradle
properties.

## Verification

The intended end-to-end path is:

1. Start a disposable Uptime Kuma instance with HTTPS and complete the setup wizard.
2. Start a redroid/Android emulator reachable via ADB.
3. Install the debug APK and drive the real UI through all changed screens.
4. Verify server-side effects (monitor rows, heartbeats, status pages, maintenance windows) as
   well as the UI.
5. Delete test data, then run `./gradlew test lint assembleDebug`.

Local test instance used during development (example values; keep real connection details out of
the repository):

- Uptime Kuma: `https://<host>:<port>`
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
