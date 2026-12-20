package org.kumadroid.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.KumaStatus
import org.kumadroid.app.data.StatusPage
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.str

@Composable
fun StatusPagesScreen(
    repository: KumaRepository,
    onOpen: (String) -> Unit,
    onPreview: (String) -> Unit,
    onIncidents: (String) -> Unit,
) {
    val pages by repository.statusPages.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var deleteTargetSlug by rememberSaveable { mutableStateOf<String?>(null) }
    val deleteTarget = deleteTargetSlug?.let { slug -> pages.firstOrNull { it.slug == slug } }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var busy by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf("") }
    var dialogError by rememberSaveable { mutableStateOf("") }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            TopBar("Status pages", subtitle = "Public pages for your monitors") {
                IconButton(onClick = { showAdd = true }) {
                    Icon(Icons.Default.Add, contentDescription = "Add status page")
                }
            }
        }
        if (error.isNotBlank()) {
            item { InfoBanner(error, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down) }
        }
        if (pages.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Default.Public,
                    title = "No status pages yet",
                    message = "Create a public status page, choose monitors and share its link with anyone.",
                    actionLabel = "Create status page",
                    onAction = { showAdd = true },
                )
            }
        }
        items(pages, key = { it.id }) { page ->
            StatusPageCard(
                page = page,
                onOpen = { onOpen(page.slug) },
                onPreview = { onPreview(page.slug) },
                onIncidents = { onIncidents(page.slug) },
                onDelete = { deleteTargetSlug = page.slug },
            )
        }
    }

    if (showAdd) {
        AddStatusPageDialog(
            onDismiss = { if (!busy) { showAdd = false; dialogError = "" } },
            busy = busy,
            error = dialogError,
            onClearError = { dialogError = "" },
            onAdd = { title, slug ->
                if (!busy) {
                    busy = true
                    dialogError = ""
                    error = ""
                    scope.launch {
                        try {
                            val savedSlug = repository.addStatusPage(title, slug)
                            showAdd = false
                            onOpen(savedSlug)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            dialogError = e.message ?: "Could not create status page"
                        } finally {
                            busy = false
                        }
                    }
                }
            },
        )
    }

    deleteTarget?.let { page ->
        ConfirmDialog(
            title = "Delete status page?",
            message = "\"${page.title}\" and its groups and incidents will be deleted. This cannot be undone.",
            confirmLabel = "Delete",
            destructive = true,
            onDismiss = { deleteTargetSlug = null },
            onConfirm = {
                if (!deleting) {
                    deleting = true
                    error = ""
                    scope.launch {
                        try {
                            repository.deleteStatusPage(page.slug)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: "Could not delete status page"
                        } finally {
                            deleting = false
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun StatusPageCard(
    page: StatusPage,
    onOpen: () -> Unit,
    onPreview: () -> Unit,
    onIncidents: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp), onClick = onOpen) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        page.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill(
                        status = if (page.published) KumaStatus.UP else -1,
                        label = if (page.published) "Public" else "Draft",
                    )
                }
                Text(
                    "/${page.slug}",
                    style = MaterialTheme.typography.bodySmall,
                    color = KumaColors.Brand,
                )
                val description = page.json.str("description")
                if (description.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = "Status page actions")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Edit") },
                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    onClick = { menu = false; onOpen() },
                )
                DropdownMenuItem(
                    text = { Text("Preview") },
                    leadingIcon = { Icon(Icons.Default.Visibility, contentDescription = null) },
                    onClick = { menu = false; onPreview() },
                )
                DropdownMenuItem(
                    text = { Text("Incidents") },
                    leadingIcon = { Icon(Icons.Default.Report, contentDescription = null) },
                    onClick = { menu = false; onIncidents() },
                )
                DropdownMenuItem(
                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.error),
                    onClick = { menu = false; onDelete() },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Tap to edit settings and monitor groups",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val statusPageSlugPattern = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")

fun statusPageSlugify(value: String): String =
    value.lowercase()
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .take(64)
        .trimEnd('-')

@Composable
private fun AddStatusPageDialog(
    onDismiss: () -> Unit,
    busy: Boolean,
    error: String,
    onClearError: () -> Unit,
    onAdd: (String, String) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var slug by rememberSaveable { mutableStateOf("") }
    var slugEdited by rememberSaveable { mutableStateOf(false) }
    val slugValid = statusPageSlugPattern.matches(slug)
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("New status page") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(
                    "Title",
                    title,
                    { value ->
                        title = value
                        onClearError()
                        if (!slugEdited) slug = statusPageSlugify(value)
                    },
                    placeholder = "Service status",
                )
                Field(
                    "Slug",
                    slug,
                    { value ->
                        onClearError()
                        slugEdited = true
                        slug = value.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '-' }
                    },
                    placeholder = "service-status",
                    supporting = when {
                        slug.isNotEmpty() && !slugValid ->
                            "Use lowercase letters, digits, and single hyphens between words."
                        slugValid -> "Public URL: /status/$slug"
                        else -> "Lowercase letters, digits and hyphens only."
                    },
                )
                if (slugEdited && statusPageSlugify(title).isNotEmpty() && slug != statusPageSlugify(title)) {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            onClearError()
                            slug = statusPageSlugify(title)
                            slugEdited = false
                        },
                    ) {
                        Text("Generate slug from title")
                    }
                }
                if (error.isNotBlank()) {
                    Text(error, color = KumaColors.Down, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(title.trim(), slug.trim()) },
                enabled = title.isNotBlank() && slugValid && !busy,
                shape = RoundedCornerShape(50),
            ) { Text(if (busy) "Saving…" else "Create") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}
