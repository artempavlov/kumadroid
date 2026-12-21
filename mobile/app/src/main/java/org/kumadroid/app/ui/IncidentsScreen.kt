package org.kumadroid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.formatKumaTimestamp

private val incidentStyles = listOf(
    "info" to "Info",
    "warning" to "Warning",
    "danger" to "Danger",
    "primary" to "Primary",
    "light" to "Light",
    "dark" to "Dark",
)

internal fun mergeIncidentRows(
    existing: List<JSONObject>,
    page: List<JSONObject>,
    append: Boolean,
): List<JSONObject> = (if (append) existing + page else page)
    .distinctBy { it.optString("id").ifBlank { it.toString() } }

@Composable
fun IncidentsScreen(repository: KumaRepository, slug: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var incidents by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var editing by rememberSaveable(stateSaver = NullableJsonObjectSaver) { mutableStateOf<JSONObject?>(null) }
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var savingEditor by remember { mutableStateOf(false) }
    var editorError by rememberSaveable { mutableStateOf("") }
    var confirmDelete by rememberSaveable(stateSaver = NullableJsonObjectSaver) { mutableStateOf<JSONObject?>(null) }
    var nextCursor by remember { mutableStateOf<String?>(null) }
    var hasMore by remember { mutableStateOf(false) }
    var acting by remember { mutableStateOf(false) }
    var lastLoadCursor by remember { mutableStateOf<String?>(null) }
    var lastLoadAppend by remember { mutableStateOf(false) }
    val operationMutex = remember { Mutex() }
    var operationGeneration by remember { mutableIntStateOf(0) }

    suspend fun fetchAndApply(cursor: String?, append: Boolean, token: Int) {
        val ack = repository.getIncidentHistory(slug, cursor)
        if (token != operationGeneration) return
        val rows = ack.optJSONArray("incidents") ?: JSONArray()
        val parsed = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
        incidents = mergeIncidentRows(incidents, parsed, append)
        nextCursor = ack.optString("nextCursor").takeIf { it.isNotBlank() && it != "null" }
        hasMore = ack.optBoolean("hasMore")
        error = ""
    }

    suspend fun loadLocked(cursor: String?, append: Boolean, token: Int, fallback: String) {
        try {
            operationMutex.withLock {
                if (token != operationGeneration) return@withLock
                try {
                    fetchAndApply(cursor, append, token)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (token == operationGeneration) error = e.message ?: fallback
                }
            }
        } finally {
            if (token == operationGeneration) loading = false
        }
    }

    fun launchLoad(cursor: String?, append: Boolean) {
        if (loading || acting || savingEditor) return
        val token = ++operationGeneration
        loading = true
        lastLoadCursor = cursor
        lastLoadAppend = append
        scope.launch {
            loadLocked(cursor, append, token, "Could not load incidents")
        }
    }

    fun launchMutation(
        busy: Boolean,
        setBusy: (Boolean) -> Unit,
        onError: (String) -> Unit,
        fallbackError: String,
        mutation: suspend () -> Unit,
        onSuccess: (() -> Unit)? = null,
    ) {
        if (busy || loading || acting || savingEditor) return
        val token = ++operationGeneration
        loading = true
        setBusy(true)
        scope.launch {
            try {
                operationMutex.withLock {
                    if (token != operationGeneration) return@withLock
                    try {
                        mutation()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (token == operationGeneration) onError(e.message ?: fallbackError)
                        return@withLock
                    }
                    if (token != operationGeneration) return@withLock
                    error = ""
                    onSuccess?.invoke()
                    // A post-mutation refresh always reloads the first page, so
                    // a failed refresh must not retry a stale pagination cursor.
                    lastLoadCursor = null
                    lastLoadAppend = false
                    try {
                        fetchAndApply(null, append = false, token = token)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (token == operationGeneration) error = e.message ?: "Could not load incidents"
                    }
                }
            } finally {
                setBusy(false)
                if (token == operationGeneration) loading = false
            }
        }
    }

    LaunchedEffect(slug) {
        val token = ++operationGeneration
        loading = true
        incidents = emptyList()
        nextCursor = null
        hasMore = false
        error = ""
        lastLoadCursor = null
        lastLoadAppend = false
        try {
            operationMutex.withLock {
                if (token != operationGeneration) return@withLock
                try {
                    fetchAndApply(null, append = false, token = token)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (token == operationGeneration) error = e.message ?: "Could not load incidents"
                }
            }
        } finally {
            if (token == operationGeneration) loading = false
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            TopBar("Incidents", subtitle = slug, onBack = onBack, actions = {
                IconButton(
                    enabled = !loading && !acting && !savingEditor,
                    onClick = { if (!loading && !acting && !savingEditor) { editing = null; editorError = ""; showEditor = true } },
                ) {
                    Icon(Icons.Default.Add, contentDescription = "New incident")
                }
            })
        }
        item {
            Text(
                "Post updates about outages, maintenance and other events on this status page.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (error.isNotBlank()) {
            item {
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    InfoBanner(error, tone = KumaColors.Down)
                    if (!loading && !acting && !savingEditor) {
                        OutlinedButton(
                            onClick = { launchLoad(lastLoadCursor, lastLoadAppend) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Retry") }
                    }
                }
            }
        }
        if (loading && incidents.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = KumaColors.Brand)
                }
            }
        }
        if (incidents.isEmpty() && !loading && error.isBlank()) {
            item {
                EmptyState(
                    icon = Icons.Default.Campaign,
                    title = "No incidents yet",
                    message = "Post your first incident to inform status page visitors.",
                    actionLabel = "New incident",
                    onAction = { if (!loading && !acting && !savingEditor) { editing = null; editorError = ""; showEditor = true } },
                )
            }
        }
        items(incidents, key = { it.optString("id").ifBlank { it.toString() } }) { incident ->
            IncidentCard(
                incident = incident,
                onEdit = { if (!loading && !acting && !savingEditor) { editing = incident; editorError = ""; showEditor = true } },
                onResolve = {
                    val id = incident.optLong("id")
                    if (id <= 0) {
                        error = "This incident has no valid identifier."
                    } else {
                        launchMutation(
                            busy = acting,
                            setBusy = { acting = it },
                            onError = { error = it },
                            fallbackError = "Could not resolve incident",
                            mutation = { repository.resolveIncident(slug, id) },
                            onSuccess = {
                                incidents = incidents.map {
                                    if (it.optLong("id") == id) JSONObject(it.toString()).put("active", false) else it
                                }
                            },
                        )
                    }
                },
                onDelete = { confirmDelete = incident },
            )
        }
        if (hasMore && nextCursor != null) {
            item {
                OutlinedButton(
                    onClick = {
                        nextCursor?.let { cursor -> launchLoad(cursor, append = true) }
                    },
                    enabled = !loading && !acting && !savingEditor,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                ) { Text(if (loading) "Loading…" else "Load more") }
            }
        }
        if (incidents.any { it.bool("pin") }) {
            item {
                TextButton(
                    onClick = {
                        launchMutation(
                            busy = acting,
                            setBusy = { acting = it },
                            onError = { error = it },
                            fallbackError = "Could not unpin incidents",
                            mutation = { repository.unpinIncidents(slug) },
                            onSuccess = {
                                incidents = incidents.map { JSONObject(it.toString()).put("pin", false) }
                            },
                        )
                    },
                    enabled = !acting && !loading && !savingEditor,
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) { Text("Unpin all incidents") }
            }
        }
    }

    if (showEditor) {
        IncidentEditorDialog(
            initial = editing,
            saving = savingEditor || loading || acting,
            error = editorError,
            onDismiss = { if (!savingEditor) showEditor = false },
            onSave = { payload ->
                val id = editing?.optLong("id")
                launchMutation(
                    busy = savingEditor,
                    setBusy = { savingEditor = it },
                    onError = { editorError = it },
                    fallbackError = "Could not save incident",
                    mutation = {
                        editorError = ""
                        if (id != null && id > 0) repository.editIncident(slug, id, payload)
                        else repository.postIncident(slug, payload)
                    },
                    onSuccess = { showEditor = false },
                )
            },
        )
    }
    confirmDelete?.let { incident ->
        ConfirmDialog(
            title = "Delete incident?",
            message = "“${incident.optString("title")}” will be removed from the status page.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = {
                val id = incident.optLong("id")
                if (id <= 0) {
                    error = "This incident has no valid identifier."
                } else {
                    launchMutation(
                        busy = acting,
                        setBusy = { acting = it },
                        onError = { error = it },
                        fallbackError = "Could not delete incident",
                        mutation = { repository.deleteIncident(slug, id) },
                        onSuccess = {
                            confirmDelete = null
                            incidents = incidents.filterNot { it.optLong("id") == id }
                        },
                    )
                }
            },
            onDismiss = { confirmDelete = null },
        )
    }
}

@Composable
private fun IncidentCard(
    incident: JSONObject,
    onEdit: () -> Unit,
    onResolve: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val style = incident.optString("style", "warning")
    val color = incidentColor(style)
    val styleLabel = incidentStyles.firstOrNull { it.first == style }?.second ?: style.replaceFirstChar { it.uppercase() }
    val active = incident.bool("active")
    KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        incident.optString("title", "Incident"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (incident.bool("pin")) {
                        Icon(Icons.Default.PushPin, "Pinned", tint = color, modifier = Modifier.size(16.dp))
                    }
                }
                Text(
                    incident.optString("content"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Row(
                    Modifier.padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        if (active) 2 else 1,
                        if (active) "Active" else "Resolved",
                        tint = if (active) KumaColors.Down else KumaColors.Up,
                    )
                    Box(
                        Modifier.size(8.dp).clip(CircleShape).background(color),
                    )
                    Text(
                        "$styleLabel · ${formatKumaTimestamp(incident.optString("createdDate"))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Actions") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Edit") },
                    leadingIcon = { Icon(Icons.Default.Edit, null) },
                    onClick = { menu = false; onEdit() },
                )
                if (active) {
                    DropdownMenuItem(
                        text = { Text("Resolve") },
                        leadingIcon = { Icon(Icons.Default.CheckCircle, null) },
                        onClick = { menu = false; onResolve() },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}

@Composable
private fun IncidentEditorDialog(
    initial: JSONObject?,
    saving: Boolean,
    error: String,
    onDismiss: () -> Unit,
    onSave: (JSONObject) -> Unit,
) {
    val editKey = initial?.optLong("id")
    var title by rememberSaveable(editKey) { mutableStateOf(initial?.optString("title").orEmpty()) }
    var content by rememberSaveable(editKey) { mutableStateOf(initial?.optString("content").orEmpty()) }
    var style by rememberSaveable(editKey) { mutableStateOf(initial?.optString("style", "warning") ?: "warning") }
    var pin by rememberSaveable(editKey) { mutableStateOf(initial?.bool("pin", true) ?: true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Post incident" else "Edit incident") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Field("Title", title, { title = it }, isError = title.isBlank() && content.isNotBlank())
                Field(
                    "Content",
                    content,
                    { content = it },
                    singleLine = false,
                    minLines = 4,
                    maxLines = 8,
                    supporting = "Visible to everyone viewing the status page.",
                    isError = content.isBlank() && title.isNotBlank(),
                )
                PickerField(
                    label = "Style",
                    value = style,
                    options = incidentStyles,
                    onSelect = { style = it },
                )
                // Uptime Kuma always pins newly posted incidents; the switch only
                // has an effect when an existing incident is edited.
                if (initial != null) {
                    SwitchRow(
                        title = "Pin to top",
                        checked = pin,
                        onCheckedChange = { pin = it },
                        subtitle = "Keep this incident above unpinned posts.",
                    )
                }
                if (error.isNotBlank()) {
                    Text(error, color = KumaColors.Down, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(JSONObject().put("title", title.trim()).put("content", content.trim()).put("style", style).put("pin", pin))
                },
                enabled = title.isNotBlank() && content.isNotBlank() && !saving,
            ) { Text(if (saving) "Saving…" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") } },
    )
}
