package org.kumadroid.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kumadroid.app.data.Beat
import org.kumadroid.app.data.KumaStatus
import org.kumadroid.app.data.Maintenance
import org.kumadroid.app.data.Monitor
import org.kumadroid.app.data.MonitorCatalog
import org.kumadroid.app.ui.dashboardCounts
import org.kumadroid.app.ui.isStrongPassword
import org.kumadroid.app.ui.maintenanceBadge
import org.kumadroid.app.ui.mergeGeneralSettingsDraft
import org.kumadroid.app.ui.parseDayList
import org.kumadroid.app.ui.statusForMonitor

class AuditRegressionTest {

    @Test
    fun `paused takes precedence over maintenance in monitor status`() {
        val paused = Monitor(
            1,
            JSONObject()
                .put("type", "http")
                .put("active", 0)
                .put("maintenance", 1),
        )
        val activeInMaintenance = Monitor(
            2,
            JSONObject()
                .put("type", "http")
                .put("active", 1)
                .put("maintenance", 1),
        )
        val beats = listOf(Beat(JSONObject().put("status", KumaStatus.UP)))

        assertEquals(-1, statusForMonitor(paused, beats))
        assertEquals(KumaStatus.MAINTENANCE, statusForMonitor(activeInMaintenance, beats))
    }

    @Test
    fun `dashboard counts pending as down and paused maintenance as paused`() {
        val pending = Monitor(1, JSONObject().put("type", "http").put("active", 1))
        val pausedMaintenance = Monitor(
            2,
            JSONObject().put("type", "http").put("active", 0).put("maintenance", 1),
        )

        val counts = dashboardCounts(listOf(pending, pausedMaintenance), emptyMap())

        assertEquals(0, counts.up)
        assertEquals(1, counts.down)
        assertEquals(1, counts.paused)
    }

    @Test
    fun `maintenance badge labels ended and unknown windows`() {
        val ended = Maintenance(1, JSONObject().put("active", 1).put("status", "ended"))
        val unknown = Maintenance(2, JSONObject().put("active", 1).put("status", "unknown"))
        val scheduled = Maintenance(3, JSONObject().put("active", 1).put("status", "scheduled"))

        assertEquals(-1 to "Ended", maintenanceBadge(ended))
        assertEquals(-1 to "Unknown", maintenanceBadge(unknown))
        assertEquals(KumaStatus.PENDING to "Scheduled", maintenanceBadge(scheduled))
    }

    @Test
    fun `password strength requires six characters and two character classes`() {
        assertFalse(isStrongPassword("short"))
        assertFalse(isStrongPassword("abcdef"))
        assertTrue(isStrongPassword("abc123"))
        assertTrue(isStrongPassword("Abcdef"))
        assertTrue(isStrongPassword("abcdef!"))
    }

    @Test
    fun `day list parser allows empty clear and rejects invalid values`() {
        val parsed = parseDayList("14, 7 14; 21")
        assertNotNull(parsed)
        assertEquals(listOf(7, 14, 21), (0 until parsed!!.length()).map { parsed.optInt(it) })
        val empty = parseDayList("")
        assertNotNull(empty)
        assertEquals(0, empty!!.length())
        val whitespace = parseDayList("  , ; \n ")
        assertNotNull(whitespace)
        assertEquals(0, whitespace!!.length())
        assertNull(parseDayList("7, -1"))
        assertNull(parseDayList("7, abc"))
    }

    @Test
    fun `ntp default interval remains five minutes`() {
        assertEquals(300, MonitorCatalog.defaultInterval("ntp"))
        assertEquals(60, MonitorCatalog.defaultInterval("http"))
    }

    @Test
    fun `general settings draft keeps non secret edits and never leaks secrets`() {
        val loaded = JSONObject()
            .put("serverTimezone", "UTC")
            .put("steamAPIKey", "server-steam")
            .put("globalpingApiToken", "server-globalping")
        val draft = JSONObject()
            .put("serverTimezone", "Europe/Moscow")
            .put("steamAPIKey", "edited-steam")
            .put("globalpingApiToken", "edited-globalping")
        val merged = mergeGeneralSettingsDraft(loaded, draft)
        assertEquals("Europe/Moscow", merged.getString("serverTimezone"))
        assertEquals("server-steam", merged.getString("steamAPIKey"))
        assertEquals("server-globalping", merged.getString("globalpingApiToken"))
        assertEquals("UTC", mergeGeneralSettingsDraft(loaded, null).getString("serverTimezone"))
    }
}
