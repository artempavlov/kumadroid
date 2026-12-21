package org.kumadroid.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.str
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
private val dateTimeSecondsFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
private val dateTimeOffsetFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mmXXX")
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

private val maintenanceStrategies = listOf(
    "manual" to "Manual",
    "single" to "Single window",
    "cron" to "Cron expression",
    "recurring-interval" to "Recurring · interval",
    "recurring-weekday" to "Recurring · day of week",
    "recurring-day-of-month" to "Recurring · day of month",
)

private fun defaultMaintenance(): JSONObject {
    val now = OffsetDateTime.now().withSecond(0).withNano(0)
    val later = now.plusHours(1)
    return JSONObject()
        .put("title", "")
        .put("description", "")
        .put("strategy", "single")
        .put("active", true)
        .put("cron", "30 3 * * *")
        .put("durationMinutes", 60)
        .put("intervalDay", 1)
        .put("dateRange", JSONArray().put(now.format(dateTimeOffsetFormat)).put(later.format(dateTimeOffsetFormat)))
        .put(
            "timeRange",
            JSONArray()
                .put(JSONObject().put("hours", 2).put("minutes", 0))
                .put(JSONObject().put("hours", 3).put("minutes", 0)),
        )
        .put("weekdays", JSONArray())
        .put("daysOfMonth", JSONArray())
        .put("timezoneOption", "SAME_AS_SERVER")
}

/** Keeps every second/fraction/offset the server stored; only normalizes the separator. */
internal fun normalizeDate(value: String?): String {
    if (value.isNullOrBlank() || value == "null") return ""
    return value.trim().replace(' ', 'T')
}

private fun arrayString(array: JSONArray?, index: Int): String? {
    val value = array?.opt(index) ?: return null
    if (value == JSONObject.NULL) return null
    return value as? String ?: value.toString()
}

/** Strict HH:mm parser. Invalid/empty values are rejected instead of defaulting to 02:00. */
internal fun parseTime(value: String?): JSONObject? {
    val text = value?.trim().orEmpty()
    if (text.isEmpty()) return null
    val parts = text.split(":")
    if (parts.size != 2) return null
    val hours = parts[0].toIntOrNull() ?: return null
    val minutes = parts[1].toIntOrNull() ?: return null
    if (hours !in 0..23 || minutes !in 0..59 || parts[0].length !in 1..2 || parts[1].length != 2) return null
    return JSONObject().put("hours", hours).put("minutes", minutes)
}

private val fractionDigitsPattern = Regex("T\\d{2}:\\d{2}:\\d{2}\\.(\\d{1,9})")

internal fun hasSeconds(value: String): Boolean =
    Regex("T\\d{2}:\\d{2}:\\d{2}(?:[.,]\\d+)?").containsMatchIn(normalizeDate(value))

private fun parseLiteralDateTime(value: String): LocalDateTime? {
    val normalized = normalizeDate(value)
    if (normalized.isEmpty()) return null
    return runCatching { LocalDateTime.parse(normalized, DateTimeFormatter.ISO_LOCAL_DATE_TIME) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(normalized).toLocalDateTime() }.getOrNull()
        ?: runCatching { Instant.parse(normalized).atOffset(ZoneOffset.UTC).toLocalDateTime() }.getOrNull()
}

private fun offsetSuffix(value: String): String {
    val normalized = normalizeDate(value)
    if (normalized.isEmpty()) return ""
    val offset = runCatching { OffsetDateTime.parse(normalized).offset }.getOrNull()
        ?: return ""
    return offset.id
}

/** Replaces the date/time fields while keeping the original precision and offset. */
internal fun formatLikeTemplate(template: String, local: LocalDateTime): String {
    val normalized = normalizeDate(template)
    val keepSeconds = hasSeconds(normalized)
    val parsedTemplate = parseLiteralDateTime(normalized)
    val fractionalDigits = fractionDigitsPattern.find(normalized)?.groupValues?.get(1)
    val base = when {
        fractionalDigits != null -> {
            val nanos = parsedTemplate?.nano ?: 0
            local.withSecond(parsedTemplate?.second ?: local.second).withNano(nanos)
        }
        keepSeconds -> local.withSecond(parsedTemplate?.second ?: local.second).withNano(0)
        else -> local.withSecond(0).withNano(0)
    }
    val formatter = when {
        fractionalDigits != null -> DateTimeFormatter.ofPattern(
            "yyyy-MM-dd'T'HH:mm:ss." + "S".repeat(fractionalDigits.length),
        )
        keepSeconds -> dateTimeSecondsFormat
        else -> dateTimeFormat
    }
    return base.format(formatter) + offsetSuffix(normalized)
}

internal fun parseTimeValue(value: String?): LocalTime? {
    val parsed = parseTime(value) ?: return null
    return LocalTime.of(parsed.optInt("hours"), parsed.optInt("minutes"))
}

/** Formats a wall-clock value with an explicit offset for the given zone at that instant. */
internal fun formatWithZoneOffset(local: LocalDateTime, zone: ZoneId): String =
    local.withSecond(0).withNano(0).atZone(zone).format(dateTimeOffsetFormat)

internal fun parseMaintenanceDate(raw: String, zone: ZoneId?): Pair<OffsetDateTime?, String?> {
    val value = normalizeDate(raw)
    if (value.isEmpty()) return null to null
    val explicit = runCatching { OffsetDateTime.parse(value) }.getOrNull()
        ?: runCatching { Instant.parse(value).atOffset(ZoneOffset.UTC) }.getOrNull()
    if (explicit != null) return explicit to null
    val local = runCatching { LocalDateTime.parse(value, DateTimeFormatter.ISO_LOCAL_DATE_TIME) }.getOrNull()
        ?: return null to "Use an ISO date such as 2026-11-19T09:00, with seconds/offset if needed"
    if (zone == null) {
        return null to "Server timezone is not available for a date without an offset. Add an explicit offset such as +03:00."
    }
    return local.atZone(zone).toOffsetDateTime() to null
}

internal fun isValidMaintenanceTimezone(value: String): Boolean {
    val trimmed = value.trim()
    if (trimmed == "UTC") return true
    if (trimmed.isEmpty() || trimmed == "SAME_AS_SERVER") return false
    if (trimmed !in ZoneId.getAvailableZoneIds()) return false
    return runCatching { ZoneId.of(trimmed) }.isSuccess
}

internal fun maintenanceZoneOrNull(value: String?): ZoneId? {
    val trimmed = value?.trim().orEmpty()
    if (!isValidMaintenanceTimezone(trimmed)) return null
    return runCatching { ZoneId.of(trimmed) }.getOrNull()
}

internal data class MaintenanceFormValues(
    val title: String,
    val description: String,
    val strategy: String,
    val active: Boolean,
    val cron: String,
    val duration: String,
    val intervalDay: String,
    val timezone: String,
    val dateStart: String,
    val dateEnd: String,
    val timeStart: String,
    val timeEnd: String,
    val weekdays: Set<Int>,
    val daysOfMonth: Set<String>,
)

internal fun validateMaintenanceForm(
    values: MaintenanceFormValues,
    serverTimezone: String?,
    hasScope: Boolean,
): String? {
    if (values.title.isBlank()) return "Title is required"
    if (!hasScope) return "Select at least one monitor or status page"
    val timezoneValue = values.timezone.trim().ifBlank { "SAME_AS_SERVER" }
    val effectiveZone: ZoneId? = if (timezoneValue == "SAME_AS_SERVER") {
        maintenanceZoneOrNull(serverTimezone)
    } else {
        maintenanceZoneOrNull(timezoneValue)
    }
    if (timezoneValue != "SAME_AS_SERVER" && effectiveZone == null) {
        return "Use a valid IANA timezone, UTC, or SAME_AS_SERVER"
    }
    val startParsed = parseMaintenanceDate(values.dateStart, effectiveZone)
    val endParsed = parseMaintenanceDate(values.dateEnd, effectiveZone)
    val start = startParsed.first
    val end = endParsed.first
    if (values.dateStart.isNotBlank() && start == null) {
        return "Start date: ${startParsed.second ?: "Use an ISO date such as 2026-11-19T09:00"}"
    }
    if (values.dateEnd.isNotBlank() && end == null) {
        return "End date: ${endParsed.second ?: "Use an ISO date such as 2026-11-19T10:00"}"
    }
    if (values.strategy == "single" && (start == null || end == null)) {
        return "Start and end are required for a single maintenance window"
    }
    if (start != null && end != null && !end.isAfter(start)) {
        return "End must be after start"
    }
    val startTime = parseTimeValue(values.timeStart)
    val endTime = parseTimeValue(values.timeEnd)
    if ((values.timeStart.isNotBlank() && startTime == null) || (values.timeEnd.isNotBlank() && endTime == null)) {
        return "Use HH:mm for the daily time window"
    }
    if (values.timeStart.isBlank() != values.timeEnd.isBlank()) {
        return "Enter both start and end daily times, or leave both empty"
    }
    if (values.strategy.startsWith("recurring-") && startTime != null && endTime != null && startTime == endTime) {
        return "Start and end daily times must be different"
    }
    when (values.strategy) {
        "cron" -> {
            val fields = values.cron.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.size
            if (fields != 5 && fields != 6) {
                return "Cron expression must have five fields (or six with seconds)"
            }
            if ((values.duration.trim().toIntOrNull() ?: 0) <= 0) {
                return "Duration must be greater than zero"
            }
        }
        "recurring-interval" -> {
            if ((values.intervalDay.trim().toIntOrNull() ?: 0) <= 0) {
                return "Interval must be greater than zero"
            }
        }
        "recurring-weekday" -> {
            if (values.weekdays.isEmpty()) {
                return "Select at least one day of the week"
            }
        }
        "recurring-day-of-month" -> {
            if (values.daysOfMonth.isEmpty()) {
                return "Select at least one day of the month"
            }
            val invalidDays = values.daysOfMonth.filter { token ->
                token.toIntOrNull()?.let { it !in 1..31 } ?: (token !in setOf("lastDay1", "lastDay2", "lastDay3", "lastDay4"))
            }
            if (invalidDays.isNotEmpty()) {
                return "Invalid day of month: ${invalidDays.sorted().joinToString(", ")}"
            }
        }
    }
    if (values.strategy.startsWith("recurring-") && (startTime == null || endTime == null)) {
        return "Use HH:mm for the daily time window"
    }
    return null
}

internal fun buildMaintenancePayload(
    draft: JSONObject,
    values: MaintenanceFormValues,
    includeId: Boolean,
): JSONObject {
    val obj = JSONObject(draft.toString())
    if (!includeId) obj.remove("id")
    obj.put("title", values.title.trim())
    obj.put("description", values.description)
    obj.put("strategy", values.strategy)
    obj.put("active", values.active)
    obj.put("timezoneOption", values.timezone.trim().ifBlank { "SAME_AS_SERVER" })
    obj.put("cron", values.cron.trim())
    val durationValue = values.duration.trim().toIntOrNull()?.takeIf { it > 0 }
    if (durationValue != null) obj.put("durationMinutes", durationValue) else obj.remove("durationMinutes")
    val intervalValue = values.intervalDay.trim().toIntOrNull()?.takeIf { it > 0 }
    if (intervalValue != null) obj.put("intervalDay", intervalValue) else obj.remove("intervalDay")
    obj.put(
        "dateRange",
        JSONArray().put(values.dateStart.ifBlank { JSONObject.NULL }).put(values.dateEnd.ifBlank { JSONObject.NULL }),
    )
    val parsedTimeStart = parseTime(values.timeStart)
    val parsedTimeEnd = parseTime(values.timeEnd)
    if (parsedTimeStart != null && parsedTimeEnd != null) {
        obj.put("timeRange", JSONArray().put(parsedTimeStart).put(parsedTimeEnd))
    } else {
        obj.remove("timeRange")
    }
    obj.put("weekdays", JSONArray().apply { values.weekdays.sorted().forEach { put(it) } })
    obj.put(
        "daysOfMonth",
        JSONArray().apply {
            val numericDays = values.daysOfMonth.mapNotNull { it.toIntOrNull() }.sorted()
            val symbolicDays = values.daysOfMonth.filter { it.toIntOrNull() == null }.sorted()
            numericDays.forEach { put(it) }
            symbolicDays.forEach { put(it) }
        },
    )
    return obj
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun MaintenanceEditScreen(
    repository: KumaRepository,
    maintenanceId: Long?,
    cloneFromId: Long? = null,
    onBack: () -> Unit,
) {
    val monitors by repository.monitors.collectAsStateWithLifecycle()
    val statusPages by repository.statusPages.collectAsStateWithLifecycle()
    val serverInfo by repository.serverInfo.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable(stateSaver = NullableJsonObjectSaver) { mutableStateOf<JSONObject?>(null) }
    var savedId by rememberSaveable { mutableStateOf(maintenanceId?.takeIf { it > 0 }) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var rollingBack by remember { mutableStateOf(false) }
    var partialSave by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var strategy by rememberSaveable { mutableStateOf("single") }
    var active by rememberSaveable { mutableStateOf(true) }
    var cron by rememberSaveable { mutableStateOf("30 3 * * *") }
    var duration by rememberSaveable { mutableStateOf("60") }
    var intervalDay by rememberSaveable { mutableStateOf("1") }
    var timezone by rememberSaveable { mutableStateOf("SAME_AS_SERVER") }
    var dateStart by rememberSaveable { mutableStateOf("") }
    var dateEnd by rememberSaveable { mutableStateOf("") }
    var timeStart by rememberSaveable { mutableStateOf("02:00") }
    var timeEnd by rememberSaveable { mutableStateOf("03:00") }
    var weekdays by rememberSaveable(stateSaver = IntSetSaver) { mutableStateOf<Set<Int>>(emptySet()) }
    var daysOfMonth by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf<Set<String>>(emptySet()) }
    var selectedMonitors by rememberSaveable(stateSaver = LongSetSaver) { mutableStateOf<Set<Long>>(emptySet()) }
    var selectedPages by rememberSaveable(stateSaver = LongSetSaver) { mutableStateOf<Set<Long>>(emptySet()) }
    var allPages by rememberSaveable { mutableStateOf(false) }
    var showMonitorPicker by rememberSaveable { mutableStateOf(false) }
    var showPagePicker by rememberSaveable { mutableStateOf(false) }
    var dateTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var timeTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var initialSnapshot by rememberSaveable { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var showDiscard by remember { mutableStateOf(false) }
    var showPartialExit by remember { mutableStateOf(false) }

    fun stateKey(): String = listOf(
        title,
        description,
        strategy,
        active.toString(),
        cron,
        duration,
        intervalDay,
        timezone,
        dateStart,
        dateEnd,
        timeStart,
        timeEnd,
        weekdays.sorted().joinToString(","),
        daysOfMonth.sorted().joinToString(","),
        selectedMonitors.sorted().joinToString(","),
        selectedPages.sorted().joinToString(","),
        allPages.toString(),
    ).joinToString("|")

    val dirty = initialSnapshot != null && stateKey() != initialSnapshot
    val timezoneText = timezone.trim().ifBlank { "SAME_AS_SERVER" }
    val pickerZone: ZoneId = run {
        val configured = if (timezoneText == "SAME_AS_SERVER") serverInfo?.timezone else timezoneText
        maintenanceZoneOrNull(configured) ?: ZoneId.systemDefault()
    }
    val unsupportedDays = daysOfMonth.filter { token ->
        token.toIntOrNull()?.let { it !in 1..31 } ?: (token !in setOf("lastDay1", "lastDay2", "lastDay3", "lastDay4"))
    }
    val legacyDays = daysOfMonth.filter { it.startsWith("lastDay") && it != "lastDay1" }

    fun attemptBack() {
        if (saving || rollingBack) return
        when {
            partialSave -> showPartialExit = true
            dirty -> showDiscard = true
            else -> onBack()
        }
    }

    BackHandler(enabled = saving || rollingBack || partialSave || dirty) {
        if (!saving && !rollingBack) {
            when {
                partialSave -> showPartialExit = true
                dirty -> showDiscard = true
                else -> onBack()
            }
        }
    }

    LaunchedEffect(maintenanceId, cloneFromId, reloadKey) {
        if (initialSnapshot != null) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        try {
            val sourceId = if (maintenanceId != null && maintenanceId > 0) maintenanceId else cloneFromId
            val isClone = maintenanceId == null || maintenanceId <= 0
            val obj = if (sourceId != null && sourceId > 0) {
                val loaded = repository.getMaintenance(sourceId)
                if (loaded == null) {
                    draft = null
                    initialSnapshot = null
                    error = "This maintenance window no longer exists."
                    return@LaunchedEffect
                }
                loaded.let {
                    if (isClone) {
                        it.put("id", JSONObject.NULL)
                        it.put("title", "Clone of ${it.optString("title")}")
                    }
                    it
                }
            } else {
                defaultMaintenance()
            }
            // Load the complete scope before publishing a draft. If either
            // request fails, the form must not become saveable with an empty
            // selection set, because saving would wipe the real assignments.
            val loadedMonitors = if (sourceId != null && sourceId > 0) {
                repository.getMaintenanceMonitorIds(sourceId).toSet()
            } else {
                emptySet()
            }
            val loadedPages = if (sourceId != null && sourceId > 0) {
                repository.getMaintenanceStatusPageIds(sourceId).toSet()
            } else {
                emptySet()
            }
            draft = obj
            title = obj.str("title")
            description = obj.str("description")
            strategy = obj.str("strategy", "single")
            active = obj.bool("active", true)
            cron = obj.str("cron", "30 3 * * *")
            duration = obj.opt("durationMinutes")?.takeUnless { it == JSONObject.NULL }?.toString()?.trim()?.ifBlank { "60" } ?: "60"
            intervalDay = obj.opt("intervalDay")?.takeUnless { it == JSONObject.NULL }?.toString()?.trim()?.ifBlank { "1" } ?: "1"
            timezone = obj.str("timezoneOption", "SAME_AS_SERVER")
            val dates = obj.optJSONArray("dateRange")
            dateStart = normalizeDate(arrayString(dates, 0))
            dateEnd = normalizeDate(arrayString(dates, 1))
            val times = obj.optJSONArray("timeRange")
            timeStart = timeLabel(times?.optJSONObject(0))
            timeEnd = timeLabel(times?.optJSONObject(1))
            val wd = obj.optJSONArray("weekdays") ?: JSONArray()
            weekdays = (0 until wd.length()).mapNotNull { i ->
                when (val v = wd.opt(i)) {
                    null, JSONObject.NULL -> null
                    is Number -> v.toInt().takeIf { it in 0..6 }
                    is String -> v.trim().toIntOrNull()?.takeIf { it in 0..6 }
                    else -> null
                }
            }.toSet()
            val dm = obj.optJSONArray("daysOfMonth") ?: JSONArray()
            daysOfMonth = (0 until dm.length()).mapNotNull { i ->
                when (val v = dm.opt(i)) {
                    null, JSONObject.NULL -> null
                    is Number -> v.toLong().toString()
                    is String -> v.trim().takeIf { it.isNotBlank() && it != "null" }
                    else -> v.toString().trim().takeIf { it.isNotBlank() && it != "null" }
                }
            }.toSet()
            selectedMonitors = loadedMonitors
            selectedPages = loadedPages
            allPages = statusPages.isNotEmpty() && statusPages.all { it.id in loadedPages }
            error = ""
            initialSnapshot = stateKey()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            draft = null
            initialSnapshot = null
            error = e.message ?: "Could not load maintenance"
        } finally {
            loading = false
        }
    }

    fun formValues() = MaintenanceFormValues(
        title = title,
        description = description,
        strategy = strategy,
        active = active,
        cron = cron,
        duration = duration,
        intervalDay = intervalDay,
        timezone = timezone,
        dateStart = dateStart,
        dateEnd = dateEnd,
        timeStart = timeStart,
        timeEnd = timeEnd,
        weekdays = weekdays,
        daysOfMonth = daysOfMonth,
    )

    fun build(): JSONObject = buildMaintenancePayload(
        draft ?: defaultMaintenance(),
        formValues(),
        includeId = maintenanceId != null && maintenanceId > 0,
    )

    fun save() {
        if (saving || rollingBack) return
        val values = formValues()
        val hasScope = selectedMonitors.isNotEmpty() ||
            (if (allPages) statusPages.isNotEmpty() else selectedPages.isNotEmpty())
        val validationError = validateMaintenanceForm(values, serverInfo?.timezone, hasScope)
        if (validationError != null) {
            error = validationError
            return
        }
        val payload = build()
        val monitorIdsSnapshot = selectedMonitors.toList()
        val pageIdsSnapshot = if (allPages) statusPages.map { it.id } else selectedPages.toList()
        saving = true
        error = ""
        scope.launch {
            try {
                // Reuse the ID returned by a successful add. If assigning
                // monitors or pages fails, retrying must update that draft
                // instead of creating a second maintenance window.
                val existingId = maintenanceId?.takeIf { it > 0 } ?: savedId
                val id = if (existingId != null) {
                    repository.editMaintenance(JSONObject(payload.toString()).put("id", existingId))
                    existingId
                } else {
                    repository.addMaintenance(JSONObject(payload.toString())).also { savedId = it }
                }
                // From here on the server already contains the window even if
                // a later scope assignment fails. Never treat this state as a
                // harmless unsaved draft.
                partialSave = true
                repository.setMaintenanceMonitors(id, monitorIdsSnapshot)
                repository.setMaintenanceStatusPages(id, pageIdsSnapshot)
                partialSave = false
                onBack()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not save maintenance"
            } finally {
                saving = false
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 36.dp)) {
        item {
            TopBar(
                if (maintenanceId == null || maintenanceId <= 0) {
                    if (cloneFromId != null && cloneFromId > 0) "Clone maintenance" else "New maintenance"
                } else "Edit maintenance",
                onBack = { attemptBack() },
                actions = {
                    TextButton(onClick = { save() }, enabled = !saving && !rollingBack && !loading && draft != null) {
                        Text(if (saving) "Saving…" else "Save")
                    }
                },
            )
        }
        if (loading) {
            item { Text("Loading…", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else if (draft == null) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    InfoBanner(error.ifBlank { "Could not load maintenance." }, tone = KumaColors.Down)
                    Text("The maintenance window is not available. Go back and try again.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { reloadKey++ }) { Text("Retry") }
                }
            }
        } else {
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (error.isNotBlank()) InfoBanner(error, tone = KumaColors.Down)
                    FormSection("Details") {
                        Field("Title", title, { title = it })
                        Field("Description", description, { description = it }, singleLine = false)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Active", Modifier.weight(1f))
                            androidx.compose.material3.Switch(checked = active, onCheckedChange = { active = it })
                        }
                    }
                    FormSection("Schedule") {
                        PickerField("Strategy", strategy, maintenanceStrategies, { strategy = it })
                        if (strategy == "cron") {
                            Field("Cron expression", cron, { cron = it }, supporting = "Example: 30 3 * * * (every day at 03:30)")
                            Field("Duration (minutes)", duration, { duration = it.filter(Char::isDigit) }, keyboardType = KeyboardType.Number)
                        }
                        if (strategy == "recurring-interval") {
                            Field("Every N days", intervalDay, { intervalDay = it.filter(Char::isDigit) }, keyboardType = KeyboardType.Number)
                        }
                        if (strategy == "recurring-weekday") {
                            Text("Days of week", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat", 0 to "Sun").forEach { (value, label) ->
                                    ChipButton(label, value in weekdays) {
                                        weekdays = if (value in weekdays) weekdays - value else weekdays + value
                                    }
                                }
                            }
                        }
                        if (strategy == "recurring-day-of-month") {
                            Text("Days of month", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                (1..31).forEach { value ->
                                    val key = value.toString()
                                    ChipButton(key, key in daysOfMonth) {
                                        daysOfMonth = if (key in daysOfMonth) daysOfMonth - key else daysOfMonth + key
                                    }
                                }
                                ChipButton("Last", "lastDay1" in daysOfMonth) {
                                    daysOfMonth = if ("lastDay1" in daysOfMonth) daysOfMonth - "lastDay1" else daysOfMonth + "lastDay1"
                                }
                                legacyDays.sorted().forEach { token ->
                                    ChipButton(token, true) { daysOfMonth = daysOfMonth - token }
                                }
                                unsupportedDays.sorted().forEach { token ->
                                    ChipButton(token, true) { daysOfMonth = daysOfMonth - token }
                                }
                            }
                            if (legacyDays.isNotEmpty()) {
                                InfoBanner(
                                    "This window keeps legacy values (${legacyDays.sorted().joinToString(", ")}) unchanged. Uptime Kuma 2.5.5 only schedules lastDay1; remove the legacy values to choose the supported last-week day.",
                                    tone = KumaColors.Pending,
                                )
                            }
                            if (unsupportedDays.isNotEmpty()) {
                                InfoBanner(
                                    "Unrecognized days must be removed before saving: ${unsupportedDays.sorted().joinToString(", ")}",
                                    tone = KumaColors.Down,
                                )
                            }
                        }
                        if (strategy == "recurring-interval" || strategy == "recurring-weekday" || strategy == "recurring-day-of-month") {
                            Text("Daily time window", style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Field(
                                    "From (HH:mm)", timeStart, { timeStart = it }, Modifier.weight(1f),
                                    trailing = {
                                        IconButton(onClick = { timeTarget = "start" }) {
                                            Icon(Icons.Default.Schedule, contentDescription = "Pick start time")
                                        }
                                    },
                                )
                                Field(
                                    "To (HH:mm)", timeEnd, { timeEnd = it }, Modifier.weight(1f),
                                    trailing = {
                                        IconButton(onClick = { timeTarget = "end" }) {
                                            Icon(Icons.Default.Schedule, contentDescription = "Pick end time")
                                        }
                                    },
                                )
                            }
                            Text(
                                "Daily times use the maintenance timezone. Naive effective dates use the same timezone; append an offset to store an exact instant.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (strategy != "manual") {
                            Text("Effective date range", style = MaterialTheme.typography.labelMedium)
                            Field(
                                "Start", dateStart, { dateStart = it }, placeholder = "2026-11-19T09:00+03:00",
                                trailing = {
                                    Row {
                                        IconButton(onClick = { dateTarget = "start" }) {
                                            Icon(Icons.Default.DateRange, contentDescription = "Pick start date")
                                        }
                                        IconButton(onClick = { timeTarget = "dateStart" }) {
                                            Icon(Icons.Default.Schedule, contentDescription = "Pick start time")
                                        }
                                    }
                                },
                            )
                            Field(
                                "End", dateEnd, { dateEnd = it }, placeholder = "2026-11-19T10:00+03:00",
                                trailing = {
                                    Row {
                                        IconButton(onClick = { dateTarget = "end" }) {
                                            Icon(Icons.Default.DateRange, contentDescription = "Pick end date")
                                        }
                                        IconButton(onClick = { timeTarget = "dateEnd" }) {
                                            Icon(Icons.Default.Schedule, contentDescription = "Pick end time")
                                        }
                                    }
                                },
                            )
                            Text(
                                "Naive dates are interpreted in the maintenance timezone; explicit offsets are exact.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (strategy == "single") {
                            val effectiveUiZone = run {
                                val configured = if (timezoneText == "SAME_AS_SERVER") serverInfo?.timezone else timezoneText
                                maintenanceZoneOrNull(configured)
                            }
                            val parsedStart = parseMaintenanceDate(dateStart, effectiveUiZone).first
                            val parsedEnd = parseMaintenanceDate(dateEnd, effectiveUiZone).first
                            val selectedRange = if (parsedStart != null && parsedEnd != null) {
                                java.time.Duration.between(parsedStart.toInstant(), parsedEnd.toInstant()).toMinutes()
                            } else -1L
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(15 to "15m", 30 to "30m", 60 to "1h", 240 to "4h").forEach { (minutes, label) ->
                                    ChipButton(label, selectedRange == minutes.toLong()) {
                                        val start = parseMaintenanceDate(dateStart, effectiveUiZone).first ?: return@ChipButton
                                        val localEnd = start.plusMinutes(minutes.toLong()).toLocalDateTime()
                                        dateEnd = if (dateStart.isNotBlank()) {
                                            formatLikeTemplate(dateStart, localEnd)
                                        } else {
                                            formatWithZoneOffset(localEnd, effectiveUiZone ?: ZoneId.systemDefault())
                                        }
                                    }
                                }
                            }
                        }
                        Field(
                            "Timezone",
                            timezone,
                            { timezone = it },
                            supporting = if (timezoneText == "SAME_AS_SERVER") {
                                "IANA name, UTC, or SAME_AS_SERVER (server zone: ${serverInfo?.timezone?.takeIf { it.isNotBlank() } ?: "not loaded"})"
                            } else {
                                "IANA name, UTC, or SAME_AS_SERVER"
                            },
                        )
                    }
                    FormSection("Scope") {
                        OutlinedButton(onClick = { showMonitorPicker = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Monitors: ${selectedMonitors.size} selected")
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("All status pages", Modifier.weight(1f))
                            androidx.compose.material3.Switch(
                                checked = allPages,
                                onCheckedChange = { enabled ->
                                    allPages = enabled
                                    selectedPages = if (enabled) statusPages.map { it.id }.toSet() else emptySet()
                                },
                            )
                        }
                        if (!allPages) {
                            OutlinedButton(onClick = { showPagePicker = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Status pages: ${selectedPages.size} selected")
                            }
                        }
                    }
                    Button(onClick = { save() }, enabled = !saving && !rollingBack, modifier = Modifier.fillMaxWidth()) {
                        Text(if (saving) "Saving…" else "Save maintenance")
                    }
                }
            }
        }
    }

    if (showMonitorPicker) {
        SelectionDialog(
            title = "Affected monitors",
            options = monitors.map { it.id to it.name },
            selected = selectedMonitors,
            onToggle = { id -> selectedMonitors = if (id in selectedMonitors) selectedMonitors - id else selectedMonitors + id },
            onDismiss = { showMonitorPicker = false },
        )
    }
    if (showPagePicker) {
        SelectionDialog(
            title = "Status pages",
            options = statusPages.map { it.id to it.title },
            selected = selectedPages,
            onToggle = { id -> selectedPages = if (id in selectedPages) selectedPages - id else selectedPages + id },
            onDismiss = { showPagePicker = false },
        )
    }
    if (showPartialExit) {
        val createdNew = maintenanceId == null || maintenanceId <= 0
        AlertDialog(
            onDismissRequest = { if (!rollingBack) showPartialExit = false },
            title = {
                Text(if (createdNew) "Maintenance partially saved" else "Maintenance partially updated")
            },
            text = {
                Text(
                    if (createdNew) {
                        "The maintenance window was created on the server, but assigning its monitors or status pages failed. Delete the created window or keep editing to retry."
                    } else {
                        "The maintenance details were updated on the server, but assigning its monitors or status pages failed. Keep editing to retry, or leave with this partial update."
                    },
                )
            },
            dismissButton = {
                TextButton(
                    onClick = { showPartialExit = false },
                    enabled = !rollingBack,
                ) { Text("Keep editing") }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            showPartialExit = false
                            onBack()
                        },
                        enabled = !rollingBack,
                    ) { Text("Leave anyway") }
                    if (createdNew) {
                        TextButton(
                            enabled = !rollingBack && savedId != null,
                            onClick = {
                                val id = savedId ?: return@TextButton
                                rollingBack = true
                                error = ""
                                scope.launch {
                                    try {
                                        repository.deleteMaintenance(id)
                                        partialSave = false
                                        savedId = null
                                        showPartialExit = false
                                        onBack()
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        showPartialExit = false
                                        error = e.message ?: "Could not delete the partially saved maintenance"
                                    } finally {
                                        rollingBack = false
                                    }
                                }
                            },
                        ) {
                            Text(
                                if (rollingBack) "Deleting…" else "Delete created",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            },
        )
    }
    if (showDiscard) {
        ConfirmDialog(
            title = "Discard changes?",
            message = "Your changes to this maintenance have not been saved.",
            confirmLabel = "Discard",
            destructive = true,
            onDismiss = { showDiscard = false },
        ) {
            showDiscard = false
            onBack()
        }
    }
    dateTarget?.let { target ->
        val currentRaw = if (target == "start") dateStart else dateEnd
        val parsed = parseLiteralDateTime(currentRaw)
        val initialDate = parsed?.toLocalDate() ?: LocalDate.now(pickerZone)
        val pickerDate = initialDate.withYear(initialDate.year.coerceIn(1900, 9999))
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = pickerDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            yearRange = 1900..9999,
        )
        DatePickerDialog(
            onDismissRequest = { dateTarget = null },
            confirmButton = {
                TextButton(onClick = {
                    val selected = pickerState.selectedDateMillis
                    if (selected != null) {
                        val date = Instant.ofEpochMilli(selected).atZone(ZoneOffset.UTC).toLocalDate()
                        val time = parsed?.toLocalTime() ?: LocalTime.of(9, 0)
                        val local = date.atTime(time)
                        val formatted = if (currentRaw.isNotBlank() && parsed != null) {
                            formatLikeTemplate(currentRaw, local)
                        } else {
                            formatWithZoneOffset(local, pickerZone)
                        }
                        if (target == "start") dateStart = formatted else dateEnd = formatted
                    }
                    dateTarget = null
                }) { Text("Select") }
            },
            dismissButton = { TextButton(onClick = { dateTarget = null }) { Text("Cancel") } },
        ) {
            DatePicker(state = pickerState)
        }
    }
    timeTarget?.let { target ->
        val currentRaw = when (target) {
            "dateStart" -> dateStart
            "dateEnd" -> dateEnd
            else -> ""
        }
        val parsedDate = if (target.startsWith("date")) parseLiteralDateTime(currentRaw) else null
        val initialTime = when (target) {
            "start" -> parseTimeValue(timeStart) ?: LocalTime.of(2, 0)
            "end" -> parseTimeValue(timeEnd) ?: LocalTime.of(3, 0)
            "dateStart" -> parsedDate?.toLocalTime() ?: LocalTime.of(9, 0)
            else -> parsedDate?.toLocalTime() ?: LocalTime.of(10, 0)
        }
        val pickerState = rememberTimePickerState(
            initialHour = initialTime.hour,
            initialMinute = initialTime.minute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { timeTarget = null },
            confirmButton = {
                TextButton(onClick = {
                    val time = LocalTime.of(pickerState.hour, pickerState.minute)
                    when (target) {
                        "start" -> timeStart = time.format(timeFormat)
                        "end" -> timeEnd = time.format(timeFormat)
                        "dateStart" -> {
                            val date = parsedDate?.toLocalDate() ?: LocalDate.now(pickerZone)
                            val local = date.atTime(time)
                            dateStart = if (currentRaw.isNotBlank() && parsedDate != null) {
                                formatLikeTemplate(currentRaw, local)
                            } else {
                                formatWithZoneOffset(local, pickerZone)
                            }
                        }
                        else -> {
                            val date = parsedDate?.toLocalDate()
                                ?: parseLiteralDateTime(dateStart)?.toLocalDate()
                                ?: LocalDate.now(pickerZone)
                            val local = date.atTime(time)
                            dateEnd = if (currentRaw.isNotBlank() && parsedDate != null) {
                                formatLikeTemplate(currentRaw, local)
                            } else {
                                formatWithZoneOffset(local, pickerZone)
                            }
                        }
                    }
                    timeTarget = null
                }) { Text("Select") }
            },
            dismissButton = { TextButton(onClick = { timeTarget = null }) { Text("Cancel") } },
            title = { Text(if (target.startsWith("date")) "Select time" else "Daily time window") },
            text = {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TimePicker(state = pickerState)
                }
            },
        )
    }
}

internal fun formatMaintenanceTime(obj: JSONObject?): String {
    if (obj == null) return ""
    val h = obj.optInt("hours", -1)
    val m = obj.optInt("minutes", -1)
    if (h !in 0..23 || m !in 0..59) return ""
    return String.format(Locale.US, "%02d:%02d", h, m)
}

private fun timeLabel(obj: JSONObject?): String = formatMaintenanceTime(obj)

@Composable
private fun SelectionDialog(
    title: String,
    options: List<Pair<Long, String>>,
    selected: Set<Long>,
    onToggle: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(options, key = { it.first.toString() }) { (id, name) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = id in selected, onCheckedChange = { onToggle(id) })
                        Text(name, Modifier.padding(start = 4.dp))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Icon(Icons.Default.Check, null)
                Text("Done", Modifier.padding(start = 6.dp))
            }
        },
    )
}
