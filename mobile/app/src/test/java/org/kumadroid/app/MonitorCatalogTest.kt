package org.kumadroid.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kumadroid.app.data.MonitorCatalog
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.num
import org.kumadroid.app.data.str
import org.kumadroid.app.data.stringList

class MonitorCatalogTest {

    @Test
    fun `every catalog entry has a readable label`() {
        assertTrue(MonitorCatalog.types.size >= 30)
        MonitorCatalog.types.forEach { type ->
            val label = MonitorCatalog.label(type)
            assertTrue("missing label for $type", label.isNotBlank())
            assertNotEquals(type, label)
        }
    }

    @Test
    fun `http defaults match the server contract`() {
        val monitor = MonitorCatalog.defaultFor("http")

        assertEquals("http", monitor.str("type"))
        assertEquals("https://", monitor.str("url"))
        assertEquals("GET", monitor.str("method"))
        assertEquals("none", monitor.str("expectedTlsAlert"))
        assertEquals(60, monitor.num("interval"))
        assertEquals(48, monitor.num("timeout"))
        assertEquals(10, monitor.num("maxredirects"))
        assertEquals(1024, monitor.num("responseMaxLength"))
        assertTrue(monitor.bool("active"))
        assertFalse(monitor.bool("ignoreTls"))
        assertEquals("200-299", monitor.getJSONArray("accepted_statuscodes").getString(0))
    }

    @Test
    fun `type specific defaults are present`() {
        assertEquals(1, MonitorCatalog.defaultFor("manual").num("manual_status"))
        assertEquals("", MonitorCatalog.defaultFor("push").str("pushToken"))
        assertEquals("A", MonitorCatalog.defaultFor("dns").str("dns_resolve_type"))
        assertEquals("starttls", MonitorCatalog.defaultFor("smtp").str("smtpSecurity"))
        assertEquals("nostarttls", MonitorCatalog.defaultFor("port").str("smtpSecurity"))
        assertEquals("", MonitorCatalog.defaultFor("grpc-keyword").get("grpcProtobuf"))
        assertTrue(MonitorCatalog.usesPort("dns"))
        assertEquals("client_secret_basic", MonitorCatalog.defaultFor("http").str("oauth_auth_method"))
        assertEquals(53, MonitorCatalog.defaultFor("dns").num("port"))
        assertEquals(1812, MonitorCatalog.defaultFor("radius").num("port"))
        assertEquals(161, MonitorCatalog.defaultFor("snmp").num("port"))
        assertEquals(123, MonitorCatalog.defaultFor("ntp").num("port"))
        assertEquals(22, MonitorCatalog.defaultFor("sftp").num("port"))
        assertEquals(25, MonitorCatalog.defaultFor("smtp").num("port"))
        assertEquals(1883, MonitorCatalog.defaultFor("mqtt").num("port"))
        assertEquals(5060, MonitorCatalog.defaultFor("sip-options").num("port"))
        assertEquals(27015, MonitorCatalog.defaultFor("steam").num("port"))
        assertEquals(300, MonitorCatalog.defaultFor("ntp").num("interval"))
        assertEquals(10, MonitorCatalog.defaultFor("ping").num("timeout"))
        assertEquals(5, MonitorCatalog.defaultFor("snmp").num("timeout"))
        assertEquals("2c", MonitorCatalog.defaultFor("snmp").str("snmpVersion"))
        val globalping = MonitorCatalog.defaultFor("globalping")
        assertEquals("ping", globalping.str("subtype"))
        assertEquals("ICMP", globalping.str("protocol"))
        assertEquals(80, globalping.num("port"))
        assertEquals(3, MonitorCatalog.defaultFor("ping").num("ping_count"))
        assertTrue(MonitorCatalog.defaultFor("ping").bool("ping_numeric"))
        assertEquals(2, MonitorCatalog.defaultFor("ping").num("ping_per_request_timeout"))
        val websocket = MonitorCatalog.defaultFor("websocket-upgrade")
        assertEquals("wss://", websocket.str("url"))
        assertEquals("1000", websocket.getJSONArray("accepted_statuscodes").getString(0))
    }

    @Test
    fun `draft preserves unknown server fields and existing values`() {
        val existing = JSONObject()
            .put("type", "keyword")
            .put("name", "API health")
            .put("keyword", "healthy")
            .put("futureServerField", 42)
            .put("notificationIDList", JSONObject().put("7", true))

        val draft = MonitorCatalog.draft("keyword", existing)

        assertEquals("keyword", draft.str("type"))
        assertEquals("API health", draft.str("name"))
        assertEquals("healthy", draft.str("keyword"))
        assertEquals(42, draft.num("futureServerField"))
        assertTrue(draft.getJSONObject("notificationIDList").getBoolean("7"))
        // Defaults not supplied by the server are still filled in.
        assertEquals("GET", draft.str("method"))
    }

    @Test
    fun `draft keeps the requested type when an old row has none`() {
        val existing = JSONObject().put("name", "Legacy")
        val draft = MonitorCatalog.draft("port", existing)
        assertEquals("port", draft.str("type"))
        assertEquals("Legacy", draft.str("name"))
    }

    @Test
    fun `push tokens are 32 alphanumeric characters and unique`() {
        val tokens = List(200) { MonitorCatalog.newPushToken() }
        tokens.forEach { token ->
            assertEquals(32, token.length)
            assertTrue(token.all { it.isLetterOrDigit() })
        }
        assertEquals(tokens.size, tokens.toSet().size)
    }

    @Test
    fun `string list skips JSON null values`() {
        val array = JSONArray().put("a").put(JSONObject.NULL).put("b")
        assertEquals(listOf("a", "b"), array.stringList())
    }
}
