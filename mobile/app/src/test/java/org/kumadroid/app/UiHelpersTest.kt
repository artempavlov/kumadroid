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
import org.kumadroid.app.data.KumaException
import org.kumadroid.app.data.KumaSocket
import org.kumadroid.app.data.MonitorCatalog
import org.kumadroid.app.data.chromeTestMessage
import org.kumadroid.app.data.normalizeServerUrl
import org.kumadroid.app.data.resolveImageUrl
import org.kumadroid.app.data.runtimeLabel
import org.kumadroid.app.ui.formatMaintenanceTime
import org.kumadroid.app.ui.humanInterval
import org.kumadroid.app.ui.isValidRemoteBrowserUrl
import org.kumadroid.app.ui.normalizeNotificationNumbers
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
}
