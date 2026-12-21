package org.kumadroid.app.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class ServerProfile(
    val id: String,
    val url: String,
    val insecure: Boolean,
)

private data class ServerEditingSnapshot(
    val profiles: List<ServerProfile>,
    val activeProfileId: String,
)

internal enum class CloudflaredStartOutcome { Started, Failed, TimedOut }

private const val MAX_IMAGE_RESPONSE_BYTES = 5 * 1024 * 1024
private const val MAX_STATUS_PAGE_RESPONSE_BYTES = 8 * 1024 * 1024

/**
 * Waits for cloudflared to report either a running state or an error emitted by
 * the server. The server's start request has no acknowledgement, so failures
 * are only visible through the cloudflared_errorMessage event; waiting solely
 * on `running` turns every start error into a 15 second timeout.
 */
internal suspend fun awaitCloudflaredStart(
    running: StateFlow<Boolean>,
    error: StateFlow<String>,
    timeoutMs: Long = 15_000L,
): CloudflaredStartOutcome {
    if (running.value) return CloudflaredStartOutcome.Started
    if (error.value.isNotBlank()) return CloudflaredStartOutcome.Failed
    return withTimeoutOrNull(timeoutMs) {
        coroutineScope {
            val runningJob = async { running.first { it } }
            val errorJob = async { error.first { it.isNotBlank() } }
            try {
                select<CloudflaredStartOutcome> {
                    runningJob.onAwait { CloudflaredStartOutcome.Started }
                    errorJob.onAwait { CloudflaredStartOutcome.Failed }
                }
            } finally {
                runningJob.cancel()
                errorJob.cancel()
            }
        }
    } ?: CloudflaredStartOutcome.TimedOut
}

internal fun normalizeServerUrl(raw: String): String {
    val value = raw.trim()
    if (value.isEmpty()) throw IllegalArgumentException("Enter the server URL")
    if (!value.contains("://") &&
        (value.startsWith("http:", ignoreCase = true) ||
            value.startsWith("https:", ignoreCase = true) ||
            value.startsWith("ws:", ignoreCase = true) ||
            value.startsWith("wss:", ignoreCase = true))
    ) {
        throw IllegalArgumentException("Invalid server URL")
    }
    val candidate = if (value.contains("://")) value else "https://$value"
    if (!candidate.startsWith("https://", ignoreCase = true)) {
        throw IllegalArgumentException("Only HTTPS server URLs are supported")
    }
    val url = ("https://" + candidate.substring(8)).toHttpUrlOrNull()
        ?: throw IllegalArgumentException("Invalid server URL")
    if (!url.isHttps || url.host.isBlank()) {
        throw IllegalArgumentException("Invalid server URL")
    }
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
        throw IllegalArgumentException("Server URL must not include credentials")
    }
    if (url.encodedQuery != null || url.encodedFragment != null) {
        throw IllegalArgumentException("Server URL must not include a query or fragment")
    }
    return url.toString().trimEnd('/')
}

/** Compares URLs the way HTTP servers do: scheme/host are case-insensitive, the path is not. */
internal fun sameServerUrl(first: String, second: String): Boolean {
    val left = runCatching { normalizeServerUrl(first) }.getOrNull()?.toHttpUrlOrNull()
    val right = runCatching { normalizeServerUrl(second) }.getOrNull()?.toHttpUrlOrNull()
    if (left != null && right != null) {
        return left.scheme.equals(right.scheme, ignoreCase = true) &&
            left.host.equals(right.host, ignoreCase = true) &&
            left.port == right.port &&
            left.encodedPath.trimEnd('/') == right.encodedPath.trimEnd('/')
    }
    return first.trimEnd('/') == second.trimEnd('/')
}

internal fun buildStatusPageApiUrl(serverUrl: String, slug: String, heartbeat: Boolean = false): HttpUrl {
    val base = normalizeServerUrl(serverUrl).toHttpUrlOrNull()
        ?: throw KumaException("Invalid server URL")
    return base.newBuilder()
        .addPathSegment("api")
        .addPathSegment("status-page")
        .apply { if (heartbeat) addPathSegment("heartbeat") }
        .addPathSegment(slug)
        .build()
}

internal data class MonitorTagDiff(
    val toDelete: List<Pair<Long, String>>,
    val toAdd: List<Pair<Long, String>>,
)

/**
 * Diffs monitor tag assignments by `(tagId, value)` pair so monitors with
 * multiple distinct values for the same tag keep all of them intact.
 */
internal fun diffMonitorTags(oldTags: List<MonitorTag>, newTags: List<MonitorTag>): MonitorTagDiff {
    val oldPairs = oldTags.map { it.id to it.value }.distinct()
    val newPairs = newTags.map { it.id to it.value }.distinct()
    val oldSet = oldPairs.toSet()
    val newSet = newPairs.toSet()
    return MonitorTagDiff(
        toDelete = oldPairs.filter { it !in newSet },
        toAdd = newPairs.filter { it !in oldSet },
    )
}

private fun importantBeatKey(beat: Beat): String =
    "${beat.monitorId}|${beat.time}|${beat.status}|${beat.msg}|${beat.ping}|" +
        "${beat.important}|${beat.retries}|${beat.duration}|${beat.downCount}|${beat.response}"

/**
 * Preserves live important beats that arrived while `loadImportantBeats` was
 * in flight without keeping stale rows from before the request started.
 */
internal fun mergeLoadedImportantBeats(
    before: List<Beat>,
    current: List<Beat>,
    loaded: List<Beat>,
): List<Beat> {
    val beforeKeys = before.mapTo(mutableSetOf(), ::importantBeatKey)
    val arrivedDuringFetch = current.filter { importantBeatKey(it) !in beforeKeys }
    return (arrivedDuringFetch + loaded)
        .distinctBy(::importantBeatKey)
        .sortedByDescending { it.timeMillis }
        .take(500)
}

internal fun resolveImageUrl(serverUrl: String, path: String): HttpUrl {
    val value = path.trim()
    if (value.isEmpty()) throw KumaException("Image URL is empty")
    if (value.startsWith("data:", ignoreCase = true) ||
        Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(value)
    ) {
        if (!value.startsWith("https://", ignoreCase = true)) {
            throw KumaException("Only HTTPS images are supported")
        }
    }
    val candidate = when {
        value.startsWith("https://", ignoreCase = true) -> "https://" + value.substring(8)
        value.contains("://") -> throw KumaException("Only HTTPS images are supported")
        else -> normalizeServerUrl(serverUrl).trimEnd('/') + "/" + value.trimStart('/')
    }
    val url = candidate.toHttpUrlOrNull() ?: throw KumaException("Invalid image URL")
    if (!url.isHttps || url.host.isBlank()) throw KumaException("Only HTTPS images are supported")
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
        throw KumaException("Image URL must not include credentials")
    }
    return url
}

/**
 * Status page logos go either through Uptime Kuma's PNG data-URL upload path
 * or into the page's icon field as an HTTPS URL / server-relative path.
 */
internal fun validateStatusPageLogo(serverUrl: String, logo: String): String? {
    val value = logo.trim()
    if (value.isEmpty()) return null
    if (value.startsWith("data:", ignoreCase = true)) {
        val prefix = "data:image/png;base64,"
        // Uptime Kuma only recognizes the exact lowercase PNG data-URL prefix.
        if (!value.startsWith(prefix)) {
            return "Only PNG data URLs are accepted for uploaded logos."
        }
        val payload = value.substring(prefix.length)
        if (payload.isEmpty()) return "The PNG logo data is empty."
        val decoded = runCatching { java.util.Base64.getDecoder().decode(payload) }.getOrNull()
            ?: return "The PNG logo data is not valid base64."
        if (decoded.isEmpty()) return "The PNG logo data is empty."
        return null
    }
    return runCatching { resolveImageUrl(serverUrl, value) }.exceptionOrNull()?.let { error ->
        error.message?.takeIf { it.isNotBlank() } ?: "Invalid image URL"
    }
}

private val NOTIFICATION_METADATA_KEYS = setOf(
    "id", "user_id", "config", "is_default", "active", "isDefault", "applyExisting", "type", "name",
)

/**
 * Flattens the provider config stored by Uptime Kuma into the shape used by
 * the app. Server columns always win over stale metadata embedded in old
 * config JSON: 2.5.5 never persists `active` from clients, `applyExisting` is
 * a one-time action, and `isDefault` comes from the database column.
 */
internal fun normalizeNotification(raw: JSONObject): JSONObject {
    val out = JSONObject(raw.toString())
    val config = raw.opt("config")
    var parsedType = ""
    var parsedName = ""
    val parsedConfig = when (config) {
        is JSONObject -> config
        is String -> if (config.isNotBlank()) runCatching { JSONObject(config) }.getOrNull() else null
        else -> null
    }
    if (parsedConfig != null) {
        parsedType = parsedConfig.str("type")
        parsedName = parsedConfig.str("name")
        val keys = parsedConfig.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in NOTIFICATION_METADATA_KEYS) out.put(key, parsedConfig.get(key))
        }
    }
    out.remove("config")
    for (key in listOf("id", "user_id", "name", "type")) {
        if (raw.has(key) && !raw.isNull(key)) out.put(key, raw.get(key))
    }
    if (!raw.has("type") || raw.isNull("type") || out.str("type").isBlank()) {
        if (parsedType.isNotBlank()) out.put("type", parsedType)
    }
    if (!raw.has("name") || raw.isNull("name") || out.str("name").isBlank()) {
        if (parsedName.isNotBlank()) out.put("name", parsedName)
    }
    out.put("active", raw.bool("active", true))
    val isDefault = when {
        raw.has("isDefault") -> raw.bool("isDefault")
        raw.has("is_default") -> raw.bool("is_default")
        else -> out.bool("isDefault", false)
    }
    out.put("isDefault", isDefault)
    out.remove("is_default")
    out.put("applyExisting", false)
    return out
}

class KumaRepository(private val context: Context) {

    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.IO)
    private val socket = KumaSocket(scope)
    private val prefs = context.getSharedPreferences("kuma_session", Context.MODE_PRIVATE)
    private val secretStore = SecretStore(context.applicationContext)

    val editingServerFlow = MutableStateFlow(false)
    val profiles = MutableStateFlow<List<ServerProfile>>(emptyList())
    private val _activeProfileId = MutableStateFlow("")
    val activeProfileId: StateFlow<String> = _activeProfileId

    @Volatile
    var serverUrl: String = prefs.getString("baseUrl", "") ?: ""
        private set

    /** Observable mirror of [serverUrl] for screens such as Settings and About. */
    val serverUrlFlow = MutableStateFlow(serverUrl)

    @Volatile
    var allowInsecureTls: Boolean = prefs.getBoolean("allowInsecure", false)
        private set

    @Volatile
    private var http = buildHttpClient()

    @Volatile
    private var httpInsecureTls = allowInsecureTls

    @Volatile
    private var token: String? = prefs.getString("token", null)
    private var reconnectJob: Job? = null
    private var tokenLoginJob: Job? = null
    private var editingServerSnapshot: ServerEditingSnapshot? = null

    @Volatile
    private var reconnectAttempts = 0

    @Volatile
    private var manualDisconnect = false

    val status = MutableStateFlow(ConnectionStatus.Idle)
    val statusMessage = MutableStateFlow("")
    val serverInfo = MutableStateFlow(ServerInfo())
    val needSetup = MutableStateFlow(false)
    val loggedIn = MutableStateFlow(false)
    val username = MutableStateFlow(prefs.getString("username", "") ?: "")
    val appTheme = MutableStateFlow(prefs.getString("appTheme", "auto") ?: "auto")
    val heartbeatBarStyle = MutableStateFlow(prefs.getString("heartbeatBarStyle", "normal") ?: "normal")
    val elapsedTimeStyle = MutableStateFlow(prefs.getString("elapsedTimeStyle", "with-line") ?: "with-line")

    val monitors = MutableStateFlow<List<Monitor>>(emptyList())
    val tags = MutableStateFlow<List<Tag>>(emptyList())
    val notifications = MutableStateFlow<List<JSONObject>>(emptyList())
    val notificationsLoaded = MutableStateFlow(false)
    val maintenances = MutableStateFlow<List<Maintenance>>(emptyList())
    val statusPages = MutableStateFlow<List<StatusPage>>(emptyList())
    val apiKeys = MutableStateFlow<List<JSONObject>>(emptyList())
    val dockerHosts = MutableStateFlow<List<JSONObject>>(emptyList())
    val proxies = MutableStateFlow<List<JSONObject>>(emptyList())
    val remoteBrowsers = MutableStateFlow<List<JSONObject>>(emptyList())
    val monitorTypes = MutableStateFlow<JSONObject>(JSONObject())
    val settings = MutableStateFlow<JSONObject?>(null)
    val cloudflaredInstalled = MutableStateFlow(false)
    val cloudflaredRunning = MutableStateFlow(false)
    val cloudflaredMessage = MutableStateFlow("")
    val cloudflaredError = MutableStateFlow("")
    val cloudflaredToken = MutableStateFlow("")

    val heartbeats = MutableStateFlow<Map<Long, List<Beat>>>(emptyMap())
    val importantBeats = MutableStateFlow<Map<Long, List<Beat>>>(emptyMap())
    val avgPing = MutableStateFlow<Map<Long, Double>>(emptyMap())
    val uptime = MutableStateFlow<Map<String, Double>>(emptyMap())
    val certInfo = MutableStateFlow<Map<Long, JSONObject>>(emptyMap())
    val domainInfo = MutableStateFlow<Map<Long, JSONObject>>(emptyMap())

    val busy = MutableStateFlow(false)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** Shows a transient message in the app-wide snackbar. */
    fun notify(message: String) {
        _messages.tryEmit(message)
    }

    private var monitorRevision = 0L
    private val autoLoginGeneration = AtomicLong(0L)
    private val temporaryStatusPageId = AtomicLong(0L)
    private var cloudflaredJoined = false

    init {
        initializeProfiles()
        scope.launch {
            socket.events.collect { event ->
                when (event) {
                    is SocketEvent.Connected -> {
                        status.value = ConnectionStatus.Connecting
                        statusMessage.value = "Opening session…"
                    }
                    is SocketEvent.Error -> {
                        if (status.value != ConnectionStatus.Connected) {
                            status.value = ConnectionStatus.Error
                        }
                        statusMessage.value = event.message
                        _messages.tryEmit(event.message)
                    }
                    is SocketEvent.Disconnected -> handleDisconnect(event.reason)
                    is SocketEvent.Event -> handleEvent(event.name, event.args)
                }
            }
        }
    }

    fun bootstrap() {
        if (serverUrl.isNotBlank()) {
            openSocket()
        }
    }

    private fun parseProfiles(raw: String?): List<ServerProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = JSONArray(raw)
        return (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            val id = obj.str("id")
            val url = obj.str("url")
            if (id.isBlank() || url.isBlank()) null else ServerProfile(id, url, obj.bool("insecure"))
        }
    }

    private fun persistProfiles() {
        val array = JSONArray()
        profiles.value.forEach { profile ->
            array.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("url", profile.url)
                    .put("insecure", profile.insecure),
            )
        }
        prefs.edit()
            .putString("profiles_json", array.toString())
            .putString("active_server_id", _activeProfileId.value)
            .apply()
    }

    private fun initializeProfiles() {
        val rawProfiles = prefs.getString("profiles_json", null)
        val list = runCatching { parseProfiles(rawProfiles) }
            .getOrDefault(emptyList())
            .toMutableList()
        if (list.isEmpty() && rawProfiles == null) {
            val legacyUrl = prefs.getString("baseUrl", "")?.trim().orEmpty()
            if (legacyUrl.isNotBlank()) {
                val id = UUID.randomUUID().toString()
                list += ServerProfile(id, legacyUrl, prefs.getBoolean("allowInsecure", false))
                _activeProfileId.value = id
                val legacyToken = prefs.getString("token", null)?.takeIf { it.isNotBlank() }
                val legacyUsername = prefs.getString("username", null)?.takeIf { it.isNotBlank() }
                val tokenSaved = legacyToken == null || secretStore.write("token_$id", legacyToken)
                val usernameSaved = legacyUsername == null || secretStore.write("username_$id", legacyUsername)
                // Always remove every plaintext copy, including a credential whose
                // encrypted write failed. Leaving it would keep a secret in plain
                // prefs forever because profiles_json is persisted below.
                prefs.edit()
                    .remove("token")
                    .remove("username")
                    .remove("baseUrl")
                    .remove("allowInsecure")
                    .apply()
                if (!tokenSaved || !usernameSaved) {
                    notify("Could not securely save the existing session credentials. Sign in again if needed.")
                }
            } else {
                // There is no legacy server URL to migrate these orphaned values to.
                prefs.edit().remove("token").remove("username").apply()
            }
        } else if (rawProfiles != null) {
            // Older builds could leave plaintext legacy copies behind after a
            // partial migration. New credentials are stored only in SecretStore.
            prefs.edit()
                .remove("token")
                .remove("username")
                .remove("baseUrl")
                .remove("allowInsecure")
                .apply()
        }
        profiles.value = list
        _activeProfileId.value = prefs.getString("active_server_id", null)
            ?.takeIf { id -> list.any { it.id == id } }
            ?: list.firstOrNull()?.id.orEmpty()
        persistProfiles()
        applyActiveProfile()
        http = buildHttpClient()
        httpInsecureTls = allowInsecureTls
    }

    private fun applyActiveProfile() {
        val profile = profiles.value.firstOrNull { it.id == _activeProfileId.value }
        serverUrl = profile?.url.orEmpty()
        serverUrlFlow.value = serverUrl
        allowInsecureTls = profile?.insecure == true
        token = profile?.let { secretStore.read("token_${it.id}") }
        username.value = profile?.let { secretStore.read("username_${it.id}").orEmpty() }.orEmpty()
    }

    private fun saveTokenSecret(value: String?) {
        token = value
        val profileId = _activeProfileId.value
        if (profileId.isNotBlank() && !secretStore.write("token_$profileId", value)) {
            notify("Could not save the session token securely.")
        }
    }

    private fun saveUsernameSecret(value: String) {
        username.value = value
        val profileId = _activeProfileId.value
        if (profileId.isNotBlank() && !secretStore.write("username_$profileId", value)) {
            notify("Could not save the account username.")
        }
    }

    fun configureServer(url: String, insecure: Boolean) {
        val normalized = normalizeServerUrl(url)
        val baseProfiles = editingServerSnapshot?.profiles ?: profiles.value
        val existing = baseProfiles.firstOrNull { sameServerUrl(it.url, normalized) }
        val selectedId = existing?.id ?: UUID.randomUUID().toString()
        val switchingProfile = selectedId != _activeProfileId.value
        if (switchingProfile) {
            cancelTokenLogin()
            loggedIn.value = false
            clearServerState()
        }
        profiles.value = if (existing != null) {
            baseProfiles.map {
                if (it.id == existing.id) it.copy(url = normalized, insecure = insecure) else it
            }
        } else {
            baseProfiles + ServerProfile(selectedId, normalized, insecure)
        }
        _activeProfileId.value = selectedId
        // While the user is configuring a server from the saved-servers screen,
        // keep the candidate in memory only. Persisting it before a successful
        // login is what used to leave a failed server selected after "Back to
        // saved servers" and could strand the user on an unreachable host.
        if (editingServerSnapshot == null) persistProfiles()
        val tlsChanged = httpInsecureTls != insecure
        applyActiveProfile()
        if (tlsChanged) resetHttpClient()
    }

    fun switchServer(id: String) {
        val profile = profiles.value.firstOrNull { it.id == id } ?: return
        editingServerSnapshot = null
        manualDisconnect = true
        cancelTokenLogin()
        reconnectJob?.cancel()
        socket.disconnect()
        editingServerFlow.value = false
        _activeProfileId.value = profile.id
        persistProfiles()
        clearServerState()
        applyActiveProfile()
        recomputeHttpClient()
        manualDisconnect = false
        reconnectAttempts = 0
        loggedIn.value = false
        openSocket()
    }

    fun removeProfile(id: String) {
        editingServerSnapshot = null
        val remaining = profiles.value.filterNot { it.id == id }
        profiles.value = remaining
        secretStore.remove("token_$id")
        secretStore.remove("username_$id")
        secretStore.remove("pending_api_key_$id")
        if (id == _activeProfileId.value) {
            if (remaining.isNotEmpty()) {
                _activeProfileId.value = remaining.first().id
                persistProfiles()
                switchServer(_activeProfileId.value)
            } else {
                _activeProfileId.value = ""
                persistProfiles()
                manualDisconnect = true
                cancelTokenLogin()
                reconnectJob?.cancel()
                socket.disconnect()
                token = null
                username.value = ""
                loggedIn.value = false
                serverUrl = ""
                serverUrlFlow.value = ""
                allowInsecureTls = false
                clearServerState()
                recomputeHttpClient()
                prefs.edit().remove("baseUrl").remove("allowInsecure").apply()
            }
        } else {
            persistProfiles()
        }
    }

    /** Leaves the current session UI so the user can connect or add another server. */
    fun beginServerEditing(clearCurrentUrl: Boolean = true) {
        if (editingServerSnapshot == null) {
            editingServerSnapshot = ServerEditingSnapshot(profiles.value, _activeProfileId.value)
        }
        manualDisconnect = true
        cancelTokenLogin()
        reconnectJob?.cancel()
        socket.disconnect()
        editingServerFlow.value = true
        loggedIn.value = false
        needSetup.value = false
        token = null
        username.value = ""
        if (clearCurrentUrl) {
            serverUrl = ""
            serverUrlFlow.value = ""
            allowInsecureTls = false
            // Rebuild immediately so REST calls made while the next server is being
            // configured never reuse a trust-all client from an insecure profile.
            recomputeHttpClient()
        }
        clearServerState()
        status.value = ConnectionStatus.Idle
        statusMessage.value = ""
    }

    fun finishServerEditing() {
        editingServerFlow.value = false
    }

    /** Persists the candidate profile only after authentication succeeds. */
    private fun commitServerEditing() {
        if (editingServerSnapshot != null) {
            editingServerSnapshot = null
            persistProfiles()
        }
    }

    /** Leaves server editing without replacing the active saved profile. */
    fun cancelServerEditing() {
        editingServerSnapshot?.let { snapshot ->
            profiles.value = snapshot.profiles
            _activeProfileId.value = snapshot.activeProfileId
        }
        editingServerSnapshot = null
        persistProfiles()
        editingServerFlow.value = false
        clearServerState()
        applyActiveProfile()
        recomputeHttpClient()
        manualDisconnect = false
        reconnectAttempts = 0
        reconnectJob?.cancel()
        loggedIn.value = false
        needSetup.value = false
        if (serverUrl.isNotBlank()) {
            openSocket()
        } else {
            status.value = ConnectionStatus.Idle
            statusMessage.value = ""
        }
    }

    private fun recomputeHttpClient() {
        val previous = http
        http = buildHttpClient()
        httpInsecureTls = allowInsecureTls
        previous.connectionPool.evictAll()
        previous.dispatcher.executorService.shutdown()
    }

    /**
     * Drops every value that belongs to the previous server. Keeping any of
     * these around makes a newly configured server show stale monitors,
     * heartbeats, or settings from the old host.
     */
    private fun clearServerState() {
        serverInfo.value = ServerInfo()
        needSetup.value = false
        monitors.value = emptyList()
        tags.value = emptyList()
        notifications.value = emptyList()
        notificationsLoaded.value = false
        maintenances.value = emptyList()
        statusPages.value = emptyList()
        apiKeys.value = emptyList()
        dockerHosts.value = emptyList()
        proxies.value = emptyList()
        remoteBrowsers.value = emptyList()
        monitorTypes.value = JSONObject()
        settings.value = null
        cloudflaredInstalled.value = false
        cloudflaredRunning.value = false
        cloudflaredMessage.value = ""
        cloudflaredError.value = ""
        cloudflaredToken.value = ""
        cloudflaredJoined = false
        heartbeats.value = emptyMap()
        importantBeats.value = emptyMap()
        avgPing.value = emptyMap()
        uptime.value = emptyMap()
        certInfo.value = emptyMap()
        domainInfo.value = emptyMap()
        status.value = ConnectionStatus.Idle
        statusMessage.value = ""
        busy.value = false
    }

    private fun buildHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .configureTls(allowInsecureTls)
        .build()

    private fun resetHttpClient() {
        val previous = http
        http = buildHttpClient()
        httpInsecureTls = allowInsecureTls
        previous.connectionPool.evictAll()
        previous.dispatcher.executorService.shutdown()
    }

    fun setAppTheme(value: String) {
        if (value !in setOf("auto", "light", "dark")) return
        appTheme.value = value
        prefs.edit().putString("appTheme", value).apply()
    }

    fun setHeartbeatBarStyle(value: String) {
        if (value !in setOf("normal", "bottom", "none")) return
        heartbeatBarStyle.value = value
        prefs.edit().putString("heartbeatBarStyle", value).apply()
    }

    fun setElapsedTimeStyle(value: String) {
        if (value !in setOf("with-line", "no-line", "none")) return
        elapsedTimeStyle.value = value
        prefs.edit().putString("elapsedTimeStyle", value).apply()
    }

    fun connectServer(url: String, insecure: Boolean) {
        try {
            configureServer(url, insecure)
        } catch (e: Exception) {
            val message = e.message ?: "Invalid server URL"
            status.value = ConnectionStatus.Error
            statusMessage.value = message
            _messages.tryEmit(message)
            return
        }
        manualDisconnect = false
        reconnectAttempts = 0
        reconnectJob?.cancel()
        openSocket()
    }

    private fun openSocket() {
        if (serverUrl.isBlank()) return
        status.value = ConnectionStatus.Connecting
        statusMessage.value = "Connecting to $serverUrl"
        socket.connect(serverUrl, allowInsecureTls)
    }

    fun disconnect() {
        manualDisconnect = true
        cancelTokenLogin()
        reconnectJob?.cancel()
        socket.disconnect()
        status.value = ConnectionStatus.Idle
        statusMessage.value = ""
        loggedIn.value = false
    }

    /** Releases the socket, reconnect loop, and HTTP resources when the UI goes away. */
    fun close() {
        manualDisconnect = true
        reconnectJob?.cancel()
        socket.disconnect()
        job.cancel()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    private fun handleDisconnect(reason: String) {
        if (manualDisconnect) return
        status.value = ConnectionStatus.Error
        statusMessage.value = reason
        // A malformed URL cannot be fixed by retrying; the user has to edit it.
        if (reason == "Invalid server URL") return
        if (serverUrl.isNotBlank()) {
            reconnectJob?.cancel()
            val delayMs = (2_000L shl reconnectAttempts.coerceIn(0, 4)).coerceAtMost(30_000L)
            reconnectAttempts++
            reconnectJob = scope.launch {
                delay(delayMs)
                if (!manualDisconnect && serverUrl.isNotBlank()) openSocket()
            }
        }
    }

    private fun handleEvent(name: String, args: JSONArray) {
        when (name) {
            "__connected" -> {
                statusMessage.value = "Authenticating…"
            }
            "info" -> {
                val obj = args.optJSONObject(0) ?: return
                serverInfo.value = ServerInfo(
                    version = obj.str("version"),
                    latestVersion = obj.str("latestVersion"),
                    dbType = obj.str("dbType"),
                    timezone = obj.str("serverTimezone"),
                    raw = obj,
                )
            }
            "initServerTimezone" -> {
                scope.launch {
                    runCatching {
                        socket.emit("initServerTimezone", java.time.ZoneId.systemDefault().id)
                    }
                }
            }
            "setup", "needSetup" -> {
                val shouldSetup = if (name == "needSetup") args.optBoolean(0, false) else true
                needSetup.value = shouldSetup
                if (shouldSetup) {
                    loggedIn.value = false
                    saveTokenSecret(null)
                    saveUsernameSecret("")
                    clearServerState()
                    needSetup.value = true
                    status.value = ConnectionStatus.LoggedOut
                    statusMessage.value = "Server setup required"
                }
            }
            "autoLogin" -> {
                autoLoginGeneration.incrementAndGet()
                loggedIn.value = true
                commitServerEditing()
                needSetup.value = false
                reconnectAttempts = 0
                status.value = ConnectionStatus.Connected
                statusMessage.value = "Connected"
                rejoinCloudflaredIfNeeded()
                scope.launch { loadTags() }
            }
            "loginRequired" -> {
                if (needSetup.value) return
                val saved = token
                if (!saved.isNullOrBlank()) {
                    if (tokenLoginJob?.isActive != true) {
                        val loginJob = scope.launch {
                            try {
                                tryTokenLogin(saved)
                            } finally {
                                if (tokenLoginJob === coroutineContext[Job]) tokenLoginJob = null
                            }
                        }
                        tokenLoginJob = loginJob
                    }
                } else {
                    loggedIn.value = false
                    status.value = ConnectionStatus.LoggedOut
                    statusMessage.value = "Sign in to $serverUrl"
                }
            }
            "cloudflared_installed" -> cloudflaredInstalled.value = args.optBoolean(0)
            "cloudflared_running" -> cloudflaredRunning.value = args.optBoolean(0)
            "cloudflared_message" -> cloudflaredMessage.value = args.opt(0)?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
            "cloudflared_errorMessage" -> {
                val value = args.opt(0)
                cloudflaredError.value = if (value == null || value == JSONObject.NULL) "" else value.toString()
            }
            "cloudflared_token" -> {
                val value = args.opt(0)
                cloudflaredToken.value = if (value == null || value == JSONObject.NULL) "" else value.toString()
            }
            "monitorList" -> {
                val obj = args.optJSONObject(0) ?: return
                val list = mutableListOf<Monitor>()
                monitorRevision++
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val monitor = obj.optJSONObject(id) ?: continue
                    list += Monitor(monitor.long("id", id.toLongOrNull() ?: 0L), monitor, monitorRevision)
                }
                monitors.value = sortMonitors(list)
            }
            "updateMonitorIntoList" -> {
                // Uptime Kuma emits a map keyed by monitor ID here, not a single monitor.
                val list = args.optJSONObject(0) ?: return
                monitorRevision++
                val updates = mutableListOf<Monitor>()
                val keys = list.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val monitor = list.optJSONObject(key) ?: continue
                    val id = monitor.long("id", key.toLongOrNull() ?: 0L)
                    if (id > 0) updates += Monitor(id, monitor, monitorRevision)
                }
                if (updates.isEmpty()) return
                val updatedIds = updates.mapTo(mutableSetOf()) { it.id }
                monitors.update { current ->
                    sortMonitors(current.filterNot { it.id in updatedIds } + updates)
                }
            }
            "deleteMonitorFromList" -> {
                val id = args.optLong(0)
                monitors.update { current -> current.filterNot { it.id == id } }
                heartbeats.update { it - id }
                importantBeats.update { it - id }
                avgPing.update { it - id }
                uptime.update { current -> current.filterKeys { !it.startsWith("${id}_") } }
                certInfo.update { it - id }
                domainInfo.update { it - id }
            }
            "monitorTypeList" -> {
                monitorTypes.value = args.optJSONObject(0) ?: JSONObject()
            }
            "heartbeatList" -> {
                val monitorId = args.optLong(0)
                val array = args.optJSONArray(1) ?: JSONArray()
                val overwrite = args.optBoolean(2, false)
                val incoming = (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let(::Beat) }
                heartbeats.update { current ->
                    val existing = current[monitorId].orEmpty()
                    val merged = if (overwrite || existing.isEmpty()) {
                        incoming
                    } else {
                        (incoming + existing)
                            .distinctBy { "${it.time}|${it.status}|${it.msg}" }
                            .sortedBy { it.timeMillis }
                            .takeLast(150)
                    }
                    current + (monitorId to merged)
                }
            }
            "heartbeat" -> {
                val obj = args.optJSONObject(0) ?: return
                val beat = Beat(obj)
                heartbeats.update { current ->
                    val list = (current[beat.monitorId].orEmpty() + beat)
                        .distinctBy { "${it.time}|${it.status}|${it.msg}|${it.ping}|${it.duration}" }
                        .sortedBy { it.timeMillis }
                        .takeLast(150)
                    current + (beat.monitorId to list)
                }
                if (beat.important) {
                    importantBeats.update { current ->
                        val list = (listOf(beat) + current[beat.monitorId].orEmpty())
                            .distinctBy { "${it.time}|${it.status}|${it.msg}|${it.ping}|${it.duration}" }
                            .take(500)
                        current + (beat.monitorId to list)
                    }
                }
            }
            "importantHeartbeatList" -> {
                val monitorId = args.optLong(0)
                val array = args.optJSONArray(1) ?: JSONArray()
                val list = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::Beat) }
                importantBeats.update { it + (monitorId to list) }
            }
            "avgPing" -> {
                val id = args.optLong(0)
                val value = if (args.isNull(1)) Double.NaN else args.optDouble(1)
                avgPing.update {
                    if (value.isFinite()) it + (id to value) else it - id
                }
            }
            "uptime" -> {
                val id = args.optLong(0)
                val type = args.optString(1)
                val raw = args.opt(2)
                val value = when (raw) {
                    null, JSONObject.NULL -> null
                    is Number -> raw.toDouble()
                    is String -> raw.toDoubleOrNull()
                    else -> null
                }
                if (value != null && value.isFinite()) {
                    uptime.update { it + ("${id}_$type" to value * 100.0) }
                } else {
                    uptime.update { it - "${id}_$type" }
                }
            }
            "certInfo" -> {
                val id = args.optLong(0)
                val raw = args.opt(1)
                val obj = when (raw) {
                    is JSONObject -> raw
                    is String -> try { JSONObject(raw) } catch (_: Exception) { null }
                    else -> null
                }
                certInfo.update { if (obj != null) it + (id to obj) else it - id }
            }
            "domainInfo" -> {
                val id = args.optLong(0)
                val obj = JSONObject()
                    .put("daysRemaining", args.opt(1))
                    .put("expiresOn", args.opt(2))
                domainInfo.update { it + (id to obj) }
            }
            "maintenanceList" -> {
                val obj = args.optJSONObject(0) ?: return
                val list = mutableListOf<Maintenance>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    obj.optJSONObject(key)?.let { list += Maintenance(it.long("id", key.toLongOrNull() ?: 0L), it) }
                }
                maintenances.value = list.sortedBy { it.title.lowercase() }
            }
            "notificationList" -> {
                val array = args.optJSONArray(0)
                if (array == null) {
                    notificationsLoaded.value = true
                    return
                }
                notifications.value = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::normalizeNotification) }
                notificationsLoaded.value = true
            }
            "statusPageList" -> {
                val obj = args.optJSONObject(0) ?: return
                val list = mutableListOf<StatusPage>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    obj.optJSONObject(key)?.let { list += StatusPage(it.long("id", key.toLongOrNull() ?: 0L), it) }
                }
                statusPages.value = list.sortedBy { it.title.lowercase() }
            }
            "apiKeyList" -> {
                val array = args.optJSONArray(0) ?: JSONArray()
                apiKeys.value = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            }
            "proxyList" -> {
                val array = args.optJSONArray(0) ?: JSONArray()
                proxies.value = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            }
            "dockerHostList" -> {
                val array = args.optJSONArray(0) ?: JSONArray()
                dockerHosts.value = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            }
            "remoteBrowserList" -> {
                val array = args.optJSONArray(0) ?: JSONArray()
                remoteBrowsers.value = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            }
            "refresh" -> {
                // The server emits refresh immediately before disconnecting the
                // socket. The normal reconnect/token-login path replays the full
                // snapshot, so issuing a request here would race the close.
            }
        }
    }

    private fun cancelTokenLogin() {
        tokenLoginJob?.cancel()
        tokenLoginJob = null
    }

    private suspend fun tryTokenLogin(value: String) {
        try {
            val ack = socket.requestObject("loginByToken", value)
            if (ack.bool("ok")) {
                loggedIn.value = true
                commitServerEditing()
                needSetup.value = false
                reconnectAttempts = 0
                status.value = ConnectionStatus.Connected
                statusMessage.value = "Connected"
                rejoinCloudflaredIfNeeded()
                loadTags()
            } else {
                saveTokenSecret(null)
                saveUsernameSecret("")
                clearServerState()
                loggedIn.value = false
                status.value = ConnectionStatus.LoggedOut
                statusMessage.value = "Session expired. Please sign in."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (manualDisconnect || token != value) return
            handleDisconnect(e.message ?: "Login failed")
        }
    }

    suspend fun login(user: String, password: String, totp: String? = null): Boolean {
        cancelTokenLogin()
        val payload = JSONObject().put("username", user).put("password", password)
        if (!totp.isNullOrBlank()) payload.put("token", totp)
        val ack = socket.requestObject("login", payload)
        if (ack.bool("tokenRequired")) return false
        if (!ack.bool("ok")) throw KumaException(friendlyServerMessage(ack.opt("msg"), "Login failed"))
        val freshToken = ack.str("token")
        saveTokenSecret(freshToken.ifBlank { null })
        saveUsernameSecret(user)
        loggedIn.value = true
        commitServerEditing()
        needSetup.value = false
        reconnectAttempts = 0
        status.value = ConnectionStatus.Connected
        statusMessage.value = "Connected"
        rejoinCloudflaredIfNeeded()
        loadTags()
        return true
    }

    suspend fun setup(user: String, password: String) {
        val ack = socket.requestObject("setup", user, password)
        if (!ack.bool("ok")) throw KumaException(friendlyServerMessage(ack.opt("msg"), "Setup failed"))
        needSetup.value = false
        login(user, password)
    }

    suspend fun logout() {
        manualDisconnect = true
        cancelTokenLogin()
        reconnectJob?.cancel()
        // The upstream handler acknowledges immediately. Keep a short guard so
        // a changed/older server cannot hold the logout UI forever.
        runCatching { withTimeoutOrNull(5_000) { socket.request("logout") } }
        saveTokenSecret(null)
        cloudflaredJoined = false
        clearServerState()
        status.value = ConnectionStatus.LoggedOut
        statusMessage.value = "Signed out"
        reconnectAttempts = 0
        manualDisconnect = false
        // Keep the socket open when possible so signing back in works right
        // away. If it dropped during logout, reconnect after leaving the
        // authenticated UI so a late event cannot flash the old shell.
        loggedIn.value = false
        if (!socket.isConnected()) openSocket()
    }

    suspend fun refreshAll() {
        cancelTokenLogin()
        // A token login replays the full post-login snapshot: monitors,
        // maintenances, notifications, proxies, docker hosts, remote browsers,
        // API keys and status pages. With disableAuth there is no token, so a
        // fresh connection replays the same snapshot through autoLogin.
        val saved = token
        if (!saved.isNullOrBlank()) {
            val ack = socket.requestObject("loginByToken", saved, timeoutMs = 30_000)
            if (!ack.bool("ok")) {
                val message = friendlyServerMessage(ack.opt("msg"), "Session expired. Please sign in.")
                saveTokenSecret(null)
                saveUsernameSecret("")
                clearServerState()
                loggedIn.value = false
                needSetup.value = false
                status.value = ConnectionStatus.LoggedOut
                statusMessage.value = message
                throw KumaException(message)
            }
            loadTags()
            return
        }
        val generation = autoLoginGeneration.get()
        manualDisconnect = true
        reconnectJob?.cancel()
        socket.disconnect()
        status.value = ConnectionStatus.Connecting
        statusMessage.value = "Refreshing from $serverUrl"
        editingServerFlow.value = false
        manualDisconnect = false
        openSocket()
        val refreshed = withTimeoutOrNull(30_000) {
            while (
                autoLoginGeneration.get() <= generation &&
                !needSetup.value &&
                (status.value == ConnectionStatus.Connecting ||
                    status.value == ConnectionStatus.Connected)
            ) {
                delay(50)
            }
            autoLoginGeneration.get() > generation
        }
        if (needSetup.value) return
        if (refreshed != true) {
            val reason = statusMessage.value.takeIf {
                status.value == ConnectionStatus.Error || status.value == ConnectionStatus.LoggedOut
            } ?: "Refresh failed: the server did not finish authenticating"
            throw KumaException(reason)
        }
        loadTags()
    }

    suspend fun loadTags() {
        try {
            val ack = socket.requestObject("getTags")
            if (ack.bool("ok")) {
                val array = ack.optJSONArray("tags") ?: JSONArray()
                tags.value = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::Tag) }
                    .sortedBy { it.name.lowercase() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Tags are auxiliary; authentication and initial lists still succeeded.
        }
    }

    suspend fun getMonitor(id: Long): JSONObject? {
        val ack = socket.requestObject("getMonitor", id)
        ensureOk(ack)
        return ack.optJSONObject("monitor")
    }

    suspend fun addMonitor(monitor: JSONObject): Long {
        val ack = socket.requestObject("add", monitor, timeoutMs = 30_000)
        ensureOk(ack)
        return ack.long("monitorID")
    }

    suspend fun editMonitor(monitor: JSONObject) {
        val ack = socket.requestObject("editMonitor", monitor, timeoutMs = 30_000)
        ensureOk(ack)
    }

    suspend fun deleteMonitor(id: Long, deleteChildren: Boolean = true) {
        val ack = socket.requestObject("deleteMonitor", id, deleteChildren)
        ensureOk(ack)
    }

    suspend fun pauseMonitor(id: Long) {
        ensureOk(socket.requestObject("pauseMonitor", id))
    }

    suspend fun resumeMonitor(id: Long) {
        ensureOk(socket.requestObject("resumeMonitor", id))
    }

    suspend fun getMonitorBeats(id: Long, periodHours: Int): List<Beat> {
        val ack = socket.requestObject("getMonitorBeats", id, periodHours)
        ensureOk(ack)
        val array = ack.optJSONArray("data") ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::Beat) }
    }

    suspend fun getImportantBeats(id: Long, offset: Int = 0, count: Int = 100): List<Beat> {
        val ack = socket.requestObject("monitorImportantHeartbeatListPaged", id, offset, count)
        ensureOk(ack)
        val array = ack.optJSONArray("data") ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::Beat) }
    }

    /**
     * Uptime Kuma does not send `importantHeartbeatList` during login, so the
     * detail screen has to request the first page explicitly.
     */
    suspend fun loadImportantBeats(id: Long, count: Int = 100): List<Beat> {
        val before = importantBeats.value[id].orEmpty()
        val list = getImportantBeats(id, 0, count)
        importantBeats.update { map ->
            map + (id to mergeLoadedImportantBeats(before, map[id].orEmpty(), list))
        }
        return list
    }

    suspend fun getChartData(id: Long, periodHours: Int): List<JSONObject> {
        val ack = socket.requestObject("getMonitorChartData", id, periodHours)
        ensureOk(ack)
        val array = ack.optJSONArray("data") ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    suspend fun clearEvents(id: Long) {
        ensureOk(socket.requestObject("clearEvents", id))
        importantBeats.update { it - id }
        // Match the server: event messages are removed and all heartbeats for
        // this monitor lose their `important` flag without deleting history.
        heartbeats.update { map ->
            val existing = map[id] ?: return@update map
            val cleared = existing.map { beat ->
                if (!beat.important && beat.msg.isBlank()) {
                    beat
                } else {
                    Beat(JSONObject(beat.json.toString()).put("important", false).put("msg", ""))
                }
            }
            map + (id to cleared)
        }
    }

    suspend fun clearHeartbeats(id: Long) {
        ensureOk(socket.requestObject("clearHeartbeats", id))
        // The server keeps certificate/domain metadata; only clears heartbeat
        // history and statistics, so keep certInfo/domainInfo locally too.
        heartbeats.update { it - id }
        importantBeats.update { it - id }
        avgPing.update { it - id }
        uptime.update { current -> current.filterKeys { !it.startsWith("${id}_") } }
    }

    suspend fun addTag(name: String, color: String): Long {
        val ack = socket.requestObject("addTag", JSONObject().put("name", name).put("color", color))
        ensureOk(ack)
        loadTags()
        return ack.optJSONObject("tag")?.long("id", 0L) ?: 0L
    }

    suspend fun editTag(id: Long, name: String, color: String) {
        ensureOk(socket.requestObject("editTag", JSONObject().put("id", id).put("name", name).put("color", color)))
        loadTags()
    }

    suspend fun deleteTag(id: Long) {
        ensureOk(socket.requestObject("deleteTag", id))
        loadTags()
    }

    suspend fun addMonitorTag(tagId: Long, monitorId: Long, value: String) {
        ensureOk(socket.requestObject("addMonitorTag", tagId, monitorId, value))
    }

    suspend fun editMonitorTag(tagId: Long, monitorId: Long, value: String) {
        ensureOk(socket.requestObject("editMonitorTag", tagId, monitorId, value))
    }

    suspend fun deleteMonitorTag(tagId: Long, monitorId: Long, value: String) {
        ensureOk(socket.requestObject("deleteMonitorTag", tagId, monitorId, value))
    }

    suspend fun syncMonitorTags(monitorId: Long, oldTags: List<MonitorTag>, newTags: List<MonitorTag>) {
        val diff = diffMonitorTags(oldTags, newTags)
        diff.toDelete.forEach { (tagId, value) -> deleteMonitorTag(tagId, monitorId, value) }
        diff.toAdd.forEach { (tagId, value) -> addMonitorTag(tagId, monitorId, value) }
    }

    suspend fun saveNotification(notification: JSONObject, id: Long? = null): Long {
        val ack = socket.requestObject("addNotification", notification, id, timeoutMs = 40_000)
        ensureOk(ack)
        return ack.long("id")
    }

    suspend fun deleteNotification(id: Long) {
        ensureOk(socket.requestObject("deleteNotification", id))
    }

    suspend fun testNotification(notification: JSONObject): String {
        val ack = socket.requestObject("testNotification", notification, timeoutMs = 60_000)
        ensureOk(ack)
        return ack.str("msg", "Sent")
    }

    suspend fun getSettings(): JSONObject {
        val ack = socket.requestObject("getSettings")
        ensureOk(ack)
        val data = ack.optJSONObject("data") ?: JSONObject()
        settings.value = data
        return data
    }

    /** Loads settings into shared state so screens can read auth mode and other flags. */
    suspend fun loadSettings(): JSONObject = getSettings()

    suspend fun setSettings(data: JSONObject, currentPassword: String? = null) {
        ensureOk(socket.requestObject("setSettings", data, currentPassword))
        settings.value = JSONObject(data.toString())
    }

    suspend fun changePassword(current: String, newPassword: String) {
        val ack = socket.requestObject("changePassword", JSONObject().put("currentPassword", current).put("newPassword", newPassword))
        ensureOk(ack)
        // A password change invalidates the old JWT; the server returns its replacement.
        val fresh = ack.optString("token")
        if (fresh.isNotBlank()) {
            saveTokenSecret(fresh)
        }
    }

    suspend fun addStatusPage(title: String, slug: String): String {
        val ack = socket.requestObject("addStatusPage", title, slug)
        ensureOk(ack)
        val createdSlug = ack.str("slug", slug.lowercase())
        try {
            upsertStatusPage(createdSlug)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            statusPages.update { current ->
                val filtered = current.filterNot { it.slug.equals(createdSlug, ignoreCase = true) }
                (filtered + StatusPage(temporaryStatusPageId.decrementAndGet(), JSONObject().put("slug", createdSlug).put("title", title)))
                    .sortedBy { it.title.lowercase() }
            }
            notify("Status page created, but the list could not be refreshed.")
        }
        return createdSlug
    }

    suspend fun deleteStatusPage(slug: String) {
        ensureOk(socket.requestObject("deleteStatusPage", slug))
        statusPages.update { current -> current.filterNot { it.slug.equals(slug, ignoreCase = true) } }
    }

    /** Refreshes a single status page entry from `getStatusPage` (works with or without auth). */
    private suspend fun upsertStatusPage(slug: String, previousSlug: String? = null) {
        val config = getStatusPageConfig(slug)
        val id = config.long("id")
        val updated = StatusPage(id, config)
        statusPages.update { current ->
            val filtered = current.filterNot {
                (id > 0 && it.id == id) ||
                    it.slug.equals(slug, ignoreCase = true) ||
                    (previousSlug != null && it.slug.equals(previousSlug, ignoreCase = true))
            }
            (filtered + updated).sortedBy { it.title.lowercase() }
        }
    }

    suspend fun getStatusPageConfig(slug: String): JSONObject {
        val ack = socket.requestObject("getStatusPage", slug)
        ensureOk(ack)
        return ack.optJSONObject("config") ?: JSONObject()
    }

    suspend fun saveStatusPage(
        slug: String,
        config: JSONObject,
        imageDataUrl: String,
        publicGroupList: JSONArray,
    ): JSONArray {
        val ack = socket.requestObject("saveStatusPage", slug, config, imageDataUrl, publicGroupList, timeoutMs = 40_000)
        ensureOk(ack)
        // Saving a page does not push a new statusPageList; update the entry directly
        // so both normal auth and disableAuth sessions reflect title/slug changes immediately.
        val nextSlug = config.str("slug", slug)
        try {
            upsertStatusPage(nextSlug, previousSlug = slug)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            val pageId = config.long("id").takeIf { it > 0 } ?: temporaryStatusPageId.decrementAndGet()
            statusPages.update { current ->
                val previous = current.firstOrNull {
                    (pageId > 0 && it.id == pageId) ||
                        it.slug.equals(slug, ignoreCase = true) ||
                        it.slug.equals(nextSlug, ignoreCase = true)
                }
                val fallbackJob = JSONObject(config.toString())
                if (!fallbackJob.has("published") && previous != null) {
                    fallbackJob.put("published", previous.published)
                }
                val filtered = current.filterNot {
                    (pageId > 0 && it.id == pageId) ||
                        it.slug.equals(slug, ignoreCase = true) ||
                        it.slug.equals(nextSlug, ignoreCase = true)
                }
                (filtered + StatusPage(pageId, fallbackJob))
                    .sortedBy { it.title.lowercase() }
            }
            notify("Status page saved, but the list could not be refreshed.")
        }
        return ack.optJSONArray("publicGroupList") ?: JSONArray()
    }

    /**
     * Image and public status-page requests must never follow redirects: a
     * redirect could point at another origin or at the authenticated server.
     */
    private fun noRedirectClient(): OkHttpClient = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private fun readLimitedBody(body: okhttp3.ResponseBody?, maxBytes: Int, label: String): ByteArray {
        if (body == null) throw KumaException("Empty $label response")
        if (body.contentLength() > maxBytes) throw KumaException("$label response is too large")
        return body.byteStream().use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw KumaException("$label response is too large")
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }

    suspend fun fetchImage(path: String): ByteArray = withContext(Dispatchers.IO) {
        val url = resolveImageUrl(serverUrl, path)
        val request = Request.Builder().url(url).get().build()
        noRedirectClient().newCall(request).execute().use { response ->
            if (response.code in 300..399) throw KumaException("Image redirects are not allowed")
            if (!response.isSuccessful) throw KumaException("Image not available (${response.code})")
            readLimitedBody(response.body, MAX_IMAGE_RESPONSE_BYTES, "Image")
        }
    }

    suspend fun fetchStatusPageData(slug: String): JSONObject = withContext(Dispatchers.IO) {
        val url = buildStatusPageApiUrl(serverUrl, slug, heartbeat = false)
        val request = Request.Builder().url(url).get().build()
        noRedirectClient().newCall(request).execute().use { response ->
            if (response.code in 300..399) throw KumaException("Status page redirects are not allowed")
            if (!response.isSuccessful) throw KumaException("Status page not found")
            val body = String(
                readLimitedBody(response.body, MAX_STATUS_PAGE_RESPONSE_BYTES, "Status page"),
                Charsets.UTF_8,
            )
            JSONObject(body)
        }
    }

    suspend fun fetchStatusPageHeartbeats(slug: String): JSONObject = withContext(Dispatchers.IO) {
        val url = buildStatusPageApiUrl(serverUrl, slug, heartbeat = true)
        val request = Request.Builder().url(url).get().build()
        noRedirectClient().newCall(request).execute().use { response ->
            if (response.code in 300..399) throw KumaException("Status page redirects are not allowed")
            if (!response.isSuccessful) throw KumaException("Status page heartbeat data not found")
            val body = String(
                readLimitedBody(response.body, MAX_STATUS_PAGE_RESPONSE_BYTES, "Status page heartbeat data"),
                Charsets.UTF_8,
            )
            JSONObject(body)
        }
    }

    suspend fun getIncidentHistory(slug: String, cursor: String? = null): JSONObject {
        val ack = socket.requestObject("getIncidentHistory", slug, cursor ?: JSONObject.NULL)
        ensureOk(ack)
        return ack
    }

    suspend fun postIncident(slug: String, incident: JSONObject) {
        ensureOk(socket.requestObject("postIncident", slug, incident))
    }

    suspend fun editIncident(slug: String, id: Long, incident: JSONObject) {
        ensureOk(socket.requestObject("editIncident", slug, id, incident))
    }

    suspend fun resolveIncident(slug: String, id: Long) {
        ensureOk(socket.requestObject("resolveIncident", slug, id))
    }

    suspend fun deleteIncident(slug: String, id: Long) {
        ensureOk(socket.requestObject("deleteIncident", slug, id))
    }

    suspend fun unpinIncidents(slug: String) {
        ensureOk(socket.requestObject("unpinIncident", slug))
    }

    suspend fun getMaintenance(id: Long): JSONObject? {
        val ack = socket.requestObject("getMaintenance", id)
        if (!ack.bool("ok")) {
            val message = ack.str("msg")
            if (message.contains("toJSON", ignoreCase = true) && message.contains("null", ignoreCase = true)) {
                return null
            }
            ensureOk(ack)
        }
        return ack.optJSONObject("maintenance")
    }

    suspend fun addMaintenance(maintenance: JSONObject): Long {
        val ack = socket.requestObject("addMaintenance", maintenance)
        ensureOk(ack)
        return ack.long("maintenanceID")
    }

    suspend fun editMaintenance(maintenance: JSONObject) {
        ensureOk(socket.requestObject("editMaintenance", maintenance))
    }

    suspend fun deleteMaintenance(id: Long) {
        ensureOk(socket.requestObject("deleteMaintenance", id))
    }

    suspend fun pauseMaintenance(id: Long) {
        ensureOk(socket.requestObject("pauseMaintenance", id))
    }

    suspend fun resumeMaintenance(id: Long) {
        ensureOk(socket.requestObject("resumeMaintenance", id))
    }

    suspend fun setMaintenanceMonitors(id: Long, monitorIds: List<Long>) {
        val array = JSONArray()
        monitorIds.forEach { array.put(JSONObject().put("id", it)) }
        ensureOk(socket.requestObject("addMonitorMaintenance", id, array))
    }

    suspend fun setMaintenanceStatusPages(id: Long, statusPageIds: List<Long>) {
        val array = JSONArray()
        statusPageIds.forEach { array.put(JSONObject().put("id", it)) }
        ensureOk(socket.requestObject("addMaintenanceStatusPage", id, array))
    }

    suspend fun getMaintenanceMonitorIds(id: Long): List<Long> {
        val ack = socket.requestObject("getMonitorMaintenance", id)
        ensureOk(ack)
        val array = ack.optJSONArray("monitors") ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.long("id") }
    }

    suspend fun getMaintenanceStatusPageIds(id: Long): List<Long> {
        val ack = socket.requestObject("getMaintenanceStatusPage", id)
        ensureOk(ack)
        val array = ack.optJSONArray("statusPages") ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.long("id") }
    }

    /** Encrypted storage for a one-time API key that has not been copied yet. */
    fun readPendingApiKey(): String? {
        val profileId = _activeProfileId.value
        if (profileId.isBlank()) return null
        return secretStore.read("pending_api_key_$profileId")
    }

    fun storePendingApiKey(key: String): Boolean {
        val profileId = _activeProfileId.value
        if (profileId.isBlank()) return false
        val saved = secretStore.write("pending_api_key_$profileId", key)
        if (!saved) notify("Could not securely save the API key. Copy it now before leaving this screen.")
        return saved
    }

    fun clearPendingApiKey() {
        val profileId = _activeProfileId.value
        if (profileId.isNotBlank()) secretStore.remove("pending_api_key_$profileId")
    }

    suspend fun addApiKey(name: String, expires: String): String {
        val payload = JSONObject()
            .put("name", name)
            .put("active", true)
            .put("expires", expires.trim().ifBlank { JSONObject.NULL })
        val ack = socket.requestObject("addAPIKey", payload)
        ensureOk(ack)
        return ack.str("key")
    }

    suspend fun deleteApiKey(id: Long) {
        ensureOk(socket.requestObject("deleteAPIKey", id))
    }

    suspend fun setApiKeyActive(id: Long, active: Boolean) {
        ensureOk(socket.requestObject(if (active) "enableAPIKey" else "disableAPIKey", id))
    }

    suspend fun getDatabaseSize(): JSONObject {
        val ack = socket.requestObject("getDatabaseSize")
        ensureOk(ack)
        return ack
    }

    suspend fun clearStatistics() {
        ensureOk(socket.requestObject("clearStatistics", timeoutMs = 120_000))
        heartbeats.value = emptyMap()
        importantBeats.value = emptyMap()
        avgPing.value = emptyMap()
        uptime.value = emptyMap()
    }

    suspend fun shrinkDatabase() {
        ensureOk(socket.requestObject("shrinkDatabase", timeoutMs = 120_000))
    }

    suspend fun testDockerHost(host: JSONObject): String {
        val ack = socket.requestObject("testDockerHost", host, timeoutMs = 60_000)
        ensureOk(ack)
        return ack.str("msg", "Docker host test succeeded")
    }

    suspend fun saveDockerHost(host: JSONObject, id: Long? = null) {
        ensureOk(socket.requestObject("addDockerHost", host, id))
    }

    suspend fun deleteDockerHost(id: Long) {
        ensureOk(socket.requestObject("deleteDockerHost", id))
    }

    suspend fun saveProxy(proxy: JSONObject, id: Long? = null) {
        ensureOk(socket.requestObject("addProxy", proxy, id))
    }

    suspend fun deleteProxy(id: Long) {
        ensureOk(socket.requestObject("deleteProxy", id))
    }

    suspend fun saveRemoteBrowser(browser: JSONObject, id: Long? = null) {
        ensureOk(socket.requestObject("addRemoteBrowser", browser, id))
    }

    suspend fun deleteRemoteBrowser(id: Long) {
        ensureOk(socket.requestObject("deleteRemoteBrowser", id))
    }

    suspend fun testRemoteBrowser(browser: JSONObject): String {
        val ack = socket.requestObject("testRemoteBrowser", browser, timeoutMs = 60_000)
        ensureOk(ack)
        // The server responds { ok: true } with no msg when the browser
        // connection fails, so a missing message is a failed test.
        val message = ack.str("msg").trim()
        if (message.isBlank()) throw KumaException("Remote browser test failed")
        return message
    }

    suspend fun getPushExample(language: String): String {
        val ack = socket.requestObject("getPushExample", language)
        ensureOk(ack)
        return ack.str("code")
    }

    suspend fun getGameList(): JSONArray {
        val ack = socket.requestObject("getGameList", timeoutMs = 40_000)
        ensureOk(ack)
        return ack.optJSONArray("gameList") ?: JSONArray()
    }

    suspend fun getPM2ProcessList(): JSONArray {
        val ack = socket.requestObject("getPM2ProcessList")
        ensureOk(ack)
        return ack.optJSONArray("processList") ?: JSONArray()
    }

    suspend fun testChrome(executable: String): String {
        val ack = socket.requestObject("testChrome", executable, timeoutMs = 60_000)
        ensureOk(ack)
        // The server returns an i18n object here, unlike most other handlers.
        return chromeTestMessage(ack.opt("msg"))
    }

    suspend fun disconnectOtherClients() {
        socket.emit("disconnectOtherSocketClients")
    }

    suspend fun twoFaStatus(): Boolean {
        val ack = socket.requestObject("twoFAStatus")
        ensureOk(ack)
        return ack.bool("status")
    }

    suspend fun prepare2FA(password: String): String {
        val ack = socket.requestObject("prepare2FA", password)
        ensureOk(ack)
        return ack.str("uri")
    }

    suspend fun verifyToken(token: String, password: String): Boolean {
        val ack = socket.requestObject("verifyToken", token, password)
        // Invalid codes come back as {ok:false, valid:false}; surface that as a
        // normal "wrong code" result instead of a generic request failure.
        if (!ack.bool("ok", true) && ack.has("valid")) return ack.bool("valid")
        ensureOk(ack)
        return ack.bool("valid")
    }

    suspend fun save2FA(password: String) {
        ensureOk(socket.requestObject("save2FA", password))
    }

    suspend fun disable2FA(password: String) {
        ensureOk(socket.requestObject("disable2FA", password))
    }

    private fun ensureOk(ack: JSONObject) {
        if (ack.length() == 0 || !ack.bool("ok", false)) {
            throw KumaException(friendlyServerMessage(ack.opt("msg"), "Request failed"))
        }
    }

    /**
     * Uptime Kuma returns i18n keys or i18n objects for some failures instead
     * of plain readable text. Translate the known keys and leave every other
     * server message untouched.
     */
    internal fun friendlyServerMessage(raw: Any?, fallback: String): String {
        val message = when (raw) {
            null, JSONObject.NULL -> ""
            is String -> raw
            is JSONObject -> chromeTestMessage(raw, "")
            else -> raw.toString()
        }
        return when (message) {
            "authIncorrectCreds" -> "Incorrect username or password."
            "authInvalidToken" -> "Invalid two-factor authentication code."
            "authUserInactiveOrDeleted" -> "This account is inactive or has been deleted."
            "passwordTooWeak" -> "The password is too weak. Use at least 6 characters."
            "2faAlreadyEnabled" -> "Two-factor authentication is already enabled."
            "tagNotFound" -> "Tag not found."
            else -> message.ifBlank { fallback }
        }
    }

    suspend fun joinCloudflared() {
        cloudflaredJoined = true
        socket.emit("cloudflared_join")
    }

    suspend fun leaveCloudflared() {
        cloudflaredJoined = false
        runCatching { socket.emit("cloudflared_leave") }
    }

    private fun rejoinCloudflaredIfNeeded() {
        if (!cloudflaredJoined) return
        scope.launch { runCatching { socket.emit("cloudflared_join") } }
    }

    suspend fun startCloudflared(token: String) {
        cloudflaredError.value = ""
        cloudflaredMessage.value = ""
        socket.emit("cloudflared_start", token)
        when (awaitCloudflaredStart(cloudflaredRunning, cloudflaredError)) {
            CloudflaredStartOutcome.Started -> Unit
            CloudflaredStartOutcome.Failed -> throw KumaException(
                cloudflaredError.value.ifBlank { "Cloudflare Tunnel failed to start." },
            )
            CloudflaredStartOutcome.TimedOut -> throw KumaException(
                cloudflaredError.value.ifBlank {
                    cloudflaredMessage.value.ifBlank {
                        "Cloudflare Tunnel did not start. Check the server logs."
                    }
                },
            )
        }
    }

    suspend fun stopCloudflared(password: String) {
        // A successful stop never acknowledges the request; it only flips
        // cloudflared_running to false. Errors are returned through the ack.
        // Nothing is running when the state is already false, so stopping is a
        // no-op instead of waiting for an ack that a successful stop never sends.
        if (!cloudflaredRunning.value) return
        coroutineScope {
            val requestJob = async {
                try {
                    val ack = socket.request("cloudflared_stop", password, timeoutMs = 20_000)
                        .optJSONObject(0)
                    if (ack != null && !ack.bool("ok", true)) {
                        throw KumaException(friendlyServerMessage(ack.opt("msg"), "Could not stop cloudflared"))
                    }
                    Result.success(Unit)
                } catch (e: TimeoutCancellationException) {
                    Result.failure(KumaException("Timed out waiting for Cloudflare Tunnel to stop."))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            val stateJob = async {
                cloudflaredRunning.first { !it }
            }
            try {
                val completed = withTimeoutOrNull(20_000) {
                    select<Unit> {
                        requestJob.onAwait { result -> result.getOrThrow() }
                        stateJob.onAwait { Unit }
                    }
                }
                if (completed == null) {
                    throw KumaException("Timed out waiting for Cloudflare Tunnel to stop.")
                }
            } finally {
                requestJob.cancel()
                stateJob.cancel()
            }
        }
    }

    suspend fun removeCloudflaredToken() {
        val hadToken = cloudflaredToken.value.isNotBlank()
        socket.emit("cloudflared_removeToken")
        if (!hadToken) {
            cloudflaredToken.value = ""
            return
        }
        // The server does not acknowledge removeToken. Rejoining makes it emit
        // the stored token, so retry the join until the server reports that the
        // setting is actually empty rather than clearing the local value
        // optimistically or racing a single join against the async write.
        val cleared = withTimeoutOrNull(5_000) {
            while (cloudflaredToken.value.isNotBlank()) {
                socket.emit("cloudflared_join")
                delay(400)
            }
            true
        }
        if (cleared != true) {
            throw KumaException("Could not confirm that the Cloudflare Tunnel token was removed.")
        }
    }

    private fun sortMonitors(list: List<Monitor>): List<Monitor> {
        return list.sortedWith(compareByDescending<Monitor> { it.weight }.thenBy { it.name.lowercase() })
    }
}
