package org.kumadroid.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kumadroid.app.data.Beat
import org.kumadroid.app.data.KumaException
import org.kumadroid.app.data.KumaSocket
import org.kumadroid.app.data.KumaStatus
import org.kumadroid.app.data.MonitorCatalog
import org.kumadroid.app.data.chromeTestMessage
import org.kumadroid.app.data.normalizeServerUrl
import org.kumadroid.app.data.resolveImageUrl
import org.kumadroid.app.data.runtimeLabel
import org.kumadroid.app.data.sameServerUrl
import org.kumadroid.app.ui.STATUS_PAGE_ALL_DOWN
import org.kumadroid.app.ui.STATUS_PAGE_ALL_UP
import org.kumadroid.app.ui.STATUS_PAGE_PARTIAL_DOWN
import org.kumadroid.app.ui.certificateExpiryStatus
import org.kumadroid.app.ui.formatApiKeyExpiryForServer
import org.kumadroid.app.ui.formatMaintenanceTime
import org.kumadroid.app.ui.humanInterval
import org.kumadroid.app.ui.isValidApiKeyExpiry
import org.kumadroid.app.ui.isValidRemoteBrowserUrl
import org.kumadroid.app.ui.maintenanceScheduleLines
import org.kumadroid.app.ui.mergeMonitorBeatsForPeriod
import org.kumadroid.app.ui.mergeMonitorEventsForDisplay
import org.kumadroid.app.ui.normalizeNotificationNumbers
import org.kumadroid.app.ui.overallStatusFromHeartbeats
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class UiHelpersTest {

    @Test
    fun `runtime label combines platform and architecture`() {
        val raw = JSONObject()
            .put("runtime", JSONObject().put("platform", "linux").put("arch", "x64"))
        assertEquals("linux/x64", runtimeLabel(raw))
    }

    @Test
    fun `runtime label is empty when the server omits runtime`() {
        assertEquals("", runtimeLabel(JSONObject()))
        assertEquals("", runtimeLabel(JSONObject().put("runtime", JSONObject.NULL)))
    }

    @Test
    fun `chrome test unwraps the i18n message object`() {
        val msg = JSONObject()
            .put("key", "foundChromiumVersion")
            .put("values", JSONArray().put("Chromium 120.0"))
        assertEquals("Chromium 120.0", chromeTestMessage(msg))
    }

    @Test
    fun `chrome test keeps a plain string message`() {
        assertEquals("Chrome works", chromeTestMessage("Chrome works"))
        assertEquals("Chrome test passed", chromeTestMessage(null))
    }

    @Test
    fun `ip family options use the values expected by uptime kuma`() {
        assertEquals(listOf("", "ipv4", "ipv6"), MonitorCatalog.ipFamilyOptions.map { it.first })
    }

    @Test
    fun `remote browser URL validator accepts only WebSocket endpoints`() {
        assertTrue(isValidRemoteBrowserUrl("ws://chrome:3000"))
        assertTrue(isValidRemoteBrowserUrl("wss://chrome.browserless.io?token=abc"))
        assertFalse(isValidRemoteBrowserUrl("http://chrome:3000/playwright"))
        assertFalse(isValidRemoteBrowserUrl("https://browser.example.com"))
        assertFalse(isValidRemoteBrowserUrl("ftp://chrome:3000"))
        assertFalse(isValidRemoteBrowserUrl("ws://"))
        assertFalse(isValidRemoteBrowserUrl(""))
    }

    @Test
    fun `server URL validator normalizes HTTPS and rejects unsafe URLs`() {
        assertEquals("https://kuma.example.com", normalizeServerUrl("  kuma.example.com  "))
        assertEquals("https://kuma.example.com", normalizeServerUrl("https://kuma.example.com/"))
        assertEquals(
            "https://kuma.example.com:8443/kuma",
            normalizeServerUrl("HTTPS://kuma.example.com:8443/kuma/"),
        )
        assertThrows(IllegalArgumentException::class.java) { normalizeServerUrl("") }
        assertThrows(IllegalArgumentException::class.java) { normalizeServerUrl("https://") }
        assertThrows(IllegalArgumentException::class.java) { normalizeServerUrl("http://kuma.example.com") }
        assertThrows(IllegalArgumentException::class.java) { normalizeServerUrl("https://user:pass@kuma.example.com") }
        assertThrows(IllegalArgumentException::class.java) { normalizeServerUrl("https://kuma.example.com/?next=/") }
    }

    @Test
    fun `image URL resolver allows relative paths and absolute HTTPS only`() {
        assertEquals(
            "https://kuma.example.com/logo.png",
            resolveImageUrl("https://kuma.example.com", "/logo.png").toString(),
        )
        assertEquals(
            "https://cdn.example.com/a.png",
            resolveImageUrl("https://kuma.example.com", "https://cdn.example.com/a.png").toString(),
        )
        assertThrows(KumaException::class.java) {
            resolveImageUrl("https://kuma.example.com", "http://cdn.example.com/a.png")
        }
        assertThrows(KumaException::class.java) {
            resolveImageUrl("https://kuma.example.com", "data:image/svg+xml,<svg/>")
        }
        assertThrows(KumaException::class.java) {
            resolveImageUrl("https://kuma.example.com", "https://user:pass@cdn.example.com/a.png")
        }
    }

    @Test
    fun `maintenance time formatting stays ASCII across non-Latin locales`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ar", "EG"))
            val formatted = formatMaintenanceTime(JSONObject().put("hours", 2).put("minutes", 5))
            assertEquals("02:05", formatted)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `websocket URL builder handles mixed-case schemes`() {
        val socket = KumaSocket(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        assertEquals(
            "wss://kuma.example.com/socket.io/?EIO=4&transport=websocket",
            socket.buildWebSocketUrl("HTTPS://kuma.example.com/"),
        )
        assertEquals(
            "wss://kuma.example.com/socket.io/?EIO=4&transport=websocket",
            socket.buildWebSocketUrl("kuma.example.com"),
        )
        assertNull(socket.buildWebSocketUrl("Http://192.168.1.5:3001/kuma/"))
        assertNull(socket.buildWebSocketUrl("ws://192.168.1.5:3001/kuma/"))
    }

    @Test
    fun `human interval shows up to two compact units`() {
        assertEquals("45s", humanInterval(45))
        assertEquals("1m", humanInterval(60))
        assertEquals("1h 1m", humanInterval(3660))
        assertEquals("1d 1h", humanInterval(90000))
        assertEquals("—", humanInterval(0))
    }

    @Test
    fun `notification numeric normalization removes blanks and converts digits`() {
        val raw = JSONObject()
            .put("type", "smtp")
            .put("port", "587")
            .put("timeout", "")
            .put("bad", "-")
            .put("max", 12)
            .put("nothing", JSONObject.NULL)

        val normalized = normalizeNotificationNumbers(raw, setOf("port", "timeout", "bad", "max", "nothing"))

        assertEquals(587, normalized.get("port"))
        assertFalse(normalized.has("timeout"))
        assertFalse(normalized.has("bad"))
        assertFalse(normalized.has("nothing"))
        assertEquals(12, normalized.get("max"))
        assertEquals("587", raw.getString("port"))
    }

    @Test
    fun `server URL comparison keeps path case sensitive`() {
        assertTrue(sameServerUrl("https://kuma.example.com/Path", "https://KUMA.example.com/Path/"))
        assertTrue(sameServerUrl("https://kuma.example.com:443/kuma", "https://kuma.example.com/kuma/"))
        assertFalse(sameServerUrl("https://kuma.example.com/Path", "https://kuma.example.com/path"))
        assertFalse(sameServerUrl("https://kuma.example.com:8443/kuma", "https://kuma.example.com/kuma"))
    }

    @Test
    fun `api key expiry accepts server datetime with optional seconds`() {
        assertTrue(isValidApiKeyExpiry(""))
        assertTrue(isValidApiKeyExpiry("2027-12-31 18:30"))
        assertTrue(isValidApiKeyExpiry("2027-12-31 18:30:15"))
        assertFalse(isValidApiKeyExpiry("2027-12-31"))
        assertFalse(isValidApiKeyExpiry("2027-02-30 10:00"))
        assertFalse(isValidApiKeyExpiry("2027-12-31 25:00"))
        assertEquals("2027-12-31 18:30:00", formatApiKeyExpiryForServer("2027-12-31 18:30"))
        assertEquals("2027-12-31 18:30:15", formatApiKeyExpiryForServer(" 2027-12-31 18:30:15 "))
        assertNull(formatApiKeyExpiryForServer(""))
        assertEquals(
            "2028-01-01 00:30:00",
            formatApiKeyExpiryForServer(
                "2027-12-31 22:30",
                serverZone = ZoneId.of("Asia/Yekaterinburg"),
                deviceZone = ZoneId.of("Europe/Moscow"),
            ),
        )
        assertEquals(
            "2027-12-31 20:30:00",
            formatApiKeyExpiryForServer(
                "2027-12-31 22:30",
                serverZone = ZoneId.of("Europe/Moscow"),
                deviceZone = ZoneId.of("Asia/Yekaterinburg"),
            ),
        )
    }

    @Test
    fun `certificate badge ignores monitors without certificate data`() {
        assertNull(
            certificateExpiryStatus(
                JSONObject().put("certExpiryDaysRemaining", "").put("validCert", false),
            ),
        )
        assertNull(certificateExpiryStatus(JSONObject()))

        val healthy = certificateExpiryStatus(
            JSONObject().put("certExpiryDaysRemaining", 30).put("validCert", true),
        )!!
        assertEquals("Certificate expires in 30 days", healthy.message)
        assertTrue(healthy.good)

        val expiringToday = certificateExpiryStatus(
            JSONObject().put("certExpiryDaysRemaining", 0).put("validCert", true),
        )!!
        assertEquals("Certificate expires today", expiringToday.message)
        assertFalse(expiringToday.good)

        val invalid = certificateExpiryStatus(
            JSONObject().put("certExpiryDaysRemaining", 30).put("validCert", false),
        )!!
        assertEquals("Certificate invalid", invalid.message)
        assertFalse(invalid.good)

        val expired = certificateExpiryStatus(
            JSONObject().put("certExpiryDaysRemaining", -1).put("validCert", true),
        )!!
        assertEquals("Certificate expired", expired.message)
        assertFalse(expired.good)
    }

    @Test
    fun `maintenance notice renders manual and timeslot schedules`() {
        val manual = JSONObject()
            .put("strategy", "manual")
            .put("dateRange", JSONArray().put("2026-12-20 10:00:00").put("2026-12-20 11:00:00"))
        assertEquals(listOf("Manual"), maintenanceScheduleLines(manual))

        val single = JSONObject()
            .put("strategy", "single")
            .put("timezone", "Asia/Yekaterinburg")
            .put("timezoneOffset", "+05:00")
            .put(
                "timeslotList",
                JSONArray().put(
                    JSONObject()
                        .put("startDate", "2026-12-20 02:00:00")
                        .put("endDate", "2026-12-20 03:00:00"),
                ),
            )
        assertEquals(
            listOf(
                "2026-12-20 02:00 – 2026-12-20 03:00",
                "UTC+05:00 Asia/Yekaterinburg",
            ),
            maintenanceScheduleLines(single),
        )

        val cron = JSONObject()
            .put("strategy", "cron")
            .put("timezone", "Europe/Moscow")
            .put("timezoneOffset", "+03:00")
            .put(
                "timeslotList",
                JSONArray().put(
                    JSONObject()
                        .put("startDate", "2026-12-20T02:00:00Z")
                        .put("endDate", "2026-12-20T02:30:00Z"),
                ),
            )
        assertEquals(
            listOf(
                "2026-12-20 05:00 – 2026-12-20 05:30",
                "UTC+03:00 Europe/Moscow",
            ),
            maintenanceScheduleLines(cron),
        )
        assertEquals(emptyList<String>(), maintenanceScheduleLines(JSONObject().put("strategy", "cron")))
    }

    @Test
    fun `overall status matches Uptime Kuma heartbeat rules`() {
        assertEquals(-1, overallStatusFromHeartbeats(emptyList()))
        assertEquals(STATUS_PAGE_ALL_UP, overallStatusFromHeartbeats(listOf(KumaStatus.UP, KumaStatus.UP)))
        assertEquals(
            STATUS_PAGE_PARTIAL_DOWN,
            overallStatusFromHeartbeats(listOf(KumaStatus.UP, KumaStatus.DOWN)),
        )
        assertEquals(STATUS_PAGE_ALL_DOWN, overallStatusFromHeartbeats(listOf(KumaStatus.DOWN)))
        assertEquals(STATUS_PAGE_ALL_DOWN, overallStatusFromHeartbeats(listOf(KumaStatus.PENDING)))
        assertEquals(
            STATUS_PAGE_PARTIAL_DOWN,
            overallStatusFromHeartbeats(listOf(KumaStatus.UP, KumaStatus.PENDING)),
        )
        assertEquals(
            KumaStatus.MAINTENANCE,
            overallStatusFromHeartbeats(listOf(KumaStatus.UP, KumaStatus.MAINTENANCE, KumaStatus.DOWN)),
        )
    }

    @Test
    fun `monitor detail drops live beats older than selected history period`() {
        val now = 1_800_000_000_000L
        fun beat(time: String, status: Int, msg: String) = Beat(
            JSONObject()
                .put("monitorID", 7)
                .put("time", time)
                .put("status", status)
                .put("msg", msg),
        )
        val history = beat(Instant.ofEpochMilli(now - 48 * 3_600_000L).toString(), 1, "server-history")
        val liveRecent = beat(Instant.ofEpochMilli(now - 2 * 3_600_000L).toString(), 0, "recent-live")
        val liveOld = beat(Instant.ofEpochMilli(now - 30 * 3_600_000L).toString(), 1, "stale-live")
        val merged = mergeMonitorBeatsForPeriod(
            history = listOf(history),
            live = listOf(liveRecent, liveOld),
            historyHours = 24,
            nowMillis = now,
        )
        assertEquals(listOf("server-history", "recent-live"), merged.map { it.msg })
    }

    @Test
    fun `monitor events filter live beats by the selected period and sort newest first`() {
        val now = 1_800_000_000_000L
        fun beat(hoursAgo: Long, msg: String) = Beat(
            JSONObject()
                .put("monitorID", 7)
                .put("time", Instant.ofEpochMilli(now - hoursAgo * 3_600_000L).toString())
                .put("status", 1)
                .put("msg", msg),
        )
        val history = beat(3, "history")
        val live = listOf(beat(1, "recent-live"), beat(30, "stale-live"))
        val displayed = mergeMonitorEventsForDisplay(
            history = listOf(history),
            live = live,
            important = false,
            periodHours = 24,
            nowMillis = now,
        )
        assertEquals(listOf("recent-live", "history"), displayed.map { it.msg })

        val important = mergeMonitorEventsForDisplay(
            history = listOf(history),
            live = live,
            important = true,
            periodHours = 24,
            nowMillis = now,
        )
        assertEquals(listOf("recent-live", "history", "stale-live"), important.map { it.msg })
    }
}
