package org.kumadroid.app.ui

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.MAX_RESPONSE_BODY_LENGTH
import org.kumadroid.app.data.MonitorCatalog
import org.kumadroid.app.data.MonitorTag
import org.kumadroid.app.data.PING_COUNT_MAX
import org.kumadroid.app.data.PING_COUNT_MIN
import org.kumadroid.app.data.PING_PACKET_SIZE_MAX
import org.kumadroid.app.data.PING_PACKET_SIZE_MIN
import org.kumadroid.app.data.PING_PER_REQUEST_TIMEOUT_MAX
import org.kumadroid.app.data.PING_PER_REQUEST_TIMEOUT_MIN
import org.kumadroid.app.data.switchMonitorType
import org.kumadroid.app.data.restoreMonitorDraft
import org.kumadroid.app.data.sanitizeMonitorDraft
import org.kumadroid.app.data.validateMonitorPayloadBeforeSend
import org.kumadroid.app.data.MonitorCatalog.draft
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.isMqttWebsocketHostname
import org.kumadroid.app.data.long
import org.kumadroid.app.data.numOr
import org.kumadroid.app.data.str
import org.kumadroid.app.data.stringList

private data class IntCheck(
    val key: String,
    val label: String,
    val min: Int,
    val default: Int,
    val max: Int = Int.MAX_VALUE,
)

private data class GameOption(val key: String, val label: String, val port: Int)

internal class MonitorForm(initial: JSONObject) {
    var json by mutableStateOf(initial)
        private set
    var revision by mutableIntStateOf(0)
        private set

    fun replace(next: JSONObject) {
        json = next
        revision++
    }

    fun text(key: String, fallback: String = ""): String {
        revision
        return json.str(key, fallback)
    }

    fun int(key: String, fallback: Int = 0): Int {
        revision
        return json.str(key).toIntOrNull() ?: fallback
    }

    fun bool(key: String, fallback: Boolean = false): Boolean {
        revision
        return json.bool(key, fallback)
    }

    fun set(key: String, value: Any?) {
        json.put(key, value ?: JSONObject.NULL)
        revision++
    }

    fun sasl(key: String, fallback: String = ""): String {
        revision
        return json.optJSONObject("kafkaProducerSaslOptions")?.str(key, fallback) ?: fallback
    }

    fun setSasl(key: String, value: String) {
        val sasl = json.optJSONObject("kafkaProducerSaslOptions") ?: JSONObject()
        sasl.put(key, value)
        json.put("kafkaProducerSaslOptions", sasl)
        revision++
    }

    fun csv(key: String): String {
        revision
        return json.optJSONArray(key)?.stringList()?.joinToString(", ") ?: ""
    }

    fun rawText(draftKey: String, fallback: () -> String): String {
        revision
        return if (json.has(draftKey)) json.str(draftKey) else fallback()
    }

    fun setRawText(draftKey: String, value: String) {
        json.put(draftKey, value)
        revision++
    }

    fun notificationEnabled(id: Long): Boolean {
        revision
        return json.optJSONObject("notificationIDList")?.bool(id.toString(), false) ?: false
    }

    fun toggleNotification(id: Long, enabled: Boolean) {
        val map = json.optJSONObject("notificationIDList") ?: JSONObject()
        map.put(id.toString(), enabled)
        json.put("notificationIDList", map)
        revision++
    }

    fun snapshot(): String = json.toString()
}

private fun JSONObject.canonicalMonitorSnapshot(): String {
    val out = JSONObject(toString())
    listOf(
        "tags", "path", "pathName", "childrenIDs", "maintenance", "screenshot",
        "dns_last_result", "includeSensitiveData", "humanReadableInterval",
        "globalpingdnsresolvetypeoptions", "hasNotifications", "isParent", "forceInactive",
    ).forEach { out.remove(it) }
    fun parseCsv(raw: String): JSONArray {
        val arr = JSONArray()
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { arr.put(it) }
        return arr
    }
    if (out.has("acceptedStatusCodesText")) {
        out.put("accepted_statuscodes", parseCsv(out.str("acceptedStatusCodesText")))
        out.remove("acceptedStatusCodesText")
    }
    if (out.has("kafkaBrokersText")) {
        out.put("kafkaProducerBrokers", parseCsv(out.str("kafkaBrokersText")))
        out.remove("kafkaBrokersText")
    }
    if (out.has("rabbitmqNodesText")) {
        out.put("rabbitmqNodes", parseCsv(out.str("rabbitmqNodesText")))
        out.remove("rabbitmqNodesText")
    }
    if (out.has("conditionsText")) {
        val text = out.str("conditionsText").trim()
        if (text.isEmpty()) {
            out.put("conditions", JSONArray())
        } else {
            try {
                out.put("conditions", JSONArray(text))
            } catch (_: Exception) {
                out.put("conditions", text)
            }
        }
        out.remove("conditionsText")
    }
    fun normalizeReference(key: String) {
        if (!out.has(key)) return
        val raw = out.str(key).trim()
        out.put(key, if (raw.isBlank() || raw == "null") JSONObject.NULL else (raw.toLongOrNull() ?: raw))
    }
    listOf("parent", "docker_host", "proxyId", "remote_browser").forEach { normalizeReference(it) }
    listOf("authMethod", "responsecheck", "protocol", "ipFamily").forEach { key ->
        if (!out.has(key) || out.isNull(key) || out.str(key).isBlank()) out.put(key, JSONObject.NULL)
    }
    listOf(
        "interval", "retryInterval", "resendInterval", "maxretries", "maxredirects",
        "responseMaxLength", "packetSize", "ping_count", "ping_per_request_timeout",
        "ntpStratumThreshold", "ntpTimeOffsetThreshold", "ntpRootDispersionThreshold",
        "timeout", "screenshot_delay", "port", "manual_status",
    ).forEach { key ->
        if (out.has(key) && !out.isNull(key)) {
            val value = out.opt(key)
            out.put(
                key,
                if (value is Number) {
                    val number = value.toDouble()
                    if (number % 1.0 == 0.0) number.toLong().toString() else number.toString()
                } else {
                    out.str(key).trim()
                },
            )
        }
    }
    return out.toString()
}

private fun monitorTagsOf(monitor: JSONObject?): List<MonitorTag> {
    val tags = mutableListOf<MonitorTag>()
    val arr = monitor?.optJSONArray("tags") ?: JSONArray()
    for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        tags.add(MonitorTag(item))
    }
    return tags
}

internal class MonitorEditRetainedEntry {
    var form: MonitorForm? = null
    var initialSnapshot: String? = null
    var initialActive: Boolean? = null
    var loadingError: String = ""
}

internal class MonitorEditRetainedStore : ViewModel() {
    private val entries = mutableMapOf<String, MonitorEditRetainedEntry>()

    fun entry(key: String): MonitorEditRetainedEntry = entries.getOrPut(key) { MonitorEditRetainedEntry() }

    fun clear(key: String) {
        entries.remove(key)
    }
}

@OptIn(ExperimentalLayoutApi::class)
// Connection-string hints below are examples, not embedded credentials.
@SuppressLint("AuthLeak")
@Composable
fun MonitorEditScreen(
    repository: KumaRepository,
    monitorId: Long?,
    parentId: Long?,
    cloneFromId: Long?,
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
) {
    val monitors by repository.monitors.collectAsStateWithLifecycle()
    val tags by repository.tags.collectAsStateWithLifecycle()
    val notifications by repository.notifications.collectAsStateWithLifecycle()
    val dockerHosts by repository.dockerHosts.collectAsStateWithLifecycle()
    val proxies by repository.proxies.collectAsStateWithLifecycle()
    val remoteBrowsers by repository.remoteBrowsers.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val retainedStore: MonitorEditRetainedStore = viewModel()
    val draftRouteKey = "monitorEdit:${monitorId ?: ""}:${parentId ?: ""}:${cloneFromId ?: ""}"
    // Include the server so a draft retained in memory can never be reused
    // after switching to a different server with colliding monitor IDs.
    val retainedKey = "${repository.serverUrl}|$draftRouteKey"
    val retained = remember(retainedStore, retainedKey) { retainedStore.entry(retainedKey) }
    var form by remember(retained) { mutableStateOf(retained.form) }
    var loadingError by remember(retained) { mutableStateOf(retained.loadingError) }
    var saveError by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var selectedTagIds by rememberSaveable(stateSaver = LongListSaver) { mutableStateOf<List<Long>>(emptyList()) }
    var tagValues by rememberSaveable(stateSaver = TagValuesSaver) { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var extraTagRows by rememberSaveable(stateSaver = MonitorTagListSaver) { mutableStateOf<List<MonitorTag>>(emptyList()) }
    var oldTags by rememberSaveable(stateSaver = MonitorTagListSaver) { mutableStateOf<List<MonitorTag>>(emptyList()) }
    var tagsInitialized by rememberSaveable { mutableStateOf(false) }
    var savedDraft by rememberSaveable(stateSaver = NullableJsonObjectSaver) { mutableStateOf<JSONObject?>(null) }
    // Keep the ID returned by a successful add across rotation/process death so
    // retrying a partially completed save updates that monitor instead of
    // creating a duplicate. The screen state holder clears this when the route
    // is popped, so a new editor never inherits it.
    var createdMonitorId by rememberSaveable { mutableStateOf<Long?>(null) }
    var gameOptions by remember { mutableStateOf<List<GameOption>>(emptyList()) }
    var pm2Options by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var initialSnapshot by remember(retained) { mutableStateOf(retained.initialSnapshot) }
    var initialActive by remember(retained) { mutableStateOf(retained.initialActive) }
    var showDiscard by remember { mutableStateOf(false) }
    var pendingType by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(monitorId, cloneFromId, reloadKey) {
        if (form != null && tagsInitialized) return@LaunchedEffect
        if (form != null) {
            // The route was popped and reopened, so rememberSaveable state
            // (tags, snapshots) was cleared while the activity-scoped retained
            // entry survived. Reload everything from the server instead of
            // reusing a form without its saved tags and snapshot.
            form = null
            initialSnapshot = null
            initialActive = null
            retained.form = null
            retained.initialSnapshot = null
            retained.initialActive = null
        }
        loadingError = ""
        retained.loadingError = ""
        try {
            val requestedId = monitorId ?: createdMonitorId ?: cloneFromId
            val existing = requestedId?.let { repository.getMonitor(it) }
            if (existing == null && requestedId != null) {
                error("This monitor no longer exists. It may have been deleted from another client.")
            }
            val type = existing?.str("type") ?: "http"
            val base = draft(type, existing)
            val cloning = monitorId == null && createdMonitorId == null && cloneFromId != null
            if (existing == null && !cloning && parentId != null) base.put("parent", parentId)
            if (existing == null && !cloning) {
                proxies.firstOrNull { it.bool("default") }?.let { proxy ->
                    val id = proxy.long("id")
                    if (id > 0) base.put("proxyId", id)
                }
                val defaults = JSONObject()
                notifications.filter { it.bool("isDefault") }.forEach { notification ->
                    val id = notification.long("id")
                    if (id > 0) defaults.put(id.toString(), true)
                }
                if (defaults.length() > 0) base.put("notificationIDList", defaults)
            }
            if (existing != null && cloning) {
                base.put("name", "Clone of ${existing.str("name")}")
                base.remove("id")
                base.remove("includeSensitiveData")
                base.remove("maintenance")
                base.remove("childrenIDs")
                base.remove("forceInactive")
                base.remove("path")
                base.remove("pathName")
                base.remove("screenshot")
                if (type == "push") base.remove("pushToken")
            }
            // getMonitor() reports the effective active state and forceInactive.
            // Keep forceInactive on the form so the Active switch stays disabled
            // for a child of a paused group; it is stripped from the save payload.
            if (type == "manual" && existing != null) {
                val existingId = existing.long("id")
                val localStatus = repository.heartbeats.value[existingId]
                    ?.maxByOrNull { it.timeMillis }?.status
                val status = if (localStatus == 0 || localStatus == 1) {
                    localStatus
                } else {
                    try {
                        repository.getMonitorBeats(existingId, 1)
                            .maxByOrNull { it.timeMillis }?.status
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
                if (status == 0 || status == 1) {
                    base.put("manual_status", status)
                } else {
                    // draft() inherits the default (Up); omit it when the
                    // latest state cannot be determined so the server keeps
                    // whatever manual status it already stored.
                    base.remove("manual_status")
                }
            }
            if (type == "globalping" && base.str("subtype", "ping") == "http" && !base.has("responsecheck")) {
                base.put(
                    "responsecheck",
                    when {
                        base.str("keyword").isNotBlank() -> "keyword"
                        base.str("expectedValue").isNotBlank() -> "json-query"
                        else -> JSONObject.NULL
                    },
                )
            }
            if (type == "push" && base.str("pushToken").isBlank()) {
                base.put("pushToken", MonitorCatalog.newPushToken())
            }
            val baseSnapshot = base.canonicalMonitorSnapshot()
            val baseActive = if (existing != null && !cloning) base.bool("active", true) else null
            val merged = savedDraft?.let { restoreMonitorDraft(base, it) } ?: base
            form = MonitorForm(merged).also { retained.form = it }
            initialSnapshot = baseSnapshot.also { retained.initialSnapshot = it }
            initialActive = baseActive.also { retained.initialActive = it }
            if (!tagsInitialized) {
                val parsedTags = monitorTagsOf(existing)
                val grouped = parsedTags.groupBy { it.id }
                oldTags = parsedTags
                selectedTagIds = parsedTags.map { it.id }.distinct()
                tagValues = grouped.mapValues { (_, rows) -> rows.first().value }
                extraTagRows = grouped.values.flatMap { it.drop(1) }
                tagsInitialized = true
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            loadingError = (e.message ?: "Could not load monitor").also { retained.loadingError = it }
        }
    }

    val draftSource = form
    LaunchedEffect(draftSource?.revision, draftSource) {
        if (draftSource != null) {
            savedDraft = sanitizeMonitorDraft(draftSource.json)
        }
    }

    fun exitScreen(action: () -> Unit) {
        retainedStore.clear(retainedKey)
        savedDraft = null
        action()
    }

    val current = form
    if (current == null) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            if (loadingError.isBlank()) {
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                Spacer(Modifier.height(12.dp))
                Text("Loading monitor…", Modifier.align(Alignment.CenterHorizontally))
            } else {
                InfoBanner(loadingError, tone = KumaColors.Down)
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = { reloadKey++ },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("Retry") }
            }
            TextButton(onClick = { exitScreen(onBack) }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Back") }
        }
        return
    }

    fun changeType(newType: String) {
        if (newType == current.text("type")) return
        current.replace(switchMonitorType(current.json, newType))
    }

    fun save() {
        if (saving) return
        saveError = ""
        val json = JSONObject(current.json.toString())
        listOf(
            "name", "url", "hostname", "grpcUrl", "docker_container", "system_service_name",
            "databaseConnectionString", "snmpOid", "location", "game", "mqttTopic",
            "mqttSuccessMessage", "dns_resolve_server", "kafkaProducerTopic", "rabbitmqUsername",
            "radiusUsername", "radiusCalledStationId",
            "radiusCallingStationId", "sshUsername", "sftpPath", "basic_auth_user",
        ).forEach { key ->
            if (json.has(key) && !json.isNull(key) && json.opt(key) is String) {
                json.put(key, json.str(key).trim())
            }
        }
        val name = json.str("name")
        if (name.isBlank()) {
            saveError = "Name is required."
            return
        }
        val type = json.str("type", "http")
        val subtype = json.str("subtype", "ping")
        if (type !in setOf("push", "manual", "group")) {
            val url = json.str("url").trim()
            val host = json.str("hostname").trim()
            val blankUrl = url.isBlank() || url == "http://" || url == "https://" ||
                url == "ws://" || url == "wss://"
            if (MonitorCatalog.usesUrl(type) && blankUrl) {
                saveError = "A URL is required."
                return
            }
            if (MonitorCatalog.usesHostname(type) && host.isBlank()) {
                saveError = "Hostname is required."
                return
            }
            if (type == "grpc-keyword" && json.str("grpcUrl").isBlank()) {
                saveError = "gRPC URL is required."
                return
            }
            if (type == "globalping") {
                if (subtype == "http" && blankUrl) {
                    saveError = "A URL is required."
                    return
                }
                if (subtype != "http" && host.isBlank()) {
                    saveError = "Hostname is required."
                    return
                }
            }
        }
        if (type == "docker" && json.str("docker_container").isBlank()) {
            saveError = "Container name is required."
            return
        }
        if (type == "system-service" && json.str("system_service_name").isBlank()) {
            saveError = "Service name is required."
            return
        }
        if (type == "pm2" && json.str("system_service_name").isBlank()) {
            saveError = "Process name is required."
            return
        }
        if (type == "snmp" && json.str("snmpOid").isBlank()) {
            saveError = "SNMP OID is required."
            return
        }
        if (MonitorCatalog.isDatabase(type) && json.str("databaseConnectionString").isBlank()) {
            saveError = "Connection string is required."
            return
        }
        if (type == "port") {
            val parsedPort = json.str("port").trim().toIntOrNull()
            if (parsedPort == null || parsedPort !in 1..65535) {
                saveError = "Port must be between 1 and 65535."
                return
            }
        }

        val payload = JSONObject(json.toString())
        fun parseCsvArray(raw: String): JSONArray {
            val arr = JSONArray()
            raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { arr.put(it) }
            return arr
        }
        val kafkaBrokers = if (json.has("kafkaBrokersText")) {
            parseCsvArray(json.str("kafkaBrokersText"))
        } else {
            json.optJSONArray("kafkaProducerBrokers") ?: JSONArray()
        }
        if (type == "kafka-producer" && kafkaBrokers.length() == 0) {
            saveError = "At least one Kafka broker (host:port) is required."
            return
        }
        if (json.has("kafkaBrokersText") || type == "kafka-producer") {
            payload.put("kafkaProducerBrokers", kafkaBrokers)
        }
        val rabbitmqNodes = if (json.has("rabbitmqNodesText")) {
            parseCsvArray(json.str("rabbitmqNodesText"))
        } else {
            json.optJSONArray("rabbitmqNodes") ?: JSONArray()
        }
        if (type == "rabbitmq" && rabbitmqNodes.length() == 0) {
            saveError = "At least one RabbitMQ node URL is required."
            return
        }
        if (json.has("rabbitmqNodesText") || type == "rabbitmq") {
            payload.put("rabbitmqNodes", rabbitmqNodes)
        }
        val intValues = mutableMapOf<String, Int>()
        fun checkInt(key: String, label: String, min: Int, default: Int, max: Int = Int.MAX_VALUE): Boolean {
            if (!json.has(key) || json.isNull(key)) {
                intValues[key] = default
                return true
            }
            val raw = json.str(key).trim()
            if (raw.isEmpty()) {
                intValues[key] = default
                return true
            }
            val value = raw.toIntOrNull()
            if (value == null || value < min || value > max) {
                saveError = "$label must be a whole number between $min and $max."
                return false
            }
            intValues[key] = value
            return true
        }
        val intChecks = buildList {
            add(IntCheck("interval", "Interval", 1, MonitorCatalog.defaultInterval(type)))
            add(IntCheck("retryInterval", "Retry interval", 1, 60))
            add(IntCheck("resendInterval", "Resend interval", 0, 0))
            add(IntCheck("maxretries", "Max retries", 0, 0))
            add(IntCheck("maxredirects", "Max redirects", 0, 10))
            add(IntCheck("responseMaxLength", "Response max length", 0, 1024, MAX_RESPONSE_BODY_LENGTH))
            if (type == "ping") {
                add(IntCheck("packetSize", "Packet size", PING_PACKET_SIZE_MIN, 56, PING_PACKET_SIZE_MAX))
                add(IntCheck("ping_count", "Ping count", PING_COUNT_MIN, 3, PING_COUNT_MAX))
                add(IntCheck("ping_per_request_timeout", "Per-request timeout", PING_PER_REQUEST_TIMEOUT_MIN, 2, PING_PER_REQUEST_TIMEOUT_MAX))
            } else if (type == "globalping" && subtype == "ping") {
                add(IntCheck("ping_count", "Ping count", PING_COUNT_MIN, 3, PING_COUNT_MAX))
            }
            if (type == "ntp") {
                add(IntCheck("ntpStratumThreshold", "NTP stratum threshold", 0, 5))
                add(IntCheck("ntpTimeOffsetThreshold", "NTP time offset threshold", 0, 1000))
                add(IntCheck("ntpRootDispersionThreshold", "NTP root dispersion threshold", 0, 500))
            }
        }
        for (check in intChecks) {
            if (!checkInt(check.key, check.label, check.min, check.default, check.max)) return
        }
        fun intOrDefault(key: String, default: Int): Int =
            intValues[key] ?: json.str(key).trim().toIntOrNull()?.takeIf { it > 0 } ?: default
        // Non-ping monitors accept fractional seconds and 0. Ping rounds its
        // global deadline to a whole number and has its own limits.
        val numberValues = mutableMapOf<String, Number>()
        fun checkNumber(key: String, label: String, min: Double, default: Double): Boolean {
            if (!json.has(key) || json.isNull(key)) {
                numberValues[key] = default
                return true
            }
            val raw = json.str(key).trim()
            if (raw.isEmpty()) {
                numberValues[key] = default
                return true
            }
            val value = raw.toDoubleOrNull()
            if (value == null || !value.isFinite() || value < min) {
                saveError = "$label must be a number of at least $min."
                return false
            }
            numberValues[key] = value
            return true
        }
        if (!checkNumber("timeout", "Timeout", 0.0, MonitorCatalog.defaultTimeout(type).toDouble())) return
        if (!checkNumber("screenshot_delay", "Screenshot delay", 0.0, 0.0)) return
        if (json.has("acceptedStatusCodesText")) {
            payload.put("accepted_statuscodes", parseCsvArray(json.str("acceptedStatusCodesText")))
        }
        payload.put("headers", json.str("headers"))
        payload.put("notificationIDList", json.optJSONObject("notificationIDList") ?: JSONObject())
        val portRaw = if (json.isNull("port")) "" else json.str("port").trim()
        val port = if (portRaw.isNotBlank()) {
            val parsed = portRaw.toIntOrNull()
            if (parsed == null || parsed !in 0..65535) {
                saveError = "Port must be between 0 and 65535."
                return
            }
            if (parsed == 0) MonitorCatalog.defaultPort(type, json.str("subtype")) else parsed
        } else {
            MonitorCatalog.defaultPort(type, json.str("subtype"))
        }
        val portRequired = when {
            type == "gamedig" -> false
            type == "globalping" -> subtype == "dns" ||
                (subtype == "ping" && json.str("protocol", "ICMP") == "TCP")
            else -> MonitorCatalog.usesPort(type) || type == "port"
        }
        if (portRequired && port !in 1..65535) {
            saveError = if (port == 0) "Port is required." else "Port must be between 1 and 65535."
            return
        }
        payload.put("port", port)
        payload.put("interval", intValues.getValue("interval"))
        payload.put("retryInterval", intValues.getValue("retryInterval"))
        payload.put("resendInterval", intValues.getValue("resendInterval"))
        payload.put("maxretries", intValues.getValue("maxretries"))
        val timeoutValue = numberValues.getValue("timeout").toDouble()
        payload.put(
            "timeout",
            if (type == "ping") kotlin.math.round(timeoutValue).toInt()
            else if (timeoutValue % 1.0 == 0.0) timeoutValue.toInt() else timeoutValue,
        )
        payload.put("maxredirects", intValues.getValue("maxredirects"))
        payload.put("responseMaxLength", intValues.getValue("responseMaxLength"))
        val delayValue = numberValues.getValue("screenshot_delay").toDouble()
        payload.put(
            "screenshot_delay",
            if (delayValue % 1.0 == 0.0) delayValue.toInt() else delayValue,
        )
        payload.put("packetSize", intOrDefault("packetSize", 56))
        payload.put("ping_count", intOrDefault("ping_count", 3))
        payload.put("ping_per_request_timeout", intOrDefault("ping_per_request_timeout", 2))
        payload.put("ntpStratumThreshold", intValues["ntpStratumThreshold"] ?: json.str("ntpStratumThreshold").trim().toIntOrNull()?.coerceAtLeast(0) ?: 5)
        payload.put("ntpTimeOffsetThreshold", intValues["ntpTimeOffsetThreshold"] ?: json.str("ntpTimeOffsetThreshold").trim().toIntOrNull()?.coerceAtLeast(0) ?: 1000)
        payload.put("ntpRootDispersionThreshold", intValues["ntpRootDispersionThreshold"] ?: json.str("ntpRootDispersionThreshold").trim().toIntOrNull()?.coerceAtLeast(0) ?: 500)
        payload.put("ping_numeric", json.bool("ping_numeric"))
        payload.put("retryOnlyOnStatusCodeFailure", json.bool("retryOnlyOnStatusCodeFailure"))
        if (type == "push" && json.str("pushToken").trim().length != 32) {
            payload.put("pushToken", MonitorCatalog.newPushToken())
        }

        val accepted = payload.optJSONArray("accepted_statuscodes")
        if (accepted == null || accepted.length() == 0) {
            val fallback = if (type == "websocket-upgrade") "1000" else "200-299"
            payload.put("accepted_statuscodes", JSONArray().put(fallback))
        }
        if (json.has("conditionsText")) {
            val conditionsText = json.str("conditionsText").trim()
            if (conditionsText.isEmpty()) {
                payload.put("conditions", JSONArray())
            } else {
                try {
                    payload.put("conditions", JSONArray(conditionsText))
                } catch (e: Exception) {
                    saveError = "Conditions must be a valid JSON array."
                    return
                }
            }
        }

        if (json.isNull("parent") || json.str("parent").isBlank() || json.str("parent") == "null") {
            payload.put("parent", JSONObject.NULL)
        } else {
            payload.put("parent", json.str("parent").toLongOrNull() ?: JSONObject.NULL)
        }
        // Picker values are stored as strings in the form, but the server stores
        // these references as numeric IDs (or null).
        listOf("docker_host", "proxyId", "remote_browser").forEach { key ->
            val value = json.str(key).trim().toLongOrNull()
            payload.put(key, value ?: JSONObject.NULL)
        }
        if (json.str("authMethod").isBlank()) payload.put("authMethod", JSONObject.NULL)

        // These are read-only/computed values from getMonitor and the web client.
        // The server maps every payload key to a column, so they must not be sent back.
        listOf(
            "tags", "path", "pathName", "childrenIDs",
            "forceInactive", "maintenance", "screenshot", "dns_last_result",
            "includeSensitiveData", "humanReadableInterval",
            "globalpingdnsresolvetypeoptions", "conditionsText", "acceptedStatusCodesText",
            "kafkaBrokersText", "rabbitmqNodesText", "hasNotifications", "isParent",
        ).forEach { payload.remove(it) }
        val validationError = validateMonitorPayloadBeforeSend(payload)
        if (validationError != null) {
            saveError = validationError
            return
        }

        val initialActiveValue = initialActive
        val forceInactiveValue = json.bool("forceInactive")
        val desiredActive = payload.bool("active", true)
        val selectedParentId = json.str("parent").trim().toLongOrNull()
        val parentGroupPaused = selectedParentId?.let { id ->
            monitors.firstOrNull { it.id == id }?.let { it.type == "group" && !it.active }
        } == true
        val selectedTagsSnapshot = selectedTagIds.distinct()
        val tagValuesSnapshot = tagValues.toMap()
        val extraTagRowsSnapshot = extraTagRows.toList()
        val oldTagsSnapshot = oldTags
        val catalogTagsSnapshot = tags
        val existingMonitorId = monitorId
        val cloneMode = monitorId == null && createdMonitorId == null && cloneFromId != null

        saving = true
        scope.launch {
            var savedId: Long? = null
            try {
                // Reuse the ID returned by an earlier add if tag syncing failed
                // and the user retries, so we do not create duplicate monitors.
                val targetId = existingMonitorId ?: createdMonitorId
                val id = if (targetId == null) {
                    repository.addMonitor(payload).also { createdMonitorId = it }
                } else {
                    // Uptime Kuma's editMonitor ignores the `active` flag. Only
                    // apply pause/resume when the user changes this monitor's
                    // own Active switch relative to its initial state; never
                    // infer it from the effective/parent-paused value, and never
                    // try to resume a child of a paused group (forceInactive).
                    payload.put("id", targetId)
                    repository.editMonitor(payload)
                    val initial = initialActiveValue
                    if (initial != null && desiredActive != initial &&
                        !forceInactiveValue && !parentGroupPaused
                    ) {
                        if (desiredActive) {
                            repository.resumeMonitor(targetId)
                        } else {
                            repository.pauseMonitor(targetId)
                        }
                    }
                    targetId
                }
                savedId = id
                val primaryTags = selectedTagsSnapshot.mapNotNull { tagId ->
                    val existingTag = oldTagsSnapshot.firstOrNull { it.id == tagId }
                    val catalogTag = catalogTagsSnapshot.firstOrNull { it.id == tagId }
                    val value = tagValuesSnapshot[tagId] ?: existingTag?.value ?: ""
                    when {
                        catalogTag != null -> MonitorTag(
                            JSONObject()
                                .put("id", catalogTag.id)
                                .put("tag_id", catalogTag.id)
                                .put("name", catalogTag.name)
                                .put("color", catalogTag.color)
                                .put("value", value),
                        )
                        existingTag != null -> MonitorTag(
                            JSONObject(existingTag.json.toString()).put("value", value),
                        )
                        else -> null
                    }
                }
                val selectedSet = selectedTagsSnapshot.toSet()
                val newTags = primaryTags + extraTagRowsSnapshot.filter { it.id in selectedSet }
                // Reconcile against the server's current tag rows. This makes a
                // retry after a partially failed sync idempotent for new,
                // cloned and edited monitors alike.
                val tagBase = repository.getMonitor(id)?.let(::monitorTagsOf)
                    ?: if (existingMonitorId == null || cloneMode) emptyList() else oldTagsSnapshot
                repository.syncMonitorTags(id, tagBase, newTags)
            } catch (e: CancellationException) {
                saving = false
                throw e
            } catch (e: Exception) {
                saveError = e.message ?: "Could not save monitor"
                saving = false
                return@launch
            }
            val id = savedId ?: run {
                saving = false
                return@launch
            }
            // The monitor is already saved. A refresh failure must not keep the
            // user on this screen where a retry could repeat the whole save.
            // Keep `saving` set until navigation completes so the Save button
            // cannot trigger a second concurrent save during the refresh.
            try {
                repository.refreshAll()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                repository.notify("Monitor saved, but the list could not be refreshed.")
            }
            retainedStore.clear(retainedKey)
            savedDraft = null
            onSaved(id)
        }
    }

    val type = current.text("type", "http")
    val parentIdValue = current.text("parent").trim().toLongOrNull()
    val selectedParent = parentIdValue?.let { id -> monitors.firstOrNull { it.id == id } }
    val parentPaused = selectedParent?.let { it.type == "group" && !it.active } == true
    val formRevision = current.revision
    val initialTagPairs = remember(oldTags) { oldTags.map { it.id to it.value }.toSet() }
    val currentTagPairs = buildSet {
        selectedTagIds.distinct().forEach { tagId -> add(tagId to (tagValues[tagId] ?: "")) }
        extraTagRows.filter { it.id in selectedTagIds }.forEach { add(it.id to it.value) }
    }
    val tagDirty = currentTagPairs != initialTagPairs
    val dirty = initialSnapshot != null && (
        current.json.canonicalMonitorSnapshot() != initialSnapshot || tagDirty
    )
    fun attemptBack() {
        if (saving) return
        if (dirty) showDiscard = true else exitScreen(onBack)
    }
    BackHandler {
        attemptBack()
    }

    // A group cannot be moved under itself or one of its descendants.
    val unavailableParents = mutableSetOf<Long>()
    fun markDescendants(id: Long) {
        monitors.firstOrNull { it.id == id }?.childrenIds?.forEach { child ->
            if (unavailableParents.add(child)) markDescendants(child)
        }
    }
    monitorId?.let { unavailableParents.add(it); markDescendants(it) }
    val groups = monitors.filter { it.type == "group" && it.id !in unavailableParents }
    val parentValue = current.text("parent").let { if (it == "null") "" else it }
    val defaultStatusCode = if (type == "websocket-upgrade") "1000" else "200-299"
    val statusCodeText = current.rawText("acceptedStatusCodesText") {
        current.csv("accepted_statuscodes").ifBlank { defaultStatusCode }
    }

    LaunchedEffect(type) {
        if (type == "gamedig" && gameOptions.isEmpty()) {
            gameOptions = try {
                val arr = repository.getGameList()
                (0 until arr.length()).mapNotNull { index ->
                    val item = arr.optJSONObject(index) ?: return@mapNotNull null
                    val key = item.optJSONArray("keys")?.optString(0).orEmpty()
                    if (key.isBlank()) null else {
                        val options = item.opt("options")
                        val port = when (options) {
                            is JSONObject -> options.optInt("port", 0)
                            is String -> try {
                                JSONObject(options).optInt("port", 0)
                            } catch (_: Exception) {
                                0
                            }
                            else -> 0
                        }
                        GameOption(key, item.str("pretty", key), port)
                    }
                }.sortedBy { it.label }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
        if (type == "pm2" && pm2Options.isEmpty()) {
            pm2Options = try {
                val arr = repository.getPM2ProcessList()
                (0 until arr.length()).mapNotNull { index ->
                    val item = arr.optJSONObject(index) ?: return@mapNotNull null
                    val name = item.str("name").ifBlank { item.str("pm_id") }
                    if (name.isBlank()) null else name to name
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            if (monitorId == null) {
                if (cloneFromId != null) "Clone monitor" else "New monitor"
            } else "Edit monitor",
            subtitle = current.text("name").ifBlank { MonitorCatalog.label(type) },
            onBack = { attemptBack() },
            actions = {
                TextButton(onClick = { save() }, enabled = !saving) {
                    Text(if (saving) "Saving…" else "Save")
                }
            },
        )
        if (saveError.isNotBlank()) {
            InfoBanner(saveError, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down)
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
        item {
            FormSection("Monitor") {
                Field("Name", current.text("name"), { current.set("name", it) }, placeholder = "My website")
                SearchablePickerField(
                    "Monitor type",
                    type,
                    MonitorCatalog.types.map { it to MonitorCatalog.label(it) },
                    { newType -> if (newType != type) pendingType = newType },
                    dialogTitle = "Monitor type",
                    searchPlaceholder = "Search monitor types…",
                )
                SearchablePickerField(
                    "Parent group",
                    parentValue,
                    listOf("" to "No group") + groups.map { it.id.toString() to it.name },
                    { current.set("parent", if (it.isBlank()) JSONObject.NULL else it) },
                    dialogTitle = "Parent group",
                    searchPlaceholder = "Search groups…",
                )
                if (type == "push") {
                    InfoBanner(
                        "Save the monitor, then copy the push URL from its details. The URL contains a secret token.",
                    )
                }
                when {
                    MonitorCatalog.usesUrl(type) -> {
                        Field("URL", current.text("url"), { current.set("url", it) }, keyboardType = KeyboardType.Uri, placeholder = "https://example.com")
                        if (type != "websocket-upgrade") {
                            PickerField(
                                "Method", current.text("method", "GET"),
                                listOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS").map { it to it },
                                { current.set("method", it) },
                            )
                        }
                    }
                    type == "globalping" -> {
                        val gpSubtype = current.text("subtype", "ping")
                        PickerField(
                            "Subtype", gpSubtype,
                            listOf("http", "ping", "dns").map { it to it.uppercase() },
                            { newSubtype ->
                                val oldSubtype = current.text("subtype", "ping")
                                if (oldSubtype != newSubtype) {
                                    val oldPort = current.text("port").trim().toIntOrNull()
                                    val oldDefault = MonitorCatalog.defaultPort("globalping", oldSubtype)
                                    current.set("subtype", newSubtype)
                                    current.set(
                                        "protocol",
                                        when (newSubtype) {
                                            "ping" -> "ICMP"
                                            "dns" -> "UDP"
                                            else -> JSONObject.NULL
                                        },
                                    )
                                    if (oldPort == null || oldPort == 0 || oldPort == oldDefault) {
                                        current.set("port", MonitorCatalog.defaultPort("globalping", newSubtype))
                                    }
                                    if (newSubtype == "http") {
                                        current.set(
                                            "responsecheck",
                                            when {
                                                current.text("keyword").isNotBlank() -> "keyword"
                                                current.text("expectedValue").isNotBlank() -> "json-query"
                                                else -> JSONObject.NULL
                                            },
                                        )
                                    }
                                }
                            },
                        )
                        if (gpSubtype == "http") {
                            Field("URL", current.text("url"), { current.set("url", it) }, keyboardType = KeyboardType.Uri)
                        } else {
                            Field("Hostname", current.text("hostname"), { current.set("hostname", it) })
                        }
                        if (gpSubtype == "dns" || (gpSubtype == "ping" && current.text("protocol", "ICMP") == "TCP")) {
                            Field(
                                "Port",
                                current.text("port"),
                                { current.set("port", it.filter(Char::isDigit)) },
                                keyboardType = KeyboardType.Number,
                            )
                        }
                        Field(
                            "Location", current.text("location", "world"), { current.set("location", it) },
                            supporting = "Globalping region, for example world, Europe, Germany, or amazon+germany.",
                        )
                        PickerField(
                            "IP family",
                            current.text("ipFamily"),
                            MonitorCatalog.ipFamilyOptions,
                            { current.set("ipFamily", if (it.isBlank()) JSONObject.NULL else it) },
                        )
                        val protocolValue = when (gpSubtype) {
                            "ping" -> current.text("protocol", "ICMP").ifBlank { "ICMP" }
                            "dns" -> current.text("protocol", "UDP").ifBlank { "UDP" }
                            else -> current.text("protocol")
                        }
                        PickerField(
                            "Protocol",
                            protocolValue,
                            when (gpSubtype) {
                                "ping" -> listOf("ICMP" to "ICMP", "TCP" to "TCP")
                                "dns" -> listOf("UDP" to "UDP", "TCP" to "TCP")
                                else -> listOf("" to "Automatic", "HTTP2" to "HTTP2")
                            },
                            { current.set("protocol", if (it.isBlank()) JSONObject.NULL else it) },
                        )
                        if (gpSubtype == "http" || gpSubtype == "dns") {
                            Field(
                                "Resolver server", current.text("dns_resolve_server"),
                                { current.set("dns_resolve_server", it) },
                                supporting = "Optional DNS resolver used for the measurement.",
                            )
                        }
                        if (gpSubtype == "dns") {
                            PickerField(
                                "Record type", current.text("dns_resolve_type", "A"),
                                listOf(
                                    "A", "AAAA", "ANY", "CNAME", "DNSKEY", "DS", "HTTPS", "MX",
                                    "NS", "NSEC", "PTR", "RRSIG", "SOA", "SRV", "SVCB", "TXT",
                                ).map { it to it },
                                { current.set("dns_resolve_type", it) },
                            )
                            Field(
                                "Record match (regex)", current.text("keyword"),
                                { current.set("keyword", it) },
                                supporting = "Optional regular expression matched against the DNS answer.",
                            )
                        }
                        if (gpSubtype == "ping") {
                            Field(
                                "Ping count", current.text("ping_count", "3"),
                                { current.set("ping_count", it.filter(Char::isDigit)) },
                                keyboardType = KeyboardType.Number,
                                supporting = "1-100 packets.",
                            )
                        }
                    }
                    type == "grpc-keyword" -> {
                        Field("gRPC URL", current.text("grpcUrl"), { current.set("grpcUrl", it) }, keyboardType = KeyboardType.Uri, placeholder = "host:port")
                    }
                    type == "docker" -> {
                        PickerField(
                            "Docker host",
                            current.text("docker_host"),
                            dockerHosts.map { it.str("id") to it.str("name") },
                            { current.set("docker_host", it) },
                            placeholder = "Select a configured Docker host",
                        )
                        if (dockerHosts.isEmpty()) {
                            Text(
                                "Add a Docker host in Settings before saving this monitor.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Field("Container", current.text("docker_container"), { current.set("docker_container", it) }, placeholder = "container-name")
                    }
                    type == "system-service" -> {
                        Field("Service name", current.text("system_service_name"), { current.set("system_service_name", it) }, placeholder = "nginx.service")
                    }
                    type == "pm2" -> {
                        if (pm2Options.isNotEmpty()) {
                            val currentProcess = current.text("system_service_name")
                            val choices = pm2Options.toMutableList()
                            if (currentProcess.isNotBlank() && choices.none { it.first == currentProcess }) {
                                choices.add(0, currentProcess to currentProcess)
                            }
                            SearchablePickerField(
                                "Process name",
                                currentProcess,
                                listOf("" to "Select a process") + choices,
                                { current.set("system_service_name", it) },
                                dialogTitle = "PM2 process",
                                searchPlaceholder = "Search processes…",
                            )
                        } else {
                            Field("Process name", current.text("system_service_name"), { current.set("system_service_name", it) }, placeholder = "my-process")
                        }
                    }
                    else -> {
                        if (MonitorCatalog.usesHostname(type)) {
                            Field(
                                "Hostname",
                                current.text("hostname"),
                                { current.set("hostname", it) },
                                supporting = if (type == "mqtt") {
                                    "Include the scheme, for example mqtt://broker:1883, mqtts://broker:8883, ws://broker:8083 or wss://broker:8084."
                                } else {
                                    null
                                },
                            )
                        }
                        if (MonitorCatalog.usesPort(type) || type == "port") {
                            Field(
                                "Port", current.text("port"),
                                { current.set("port", it.filter(Char::isDigit)) },
                                keyboardType = KeyboardType.Number,
                            )
                        }
                        if (type == "port") {
                            PickerField(
                                "SSL/TLS",
                                current.text("smtpSecurity", "nostarttls"),
                                listOf(
                                    "nostarttls" to "None",
                                    "secure" to "SSL/TLS",
                                    "starttls" to "STARTTLS",
                                ),
                                { current.set("smtpSecurity", it) },
                            )
                            PickerField(
                                "Expected TLS alert",
                                current.text("expectedTlsAlert", "none"),
                                listOf(
                                    "none" to "None (successful connection)",
                                    "certificate_required" to "certificate_required (116)",
                                    "bad_certificate" to "bad_certificate (42)",
                                    "certificate_unknown" to "certificate_unknown (46)",
                                    "unknown_ca" to "unknown_ca (48)",
                                    "access_denied" to "access_denied (49)",
                                    "handshake_failure" to "handshake_failure (40)",
                                    "certificate_expired" to "certificate_expired (45)",
                                    "certificate_revoked" to "certificate_revoked (44)",
                                ),
                                { current.set("expectedTlsAlert", it) },
                            )
                            Text(
                                "A TLS alert counts as an expected result for this port check.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Field(
                    "Description", current.text("description"), { current.set("description", it) },
                    singleLine = false, minLines = 2, maxLines = 4,
                )
                if (type == "manual") {
                    PickerField(
                        "Manual status",
                        current.text("manual_status", "1"),
                        listOf("1" to "Up", "0" to "Down"),
                        { current.set("manual_status", it.toIntOrNull() ?: 1) },
                    )
                }
                val forceInactive = current.bool("forceInactive")
                val activeLocked = parentPaused || forceInactive
                SwitchRow(
                    "Active",
                    current.bool("active", true),
                    { current.set("active", it) },
                    subtitle = if (activeLocked) {
                        "The parent group is paused. This monitor's own state cannot be changed until the group resumes."
                    } else {
                        null
                    },
                    enabled = !activeLocked,
                )
            }
        }

        if (type == "http" || type == "keyword" || type == "json-query" || type == "real-browser" ||
            type == "websocket-upgrade" ||
            (type == "globalping" && current.text("subtype", "ping") == "http") ||
            type == "grpc-keyword"
        ) {
            item {
                FormSection("Request") {
                    if (type != "grpc-keyword" && type != "globalping") {
                        val method = current.text("method", "GET")
                        if (method == "POST" || method == "PUT" || method == "PATCH" || method == "DELETE") {
                            Field(
                                "Body", current.text("body"), { current.set("body", it) },
                                singleLine = false, minLines = 3, maxLines = 8,
                            )
                            PickerField(
                                "Body encoding", current.text("httpBodyEncoding", "json"),
                                listOf("json" to "JSON", "form" to "x-www-form-urlencoded", "xml" to "XML"),
                                { current.set("httpBodyEncoding", it) },
                            )
                        }
                        Field(
                            "Headers", current.text("headers"), { current.set("headers", it) },
                            singleLine = false, minLines = 2, maxLines = 5,
                            supporting = "JSON object, for example {\"Authorization\":\"Bearer …\"}",
                        )
                        PickerField(
                            "Authentication", current.text("authMethod"),
                            listOf(
                                "" to "None", "basic" to "HTTP Basic", "ntlm" to "NTLM",
                                "bearer" to "Bearer token", "oauth2-cc" to "OAuth2 client credentials",
                                "mtls" to "mTLS",
                            ),
                            { current.set("authMethod", it) },
                        )
                        when (current.text("authMethod")) {
                            "basic", "ntlm" -> {
                                Field("Username", current.text("basic_auth_user"), { current.set("basic_auth_user", it) })
                                PasswordField("Password", current.text("basic_auth_pass"), { current.set("basic_auth_pass", it) })
                                if (current.text("authMethod") == "ntlm") {
                                    Field("Domain", current.text("authDomain"), { current.set("authDomain", it) })
                                    Field("Workstation", current.text("authWorkstation"), { current.set("authWorkstation", it) })
                                }
                            }
                            "bearer" -> PasswordField("Bearer token", current.text("bearer_token"), { current.set("bearer_token", it) })
                            "oauth2-cc" -> {
                                PickerField(
                                    "Token auth method", current.text("oauth_auth_method", "client_secret_basic"),
                                    listOf("client_secret_basic", "client_secret_post").map { it to it },
                                    { current.set("oauth_auth_method", it) },
                                )
                                Field("Token URL", current.text("oauth_token_url"), { current.set("oauth_token_url", it) }, keyboardType = KeyboardType.Uri)
                                Field("Client ID", current.text("oauth_client_id"), { current.set("oauth_client_id", it) })
                                PasswordField("Client secret", current.text("oauth_client_secret"), { current.set("oauth_client_secret", it) })
                                Field("Scopes", current.text("oauth_scopes"), { current.set("oauth_scopes", it) })
                                Field("Audience", current.text("oauth_audience"), { current.set("oauth_audience", it) })
                            }
                            "mtls" -> {
                                Field("CA certificate", current.text("tlsCa"), { current.set("tlsCa", it) }, singleLine = false, minLines = 2, maxLines = 6)
                                Field("Client certificate", current.text("tlsCert"), { current.set("tlsCert", it) }, singleLine = false, minLines = 2, maxLines = 6)
                                Field("Client key", current.text("tlsKey"), { current.set("tlsKey", it) }, singleLine = false, minLines = 2, maxLines = 6)
                            }
                        }
                    }
                    if (type == "globalping" && current.text("subtype", "ping") == "http") {
                        PickerField(
                            "Method", current.text("method", "GET"),
                            listOf("HEAD", "GET", "OPTIONS").map { it to it },
                            { current.set("method", it) },
                        )
                        Field(
                            "Headers", current.text("headers"), { current.set("headers", it) },
                            singleLine = false, minLines = 2, maxLines = 5,
                            supporting = "JSON object, for example {\"Authorization\":\"Bearer …\"}",
                        )
                        PickerField(
                            "Authentication", current.text("authMethod"),
                            listOf(
                                "" to "None", "basic" to "HTTP Basic",
                                "bearer" to "Bearer token", "oauth2-cc" to "OAuth2 client credentials",
                            ),
                            { current.set("authMethod", if (it.isBlank()) JSONObject.NULL else it) },
                        )
                        when (current.text("authMethod")) {
                            "basic" -> {
                                Field("Username", current.text("basic_auth_user"), { current.set("basic_auth_user", it) })
                                PasswordField("Password", current.text("basic_auth_pass"), { current.set("basic_auth_pass", it) })
                            }
                            "bearer" -> PasswordField("Bearer token", current.text("bearer_token"), { current.set("bearer_token", it) })
                            "oauth2-cc" -> {
                                PickerField(
                                    "Token auth method", current.text("oauth_auth_method", "client_secret_basic"),
                                    listOf("client_secret_basic", "client_secret_post").map { it to it },
                                    { current.set("oauth_auth_method", it) },
                                )
                                Field("Token URL", current.text("oauth_token_url"), { current.set("oauth_token_url", it) }, keyboardType = KeyboardType.Uri)
                                Field("Client ID", current.text("oauth_client_id"), { current.set("oauth_client_id", it) })
                                PasswordField("Client secret", current.text("oauth_client_secret"), { current.set("oauth_client_secret", it) })
                                Field("Scopes", current.text("oauth_scopes"), { current.set("oauth_scopes", it) })
                                Field("Audience", current.text("oauth_audience"), { current.set("oauth_audience", it) })
                            }
                        }
                        PickerField(
                            "Check for", current.text("responsecheck"),
                            listOf("" to "None", "keyword" to "Keyword", "json-query" to "JSON query"),
                            { selected ->
                                current.set("responsecheck", if (selected.isBlank()) JSONObject.NULL else selected)
                                if (selected != "keyword") current.set("keyword", "")
                                if (selected != "json-query") current.set("expectedValue", "")
                            },
                        )
                        if (current.text("responsecheck") == "keyword") {
                            Field("Keyword", current.text("keyword"), { current.set("keyword", it) })
                            SwitchRow("Invert keyword", current.bool("invertKeyword"), { current.set("invertKeyword", it) })
                        }
                        if (current.text("responsecheck") == "json-query") {
                            Field("JSON path", current.text("jsonPath", "$"), { current.set("jsonPath", it) }, placeholder = "$.data.status")
                            PickerField(
                                "Operator", current.text("jsonPathOperator", "=="),
                                listOf("==", "!=", ">", ">=", "<", "<=", "contains").map { it to it },
                                { current.set("jsonPathOperator", it) },
                            )
                            Field("Expected value", current.text("expectedValue"), { current.set("expectedValue", it) })
                        }
                    }
                    if (type == "keyword") {
                        Field("Keyword", current.text("keyword"), { current.set("keyword", it) })
                        SwitchRow("Invert keyword", current.bool("invertKeyword"), { current.set("invertKeyword", it) })
                    }
                    if (type == "json-query") {
                        Field("JSON path", current.text("jsonPath", "$"), { current.set("jsonPath", it) }, placeholder = "$.data.status")
                        PickerField(
                            "Operator", current.text("jsonPathOperator", "=="),
                            listOf("==", "!=", ">", ">=", "<", "<=", "contains").map { it to it },
                            { current.set("jsonPathOperator", it) },
                        )
                        Field("Expected value", current.text("expectedValue"), { current.set("expectedValue", it) })
                    }
                    if (type == "real-browser") {
                        Field(
                            "Screenshot delay (ms)", current.text("screenshot_delay"),
                            { current.set("screenshot_delay", it.filter { ch -> ch.isDigit() || ch == '.' }) },
                            keyboardType = KeyboardType.Decimal,
                        )
                        PickerField(
                            "Remote browser", current.text("remote_browser"),
                            listOf("" to "Default browser") + remoteBrowsers.map { it.str("id") to it.str("name") },
                            { current.set("remote_browser", it) },
                        )
                    }
                    if (type == "websocket-upgrade") {
                        Field("Subprotocol", current.text("wsSubprotocol"), { current.set("wsSubprotocol", it) })
                        SwitchRow(
                            "Ignore Sec-WebSocket-Accept header",
                            current.bool("wsIgnoreSecWebsocketAcceptHeader"),
                            { current.set("wsIgnoreSecWebsocketAcceptHeader", it) },
                        )
                    }
                    if (type == "grpc-keyword") {
                        Field("Service name", current.text("grpcServiceName"), { current.set("grpcServiceName", it) })
                        Field("Method", current.text("grpcMethod"), { current.set("grpcMethod", it) })
                        Field(
                            "Metadata",
                            current.text("grpcMetadata"),
                            { current.set("grpcMetadata", it) },
                            singleLine = false,
                            minLines = 2,
                            maxLines = 6,
                            supporting = "JSON object of request metadata headers.",
                        )
                        SwitchRow("Enable TLS", current.bool("grpcEnableTls"), { current.set("grpcEnableTls", it) })
                        Field(
                            "Proto file",
                            current.text("grpcProtobuf").let { if (it == "true" || it == "false") "" else it },
                            { current.set("grpcProtobuf", it) },
                            singleLine = false,
                            minLines = 2,
                            maxLines = 6,
                            supporting = "Paste the .proto definition for this gRPC service.",
                        )
                        Field("Body", current.text("grpcBody"), { current.set("grpcBody", it) }, singleLine = false, minLines = 2, maxLines = 6)
                        Field("Keyword", current.text("keyword"), { current.set("keyword", it) })
                        SwitchRow("Invert keyword", current.bool("invertKeyword"), { current.set("invertKeyword", it) })
                    }
                }
            }
        }

        if (type == "dns") {
            item {
                FormSection("DNS") {
                    PickerField(
                        "Record type", current.text("dns_resolve_type", "A"),
                        listOf("A", "AAAA", "CNAME", "MX", "TXT", "NS", "SOA", "PTR", "SRV", "CAA", "TLSA", "DS").map { it to it },
                        { current.set("dns_resolve_type", it) },
                    )
                    Field("Resolver server", current.text("dns_resolve_server"), { current.set("dns_resolve_server", it) }, supporting = "Leave empty to use the system resolver.")
                }
            }
        }

        if (type == "mqtt") {
            item {
                FormSection("MQTT") {
                    Field("Username", current.text("mqttUsername"), { current.set("mqttUsername", it) })
                    PasswordField("Password", current.text("mqttPassword"), { current.set("mqttPassword", it) })
                    Field("Topic", current.text("mqttTopic"), { current.set("mqttTopic", it) })
                    if (isMqttWebsocketHostname(current.text("hostname"))) {
                        Field("WebSocket path", current.text("mqttWebsocketPath"), { current.set("mqttWebsocketPath", it) })
                    }
                    PickerField(
                        "Check type", current.text("mqttCheckType", "keyword"),
                        listOf("keyword", "json-query").map { it to it },
                        { current.set("mqttCheckType", it) },
                    )
                    if (current.text("mqttCheckType", "keyword") == "keyword") {
                        Field("Success message", current.text("mqttSuccessMessage"), { current.set("mqttSuccessMessage", it) })
                    } else {
                        Field(
                            "JSON query",
                            current.text("jsonPath", "$"),
                            { current.set("jsonPath", it) },
                            supporting = "JSONata expression, for example $.status.",
                        )
                        Field("Expected value", current.text("expectedValue"), { current.set("expectedValue", it) })
                    }
                }
            }
        }

        if (type == "kafka-producer") {
            item {
                FormSection("Kafka") {
                    Field(
                        "Brokers",
                        current.rawText("kafkaBrokersText") { current.csv("kafkaProducerBrokers") },
                        { current.setRawText("kafkaBrokersText", it) },
                        supporting = "Comma-separated host:port list.",
                    )
                    Field("Topic", current.text("kafkaProducerTopic"), { current.set("kafkaProducerTopic", it) })
                    Field("Message", current.text("kafkaProducerMessage"), { current.set("kafkaProducerMessage", it) }, singleLine = false, minLines = 2, maxLines = 5)
                    SwitchRow("Use SSL", current.bool("kafkaProducerSsl"), { current.set("kafkaProducerSsl", it) })
                    SwitchRow("Allow automatic topic creation", current.bool("kafkaProducerAllowAutoTopicCreation"), { current.set("kafkaProducerAllowAutoTopicCreation", it) })
                    PickerField(
                        "SASL mechanism", current.sasl("mechanism", "None"),
                        listOf("None", "plain", "scram-sha-256", "scram-sha-512", "aws").map { it to it },
                        { current.setSasl("mechanism", it) },
                    )
                    val mechanism = current.sasl("mechanism", "None")
                    if (mechanism != "None" && mechanism != "aws") {
                        Field("SASL username", current.sasl("username"), { current.setSasl("username", it) })
                        PasswordField("SASL password", current.sasl("password"), { current.setSasl("password", it) })
                    }
                    if (mechanism == "aws") {
                        Field("Authorization identity", current.sasl("authorizationIdentity"), { current.setSasl("authorizationIdentity", it) })
                        Field("Access key ID", current.sasl("accessKeyId"), { current.setSasl("accessKeyId", it) })
                        PasswordField("Secret access key", current.sasl("secretAccessKey"), { current.setSasl("secretAccessKey", it) })
                        Field("Session token", current.sasl("sessionToken"), { current.setSasl("sessionToken", it) })
                    }
                }
            }
        }

        if (type == "rabbitmq") {
            item {
                FormSection("RabbitMQ") {
                    Field(
                        "Nodes",
                        current.rawText("rabbitmqNodesText") { current.csv("rabbitmqNodes") },
                        { current.setRawText("rabbitmqNodesText", it) },
                        supporting = "Comma-separated URLs.",
                    )
                    Field("Username", current.text("rabbitmqUsername"), { current.set("rabbitmqUsername", it) })
                    PasswordField("Password", current.text("rabbitmqPassword"), { current.set("rabbitmqPassword", it) })
                }
            }
        }

        if (type == "smtp") {
            item {
                FormSection("SMTP") {
                    PickerField(
                        "Security", current.text("smtpSecurity", "starttls"),
                        listOf("starttls" to "Use STARTTLS", "secure" to "SMTPS", "nostarttls" to "Ignore STARTTLS"),
                        { current.set("smtpSecurity", it) },
                    )
                }
            }
        }

        if (type == "snmp") {
            item {
                FormSection("SNMP") {
                    PickerField(
                        "Version", current.text("snmpVersion", "2c"),
                        listOf("1" to "v1", "2c" to "v2c", "3" to "v3"),
                        { current.set("snmpVersion", it) },
                    )
                    Field("OID", current.text("snmpOid"), { current.set("snmpOid", it) }, placeholder = "1.3.6.1.2.1.1.3.0")
                    if (current.text("snmpVersion", "2c") == "3") {
                        Field("SNMPv3 username", current.text("snmpV3Username"), { current.set("snmpV3Username", it) })
                        InfoBanner(
                            "Uptime Kuma 2.5.5 does not persist or return the SNMPv3 username. Use v1 or v2c with that server version.",
                            modifier = Modifier.fillMaxWidth(),
                            tone = KumaColors.Pending,
                        )
                    } else {
                        PasswordField(
                            "Community string",
                            current.text("radiusPassword"),
                            { current.set("radiusPassword", it) },
                        )
                    }
                    Field("JSON query", current.text("jsonPath", "$"), { current.set("jsonPath", it) }, placeholder = "$")
                    PickerField(
                        "Operator", current.text("jsonPathOperator", "=="),
                        listOf("==", "!=", ">", ">=", "<", "<=", "contains").map { it to it },
                        { current.set("jsonPathOperator", it) },
                    )
                    Field("Expected value", current.text("expectedValue"), { current.set("expectedValue", it) })
                }
            }
        }

        if (type == "sftp") {
            item {
                FormSection("SFTP") {
                    Field("Username", current.text("sshUsername"), { current.set("sshUsername", it) })
                    PickerField(
                        "Authentication", current.text("sshAuthMethod", "password"),
                        listOf("password" to "Password", "privateKey" to "Private key"),
                        { current.set("sshAuthMethod", it) },
                    )
                    if (current.text("sshAuthMethod", "password") != "privateKey") {
                        PasswordField("Password", current.text("sshPassword"), { current.set("sshPassword", it) })
                    } else {
                        Field("Private key", current.text("sshPrivateKey"), { current.set("sshPrivateKey", it) }, singleLine = false, minLines = 3, maxLines = 10)
                        PasswordField("Passphrase", current.text("sshPassphrase"), { current.set("sshPassphrase", it) })
                    }
                    Field("Path", current.text("sftpPath"), { current.set("sftpPath", it) }, placeholder = "/")
                }
            }
        }

        if (type == "radius") {
            item {
                FormSection("RADIUS") {
                    Field("Username", current.text("radiusUsername"), { current.set("radiusUsername", it) })
                    PasswordField("Password", current.text("radiusPassword"), { current.set("radiusPassword", it) })
                    PasswordField("Secret", current.text("radiusSecret"), { current.set("radiusSecret", it) })
                    Field("Called station ID", current.text("radiusCalledStationId"), { current.set("radiusCalledStationId", it) })
                    Field("Calling station ID", current.text("radiusCallingStationId"), { current.set("radiusCallingStationId", it) })
                }
            }
        }

        if (MonitorCatalog.isDatabase(type)) {
            item {
                FormSection("Database") {
                    Field(
                        "Connection string", current.text("databaseConnectionString"),
                        { current.set("databaseConnectionString", it) },
                        singleLine = false, minLines = 2, maxLines = 4,
                        supporting = when (type) {
                            "postgres" -> "postgres://user:pass@host:5432/db"
                            "mysql" -> "mysql://user:pass@host:3306/db"
                            "mongodb" -> "mongodb://user:pass@host:27017/db"
                            "sqlserver" -> "Server=host,1433;Database=db;User Id=user;Password=pass;"
                            "oracledb" -> "user/pass@host:1521/service"
                            "redis" -> "redis://user:pass@host:6379"
                            else -> null
                        },
                    )
                    Field("Query", current.text("databaseQuery"), { current.set("databaseQuery", it) }, singleLine = false, minLines = 2, maxLines = 4)
                }
            }
        }

        if (type == "ntp") {
            item {
                FormSection("NTP thresholds") {
                    Field("Stratum", current.text("ntpStratumThreshold"), { current.set("ntpStratumThreshold", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number)
                    Field("Time offset (ms)", current.text("ntpTimeOffsetThreshold"), { current.set("ntpTimeOffsetThreshold", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number)
                    Field("Root dispersion (ms)", current.text("ntpRootDispersionThreshold"), { current.set("ntpRootDispersionThreshold", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number)
                }
            }
        }

        if (type == "gamedig") {
            item {
                FormSection("GameDig") {
                    if (gameOptions.isNotEmpty()) {
                        val currentGame = current.text("game")
                        val choices = gameOptions.toMutableList()
                        if (currentGame.isNotBlank() && choices.none { it.key == currentGame }) {
                            choices.add(0, GameOption(currentGame, currentGame, current.text("port").trim().toIntOrNull() ?: 0))
                        }
                        SearchablePickerField(
                            "Game",
                            currentGame,
                            listOf("" to "Select a game") + choices.map { it.key to it.label },
                            { selected ->
                                val oldGame = current.text("game")
                                val oldPort = current.text("port").trim().toIntOrNull()
                                val oldOptionPort = gameOptions.firstOrNull { it.key == oldGame }?.port
                                current.set("game", selected)
                                val selectedOption = gameOptions.firstOrNull { it.key == selected }
                                if (selectedOption != null &&
                                    (oldPort == null || oldPort == 0 || oldPort == oldOptionPort)
                                ) {
                                    current.set("port", selectedOption.port)
                                }
                            },
                            dialogTitle = "GameDig game",
                            searchPlaceholder = "Search games…",
                        )
                    } else {
                        Field("Game", current.text("game"), { current.set("game", it) }, placeholder = "minecraft")
                    }
                    PasswordField("GameDig token", current.text("gamedigToken"), { current.set("gamedigToken", it) })
                    SwitchRow("Given port only", current.bool("gamedigGivenPortOnly", true), { current.set("gamedigGivenPortOnly", it) })
                }
            }
        }

        if (type == "ping") {
            item {
                FormSection("Ping") {
                    Field("Packet size", current.text("packetSize"), { current.set("packetSize", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number, supporting = "1-65500 bytes.")
                    Field("Ping count", current.text("ping_count"), { current.set("ping_count", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number, supporting = "1-100 echo requests.")
                    SwitchRow("Numeric output", current.bool("ping_numeric"), { current.set("ping_numeric", it) })
                    Field("Per-request timeout (s)", current.text("ping_per_request_timeout"), { current.set("ping_per_request_timeout", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number, supporting = "1-60 seconds.")
                }
            }
        }

        val hasTlsOptions = type == "http" || type == "keyword" || type == "json-query" || type == "real-browser" ||
            type == "websocket-upgrade" ||
            (type == "globalping" && current.text("subtype", "ping") == "http") ||
            ((type == "port" || type == "smtp") && current.text("smtpSecurity") in setOf("secure", "starttls"))
        if (hasTlsOptions) {
            item {
                FormSection("TLS & response") {
                    SwitchRow("Ignore TLS errors", current.bool("ignoreTls"), { current.set("ignoreTls", it) })
                    SwitchRow("Expiry notification", current.bool("expiryNotification"), { current.set("expiryNotification", it) })
                    if (type != "port" && type != "smtp") {
                        SwitchRow("Domain expiry notification", current.bool("domainExpiryNotification", true), { current.set("domainExpiryNotification", it) })
                        Field("Max redirects", current.text("maxredirects"), { current.set("maxredirects", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number)
                    }
                }
            }
        }

        item {
            FormSection("Advanced") {
                Field("Interval (s)", current.text("interval"), { current.set("interval", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number)
                Field("Retry interval (s)", current.text("retryInterval"), { current.set("retryInterval", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number)
                Field("Resend interval (s)", current.text("resendInterval"), { current.set("resendInterval", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number)
                Field("Max retries", current.text("maxretries"), { current.set("maxretries", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number)
                Field(
                    "Timeout (s)", current.text("timeout"),
                    { current.set("timeout", it.filter { ch -> ch.isDigit() || (type != "ping" && ch == '.') }) },
                    keyboardType = KeyboardType.Decimal,
                    supporting = if (type == "ping") "Rounded to whole seconds (1-300)." else "Decimals are supported; 0 disables the timeout.",
                )
                SwitchRow("Retry only on status code failure", current.bool("retryOnlyOnStatusCodeFailure"), { current.set("retryOnlyOnStatusCodeFailure", it) })
                SwitchRow("Invert monitor status", current.bool("upsideDown"), { current.set("upsideDown", it) })
                if (type == "http" || type == "keyword" || type == "json-query" || type == "real-browser" ||
                    type == "websocket-upgrade" ||
                    (type == "globalping" && current.text("subtype", "ping") == "http")
                ) {
                    Field(
                        "Accepted status codes", statusCodeText,
                        { current.setRawText("acceptedStatusCodesText", it) },
                        supporting = if (type == "websocket-upgrade") {
                            "Comma-separated WebSocket close codes or ranges, for example 1000, 1001-1015"
                        } else {
                            "Comma-separated HTTP codes or ranges, for example 200-299, 301"
                        },
                    )
                    SwitchRow("Save response", current.bool("saveResponse"), { current.set("saveResponse", it) })
                    SwitchRow("Save error response", current.bool("saveErrorResponse", true), { current.set("saveErrorResponse", it) })
                    Field("Response max length", current.text("responseMaxLength"), { current.set("responseMaxLength", it.filter(Char::isDigit)) }, keyboardType = KeyboardType.Number)
                    SwitchRow("Cache bust", current.bool("cacheBust"), { current.set("cacheBust", it) })
                }
                PickerField(
                    "Proxy", current.text("proxyId"),
                    listOf("" to "No proxy") + proxies.map {
                        it.str("id") to "${it.str("protocol").uppercase()} ${it.str("host")}:${it.str("port")}".trim()
                    },
                    { current.set("proxyId", it) },
                )
                Field(
                    "Conditions",
                    current.rawText("conditionsText") {
                        current.json.optJSONArray("conditions")?.toString() ?: "[]"
                    },
                    { current.setRawText("conditionsText", it) },
                    singleLine = false, minLines = 2, maxLines = 6,
                    supporting = "JSON array of conditions. Leave [] for none.",
                )
            }
        }

        if (notifications.isNotEmpty()) {
            item {
                FormSection("Notifications", "Choose which notifications fire for this monitor.") {
                    notifications.forEach { notification ->
                        SwitchRow(
                            notification.str("name"),
                            current.notificationEnabled(notification.long("id")),
                            { current.toggleNotification(notification.long("id"), it) },
                            subtitle = notificationTypeLabel(notification.str("type")),
                        )
                    }
                }
            }
        }

        if (tags.isNotEmpty()) {
            item {
                FormSection("Tags") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        tags.forEach { tag ->
                            ChipButton(
                                tag.name,
                                selectedTagIds.contains(tag.id),
                            ) {
                                selectedTagIds = if (selectedTagIds.contains(tag.id)) {
                                    extraTagRows = extraTagRows.filterNot { it.id == tag.id }
                                    selectedTagIds - tag.id
                                } else {
                                    selectedTagIds + tag.id
                                }
                            }
                        }
                    }
                    selectedTagIds.distinct().forEach { tagId ->
                        val tag = tags.firstOrNull { it.id == tagId } ?: return@forEach
                        Field(
                            "${tag.name} value",
                            tagValues[tagId].orEmpty(),
                            { value -> tagValues = tagValues + (tagId to value) },
                            supporting = "Optional value shown with this tag on public status pages.",
                        )
                        extraTagRows.forEachIndexed { extraIndex, extraRow ->
                            if (extraRow.id == tagId) {
                                Field(
                                    "${tag.name} value (additional)",
                                    extraRow.value,
                                    { value ->
                                        extraTagRows = extraTagRows.toMutableList().also { list ->
                                            list[extraIndex] = MonitorTag(
                                                JSONObject(extraRow.json.toString()).put("value", value),
                                            )
                                        }
                                    },
                                    supporting = "Additional value assigned to this tag.",
                                    trailing = {
                                        TextButton(
                                            onClick = {
                                                extraTagRows = extraTagRows.toMutableList().also { list ->
                                                    if (extraIndex in list.indices) list.removeAt(extraIndex)
                                                }
                                            },
                                        ) { Text("Remove") }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Column(Modifier.padding(20.dp, 16.dp)) {
                Button(
                    onClick = { save() },
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    if (saving) {
                        CircularProgressIndicator(Modifier.height(18.dp).width(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                    } else {
                        androidx.compose.material3.Icon(Icons.Default.Save, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(if (monitorId == null && createdMonitorId == null) "Create monitor" else "Save changes")
                }
                if (monitorId != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Monitor #$monitorId",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                }
            }
        }
        }
    }

    pendingType?.let { targetType ->
        val detachWarning = if (type == "group" && targetType != "group") {
            " All child monitors will be detached from this group and kept as top-level monitors."
        } else {
            ""
        }
        val intervalNote = if (targetType == "ntp") {
            " Changing to NTP also sets the interval to 300 seconds."
        } else {
            ""
        }
        ConfirmDialog(
            title = "Change monitor type?",
            message = "Switching from ${MonitorCatalog.label(type)} to ${MonitorCatalog.label(targetType)} resets type-specific settings and the timeout. Shared settings such as name, schedule and notifications are kept.$intervalNote$detachWarning",
            confirmLabel = "Change type",
            onDismiss = { pendingType = null },
        ) {
            pendingType = null
            changeType(targetType)
        }
    }

    if (showDiscard) {
        ConfirmDialog(
            title = "Discard changes?",
            message = "Your changes to this monitor have not been saved.",
            confirmLabel = "Discard",
            destructive = true,
            onDismiss = { showDiscard = false },
        ) {
            showDiscard = false
            exitScreen(onBack)
        }
    }
}
