package org.kumadroid.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.kumadroid.app.data.Beat
import org.kumadroid.app.data.KumaRepository

internal fun monitorEventIdentity(beat: Beat): String =
    "${beat.monitorId}|${beat.time}|${beat.status}|${beat.msg}|${beat.ping}|" +
        "${beat.important}|${beat.retries}|${beat.duration}|${beat.response}|${beat.downCount}"

internal fun importantEventsRequestOffset(
    fetched: List<Beat>,
    live: List<Beat>,
    reset: Boolean,
): Int {
    if (reset) return 0
    if (fetched.isEmpty()) return 0
    val fetchedKeys = fetched.mapTo(mutableSetOf(), ::monitorEventIdentity)
    val oldestFetched = fetched.minOf { it.timeMillis }
    val insertedAbove = live.asSequence()
        .filter { it.timeMillis > oldestFetched }
        .filter { monitorEventIdentity(it) !in fetchedKeys }
        .map(::monitorEventIdentity)
        .distinct()
        .count()
    return fetched.size + insertedAbove
}

internal fun mergeImportantEventsPage(
    fetched: List<Beat>,
    page: List<Beat>,
    reset: Boolean,
): List<Beat> = (if (reset) page else fetched + page).distinctBy(::monitorEventIdentity)

internal fun mergeMonitorEventsForDisplay(
    history: List<Beat>,
    live: List<Beat>,
    important: Boolean,
    periodHours: Int,
    nowMillis: Long = System.currentTimeMillis(),
): List<Beat> {
    val source = if (important) {
        history + live
    } else {
        mergeMonitorBeatsForPeriod(history, live, periodHours, nowMillis)
    }
    return source
        .distinctBy(::monitorEventIdentity)
        .sortedByDescending { it.timeMillis }
}

@Composable
fun MonitorEventsScreen(
    repository: KumaRepository,
    monitorId: Long,
    important: Boolean,
    onBack: () -> Unit,
) {
    val monitors by repository.monitors.collectAsStateWithLifecycle()
    val liveHeartbeats by repository.heartbeats.collectAsStateWithLifecycle()
    val liveImportant by repository.importantBeats.collectAsStateWithLifecycle()
    val monitor = monitors.firstOrNull { it.id == monitorId }
    val scope = rememberCoroutineScope()
    var beats by remember { mutableStateOf<List<Beat>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var period by rememberSaveable { mutableIntStateOf(24) }
    var hasMore by remember { mutableStateOf(false) }
    val loadMutex = remember { Mutex() }
    var requestGeneration by remember { mutableIntStateOf(0) }
    val displayedBeats = remember(beats, liveHeartbeats, liveImportant, important, monitorId, period) {
        val live = if (important) liveImportant[monitorId].orEmpty() else liveHeartbeats[monitorId].orEmpty()
        mergeMonitorEventsForDisplay(beats, live, important, period)
    }

    suspend fun load(reset: Boolean, token: Int) {
        loadMutex.withLock {
            if (token != requestGeneration) return@withLock
            loading = true
            if (reset) {
                beats = emptyList()
                hasMore = false
            }
            try {
                if (important) {
                    // The server API is offset-based and sorts newest first.
                    // Snapshot both the fetched rows and live events while
                    // serialized, so concurrent pagination and live inserts
                    // use the same consistent view of the list.
                    val fetched = if (reset) emptyList() else beats.toList()
                    val liveSnapshot = repository.importantBeats.value[monitorId].orEmpty().toList()
                    val requestOffset = importantEventsRequestOffset(fetched, liveSnapshot, reset)
                    val next = repository.getImportantBeats(monitorId, requestOffset, 101)
                    if (token != requestGeneration) return@withLock
                    val page = next.take(100)
                    beats = mergeImportantEventsPage(fetched, page, reset)
                    hasMore = next.size > 100 && page.isNotEmpty()
                } else {
                    val loaded = repository.getMonitorBeats(monitorId, period)
                    if (token != requestGeneration) return@withLock
                    beats = loaded
                    hasMore = false
                }
                error = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == requestGeneration) {
                    error = e.message ?: "Could not load heartbeats"
                    if (reset) {
                        beats = emptyList()
                        hasMore = false
                    }
                }
            } finally {
                if (token == requestGeneration) loading = false
            }
        }
    }

    LaunchedEffect(monitorId, important, period) {
        val token = ++requestGeneration
        loading = true
        beats = emptyList()
        hasMore = false
        error = ""
        load(true, token)
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 30.dp),
    ) {
        item {
            TopBar(
                if (important) "Important events" else "Heartbeats",
                subtitle = monitor?.name ?: "Monitor #$monitorId",
                onBack = onBack,
            )
        }
        if (!important) {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(1 to "1h", 24 to "24h", 168 to "7d", 720 to "30d", 8760 to "1y").forEach { (hours, label) ->
                        ChipButton(label, period == hours) { period = hours }
                    }
                }
            }
        }
        if (loading && beats.isNotEmpty()) {
            item {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    color = KumaColors.Brand,
                )
            }
        }
        if (error.isNotBlank()) {
            item { InfoBanner(error, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down) }
        }
        if (loading && displayedBeats.isEmpty()) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
                    Text(
                        if (important) "Loading important events…" else "Loading heartbeats…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (error.isNotBlank() && displayedBeats.isEmpty() && !loading) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (!loading) {
                                loading = true
                                val token = ++requestGeneration
                                scope.launch { load(true, token) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Retry") }
                }
            }
        }
        if (displayedBeats.isEmpty() && !loading && error.isBlank()) {
            item {
                EmptyState(
                    icon = if (important) Icons.Default.EventAvailable else Icons.Default.History,
                    title = if (important) "No important events" else "No heartbeats",
                    message = if (important) {
                        "Downtime and recovery events will appear here."
                    } else {
                        "No checks were recorded in this time range."
                    },
                )
            }
        }
        itemsIndexed(
            displayedBeats,
            key = { index, beat -> "${beat.time}|${beat.status}|${beat.msg}|$index" },
        ) { _, beat ->
            KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                BeatRow(beat)
                if (beat.response.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        beat.response.take(600),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (beat.duration > 0) {
                    Text(
                        "Duration ${beat.duration}s · retries ${beat.retries}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (important && hasMore) {
            item {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Button(
                        onClick = {
                            if (!loading) {
                                loading = true
                                val token = requestGeneration
                                scope.launch { load(false, token) }
                            }
                        },
                        enabled = !loading,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (loading) "Loading…" else "Load more") }
                }
            }
        }
    }
}
