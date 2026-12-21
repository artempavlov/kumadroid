package org.kumadroid.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kumadroid.app.data.Beat
import org.kumadroid.app.data.MonitorCatalog
import org.kumadroid.app.data.MonitorTag
import org.kumadroid.app.data.buildStatusPageApiUrl
import org.kumadroid.app.data.decryptSecretPayload
import org.kumadroid.app.data.diffMonitorTags
import org.kumadroid.app.data.encryptSecretPayload
import org.kumadroid.app.data.formatKumaTimestamp
import org.kumadroid.app.data.isValidJson
import org.kumadroid.app.data.isValidJsonObject
import org.kumadroid.app.data.mergeLoadedImportantBeats
import org.kumadroid.app.data.validateMonitorInput
import org.kumadroid.app.ui.formatMonitorTimeout
import org.kumadroid.app.ui.isSvgImageBytes
import org.kumadroid.app.ui.validateAndNormalizeGuidedNotification
import java.time.ZoneId
import javax.crypto.KeyGenerator

class ExhaustiveAuditRegressionTest {

    @Test
    fun `secret payload encryption uses provider-generated IV and round-trips`() {
        val generator = KeyGenerator.getInstance("AES").apply { init(256) }
        val key = generator.generateKey()

        val first = encryptSecretPayload("jwt-session-token-123", key)
        val second = encryptSecretPayload("jwt-session-token-123", key)
        assertNotNull(first)
        assertNotNull(second)
        // Randomized IVs must differ between encryptions of identical plaintext.
        assertFalse(first!!.contentEquals(second!!))
        assertEquals("jwt-session-token-123", decryptSecretPayload(first, key))
        assertEquals("jwt-session-token-123", decryptSecretPayload(second, key))

        // Truncated or tampered payloads fail cleanly.
        assertNull(decryptSecretPayload(ByteArray(12), key))
        val tampered = first.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        assertThrows(Exception::class.java) { decryptSecretPayload(tampered, key) }
    }

    @Test
    fun `strict JSON validation rejects unquoted strings and non-standard syntax`() {
        assertTrue(isValidJson("""{"ok":true,"n":-12.5e+2,"arr":[null,false,"hi\u0020\"\\"]}"""))
        assertTrue(isValidJson("true"))
        assertTrue(isValidJson("0"))
        assertTrue(isValidJson("\"quoted\""))
        assertTrue(isValidJsonObject("""{"Authorization":"Bearer token"}"""))

        for (invalid in listOf(
            "hello",
            "not valid json",
            "findAll",
            "{a: 1}",
            "{'a': 1}",
            """{"a": 1,}""",
            "[1, 2,]",
            "01",
            ".5",
            """{"a": 1} trailing""",
            "",
            "   ",
        )) {
            assertFalse("expected invalid JSON: $invalid", isValidJson(invalid))
        }
        assertFalse(isValidJsonObject("[1, 2]"))
        assertFalse(isValidJsonObject("{Authorization: Bearer}"))

        val http = MonitorCatalog.defaultFor("http").put("url", "https://example.com")
        assertEquals(
            "Body must be valid JSON.",
            validateMonitorInput(JSONObject(http.toString()).put("body", "not valid json")),
        )
        assertEquals(
            "Headers must be a valid JSON object.",
            validateMonitorInput(JSONObject(http.toString()).put("headers", "{Authorization: Bearer}")),
        )
        val mongo = MonitorCatalog.defaultFor("mongodb").put("databaseQuery", "findAll")
        assertEquals("Invalid JSON in database query.", validateMonitorInput(mongo))
    }

    @Test
    fun `system service and pm2 names match server validation rules`() {
        val svc = MonitorCatalog.defaultFor("system-service").put("system_service_name", "nginx.service")
        assertNull(validateMonitorInput(svc))
        assertNull(validateMonitorInput(JSONObject(svc.toString()).put("system_service_name", "user@1000.service")))
        assertEquals(
            "Invalid service name. Use the internal service name with no spaces.",
            validateMonitorInput(JSONObject(svc.toString()).put("system_service_name", "bad service")),
        )

        val pm2 = MonitorCatalog.defaultFor("pm2").put("system_service_name", "worker 1")
        assertNull(validateMonitorInput(pm2))
        assertEquals(
            "Invalid PM2 process name.",
            validateMonitorInput(JSONObject(pm2.toString()).put("system_service_name", "worker\u0007")),
        )
    }

    @Test
    fun `monitor tag diff preserves multiple values for the same tag id`() {
        fun tag(id: Long, value: String) = MonitorTag(JSONObject().put("tag_id", id).put("value", value))

        val oldTags = listOf(tag(1, "prod"), tag(1, "eu"), tag(2, "web"))
        val unchanged = diffMonitorTags(oldTags, listOf(tag(1, "prod"), tag(1, "eu"), tag(2, "web")))
        assertTrue(unchanged.toDelete.isEmpty())
        assertTrue(unchanged.toAdd.isEmpty())

        val updated = diffMonitorTags(oldTags, listOf(tag(1, "prod"), tag(1, "us"), tag(3, "")))
        assertEquals(listOf(1L to "eu", 2L to "web"), updated.toDelete)
        assertEquals(listOf(1L to "us", 3L to ""), updated.toAdd)

        val deduped = diffMonitorTags(listOf(tag(1, "prod"), tag(1, "prod")), emptyList())
        assertEquals(listOf(1L to "prod"), deduped.toDelete)
    }

    @Test
    fun `status page API URL encodes slug as a single path segment`() {
        assertEquals(
            "https://kuma.example.com/api/status-page/my-page",
            buildStatusPageApiUrl("https://kuma.example.com", "my-page").toString(),
        )
        assertEquals(
            "https://kuma.example.com/api/status-page/heartbeat/my-page",
            buildStatusPageApiUrl("https://kuma.example.com", "my-page", heartbeat = true).toString(),
        )
        val traversal = buildStatusPageApiUrl("https://kuma.example.com", "../admin?x=1#y")
        assertEquals(listOf("api", "status-page", "../admin?x=1#y"), traversal.pathSegments)
        assertNull(traversal.query)
        assertNull(traversal.fragment)
    }

    @Test
    fun `loaded important beats keep live beats that arrived during fetch`() {
        fun beat(time: String, msg: String) = Beat(
            JSONObject()
                .put("monitorID", 7)
                .put("status", 0)
                .put("time", time)
                .put("msg", msg)
                .put("important", true),
        )
        val staleBefore = beat("2026-12-20T10:00:00Z", "stale")
        val liveDuringFetch = beat("2026-12-20T12:05:00Z", "live-new")
        val serverRow = beat("2026-12-20T12:00:00Z", "server")

        val merged = mergeLoadedImportantBeats(
            before = listOf(staleBefore),
            current = listOf(liveDuringFetch, staleBefore),
            loaded = listOf(serverRow),
        )
        assertEquals(listOf("live-new", "server"), merged.map { it.msg })
    }

    @Test
    fun `guided notification validation trims single-line fields and enforces valid URLs`() {
        val discord = JSONObject().put("discordWebhookUrl", "  https://discord.com/api/webhooks/1/abc  ")
        val normalized = validateAndNormalizeGuidedNotification("discord", discord)
        assertEquals("https://discord.com/api/webhooks/1/abc", normalized.getString("discordWebhookUrl"))

        assertThrows(IllegalArgumentException::class.java) {
            validateAndNormalizeGuidedNotification("discord", JSONObject().put("discordWebhookUrl", "https://"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateAndNormalizeGuidedNotification("discord", JSONObject().put("discordWebhookUrl", "https://bad host/hook"))
        }

        val smtp = JSONObject()
            .put("smtpHost", " mail.example.com ")
            .put("smtpFrom", " alerts@example.com ")
            .put("smtpBCC", " ops@example.com ")
            .put("smtpDkimPrivateKey", "  -----BEGIN KEY-----\nline\n-----END KEY-----  ")
        val normalizedSmtp = validateAndNormalizeGuidedNotification("smtp", smtp)
        assertEquals("mail.example.com", normalizedSmtp.getString("smtpHost"))
        assertEquals("alerts@example.com", normalizedSmtp.getString("smtpFrom"))
        assertEquals("ops@example.com", normalizedSmtp.getString("smtpBCC"))
        // Multiline fields must not be trimmed or altered.
        assertEquals("  -----BEGIN KEY-----\nline\n-----END KEY-----  ", normalizedSmtp.getString("smtpDkimPrivateKey"))

        assertThrows(IllegalArgumentException::class.java) {
            validateAndNormalizeGuidedNotification(
                "smtp",
                JSONObject().put("smtpHost", "mail.example.com").put("smtpFrom", "a@example.com"),
            )
        }
    }

    @Test
    fun `timestamps with spaces before offsets parse cleanly`() {
        val utc = ZoneId.of("UTC")
        assertEquals("Dec 20, 2026 07:00", formatKumaTimestamp("2026-12-20 10:00:00 +03:00", utc))
        assertEquals("Dec 20, 2026 07:00", formatKumaTimestamp("2026-12-20 10:00:00 +03", utc))
        val beat = Beat(JSONObject().put("time", "2026-12-20 10:00:00 +00:00"))
        val iso = Beat(JSONObject().put("time", "2026-12-20T10:00:00Z"))
        assertEquals(iso.timeMillis, beat.timeMillis)
    }

    @Test
    fun `monitor timeout formatting preserves decimals and disabled state`() {
        assertEquals("Disabled", formatMonitorTimeout(JSONObject().put("timeout", 0)))
        assertEquals("48s", formatMonitorTimeout(JSONObject().put("timeout", 48)))
        assertEquals("2.5s", formatMonitorTimeout(JSONObject().put("timeout", 2.5)))
        assertEquals("0.5s", formatMonitorTimeout(JSONObject().put("timeout", 0.5)))
        assertEquals("48s", formatMonitorTimeout(JSONObject()))
    }

    @Test
    fun `svg detection handles xml prologs and ignores png bytes`() {
        assertTrue(isSvgImageBytes("/upload/logo", """<?xml version="1.0" encoding="UTF-8"?><svg xmlns="http://www.w3.org/2000/svg"/>""".toByteArray()))
        assertTrue(isSvgImageBytes("/upload/logo", "<svg/>".toByteArray()))
        assertTrue(isSvgImageBytes("/icon.svg?v=1", byteArrayOf(0, 1, 2)))
        assertFalse(isSvgImageBytes("/upload/logo", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))
    }
}
