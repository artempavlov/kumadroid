package org.kumadroid.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.KumaStatus
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.long
import org.kumadroid.app.data.str

private data class NotificationField(
    val key: String,
    val label: String,
    val secret: Boolean = false,
    val multiline: Boolean = false,
    val numeric: Boolean = false,
    val toggle: Boolean = false,
)

private val notificationTypes = listOf(
    "alerta", "AlertNow", "AliyunSMS", "amootsms", "apprise", "bale", "Bark", "bearsms", "Bitrix24", "Brevo",
    "CallMeBot", "Cellsynt", "clicksendsms", "ClickUp", "DingDing", "discord", "egosms", "Elks", "evolution",
    "Feishu", "FlashDuty", "Flowtriq", "fluxer", "FreeMobile", "GoAlert", "GoogleChat", "GoogleSheets", "gorush",
    "gotify", "GrafanaOncall", "gtxmessaging", "HaloPSA", "HeiiOnCall", "HomeAssistant", "JiraServiceManagement",
    "Keep", "Kook", "line", "lunasea", "matrix", "mattermost", "max", "Milky", "nextcloudtalk", "nostr",
    "notifery", "notifyapp", "ntfy", "octopush", "OneBot", "OneChat", "Onesender", "Ooredoo", "openwa",
    "Opsgenie", "PagerDuty", "PagerTree", "pinglet", "plivo", "promosms", "pumble", "pushbullet",
    "PushByTechulus", "PushDeer", "pushover", "PushPlus", "pushy", "Resend", "rocket.chat", "SendGrid",
    "ServerChan", "serwersms", "SevenIO", "signal", "signalgrid", "SIGNL4", "slack", "smsc", "SMSEagle",
    "SMSGateway", "smsir", "SMSManager", "SMSPartner", "SMSPlanet", "smtp", "Splunk", "SpugPush", "squadcast",
    "stackfield", "teams", "telegram", "telnyx", "Teltonika", "threema", "TurboSMTP", "twilio", "VK", "VKTeams",
    "waha", "webhook", "Webpush", "WeCom", "whapi", "Whatsapp360messenger", "WPush", "WxPusher", "YZJ", "ZohoCliq",
)

private val notificationFields: Map<String, List<NotificationField>> = mapOf(
    "telegram" to listOf(
        NotificationField("telegramBotToken", "Bot token", secret = true),
        NotificationField("telegramChatID", "Chat ID"),
        NotificationField("telegramMessageThreadID", "Message thread ID", numeric = true),
        NotificationField("telegramServerUrl", "Telegram server URL"),
        NotificationField("telegramUseTemplate", "Use message template", toggle = true),
        NotificationField("telegramSendSilently", "Send silently", toggle = true),
        NotificationField("telegramProtectContent", "Protect content", toggle = true),
        NotificationField("telegramTemplate", "Message template", multiline = true),
        NotificationField("telegramTemplateParseMode", "Template parse mode"),
    ),
    "discord" to listOf(
        NotificationField("discordWebhookUrl", "Webhook URL", secret = true),
        NotificationField("discordUsername", "Display name"),
        NotificationField("discordPrefixMessage", "Prefix message", multiline = true),
        NotificationField("discordChannelType", "Channel type"),
        NotificationField("threadId", "Thread ID"),
        NotificationField("postName", "Forum post name"),
        NotificationField("discordMessageTemplate", "Message template", multiline = true),
        NotificationField("discordMessageFormat", "Message format"),
        NotificationField("disableUrl", "Disable URL button", toggle = true),
        NotificationField("discordSuppressNotifications", "Suppress notifications", toggle = true),
    ),
    "slack" to listOf(
        NotificationField("slackwebhookURL", "Webhook URL", secret = true),
        NotificationField("slackusername", "Username"),
        NotificationField("slackiconemo", "Icon emoji"),
        NotificationField("slackchannel", "Channel"),
        NotificationField("slackrichmessage", "Send rich messages", toggle = true),
        NotificationField("slackIncludeGroupName", "Include group name", toggle = true),
        NotificationField("slackUseTemplate", "Use message template", toggle = true),
        NotificationField("slackchannelnotify", "Notify channel", toggle = true),
        NotificationField("slackTemplate", "Message template", multiline = true),
    ),
    "webhook" to listOf(
        NotificationField("webhookURL", "Webhook URL", secret = true),
        NotificationField("httpMethod", "HTTP method"),
        NotificationField("webhookContentType", "Content type"),
        NotificationField("webhookCustomBody", "Custom body", multiline = true),
        NotificationField("webhookAdditionalHeaders", "Additional headers (JSON)", multiline = true),
    ),
    "smtp" to listOf(
        NotificationField("smtpHost", "SMTP host"),
        NotificationField("smtpPort", "SMTP port", numeric = true),
        NotificationField("smtpSecure", "Secure (TLS)", toggle = true),
        NotificationField("smtpIgnoreTLSError", "Ignore TLS error", toggle = true),
        NotificationField("smtpIgnoreSTARTTLS", "Ignore STARTTLS", toggle = true),
        NotificationField("smtpUsername", "Username"),
        NotificationField("smtpPassword", "Password", secret = true),
        NotificationField("smtpFrom", "From"),
        NotificationField("smtpTo", "To"),
        NotificationField("smtpCC", "CC"),
        NotificationField("smtpBCC", "BCC"),
        NotificationField("customSubject", "Custom subject"),
        NotificationField("customBody", "Custom body", multiline = true),
        NotificationField("htmlBody", "HTML body", toggle = true),
        NotificationField("smtpAdditionalHeaders", "Additional headers", multiline = true),
        NotificationField("smtpDkimDomain", "DKIM domain"),
        NotificationField("smtpDkimKeySelector", "DKIM key selector"),
        NotificationField("smtpDkimPrivateKey", "DKIM private key", secret = true, multiline = true),
        NotificationField("smtpDkimHashAlgo", "DKIM hash algorithm"),
        NotificationField("smtpDkimheaderFieldNames", "DKIM header field names"),
        NotificationField("smtpDkimskipFields", "DKIM skip fields"),
    ),
    "gotify" to listOf(
        NotificationField("gotifyserverurl", "Server URL"),
        NotificationField("gotifyapplicationToken", "Application token", secret = true),
        NotificationField("gotifyPriority", "Priority", numeric = true),
    ),
    "ntfy" to listOf(
        NotificationField("ntfyserverurl", "Server URL"),
        NotificationField("ntfytopic", "Topic"),
        NotificationField("ntfyAuthenticationMethod", "Authentication method"),
        NotificationField("ntfyusername", "Username"),
        NotificationField("ntfypassword", "Password", secret = true),
        NotificationField("ntfyaccesstoken", "Access token", secret = true),
        NotificationField("ntfyPriority", "Priority", numeric = true),
        NotificationField("ntfyPriorityDown", "Priority when down", numeric = true),
        NotificationField("ntfyIcon", "Icon URL"),
        NotificationField("ntfyCall", "Call / phone number"),
        NotificationField("ntfyUseTemplate", "Use message template", toggle = true),
        NotificationField("ntfyCustomTitle", "Custom title"),
        NotificationField("ntfyCustomMessage", "Custom message", multiline = true),
    ),
    "pushover" to listOf(
        NotificationField("pushoveruserkey", "User key", secret = true),
        NotificationField("pushoverapptoken", "Application token", secret = true),
        NotificationField("pushoverdevice", "Device"),
        NotificationField("pushovertitle", "Title"),
        NotificationField("pushoverpriority", "Priority", numeric = true),
        NotificationField("pushoversounds", "Sound (down)"),
        NotificationField("pushoversounds_up", "Sound (up)"),
        NotificationField("pushoverttl", "TTL", numeric = true),
    ),
    "teams" to listOf(
        NotificationField("webhookUrl", "Webhook URL", secret = true),
        NotificationField("teamsEnableTags", "Enable tags", toggle = true),
    ),
    "mattermost" to listOf(
        NotificationField("mattermostWebhookUrl", "Webhook URL", secret = true),
        NotificationField("mattermostchannel", "Channel"),
        NotificationField("mattermostusername", "Username"),
        NotificationField("mattermosticonemo", "Icon emoji"),
        NotificationField("mattermosticonurl", "Icon URL"),
    ),
    "GoogleChat" to listOf(
        NotificationField("googleChatWebhookURL", "Webhook URL", secret = true),
        NotificationField("googleChatMaxRetries", "Maximum retries", numeric = true),
        NotificationField("googleChatUseTemplate", "Use message template", toggle = true),
        NotificationField("googleChatTemplate", "Message template", multiline = true),
    ),
    "apprise" to listOf(
        NotificationField("appriseURL", "Apprise URL", secret = true),
        NotificationField("title", "Title"),
    ),
    "signal" to listOf(
        NotificationField("signalURL", "Signal API URL", secret = true),
        NotificationField("signalNumber", "Sender number"),
        NotificationField("signalRecipients", "Recipients"),
        NotificationField("signalUseTemplate", "Use message template", toggle = true),
        NotificationField("signalTemplate", "Message template", multiline = true),
    ),
    "twilio" to listOf(
        NotificationField("twilioAccountSID", "Account SID", secret = true),
        NotificationField("twilioAuthToken", "Auth token", secret = true),
        NotificationField("twilioApiKey", "API key", secret = true),
        NotificationField("twilioFromNumber", "From number"),
        NotificationField("twilioToNumber", "To number"),
        NotificationField("twilioMessagingServiceSID", "Messaging service SID"),
    ),
    "matrix" to listOf(
        NotificationField("homeserverUrl", "Homeserver URL"),
        NotificationField("accessToken", "Access token", secret = true),
        NotificationField("internalRoomId", "Room ID"),
        NotificationField("matrixUseTemplate", "Use message template", toggle = true),
        NotificationField("matrixTemplate", "Message template", multiline = true),
    ),
    "rocket.chat" to listOf(
        NotificationField("rocketwebhookURL", "Webhook URL", secret = true),
        NotificationField("rocketchannel", "Channel"),
        NotificationField("rocketusername", "Username"),
        NotificationField("rocketiconemo", "Icon emoji"),
    ),
    "PagerDuty" to listOf(
        NotificationField("pagerdutyIntegrationKey", "Integration key", secret = true),
        NotificationField("pagerdutyIntegrationUrl", "Integration URL"),
        NotificationField("pagerdutyPriority", "Priority"),
        NotificationField("pagerdutyAutoResolve", "Auto resolve", toggle = true),
    ),
    "Opsgenie" to listOf(
        NotificationField("opsgenieApiKey", "API key", secret = true),
        NotificationField("opsgenieRegion", "Region"),
        NotificationField("opsgeniePriority", "Priority"),
    ),
)

private fun emptyNotification(type: String = "telegram"): JSONObject = JSONObject()
    .put("name", "")
    .put("type", type)
    .put("active", true)
    .put("isDefault", false)
    .put("applyExisting", false)

private val notificationTypeLabels = mapOf(
    "alerta" to "Alerta",
    "AliyunSMS" to "Aliyun SMS",
    "apprise" to "Apprise",
    "Bark" to "Bark",
    "Bitrix24" to "Bitrix24",
    "ClickUp" to "ClickUp",
    "DingDing" to "DingTalk",
    "discord" to "Discord",
    "Feishu" to "Feishu",
    "FreeMobile" to "Free Mobile",
    "GoogleChat" to "Google Chat",
    "GoogleSheets" to "Google Sheets",
    "gotify" to "Gotify",
    "HomeAssistant" to "Home Assistant",
    "JiraServiceManagement" to "Jira Service Management",
    "line" to "LINE",
    "lunasea" to "LunaSea",
    "matrix" to "Matrix",
    "mattermost" to "Mattermost",
    "nextcloudtalk" to "Nextcloud Talk",
    "ntfy" to "ntfy",
    "OneBot" to "OneBot",
    "OneChat" to "OneChat",
    "Opsgenie" to "Opsgenie",
    "PagerDuty" to "PagerDuty",
    "PagerTree" to "PagerTree",
    "pushover" to "Pushover",
    "PushDeer" to "PushDeer",
    "PushPlus" to "PushPlus",
    "rocket.chat" to "Rocket.Chat",
    "ServerChan" to "ServerChan",
    "SIGNL4" to "SIGNL4",
    "signal" to "Signal",
    "slack" to "Slack",
    "smsc" to "SMSC",
    "SMSEagle" to "SMS Eagle",
    "SMSGateway" to "SMS Gateway",
    "SMSManager" to "SMS Manager",
    "SMSPartner" to "SMS Partner",
    "SMSPlanet" to "SMS Planet",
    "smtp" to "Email (SMTP)",
    "Splunk" to "Splunk",
    "teams" to "Microsoft Teams",
    "telegram" to "Telegram",
    "twilio" to "Twilio",
    "VK" to "VK",
    "VKTeams" to "VK Teams",
    "webhook" to "Webhook",
    "WeCom" to "WeCom",
    "Whatsapp360messenger" to "WhatsApp 360 Messenger",
    "ZohoCliq" to "Zoho Cliq",
)

internal fun normalizeNotificationNumbers(raw: JSONObject, numericKeys: Set<String>): JSONObject {
    val out = JSONObject(raw.toString())
    numericKeys.forEach { key ->
        val value = out.opt(key) ?: return@forEach
        if (value == JSONObject.NULL) {
            out.remove(key)
        } else if (value is String) {
            val text = value.trim()
            if (text.isEmpty() || text == "-") out.remove(key)
            else text.toIntOrNull()?.let { out.put(key, it) }
        }
    }
    return out
}

private fun snapshotConfigFor(raw: JSONObject, fields: List<NotificationField>, normalize: Boolean): JSONObject {
    val out = if (normalize) {
        normalizeNotificationNumbers(raw, fields.filter { it.numeric }.map { it.key }.toSet())
    } else {
        JSONObject(raw.toString())
    }
    listOf("type", "name", "active", "isDefault", "applyExisting").forEach { out.remove(it) }
    return out
}

internal fun notificationTypeLabel(type: String): String {
    if (type.isBlank()) return "Unknown provider"
    notificationTypeLabels[type]?.let { return it }
    val spaced = type
        .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
        .replace(Regex("[_.\\-]+"), " ")
        .trim()
    return spaced.split(' ')
        .filter { it.isNotBlank() }
        .joinToString(" ") { word ->
            if (word.length <= 3 && word.all { it.isUpperCase() }) word
            else word.replaceFirstChar { it.uppercase() }
        }
        .ifBlank { type }
}

@Composable
fun NotificationsScreen(repository: KumaRepository, onBack: () -> Unit, onEdit: (Long?) -> Unit) {
    val notifications by repository.notifications.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf<JSONObject?>(null) }
    var deletingBusy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var testingId by remember { mutableStateOf<Long?>(null) }
    var testResults by remember { mutableStateOf<Map<Long, Pair<Boolean, String>>>(emptyMap()) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
        item {
            TopBar("Notifications", subtitle = "${notifications.size} provider${if (notifications.size == 1) "" else "s"}", onBack = onBack, actions = {
                IconButton(onClick = { onEdit(null) }) { Icon(Icons.Default.Add, contentDescription = "Add notification") }
            })
        }
        if (error.isNotBlank()) item { InfoBanner(error, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down) }
        if (notifications.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Default.Notifications,
                    title = "No notifications",
                    message = "Add a provider and attach it to monitors to receive alerts.",
                    actionLabel = "Add notification",
                    onAction = { onEdit(null) },
                )
            }
        }
        items(notifications, key = { it.long("id") }) { notification ->
            val id = notification.long("id")
            val active = notification.bool("active", true)
            val testing = testingId == id
            KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                notification.str("name", "Notification"),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            StatusPill(
                                status = if (active) KumaStatus.UP else -1,
                                label = if (active) "Active" else "Disabled",
                            )
                        }
                        Text(
                            notificationTypeLabel(notification.str("type")),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (notification.bool("isDefault")) {
                            Text(
                                "Default for new monitors",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(onClick = { onEdit(id) }) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                    IconButton(onClick = { deleting = notification }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallActionButton(
                        if (testing) "Testing…" else "Test",
                        onClick = {
                            if (testingId == null) {
                                testingId = id
                                scope.launch {
                                    error = ""
                                    try {
                                        val message = repository.testNotification(notification)
                                        testResults = testResults + (id to (true to message))
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        testResults = testResults + (id to (false to (e.message ?: "Test failed")))
                                    } finally {
                                        testingId = null
                                    }
                                }
                            }
                        },
                        enabled = testingId == null,
                    )
                    if (testing) {
                        CircularProgressIndicator(Modifier.height(18.dp).width(18.dp), strokeWidth = 2.dp)
                    }
                }
                testResults[id]?.let { (ok, message) ->
                    Spacer(Modifier.height(8.dp))
                    InfoBanner(
                        message,
                        tone = if (ok) KumaColors.Up else KumaColors.Down,
                    )
                }
            }
        }
    }

    deleting?.let { notification ->
        ConfirmDialog(
            "Delete notification?",
            "Monitors using “${notification.str("name", "this provider")}” stop sending alerts to it.",
            "Delete",
            destructive = true,
            onDismiss = { if (!deletingBusy) deleting = null },
        ) {
            if (!deletingBusy) {
                deletingBusy = true
                error = ""
                deleting = null
                scope.launch {
                    try {
                        repository.deleteNotification(notification.long("id"))
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: "Could not delete notification"
                    } finally {
                        deletingBusy = false
                    }
                }
            }
        }
    }
}

@Composable
fun NotificationEditScreen(repository: KumaRepository, notificationId: Long?, onBack: () -> Unit) {
    val notifications by repository.notifications.collectAsStateWithLifecycle()
    val loaded by repository.notificationsLoaded.collectAsStateWithLifecycle()
    if (notificationId == null) {
        NotificationEditor(repository, null, emptyNotification(), onBack)
        return
    }
    val source = notifications.firstOrNull { it.long("id") == notificationId }
    if (source != null) {
        NotificationEditor(repository, notificationId, source, onBack)
        return
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("Edit notification", onBack = onBack)
        if (loaded) {
            EmptyState(
                icon = Icons.Default.Notifications,
                title = "Notification not found",
                message = "This notification may have been deleted on the server.",
                actionLabel = "Back",
                onAction = onBack,
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun NotificationEditor(
    repository: KumaRepository,
    notificationId: Long?,
    source: JSONObject,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val initial = remember(notificationId) { JSONObject(source.toString()) }
    var config by remember(notificationId) { mutableStateOf(JSONObject(initial.toString())) }
    var type by remember(notificationId) { mutableStateOf(initial.str("type", "telegram")) }
    var name by remember(notificationId) { mutableStateOf(initial.str("name")) }
    var active by remember(notificationId) { mutableStateOf(initial.bool("active", true)) }
    var isDefault by remember(notificationId) { mutableStateOf(initial.bool("isDefault")) }
    var applyExisting by remember(notificationId) { mutableStateOf(initial.bool("applyExisting")) }
    var rawMode by remember(notificationId) { mutableStateOf(notificationFields[initial.str("type")].isNullOrEmpty()) }
    var rawText by remember(notificationId) { mutableStateOf(initial.toString(2)) }
    var error by remember(notificationId) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf("") }
    var testOk by remember { mutableStateOf(false) }
    var showDiscard by remember { mutableStateOf(false) }
    val isNew = notificationId == null
    val fields = notificationFields[type].orEmpty()
    val busy = saving || testing

    fun currentConfig(): JSONObject {
        if (rawMode) {
            val parsed = JSONObject(rawText)
            parsed.put("type", type)
            parsed.put("name", name.trim())
            parsed.put("active", active)
            parsed.put("isDefault", isDefault)
            parsed.put("applyExisting", applyExisting)
            return parsed
        }
        val out = JSONObject(config.toString())
        out.put("type", type)
        out.put("name", name.trim())
        out.put("active", active)
        out.put("isDefault", isDefault)
        out.put("applyExisting", applyExisting)
        // Numeric fields are edited as text so a minus sign can be typed.
        // Convert them back to numbers (or drop blank ones) before sending.
        fields.filter { it.numeric }.forEach { field ->
            val value = out.opt(field.key) ?: return@forEach
            if (value is String) {
                val text = value.trim()
                if (text.isEmpty() || text == "-") {
                    out.remove(field.key)
                } else {
                    out.put(
                        field.key,
                        text.toIntOrNull() ?: throw IllegalArgumentException(
                            "${field.label} must be a whole number.",
                        ),
                    )
                }
            }
        }
        return out
    }

    fun stateKey(): String {
        val configKey = try {
            val parsed = if (rawMode) {
                JSONObject(rawText)
            } else {
                snapshotConfigFor(JSONObject(config.toString()), fields, normalize = true)
            }
            if (rawMode) {
                listOf("type", "name", "active", "isDefault", "applyExisting").forEach { parsed.remove(it) }
            }
            parsed.toString()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            if (rawMode) rawText else config.toString()
        }
        return listOf(
            type,
            name,
            active.toString(),
            isDefault.toString(),
            applyExisting.toString(),
            configKey,
        ).joinToString("\u0000")
    }

    val initialSnapshot = remember(notificationId) {
        val initialType = initial.str("type", "telegram")
        val initialFields = notificationFields[initialType].orEmpty()
        val initialConfig = snapshotConfigFor(
            JSONObject(initial.toString()),
            initialFields,
            normalize = initialFields.isNotEmpty(),
        )
        listOf(
            initialType,
            initial.str("name"),
            initial.bool("active", true).toString(),
            initial.bool("isDefault").toString(),
            initial.bool("applyExisting").toString(),
            initialConfig.toString(),
        ).joinToString("\u0000")
    }
    val dirty = stateKey() != initialSnapshot

    fun setField(key: String, value: Any) {
        config = JSONObject(config.toString()).put(key, value)
        testResult = ""
    }

    fun configOrError(): JSONObject? = try {
        currentConfig()
    } catch (e: IllegalArgumentException) {
        error = e.message ?: "Invalid notification configuration."
        null
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        error = "Configuration is not valid JSON: ${e.message}"
        null
    }

    fun useGuidedFields() {
        val parsed = runCatching { JSONObject(rawText) }.getOrNull()
        if (parsed == null) {
            error = "Raw JSON is invalid. Fix it before switching to guided fields."
            return
        }
        parsed.put("type", type)
        config = parsed
        rawMode = false
        error = ""
        testResult = ""
    }

    fun editRawJson() {
        val snapshot = try {
            currentConfig()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Configuration is not valid."
            return
        }
        rawText = snapshot.toString(2)
        rawMode = true
        error = ""
        testResult = ""
    }

    fun save() {
        if (busy || name.isBlank()) return
        saving = true
        scope.launch {
            error = ""
            try {
                val payload = configOrError() ?: return@launch
                repository.saveNotification(payload, notificationId)
                repository.notify(if (isNew) "Notification created." else "Notification saved.")
                onBack()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not save notification"
            } finally {
                saving = false
            }
        }
    }

    fun sendTest() {
        if (busy) return
        testing = true
        scope.launch {
            error = ""
            testResult = ""
            try {
                val payload = configOrError() ?: return@launch
                testResult = repository.testNotification(payload)
                testOk = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                testResult = e.message ?: "Test failed"
                testOk = false
            } finally {
                testing = false
            }
        }
    }

    fun attemptBack() {
        if (busy) return
        if (dirty) showDiscard = true else onBack()
    }

    BackHandler(enabled = busy || dirty) {
        if (!busy) {
            if (dirty) showDiscard = true else onBack()
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            if (isNew) "New notification" else "Edit notification",
            subtitle = notificationTypeLabel(type),
            onBack = { attemptBack() },
            actions = {
                TextButton(
                    enabled = name.isNotBlank() && !busy,
                    onClick = { save() },
                ) { Text(if (saving) "Saving…" else "Save") }
            },
        )
        if (error.isNotBlank()) {
            InfoBanner(error, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down)
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                FormSection("Provider") {
                    Field("Name", name, { name = it; testResult = "" })
                    SearchablePickerField(
                        "Type",
                        type,
                        notificationTypes.map { it to notificationTypeLabel(it) },
                        { newType ->
                            val nextConfig = if (rawMode) {
                                // Preserve edits typed in raw mode when switching provider types.
                                val parsed = runCatching { JSONObject(rawText) }.getOrNull()
                                if (parsed == null) {
                                    error = "Configuration is not valid JSON. Fix it before changing provider type."
                                    null
                                } else {
                                    parsed
                                }
                            } else {
                                JSONObject(config.toString())
                            }
                            if (nextConfig != null) {
                                val oldFieldKeys = notificationFields[type].orEmpty().map { it.key }.toSet()
                                val newFieldKeys = notificationFields[newType].orEmpty().map { it.key }.toSet()
                                (oldFieldKeys - newFieldKeys).forEach { nextConfig.remove(it) }
                                type = newType
                                nextConfig.put("type", newType)
                                config = nextConfig
                                rawMode = notificationFields[newType].isNullOrEmpty()
                                rawText = nextConfig.toString(2)
                                testResult = ""
                                error = ""
                            }
                        },
                        dialogTitle = "Notification provider",
                        searchPlaceholder = "Search providers…",
                    )
                    SwitchRow(
                        "Active",
                        active,
                        { active = it; testResult = "" },
                        subtitle = "Disabled providers keep their settings but do not send alerts.",
                    )
                    SwitchRow("Default for new monitors", isDefault, { isDefault = it; testResult = "" })
                    SwitchRow("Apply to existing monitors", applyExisting, { applyExisting = it; testResult = "" })
                }
            }
            if (fields.isNotEmpty() && !rawMode) {
                item {
                    FormSection("Configuration") {
                        fields.forEach { field ->
                            val value = config.str(field.key)
                            if (field.toggle) {
                                SwitchRow(field.label, config.bool(field.key), { setField(field.key, it) })
                            } else if (field.secret) {
                                PasswordField(field.label, value, { setField(field.key, it) })
                            } else {
                                Field(
                                    field.label,
                                    value,
                                    {
                                        if (field.numeric) {
                                            // Keep "-" while typing a negative value (Pushover priority can be negative).
                                            val cleaned = it.filter { ch -> ch.isDigit() || ch == '-' }
                                            val parsed = cleaned.toIntOrNull()
                                            if (cleaned.isBlank() || cleaned == "-" || parsed != null) {
                                                setField(field.key, parsed ?: cleaned)
                                            }
                                        } else {
                                            setField(field.key, it)
                                        }
                                    },
                                    singleLine = !field.multiline,
                                    keyboardType = KeyboardType.Text,
                                )
                            }
                        }
                        OutlinedButton(onClick = { editRawJson() }) { Text("Edit raw JSON") }
                    }
                }
            }
            if (rawMode) {
                item {
                    FormSection("Raw JSON") {
                        if (fields.isNotEmpty()) {
                            OutlinedButton(onClick = { useGuidedFields() }) { Text("Use guided fields") }
                        }
                        Text(
                            "All provider fields are supported here. Use the exact field names accepted by the server.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Field(
                            "Configuration", rawText, { rawText = it; testResult = "" },
                            singleLine = false,
                            minLines = 8,
                            maxLines = 18,
                        )
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (testResult.isNotBlank()) {
                        InfoBanner(
                            testResult,
                            modifier = Modifier.fillMaxWidth(),
                            tone = if (testOk) KumaColors.Up else KumaColors.Down,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            enabled = !busy,
                            onClick = { sendTest() },
                            modifier = Modifier.weight(1f),
                        ) {
                            if (testing) {
                                CircularProgressIndicator(Modifier.height(16.dp).width(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (testing) "Testing…" else "Send test")
                        }
                        Button(
                            enabled = name.isNotBlank() && !busy,
                            onClick = { save() },
                            modifier = Modifier.weight(1f),
                        ) { Text(if (saving) "Saving…" else "Save") }
                    }
                    if (fields.isEmpty() && !rawMode) {
                        InfoBanner(
                            "This provider uses the raw JSON editor.",
                            Modifier.fillMaxWidth(),
                            KumaColors.Pending,
                        )
                    }
                }
            }
        }
    }

    if (showDiscard) {
        ConfirmDialog(
            title = "Discard changes?",
            message = "Your changes to this notification have not been saved.",
            confirmLabel = "Discard",
            destructive = true,
            onDismiss = { showDiscard = false },
        ) {
            showDiscard = false
            onBack()
        }
    }
}
