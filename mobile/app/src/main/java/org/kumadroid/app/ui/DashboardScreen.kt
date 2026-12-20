package org.kumadroid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.kumadroid.app.data.Beat
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.KumaStatus
import org.kumadroid.app.data.Monitor
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.num
import org.kumadroid.app.data.str

private enum class DashFilter(val label: String) {
    All("All"), Up("Up"), Down("Down"), Maintenance("Maintenance"), Paused("Paused")
}

internal data class DashboardCounts(val up: Int, val down: Int, val paused: Int, val maintenance: Int = 0)

/** Counts every check, including monitors nested inside group folders. */
internal fun dashboardCounts(monitors: List<Monitor>, heartbeats: Map<Long, List<Beat>>): DashboardCounts {
    val checks = monitors.filter { it.type != "group" }
    return DashboardCounts(
        up = checks.count { statusForMonitor(it, heartbeats[it.id]) == KumaStatus.UP },
        down = checks.count {
            val status = statusForMonitor(it, heartbeats[it.id])
            status == KumaStatus.DOWN || status == KumaStatus.PENDING
        },
        paused = checks.count { statusForMonitor(it, heartbeats[it.id]) == -1 },
        maintenance = checks.count { statusForMonitor(it, heartbeats[it.id]) == KumaStatus.MAINTENANCE },
    )
}

@Composable
fun DashboardScreen(
    repository: KumaRepository,
    onOpenMonitor: (Long) -> Unit,
    onAddMonitor: () -> Unit,
    onEditMonitor: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTags: () -> Unit,
) {
    val monitors by repository.monitors.collectAsStateWithLifecycle()
    val dockerHosts by repository.dockerHosts.collectAsStateWithLifecycle()
    val heartbeats by repository.heartbeats.collectAsStateWithLifecycle()
    val serverInfo by repository.serverInfo.collectAsStateWithLifecycle()
    val barStyle by repository.heartbeatBarStyle.collectAsStateWithLifecycle()
    val elapsedStyle by repository.elapsedTimeStyle.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var filterName by rememberSaveable { mutableStateOf(DashFilter.All.name) }
    val filter = DashFilter.entries.firstOrNull { it.name == filterName } ?: DashFilter.All
    var error by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    var actionBusy by remember { mutableStateOf(false) }

    val groupIds = monitors.filter { it.type == "group" }.mapTo(mutableSetOf()) { it.id }
    // Treat monitors whose parent is missing or not a known group as top-level roots
    // so orphaned rows never disappear from the dashboard.
    val roots = monitors.filter { monitor ->
        val parent = monitor.parent
        parent == null || parent == monitor.id || parent !in groupIds
    }
    val children = monitors.mapNotNull { monitor ->
        val parent = monitor.parent
        if (parent != null && parent != monitor.id && parent in groupIds) parent to monitor else null
    }.groupBy({ it.first }, { it.second })
    val needle = query.trim().lowercase()
    fun matchesQuery(monitor: Monitor): Boolean = needle.isEmpty() ||
        monitor.name.lowercase().contains(needle) ||
        monitor.displayTarget(dockerHosts).lowercase().contains(needle) ||
        monitor.type.lowercase().contains(needle) ||
        monitor.tags.any { it.name.lowercase().contains(needle) || it.value.lowercase().contains(needle) }
    fun matchesFilter(monitor: Monitor): Boolean {
        val status = statusForMonitor(monitor, heartbeats[monitor.id])
        return when (filter) {
            DashFilter.All -> true
            DashFilter.Up -> status == KumaStatus.UP
            DashFilter.Down -> status == KumaStatus.DOWN || status == KumaStatus.PENDING
            DashFilter.Maintenance -> status == KumaStatus.MAINTENANCE
            DashFilter.Paused -> status == -1
        }
    }
    // Groups may contain other groups. Visibility is resolved recursively with cycle
    // protection so a matching monitor deep inside nested folders keeps every ancestor visible.
    val visibleIds = mutableSetOf<Long>()
    val visited = mutableSetOf<Long>()
    val visiting = mutableSetOf<Long>()
    fun visit(monitor: Monitor, ancestorNameMatches: Boolean): Boolean {
        if (!visiting.add(monitor.id)) return false
        visited += monitor.id
        try {
            if (monitor.type != "group") {
                val visible = (needle.isEmpty() || ancestorNameMatches || matchesQuery(monitor)) && matchesFilter(monitor)
                if (visible) visibleIds += monitor.id
                return visible
            }
            val nameMatches = needle.isNotEmpty() &&
                (monitor.name.lowercase().contains(needle) || monitor.type.lowercase().contains(needle))
            val inherited = ancestorNameMatches || nameMatches
            // Visit every child: `any` would stop at the first visible one and hide siblings.
            var childVisible = false
            children[monitor.id].orEmpty().forEach { child ->
                if (visit(child, inherited)) childVisible = true
            }
            val showEmpty = needle.isEmpty() && filter == DashFilter.All
            val visible = childVisible || (filter == DashFilter.All && (nameMatches || showEmpty))
            if (visible) visibleIds += monitor.id
            return visible
        } finally {
            visiting.remove(monitor.id)
        }
    }
    val allRoots = roots.toMutableList()
    allRoots.forEach { visit(it, false) }
    // Corrupt data can make groups parent each other in a cycle. Such groups are
    // not roots by parent, so promote any unvisited group to a root to keep it
    // reachable instead of hiding the whole cycle and its children.
    monitors.filter { it.type == "group" && it.id !in visited }.forEach { group ->
        allRoots += group
        visit(group, false)
    }
    val visibleRoots = allRoots.filter { it.id in visibleIds }.distinctBy { it.id }
    // Group children are still checks, even though they are rendered inside a folder.
    val checks = monitors.filter { it.type != "group" }
    val counts = dashboardCounts(monitors, heartbeats)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 28.dp),
    ) {
        item {
            PageTitle("Monitors", "${checks.size} ${if (checks.size == 1) "check" else "checks"} · ${serverInfo.version.ifBlank { "Uptime Kuma" }}") {
                IconButton(
                    onClick = {
                        refreshing = true
                        error = ""
                        scope.launch {
                            try {
                                repository.refreshAll()
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = e.message ?: "Refresh failed"
                            } finally {
                                refreshing = false
                            }
                        }
                    },
                    enabled = !refreshing,
                ) {
                    if (refreshing) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = onAddMonitor) {
                    Icon(Icons.Default.Add, contentDescription = "Add monitor", tint = KumaColors.Brand)
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SummaryPill(
                    "Up",
                    counts.up,
                    KumaColors.Up,
                    selected = filter == DashFilter.Up,
                    onClick = { filterName = if (filter == DashFilter.Up) DashFilter.All.name else DashFilter.Up.name },
                    modifier = Modifier.weight(1f),
                )
                SummaryPill(
                    "Down",
                    counts.down,
                    KumaColors.Down,
                    selected = filter == DashFilter.Down,
                    onClick = { filterName = if (filter == DashFilter.Down) DashFilter.All.name else DashFilter.Down.name },
                    modifier = Modifier.weight(1f),
                )
                SummaryPill(
                    "Maint.",
                    counts.maintenance,
                    KumaColors.Pending,
                    selected = filter == DashFilter.Maintenance,
                    onClick = { filterName = if (filter == DashFilter.Maintenance) DashFilter.All.name else DashFilter.Maintenance.name },
                    modifier = Modifier.weight(1f),
                )
                SummaryPill(
                    "Paused",
                    counts.paused,
                    MaterialTheme.colorScheme.onSurfaceVariant,
                    selected = filter == DashFilter.Paused,
                    onClick = { filterName = if (filter == DashFilter.Paused) DashFilter.All.name else DashFilter.Paused.name },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                SearchField(query, { query = it })
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DashFilter.entries.forEach { f ->
                        val count = when (f) {
                            DashFilter.All -> checks.size
                            DashFilter.Up -> counts.up
                            DashFilter.Down -> counts.down
                            DashFilter.Maintenance -> counts.maintenance
                            DashFilter.Paused -> counts.paused
                        }
                        ChipButton("${f.label} ($count)", filter == f) { filterName = f.name }
                    }
                }
            }
        }
        if (error.isNotBlank()) {
            item {
                InfoBanner(error, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), KumaColors.Down)
            }
        }
        if (visibleRoots.isEmpty()) {
            val hasFilters = query.isNotBlank() || filter != DashFilter.All
            item {
                EmptyState(
                    icon = if (monitors.isEmpty()) Icons.Default.CloudOff else Icons.Default.SearchOff,
                    title = if (monitors.isEmpty()) "No monitors yet" else "Nothing matches",
                    message = if (monitors.isEmpty()) {
                        "Create your first check and it will show up here with live heartbeats."
                    } else {
                        "Try a different search or status filter."
                    },
                    actionLabel = when {
                        monitors.isEmpty() -> "Add monitor"
                        hasFilters -> "Clear filters"
                        else -> null
                    },
                    onAction = when {
                        monitors.isEmpty() -> onAddMonitor
                        hasFilters -> {
                            {
                                query = ""
                                filterName = DashFilter.All.name
                            }
                        }
                        else -> null
                    },
                )
            }
        }
        items(visibleRoots, key = { it.id }) { monitor ->
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                if (monitor.type == "group") {
                    GroupCard(
                        monitor = monitor,
                        childrenByParent = children,
                        visibleIds = visibleIds,
                        heartbeats = heartbeats,
                        showBars = barStyle != "none",
                        onOpen = onOpenMonitor,
                        onEdit = onEditMonitor,
                        onTogglePause = { id ->
                            if (!actionBusy) {
                                actionBusy = true
                                error = ""
                                scope.launch {
                                    try {
                                        val target = monitors.firstOrNull { it.id == id } ?: return@launch
                                        if (target.active) repository.pauseMonitor(id) else repository.resumeMonitor(id)
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = e.message ?: "Action failed"
                                    } finally {
                                        actionBusy = false
                                    }
                                }
                            }
                        },
                        dockerHosts = dockerHosts,
                        actionBusy = actionBusy,
                    )
                } else {
                    MonitorCard(
                        monitor = monitor,
                        beats = heartbeats[monitor.id].orEmpty(),
                        barStyle = barStyle,
                        elapsedStyle = elapsedStyle,
                        dockerHosts = dockerHosts,
                        onOpen = { onOpenMonitor(monitor.id) },
                        onEdit = { onEditMonitor(monitor.id) },
                        onTogglePause = {
                            if (!actionBusy) {
                                actionBusy = true
                                error = ""
                                scope.launch {
                                    try {
                                        if (monitor.active) repository.pauseMonitor(monitor.id) else repository.resumeMonitor(monitor.id)
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = e.message ?: "Action failed"
                                    } finally {
                                        actionBusy = false
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun SummaryPill(
    label: String,
    count: Int,
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .clip(shape)
            .background(color.copy(alpha = if (selected) 0.22f else 0.09f))
            .border(1.dp, if (selected) color.copy(alpha = 0.55f) else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(7.dp).background(color, RoundedCornerShape(50)))
        Text(count.toString(), style = MaterialTheme.typography.titleMedium, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MonitorCard(
    monitor: Monitor,
    beats: List<Beat>,
    barStyle: String,
    elapsedStyle: String,
    dockerHosts: List<org.json.JSONObject>,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onTogglePause: () -> Unit,
) {
    val status = statusForMonitor(monitor, beats)
    val last = beats.lastOrNull()
    val lastPing = last?.ping
    KumaCard(onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(status, 11)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    monitor.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (monitor.displayTarget(dockerHosts).isNotBlank()) {
                    Text(
                        monitor.displayTarget(dockerHosts),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            MonitorMenu(monitor, onEdit, onTogglePause)
        }
        if (monitor.tags.isNotEmpty()) {
            Spacer(Modifier.height(9.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                monitor.tags.take(3).forEach { tag ->
                    val label = if (tag.value.isNotBlank()) "${tag.name}: ${tag.value}" else tag.name
                    TagPill(label, tag.color)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (barStyle == "normal") {
            HeartbeatBars(beats, count = 42, height = 32)
            Spacer(Modifier.height(10.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (!monitor.active) "Paused" else statusLabel(status),
                style = MaterialTheme.typography.labelMedium,
                color = if (!monitor.active) MaterialTheme.colorScheme.onSurfaceVariant else statusColor(status),
            )
            if (elapsedStyle != "none") {
                if (elapsedStyle == "with-line") {
                    DotDivider()
                } else {
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    last?.let { beatAgo(it.timeMillis) } ?: "waiting for data",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.weight(1f))
            if (lastPing != null) {
                Text(
                    "${lastPing.toInt()} ms",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    humanInterval(monitor.interval),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (barStyle == "bottom") {
            Spacer(Modifier.height(10.dp))
            HeartbeatBars(beats, count = 42, height = 22)
        }
    }
}

private fun descendantCheckCount(
    groupId: Long,
    childrenByParent: Map<Long, List<Monitor>>,
    visited: MutableSet<Long> = mutableSetOf(),
): Int {
    if (!visited.add(groupId)) return 0
    return childrenByParent[groupId].orEmpty().sumOf { child ->
        if (child.type == "group") descendantCheckCount(child.id, childrenByParent, visited) else 1
    }
}

@Composable
private fun GroupCard(
    monitor: Monitor,
    childrenByParent: Map<Long, List<Monitor>>,
    visibleIds: Set<Long>,
    heartbeats: Map<Long, List<Beat>>,
    showBars: Boolean,
    onOpen: (Long) -> Unit,
    onEdit: (Long) -> Unit,
    onTogglePause: (Long) -> Unit,
    dockerHosts: List<org.json.JSONObject>,
    actionBusy: Boolean,
) {
    val children = childrenByParent[monitor.id].orEmpty().filter { it.id in visibleIds }
    val totalChecks = descendantCheckCount(monitor.id, childrenByParent)
    KumaCard {
        Row(
            Modifier.fillMaxWidth().clickable { onOpen(monitor.id) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                androidx.compose.material.icons.Icons.Default.Folder,
                contentDescription = null,
                tint = if (monitor.active) KumaColors.Brand else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(monitor.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    buildString {
                        append("$totalChecks ${if (totalChecks == 1) "monitor" else "monitors"}")
                        if (!monitor.active) {
                            append(" · ")
                            append(if (monitor.parentInactive) "Parent group paused" else "Paused")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = { onTogglePause(monitor.id) },
                enabled = !monitor.parentInactive && !actionBusy,
            ) {
                Icon(
                    if (monitor.active) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = when {
                        monitor.parentInactive -> "Parent group paused"
                        monitor.active -> "Pause group"
                        else -> "Resume group"
                    },
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = { onEdit(monitor.id) }) {
                Icon(Icons.Default.Edit, contentDescription = "Edit group", modifier = Modifier.size(18.dp))
            }
        }
        if (children.isEmpty()) {
            Text(
                if (totalChecks == 0) "This group is empty." else "No monitors match the current filter.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        children.forEach { child ->
            MonitorTreeRow(
                monitor = child,
                depth = 0,
                childrenByParent = childrenByParent,
                visibleIds = visibleIds,
                heartbeats = heartbeats,
                showBars = showBars,
                onOpen = onOpen,
                onEdit = onEdit,
                onTogglePause = onTogglePause,
                dockerHosts = dockerHosts,
                actionBusy = actionBusy,
                ancestors = setOf(monitor.id),
            )
        }
    }
}

@Composable
private fun MonitorTreeRow(
    monitor: Monitor,
    depth: Int,
    childrenByParent: Map<Long, List<Monitor>>,
    visibleIds: Set<Long>,
    heartbeats: Map<Long, List<Beat>>,
    showBars: Boolean,
    onOpen: (Long) -> Unit,
    onEdit: (Long) -> Unit,
    onTogglePause: (Long) -> Unit,
    dockerHosts: List<org.json.JSONObject>,
    actionBusy: Boolean,
    ancestors: Set<Long> = emptySet(),
) {
    if (monitor.id !in visibleIds || monitor.id in ancestors) return
    val indent = Modifier.padding(start = (depth * 14).dp)
    if (monitor.type == "group") {
        val childChecks = descendantCheckCount(monitor.id, childrenByParent)
        Row(
            indent
                .fillMaxWidth()
                .clickable { onOpen(monitor.id) }
                .padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Folder,
                contentDescription = null,
                tint = KumaColors.Brand,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(monitor.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        append("$childChecks ${if (childChecks == 1) "monitor" else "monitors"}")
                        if (!monitor.active) append(if (monitor.parentInactive) " · Parent paused" else " · Paused")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = { onTogglePause(monitor.id) },
                enabled = !monitor.parentInactive && !actionBusy,
            ) {
                Icon(
                    if (monitor.active) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (monitor.active) "Pause group" else "Resume group",
                    modifier = Modifier.size(16.dp),
                )
            }
            IconButton(onClick = { onEdit(monitor.id) }) {
                Icon(Icons.Default.Edit, contentDescription = "Edit group", modifier = Modifier.size(16.dp))
            }
        }
        val nextAncestors = ancestors + monitor.id
        childrenByParent[monitor.id].orEmpty().forEach { child ->
            MonitorTreeRow(
                child, depth + 1, childrenByParent, visibleIds, heartbeats, showBars, onOpen,
                onEdit = onEdit,
                onTogglePause = onTogglePause,
                dockerHosts = dockerHosts,
                actionBusy = actionBusy,
                ancestors = nextAncestors,
            )
        }
        return
    }
    Row(
        indent
            .fillMaxWidth()
            .clickable { onOpen(monitor.id) }
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(statusForMonitor(monitor, heartbeats[monitor.id]), 9)
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(monitor.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                monitor.displayTarget(dockerHosts),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (showBars) {
            Box(Modifier.width(88.dp)) {
                HeartbeatBars(heartbeats[monitor.id].orEmpty(), count = 18, height = 20)
            }
        }
        IconButton(
            onClick = { onTogglePause(monitor.id) },
            enabled = !monitor.parentInactive && !actionBusy,
        ) {
            Icon(
                if (monitor.active) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (monitor.active) "Pause monitor" else "Resume monitor",
                modifier = Modifier.size(16.dp),
            )
        }
        IconButton(onClick = { onEdit(monitor.id) }) {
            Icon(Icons.Default.Edit, contentDescription = "Edit monitor", modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun MonitorMenu(monitor: Monitor, onEdit: () -> Unit, onTogglePause: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = "More", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Edit monitor") },
                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                onClick = { open = false; onEdit() },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        when {
                            monitor.parentInactive -> "Parent group paused"
                            monitor.active -> "Pause"
                            else -> "Resume"
                        },
                    )
                },
                leadingIcon = {
                    Icon(
                        if (monitor.active) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                    )
                },
                enabled = !monitor.parentInactive,
                onClick = { open = false; onTogglePause() },
            )
        }
    }
}
