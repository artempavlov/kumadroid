package org.kumadroid.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kumadroid.app.ui.compactNumber
import org.kumadroid.app.ui.notificationNonSecretFields
import org.kumadroid.app.ui.pingChartData
import org.kumadroid.app.ui.restoreNotificationDraft

class AuditFixRegressionTest {

    @Test
    fun `ping chart sorts sparse points and ignores zero pings from down buckets`() {
        val raw = listOf(
            JSONObject().put("timestamp", 420).put("up", 2).put("down", 0)
                .put("avgPing", 50).put("minPing", 40).put("maxPing", 60),
            JSONObject().put("timestamp", 300).put("up", 0).put("down", 0)
                .put("maintenance", 0).put("avgPing", 0).put("minPing", 0).put("maxPing", 0),
            JSONObject().put("timestamp", 180).put("up", 3).put("down", 1)
                .put("avgPing", 30).put("minPing", 20).put("maxPing", 40),
            JSONObject().put("timestamp", 120).put("up", 0).put("down", 2)
                .put("avgPing", 0).put("minPing", 0).put("maxPing", 0),
            JSONObject().put("timestamp", 60).put("up", 1).put("down", 0)
                .put("avgPing", 10).put("minPing", 5).put("maxPing", 15),
            JSONObject().put("timestamp", 240).put("up", 0).put("down", 0)
                .put("maintenance", 1).put("avgPing", 0).put("minPing", 0).put("maxPing", 0),
        )

        val data = pingChartData(raw, periodHours = 24, monitorIntervalSeconds = 60)

        assertEquals(listOf(60L, 120L, 180L, 240L, 420L), data.points.map { it.timestamp })
        assertEquals(60L, data.bucketSeconds)
        assertEquals(2.0, data.points.first { it.timestamp == 120L }.statusCount, 0.0)
        assertEquals(1.0, data.points.first { it.timestamp == 240L }.statusCount, 0.0)
        assertEquals(200.0 / 6.0, data.averagePing!!, 0.0001)
        assertEquals(5.0, data.minPing!!, 0.0)
        assertEquals(60.0, data.maxPing!!, 0.0)
        assertEquals(50.0, data.maxAveragePing, 0.0)
        assertTrue(data.hasPing)
    }

    @Test
    fun `ping chart down-only data has status bars but no fake ping metrics`() {
        val data = pingChartData(
            listOf(
                JSONObject().put("timestamp", 60).put("up", 0).put("down", 2)
                    .put("avgPing", 0).put("minPing", 0).put("maxPing", 0),
                JSONObject().put("timestamp", 120).put("up", 0).put("down", 0)
                    .put("avgPing", 0).put("minPing", 0).put("maxPing", 0),
            ),
            periodHours = 24,
        )

        assertTrue(data.hasData)
        assertFalse(data.hasPing)
        assertNull(data.averagePing)
        assertNull(data.minPing)
        assertNull(data.maxPing)
        assertEquals(1, data.points.size)
    }

    @Test
    fun `ping chart uses hour and day buckets and millisecond timestamps`() {
        val hour = pingChartData(
            listOf(
                JSONObject().put("timestamp", 1_700_000_000_000L + 7_200_000L)
                    .put("up", 1).put("down", 0).put("avgPing", 20),
            ),
            periodHours = 24 * 7,
        )
        assertEquals(3_600L, hour.bucketSeconds)
        assertEquals(1_700_007_200L, hour.points.single().timestamp)

        val day = pingChartData(
            listOf(JSONObject().put("timestamp", 86_400L).put("up", 1).put("down", 0).put("avgPing", 20)),
            periodHours = 24 * 31,
        )
        assertEquals(86_400L, day.bucketSeconds)
        assertEquals(86_400L, day.points.single().timestamp)
    }

    @Test
    fun `notification draft keeps only known nonsecret fields and restores them over base`() {
        val base = JSONObject()
            .put("telegramBotToken", "base-secret")
            .put("telegramChatID", "111")
            .put("telegramMessageThreadID", "2")
            .put("custom", "keep")
        val saved = notificationNonSecretFields(
            "telegram",
            JSONObject()
                .put("telegramBotToken", "draft-secret")
                .put("telegramChatID", "222"),
        )

        assertFalse(saved.has("telegramBotToken"))
        assertEquals("222", saved.getString("telegramChatID"))
        assertTrue(saved.has("telegramMessageThreadID"))

        val restored = restoreNotificationDraft(base, "telegram", "telegram", saved)
        assertEquals("base-secret", restored.getString("telegramBotToken"))
        assertEquals("222", restored.getString("telegramChatID"))
        assertFalse(restored.has("telegramMessageThreadID"))
        assertEquals("keep", restored.getString("custom"))
    }

    @Test
    fun `notification draft does not leak old provider secrets after switching`() {
        val base = JSONObject()
            .put("telegramBotToken", "old-secret")
            .put("telegramChatID", "111")
        val saved = JSONObject()
            .put("slackusername", "bob")
            .put("slackIncludeGroupName", JSONObject.NULL)

        val restored = restoreNotificationDraft(base, "telegram", "slack", saved)

        assertFalse(restored.has("telegramBotToken"))
        assertFalse(restored.has("telegramChatID"))
        assertEquals("bob", restored.getString("slackusername"))
        assertEquals(true, restored.getBoolean("slackIncludeGroupName"))
    }

    @Test
    fun `notification provider switch without saved fields still drops old secrets`() {
        val base = JSONObject()
            .put("telegramBotToken", "old-secret")
            .put("telegramChatID", "111")

        val restored = restoreNotificationDraft(base, "telegram", "slack", null)

        assertFalse(restored.has("telegramBotToken"))
        assertFalse(restored.has("telegramChatID"))
    }

    @Test
    fun `compact number uses binary units matching KB MB GB labels`() {
        assertEquals("1023 B", compactNumber(1023))
        assertEquals("1.0 KB", compactNumber(1024))
        assertEquals("1.5 KB", compactNumber(1536))
        assertEquals("1.0 MB", compactNumber(1024L * 1024))
        assertEquals("1.0 GB", compactNumber(1024L * 1024 * 1024))
    }
}
