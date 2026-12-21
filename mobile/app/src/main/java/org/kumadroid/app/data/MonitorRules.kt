package org.kumadroid.app.data

import org.json.JSONArray
import org.json.JSONObject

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
    if (oldType != newType) {
        // Upstream EditMonitor.vue resets the timeout on every type change but
        // keeps the schedule, except NTP which requires a 300 second interval.
        next.put("timeout", MonitorCatalog.defaultTimeout(newType))
        if (newType == "ntp") next.put("interval", MonitorCatalog.defaultInterval("ntp"))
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
        val websocket = newType == "websocket-upgrade"
        val convertedCodes = when {
            websocket && oldCodes == listOf("200-299") -> listOf("1000")
            !websocket && oldCodes == listOf("1000") -> listOf("200-299")
            acceptedCodesValidForType(oldCodes, websocket) -> oldCodes
            else -> emptyList()
        }
        if (convertedCodes.isNotEmpty()) {
            val codes = JSONArray()
            convertedCodes.forEach { codes.put(it) }
            next.put("accepted_statuscodes", codes)
        }
    }
    if (newType == "push") next.put("pushToken", MonitorCatalog.newPushToken())
    // Condition variables depend on the monitor type and must be re-created.
    next.put("conditions", JSONArray())
    return next
}

private fun String.replacePrefix(prefix: String, replacement: String): String =
    if (startsWith(prefix, ignoreCase = true)) replacement + substring(prefix.length) else this

private fun acceptedCodesValidForType(codes: List<String>, websocket: Boolean): Boolean {
    if (codes.isEmpty()) return false
    val range = if (websocket) 1000..4999 else 100..599
    return codes.all { raw ->
        val parts = raw.trim().split('-', limit = 3)
        if (parts.size > 2) return@all false
        val values = parts.map { it.toIntOrNull() ?: return@all false }
        val low = values[0]
        val high = values.getOrNull(1) ?: low
        low in range && high in range && low <= high
    }
}

/**
 * Validates a monitor payload with the editor-only Globalping response check
 * still present, then removes that form-only sentinel before it is sent.
 * Uptime Kuma 2.5.5 does not persist `responsecheck` from a monitor payload.
 */
internal fun validateMonitorPayloadBeforeSend(payload: JSONObject): String? {
    validateMonitorInput(payload)?.let { return it }
    payload.remove("responsecheck")
    return null
}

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
    if (type == "globalping") {
        val location = json.str("location").trim()
        if (location.isBlank()) return "Globalping location is required."
        if (location.contains(',')) return "Use a single Globalping location."
    }
    if (type == "mongodb" && json.str("databaseQuery").isNotBlank() && !isValidJson(json.str("databaseQuery"))) {
        return "Invalid JSON in database query."
    }
    if (type == "system-service") {
        val serviceName = json.str("system_service_name").trim()
        if (serviceName.isNotEmpty() && !Regex("^[A-Za-z0-9._\\-@]+$").matches(serviceName)) {
            return "Invalid service name. Use the internal service name with no spaces."
        }
    }
    if (type == "pm2") {
        val processName = json.str("system_service_name").trim()
        if (processName.isNotEmpty() && processName.any { it.code < 0x20 || it.code == 0x7f }) {
            return "Invalid PM2 process name."
        }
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
        val parsed = parseUrl(raw)
        if (parsed == null) {
            return "Invalid URL."
        }
        if (accepted.isNotEmpty() && parsed.first !in accepted) {
            return "Invalid URL scheme."
        }
    }
    if (type == "globalping") {
        validateGlobalping(json)?.let { return it }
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

private val globalpingDnsTypes = setOf(
    "A", "AAAA", "ANY", "CNAME", "DNSKEY", "DS", "HTTPS", "MX",
    "NS", "NSEC", "PTR", "RRSIG", "SOA", "SRV", "SVCB", "TXT",
)

private fun validateGlobalping(json: JSONObject): String? {
    val subtype = json.str("subtype", "ping").trim().lowercase()
    val protocol = json.str("protocol").trim().uppercase()
    when (subtype) {
        "ping" -> if (protocol.isNotBlank() && protocol !in setOf("ICMP", "TCP")) {
            return "Invalid Globalping protocol."
        }
        "dns" -> if (protocol.isNotBlank() && protocol !in setOf("UDP", "TCP")) {
            return "Invalid Globalping protocol."
        }
        "http" -> if (protocol.isNotBlank() && protocol != "HTTP2") {
            return "Invalid Globalping protocol."
        }
        else -> return "Invalid Globalping subtype."
    }
    if (subtype == "dns" || (subtype == "ping" && protocol == "TCP")) {
        val rawPort = json.str("port").trim()
        if (rawPort.isNotEmpty()) {
            val port = rawPort.toIntOrNull()
            if (port == null || port !in 0..65535) {
                return "Port must be between 0 and 65535."
            }
        }
    }
    if (subtype == "http") {
        val method = json.str("method", "GET").trim().uppercase()
        if (method !in setOf("HEAD", "GET", "OPTIONS")) {
            return "Globalping HTTP method must be HEAD, GET or OPTIONS."
        }
        val auth = json.str("authMethod").trim()
        if (auth !in setOf("", "basic", "bearer", "oauth2-cc")) {
            return "Invalid Globalping authentication method."
        }
        if (auth == "oauth2-cc") {
            val oauthMethod = json.str("oauth_auth_method", "client_secret_basic")
            if (oauthMethod !in setOf("client_secret_basic", "client_secret_post")) {
                return "Invalid OAuth token auth method."
            }
            if (json.str("oauth_token_url").isBlank()) return "OAuth token URL is required."
            if (json.str("oauth_client_id").isBlank()) return "OAuth client ID is required."
            if (json.str("oauth_client_secret").isBlank()) return "OAuth client secret is required."
        }
        val responseCheck = json.str("responsecheck").trim()
        if (responseCheck !in setOf("", "keyword", "json-query")) {
            return "Invalid Globalping response check."
        }
        // The web editor does not mark the keyword input as required.
        if (responseCheck == "json-query") {
            if (json.str("jsonPath").isBlank()) return "JSON query is required."
            val operator = json.str("jsonPathOperator", "==")
            if (operator !in setOf("==", "!=", ">", ">=", "<", "<=", "contains")) {
                return "Invalid JSON query operator."
            }
            if (json.str("expectedValue").isBlank()) return "Expected value is required."
        }
    }
    if (subtype == "dns") {
        val recordType = json.str("dns_resolve_type", "A").trim().uppercase()
        if (recordType !in globalpingDnsTypes) {
            return "Invalid Globalping DNS record type."
        }
        val keyword = json.str("keyword")
        if (keyword.isNotBlank()) {
            try {
                Regex(keyword)
            } catch (_: Exception) {
                return "Invalid DNS record match regex."
            }
        }
    }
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
    } else if (type == "globalping" && json.str("subtype", "ping") == "ping") {
        val count = number("ping_count")
        if (count != null && count !in PING_COUNT_MIN.toDouble()..PING_COUNT_MAX.toDouble()) {
            return "Ping count must be between $PING_COUNT_MIN and $PING_COUNT_MAX."
        }
        if (timeout != null && timeout < 0) {
            return "Timeout cannot be negative."
        }
    } else if (timeout != null && timeout < 0) {
        return "Timeout cannot be negative."
    }
    if (type == "real-browser") {
        val delay = number("screenshot_delay")
        if (delay != null) {
            if (delay < 0) return "Screenshot delay must be a non-negative number."
            val effectiveInterval = interval ?: MonitorCatalog.defaultInterval(type).toDouble()
            // Half the interval, in milliseconds (interval is in seconds).
            val maxDelay = effectiveInterval * 500.0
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

/**
 * WHATWG-style URL check matching the browser validation used by Uptime Kuma:
 * host names may contain underscores, ports must fit 0..65535, and whitespace
 * or control characters are rejected.
 */
private fun parseUrl(raw: String): Pair<String, String>? {
    val value = raw.trim()
    if (value.isEmpty() || value.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f }) return null
    val separator = value.indexOf("://")
    if (separator <= 0) return null
    val scheme = value.substring(0, separator)
    if (!Regex("^[A-Za-z][A-Za-z0-9+.-]*$").matches(scheme)) return null
    val rest = value.substring(separator + 3)
    if (rest.isEmpty()) return null
    val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        .let { if (it < 0) rest.length else it }
    val authority = rest.substring(0, authorityEnd)
    if (authority.isEmpty()) return null
    val hostPort = authority.substringAfterLast('@')
    if (hostPort.isEmpty()) return null
    val host: String
    val port: String?
    if (hostPort.startsWith("[")) {
        val close = hostPort.indexOf(']')
        if (close <= 1) return null
        host = hostPort.substring(1, close)
        val tail = hostPort.substring(close + 1)
        port = when {
            tail.isEmpty() -> null
            tail.startsWith(":") -> tail.substring(1)
            else -> return null
        }
        if (!Regex("^[0-9A-Fa-f:.]+$").matches(host)) return null
    } else {
        val colon = hostPort.lastIndexOf(':')
        if (colon >= 0) {
            if (hostPort.indexOf(':') != colon) return null
            host = hostPort.substring(0, colon)
            port = hostPort.substring(colon + 1)
        } else {
            host = hostPort
            port = null
        }
        if (host.isEmpty()) return null
        if (!Regex("^[\\p{L}\\p{N}._-]+$").matches(host)) return null
    }
    if (port != null && port.isNotEmpty()) {
        if (!Regex("^\\d+$").matches(port)) return null
        val number = port.toIntOrNull() ?: return null
        if (number !in 0..65535) return null
    }
    return scheme.lowercase() to host
}

private fun acceptedSchemes(type: String): Set<String>? = when (type) {
    "http", "keyword", "json-query" -> setOf("http", "https")
    "websocket-upgrade" -> setOf("ws", "wss")
    "real-browser" -> emptySet()
    "mqtt" -> setOf("mqtt", "mqtts", "ws", "wss")
    else -> null
}

private class StrictJsonParser(private val text: String) {
    private var pos = 0

    fun parseDocument(requireObject: Boolean): Boolean {
        skipWhitespace()
        if (pos >= text.length) return false
        if (requireObject && text[pos] != '{') return false
        if (!parseValue(0)) return false
        skipWhitespace()
        return pos == text.length
    }

    private fun skipWhitespace() {
        while (pos < text.length && text[pos] in charArrayOf(' ', '\t', '\r', '\n')) {
            pos++
        }
    }

    private fun parseValue(depth: Int): Boolean {
        if (depth > 128 || pos >= text.length) return false
        return when (text[pos]) {
            '{' -> parseObject(depth + 1)
            '[' -> parseArray(depth + 1)
            '"' -> parseString()
            't' -> consumeLiteral("true")
            'f' -> consumeLiteral("false")
            'n' -> consumeLiteral("null")
            '-', in '0'..'9' -> parseNumber()
            else -> false
        }
    }

    private fun parseObject(depth: Int): Boolean {
        pos++ // '{'
        skipWhitespace()
        if (pos < text.length && text[pos] == '}') {
            pos++
            return true
        }
        while (true) {
            skipWhitespace()
            if (pos >= text.length || text[pos] != '"') return false
            if (!parseString()) return false
            skipWhitespace()
            if (pos >= text.length || text[pos] != ':') return false
            pos++
            skipWhitespace()
            if (!parseValue(depth)) return false
            skipWhitespace()
            if (pos >= text.length) return false
            when (text[pos]) {
                ',' -> pos++
                '}' -> {
                    pos++
                    return true
                }
                else -> return false
            }
        }
    }

    private fun parseArray(depth: Int): Boolean {
        pos++ // '['
        skipWhitespace()
        if (pos < text.length && text[pos] == ']') {
            pos++
            return true
        }
        while (true) {
            skipWhitespace()
            if (!parseValue(depth)) return false
            skipWhitespace()
            if (pos >= text.length) return false
            when (text[pos]) {
                ',' -> pos++
                ']' -> {
                    pos++
                    return true
                }
                else -> return false
            }
        }
    }

    private fun parseString(): Boolean {
        pos++ // opening '"'
        while (pos < text.length) {
            val ch = text[pos++]
            when {
                ch == '"' -> return true
                ch == '\\' -> {
                    if (pos >= text.length) return false
                    when (text[pos++]) {
                        '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
                        'u' -> {
                            if (pos + 4 > text.length) return false
                            repeat(4) {
                                val h = text[pos++]
                                if (h !in '0'..'9' && h !in 'a'..'f' && h !in 'A'..'F') return false
                            }
                        }
                        else -> return false
                    }
                }
                ch.code < 0x20 -> return false
            }
        }
        return false
    }

    private fun parseNumber(): Boolean {
        if (text[pos] == '-') {
            pos++
            if (pos >= text.length) return false
        }
        if (text[pos] == '0') {
            pos++
        } else if (text[pos] in '1'..'9') {
            while (pos < text.length && text[pos] in '0'..'9') pos++
        } else {
            return false
        }
        if (pos < text.length && text[pos] == '.') {
            pos++
            if (pos >= text.length || text[pos] !in '0'..'9') return false
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
            pos++
            if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
            if (pos >= text.length || text[pos] !in '0'..'9') return false
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        return true
    }

    private fun consumeLiteral(literal: String): Boolean {
        if (!text.regionMatches(pos, literal, 0, literal.length)) return false
        pos += literal.length
        return true
    }
}

internal fun isValidJson(raw: String): Boolean = StrictJsonParser(raw).parseDocument(requireObject = false)

internal fun isValidJsonObject(raw: String): Boolean = StrictJsonParser(raw).parseDocument(requireObject = true)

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
