package org.kumadroid.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.kumadroid.app.data.Beat
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.KumaStatus
import org.kumadroid.app.data.Monitor
import org.kumadroid.app.data.MonitorCatalog
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.dbl
import org.kumadroid.app.data.formatKumaTimestamp
import org.kumadroid.app.data.long
import org.kumadroid.app.data.num
import org.kumadroid.app.data.str

private data class ChartPeriod(val label: String, val hours: Int)

internal fun mergeMonitorBeatsForPeriod(
    history: List<Beat>,
    live: List<Beat>,
    historyHours: Int,
    nowMillis: Long = System.currentTimeMillis(),
): List<Beat> {
    val cutoff = nowMillis - historyHours.coerceAtLeast(0).toLong() * 3_600_000L
    return (history + live.filter { it.timeMillis >= cutoff })
        .distinctBy {
            "${it.monitorId}|${it.time}|${it.status}|${it.msg}|${it.ping}|${it.important}|" +
                "${it.retries}|${it.duration}|${it.downCount}|${it.response}"
        }
        .sortedBy { it.timeMillis }
}

/**
 * One server-side uptime bucket. `up`/`down` are heartbeat counts, not
 * status codes; `avgPing` is null when the bucket had no successful checks.
 */
internal data class PingChartPoint(
    val timestamp: Long,
    val avgPing: Double?,
    val minPing: Double?,
    val maxPing: Double?,
    val up: Double,
    val down: Double,
    val maintenance: Double,
) {
    val statusCount: Double get() = down + maintenance
    val hasPing: Boolean get() = up > 0.0 && avgPing != null && avgPing.isFinite()
}

internal data class PingChartData(
    val points: List<PingChartPoint>,
    val bucketSeconds: Long,
    val gapThresholdSeconds: Long,
    val maxAveragePing: Double,
    val averagePing: Double?,
    val minPing: Double?,
    val maxPing: Double?,
) {
    val hasData: Boolean get() = points.isNotEmpty()
    val hasPing: Boolean get() = points.any { it.hasPing }
}

/**
 * Normalizes the newest-first, sparse server response into an ascending,
 * time-positioned series. Empty buckets are omitted (as upstream PingChart
 * does), and ping metrics only use buckets that actually contain successful
 * checks. Zero `avgPing` values for down/maintenance buckets are not pings.
 */
internal fun pingChartData(
    raw: List<JSONObject>,
    periodHours: Int,
    monitorIntervalSeconds: Int = 60,
): PingChartData {
    val bucketSeconds = when {
        periodHours <= 24 -> 60L
        periodHours <= 720 -> 3_600L
        else -> 86_400L
    }
    val points = raw.mapNotNull { obj ->
        val rawTimestamp = obj.long("timestamp", 0L)
        val timestamp = if (rawTimestamp > 10_000_000_000L) rawTimestamp / 1_000L else rawTimestamp
        if (timestamp <= 0L) return@mapNotNull null
        val up = (obj.dbl("up") ?: 0.0).coerceAtLeast(0.0)
        val down = (obj.dbl("down") ?: 0.0).coerceAtLeast(0.0)
        val maintenance = if (obj.has("maintenance") && !obj.isNull("maintenance")) {
            (obj.dbl("maintenance") ?: 0.0).coerceAtLeast(0.0)
        } else {
            0.0
        }
        if (up == 0.0 && down == 0.0 && maintenance == 0.0) return@mapNotNull null
        PingChartPoint(
            timestamp = timestamp,
            avgPing = obj.dbl("avgPing")?.takeIf { it.isFinite() },
            minPing = obj.dbl("minPing")?.takeIf { it.isFinite() },
            maxPing = obj.dbl("maxPing")?.takeIf { it.isFinite() },
            up = up,
            down = down,
            maintenance = maintenance,
        )
    }.sortedBy { it.timestamp }

    val pingPoints = points.filter { it.hasPing }
    val totalUp = pingPoints.sumOf { it.up }
    val averagePing = if (totalUp > 0.0) {
        pingPoints.sumOf { it.avgPing!! * it.up } / totalUp
    } else {
        null
    }
    return PingChartData(
        points = points,
        bucketSeconds = bucketSeconds,
        gapThresholdSeconds = maxOf(
            if (periodHours <= 24) 600L else 36_000L,
            monitorIntervalSeconds.coerceAtLeast(1).toLong() * 10L,
        ),
        maxAveragePing = pingPoints.mapNotNull { it.avgPing }.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0,
        averagePing = averagePing,
        minPing = pingPoints.mapNotNull { it.minPing }.minOrNull(),
        maxPing = pingPoints.mapNotNull { it.maxPing }.maxOrNull(),
    )
}

internal fun formatMonitorTimeout(json: JSONObject): String {
    val value = json.dbl("timeout") ?: 48.0
    if (value == 0.0) return "Disabled"
    return if (value % 1.0 == 0.0) "${value.toLong()}s" else "${value}s"
}

/** Counts leaf monitor descendants under [rootId]; groups are containers, not monitors. */
internal fun countDescendantMonitors(monitors: List<Monitor>, rootId: Long): Int {
    val childrenByParent = monitors.groupBy { it.parent }
    val seen = mutableSetOf(rootId)
    val queue = ArrayDeque<Long>()
    queue.add(rootId)
    var count = 0
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        childrenByParent[current].orEmpty().forEach { child ->
            if (seen.add(child.id)) {
                if (child.type != "group") count++
                queue.add(child.id)
            }
        }
    }
    return count
}

/**
 * Mirrors Uptime Kuma 2.5.5's group check (`server/monitor-types/group.js`): only
 * direct active children participate. A child group contributes its own last
 * beat, not the accumulated status of its leaves. A paused group is -1, an
 * empty group is pending, missing beats and pending beats produce pending,
 * down wins, and maintenance/unknown statuses are ignored.
 */
internal fun aggregateGroupStatus(
    group: Monitor,
    monitors: List<Monitor>,
    beats: Map<Long, List<Beat>>,
): Int {
    if (!group.active) return -1
    val children = monitors.filter { it.parent == group.id }
    if (children.isEmpty()) return KumaStatus.PENDING
    var worst = KumaStatus.UP
    for (child in children) {
        if (!child.active) continue
        val beat = beats[child.id]?.lastOrNull()
        if (beat == null) {
            if (worst == KumaStatus.UP) worst = KumaStatus.PENDING
            continue
        }
        when (beat.status) {
            KumaStatus.DOWN -> return KumaStatus.DOWN
            KumaStatus.PENDING -> if (worst != KumaStatus.DOWN) worst = KumaStatus.PENDING
            // UP, maintenance and unknown statuses leave the aggregate unchanged.
        }
    }
    return worst
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MonitorDetailScreen(
    repository: KumaRepository,
    monitorId: Long,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onEvents: () -> Unit,
    onImportant: () -> Unit,
    onClone: () -> Unit,
    onDeleted: () -> Unit,
) {
    val monitors by repository.monitors.collectAsStateWithLifecycle()
    val liveBeats by repository.heartbeats.collectAsStateWithLifecycle()
    val important by repository.importantBeats.collectAsStateWithLifecycle()
    val uptime by repository.uptime.collectAsStateWithLifecycle()
    val avgPing by repository.avgPing.collectAsStateWithLifecycle()
    val certInfo by repository.certInfo.collectAsStateWithLifecycle()
    val domainInfo by repository.domainInfo.collectAsStateWithLifecycle()
    val serverInfo by repository.serverInfo.collectAsStateWithLifecycle()
    val dockerHosts by repository.dockerHosts.collectAsStateWithLifecycle()
    val barStyle by repository.heartbeatBarStyle.collectAsStateWithLifecycle()
    val elapsedStyle by repository.elapsedTimeStyle.collectAsStateWithLifecycle()
    val monitor = monitors.firstOrNull { it.id == monitorId }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var history by remember { mutableStateOf<List<Beat>>(emptyList()) }
    var chart by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var historyHours by rememberSaveable { mutableIntStateOf(24) }
    var chartHours by rememberSaveable { mutableIntStateOf(24) }
    var loadingHistory by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var historyError by remember { mutableStateOf("") }
    var chartError by remember { mutableStateOf("") }
    var chartLoading by remember { mutableStateOf(true) }
    var chartReloadKey by remember { mutableIntStateOf(0) }
    var chartPeriodLoaded by remember { mutableIntStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var actionBusy by remember { mutableStateOf(false) }
    var screenshot by remember { mutableStateOf<ImageBitmap?>(null) }
    var screenshotError by remember { mutableStateOf("") }
    var screenshotLoading by remember { mutableStateOf(false) }
    var screenshotReload by remember { mutableIntStateOf(0) }
    var pushLanguage by rememberSaveable { mutableStateOf("javascript-fetch") }
    var pushCode by remember { mutableStateOf("") }
    var pushCodeError by remember { mutableStateOf("") }
    val screenshotPath = monitor?.json?.str("screenshot").orEmpty()

    val pushUrl = if (monitor?.type == "push") {
        val token = monitor.json.str("pushToken")
        if (token.isBlank()) "" else {
            val base = serverInfo.raw.str("primaryBaseURL").ifBlank { repository.serverUrl }
            base.trimEnd('/') + "/api/push/" + token + "?status=up&msg=OK&ping="
        }
    } else ""

    LaunchedEffect(pushUrl, pushLanguage, monitor?.interval) {
        if (pushUrl.isBlank()) return@LaunchedEffect
        pushCode = ""
        pushCodeError = ""
        try {
            val interval = (monitor?.interval ?: 60).toString()
            // Substitute the placeholder URL first, then the hard-coded interval
            // literal only on lines that define an interval. A plain replace("60")
            // would also corrupt ports and tokens.
            val example = repository.getPushExample(pushLanguage)
                .replace("https://example.com/api/push/key?status=up&msg=OK&ping=", pushUrl)
            pushCode = example.lines().joinToString("\n") { line ->
                when {
                    line.contains("interval", ignoreCase = true) ->
                        line.replace(Regex("""\b60\b"""), interval)
                    line.trimStart().startsWith("docker run") ->
                        line.replace(Regex("""(\s)60\s*$"""), "$1$interval")
                    else -> line
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pushCodeError = e.message ?: "Could not load example"
        }
    }

    LaunchedEffect(monitorId, screenshotPath, screenshotReload) {
        if (screenshotPath.isBlank()) {
            screenshot = null
            screenshotError = ""
            screenshotLoading = false
            return@LaunchedEffect
        }
        screenshotLoading = true
        try {
            val bytes = repository.fetchImage(screenshotPath)
            val decoded = withContext(Dispatchers.IO) {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }
            if (decoded != null) {
                screenshot = decoded
                screenshotError = ""
            } else {
                screenshot = null
                screenshotError = "Could not decode screenshot"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            screenshot = null
            screenshotError = e.message ?: "Could not load screenshot"
        } finally {
            screenshotLoading = false
        }
    }

    val chartPeriods = listOf(
        ChartPeriod("1h", 1), ChartPeriod("3h", 3), ChartPeriod("6h", 6),
        ChartPeriod("24h", 24), ChartPeriod("7d", 168), ChartPeriod("30d", 720), ChartPeriod("1y", 8760),
    )

    LaunchedEffect(monitorId) {
        try {
            repository.loadImportantBeats(monitorId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The live heartbeat stream still appends important events if
            // the initial page request fails.
        }
    }

    LaunchedEffect(monitorId, historyHours) {
        loadingHistory = true
        history = emptyList()
        historyError = ""
        try {
            history = repository.getMonitorBeats(monitorId, historyHours)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            historyError = e.message ?: "Could not load heartbeats"
        } finally {
            loadingHistory = false
        }
    }
    LaunchedEffect(monitorId, chartHours, chartReloadKey) {
        if (chartPeriodLoaded != chartHours) {
            chart = emptyList()
            chartPeriodLoaded = 0
        }
        chartLoading = true
        chartError = ""
        try {
            chart = repository.getChartData(monitorId, chartHours)
            chartPeriodLoaded = chartHours
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            chartError = e.message ?: "Could not load chart"
        } finally {
            chartLoading = false
        }
    }
    // Match the web dashboard's five-minute chart refresh. The loaded data
    // stays visible while a silent refresh is in flight.
    LaunchedEffect(monitorId, chartHours) {
        while (true) {
            delay(5 * 60_000L)
            chartReloadKey++
        }
    }

    if (monitor == null) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            TopBar("Monitor", onBack = onBack)
            EmptyState(Icons.Default.Delete, "Monitor not found", "It may have been deleted from another client.")
        }
        return
    }

    val beats = mergeMonitorBeatsForPeriod(
        history = history,
        live = liveBeats[monitorId].orEmpty(),
        historyHours = historyHours,
    )
    val status = if (monitor.type == "group") {
        aggregateGroupStatus(monitor, monitors, liveBeats)
    } else {
        statusForMonitor(monitor, beats)
    }
    val last = beats.lastOrNull()
    val uptime24 = uptime["${monitorId}_24"]
    val uptime30 = uptime["${monitorId}_720"]
    val uptime1y = uptime["${monitorId}_1y"]
    val importantForMonitor = important[monitorId].orEmpty()
    val chartData = pingChartData(chart, chartHours, monitor.interval)

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item {
            TopBar(
                title = monitor.name,
                subtitle = MonitorCatalog.label(monitor.type),
                onBack = onBack,
                actions = {
                    IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        when {
                                            monitor.parentInactive -> "Parent group paused"
                                            monitor.active -> "Pause monitor"
                                            else -> "Resume monitor"
                                        },
                                    )
                                },
                                leadingIcon = { Icon(if (monitor.active) Icons.Default.Pause else Icons.Default.PlayArrow, null) },
                                enabled = !monitor.parentInactive && !actionBusy,
                                onClick = {
                                    menuOpen = false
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
                            DropdownMenuItem(
                                text = { Text("Clone monitor") },
                                leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                                onClick = { menuOpen = false; onClone() },
                            )
                            DropdownMenuItem(
                                text = { Text("Clear events") },
                                leadingIcon = { Icon(Icons.Default.Event, null) },
                                onClick = { menuOpen = false; confirmClear = "events" },
                            )
                            DropdownMenuItem(
                                text = { Text("Clear heartbeats") },
                                leadingIcon = { Icon(Icons.Default.Event, null) },
                                onClick = { menuOpen = false; confirmClear = "heartbeats" },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete monitor", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; confirmDelete = true },
                            )
                        }
                    }
                },
            )
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                if (error.isNotBlank()) {
                    InfoBanner(error, Modifier.padding(bottom = 8.dp), KumaColors.Down)
                }
                KumaCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(status, 13)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (!monitor.active) {
                                    StatusPill(-1, "Paused")
                                    if (monitor.json.bool("maintenance")) {
                                        Spacer(Modifier.width(6.dp))
                                        StatusPill(KumaStatus.MAINTENANCE, "Maintenance")
                                    }
                                } else {
                                    StatusPill(status, statusLabel(status))
                                }
                            }
                            if (monitor.displayTarget(dockerHosts).isNotBlank()) {
                                Spacer(Modifier.height(7.dp))
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            clipboard.setText(AnnotatedString(monitor.displayTarget(dockerHosts)))
                                            repository.notify("Target copied")
                                        }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        monitor.displayTarget(dockerHosts),
                                        style = MaterialTheme.typography.bodySmall.merge(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = "Copy target",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (monitor.description.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(monitor.description, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (monitor.tags.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            monitor.tags.forEach { tag ->
                                val label = if (tag.value.isNotBlank()) "${tag.name}: ${tag.value}" else tag.name
                                TagPill(label, tag.color)
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    if (barStyle != "none") {
                        HeartbeatBars(beats, count = 50, height = 36)
                        Spacer(Modifier.height(8.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (elapsedStyle != "none") {
                            if (last == null) {
                                Text(
                                    "No heartbeat yet",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Text(
                                    "Last check",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (elapsedStyle == "with-line") {
                                    DotDivider()
                                } else {
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(
                                    beatAgo(last.timeMillis),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onEvents) { Text("All heartbeats") }
                    }
                }
            }
        }
        if (pushUrl.isNotBlank()) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    FormSection("Push URL", "Call this URL from a script to record a heartbeat. The token is secret.") {
                        Text(
                            pushUrl,
                            style = MaterialTheme.typography.bodySmall.merge(fontFamily = FontFamily.Monospace),
                        )
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(pushUrl))
                            repository.notify("Push URL copied")
                        }) {
                            Text("Copy push URL")
                        }
                        PickerField(
                            "Code example",
                            pushLanguage,
                            listOf(
                                "javascript-fetch" to "JavaScript (fetch)",
                                "typescript-fetch" to "TypeScript (fetch)",
                                "python" to "Python",
                                "go" to "Go",
                                "java" to "Java",
                                "csharp" to "C#",
                                "php" to "PHP",
                                "bash-curl" to "Bash (curl)",
                                "powershell" to "PowerShell",
                                "docker" to "Docker",
                            ),
                            { pushLanguage = it },
                        )
                        when {
                            pushCodeError.isNotBlank() -> InfoBanner(pushCodeError, tone = KumaColors.Down)
                            pushCode.isNotBlank() -> {
                                Text(
                                    pushCode,
                                    style = MaterialTheme.typography.bodySmall.merge(fontFamily = FontFamily.Monospace),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 260.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                                        .padding(10.dp)
                                        .verticalScroll(rememberScrollState()),
                                )
                                TextButton(onClick = {
                                    clipboard.setText(AnnotatedString(pushCode))
                                    repository.notify("Code example copied")
                                }) {
                                    Text("Copy code")
                                }
                            }
                            else -> Text(
                                "Loading example…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        if (monitor.type == "real-browser") {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    FormSection("Latest screenshot") {
                        when {
                            screenshotLoading && screenshot == null -> Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    "Loading screenshot…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            screenshot != null -> {
                                Image(
                                    bitmap = screenshot!!,
                                    contentDescription = "Latest browser screenshot",
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)),
                                    contentScale = ContentScale.FillWidth,
                                )
                                if (screenshotLoading) {
                                    LinearProgressIndicator(
                                        Modifier.fillMaxWidth(),
                                        color = KumaColors.Brand,
                                    )
                                }
                            }
                            screenshotError.isNotBlank() -> InfoBanner(screenshotError, tone = KumaColors.Down)
                            else -> Text(
                                "No screenshot has been captured yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = { screenshotReload++ },
                            enabled = !screenshotLoading,
                        ) {
                            Text(if (screenshotLoading) "Reloading…" else "Reload screenshot")
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                KumaCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        UptimeRing(uptime24, size = 92, label = "24 hours")
                        UptimeRing(uptime30, size = 92, label = "30 days")
                        UptimeRing(uptime1y, size = 92, label = "1 year")
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("Avg ping", avgPing[monitorId]?.let { "${it.toInt()} ms" } ?: "—", Modifier.weight(1f), Icons.Default.Speed)
                        MetricTile("Interval", humanInterval(monitor.interval), Modifier.weight(1f), Icons.Default.Timer)
                        MetricTile("Retries", monitor.json.num("maxretries").toString(), Modifier.weight(1f))
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                KumaCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Response time", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.weight(1f))
                        Text(
                            chartPeriods.firstOrNull { it.hours == chartHours }?.label ?: "${chartHours}h",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        chartPeriods.forEach { p ->
                            ChipButton(p.label, chartHours == p.hours) { chartHours = p.hours }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (chartLoading && chart.isNotEmpty()) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = KumaColors.Brand)
                        Spacer(Modifier.height(6.dp))
                    }
                    if (chartError.isNotBlank()) {
                        InfoBanner(chartError, tone = KumaColors.Down)
                        TextButton(
                            onClick = { chartReloadKey++ },
                            enabled = !chartLoading,
                        ) { Text("Retry chart") }
                    }
                    when {
                        chartLoading && chart.isEmpty() -> Text(
                            "Loading response time…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                        chart.isNotEmpty() -> PingChart(chart, chartHours, monitor.interval, 190)
                        chartError.isBlank() -> PingChart(chart, chartHours, monitor.interval, 190)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile(
                            "Avg",
                            chartData.averagePing?.let { "${it.toInt()} ms" } ?: "—",
                            Modifier.weight(1f),
                        )
                        MetricTile(
                            "Min",
                            chartData.minPing?.let { "${it.toInt()} ms" } ?: "—",
                            Modifier.weight(1f),
                        )
                        MetricTile(
                            "Max",
                            chartData.maxPing?.let { "${it.toInt()} ms" } ?: "—",
                            Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                KumaCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Recent heartbeats", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onEvents) { Text("View all") }
                    }
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(24 to "24h", 168 to "7d", 720 to "30d").forEach { (hours, label) ->
                            ChipButton(label, historyHours == hours) { historyHours = hours }
                        }
                    }
                    if (historyError.isNotBlank()) {
                        InfoBanner(historyError, tone = KumaColors.Down)
                    }
                    if (loadingHistory && beats.isEmpty()) {
                        Text("Loading…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    beats.takeLast(8).reversed().forEach { beat ->
                        BeatRow(beat)
                    }
                    if (beats.isEmpty()) {
                        Text(
                            "No heartbeats recorded in this period.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                KumaCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Important events", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onImportant) { Text("View all") }
                    }
                    if (importantForMonitor.isEmpty()) {
                        Text(
                            "No down or recovery events yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    importantForMonitor.take(4).forEach { beat -> BeatRow(beat) }
                }
            }
        }
        val cert = certInfo[monitorId]
        if (cert != null) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    FormSection("TLS certificate") {
                        // The server emits { valid, certInfo: { subject, issuer, ... } };
                        // older versions sent the certificate fields at the root.
                        val details = cert.optJSONObject("certInfo") ?: cert
                        val subject = details.optJSONObject("subject")?.str("CN").orEmpty()
                        val issuer = details.optJSONObject("issuer")?.str("CN").orEmpty()
                        InfoRow("Subject", subject)
                        InfoRow("Issuer", issuer)
                        InfoRow("Valid from", details.str("valid_from"))
                        InfoRow("Valid to", details.str("valid_to"))
                        val days = details.str("daysRemaining")
                        if (days.isNotBlank()) InfoRow("Days remaining", days)
                        if (cert.has("valid") && !cert.bool("valid", true)) InfoRow("Status", "Invalid certificate")
                    }
                }
            }
        }
        val domain = domainInfo[monitorId]
        if (domain != null) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    FormSection("Domain expiry") {
                        InfoRow("Days remaining", domain.str("daysRemaining", "—"))
                        InfoRow("Expires on", domain.str("expiresOn", "—"))
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                KumaCard {
                    InfoRow("Type", MonitorCatalog.label(monitor.type))
                    InfoRow("Parent", monitors.firstOrNull { it.id == monitor.parent }?.name ?: "—")
                    InfoRow("Heartbeat interval", humanInterval(monitor.interval))
                    InfoRow("Retry interval", humanInterval(monitor.json.num("retryInterval", 60)))
                    InfoRow("Max retries", monitor.json.num("maxretries").toString())
                    InfoRow("Timeout", formatMonitorTimeout(monitor.json))
                    InfoRow("Upside down", if (monitor.json.bool("upsideDown")) "Yes" else "No")
                    val createdDate = monitor.json.str("createdDate")
                    if (createdDate.isNotBlank()) InfoRow("Created", formatKumaTimestamp(createdDate))
                }
            }
        }
        if (monitor.type == "group") {
            val children = monitors.filter { it.parent == monitor.id }
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    KumaCard {
                        Text("Monitors in this group", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        if (children.isEmpty()) {
                            Text(
                                "No monitors in this group.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        children.forEach { child ->
                            val childStatus = if (child.type == "group") {
                                aggregateGroupStatus(child, monitors, liveBeats)
                            } else {
                                statusForMonitor(child, liveBeats[child.id])
                            }
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StatusDot(childStatus, 8)
                                Spacer(Modifier.width(8.dp))
                                Text(child.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    when {
                                        child.parentInactive -> "Parent paused"
                                        !child.active -> "Paused"
                                        else -> statusLabel(childStatus)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = statusColor(childStatus),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        val childCount = if (monitor.type == "group") countDescendantMonitors(monitors, monitor.id) else 0
        ConfirmDialog(
            title = "Delete ${monitor.name}?",
            message = if (monitor.type == "group") {
                "All heartbeats, events and settings for this group" +
                    (if (childCount > 0) " and its $childCount child monitor${if (childCount == 1) "" else "s"}" else "") +
                    " will be removed. This cannot be undone."
            } else {
                "All heartbeats, events and settings for this monitor will be removed. This cannot be undone."
            },
            confirmLabel = "Delete",
            destructive = true,
            onDismiss = { confirmDelete = false },
            onConfirm = {
                if (!actionBusy) {
                    actionBusy = true
                    error = ""
                    scope.launch {
                        try {
                            repository.deleteMonitor(monitor.id, true)
                            onDeleted()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: "Delete failed"
                        } finally {
                            actionBusy = false
                        }
                    }
                }
            },
        )
    }
    confirmClear?.let { what ->
        ConfirmDialog(
            title = if (what == "events") "Clear events?" else "Clear heartbeats?",
            message = if (what == "events") {
                "This clears stored event messages and removes the important flag from this monitor's heartbeats. Heartbeat history rows and uptime statistics are kept."
            } else {
                "Heartbeats and statistics for this monitor will be deleted. Uptime history will be reset."
            },
            confirmLabel = "Clear",
            destructive = true,
            onDismiss = { confirmClear = null },
            onConfirm = {
                if (!actionBusy) {
                    actionBusy = true
                    error = ""
                    scope.launch {
                        try {
                            if (what == "events") {
                                repository.clearEvents(monitor.id)
                                try {
                                    history = repository.getMonitorBeats(monitor.id, historyHours)
                                    repository.loadImportantBeats(monitor.id)
                                    historyError = ""
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    historyError = e.message ?: "Events cleared, but heartbeats could not be reloaded"
                                }
                            } else {
                                repository.clearHeartbeats(monitor.id)
                                history = emptyList()
                                chart = emptyList()
                                historyError = ""
                                chartError = ""
                            }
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

@Composable
fun BeatRow(beat: Beat) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(beat.status, 8)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    statusLabel(beat.status),
                    style = MaterialTheme.typography.labelMedium,
                    color = statusColor(beat.status),
                )
                if (beat.important) {
                    Spacer(Modifier.width(6.dp))
                    Text("important", style = MaterialTheme.typography.labelSmall, color = KumaColors.Pending)
                }
            }
            if (beat.msg.isNotBlank()) {
                Text(
                    beat.msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(beat.timeLabel(), style = MaterialTheme.typography.labelSmall)
            if (beat.ping != null) {
                Text("${beat.ping!!.toInt()} ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
