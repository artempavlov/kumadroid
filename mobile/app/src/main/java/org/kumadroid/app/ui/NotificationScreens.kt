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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.kumadroid.app.data.KumaRepository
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
    val choices: List<Pair<String, String>>? = null,
    val required: Boolean = false,
    val url: Boolean = false,
    val defaultValue: Any? = null,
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
        NotificationField("telegramBotToken", "Bot token", secret = true, required = true),
        NotificationField("telegramChatID", "Chat ID", required = true),
        NotificationField("telegramMessageThreadID", "Message thread ID", numeric = true),
        NotificationField("telegramServerUrl", "Telegram server URL"),
        NotificationField("telegramUseTemplate", "Use message template", toggle = true),
        NotificationField("telegramSendSilently", "Send silently", toggle = true),
        NotificationField("telegramProtectContent", "Protect content", toggle = true),
        NotificationField("telegramTemplate", "Message template", multiline = true),
        NotificationField("telegramTemplateParseMode", "Template parse mode"),
    ),
    "discord" to listOf(
        NotificationField("discordWebhookUrl", "Webhook URL", secret = true, required = true, url = true),
        NotificationField("discordUsername", "Display name"),
        NotificationField("discordPrefixMessage", "Prefix message", multiline = true),
        NotificationField("discordChannelType", "Channel type"),
        NotificationField("threadId", "Thread ID"),
        NotificationField("postName", "Forum post name"),
        NotificationField("discordMessageTemplate", "Message template", multiline = true),
        NotificationField("discordUseMessageTemplate", "Use message template", toggle = true),
        NotificationField("discordMessageFormat", "Message format"),
        NotificationField("disableUrl", "Disable URL button", toggle = true),
        NotificationField("discordSuppressNotifications", "Suppress notifications", toggle = true),
    ),
    "slack" to listOf(
        NotificationField("slackwebhookURL", "Webhook URL", secret = true, required = true, url = true),
        NotificationField("slackusername", "Username"),
        NotificationField("slackiconemo", "Icon emoji"),
        NotificationField("slackchannel", "Channel"),
        NotificationField("slackrichmessage", "Send rich messages", toggle = true),
        NotificationField("slackIncludeGroupName", "Include group name", toggle = true, defaultValue = true),
        NotificationField("slackUseTemplate", "Use message template", toggle = true),
        NotificationField("slackchannelnotify", "Notify channel", toggle = true),
        NotificationField("slackTemplate", "Message template", multiline = true),
        NotificationField("slackbutton", "Legacy webhook URL (deprecated)", secret = true),
    ),
    "webhook" to listOf(
        NotificationField("webhookURL", "Webhook URL", secret = true, required = true, url = true),
        NotificationField("httpMethod", "HTTP method"),
        NotificationField("webhookContentType", "Content type"),
        NotificationField("webhookCustomBody", "Custom body", multiline = true),
        NotificationField("webhookAdditionalHeaders", "Additional headers (JSON)", multiline = true),
    ),
    "smtp" to listOf(
        NotificationField("smtpHost", "SMTP host", required = true),
        NotificationField("smtpPort", "SMTP port", numeric = true),
        NotificationField("smtpSecure", "Secure (TLS)", toggle = true),
        NotificationField("smtpIgnoreTLSError", "Ignore TLS error", toggle = true),
        NotificationField("smtpIgnoreSTARTTLS", "Ignore STARTTLS", toggle = true),
        NotificationField("smtpUsername", "Username"),
        NotificationField("smtpPassword", "Password", secret = true),
        NotificationField("smtpFrom", "From", required = true),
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
        NotificationField("gotifyserverurl", "Server URL", required = true, url = true),
        NotificationField("gotifyapplicationToken", "Application token", secret = true, required = true),
        NotificationField("gotifyPriority", "Priority", numeric = true),
    ),
    "ntfy" to listOf(
        NotificationField("ntfyserverurl", "Server URL", required = true, url = true),
        NotificationField("ntfytopic", "Topic", required = true),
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
        NotificationField("pushoveruserkey", "User key", secret = true, required = true),
        NotificationField("pushoverapptoken", "Application token", secret = true, required = true),
        NotificationField("pushoverdevice", "Device"),
        NotificationField("pushovertitle", "Title"),
        NotificationField("pushoverpriority", "Priority", numeric = true),
        NotificationField("pushoversounds", "Sound (down)"),
        NotificationField("pushoversounds_up", "Sound (up)"),
        NotificationField("pushoverttl", "TTL", numeric = true),
    ),
    "teams" to listOf(
        NotificationField("webhookUrl", "Webhook URL", secret = true, required = true, url = true),
        NotificationField("teamsEnableTags", "Enable tags", toggle = true),
    ),
    "mattermost" to listOf(
        NotificationField("mattermostWebhookUrl", "Webhook URL", secret = true, required = true, url = true),
        NotificationField("mattermostchannel", "Channel"),
        NotificationField("mattermostusername", "Username"),
        NotificationField("mattermosticonemo", "Icon emoji"),
        NotificationField("mattermosticonurl", "Icon URL"),
    ),
    "GoogleChat" to listOf(
        NotificationField("googleChatWebhookURL", "Webhook URL", secret = true, required = true, url = true),
        NotificationField("googleChatMaxRetries", "Maximum retries", numeric = true),
        NotificationField("googleChatUseTemplate", "Use message template", toggle = true),
        NotificationField("googleChatTemplate", "Message template", multiline = true),
    ),
    "apprise" to listOf(
        NotificationField("appriseURL", "Apprise URL", secret = true, required = true),
        NotificationField("title", "Title"),
    ),
    "signal" to listOf(
        NotificationField("signalURL", "Signal API URL", secret = true, required = true, url = true),
        NotificationField("signalNumber", "Sender number", required = true),
        NotificationField("signalRecipients", "Recipients", required = true),
        NotificationField("signalUseTemplate", "Use message template", toggle = true),
        NotificationField("signalTemplate", "Message template", multiline = true),
    ),
    "twilio" to listOf(
        NotificationField("twilioAccountSID", "Account SID", secret = true, required = true),
        NotificationField("twilioAuthToken", "Auth token", secret = true, required = true),
        NotificationField("twilioApiKey", "API key", secret = true),
        NotificationField("twilioFromNumber", "From number", required = true),
        NotificationField("twilioToNumber", "To number", required = true),
        NotificationField("twilioMessagingServiceSID", "Messaging service SID"),
    ),
    "matrix" to listOf(
        NotificationField("homeserverUrl", "Homeserver URL", required = true, url = true),
        NotificationField("accessToken", "Access token", secret = true, required = true),
        NotificationField("internalRoomId", "Room ID", required = true),
        NotificationField("matrixUseTemplate", "Use message template", toggle = true),
        NotificationField("matrixTemplate", "Message template", multiline = true),
    ),
    "rocket.chat" to listOf(
        NotificationField("rocketwebhookURL", "Webhook URL", secret = true, required = true, url = true),
        NotificationField("rocketchannel", "Channel"),
        NotificationField("rocketusername", "Username"),
        NotificationField("rocketiconemo", "Icon emoji"),
        NotificationField("rocketbutton", "Legacy webhook URL (deprecated)", secret = true),
    ),
    "PagerDuty" to listOf(
        NotificationField("pagerdutyIntegrationKey", "Integration key", secret = true, required = true),
        NotificationField(
            "pagerdutyIntegrationUrl",
            "Integration URL",
            url = true,
            defaultValue = "https://events.pagerduty.com/v2/enqueue",
        ),
        NotificationField("pagerdutyPriority", "Priority"),
        NotificationField(
            "pagerdutyAutoResolve",
            "Auto resolve",
            choices = listOf(
                "0" to "Do nothing",
                "acknowledge" to "Acknowledge",
                "resolve" to "Resolve",
            ),
            defaultValue = "0",
        ),
    ),
    "Opsgenie" to listOf(
        NotificationField("opsgenieApiKey", "API key", secret = true, required = true),
        NotificationField("opsgenieRegion", "Region"),
        NotificationField("opsgeniePriority", "Priority"),
    ),
)

private fun emptyNotification(type: String = "telegram"): JSONObject = JSONObject()
    .put("name", "")
    .put("type", type)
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

private val notificationMetadataKeys = setOf(
    "id", "user_id", "config", "is_default", "active", "isDefault",
    "applyExisting", "type", "name",
)

/**
 * Returns only provider configuration. Uptime Kuma stores the whole
 * notification object as JSON, so the server's database columns and UI
 * metadata must never be written back into the provider config.
 */
private fun snapshotConfigFor(raw: JSONObject, fields: List<NotificationField>, normalize: Boolean): JSONObject {
    val out = if (normalize) {
        normalizeNotificationNumbers(raw, fields.filter { it.numeric }.map { it.key }.toSet())
    } else {
        JSONObject(raw.toString())
    }
    notificationMetadataKeys.forEach { out.remove(it) }
    return out
}

private fun applyNotificationDefaults(type: String, config: JSONObject): JSONObject {
    notificationFields[type].orEmpty().forEach { field ->
        val default = field.defaultValue ?: return@forEach
        if (!config.has(field.key) || config.isNull(field.key)) config.put(field.key, default)
    }
    return config
}

/**
 * Returns only known, non-secret guided fields for saved instance state.
 * Secret fields and unknown raw-only provider keys are deliberately omitted:
 * provider configs may contain credentials in arbitrary keys.
 */
internal fun notificationNonSecretFields(type: String, config: JSONObject): JSONObject {
    val out = JSONObject()
    notificationFields[type].orEmpty().forEach { field ->
        if (field.secret) return@forEach
        val value = config.opt(field.key)
        out.put(field.key, if (value == null || value == JSONObject.NULL) JSONObject.NULL else value)
    }
    return out
}

/**
 * Merges a persisted non-secret notification draft over the freshly loaded
 * base. When the provider changed before process death, the base belongs to
 * the old provider and must not leak its credentials into the new one.
 */
internal fun restoreNotificationDraft(
    base: JSONObject,
    initialType: String,
    currentType: String,
    savedFields: JSONObject?,
): JSONObject {
    val out = if (currentType != initialType) {
        // The base belongs to the old provider. Even if no non-secret snapshot
        // was saved before process death, never copy old provider credentials.
        JSONObject().also { merged ->
            notificationFields[currentType].orEmpty().forEach { field ->
                if (field.secret || savedFields?.has(field.key) != true) return@forEach
                val value = savedFields?.opt(field.key)
                if (value != null && value != JSONObject.NULL) merged.put(field.key, value)
            }
        }
    } else if (savedFields == null) {
        JSONObject(base.toString())
    } else {
        JSONObject(base.toString()).also { merged ->
            notificationFields[currentType].orEmpty().forEach { field ->
                if (field.secret || !savedFields.has(field.key)) return@forEach
                val value = savedFields.opt(field.key)
                if (value == null || value == JSONObject.NULL) merged.remove(field.key)
                else merged.put(field.key, value)
            }
        }
    }
    return applyNotificationDefaults(currentType, out)
}

internal data class NotificationProviderSwitchPlan(
    val config: JSONObject,
    val rawMode: Boolean,
    val droppedKeys: List<String>,
)

private fun isMeaningfulNotificationValue(value: Any?): Boolean = when (value) {
    null, JSONObject.NULL -> false
    is String -> value.isNotBlank()
    is JSONArray -> value.length() > 0
    is JSONObject -> value.length() > 0
    is Number, is Boolean -> true
    else -> value.toString().isNotBlank()
}

internal fun planNotificationProviderSwitch(source: JSONObject, newType: String): NotificationProviderSwitchPlan {
    val cleaned = JSONObject(source.toString())
    notificationMetadataKeys.forEach { cleaned.remove(it) }
    val targetFields = notificationFields[newType].orEmpty()
    if (targetFields.isEmpty()) {
        return NotificationProviderSwitchPlan(
            config = cleaned,
            rawMode = true,
            droppedKeys = emptyList(),
        )
    }
    val targetKeys = targetFields.mapTo(mutableSetOf()) { it.key }
    val switched = JSONObject()
    targetFields.forEach { field ->
        if (cleaned.has(field.key)) switched.put(field.key, cleaned.get(field.key))
    }
    applyNotificationDefaults(newType, switched)
    val droppedKeys = cleaned.keys().asSequence()
        .filter { it !in targetKeys }
        .filter { isMeaningfulNotificationValue(cleaned.opt(it)) }
        .sorted()
        .toList()
    return NotificationProviderSwitchPlan(
        config = switched,
        rawMode = false,
        droppedKeys = droppedKeys,
    )
}

private data class PendingProviderSwitch(
    val targetType: String,
    val plan: NotificationProviderSwitchPlan,
)

/**
 * Trims single-line guided fields and validates required values, http(s) URLs,
 * and SMTP recipients before testing or saving a notification provider.
 */
internal fun validateAndNormalizeGuidedNotification(type: String, config: JSONObject): JSONObject {
    val fields = notificationFields[type].orEmpty()
    for (field in fields) {
        if (!field.multiline && !field.toggle && !field.numeric && config.has(field.key) && !config.isNull(field.key)) {
            val raw = config.opt(field.key)
            if (raw is String) {
                config.put(field.key, raw.trim())
            }
        }
        val value = config.str(field.key).trim()
        if (field.required && value.isBlank()) {
            throw IllegalArgumentException("${field.label} is required.")
        }
        if (field.url && value.isNotBlank()) {
            val parsed = value.toHttpUrlOrNull()
            val validScheme = parsed != null && (parsed.scheme == "http" || parsed.scheme == "https")
            if (!validScheme || parsed!!.host.isBlank()) {
                throw IllegalArgumentException("${field.label} must be a valid http(s) URL.")
            }
        }
    }
    // Upstream SMTP.vue requires a recipient only when To, CC and BCC are all empty.
    if (type == "smtp" && listOf("smtpTo", "smtpCC", "smtpBCC").all { config.str(it).isBlank() }) {
        throw IllegalArgumentException("Enter at least one recipient (To, CC or BCC).")
    }
    return config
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
    var deletingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val deleting = deletingId?.let { id -> notifications.firstOrNull { it.long("id") == id } }
    var deletingBusy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf("") }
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
            val testing = testingId == id
            KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            notification.str("name", "Notification"),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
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
                    IconButton(onClick = { deletingId = id }) {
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
            onDismiss = { if (!deletingBusy) deletingId = null },
        ) {
            if (!deletingBusy) {
                deletingBusy = true
                error = ""
                deletingId = null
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

internal class NotificationEditRetainedEntry {
    var config: JSONObject? = null
    var rawText: String? = null
}

/**
 * Activity-scoped in-memory draft for the notification editor. Provider configs
 * may contain secrets, so they must never go into saved instance state; this
 * store keeps them across configuration changes only and is cleared on exit.
 */
internal class NotificationEditRetainedStore : ViewModel() {
    private val entries = mutableMapOf<String, NotificationEditRetainedEntry>()

    fun entry(key: String): NotificationEditRetainedEntry = entries.getOrPut(key) { NotificationEditRetainedEntry() }

    fun clear(key: String) {
        entries.remove(key)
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
    val retainedStore: NotificationEditRetainedStore = viewModel()
    val retainKey = "${repository.serverUrl}|notificationEdit:${notificationId ?: "new"}"
    val retained = remember(retainedStore, retainKey) { retainedStore.entry(retainKey) }
    val initial = remember(notificationId) { JSONObject(source.toString()) }
    val initialType = initial.str("type", "telegram")
    val initialFields = notificationFields[initialType].orEmpty()
    val initialConfig = remember(notificationId) {
        applyNotificationDefaults(
            initialType,
            snapshotConfigFor(initial, initialFields, normalize = initialFields.isNotEmpty()),
        )
    }
    // Provider configs (which can contain credentials) must not be written
    // into saved instance state. Save only the known non-secret guided fields
    // plus metadata; the route stores only the notification ID, and the draft
    // is rebuilt from repository state after process death.
    var savedFields by rememberSaveable(notificationId, stateSaver = NullableJsonObjectSaver) {
        mutableStateOf<JSONObject?>(null)
    }
    var type by rememberSaveable(notificationId) { mutableStateOf(initialType) }
    var rawMode by rememberSaveable(notificationId) {
        mutableStateOf(notificationFields[initialType].isNullOrEmpty())
    }
    val restoredConfig = remember(notificationId) {
        restoreNotificationDraft(initialConfig, initialType, type, savedFields)
    }
    var config by remember(notificationId) {
        mutableStateOf(
            retained.config?.let { JSONObject(it.toString()) }
                ?: JSONObject(restoredConfig.toString()),
        )
    }
    var name by rememberSaveable(notificationId) { mutableStateOf(initial.str("name")) }
    var isDefault by rememberSaveable(notificationId) { mutableStateOf(initial.bool("isDefault")) }
    var applyExisting by rememberSaveable(notificationId) { mutableStateOf(initial.bool("applyExisting")) }
    var rawText by remember(notificationId) {
        mutableStateOf(retained.rawText ?: restoredConfig.toString(2))
    }
    var error by remember(notificationId) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember(notificationId) { mutableStateOf("") }
    var testOk by remember(notificationId) { mutableStateOf(false) }
    var showDiscard by remember { mutableStateOf(false) }
    var pendingSwitch by remember(notificationId) { mutableStateOf<PendingProviderSwitch?>(null) }
    val isNew = notificationId == null
    val fields = notificationFields[type].orEmpty()
    val busy = saving || testing

    fun leave() {
        retainedStore.clear(retainKey)
        onBack()
    }

    LaunchedEffect(config, rawText) {
        retained.config = JSONObject(config.toString())
        retained.rawText = rawText
    }

    LaunchedEffect(type, rawMode, config, rawText) {
        val parsed = if (rawMode) {
            // Keep the last valid non-secret snapshot while the raw editor is
            // temporarily invalid JSON.
            runCatching { JSONObject(rawText) }.getOrNull()
        } else {
            config
        }
        if (parsed != null) {
            val sanitized = notificationNonSecretFields(type, parsed)
            if (savedFields?.toString() != sanitized.toString()) savedFields = sanitized
        }
    }

    fun currentConfig(): JSONObject {
        val out = if (rawMode) {
            JSONObject(rawText)
        } else {
            JSONObject(config.toString())
        }
        notificationMetadataKeys.forEach { out.remove(it) }
        out.put("type", type)
        out.put("name", name.trim())
        out.put("isDefault", isDefault)
        out.put("applyExisting", applyExisting)
        if (rawMode) return out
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
        applyNotificationDefaults(type, out)
        return out
    }

    fun stateKey(): String {
        val configKey = try {
            val parsed = if (rawMode) {
                JSONObject(rawText)
            } else {
                snapshotConfigFor(JSONObject(config.toString()), fields, normalize = true)
            }
            notificationMetadataKeys.forEach { parsed.remove(it) }
            if (!rawMode) applyNotificationDefaults(type, parsed)
            parsed.toString()
        } catch (_: Exception) {
            if (rawMode) rawText else config.toString()
        }
        return listOf(
            type,
            name,
            isDefault.toString(),
            applyExisting.toString(),
            configKey,
        ).joinToString("\u0000")
    }

    val initialSnapshot = remember(notificationId) {
        listOf(
            initial.str("type", "telegram"),
            initial.str("name"),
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
        val out = currentConfig()
        if (!rawMode) {
            validateAndNormalizeGuidedNotification(type, out)
        }
        out
    } catch (e: IllegalArgumentException) {
        error = e.message ?: "Invalid notification configuration."
        null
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
        notificationMetadataKeys.forEach { parsed.remove(it) }
        applyNotificationDefaults(type, parsed)
        config = parsed
        rawMode = false
        error = ""
        testResult = ""
    }
    fun editRawJson() {
        val snapshot = try {
            currentConfig()
        } catch (e: Exception) {
            error = e.message ?: "Configuration is not valid."
            return
        }
        notificationMetadataKeys.forEach { snapshot.remove(it) }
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
                leave()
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

    fun applyProviderSwitch(targetType: String, plan: NotificationProviderSwitchPlan) {
        pendingSwitch = null
        type = targetType
        config = JSONObject(plan.config.toString())
        rawMode = plan.rawMode
        rawText = plan.config.toString(2)
        testResult = ""
        error = ""
    }

    fun attemptBack() {
        if (busy) return
        if (dirty) showDiscard = true else leave()
    }

    BackHandler {
        if (!busy) {
            if (dirty) showDiscard = true else leave()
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
                            if (newType != type) {
                                val parsed = try {
                                    if (rawMode) JSONObject(rawText) else JSONObject(config.toString())
                                } catch (_: Exception) {
                                    error = "Configuration is not valid JSON. Fix it before changing provider type."
                                    null
                                }
                                if (parsed != null) {
                                    val plan = planNotificationProviderSwitch(parsed, newType)
                                    if (plan.droppedKeys.isNotEmpty()) {
                                        pendingSwitch = PendingProviderSwitch(newType, plan)
                                    } else {
                                        applyProviderSwitch(newType, plan)
                                    }
                                }
                            }
                        },
                        dialogTitle = "Notification provider",
                        searchPlaceholder = "Search providers…",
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
                            } else if (field.choices != null) {
                                PickerField(
                                    field.label,
                                    value,
                                    field.choices,
                                    { setField(field.key, it) },
                                )
                            } else if (field.secret) {
                                PasswordField(
                                    field.label,
                                    value,
                                    { setField(field.key, it) },
                                    supporting = if (field.required) "Required" else null,
                                    singleLine = !field.multiline,
                                    minLines = if (field.multiline) 5 else 1,
                                    maxLines = if (field.multiline) 12 else 1,
                                )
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

    pendingSwitch?.let { pending ->
        ConfirmDialog(
            title = "Switch notification provider?",
            message = "Switching to ${notificationTypeLabel(pending.targetType)} will discard configuration fields not supported by this provider: ${pending.plan.droppedKeys.joinToString(", ")}.",
            confirmLabel = "Switch",
            destructive = true,
            onDismiss = { pendingSwitch = null },
        ) {
            applyProviderSwitch(pending.targetType, pending.plan)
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
            leave()
        }
    }
}
