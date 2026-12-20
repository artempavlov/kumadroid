package org.kumadroid.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/*
 * Non-secret monitor drafts are persisted across process death. Values that
 * may contain credentials are stripped with a conservative key policy and
 * rehydrated from the server/base draft (or defaults for a new monitor).
 */

private val monitorSensitiveKeys = setOf(
    "basic_auth_pass",
    "bearer_token",
    "oauth_client_secret",
    "tlsCa",
    "tlsCert",
    "tlsKey",
    "headers",
    "body",
    "grpcMetadata",
    "grpcBody",
    "mqttPassword",
    "rabbitmqPassword",
    "radiusPassword",
    "radiusSecret",
    "sshPassword",
    "sshPrivateKey",
    "sshPassphrase",
    "gamedigToken",
    "pushToken",
    "databaseConnectionString",
    "accessKeyId",
)

private val monitorSaslSecretKeys = setOf(
    "password",
    "accessKeyId",
    "secretAccessKey",
    "sessionToken",
)

private val monitorUrlKeys = setOf("url", "grpcUrl")

private fun isSensitiveMonitorKey(key: String): Boolean {
    if (key in monitorSensitiveKeys) return true
    val lower = key.lowercase(Locale.US)
    if (lower == "body" || lower == "headers" || lower == "grpcbody" || lower == "grpcmetadata") {
        return true
    }
    if (lower.contains("password") || lower.contains("passphrase") ||
        lower.contains("secret") || lower.contains("privatekey") ||
        lower.contains("private_key") || lower.contains("connectionstring") ||
        lower.contains("connection_string")
    ) {
        return true
    }
    if (lower.endsWith("token") || lower.startsWith("token_")) return true
    return false
}

/** URLs containing credentials, queries or fragments are not persisted. */
internal fun isSensitiveMonitorUrl(raw: String): Boolean {
    val value = raw.trim()
    if (value.isEmpty()) return false
    val schemeEnd = value.indexOf("://")
    val rest = if (schemeEnd >= 0) value.substring(schemeEnd + 3) else value
    if (rest.contains('@') || rest.contains('?') || rest.contains('#')) return true
    return false
}

internal fun sanitizeMonitorDraft(draft: JSONObject): JSONObject {
    val out = JSONObject(draft.toString())
    val keys = mutableListOf<String>()
    val iterator = out.keys()
    while (iterator.hasNext()) keys.add(iterator.next())
    for (key in keys) {
        val value = out.opt(key)
        if (isSensitiveMonitorKey(key)) {
            out.remove(key)
            continue
        }
        if (key in monitorUrlKeys && value is String && isSensitiveMonitorUrl(value)) {
            out.remove(key)
        }
    }
    val sasl = out.optJSONObject("kafkaProducerSaslOptions")
    if (sasl != null) {
        val cleaned = JSONObject()
        val saslKeys = sasl.keys()
        while (saslKeys.hasNext()) {
            val key = saslKeys.next()
            if (key !in monitorSaslSecretKeys) cleaned.put(key, sasl.get(key))
        }
        out.put("kafkaProducerSaslOptions", cleaned)
    }
    return out
}

/**
 * Applies a persisted non-secret draft over the freshly loaded base. Base
 * secret fields stay intact unless the saved value is non-secret; nested
 * Kafka SASL credentials are preserved while its non-secret options restore.
 */
internal fun restoreMonitorDraft(base: JSONObject, savedDraft: JSONObject): JSONObject {
    val out = JSONObject(base.toString())
    val savedKeys = savedDraft.keys()
    while (savedKeys.hasNext()) {
        val key = savedKeys.next()
        if (key == "kafkaProducerSaslOptions") continue
        if (isSensitiveMonitorKey(key)) continue
        val value = savedDraft.opt(key)
        if (key in monitorUrlKeys && value is String && isSensitiveMonitorUrl(value)) continue
        out.put(key, savedDraft.get(key))
    }
    val baseSasl = base.optJSONObject("kafkaProducerSaslOptions")
    val savedSasl = savedDraft.optJSONObject("kafkaProducerSaslOptions")
    if (baseSasl != null || savedSasl != null) {
        val merged = JSONObject((baseSasl ?: JSONObject()).toString())
        if (savedSasl != null) {
            val keys = savedSasl.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key in monitorSaslSecretKeys) continue
                merged.put(key, savedSasl.get(key))
            }
        }
        out.put("kafkaProducerSaslOptions", merged)
    }
    return out
}
