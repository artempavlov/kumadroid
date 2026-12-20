package org.kumadroid.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kumadroid.app.data.MonitorCatalog
import org.kumadroid.app.data.formatKumaTimestamp
import org.kumadroid.app.data.normalizeNotification
import org.kumadroid.app.data.validateMonitorInput
import org.kumadroid.app.data.validateStatusPageLogo
import org.kumadroid.app.ui.formatApiKeyExpiryForDisplay
import org.kumadroid.app.ui.formatLikeTemplate
import org.kumadroid.app.ui.formatMaintenanceTime
import org.kumadroid.app.ui.formatWithZoneOffset
import org.kumadroid.app.ui.normalizeDate
import org.kumadroid.app.ui.parseMaintenanceDate
import org.kumadroid.app.ui.parseTime
import org.kumadroid.app.ui.parseTimeValue
import java.time.LocalDateTime
import java.time.ZoneId

class AuditFixesTest {

    @Test
    fun `timestamps are converted from UTC to the requested zone`() {
        val utc = ZoneId.of("UTC")
        val moscow = ZoneId.of("Europe/Moscow")
        assertEquals("Dec 20, 2026 10:59", formatKumaTimestamp("2026-12-20 10:59:00", utc))
        assertEquals("Dec 20, 2026 13:59", formatKumaTimestamp("2026-12-20 10:59:00", moscow))
        assertEquals(
            "Dec 20, 2026 07:00",
            formatKumaTimestamp("2026-12-20T10:00:00+03:00", utc),
        )
        assertEquals(
            "Dec 20, 2026 07:00",
            formatKumaTimestamp("2026-12-20T10:00:00+03", utc),
        )
        assertEquals("not-a-date", formatKumaTimestamp("not-a-date", utc))
    }

    @Test
    fun `status page logo validation restricts schemes and data URLs`() {
        val server = "https://kuma.example.com"
        assertNull(validateStatusPageLogo(server, ""))
        assertNull(validateStatusPageLogo(server, " /logo.png "))
        assertNull(validateStatusPageLogo(server, "https://cdn.example.com/logo.png"))
        assertNull(validateStatusPageLogo(server, "data:image/png;base64,iVBORw0KGgo="))
        assertNotNull(validateStatusPageLogo(server, "http://cdn.example.com/logo.png"))
        assertNotNull(validateStatusPageLogo(server, "javascript:alert(1)"))
        assertNotNull(validateStatusPageLogo(server, "data:image/svg+xml;base64,PHN2Zy8+"))
        assertNotNull(validateStatusPageLogo(server, "data:image/png;base64,"))
        assertNotNull(validateStatusPageLogo(server, "data:image/png;base64,%%%"))
        assertNotNull(validateStatusPageLogo(server, "DATA:image/png;base64,iVBORw0KGgo="))
        assertNull(validateStatusPageLogo(server, "//cdn.example.com/logo.png"))
    }

    @Test
    fun `notification normalization keeps server metadata over stale config metadata`() {
        val config = JSONObject()
            .put("id", 99)
            .put("name", "Stale name")
            .put("type", "smtp")
            .put("active", true)
            .put("isDefault", false)
            .put("is_default", false)
            .put("applyExisting", true)
            .put("webhookUrl", "https://discord.example/hook")
            .put("discordUseMessageTemplate", true)
        val raw = JSONObject()
            .put("id", 7)
            .put("user_id", 2)
            .put("name", "Discord")
            .put("type", "discord")
            .put("active", false)
            .put("isDefault", true)
            .put("config", config.toString())

        val normalized = normalizeNotification(raw)

        assertEquals(7L, normalized.getLong("id"))
        assertEquals(2L, normalized.getLong("user_id"))
        assertEquals("Discord", normalized.getString("name"))
        assertEquals("discord", normalized.getString("type"))
        assertFalse(normalized.getBoolean("active"))
        assertTrue(normalized.getBoolean("isDefault"))
        assertFalse(normalized.getBoolean("applyExisting"))
        assertFalse(normalized.has("config"))
        assertFalse(normalized.has("is_default"))
        assertEquals("https://discord.example/hook", normalized.getString("webhookUrl"))
        assertTrue(normalized.getBoolean("discordUseMessageTemplate"))

        val noActive = normalizeNotification(
            JSONObject()
                .put("id", 8)
                .put("config", JSONObject().put("active", false).put("webhookUrl", "x").toString()),
        )
        assertTrue(noActive.getBoolean("active"))
        assertFalse(noActive.has("config"))
    }

    @Test
    fun `api key expiry display converts server timezone and flags unknown zones`() {
        assertEquals(
            "2027-12-31 18:30 (server time; timezone unknown)",
            formatApiKeyExpiryForDisplay("2027-12-31 18:30", serverZone = null),
        )
        assertEquals(
            "2027-12-31 20:30:00 (Europe/Moscow)",
            formatApiKeyExpiryForDisplay(
                "2027-12-31 22:30",
                serverZone = ZoneId.of("Asia/Yekaterinburg"),
                deviceZone = ZoneId.of("Europe/Moscow"),
            ),
        )
        assertEquals(
            "bad (server time)",
            formatApiKeyExpiryForDisplay("bad", ZoneId.of("UTC"), ZoneId.of("UTC")),
        )
    }

    @Test
    fun `accepted status codes reject invalid syntax and ranges`() {
        fun http(vararg codes: String) = JSONObject()
            .put("type", "http")
            .put("url", "https://example.com")
            .put("accepted_statuscodes", JSONArray().apply { codes.forEach { put(it) } })

        assertNull(validateMonitorInput(http("200-299")))
        assertEquals("Accepted status codes cannot contain empty values.", validateMonitorInput(http("")))
        assertEquals("Invalid accepted status code: abc.", validateMonitorInput(http("abc")))
        assertEquals("HTTP status codes must be between 100 and 599.", validateMonitorInput(http("99")))
        assertEquals("HTTP status codes must be between 100 and 599.", validateMonitorInput(http("600")))
        assertEquals("Status code range 300-200 is reversed.", validateMonitorInput(http("300-200")))
        assertEquals("Invalid accepted status code: 200-250-300.", validateMonitorInput(http("200-250-300")))

        val websocket = JSONObject()
            .put("type", "websocket-upgrade")
            .put("url", "wss://example.com")
            .put("accepted_statuscodes", JSONArray().put("1000-1015"))
        assertNull(validateMonitorInput(websocket))
        websocket.put("accepted_statuscodes", JSONArray().put("999"))
        assertEquals("WebSocket status codes must be between 1000 and 4999.", validateMonitorInput(websocket))
        websocket.put("accepted_statuscodes", JSONArray().put("5000"))
        assertEquals("WebSocket status codes must be between 1000 and 4999.", validateMonitorInput(websocket))
    }

    @Test
    fun `monitor numeric bounds match the server`() {
        val http = MonitorCatalog.defaultFor("http").put("url", "https://example.com")
        assertNull(validateMonitorInput(JSONObject(http.toString()).put("interval", 1)))
        assertNull(validateMonitorInput(JSONObject(http.toString()).put("timeout", 0)))
        assertNull(validateMonitorInput(JSONObject(http.toString()).put("timeout", 0.1)))
        assertNull(validateMonitorInput(JSONObject(http.toString()).put("timeout", "0.1")))
        assertEquals("Timeout cannot be negative.", validateMonitorInput(JSONObject(http.toString()).put("timeout", -0.1)))
        assertEquals("Interval must be at least 1 second.", validateMonitorInput(JSONObject(http.toString()).put("interval", 0)))
        assertEquals(
            "Retry interval must be at least 1 second.",
            validateMonitorInput(JSONObject(http.toString()).put("retryInterval", 0)),
        )
        assertEquals(
            "Response max length must be between 0 and 1048576 bytes.",
            validateMonitorInput(JSONObject(http.toString()).put("responseMaxLength", 1048577)),
        )
        assertNull(validateMonitorInput(JSONObject(http.toString()).put("responseMaxLength", 1048576)))

        val ping = MonitorCatalog.defaultFor("ping")
        assertNull(validateMonitorInput(JSONObject(ping.toString()).put("timeout", 1.4).put("ping_per_request_timeout", 1)))
        assertEquals(
            "Timeout must be between 1 and 300 seconds.",
            validateMonitorInput(JSONObject(ping.toString()).put("timeout", 0.4)),
        )
        assertNull(validateMonitorInput(JSONObject(ping.toString()).put("timeout", 300.4)))
        assertEquals(
            "Timeout must be between 1 and 300 seconds.",
            validateMonitorInput(JSONObject(ping.toString()).put("timeout", 300.6)),
        )
        assertEquals(
            "Packet size must be between 1 and 65500.",
            validateMonitorInput(JSONObject(ping.toString()).put("packetSize", 0)),
        )
        assertNull(validateMonitorInput(JSONObject(ping.toString()).put("packetSize", 65500)))
        assertEquals(
            "Ping count must be between 1 and 100.",
            validateMonitorInput(JSONObject(ping.toString()).put("ping_count", 101)),
        )
        assertEquals(
            "Per-request timeout must be between 1 and 60 seconds.",
            validateMonitorInput(JSONObject(ping.toString()).put("ping_per_request_timeout", 61)),
        )
        assertEquals(
            "Timeout cannot be shorter than the per-request timeout.",
            validateMonitorInput(JSONObject(ping.toString()).put("timeout", 4).put("ping_per_request_timeout", 5)),
        )

        val browser = MonitorCatalog.defaultFor("real-browser")
            .put("url", "https://example.com")
            .put("interval", 1)
        assertNull(validateMonitorInput(JSONObject(browser.toString()).put("screenshot_delay", 0)))
        assertNull(validateMonitorInput(JSONObject(browser.toString()).put("screenshot_delay", 499)))
        assertEquals(
            "Screenshot delay must be less than 500 ms for this interval.",
            validateMonitorInput(JSONObject(browser.toString()).put("screenshot_delay", 500)),
        )
        assertEquals(
            "Screenshot delay must be a non-negative number.",
            validateMonitorInput(JSONObject(browser.toString()).put("screenshot_delay", -1)),
        )
    }

    @Test
    fun `radius monitor requires all connection fields`() {
        val radius = JSONObject()
            .put("type", "radius")
            .put("radiusUsername", "user")
            .put("radiusPassword", "pass")
            .put("radiusSecret", "secret")
            .put("radiusCalledStationId", "called")
            .put("radiusCallingStationId", "calling")
        assertNull(validateMonitorInput(radius))
        for ((field, message) in listOf(
            "radiusUsername" to "RADIUS username is required.",
            "radiusPassword" to "RADIUS password is required.",
            "radiusSecret" to "RADIUS secret is required.",
            "radiusCalledStationId" to "Called station ID is required.",
            "radiusCallingStationId" to "Calling station ID is required.",
        )) {
            val missing = JSONObject(radius.toString()).put(field, "")
            assertEquals(message, validateMonitorInput(missing))
        }
    }

    @Test
    fun `maintenance date and time helpers preserve precision offset and timezone`() {
        assertEquals("2026-12-20T10:00:00.123+03:00", normalizeDate(" 2026-12-20 10:00:00.123+03:00 "))
        assertEquals("", normalizeDate("null"))
        assertEquals("", normalizeDate(null))

        assertEquals(2, parseTime("02:05")?.getInt("hours"))
        assertEquals(5, parseTime("2:05")?.getInt("minutes"))
        assertNull(parseTime(""))
        assertNull(parseTime("24:00"))
        assertNull(parseTime("02:5"))
        assertNull(parseTime("02:60"))
        assertNull(parseTimeValue("bad"))

        val local = LocalDateTime.of(2026, 12, 21, 11, 30, 0)
        assertEquals(
            "2026-12-21T11:30:00.123+03:00",
            formatLikeTemplate("2026-12-20T10:00:00.123+03:00", local),
        )
        assertEquals(
            "2026-12-21T11:30+03:00",
            formatLikeTemplate("2026-12-20T10:00+03:00", local),
        )
        assertEquals(
            "2026-12-21T11:30:45Z",
            formatLikeTemplate("2026-12-20T10:00:45Z", local),
        )
        assertEquals(
            "2026-12-21T11:30+05:00",
            formatWithZoneOffset(local, ZoneId.of("Asia/Yekaterinburg")),
        )

        val naive = parseMaintenanceDate("2026-12-20T10:00", ZoneId.of("Asia/Yekaterinburg"))
        assertNull(naive.second)
        assertEquals("2026-12-20T10:00+05:00", naive.first.toString())
        val explicit = parseMaintenanceDate("2026-12-20T10:00Z", null)
        assertNull(explicit.second)
        assertEquals("2026-12-20T10:00Z", explicit.first.toString())
        val noZone = parseMaintenanceDate("2026-12-20T10:00", null)
        assertNull(noZone.first)
        assertNotNull(noZone.second)
        val invalid = parseMaintenanceDate("2026-13-40T10:00", ZoneId.of("UTC"))
        assertNull(invalid.first)
        assertNotNull(invalid.second)

        assertEquals("", formatMaintenanceTime(null))
        assertEquals("", formatMaintenanceTime(JSONObject().put("hours", 25).put("minutes", 0)))
        assertEquals("02:05", formatMaintenanceTime(JSONObject().put("hours", 2).put("minutes", 5)))
    }
}
