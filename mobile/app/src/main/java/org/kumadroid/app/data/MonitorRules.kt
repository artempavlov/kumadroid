package org.kumadroid.app.data

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI

/**
 * Pure form rules shared by the monitor editor and JVM unit tests.
 *
 * The server accepts far more fields than the form exposes. Keeping these
 * checks here avoids Android dependencies and makes protocol regressions
 * testable without an emulator.
 */
internal val urlMonitorTypes = setOf(
    "http", "keyword", "json-query", "real-browser", "websocket-upgrade",
)

// Uptime Kuma 2.5.5 limits from src/util.ts and server/model/monitor.js.
internal const val MIN_MONITOR_INTERVAL_SECONDS = 1
internal const val MAX_RESPONSE_BODY_LENGTH = 1024 * 1024
internal const val PING_PACKET_SIZE_MIN = 1
internal const val PING_PACKET_SIZE_MAX = 65500
internal const val PING_GLOBAL_TIMEOUT_MIN = 1
internal const val PING_GLOBAL_TIMEOUT_MAX = 300
internal const val PING_COUNT_MIN = 1
internal const val PING_COUNT_MAX = 100
internal const val PING_PER_REQUEST_TIMEOUT_MIN = 1
internal const val PING_PER_REQUEST_TIMEOUT_MAX = 60

private val hostnameValidatedTypes = setOf(
    "dns", "port", "ping", "steam", "gamedig", "radius", "tailscale-ping",
    "smtp", "snmp", "ntp",
)

private val sharedTypeKeys = setOf(
    "name", "description", "parent", "active", "interval", "retryInterval",
    "resendInterval", "maxretries", "retryOnlyOnStatusCodeFailure", "timeout",
    "upsideDown", "proxyId", "notificationIDList", "expiryNotification",
    "domainExpiryNotification",
)

private val urlFamilyKeys = setOf(
    "method", "body", "headers", "httpBodyEncoding", "authMethod",
    "basic_auth_user", "basic_auth_pass", "bearer_token", "authDomain",
    "authWorkstation", "oauth_auth_method", "oauth_token_url", "oauth_client_id",
    "oauth_client_secret", "oauth_scopes", "oauth_audience", "tlsCa", "tlsCert",
    "tlsKey", "ignoreTls", "maxredirects", "saveResponse", "saveErrorResponse",
    "responseMaxLength", "cacheBust",
)

/**
 * Resets type-specific values while preserving the settings that are common
 * to every monitor. In particular, changing an HTTP monitor to Globalping must
 * not carry over the old URL, accepted HTTP status codes or conditions.
 */
internal fun switchMonitorType(old: JSONObject, newType: String): JSONObject {
    val oldType = old.str("type")
    val next = MonitorCatalog.defaultFor(newType)
    for (key in sharedTypeKeys) {
        if (old.has(key)) next.put(key, old.get(key))
    }
    if (oldType in urlMonitorTypes && newType in urlMonitorTypes) {
        for (key in urlFamilyKeys) {
            if (old.has(key)) next.put(key, old.get(key))
        }
        val oldUrl = old.str("url")
        if (oldUrl.isNotBlank()) {
            next.put(
                "url",
                when {
                    newType == "websocket-upgrade" -> oldUrl
                        .replacePrefix("https://", "wss://")
                        .replacePrefix("http://", "ws://")
                    else -> oldUrl
                        .replacePrefix("wss://", "https://")
                        .replacePrefix("ws://", "http://")
                },
            )
        }
        val oldCodes = old.optJSONArray("accepted_statuscodes")?.stringList().orEmpty()
        when {
            newType == "websocket-upgrade" && oldCodes == listOf("200-299") ->
                next.put("accepted_statuscodes", JSONArray().put("1000"))
            newType != "websocket-upgrade" && oldCodes == listOf("1000") ->
                next.put("accepted_statuscodes", JSONArray().put("200-299"))
            oldCodes.isNotEmpty() -> {
                val codes = JSONArray()
                oldCodes.forEach { codes.put(it) }
                next.put("accepted_statuscodes", codes)
            }
        }
    }
    if (newType == "push") next.put("pushToken", MonitorCatalog.newPushToken())
    // Condition variables depend on the monitor type and must be re-created.
    next.put("conditions", JSONArray())
    return next
}

private fun String.replacePrefix(prefix: String, replacement: String): String =
    if (startsWith(prefix, ignoreCase = true)) replacement + substring(prefix.length) else this

internal fun validateMonitorInput(json: JSONObject): String? {
    val type = json.str("type")
    val body = json.str("body")
    val encoding = json.str("httpBodyEncoding")
    if (body.isNotBlank() && (encoding.isBlank() || encoding == "json")) {
        if (!isValidJson(body)) return "Body must be valid JSON."
    }
    val headers = json.str("headers")
    if (headers.isNotBlank()) {
        if (!isValidJsonObject(headers)) return "Headers must be a valid JSON object."
    }
    if (type == "docker" && json.isNull("docker_host")) {
        return "Select a Docker host."
    }
    if (type == "rabbitmq") {
        val nodes = json.optJSONArray("rabbitmqNodes") ?: JSONArray()
        if (nodes.length() == 0) return "At least one RabbitMQ node URL is required."
        for (i in 0 until nodes.length()) {
            val node = nodes.optString(i)
            if (!node.startsWith("http://") && !node.startsWith("https://")) {
                return "Every RabbitMQ node must start with http:// or https://."
            }
        }
    }
    if (type == "mqtt" && json.str("mqttWebsocketPath").isNotBlank()) {
        if (!Regex("^/[A-Za-z0-9_&()*+-]*$").matches(json.str("mqttWebsocketPath"))) {
            return "MQTT WebSocket path must start with / and contain only URL-safe characters."
        }
    }
    if (type == "sftp") {
        if (json.str("sshUsername").isBlank()) return "SFTP username is required."
        if (json.str("sshAuthMethod", "password") == "privateKey") {
            if (json.str("sshPrivateKey").isBlank()) return "SSH private key is required."
        } else if (json.str("sshPassword").isBlank()) {
            return "SFTP password is required."
        }
    }
    if (type == "gamedig" && json.str("game").isBlank()) {
        return "Game is required."
    }
    if (type == "grpc-keyword") {
        if (json.str("grpcServiceName").isBlank()) return "gRPC service name is required."
        if (json.str("grpcMethod").isBlank()) return "gRPC method is required."
    }
    if (type == "radius") {
        if (json.str("radiusUsername").isBlank()) return "RADIUS username is required."
        if (json.str("radiusPassword").isBlank()) return "RADIUS password is required."
        if (json.str("radiusSecret").isBlank()) return "RADIUS secret is required."
        if (json.str("radiusCalledStationId").isBlank()) return "Called station ID is required."
        if (json.str("radiusCallingStationId").isBlank()) return "Calling station ID is required."
    }
    if (type == "globalping" && json.str("location").contains(',')) {
        return "Use a single Globalping location."
    }
    val hostname = json.str("hostname").trim()
    val globalpingHostname = type == "globalping" && json.str("subtype", "ping") != "http"
    if ((type in hostnameValidatedTypes || globalpingHostname) && hostname.isNotBlank()) {
        if (type == "dns" && json.str("dns_resolve_type") != "PTR" && isIpLiteral(hostname)) {
            return "DNS hostname cannot be an IP address."
        }
        val rootZone = type == "dns" && hostname == "."
        if (!rootZone && !isFqdn(hostname, allowWildcard = type == "dns") && !isIpLiteral(hostname)) {
            return if (type == "dns") "Invalid DNS hostname." else "Invalid hostname or IP address."
        }
    } else if (globalpingHostname && hostname.isBlank()) {
        return "Globalping hostname is required."
    }
    val accepted = when {
        type == "globalping" && json.str("subtype", "ping") == "http" -> setOf("http", "https")
        else -> acceptedSchemes(type)
    }
    if (accepted != null) {
        val raw = if (type == "mqtt") hostname else json.str("url").trim()
        val uri = try {
            URI(raw)
        } catch (_: Exception) {
            null
        }
        if (uri == null || uri.scheme.isNullOrBlank() || uri.host.isNullOrBlank()) {
            return "Invalid URL."
        }
        if (accepted.isNotEmpty() && uri.scheme.lowercase() !in accepted) {
            return "Invalid URL scheme."
        }
    }
    if (type == "snmp") {
        if (json.str("snmpVersion", "2c") == "3") {
            if (json.str("snmpV3Username").isBlank()) return "SNMPv3 username is required."
        } else if (json.str("radiusPassword").isBlank()) {
            return "Community string is required."
        }
    }
    validateMonitorNumbers(json)?.let { return it }
    return null
}

/**
 * Applies the numeric limits enforced by Uptime Kuma 2.5.5. The editor keeps
 * values as text while typing, so accept numbers and numeric strings alike.
 */
internal fun validateMonitorNumbers(json: JSONObject): String? {
    fun number(key: String): Double? = when (val value = json.opt(key)) {
        null, JSONObject.NULL -> null
        is Number -> value.toDouble()
        is String -> value.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
        else -> null
    }

    val type = json.str("type")
    val interval = number("interval")
    if (interval != null && interval < MIN_MONITOR_INTERVAL_SECONDS) {
        return "Interval must be at least $MIN_MONITOR_INTERVAL_SECONDS second."
    }
    val retryInterval = number("retryInterval")
    if (retryInterval != null && retryInterval < MIN_MONITOR_INTERVAL_SECONDS) {
        return "Retry interval must be at least $MIN_MONITOR_INTERVAL_SECONDS second."
    }
    val responseMaxLength = number("responseMaxLength")
    if (responseMaxLength != null &&
        (responseMaxLength < 0 || responseMaxLength > MAX_RESPONSE_BODY_LENGTH)
    ) {
        return "Response max length must be between 0 and $MAX_RESPONSE_BODY_LENGTH bytes."
    }
    val timeout = number("timeout")
    if (type == "ping") {
        val packetSize = number("packetSize")
        if (packetSize != null && packetSize !in PING_PACKET_SIZE_MIN.toDouble()..PING_PACKET_SIZE_MAX.toDouble()) {
            return "Packet size must be between $PING_PACKET_SIZE_MIN and $PING_PACKET_SIZE_MAX."
        }
        val count = number("ping_count")
        if (count != null && count !in PING_COUNT_MIN.toDouble()..PING_COUNT_MAX.toDouble()) {
            return "Ping count must be between $PING_COUNT_MIN and $PING_COUNT_MAX."
        }
        val perRequest = number("ping_per_request_timeout")
        if (perRequest != null &&
            perRequest !in PING_PER_REQUEST_TIMEOUT_MIN.toDouble()..PING_PER_REQUEST_TIMEOUT_MAX.toDouble()
        ) {
            return "Per-request timeout must be between $PING_PER_REQUEST_TIMEOUT_MIN and $PING_PER_REQUEST_TIMEOUT_MAX seconds."
        }
        if (timeout != null) {
            val rounded = kotlin.math.round(timeout).toInt()
            if (rounded !in PING_GLOBAL_TIMEOUT_MIN..PING_GLOBAL_TIMEOUT_MAX) {
                return "Timeout must be between $PING_GLOBAL_TIMEOUT_MIN and $PING_GLOBAL_TIMEOUT_MAX seconds."
            }
            if (perRequest != null && rounded < perRequest) {
                return "Timeout cannot be shorter than the per-request timeout."
            }
        }
    } else if (timeout != null && timeout < 0) {
        return "Timeout cannot be negative."
    }
    if (type == "real-browser") {
        val delay = number("screenshot_delay")
        if (delay != null) {
            if (delay < 0) return "Screenshot delay must be a non-negative number."
            val effectiveInterval = interval ?: MonitorCatalog.defaultInterval(type).toDouble()
            val maxDelay = minOf(effectiveInterval * 500.0, effectiveInterval * 800.0)
            if (delay >= maxDelay) {
                return "Screenshot delay must be less than ${maxDelay.toInt()} ms for this interval."
            }
        }
    }
    val codes = json.optJSONArray("accepted_statuscodes") ?: return null
    val websocket = type == "websocket-upgrade"
    for (i in 0 until codes.length()) {
        val raw = codes.optString(i).trim()
        if (raw.isEmpty()) return "Accepted status codes cannot contain empty values."
        val bounds = raw.split('-', limit = 3)
        if (bounds.size > 2) return "Invalid accepted status code: $raw."
        val values = bounds.map { it.toIntOrNull() }
        if (values.any { it == null }) return "Invalid accepted status code: $raw."
        val low = values[0]!!
        val high = values.getOrNull(1) ?: low
        val validRange = if (websocket) 1000..4999 else 100..599
        if (low !in validRange || high !in validRange) {
            return if (websocket) {
                "WebSocket status codes must be between 1000 and 4999."
            } else {
                "HTTP status codes must be between 100 and 599."
            }
        }
        if (low > high) return "Status code range $raw is reversed."
    }
    return null
}

internal fun isMqttWebsocketHostname(hostname: String): Boolean =
    Regex("^wss?://.+", RegexOption.IGNORE_CASE).matches(hostname.trim())

private fun acceptedSchemes(type: String): Set<String>? = when (type) {
    "http", "keyword", "json-query" -> setOf("http", "https")
    "websocket-upgrade" -> setOf("ws", "wss")
    "real-browser" -> emptySet()
    "mqtt" -> setOf("mqtt", "mqtts", "ws", "wss")
    else -> null
}

private fun isValidJson(raw: String): Boolean = try {
    val tokener = JSONTokener(raw)
    tokener.nextValue()
    tokener.nextClean() == '\u0000'
} catch (_: Exception) {
    false
}

private fun isValidJsonObject(raw: String): Boolean = try {
    val tokener = JSONTokener(raw)
    tokener.nextValue() is JSONObject && tokener.nextClean() == '\u0000'
} catch (_: Exception) {
    false
}

internal fun isIpLiteral(value: String): Boolean = isIpv4Literal(value) || isIpv6Literal(value)

private fun isIpv4Literal(value: String): Boolean {
    val parts = value.split('.')
    if (parts.size != 4) return false
    return parts.all { part ->
        part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) &&
            (part.toIntOrNull() ?: -1) in 0..255
    }
}

private fun isIpv6Literal(value: String): Boolean {
    if (!value.contains(':')) return false
    if (value.any { ch ->
            ch != ':' && ch != '.' &&
                ch !in '0'..'9' && ch !in 'a'..'f' && ch !in 'A'..'F'
        }
    ) {
        return false
    }
    val compressed = value.indexOf("::")
    if (compressed >= 0 && value.indexOf("::", compressed + 2) >= 0) return false
    val halves = if (compressed >= 0) {
        listOf(value.substring(0, compressed), value.substring(compressed + 2))
    } else {
        listOf(value)
    }
    val groups = mutableListOf<String>()
    for (half in halves) {
        if (half.isEmpty()) continue
        val pieces = half.split(':')
        if (pieces.any { it.isEmpty() }) return false
        groups += pieces
    }
    var hextets = 0
    groups.forEachIndexed { index, group ->
        if (index == groups.lastIndex && group.contains('.')) {
            // An embedded IPv4 address is only allowed as the final suffix.
            if (value.endsWith(':') || !isIpv4Literal(group)) return false
            hextets += 2
        } else {
            if (group.length !in 1..4 || group.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) {
                return false
            }
            hextets += 1
        }
    }
    return if (compressed >= 0) hextets < 8 else hextets == 8
}

internal fun isFqdn(value: String, allowWildcard: Boolean): Boolean {
    val host = value.trim().removeSuffix(".")
    if (host.isEmpty()) return false
    val parts = host.split('.').toMutableList()
    if (allowWildcard && parts.firstOrNull() == "*") {
        parts.removeAt(0)
        if (parts.isEmpty()) return false
    }
    if (parts.any { it.isEmpty() }) return false
    return parts.all { label ->
        label.length in 1..63 &&
            label.all { it.isLetterOrDigit() || it == '-' || it == '_' } &&
            !label.startsWith('-') && !label.endsWith('-')
    }
}
