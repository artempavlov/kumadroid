package org.kumadroid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Api
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.KumaStatus
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.long
import org.kumadroid.app.data.str
import org.kumadroid.app.data.stringList
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

private val API_KEY_EXPIRY_INPUT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
    .withResolverStyle(ResolverStyle.STRICT)
private val API_KEY_EXPIRY_INPUT_SECONDS = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
    .withResolverStyle(ResolverStyle.STRICT)
private val API_KEY_EXPIRY_SERVER = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
    .withResolverStyle(ResolverStyle.STRICT)

internal fun parseApiKeyExpiry(value: String): LocalDateTime? {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return null
    return runCatching { LocalDateTime.parse(trimmed, API_KEY_EXPIRY_INPUT) }
        .recoverCatching { LocalDateTime.parse(trimmed, API_KEY_EXPIRY_INPUT_SECONDS) }
        .getOrNull()
}

internal fun isValidApiKeyExpiry(value: String): Boolean =
    value.isBlank() || parseApiKeyExpiry(value) != null

internal fun formatApiKeyExpiryForServer(
    value: String,
    serverZone: ZoneId? = null,
    deviceZone: ZoneId = ZoneId.systemDefault(),
): String? {
    val parsed = parseApiKeyExpiry(value) ?: return null
    // The server parses the stored value in its own local timezone. Without
    // the server zone a naive device-local time would silently be shifted.
    val zone = serverZone ?: return null
    val converted = parsed.atZone(deviceZone).withZoneSameInstant(zone).toLocalDateTime()
    return converted.format(API_KEY_EXPIRY_SERVER)
}

/** Formats a server-local API key expiry in device time, naming the displayed zone. */
internal fun formatApiKeyExpiryForDisplay(
    value: String,
    serverZone: ZoneId?,
    deviceZone: ZoneId = ZoneId.systemDefault(),
): String {
    val parsed = parseApiKeyExpiry(value) ?: return "$value (server time)"
    val zone = serverZone ?: return "$value (server time; timezone unknown)"
    val converted = parsed.atZone(zone).withZoneSameInstant(deviceZone).toLocalDateTime()
    return "${converted.format(API_KEY_EXPIRY_SERVER)} (${deviceZone.id})"
}

object SubSettingsScreen {
    enum class Kind { ApiKeys, DockerHosts, Proxies, RemoteBrowsers, General, Security, Data, About }

    @Composable
    operator fun invoke(repository: KumaRepository, kind: Kind, onBack: () -> Unit) {
        when (kind) {
            Kind.ApiKeys -> ApiKeysScreen(repository, onBack)
            Kind.DockerHosts -> DockerHostsScreen(repository, onBack)
            Kind.Proxies -> ProxiesScreen(repository, onBack)
            Kind.RemoteBrowsers -> RemoteBrowsersScreen(repository, onBack)
            Kind.General -> GeneralSettingsScreen(repository, onBack)
            Kind.Security -> SecuritySettingsScreen(repository, onBack)
            Kind.Data -> DataSettingsScreen(repository, onBack)
            Kind.About -> AboutScreen(repository, onBack)
        }
    }
}

internal enum class ApiKeySettingsLoadState { LOADING, READY, FAILED }

internal fun apiKeySettingsLoadState(
    settings: JSONObject?,
    loading: Boolean,
    failed: Boolean,
): ApiKeySettingsLoadState = when {
    loading -> ApiKeySettingsLoadState.LOADING
    settings != null && !failed -> ApiKeySettingsLoadState.READY
    else -> ApiKeySettingsLoadState.FAILED
}

internal fun apiKeysManagementAvailable(
    settings: JSONObject?,
    loading: Boolean,
    failed: Boolean,
): Boolean = apiKeySettingsLoadState(settings, loading, failed) == ApiKeySettingsLoadState.READY &&
    settings?.bool("disableAuth") != true

@Composable
private fun ApiKeysScreen(repository: KumaRepository, onBack: () -> Unit) {
    val keys by repository.apiKeys.collectAsStateWithLifecycle()
    val serverInfo by repository.serverInfo.collectAsStateWithLifecycle()
    val settings by repository.settings.collectAsStateWithLifecycle()
    val serverTimezone = serverInfo.timezone.takeIf { it.isNotBlank() }
    val serverZone = remember(serverTimezone) {
        serverTimezone?.let { runCatching { ZoneId.of(it) }.getOrNull() }
    }
    val scope = rememberCoroutineScope()
    var adding by rememberSaveable { mutableStateOf(false) }
    var deletingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var clearKey by remember { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf("") }
    var settingsLoading by remember { mutableStateOf(repository.settings.value == null) }
    var settingsFailed by remember { mutableStateOf(false) }
    var settingsError by rememberSaveable { mutableStateOf("") }
    var settingsReloadKey by remember { mutableIntStateOf(0) }
    var actingId by remember { mutableStateOf<Long?>(null) }
    var deletingBusy by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val settingsLoadState = apiKeySettingsLoadState(settings, settingsLoading, settingsFailed)
    val managementAvailable = apiKeysManagementAvailable(settings, settingsLoading, settingsFailed)
    val apiKeysDisabled = settings?.bool("disableAuth") == true

    fun clearPendingKey() {
        clearKey = null
        repository.clearPendingApiKey()
    }

    LaunchedEffect(Unit) {
        clearKey = repository.readPendingApiKey()
    }

    LaunchedEffect(settingsReloadKey) {
        if (repository.settings.value != null) {
            settingsLoading = false
            settingsFailed = false
            settingsError = ""
            return@LaunchedEffect
        }
        settingsLoading = true
        settingsFailed = false
        settingsError = ""
        try {
            repository.loadSettings()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            settingsFailed = true
            settingsError = e.message ?: "Could not load server settings"
        } finally {
            settingsLoading = false
        }
    }

    LaunchedEffect(managementAvailable) {
        if (!managementAvailable) adding = false
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
        item {
            TopBar("API keys", subtitle = "${keys.size} key${if (keys.size == 1) "" else "s"}", onBack = onBack, actions = {
                if (managementAvailable) {
                    IconButton(onClick = { adding = true }) { Icon(Icons.Default.Add, contentDescription = "Add API key") }
                }
            })
        }
        if (error.isNotBlank()) item { InfoBanner(error, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down) }
        if (settingsLoadState == ApiKeySettingsLoadState.LOADING) {
            item {
                Text("Loading server settings…", Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (settingsLoadState == ApiKeySettingsLoadState.FAILED) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoBanner(
                        settingsError.ifBlank { "Could not load server settings." },
                        tone = KumaColors.Down,
                    )
                    OutlinedButton(
                        onClick = { settingsReloadKey++ },
                        enabled = !settingsLoading,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Retry") }
                }
            }
        } else if (apiKeysDisabled) {
            item {
                InfoBanner(
                    "API keys are disabled because authentication is disabled.",
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    KumaColors.Pending,
                )
            }
        } else {
        if (keys.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Default.Api,
                    title = "No API keys",
                    message = "API keys authenticate badging and push endpoints. Uptime Kuma does not show existing key values.",
                    actionLabel = "Create API key",
                    onAction = { adding = true },
                )
            }
        }
        items(keys, key = { it.long("id") }) { key ->
            val id = key.long("id")
            val active = key.bool("active")
            val expired = key.str("status").equals("expired", ignoreCase = true)
            KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(key.str("name", "API key #$id"), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            when {
                                expired -> StatusPill(KumaStatus.DOWN, "Expired")
                                active -> StatusPill(KumaStatus.UP, "Active")
                                else -> StatusPill(-1, "Disabled")
                            }
                            val expires = key.str("expires")
                            if (expires.isNotBlank()) {
                                Text(
                                    "Expires ${formatApiKeyExpiryForDisplay(expires, serverZone)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Text("No expiry", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Switch(
                        checked = active,
                        enabled = !expired && actingId == null && managementAvailable,
                        onCheckedChange = { enabled ->
                            if (actingId == null) {
                                actingId = id
                                error = ""
                                scope.launch {
                                    try {
                                        repository.setApiKeyActive(id, enabled)
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = e.message ?: "Could not update key"
                                    } finally {
                                        actingId = null
                                    }
                                }
                            }
                        },
                    )
                    IconButton(enabled = managementAvailable, onClick = { deletingId = id }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        }
    }

    if (adding && managementAvailable) {
        var name by rememberSaveable { mutableStateOf("") }
        var expires by rememberSaveable { mutableStateOf("") }
        var dialogError by rememberSaveable { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val trimmedExpires = expires.trim()
        val expiresValid = isValidApiKeyExpiry(trimmedExpires)
        val expiryZoneMissing = trimmedExpires.isNotBlank() && serverZone == null
        AlertDialog(
            onDismissRequest = { if (!busy) adding = false },
            title = { Text("New API key") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Field("Name", name, { name = it; dialogError = "" })
                    Spacer(Modifier.height(10.dp))
                    Field(
                        "Expiry date",
                        expires,
                        { expires = it; dialogError = "" },
                        supporting = when {
                            !expiresValid -> "Use YYYY-MM-DD HH:mm (for example 2027-12-31 18:00) or leave empty."
                            expiryZoneMissing -> "Server timezone is unavailable, so expiry conversion is unsafe. Leave empty for no expiry or reconnect to load server info."
                            serverTimezone != null -> "Optional. Enter time in your device time zone (${ZoneId.systemDefault().id}); it is converted to server time ($serverTimezone). Empty means no expiry."
                            else -> "Optional. Format YYYY-MM-DD HH:mm; empty means no expiry."
                        },
                    )
                    if (dialogError.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(dialogError, color = KumaColors.Down, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank() && expiresValid && !expiryZoneMissing && !busy,
                    onClick = {
                        if (!busy) {
                            busy = true
                            dialogError = ""
                            error = ""
                            scope.launch {
                                try {
                                    val createdKey = repository.addApiKey(
                                        name.trim(),
                                        formatApiKeyExpiryForServer(trimmedExpires, serverZone).orEmpty(),
                                    )
                                    repository.storePendingApiKey(createdKey)
                                    clearKey = createdKey
                                    adding = false
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    dialogError = e.message ?: "Could not create key"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                ) { Text(if (busy) "Creating…" else "Create") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { adding = false }) { Text("Cancel") } },
        )
    }

    clearKey?.let { value ->
        AlertDialog(
            // The server stores only a hash, so the key cannot be shown again.
            // Do not let an outside tap discard it before it is copied.
            onDismissRequest = { },
            title = { Text("Copy your API key") },
            text = {
                Column {
                    Text("This value is shown only once and cannot be recovered later.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    SelectionContainer {
                        Text(
                            value,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(10.dp),
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    clipboard.setText(AnnotatedString(value))
                    repository.notify("API key copied to clipboard.")
                    clearPendingKey()
                }) { Text("Copy and close") }
            },
        )
    }

    deletingId?.let { keyId ->
        keys.firstOrNull { it.long("id") == keyId }?.let { key ->
            ConfirmDialog(
                title = "Delete API key?",
                message = "Applications using “${key.str("name", "this key")}” lose access immediately.",
                confirmLabel = "Delete",
                destructive = true,
                onDismiss = { deletingId = null },
            ) {
                if (!deletingBusy) {
                    deletingBusy = true
                    error = ""
                    deletingId = null
                    scope.launch {
                        try {
                            repository.deleteApiKey(keyId)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: "Could not delete key"
                        } finally {
                            deletingBusy = false
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockerHostsScreen(repository: KumaRepository, onBack: () -> Unit) {
    val hosts by repository.dockerHosts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var creating by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var error by rememberSaveable { mutableStateOf("") }
    var testingId by remember { mutableStateOf<Long?>(null) }
    var testResults by remember { mutableStateOf<Map<Long, Pair<Boolean, String>>>(emptyMap()) }
    var deletingBusy by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
        item {
            TopBar("Docker hosts", subtitle = "${hosts.size} host${if (hosts.size == 1) "" else "s"}", onBack = onBack, actions = {
                IconButton(onClick = { creating = true }) { Icon(Icons.Default.Add, contentDescription = "Add host") }
            })
        }
        if (error.isNotBlank()) item { InfoBanner(error, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down) }
        if (hosts.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Default.Dns,
                    title = "No Docker hosts",
                    message = "Add a Docker daemon to monitor containers on another machine.",
                    actionLabel = "Add Docker host",
                    onAction = { creating = true },
                )
            }
        }
        items(hosts, key = { it.long("id") }) { host ->
            val hostId = host.long("id")
            val result = testResults[hostId]
            val testing = testingId == hostId
            KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(host.str("name", "Docker host"), style = MaterialTheme.typography.titleMedium)
                        Text(host.str("dockerDaemon"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(host.str("dockerType"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { editingId = hostId }) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                    IconButton(onClick = { deletingId = hostId }) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (testing) {
                        CircularProgressIndicator(Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp)
                    }
                    SmallActionButton(
                        text = if (testing) "Testing…" else "Test connection",
                        enabled = testingId == null,
                        onClick = {
                            if (testingId == null) {
                                testingId = hostId
                                testResults = testResults - hostId
                                scope.launch {
                                    try {
                                        val ok = repository.testDockerHost(host)
                                        testResults = testResults + (hostId to (true to ok))
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        testResults = testResults + (hostId to (false to (e.message ?: "Connection failed")))
                                    } finally {
                                        testingId = null
                                    }
                                }
                            }
                        },
                    )
                }
                result?.let { (ok, text) ->
                    Spacer(Modifier.height(8.dp))
                    InfoBanner(text, Modifier.fillMaxWidth(), if (ok) KumaColors.Up else KumaColors.Down)
                }
            }
        }
    }

    val editingHost = editingId?.let { id -> hosts.firstOrNull { it.long("id") == id } }
    if (creating || editingHost != null) {
        val target = editingHost
        var name by rememberSaveable(target?.toString(), creating) { mutableStateOf(target?.str("name") ?: "") }
        var type by rememberSaveable(target?.toString(), creating) { mutableStateOf(target?.str("dockerType") ?: "socket") }
        var daemon by rememberSaveable(target?.toString(), creating) {
            mutableStateOf(target?.str("dockerDaemon") ?: "/var/run/docker.sock")
        }
        var dialogError by rememberSaveable(target?.toString(), creating) { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!busy) { creating = false; editingId = null } },
            title = { Text(if (target == null) "New Docker host" else "Edit Docker host") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Field("Name", name, { name = it; dialogError = "" })
                    Spacer(Modifier.height(10.dp))
                    PickerField("Connection type", type, listOf("socket" to "Unix socket", "tcp" to "TCP"), { type = it })
                    Spacer(Modifier.height(10.dp))
                    Field("Docker daemon", daemon, { daemon = it; dialogError = "" }, supporting = "For example /var/run/docker.sock or tcp://host:2375")
                    if (dialogError.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(dialogError, color = KumaColors.Down, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank() && daemon.isNotBlank() && !busy,
                    onClick = {
                        if (!busy) {
                            busy = true
                            dialogError = ""
                            error = ""
                            scope.launch {
                                try {
                                    val body = JSONObject().put("name", name.trim()).put("dockerType", type).put("dockerDaemon", daemon.trim())
                                    repository.saveDockerHost(body, target?.long("id"))
                                    creating = false
                                    editingId = null
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    dialogError = e.message ?: "Could not save host"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                ) { Text(if (busy) "Saving…" else "Save") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { creating = false; editingId = null }) { Text("Cancel") } },
        )
    }

    deletingId?.let { hostId ->
        if (hosts.any { it.long("id") == hostId }) {
            ConfirmDialog("Delete Docker host?", "Monitors using this host stop working.", "Delete", destructive = true, onDismiss = { deletingId = null }) {
                if (!deletingBusy) {
                    deletingBusy = true
                    error = ""
                    deletingId = null
                    scope.launch {
                        try {
                            repository.deleteDockerHost(hostId)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: "Could not delete host"
                        } finally {
                            deletingBusy = false
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxiesScreen(repository: KumaRepository, onBack: () -> Unit) {
    val proxies by repository.proxies.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var creating by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingBusy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf("") }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
        item {
            TopBar("Proxies", subtitle = "${proxies.size} prox${if (proxies.size == 1) "y" else "ies"}", onBack = onBack, actions = {
                IconButton(onClick = { creating = true }) { Icon(Icons.Default.Add, contentDescription = "Add proxy") }
            })
        }
        if (error.isNotBlank()) item { InfoBanner(error, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down) }
        if (proxies.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Default.Language,
                    title = "No proxies",
                    message = "Monitors can send requests through an HTTP or SOCKS proxy.",
                    actionLabel = "Add proxy",
                    onAction = { creating = true },
                )
            }
        }
        items(proxies, key = { it.long("id") }) { proxy ->
            KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${proxy.str("protocol").uppercase()} proxy", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${proxy.str("host")}:${proxy.str("port")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (proxy.bool("default")) {
                            Text(
                                "Default proxy",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(onClick = { editingId = proxy.long("id") }) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                    IconButton(onClick = { deletingId = proxy.long("id") }) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    val editingProxy = editingId?.let { id -> proxies.firstOrNull { it.long("id") == id } }
    if (creating || editingProxy != null) {
        val target = editingProxy
        var protocol by rememberSaveable(target?.toString(), creating) { mutableStateOf(target?.str("protocol") ?: "http") }
        var host by rememberSaveable(target?.toString(), creating) { mutableStateOf(target?.str("host") ?: "") }
        var port by rememberSaveable(target?.toString(), creating) { mutableStateOf(target?.str("port") ?: "") }
        var auth by rememberSaveable(target?.toString(), creating) { mutableStateOf(target?.bool("auth") ?: false) }
        var username by rememberSaveable(target?.toString(), creating) { mutableStateOf(target?.str("username") ?: "") }
        var password by remember(target?.toString(), creating) { mutableStateOf(target?.str("password") ?: "") }
        var isDefault by rememberSaveable(target?.toString(), creating) { mutableStateOf(target?.bool("default") ?: false) }
        var applyExisting by rememberSaveable(target?.toString(), creating) { mutableStateOf(target?.bool("applyExisting") ?: false) }
        var dialogError by rememberSaveable(target?.toString(), creating) { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val portNumber = port.toIntOrNull()
        val portValid = portNumber != null && portNumber in 1..65535
        val authValid = !auth || (username.isNotBlank() && password.isNotBlank())
        AlertDialog(
            onDismissRequest = { if (!busy) { creating = false; editingId = null } },
            title = { Text(if (target == null) "New proxy" else "Edit proxy") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PickerField(
                        "Protocol", protocol,
                        listOf("http", "https", "socks", "socks5", "socks5h", "socks4").map { it to it.uppercase() },
                        { protocol = it },
                    )
                    Field("Host", host, { host = it; dialogError = "" })
                    Field(
                        "Port", port, { port = it.filter(Char::isDigit); dialogError = "" },
                        supporting = if (port.isNotBlank() && !portValid) "Enter a port from 1 to 65535." else null,
                        keyboardType = KeyboardType.Number,
                    )
                    SwitchRow("Authentication", auth, { auth = it })
                    if (auth) {
                        Field("Username", username, { username = it; dialogError = "" })
                        PasswordField(
                            "Password",
                            password,
                            { password = it; dialogError = "" },
                            supporting = if (!authValid) "Username and password are required when authentication is enabled." else null,
                        )
                    }
                    SwitchRow("Default proxy", isDefault, { isDefault = it })
                    SwitchRow("Apply to existing monitors", applyExisting, { applyExisting = it })
                    if (dialogError.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(dialogError, color = KumaColors.Down, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = host.isNotBlank() && portValid && authValid && !busy,
                    onClick = {
                        if (!busy) {
                            busy = true
                            dialogError = ""
                            error = ""
                            scope.launch {
                                try {
                                    val body = JSONObject()
                                        .put("protocol", protocol)
                                        .put("host", host.trim())
                                        .put("port", portNumber ?: 0)
                                        .put("auth", auth)
                                        .put("username", username)
                                        .put("password", password)
                                        // Uptime Kuma 2.5.5 persists every proxy as active.
                                        .put("active", true)
                                        .put("default", isDefault)
                                        .put("applyExisting", applyExisting)
                                    repository.saveProxy(body, target?.long("id"))
                                    creating = false
                                    editingId = null
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    dialogError = e.message ?: "Could not save proxy"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                ) { Text(if (busy) "Saving…" else "Save") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { creating = false; editingId = null }) { Text("Cancel") } },
        )
    }

    deletingId?.let { proxyId ->
        if (proxies.any { it.long("id") == proxyId }) {
            ConfirmDialog("Delete proxy?", "Monitors using this proxy stop working.", "Delete", destructive = true, onDismiss = { deletingId = null }) {
                if (!deletingBusy) {
                    deletingBusy = true
                    error = ""
                    deletingId = null
                    scope.launch {
                        try {
                            repository.deleteProxy(proxyId)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: "Could not delete proxy"
                        } finally {
                            deletingBusy = false
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteBrowsersScreen(repository: KumaRepository, onBack: () -> Unit) {
    val browsers by repository.remoteBrowsers.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var creating by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingBusy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf("") }
    var testingId by remember { mutableStateOf<Long?>(null) }
    var testResults by remember { mutableStateOf<Map<Long, Pair<Boolean, String>>>(emptyMap()) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
        item {
            TopBar("Remote browsers", subtitle = "${browsers.size} browser${if (browsers.size == 1) "" else "s"}", onBack = onBack, actions = {
                IconButton(onClick = { creating = true }) { Icon(Icons.Default.Add, contentDescription = "Add browser") }
            })
        }
        if (error.isNotBlank()) item { InfoBanner(error, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down) }
        if (browsers.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Default.TravelExplore,
                    title = "No remote browsers",
                    message = "Real-browser monitors can use a remote Chrome instance.",
                    actionLabel = "Add remote browser",
                    onAction = { creating = true },
                )
            }
        }
        items(browsers, key = { it.long("id") }) { browser ->
            val browserId = browser.long("id")
            val result = testResults[browserId]
            val testing = testingId == browserId
            KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(browser.str("name", "Browser"), style = MaterialTheme.typography.titleMedium)
                        Text(browser.str("url"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { editingId = browserId }) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                    IconButton(onClick = { deletingId = browserId }) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (testing) {
                        CircularProgressIndicator(Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp)
                    }
                    SmallActionButton(
                        text = if (testing) "Testing…" else "Test connection",
                        enabled = testingId == null,
                        onClick = {
                            if (testingId == null) {
                                testingId = browserId
                                testResults = testResults - browserId
                                scope.launch {
                                    try {
                                        val ok = repository.testRemoteBrowser(browser)
                                        testResults = testResults + (browserId to (true to ok))
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        testResults = testResults + (browserId to (false to (e.message ?: "Connection failed")))
                                    } finally {
                                        testingId = null
                                    }
                                }
                            }
                        },
                    )
                }
                result?.let { (ok, text) ->
                    Spacer(Modifier.height(8.dp))
                    InfoBanner(text, Modifier.fillMaxWidth(), if (ok) KumaColors.Up else KumaColors.Down)
                }
            }
        }
    }

    val editingBrowser = editingId?.let { id -> browsers.firstOrNull { it.long("id") == id } }
    if (creating || editingBrowser != null) {
        val target = editingBrowser
        var name by rememberSaveable(target?.toString(), creating) { mutableStateOf(target?.str("name") ?: "") }
        var url by remember(target?.toString(), creating) { mutableStateOf(target?.str("url") ?: "") }
        var dialogError by rememberSaveable(target?.toString(), creating) { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val trimmedUrl = url.trim()
        val urlValid = isValidRemoteBrowserUrl(trimmedUrl)
        AlertDialog(
            onDismissRequest = { if (!busy) { creating = false; editingId = null } },
            title = { Text(if (target == null) "New remote browser" else "Edit remote browser") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Field("Name", name, { name = it; dialogError = "" })
                    Field(
                        "Browser URL", url, { url = it; dialogError = "" },
                        supporting = if (url.isNotBlank() && !urlValid) {
                            "Enter a full WebSocket URL, for example ws://chrome:3000"
                        } else {
                            "Use a ws:// or wss:// endpoint, for example ws://chrome:3000 or wss://chrome.browserless.io?token=..."
                        },
                    )
                    if (dialogError.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(dialogError, color = KumaColors.Down, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank() && urlValid && !busy,
                    onClick = {
                        if (!busy) {
                            busy = true
                            dialogError = ""
                            error = ""
                            scope.launch {
                                try {
                                    repository.saveRemoteBrowser(JSONObject().put("name", name.trim()).put("url", trimmedUrl), target?.long("id"))
                                    creating = false
                                    editingId = null
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    dialogError = e.message ?: "Could not save browser"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                ) { Text(if (busy) "Saving…" else "Save") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { creating = false; editingId = null }) { Text("Cancel") } },
        )
    }

    deletingId?.let { browserId ->
        if (browsers.any { it.long("id") == browserId }) {
            ConfirmDialog("Delete remote browser?", "Real-browser monitors using it fall back to the default.", "Delete", destructive = true, onDismiss = { deletingId = null }) {
                if (!deletingBusy) {
                    deletingBusy = true
                    error = ""
                    deletingId = null
                    scope.launch {
                        try {
                            repository.deleteRemoteBrowser(browserId)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: "Could not delete browser"
                        } finally {
                            deletingBusy = false
                        }
                    }
                }
            }
        }
    }
}

private val remoteBrowserUrlPattern = Regex("^(wss?)://[^\\s/?#]+([/?#]\\S*)?$", RegexOption.IGNORE_CASE)

internal fun isValidRemoteBrowserUrl(url: String): Boolean = remoteBrowserUrlPattern.matches(url.trim())
