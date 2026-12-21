package org.kumadroid.app.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Report
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.kumadroid.app.data.Beat
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.KumaStatus
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.formatKumaTimestamp
import org.kumadroid.app.data.long
import org.kumadroid.app.data.num
import org.kumadroid.app.data.str

internal const val STATUS_PAGE_ALL_DOWN = 0
internal const val STATUS_PAGE_ALL_UP = 1
internal const val STATUS_PAGE_PARTIAL_DOWN = 2

internal fun overallStatusFromHeartbeats(statuses: List<Int>): Int {
    if (statuses.isEmpty()) return -1
    var overall = STATUS_PAGE_ALL_UP
    var hasUp = false
    for (status in statuses) {
        when (status) {
            KumaStatus.MAINTENANCE -> return KumaStatus.MAINTENANCE
            KumaStatus.UP -> hasUp = true
            else -> overall = STATUS_PAGE_PARTIAL_DOWN
        }
    }
    return if (hasUp) overall else STATUS_PAGE_ALL_DOWN
}

/**
 * Decodes a `data:` URL. Base64 payloads use the standard decoder; other
 * payloads are percent-decoded as UTF-8, which is how Uptime Kuma stores
 * uploaded SVG logos (for example `data:image/svg+xml;charset=utf-8,%3Csvg...`).
 */
internal fun decodeDataUrlBytes(raw: String): ByteArray? {
    if (!raw.startsWith("data:", ignoreCase = true)) return null
    val comma = raw.indexOf(',')
    if (comma < 0) return null
    val metadata = raw.substring(5, comma)
    val payload = raw.substring(comma + 1)
    val isBase64 = metadata.split(';').drop(1).any { it.trim().equals("base64", ignoreCase = true) }
    if (isBase64) {
        return runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull()
    }
    val out = ByteArrayOutputStream()
    var index = 0
    fun hexDigit(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'f' -> ch - 'a' + 10
        in 'A'..'F' -> ch - 'A' + 10
        else -> -1
    }
    while (index < payload.length) {
        if (payload[index] == '%' && index + 2 < payload.length) {
            val high = hexDigit(payload[index + 1])
            val low = hexDigit(payload[index + 2])
            if (high >= 0 && low >= 0) {
                out.write((high shl 4) or low)
                index += 3
                continue
            }
        }
        val nextEscape = payload.indexOf('%', index + 1)
        val end = if (nextEscape < 0) payload.length else nextEscape
        out.write(payload.substring(index, end).toByteArray(Charsets.UTF_8))
        index = end
    }
    return out.toByteArray()
}

internal data class CertificateExpiryStatus(val message: String, val good: Boolean)

internal fun isSvgImageBytes(icon: String, bytes: ByteArray): Boolean {
    if (icon.substringBefore('?').endsWith(".svg", ignoreCase = true) ||
        icon.startsWith("data:image/svg+xml", ignoreCase = true)
    ) {
        return true
    }
    val prefix = bytes.copyOfRange(0, minOf(bytes.size, 512)).toString(Charsets.UTF_8).trimStart()
    return prefix.startsWith("<svg", ignoreCase = true) ||
        (prefix.startsWith("<?xml", ignoreCase = true) && prefix.contains("<svg", ignoreCase = true))
}

internal fun certificateExpiryStatus(monitor: JSONObject): CertificateExpiryStatus? {
    // Uptime Kuma sends "" and validCert=false when a monitor has no
    // certificate data. Only a numeric days value means there is a badge to show.
    val days = (monitor.opt("certExpiryDaysRemaining") as? Number)?.toInt() ?: return null
    // Upstream renders the certificate badge only for a truthy remaining
    // day count; 0 hides the badge.
    if (days == 0) return null
    val valid = monitor.optBoolean("validCert", true)
    val message = when {
        !valid -> "Certificate invalid"
        days < 0 -> "Certificate expired"
        else -> "Certificate expires in $days days"
    }
    return CertificateExpiryStatus(message, valid && days > 7)
}

private val maintenanceSlotFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.US)

internal fun maintenanceScheduleLines(item: JSONObject): List<String> {
    if (item.str("strategy") == "manual") return listOf("Manual")
    val first = item.optJSONArray("timeslotList")?.optJSONObject(0) ?: return emptyList()
    val zone = runCatching { ZoneId.of(item.str("timezone")) }.getOrElse { ZoneId.of("UTC") }
    fun formatSlot(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        val dateTime = runCatching {
            ZonedDateTime.parse(value).withZoneSameInstant(zone).toLocalDateTime()
        }.recoverCatching {
            LocalDateTime.parse(value.replaceFirst(' ', 'T'))
        }.getOrNull() ?: return ""
        return dateTime.format(maintenanceSlotFormatter)
    }
    val start = formatSlot(first.str("startDate"))
    val end = formatSlot(first.str("endDate"))
    if (start.isEmpty() && end.isEmpty()) return emptyList()
    val lines = mutableListOf<String>()
    lines += when {
        start.isNotEmpty() && end.isNotEmpty() -> "$start – $end"
        start.isNotEmpty() -> "Starts $start"
        else -> "Ends $end"
    }
    val zoneParts = mutableListOf<String>()
    val offset = item.str("timezoneOffset")
    if (offset.isNotEmpty()) zoneParts += "UTC$offset"
    val timezone = item.str("timezone")
    if (timezone.isNotEmpty() && timezone != "UTC") zoneParts += timezone
    if (zoneParts.isNotEmpty()) lines += zoneParts.joinToString(" ")
    return lines
}

@Composable
fun PublicStatusPageScreen(
    repository: KumaRepository,
    slug: String,
    onBack: () -> Unit,
    onIncidents: () -> Unit,
) {
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var heartbeats by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshSeconds by remember { mutableIntStateOf(30) }
    var logoBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var logoSvgHtml by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val loadMutex = remember { Mutex() }

    suspend fun load(first: Boolean) = loadMutex.withLock {
        if (first) loading = true else refreshing = true
        try {
            val nextData = repository.fetchStatusPageData(slug)
            val nextHeartbeats = repository.fetchStatusPageHeartbeats(slug)
            data = nextData
            heartbeats = nextHeartbeats
            refreshSeconds = (nextData.optJSONObject("config")?.num("autoRefreshInterval", 300) ?: 300)
                .coerceAtLeast(5)
            error = ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Could not load status page"
        } finally {
            loading = false
            refreshing = false
        }
    }

    LaunchedEffect(slug) {
        load(true)
        while (true) {
            delay(refreshSeconds * 1_000L)
            load(false)
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("Status page", subtitle = "/$slug", onBack = onBack) {
            if (refreshing) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = KumaColors.Brand)
            } else {
                IconButton(onClick = { scope.launch { load(false) } }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh status page")
                }
            }
            IconButton(onClick = onIncidents) { Icon(Icons.Default.Report, contentDescription = "Incidents") }
        }
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = KumaColors.Brand)
            }
            return@Column
        }
        val page = data
        if (page == null) {
            EmptyState(
                icon = Icons.Default.Report,
                title = "Status page unavailable",
                message = error.ifBlank { "Check the status page slug and server connection." },
                actionLabel = "Retry",
                onAction = { scope.launch { load(true) } },
            )
            return@Column
        }
        val config = page.optJSONObject("config") ?: JSONObject()
        val icon = config.str("icon")
        LaunchedEffect(icon) {
            logoBitmap = null
            logoSvgHtml = null
            if (!icon.isBlank()) {
                try {
                    val bytes = if (icon.startsWith("data:image", ignoreCase = true)) {
                        decodeDataUrlBytes(icon)
                    } else {
                        repository.fetchImage(icon)
                    }
                    if (bytes != null) {
                        if (isSvgImageBytes(icon, bytes)) {
                            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                            logoSvgHtml = "<html><body style=\"margin:0;display:flex;align-items:center;" +
                                "justify-content:center;overflow:hidden;background:transparent\">" +
                                "<img src=\"data:image/svg+xml;base64,$encoded\" style=\"max-width:100%;max-height:100%\"/>" +
                                "</body></html>"
                        } else {
                            logoBitmap = withContext(Dispatchers.IO) {
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    logoBitmap = null
                    logoSvgHtml = null
                }
            }
        }
        val groups = page.optJSONArray("publicGroupList") ?: JSONArray()
        val incidents = page.optJSONArray("incidents") ?: JSONArray()
        val maintenance = page.optJSONArray("maintenanceList") ?: JSONArray()
        val hb = heartbeats ?: JSONObject()

        val monitorBeats = remember(hb) {
            mutableMapOf<Long, List<Beat>>()
        }
        fun beatsFor(id: Long): List<Beat> {
            monitorBeats[id]?.let { return it }
            // Uptime Kuma wraps the per-monitor arrays in heartbeatList.
            // Keep the top-level fallback for older server versions.
            val array = hb.optJSONObject("heartbeatList")?.optJSONArray(id.toString())
                ?: hb.optJSONArray(id.toString())
                ?: return emptyList()
            val list = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::Beat) }
            monitorBeats[id] = list
            return list
        }

        val allStatuses = mutableListOf<Int>()
        for (i in 0 until groups.length()) {
            val group = groups.optJSONObject(i) ?: continue
            val monitors = group.optJSONArray("monitorList") ?: continue
            for (j in 0 until monitors.length()) {
                val monitor = monitors.optJSONObject(j) ?: continue
                allStatuses += beatsFor(monitor.long("id")).lastOrNull()?.status ?: -1
            }
        }
        // Match Uptime Kuma: only monitors that already have a heartbeat take
        // part in the overall status. Missing heartbeats must not turn the page
        // green before the first check has completed.
        val knownStatuses = allStatuses.filter { it >= 0 }
        val overall = overallStatusFromHeartbeats(knownStatuses)
        val overallLabel = when (overall) {
            STATUS_PAGE_ALL_UP -> "All systems operational"
            STATUS_PAGE_PARTIAL_DOWN -> "Partially degraded service"
            STATUS_PAGE_ALL_DOWN -> "Degraded service"
            KumaStatus.MAINTENANCE -> "Under maintenance"
            else -> "No status data yet"
        }

        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 28.dp)) {
            if (error.isNotBlank()) {
                item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        InfoBanner(error, Modifier.fillMaxWidth(), KumaColors.Down)
                        OutlinedButton(
                            onClick = { scope.launch { load(true) } },
                            modifier = Modifier.padding(top = 6.dp),
                        ) { Text("Retry") }
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (logoBitmap != null) {
                            Image(
                                bitmap = logoBitmap!!,
                                contentDescription = "Status page logo",
                                modifier = Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)),
                                contentScale = ContentScale.Crop,
                            )
                        } else if (logoSvgHtml != null) {
                            SvgLogo(
                                logoSvgHtml.orEmpty(),
                                Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)),
                            )
                        } else {
                            Box(
                                Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)).background(KumaColors.Brand),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    config.str("title", "K").take(1).uppercase(),
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = Color(0xFF07240F),
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                config.str("title", "Status"),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            val desc = config.str("description")
                            if (desc.isNotBlank()) {
                                Text(
                                    desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(statusColor(overall).copy(alpha = 0.14f))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(overall, 13)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            overallLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = statusColor(overall),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "Auto-refresh ${refreshSeconds}s",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (incidents.length() > 0) {
                item {
                    SectionTitle("Active incidents")
                    for (index in 0 until incidents.length()) {
                        val incident = incidents.optJSONObject(index) ?: continue
                        IncidentCard(incident)
                    }
                }
            }

            if (maintenance.length() > 0) {
                item {
                    SectionTitle("Maintenance")
                    for (index in 0 until maintenance.length()) {
                        val item = maintenance.optJSONObject(index) ?: continue
                        MaintenanceNotice(item)
                    }
                }
            }

            if (groups.length() == 0) {
                item {
                    EmptyState(
                        icon = Icons.Default.Build,
                        title = "No monitors on this page",
                        message = "The owner has not added any monitor groups yet.",
                    )
                }
            }

            for (gIndex in 0 until groups.length()) {
                val group = groups.optJSONObject(gIndex) ?: continue
                item(key = "public-group-${group.optLong("id", gIndex.toLong())}") {
                    KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text(
                            group.str("name", "Services"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val monitorArray = group.optJSONArray("monitorList") ?: JSONArray()
                        for (mIndex in 0 until monitorArray.length()) {
                            val monitor = monitorArray.optJSONObject(mIndex) ?: continue
                            val id = monitor.long("id")
                            val beats = beatsFor(id)
                            val status = beats.lastOrNull()?.status ?: -1
                            val uptimeValue = hb.optJSONObject("uptimeList")?.opt("${id}_24")
                            val uptime = when (uptimeValue) {
                                is Number -> uptimeValue.toDouble() * 100.0
                                is String -> uptimeValue.toDoubleOrNull()?.times(100.0)
                                else -> null
                            }
                            Column(Modifier.padding(vertical = 5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    StatusDot(status, 10)
                                    Spacer(Modifier.width(9.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            monitor.str("name", "Monitor #$id"),
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (monitor.bool("sendUrl") && monitor.str("url").isNotBlank()) {
                                            Text(
                                                monitor.str("url"),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (config.bool("showTags")) {
                                            val tags = monitor.optJSONArray("tags")
                                            if (tags != null && tags.length() > 0) {
                                                Spacer(Modifier.height(4.dp))
                                                Row(
                                                    Modifier.horizontalScroll(rememberScrollState()),
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    for (t in 0 until tags.length()) {
                                                        val tag = tags.optJSONObject(t) ?: continue
                                                        val value = tag.str("value")
                                                        val name = tag.str("name", "tag")
                                                        TagPill(
                                                            if (value.isNotBlank()) "$name: $value" else name,
                                                            tag.str("color", "#4b5563"),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        if (config.bool("showCertificateExpiry")) {
                                            val cert = certificateExpiryStatus(monitor)
                                            if (cert != null) {
                                                Spacer(Modifier.height(3.dp))
                                                Text(
                                                    cert.message,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (cert.good) KumaColors.Up else KumaColors.Down,
                                                )
                                            }
                                        }
                                    }
                                    val onlyLastHeartbeat = config.bool("showOnlyLastHeartbeat")
                                    if (onlyLastHeartbeat) {
                                        StatusPill(status)
                                    } else {
                                        Text(
                                            if (uptime != null && uptime >= 0) formatPercent(uptime) else "—",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if ((uptime ?: -1.0) >= 99.0) KumaColors.Up else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (beats.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    val onlyLast = config.bool("showOnlyLastHeartbeat")
                                    HeartbeatBars(beats, count = if (onlyLast) 1 else 36, height = if (onlyLast) 14 else 20)
                                }
                            }
                        }
                    }
                }
            }

            item {
                Column(
                    Modifier.fillMaxWidth().padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (config.bool("showPoweredBy", true)) {
                        Text(
                            "Powered by Uptime Kuma",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val footer = config.str("footerText")
                    if (footer.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            footer,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IncidentCard(incident: JSONObject) {
    val style = incident.str("style", "warning")
    val color = incidentColor(style)
    KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(
                incident.str("title"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (incident.bool("pin")) {
                Text("PINNED", style = MaterialTheme.typography.labelSmall, color = KumaColors.Brand)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            incident.str("content"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val created = incident.str("createdDate")
        if (created.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(formatKumaTimestamp(created), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun SvgLogo(svgHtml: String, modifier: Modifier) {
    var webViewHolder by remember { mutableStateOf<android.webkit.WebView?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            webViewHolder?.let { webView ->
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.removeAllViews()
                webView.destroy()
            }
            webViewHolder = null
        }
    }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { context ->
            android.webkit.WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                tag = svgHtml
                loadDataWithBaseURL(null, svgHtml, "text/html", "utf-8", null)
                webViewHolder = this
            }
        },
        update = { webView ->
            if (webView.tag != svgHtml) {
                webView.tag = svgHtml
                webView.loadDataWithBaseURL(null, svgHtml, "text/html", "utf-8", null)
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun MaintenanceNotice(item: JSONObject) {
    KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Build, contentDescription = null, tint = KumaColors.Maintenance, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                item.str("title", "Scheduled maintenance"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                item.str("status").replace("-", " "),
                style = MaterialTheme.typography.labelSmall,
                color = if (item.str("status") == "under-maintenance") KumaColors.Maintenance else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val description = item.str("description")
        if (description.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val scheduleLines = maintenanceScheduleLines(item)
        if (scheduleLines.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            scheduleLines.forEach { line ->
                Text(line, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
