package org.kumadroid.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kumadroid.app.data.KumaSocket
import org.kumadroid.app.data.MonitorCatalog
import org.kumadroid.app.data.chromeTestMessage
import org.kumadroid.app.data.runtimeLabel
import org.kumadroid.app.ui.formatMaintenanceTime
import org.kumadroid.app.ui.isValidRemoteBrowserUrl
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
    fun `remote browser URL validator accepts ws, wss, http and https endpoints`() {
        assertTrue(isValidRemoteBrowserUrl("ws://chrome:3000"))
        assertTrue(isValidRemoteBrowserUrl("wss://chrome.browserless.io?token=abc"))
        assertTrue(isValidRemoteBrowserUrl("http://chrome:3000/playwright"))
        assertTrue(isValidRemoteBrowserUrl("https://browser.example.com"))
        assertFalse(isValidRemoteBrowserUrl("ftp://chrome:3000"))
        assertFalse(isValidRemoteBrowserUrl("ws://"))
        assertFalse(isValidRemoteBrowserUrl(""))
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
            "ws://192.168.1.5:3001/kuma/socket.io/?EIO=4&transport=websocket",
            socket.buildWebSocketUrl("Http://192.168.1.5:3001/kuma/"),
        )
    }
}
