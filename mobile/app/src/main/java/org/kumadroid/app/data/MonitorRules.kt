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
    if (type == "globalping" && json.str("location").contains(',')) {
        return "Use a single Globalping location."
    }
    val hostname = json.str("hostname").trim()
    if (type in hostnameValidatedTypes && hostname.isNotBlank()) {
        if (type == "dns" && json.str("dns_resolve_type") != "PTR" && isIpLiteral(hostname)) {
            return "DNS hostname cannot be an IP address."
        }
        val rootZone = type == "dns" && hostname == "."
        if (!rootZone && !isFqdn(hostname, allowWildcard = type == "dns") && !isIpLiteral(hostname)) {
            return if (type == "dns") "Invalid DNS hostname." else "Invalid hostname or IP address."
        }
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
