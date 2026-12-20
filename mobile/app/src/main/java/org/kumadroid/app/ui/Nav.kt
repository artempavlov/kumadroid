package org.kumadroid.app.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

sealed class Screen {
    data object Dashboard : Screen()
    data object StatusPages : Screen()
    data object Maintenances : Screen()
    data object Settings : Screen()

    data class MonitorDetail(val id: Long) : Screen()
    data class MonitorEdit(val id: Long? = null, val parent: Long? = null, val cloneFrom: Long? = null) : Screen()
    data class MonitorEvents(val id: Long, val important: Boolean) : Screen()

    data object Tags : Screen()
    data object Notifications : Screen()
    data class NotificationEdit(val notificationId: Long? = null) : Screen()
    data object ApiKeys : Screen()
    data object Appearance : Screen()
    data object DockerHosts : Screen()
    data object Proxies : Screen()
    data object ReverseProxy : Screen()
    data object RemoteBrowsers : Screen()
    data object GeneralSettings : Screen()
    data object SecuritySettings : Screen()
    data object DataSettings : Screen()
    data object About : Screen()

    data class StatusPageEdit(val slug: String) : Screen()
    data class PublicStatusPage(val slug: String) : Screen()
    data class Incidents(val slug: String) : Screen()

    data class MaintenanceEdit(val id: Long? = null, val cloneFrom: Long? = null) : Screen()
}

val tabScreens = setOf<Screen>(Screen.Dashboard, Screen.StatusPages, Screen.Maintenances, Screen.Settings)

class Navigator(start: Screen = Screen.Dashboard) {
    val stack = mutableStateListOf<Screen>(start)
    val current: Screen get() = stack.last()

    fun push(screen: Screen) {
        stack.add(screen)
    }

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    fun replace(screen: Screen) {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        stack[0] = screen
    }

    fun replaceTop(screen: Screen) {
        if (stack.isEmpty()) {
            stack.add(screen)
        } else {
            stack[stack.lastIndex] = screen
        }
    }

    fun tab(screen: Screen) {
        stack.clear()
        stack.add(screen)
    }

    fun reset() {
        stack.clear()
        stack.add(Screen.Dashboard)
    }
}

/**
 * Compact stable Compose saveable key for a screen. Derived from route type and
 * ids only, so notification routes never embed provider JSON in state keys.
 */
fun Screen.stateKey(): String = when (this) {
    Screen.Dashboard -> "dashboard"
    Screen.StatusPages -> "statusPages"
    Screen.Maintenances -> "maintenances"
    Screen.Settings -> "settings"
    Screen.Tags -> "tags"
    Screen.Notifications -> "notifications"
    Screen.ApiKeys -> "apiKeys"
    Screen.Appearance -> "appearance"
    Screen.DockerHosts -> "dockerHosts"
    Screen.Proxies -> "proxies"
    Screen.ReverseProxy -> "reverseProxy"
    Screen.RemoteBrowsers -> "remoteBrowsers"
    Screen.GeneralSettings -> "generalSettings"
    Screen.SecuritySettings -> "securitySettings"
    Screen.DataSettings -> "dataSettings"
    Screen.About -> "about"
    is Screen.MonitorDetail -> "monitorDetail:$id"
    is Screen.MonitorEdit -> "monitorEdit:${id ?: ""}:${parent ?: ""}:${cloneFrom ?: ""}"
    is Screen.MonitorEvents -> "monitorEvents:$id:$important"
    is Screen.NotificationEdit -> "notificationEdit:${notificationId ?: "new"}"
    is Screen.StatusPageEdit -> "statusPageEdit:$slug"
    is Screen.PublicStatusPage -> "publicStatusPage:$slug"
    is Screen.Incidents -> "incidents:$slug"
    is Screen.MaintenanceEdit -> "maintenanceEdit:${id ?: ""}:${cloneFrom ?: ""}"
}

/** Keeps the navigation stack across configuration changes and process restarts. */
val NavigatorSaver: Saver<Navigator, String> = Saver(
    save = { navigator ->
        val array = JSONArray()
        navigator.stack.forEach { array.put(it.toJson()) }
        array.toString()
    },
    restore = { encoded ->
        runCatching {
            val array = JSONArray(encoded)
            val navigator = Navigator()
            navigator.stack.clear()
            for (index in 0 until array.length()) {
                val screen = array.optJSONObject(index)?.toScreen()
                if (screen != null) navigator.stack.add(screen)
            }
            if (navigator.stack.isEmpty()) navigator.stack.add(Screen.Dashboard)
            navigator
        }.getOrNull()
    },
)

private fun Screen.toJson(): JSONObject = JSONObject().apply {
    when (this@toJson) {
        Screen.Dashboard -> put("kind", "dashboard")
        Screen.StatusPages -> put("kind", "statusPages")
        Screen.Maintenances -> put("kind", "maintenances")
        Screen.Settings -> put("kind", "settings")
        Screen.Tags -> put("kind", "tags")
        Screen.Notifications -> put("kind", "notifications")
        Screen.ApiKeys -> put("kind", "apiKeys")
        Screen.Appearance -> put("kind", "appearance")
        Screen.DockerHosts -> put("kind", "dockerHosts")
        Screen.Proxies -> put("kind", "proxies")
        Screen.ReverseProxy -> put("kind", "reverseProxy")
        Screen.RemoteBrowsers -> put("kind", "remoteBrowsers")
        Screen.GeneralSettings -> put("kind", "generalSettings")
        Screen.SecuritySettings -> put("kind", "securitySettings")
        Screen.DataSettings -> put("kind", "dataSettings")
        Screen.About -> put("kind", "about")
        is Screen.MonitorDetail -> put("kind", "monitorDetail").put("id", id)
        is Screen.MonitorEdit -> put("kind", "monitorEdit").apply {
            id?.let { put("id", it) }
            parent?.let { put("parent", it) }
            cloneFrom?.let { put("cloneFrom", it) }
        }
        is Screen.MonitorEvents -> put("kind", "monitorEvents").put("id", id).put("important", important)
        is Screen.NotificationEdit -> put("kind", "notificationEdit").apply {
            notificationId?.let { put("id", it) }
        }
        is Screen.StatusPageEdit -> put("kind", "statusPageEdit").put("slug", slug)
        is Screen.PublicStatusPage -> put("kind", "publicStatusPage").put("slug", slug)
        is Screen.Incidents -> put("kind", "incidents").put("slug", slug)
        is Screen.MaintenanceEdit -> put("kind", "maintenanceEdit").apply {
            id?.let { put("id", it) }
            cloneFrom?.let { put("cloneFrom", it) }
        }
    }
}

private fun JSONObject.toScreen(): Screen? = when (optString("kind")) {
    "dashboard" -> Screen.Dashboard
    "statusPages" -> Screen.StatusPages
    "maintenances" -> Screen.Maintenances
    "settings" -> Screen.Settings
    "tags" -> Screen.Tags
    "notifications" -> Screen.Notifications
    "apiKeys" -> Screen.ApiKeys
    "appearance" -> Screen.Appearance
    "dockerHosts" -> Screen.DockerHosts
    "proxies" -> Screen.Proxies
    "reverseProxy" -> Screen.ReverseProxy
    "remoteBrowsers" -> Screen.RemoteBrowsers
    "generalSettings" -> Screen.GeneralSettings
    "securitySettings" -> Screen.SecuritySettings
    "dataSettings" -> Screen.DataSettings
    "about" -> Screen.About
    "monitorDetail" -> Screen.MonitorDetail(optLong("id"))
    "monitorEdit" -> Screen.MonitorEdit(
        id = optionalLong("id"),
        parent = optionalLong("parent"),
        cloneFrom = optionalLong("cloneFrom"),
    )
    "monitorEvents" -> Screen.MonitorEvents(optLong("id"), optBoolean("important"))
    "notificationEdit" -> Screen.NotificationEdit(notificationIdForRestore())
    "statusPageEdit" -> Screen.StatusPageEdit(optString("slug"))
    "publicStatusPage" -> Screen.PublicStatusPage(optString("slug"))
    "incidents" -> Screen.Incidents(optString("slug"))
    "maintenanceEdit" -> Screen.MaintenanceEdit(
        id = optionalLong("id"),
        cloneFrom = optionalLong("cloneFrom"),
    )
    else -> null
}

private fun JSONObject.optionalLong(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key) else null

/**
 * Restores ID-only routes directly. Older saved states may still contain a full
 * draft JSON; only its numeric ID is read and the draft is discarded.
 */
private fun JSONObject.notificationIdForRestore(): Long? {
    optionalLong("id")?.takeIf { it > 0 }?.let { return it }
    if (!has("draft") || isNull("draft")) return null
    val draft = runCatching { JSONObject(optString("draft")) }.getOrNull() ?: return null
    return draft.optionalLong("id")?.takeIf { it > 0 }
}

fun humanInterval(seconds: Int): String {
    if (seconds <= 0) return "—"
    val days = seconds / 86400
    val hours = (seconds % 86400) / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    val parts = buildList {
        if (days > 0) add("${days}d")
        if (hours > 0) add("${hours}h")
        if (minutes > 0) add("${minutes}m")
        if (secs > 0) add("${secs}s")
    }
    return parts.take(2).joinToString(" ")
}

fun beatAgo(millis: Long): String {
    if (millis <= 0) return "never"
    val diff = (System.currentTimeMillis() - millis).coerceAtLeast(0)
    return when {
        diff < 60_000 -> "${diff / 1000}s ago"
        diff < 3_600_000 -> "${diff / 60_000}m ago"
        diff < 86_400_000 -> "${diff / 3_600_000}h ago"
        else -> "${diff / 86_400_000}d ago"
    }
}

fun compactNumber(value: Long): String = when {
    value >= 1_073_741_824L -> String.format(Locale.US, "%.1f GB", value / 1_073_741_824.0)
    value >= 1_048_576L -> String.format(Locale.US, "%.1f MB", value / 1_048_576.0)
    value >= 1_024L -> String.format(Locale.US, "%.1f KB", value / 1_024.0)
    else -> "$value B"
}
