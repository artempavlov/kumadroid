package org.kumadroid.app.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.Monitor
import org.kumadroid.app.data.MonitorCatalog
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.long
import org.kumadroid.app.data.num
import org.kumadroid.app.data.str
import org.kumadroid.app.data.validateStatusPageLogo

private val nextGroupUid = AtomicLong(1L)
private val editSlugPattern = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")

private data class PageMonitorRef(val id: Long, val sendUrl: Boolean = false, val url: String = "")
private data class PageGroup(
    val id: Long?,
    val name: String,
    val monitors: List<PageMonitorRef>,
    val uid: Long = nextGroupUid.getAndIncrement(),
)

private val PageGroupListSaver = Saver<List<PageGroup>, String>(
    save = { groups ->
        JSONArray().apply {
            groups.forEach { group ->
                put(
                    JSONObject()
                        .put("id", group.id ?: JSONObject.NULL)
                        .put("name", group.name)
                        .put(
                            "monitors",
                            JSONArray().apply {
                                group.monitors.forEach { ref ->
                                    put(
                                        JSONObject()
                                            .put("id", ref.id)
                                            .put("sendUrl", ref.sendUrl)
                                            .put("url", ref.url),
                                    )
                                }
                            },
                        ),
                )
            }
        }.toString()
    },
    restore = { raw ->
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            val monitorArray = obj.optJSONArray("monitors") ?: JSONArray()
            val refs = (0 until monitorArray.length()).mapNotNull { refIndex ->
                val ref = monitorArray.optJSONObject(refIndex) ?: return@mapNotNull null
                PageMonitorRef(
                    id = ref.long("id"),
                    sendUrl = ref.bool("sendUrl"),
                    url = ref.str("url"),
                )
            }
            PageGroup(
                id = if (obj.has("id") && !obj.isNull("id")) obj.long("id").takeIf { it > 0 } else null,
                name = obj.str("name"),
                monitors = refs,
            )
        }
    },
)

private const val OMITTED_DATA_URL = "__omitted_data_url__"

private val LogoStateSaver = Saver<String, String>(
    save = { value ->
        if (value.startsWith("data:", ignoreCase = true)) OMITTED_DATA_URL else value
    },
    restore = { it },
)

private val LoadedStatusPageConfigSaver = Saver<JSONObject?, String>(
    save = { config ->
        if (config == null) "" else {
            val copy = JSONObject(config.toString())
            listOf("icon", "logo").forEach { key ->
                if (copy.has(key) && !copy.isNull(key) &&
                    copy.str(key).startsWith("data:", ignoreCase = true)
                ) {
                    copy.put(key, OMITTED_DATA_URL)
                }
            }
            copy.toString()
        }
    },
    restore = { raw -> if (raw.isBlank()) null else runCatching { JSONObject(raw) }.getOrNull() },
)

private val IntPairNullableSaver = Saver<Pair<Int, Int>?, String>(
    save = { it?.let { pair -> "${pair.first},${pair.second}" }.orEmpty() },
    restore = { raw ->
        val parts = raw.split(',')
        if (parts.size != 2) null else {
            val first = parts[0].toIntOrNull()
            val second = parts[1].toIntOrNull()
            if (first == null || second == null) null else first to second
        }
    },
)

@Composable
fun StatusPageEditScreen(
    repository: KumaRepository,
    slug: String,
    onBack: () -> Unit,
    onPreview: (String) -> Unit,
    onIncidents: (String) -> Unit,
) {
    val monitors by repository.monitors.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var loading by rememberSaveable { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf("") }
    var info by rememberSaveable { mutableStateOf("") }

    var title by rememberSaveable { mutableStateOf("") }
    var slugValue by rememberSaveable(slug) { mutableStateOf(slug) }
    var description by rememberSaveable { mutableStateOf("") }
    var logo by rememberSaveable(stateSaver = LogoStateSaver) { mutableStateOf("") }
    var theme by rememberSaveable { mutableStateOf("auto") }
    var autoRefresh by rememberSaveable { mutableStateOf("300") }
    var showTags by rememberSaveable { mutableStateOf(false) }
    var showPoweredBy by rememberSaveable { mutableStateOf(true) }
    var showOnlyLastHeartbeat by rememberSaveable { mutableStateOf(false) }
    var showCertificateExpiry by rememberSaveable { mutableStateOf(false) }
    var footerText by rememberSaveable { mutableStateOf("") }
    var customCss by rememberSaveable { mutableStateOf("") }
    var rssTitle by rememberSaveable { mutableStateOf("") }
    var analyticsType by rememberSaveable { mutableStateOf("") }
    var analyticsId by rememberSaveable { mutableStateOf("") }
    var analyticsScriptUrl by rememberSaveable { mutableStateOf("") }
    var domains by rememberSaveable { mutableStateOf("") }
    var groups by rememberSaveable(stateSaver = PageGroupListSaver) { mutableStateOf<List<PageGroup>>(emptyList()) }
    var groupsLoaded by rememberSaveable { mutableStateOf(false) }
    var reloadKey by rememberSaveable { mutableIntStateOf(0) }
    var loadedReloadKey by rememberSaveable { mutableStateOf<Int?>(null) }

    var showAddGroup by rememberSaveable { mutableStateOf(false) }
    var addMonitorsTo by rememberSaveable { mutableStateOf<Int?>(null) }
    var monitorSettings by rememberSaveable(stateSaver = IntPairNullableSaver) { mutableStateOf<Pair<Int, Int>?>(null) }
    var pendingDeleteGroup by rememberSaveable { mutableStateOf<Int?>(null) }
    var initialSnapshot by rememberSaveable { mutableStateOf<String?>(null) }
    var showDiscard by remember { mutableStateOf(false) }
    var loadedConfig by rememberSaveable(stateSaver = LoadedStatusPageConfigSaver) { mutableStateOf<JSONObject?>(null) }
    var loadedIcon by rememberSaveable(stateSaver = LogoStateSaver) { mutableStateOf("") }
    var logoDirty by rememberSaveable { mutableStateOf(false) }
    var showHiddenUrlConfirm by rememberSaveable { mutableStateOf(false) }

    fun stateKey(): String {
        val logoKey = if (logo.startsWith("data:", ignoreCase = true)) {
            "data:${logo.length}:${logo.hashCode()}"
        } else {
            logo
        }
        val groupsKey = groups.joinToString(";") { group ->
            listOf(
                group.id?.toString() ?: "",
                group.name,
                group.monitors.joinToString(",") { "${it.id}:${it.sendUrl}:${it.url}" },
            ).joinToString(":")
        }
        return listOf(
            title,
            slugValue,
            description,
            logoKey,
            theme,
            autoRefresh,
            showTags.toString(),
            showPoweredBy.toString(),
            showOnlyLastHeartbeat.toString(),
            showCertificateExpiry.toString(),
            footerText,
            customCss,
            rssTitle,
            analyticsType,
            analyticsId,
            analyticsScriptUrl,
            domains,
            groupsKey,
        ).joinToString("|")
    }

    val dirty = initialSnapshot != null && stateKey() != initialSnapshot

    fun attemptBack() {
        if (saving) return
        if (dirty) showDiscard = true else onBack()
    }

    BackHandler(enabled = saving || dirty) { if (!saving) showDiscard = true }

    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val dataUrl = withContext(Dispatchers.IO) {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            BitmapFactory.decodeStream(stream, null, bounds)
                        }
                        val maxSide = 512
                        var sample = 1
                        while (bounds.outWidth / sample > maxSide * 2 || bounds.outHeight / sample > maxSide * 2) {
                            sample *= 2
                        }
                        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sample }
                        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                            BitmapFactory.decodeStream(stream, null, decodeOptions)
                        } ?: throw IllegalArgumentException("This file is not a supported image")
                        val scaled = if (decoded.width > maxSide || decoded.height > maxSide) {
                            val ratio = maxSide.toFloat() / maxOf(decoded.width, decoded.height)
                            val targetW = (decoded.width * ratio).toInt().coerceAtLeast(1)
                            val targetH = (decoded.height * ratio).toInt().coerceAtLeast(1)
                            android.graphics.Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                                if (it !== decoded) decoded.recycle()
                            }
                        } else {
                            decoded
                        }
                        try {
                            val bytes = ByteArrayOutputStream()
                            scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bytes)
                            "data:image/png;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                        } finally {
                            scaled.recycle()
                        }
                    }
                    logo = dataUrl
                    logoDirty = true
                    error = ""
                    info = "Logo image selected. Save the page to upload it."
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: "Could not read the selected image"
                }
            }
        }
    }

    fun applyConfig(config: JSONObject) {
        loadedConfig = JSONObject(config.toString())
        title = config.str("title")
        slugValue = config.str("slug", slug)
        description = config.str("description")
        val configuredIcon = config.str("icon")
        loadedIcon = configuredIcon
        logoDirty = false
        logo = if (configuredIcon == "/icon.svg") "" else configuredIcon
        theme = config.str("theme", "auto")
        autoRefresh = config.num("autoRefreshInterval", 300).toString()
        showTags = config.bool("showTags")
        showPoweredBy = config.bool("showPoweredBy", true)
        showOnlyLastHeartbeat = config.bool("showOnlyLastHeartbeat")
        showCertificateExpiry = config.bool("showCertificateExpiry")
        footerText = config.str("footerText")
        customCss = config.str("customCSS")
        rssTitle = config.str("rssTitle")
        analyticsType = config.str("analyticsType")
        analyticsId = config.str("analyticsId")
        analyticsScriptUrl = config.str("analyticsScriptUrl")
        val domainArray = config.optJSONArray("domainNameList") ?: JSONArray()
        domains = (0 until domainArray.length()).mapNotNull { domainArray.optString(it).takeIf { s -> s.isNotBlank() } }
            .joinToString("\n")
    }

    fun applyGroups(array: JSONArray?): Boolean {
        if (array == null) return false
        groups = (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            val monitorArray = obj.optJSONArray("monitorList") ?: JSONArray()
            val refs = (0 until monitorArray.length()).mapNotNull { mIndex ->
                val m = monitorArray.optJSONObject(mIndex) ?: return@mapNotNull null
                PageMonitorRef(
                    id = m.long("id"),
                    sendUrl = m.bool("sendUrl"),
                    url = m.str("url"),
                )
            }
            PageGroup(obj.long("id").takeIf { it > 0 }, obj.str("name"), refs)
        }
        return true
    }

    LaunchedEffect(slug, reloadKey) {
        // Data URLs are replaced by a sentinel in saved state. Always reload
        // when any restored field carries the sentinel so it is never saved.
        val restoredOmittedData = listOf(
            logo,
            loadedIcon,
            loadedConfig?.optString("icon").orEmpty(),
            loadedConfig?.optString("logo").orEmpty(),
        ).any { it == OMITTED_DATA_URL }
        if (initialSnapshot != null && loadedReloadKey == reloadKey && !restoredOmittedData) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        groupsLoaded = false
        error = ""
        try {
            // Always load editable config via Socket.IO `getStatusPage` so private fields
            // such as `domainNameList` (omitted from public `/api/status-page/:slug`) are preserved.
            val config = repository.getStatusPageConfig(slug)
            applyConfig(config)
            val data = try {
                repository.fetchStatusPageData(slug)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                groupsLoaded = false
                error = "Could not load monitor groups: ${e.message ?: "unknown error"}"
                return@LaunchedEffect
            }
            groupsLoaded = applyGroups(data.optJSONArray("publicGroupList"))
            if (groupsLoaded) {
                error = ""
                initialSnapshot = stateKey()
                loadedReloadKey = reloadKey
            } else {
                error = "Could not load monitor groups. Reopen this page and try again."
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Could not load status page"
        } finally {
            loading = false
        }
    }

    fun save(confirmHiddenUrls: Boolean = false) {
        if (saving) return
        val normalizedSlug = slugValue.trim().lowercase()
        if (title.isBlank() || normalizedSlug.isBlank()) {
            error = "Title and slug are required"
            return
        }
        if (!editSlugPattern.matches(normalizedSlug)) {
            error = "Slug must contain only lowercase letters, digits, and single hyphens between words."
            return
        }
        if (!groupsLoaded) {
            error = "Monitor groups could not be loaded. Retry before saving."
            return
        }
        if (groups.any { it.name.isBlank() }) {
            error = "Group names cannot be blank."
            return
        }
        val trimmedLogo = logo.trim()
        validateStatusPageLogo(repository.serverUrl, trimmedLogo)?.let {
            error = it
            return
        }
        val refreshInterval = if (autoRefresh.isBlank()) 300 else autoRefresh.trim().toIntOrNull()
        if (refreshInterval == null || refreshInterval < 5) {
            error = "Auto refresh interval must be a whole number of at least 5 seconds."
            return
        }
        // Uptime Kuma 2.5.5's public page API omits custom_url whenever
        // sendUrl is disabled, while saveStatusPage rebuilds every
        // monitor_group row. Warn before a save can silently clear one.
        val mayHaveHiddenUrls = groups.any { group -> group.monitors.any { !it.sendUrl } }
        if (mayHaveHiddenUrls && !confirmHiddenUrls) {
            showHiddenUrlConfirm = true
            return
        }
        saving = true
        scope.launch {
            error = ""
            try {
                // Start from the server's editable config so unknown/forward-
                // compatible fields survive a round-trip through the editor.
                val config = JSONObject((loadedConfig ?: JSONObject()).toString())
                    .put("slug", normalizedSlug)
                    .put("title", title.trim())
                    .put("description", description)
                    .put("logo", trimmedLogo)
                    .put("theme", theme)
                    .put("autoRefreshInterval", refreshInterval)
                    .put("showTags", showTags)
                    .put("showPoweredBy", showPoweredBy)
                    .put("showOnlyLastHeartbeat", showOnlyLastHeartbeat)
                    .put("showCertificateExpiry", showCertificateExpiry)
                    .put("footerText", footerText)
                    .put("customCSS", customCss)
                    .put("rssTitle", rssTitle)
                    .put("analyticsType", if (analyticsType.isBlank()) JSONObject.NULL else analyticsType)
                    .put("analyticsId", analyticsId)
                    .put("analyticsScriptUrl", analyticsScriptUrl)
                    .put("domainNameList", JSONArray(domains.lines().map { it.trim() }.filter { it.isNotBlank() }))
                val groupArray = JSONArray()
                groups.forEach { group ->
                    val refs = JSONArray()
                    group.monitors.forEach { ref ->
                        val refJson = JSONObject()
                            .put("id", ref.id)
                            .put("sendUrl", ref.sendUrl)
                        // Keep the URL we actually loaded or the user typed.
                        // Never compare against the monitor list (which may be
                        // incomplete) or invent a URL from another source.
                        val customUrl = ref.url.trim()
                        if (customUrl.isNotBlank()) {
                            refJson.put("url", customUrl)
                        }
                        refs.put(refJson)
                    }
                    groupArray.put(
                        JSONObject()
                            .put("id", group.id ?: JSONObject.NULL)
                            .put("name", group.name)
                            .put("monitorList", refs),
                    )
                }
                // Preserve the default icon when the user did not edit the logo.
                // Uptime Kuma stores an empty icon as /icon.svg, but sending the
                // original value avoids an unnecessary write/lossy round-trip.
                val imageDataUrl = when {
                    trimmedLogo.startsWith("data:", ignoreCase = true) -> trimmedLogo
                    trimmedLogo.isEmpty() && !logoDirty && loadedIcon.isNotBlank() -> loadedIcon
                    else -> trimmedLogo
                }
                val saved = repository.saveStatusPage(slug, config, imageDataUrl, groupArray)
                if (!applyGroups(saved)) {
                    repository.notify("Status page saved, but the groups could not be refreshed.")
                }
                loadedConfig = JSONObject(config.toString())
                loadedIcon = imageDataUrl
                logoDirty = false
                if (trimmedLogo.isEmpty() && imageDataUrl.isNotBlank() && imageDataUrl != "/icon.svg") {
                    logo = imageDataUrl
                }
                loadedReloadKey = reloadKey
                initialSnapshot = stateKey()
                repository.notify("Status page saved.")
                onBack()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not save status page"
            } finally {
                saving = false
            }
        }
    }

    if (loading) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            TopBar("Status page", subtitle = slug, onBack = onBack)
            Spacer(Modifier.height(80.dp))
            CircularProgressIndicator(color = KumaColors.Brand)
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp)) {
        item {
            TopBar("Edit status page", subtitle = "/$slug", onBack = { attemptBack() }) {
                val previewSlug = slugValue.trim().lowercase().ifBlank { slug }
                IconButton(onClick = { onPreview(previewSlug) }) { Icon(Icons.Default.Visibility, contentDescription = "Preview") }
                IconButton(onClick = { onIncidents(previewSlug) }) { Icon(Icons.Default.Report, contentDescription = "Incidents") }
                TextButton(onClick = { save() }, enabled = !saving && groupsLoaded) {
                    Text(if (saving) "Saving…" else "Save", color = KumaColors.Brand, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (error.isNotBlank()) {
            item { InfoBanner(error, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down) }
        }
        if (!groupsLoaded) {
            item {
                Button(
                    onClick = {
                        error = ""
                        info = ""
                        reloadKey++
                    },
                    enabled = !loading,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                ) { Text("Retry loading groups") }
            }
        }
        if (info.isNotBlank()) {
            item { InfoBanner(info, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Up) }
        }
        item {
            FormSection("Page", "Shown in the public header and browser tab.") {
                Field("Title", title, { title = it })
                Field(
                    "Slug",
                    slugValue,
                    { slugValue = it.lowercase().filter { c -> c in 'a'..'z' || c in '0'..'9' || c == '-' } },
                    supporting = if (slugValue.isNotEmpty() && !editSlugPattern.matches(slugValue)) {
                        "Use lowercase letters, digits, and single hyphens between words."
                    } else null,
                )
                Field("Description", description, { description = it }, singleLine = false, minLines = 2, maxLines = 5)
                if (logo.startsWith("data:image/")) {
                    val preview = remember(logo) {
                        runCatching {
                            val bytes = Base64.decode(logo.substringAfter(','), Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                        }.getOrNull()
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (preview != null) {
                            Image(
                                bitmap = preview,
                                contentDescription = "Logo preview",
                                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Fit,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Logo image selected from this device.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "Save the page to upload it.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    Field(
                        "Logo URL",
                        logo,
                        { logo = it; logoDirty = true },
                        placeholder = "https://example.com/logo.png",
                        supporting = "Enter a public HTTPS image URL, a server-relative path, or choose a PNG below.",
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { logoPicker.launch("image/*") }, shape = RoundedCornerShape(50)) {
                        Text("Choose PNG")
                    }
                    if (logo.startsWith("data:image/")) {
                        TextButton(onClick = { logo = ""; logoDirty = true }) { Text("Remove image") }
                    }
                }
                PickerField(
                    "Theme",
                    theme,
                    listOf("auto" to "Auto", "light" to "Light", "dark" to "Dark"),
                    { theme = it },
                )
                Field("Auto refresh (seconds)", autoRefresh, { autoRefresh = it.filter(Char::isDigit) })
                SwitchRow("Show monitor tags", showTags, { showTags = it })
                SwitchRow("Show only last heartbeat", showOnlyLastHeartbeat, { showOnlyLastHeartbeat = it })
                SwitchRow("Show certificate expiry", showCertificateExpiry, { showCertificateExpiry = it })
                SwitchRow("Show powered by Uptime Kuma", showPoweredBy, { showPoweredBy = it })
            }
        }
        item {
            FormSection("Footer & style") {
                Field("Footer text", footerText, { footerText = it })
                Field("RSS title", rssTitle, { rssTitle = it })
                Field("Custom CSS", customCss, { customCss = it }, singleLine = false, minLines = 4, maxLines = 10)
            }
        }
        item {
            FormSection("Custom domains") {
                Field(
                    "Domain names",
                    domains,
                    { domains = it },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 6,
                    supporting = "One domain per line. Point DNS to this Kuma server.",
                )
            }
        }
        item {
            FormSection("Analytics") {
                PickerField(
                    "Analytics type",
                    analyticsType,
                    listOf(
                        "" to "Disabled",
                        "google" to "Google Analytics",
                        "umami" to "Umami",
                        "plausible" to "Plausible",
                        "matomo" to "Matomo",
                        "rybbit" to "Rybbit",
                    ),
                    { analyticsType = it },
                )
                if (analyticsType.isNotBlank()) {
                    Field("Analytics ID", analyticsId, { analyticsId = it })
                    Field("Script URL", analyticsScriptUrl, { analyticsScriptUrl = it })
                }
            }
        }
        item {
            PageTitle("Monitor groups", "Groups and their order on the public page.")
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                Button(onClick = { showAddGroup = true }, shape = RoundedCornerShape(50)) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add group")
                }
            }
        }
        if (groups.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Default.Public,
                    title = "No groups",
                    message = "Add a group, then choose which monitors it shows.",
                    actionLabel = "Add group",
                    onAction = { showAddGroup = true },
                )
            }
        }
        groups.forEachIndexed { groupIndex, group ->
            item(key = "group-${group.uid}") {
                GroupCard(
                    group = group,
                    monitors = monitors,
                    onRename = { name ->
                        groups = groups.toMutableList().also { it[groupIndex] = group.copy(name = name) }
                    },
                    onAddMonitors = { addMonitorsTo = groupIndex },
                    onRemoveMonitor = { monitorIndex ->
                        groups = groups.toMutableList().also {
                            it[groupIndex] = group.copy(
                                monitors = group.monitors.toMutableList().also { list -> list.removeAt(monitorIndex) },
                            )
                        }
                    },
                    onMonitorSettings = { monitorIndex -> monitorSettings = groupIndex to monitorIndex },
                    onMoveUp = if (groupIndex > 0) {
                        {
                            groups = groups.toMutableList().also {
                                val previous = it[groupIndex - 1]
                                it[groupIndex - 1] = group
                                it[groupIndex] = previous
                            }
                        }
                    } else null,
                    onMoveDown = if (groupIndex < groups.lastIndex) {
                        {
                            groups = groups.toMutableList().also {
                                val next = it[groupIndex + 1]
                                it[groupIndex + 1] = group
                                it[groupIndex] = next
                            }
                        }
                    } else null,
                    onDelete = { pendingDeleteGroup = groupIndex },
                )
            }
        }
        item {
            Button(
                onClick = { save() },
                enabled = !saving && groupsLoaded,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                shape = RoundedCornerShape(50),
            ) { Text(if (saving) "Saving…" else "Save status page") }
        }
    }

    if (showAddGroup) {
        TextInputDialog(
            title = "New group",
            label = "Group name",
            initial = "",
            confirmLabel = "Add",
            onDismiss = { showAddGroup = false },
            onConfirm = { name ->
                showAddGroup = false
                groups = groups + PageGroup(null, name, emptyList())
            },
        )
    }

    addMonitorsTo?.let { groupIndex ->
        val group = groups.getOrNull(groupIndex)
        if (group != null) {
            MonitorPickerDialog(
                title = "Add monitors to ${group.name}",
                monitors = monitors.filter { monitor -> group.monitors.none { it.id == monitor.id } },
                onDismiss = { addMonitorsTo = null },
                onConfirm = { ids ->
                    addMonitorsTo = null
                    val refs = ids.map { PageMonitorRef(it) }
                    groups = groups.toMutableList().also {
                        it[groupIndex] = group.copy(monitors = group.monitors + refs)
                    }
                },
            )
        }
    }

    if (showHiddenUrlConfirm) {
        ConfirmDialog(
            title = "Save status page?",
            message = "Uptime Kuma 2.5.5 does not expose custom URLs for monitors with \"Show URL\" turned off, and saving rebuilds all monitor groups. Any hidden custom URL on this page will be cleared.",
            confirmLabel = "Save anyway",
            destructive = true,
            onDismiss = { showHiddenUrlConfirm = false },
        ) {
            showHiddenUrlConfirm = false
            save(confirmHiddenUrls = true)
        }
    }

    if (showDiscard) {
        ConfirmDialog(
            title = "Discard changes?",
            message = "Your changes to this status page have not been saved.",
            confirmLabel = "Discard",
            destructive = true,
            onDismiss = { showDiscard = false },
        ) {
            showDiscard = false
            onBack()
        }
    }

    pendingDeleteGroup?.let { index ->
        val group = groups.getOrNull(index)
        if (group != null) {
            ConfirmDialog(
                title = "Delete monitor group?",
                message = "“${group.name.ifBlank { "Untitled group" }}” will be removed from the status page when you save.",
                confirmLabel = "Delete group",
                destructive = true,
                onDismiss = { pendingDeleteGroup = null },
            ) {
                pendingDeleteGroup = null
                groups = groups.toMutableList().also { if (index in it.indices) it.removeAt(index) }
            }
        } else {
            androidx.compose.runtime.LaunchedEffect(index) { pendingDeleteGroup = null }
        }
    }

    monitorSettings?.let { (groupIndex, monitorIndex) ->
        val group = groups.getOrNull(groupIndex)
        val ref = group?.monitors?.getOrNull(monitorIndex)
        if (group != null && ref != null) {
            MonitorRefDialog(
                monitor = monitors.firstOrNull { it.id == ref.id },
                ref = ref,
                onDismiss = { monitorSettings = null },
                onConfirm = { updated ->
                    monitorSettings = null
                    groups = groups.toMutableList().also {
                        it[groupIndex] = group.copy(
                            monitors = group.monitors.toMutableList().also { list -> list[monitorIndex] = updated },
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun GroupCard(
    group: PageGroup,
    monitors: List<Monitor>,
    onRename: (String) -> Unit,
    onAddMonitors: () -> Unit,
    onRemoveMonitor: (Int) -> Unit,
    onMonitorSettings: (Int) -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = group.name,
                onValueChange = onRename,
                label = { Text("Group name") },
                singleLine = true,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            )
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Delete group") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(onClick = { onMoveUp?.invoke() }, enabled = onMoveUp != null) {
                Icon(Icons.Default.ArrowUpward, contentDescription = "Move up")
            }
            IconButton(onClick = { onMoveDown?.invoke() }, enabled = onMoveDown != null) {
                Icon(Icons.Default.ArrowDownward, contentDescription = "Move down")
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onAddMonitors) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Monitors")
            }
        }
        if (group.monitors.isEmpty()) {
            Text(
                "No monitors in this group.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }
        group.monitors.forEachIndexed { index, ref ->
            val monitor = monitors.firstOrNull { it.id == ref.id }
            HorizontalDivider(Modifier.padding(vertical = 3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        monitor?.name ?: "Monitor #${ref.id}",
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        monitor?.let { MonitorCatalog.label(it.type) } ?: "Unknown monitor",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (ref.sendUrl) {
                    Text(
                        "URL",
                        style = MaterialTheme.typography.labelSmall,
                        color = KumaColors.Brand,
                    )
                }
                IconButton(onClick = { onMonitorSettings(index) }) {
                    Icon(Icons.Default.Settings, contentDescription = "Monitor display settings")
                }
                IconButton(onClick = { onRemoveMonitor(index) }) {
                    Icon(Icons.Default.Delete, contentDescription = "Remove monitor")
                }
            }
        }
    }
}

@Composable
private fun MonitorPickerDialog(
    title: String,
    monitors: List<Monitor>,
    onDismiss: () -> Unit,
    onConfirm: (List<Long>) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable(stateSaver = LongSetSaver) { mutableStateOf<Set<Long>>(emptySet()) }
    val visible = monitors.filter {
        query.isBlank() || it.name.contains(query, ignoreCase = true) || it.type.contains(query, ignoreCase = true)
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(18.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                SearchField(query, { query = it }, placeholder = "Search monitors")
                Spacer(Modifier.height(6.dp))
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    if (visible.isEmpty()) {
                        Text(
                            "No monitors available.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    visible.forEach { monitor ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                selected = if (monitor.id in selected) selected - monitor.id else selected + monitor.id
                            }.padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = monitor.id in selected, onCheckedChange = null)
                            Column(Modifier.weight(1f)) {
                                Text(monitor.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    MonitorCatalog.label(monitor.type),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(
                        onClick = { onConfirm(selected.toList()) },
                        enabled = selected.isNotEmpty(),
                        shape = RoundedCornerShape(50),
                    ) { Text("Add ${selected.size}") }
                }
            }
        }
    }
}

@Composable
private fun MonitorRefDialog(
    monitor: Monitor?,
    ref: PageMonitorRef,
    onDismiss: () -> Unit,
    onConfirm: (PageMonitorRef) -> Unit,
) {
    var sendUrl by rememberSaveable(ref.id, ref.sendUrl, ref.url) { mutableStateOf(ref.sendUrl) }
    var url by rememberSaveable(ref.id, ref.sendUrl, ref.url) { mutableStateOf(ref.url) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(monitor?.name ?: "Monitor #${ref.id}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SwitchRow(
                    "Show URL on public page",
                    sendUrl,
                    { sendUrl = it },
                    subtitle = "The monitor's target URL will be visible to visitors.",
                )
                if (sendUrl) {
                    Field(
                        "Custom URL",
                        url,
                        { url = it },
                        placeholder = monitor?.json?.str("url").orEmpty(),
                        supporting = "Leave empty to use the monitor's URL.",
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(ref.copy(sendUrl = sendUrl, url = url.trim())) }, shape = RoundedCornerShape(50)) {
                Text("Apply")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun TextInputDialog(
    title: String,
    label: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by rememberSaveable(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Field(label, value, { value = it }) },
        confirmButton = {
            Button(onClick = { onConfirm(value.trim()) }, enabled = value.isNotBlank(), shape = RoundedCornerShape(50)) {
                Text(confirmLabel)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
