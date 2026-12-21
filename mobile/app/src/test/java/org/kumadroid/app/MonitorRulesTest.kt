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
import org.kumadroid.app.data.isFqdn
import org.kumadroid.app.data.num
import org.kumadroid.app.data.str
import org.kumadroid.app.data.isIpLiteral
import org.kumadroid.app.data.isMqttWebsocketHostname
import org.kumadroid.app.data.switchMonitorType
import org.kumadroid.app.data.validateMonitorInput

class MonitorRulesTest {

    @Test
    fun `http to websocket converts url and accepted status codes`() {
        val old = MonitorCatalog.defaultFor("http")
            .put("url", "https://example.com/status")
            .put("method", "POST")
            .put("headers", "{\"Authorization\":\"Bearer x\"}")
            .put("conditions", JSONArray().put(JSONObject().put("expression", "1 == 1")))

        val converted = switchMonitorType(old, "websocket-upgrade")

        assertEquals("wss://example.com/status", converted.str("url"))
        assertEquals("POST", converted.str("method"))
        assertEquals("{\"Authorization\":\"Bearer x\"}", converted.str("headers"))
        assertEquals("1000", converted.getJSONArray("accepted_statuscodes").getString(0))
        assertEquals(0, converted.getJSONArray("conditions").length())
    }

    @Test
    fun `websocket to http converts back and resets type-specific fields`() {
        val old = MonitorCatalog.defaultFor("websocket-upgrade")
            .put("url", "wss://example.com/ws")
            .put("wsSubprotocol", "chat")
            .put("conditions", JSONArray().put(JSONObject()))

        val converted = switchMonitorType(old, "keyword")

        assertEquals("https://example.com/ws", converted.str("url"))
        assertEquals("200-299", converted.getJSONArray("accepted_statuscodes").getString(0))
        assertEquals("", converted.str("wsSubprotocol"))
        assertEquals(0, converted.getJSONArray("conditions").length())
    }

    @Test
    fun `switching to globalping drops url settings and uses ping defaults`() {
        val old = MonitorCatalog.defaultFor("keyword")
            .put("url", "https://secret.example.com")
            .put("keyword", "secret")
            .put("accepted_statuscodes", JSONArray().put("1000"))
            .put("conditions", JSONArray().put(JSONObject()))

        val converted = switchMonitorType(old, "globalping")

        assertFalse(converted.str("url").contains("secret.example.com"))
        assertFalse(converted.str("keyword").contains("secret"))
        assertEquals("ping", converted.str("subtype"))
        assertEquals("ICMP", converted.str("protocol"))
        assertEquals(80, converted.num("port"))
        assertEquals("world", converted.str("location"))
    }

    @Test
    fun `switching to keyword drops old websocket fields`() {
        val old = MonitorCatalog.defaultFor("websocket-upgrade").put("wsSubprotocol", "chat")
        val converted = switchMonitorType(old, "keyword")
        assertEquals("", converted.str("wsSubprotocol"))
    }

    @Test
    fun `switching to push generates a fresh token and clears conditions`() {
        val old = MonitorCatalog.defaultFor("http").put("pushToken", "old-token")
        val converted = switchMonitorType(old, "push")
        assertTrue(converted.str("pushToken").length == 32)
        assertFalse(converted.str("pushToken") == "old-token")
        assertEquals(0, converted.getJSONArray("conditions").length())
    }

    @Test
    fun `body and headers require valid json`() {
        val valid = JSONObject()
            .put("type", "http")
            .put("url", "https://example.com")
            .put("body", "{\"ok\":true}")
            .put("httpBodyEncoding", "json")
            .put("headers", "{\"X-Test\":\"1\"}")
        assertNull(validateMonitorInput(valid))

        val invalidBody = JSONObject(valid.toString()).put("body", "{broken")
        assertEquals("Body must be valid JSON.", validateMonitorInput(invalidBody))

        val trailingBody = JSONObject(valid.toString()).put("body", "{\"ok\":true} trailing")
        assertEquals("Body must be valid JSON.", validateMonitorInput(trailingBody))

        val rawBody = JSONObject(valid.toString()).put("body", "plain text").put("httpBodyEncoding", "text")
        assertNull(validateMonitorInput(rawBody))

        val invalidHeaders = JSONObject(valid.toString()).put("headers", "{\"X\":")
        assertEquals("Headers must be a valid JSON object.", validateMonitorInput(invalidHeaders))

        val trailingHeaders = JSONObject(valid.toString()).put("headers", "{\"X\":\"1\"} trailing")
        assertEquals("Headers must be a valid JSON object.", validateMonitorInput(trailingHeaders))
    }

    @Test
    fun `docker rabbitmq and mqtt inputs are validated`() {
        val docker = JSONObject().put("type", "docker").put("docker_host", JSONObject.NULL)
        assertEquals("Select a Docker host.", validateMonitorInput(docker))
        assertNull(validateMonitorInput(JSONObject(docker.toString()).put("docker_host", 3)))

        val rabbit = JSONObject().put("type", "rabbitmq").put("rabbitmqNodes", JSONArray())
        assertEquals("At least one RabbitMQ node URL is required.", validateMonitorInput(rabbit))
        rabbit.put("rabbitmqNodes", JSONArray().put("https://rmq.local:15672"))
        assertNull(validateMonitorInput(rabbit))
        rabbit.put("rabbitmqNodes", JSONArray().put("https://rmq.local:15672").put("amqp://bad"))
        assertEquals(
            "Every RabbitMQ node must start with http:// or https://.",
            validateMonitorInput(rabbit),
        )

        val mqtt = JSONObject()
            .put("type", "mqtt")
            .put("hostname", "ws://broker.local:1883/mqtt")
            .put("mqttWebsocketPath", "/ws")
        assertNull(validateMonitorInput(mqtt))
        mqtt.put("mqttWebsocketPath", "ws path")
        assertEquals(
            "MQTT WebSocket path must start with / and contain only URL-safe characters.",
            validateMonitorInput(mqtt),
        )
    }

    @Test
    fun `globalping accepts one location and validates http subtype url`() {
        val globalping = JSONObject()
            .put("type", "globalping")
            .put("subtype", "ping")
            .put("hostname", "example.com")
            .put("location", "Europe")
        assertNull(validateMonitorInput(globalping))
        assertEquals("Use a single Globalping location.", validateMonitorInput(globalping.put("location", "Europe,Germany")))

        globalping.put("location", "Europe").put("subtype", "http").put("hostname", "").put("url", "ftp://example.com")
        assertEquals("Invalid URL scheme.", validateMonitorInput(globalping))
        globalping.put("url", "https://example.com")
        assertNull(validateMonitorInput(globalping))

        globalping.put("subtype", "dns").put("hostname", "")
        assertEquals("Globalping hostname is required.", validateMonitorInput(globalping))
        globalping.put("hostname", "bad host")
        assertEquals("Invalid hostname or IP address.", validateMonitorInput(globalping))
    }

    @Test
    fun `url scheme validation is type specific`() {
        val http = JSONObject().put("type", "http").put("url", "ftp://example.com")
        assertEquals("Invalid URL scheme.", validateMonitorInput(http))
        http.put("url", "https://")
        assertEquals("Invalid URL.", validateMonitorInput(http))

        val websocket = JSONObject().put("type", "websocket-upgrade").put("url", "https://example.com")
        assertEquals("Invalid URL scheme.", validateMonitorInput(websocket))
        websocket.put("url", "wss://example.com")
        assertNull(validateMonitorInput(websocket))

        val browser = JSONObject().put("type", "real-browser").put("url", "ftp://example.com")
        assertNull(validateMonitorInput(browser))
        browser.put("url", "not a url")
        assertEquals("Invalid URL.", validateMonitorInput(browser))
    }

    @Test
    fun `dns rejects ips except ptr and accepts root and wildcard`() {
        val dns = JSONObject().put("type", "dns").put("hostname", "1.1.1.1").put("dns_resolve_type", "A")
        assertEquals("DNS hostname cannot be an IP address.", validateMonitorInput(dns))
        dns.put("dns_resolve_type", "PTR")
        assertNull(validateMonitorInput(dns))
        dns.put("hostname", ".").put("dns_resolve_type", "NS")
        assertNull(validateMonitorInput(dns))
        dns.put("hostname", "*.example.com").put("dns_resolve_type", "A")
        assertNull(validateMonitorInput(dns))
        dns.put("hostname", "bad..example.com")
        assertEquals("Invalid DNS hostname.", validateMonitorInput(dns))
    }

    @Test
    fun `sftp gamedig and grpc require the same fields as the web editor`() {
        val sftp = JSONObject().put("type", "sftp").put("sshAuthMethod", "password")
        assertEquals("SFTP username is required.", validateMonitorInput(sftp))
        sftp.put("sshUsername", "monitor")
        assertEquals("SFTP password is required.", validateMonitorInput(sftp))
        sftp.put("sshPassword", "secret")
        assertNull(validateMonitorInput(sftp))
        sftp.put("sshAuthMethod", "privateKey").put("sshPrivateKey", "")
        assertEquals("SSH private key is required.", validateMonitorInput(sftp))
        sftp.put("sshPrivateKey", "-----BEGIN KEY-----")
        assertNull(validateMonitorInput(sftp))

        val gamedig = JSONObject().put("type", "gamedig").put("game", "")
        assertEquals("Game is required.", validateMonitorInput(gamedig))
        gamedig.put("game", "minecraft")
        assertNull(validateMonitorInput(gamedig))

        val grpc = JSONObject().put("type", "grpc-keyword").put("grpcServiceName", "").put("grpcMethod", "")
        assertEquals("gRPC service name is required.", validateMonitorInput(grpc))
        grpc.put("grpcServiceName", "example.Service")
        assertEquals("gRPC method is required.", validateMonitorInput(grpc))
        grpc.put("grpcMethod", "Check")
        assertNull(validateMonitorInput(grpc))
    }

    @Test
    fun `mqtt websocket path allows hyphens but rejects reserved url characters`() {
        val mqtt = JSONObject().put("type", "mqtt").put("hostname", "wss://broker.example.com/mqtt")
        assertNull(validateMonitorInput(JSONObject(mqtt.toString()).put("mqttWebsocketPath", "/a-b")))
        assertNull(validateMonitorInput(JSONObject(mqtt.toString()).put("mqttWebsocketPath", "/ws_1&(x)+*")))
        for (bad in listOf("/a:b", "/a?b", "/a[b", "/a]b", "/a b")) {
            assertEquals(
                "MQTT WebSocket path must start with / and contain only URL-safe characters.",
                validateMonitorInput(JSONObject(mqtt.toString()).put("mqttWebsocketPath", bad)),
            )
        }
        assertTrue(isMqttWebsocketHostname("ws://broker:8083"))
        assertTrue(isMqttWebsocketHostname("WSS://broker/mqtt"))
        assertFalse(isMqttWebsocketHostname("mqtt://broker:1883"))
    }

    @Test
    fun `snmp version 3 requires username and v1 v2c require community`() {
        val snmp = JSONObject().put("type", "snmp").put("snmpVersion", "2c").put("radiusPassword", "")
        assertEquals("Community string is required.", validateMonitorInput(snmp))
        snmp.put("radiusPassword", "public")
        assertNull(validateMonitorInput(snmp))
        snmp.put("snmpVersion", "3")
        assertEquals("SNMPv3 username is required.", validateMonitorInput(snmp))
        snmp.put("snmpV3Username", "monitor")
        assertNull(validateMonitorInput(snmp))
    }

    @Test
    fun `hostname helpers accept valid fqdn and literals`() {
        assertTrue(isFqdn("example.com", false))
        assertTrue(isFqdn("*.example.com", true))
        assertFalse(isFqdn("*.example.com", false))
        assertTrue(isIpLiteral("192.168.1.1"))
        assertTrue(isIpLiteral("2001:db8::1"))
        assertTrue(isIpLiteral("::"))
        assertTrue(isIpLiteral("::ffff:192.168.1.1"))
        assertTrue(isIpLiteral("1:2:3:4:5:6:192.168.1.1"))
        assertFalse(isIpLiteral("999.1.1.1"))
        assertFalse(isIpLiteral(":::"))
        assertFalse(isIpLiteral("1::2::3"))
        assertFalse(isIpLiteral("1:2:3:4:5:6:7"))
        assertFalse(isIpLiteral("1:2:3:4:5:6:7:8::"))
        assertFalse(isIpLiteral("192.168.1.1::"))
        assertFalse(isIpLiteral("12345::"))
        assertFalse(isFqdn("bad label.example", false))
        assertNotNull(MonitorCatalog.defaultPort("globalping", "dns"))
    }

    @Test
    fun `url validation matches WHATWG hosts and port bounds`() {
        val http = JSONObject().put("type", "http").put("url", "https://status_check.example.com/path")
        assertNull(validateMonitorInput(http))
        http.put("url", "https://example.com:65535/path")
        assertNull(validateMonitorInput(http))
        http.put("url", "https://example.com:65536/path")
        assertEquals("Invalid URL.", validateMonitorInput(http))
        http.put("url", "https://example.com:99999/path")
        assertEquals("Invalid URL.", validateMonitorInput(http))
        http.put("url", "https://example.com:abc/path")
        assertEquals("Invalid URL.", validateMonitorInput(http))
        http.put("url", "https://exa mple.com")
        assertEquals("Invalid URL.", validateMonitorInput(http))
        http.put("url", "https://user_name:pass@example.com:8443/ok")
        assertNull(validateMonitorInput(http))
    }

    @Test
    fun `type switch replaces incompatible accepted status codes and applies defaults`() {
        val http = MonitorCatalog.defaultFor("http")
            .put("interval", 15)
            .put("timeout", 20)
            .put("accepted_statuscodes", JSONArray().put("200").put("500"))
        val ws = switchMonitorType(http, "websocket-upgrade")
        assertEquals("1000", ws.getJSONArray("accepted_statuscodes").getString(0))
        assertEquals(1, ws.getJSONArray("accepted_statuscodes").length())
        // Upstream keeps the schedule on type changes unless switching to NTP.
        assertEquals(15, ws.num("interval"))
        assertEquals(MonitorCatalog.defaultTimeout("websocket-upgrade"), ws.num("timeout"))

        val wsCodes = MonitorCatalog.defaultFor("websocket-upgrade")
            .put("accepted_statuscodes", JSONArray().put("1000-1015"))
        val backToHttp = switchMonitorType(wsCodes, "http")
        assertEquals("200-299", backToHttp.getJSONArray("accepted_statuscodes").getString(0))
        assertEquals(MonitorCatalog.defaultInterval("websocket-upgrade"), backToHttp.num("interval"))

        val toNtp = switchMonitorType(MonitorCatalog.defaultFor("http"), "ntp")
        assertEquals(300, toNtp.num("interval"))
        assertEquals(MonitorCatalog.defaultTimeout("ntp"), toNtp.num("timeout"))
    }

    @Test
    fun `mongodb query must be valid json`() {
        val mongo = MonitorCatalog.defaultFor("mongodb")
        assertNull(validateMonitorInput(JSONObject(mongo.toString()).put("databaseQuery", "")))
        assertNull(validateMonitorInput(JSONObject(mongo.toString()).put("databaseQuery", "{\"ping\":1}")))
        assertEquals(
            "Invalid JSON in database query.",
            validateMonitorInput(JSONObject(mongo.toString()).put("databaseQuery", "{broken")),
        )
        assertEquals(
            "Invalid JSON in database query.",
            validateMonitorInput(JSONObject(mongo.toString()).put("databaseQuery", "{\"ping\":1} trailing")),
        )
    }

    @Test
    fun `globalping validates subtype protocol auth response check and dns options`() {
        fun ping(extra: JSONObject.() -> Unit = {}) = MonitorCatalog.defaultFor("globalping")
            .put("subtype", "ping")
            .put("location", "Europe")
            .put("hostname", "example.com")
            .apply(extra)

        assertNull(validateMonitorInput(ping { put("protocol", "TCP").put("port", 22) }))
        assertEquals(
            "Invalid Globalping protocol.",
            validateMonitorInput(ping { put("protocol", "UDP") }),
        )
        assertEquals(
            "Port must be between 0 and 65535.",
            validateMonitorInput(ping { put("protocol", "TCP").put("port", 70000) }),
        )
        assertEquals(
            "Ping count must be between 1 and 100.",
            validateMonitorInput(ping { put("ping_count", 0) }),
        )

        val dns = MonitorCatalog.defaultFor("globalping")
            .put("subtype", "dns")
            .put("location", "Europe")
            .put("hostname", "example.com")
            .put("protocol", "UDP")
            .put("dns_resolve_type", "A")
        assertNull(validateMonitorInput(dns))
        assertEquals(
            "Invalid Globalping DNS record type.",
            validateMonitorInput(JSONObject(dns.toString()).put("dns_resolve_type", "BOGUS")),
        )
        assertEquals(
            "Invalid DNS record match regex.",
            validateMonitorInput(JSONObject(dns.toString()).put("keyword", "([")),
        )
        assertNull(validateMonitorInput(JSONObject(dns.toString()).put("keyword", "^v=spf1")))

        val http = MonitorCatalog.defaultFor("globalping")
            .put("subtype", "http")
            .put("location", "Europe")
            .put("url", "https://example.com")
            .put("protocol", "HTTP2")
            .put("method", "HEAD")
        assertNull(validateMonitorInput(http))
        assertEquals(
            "Globalping HTTP method must be HEAD, GET or OPTIONS.",
            validateMonitorInput(JSONObject(http.toString()).put("method", "POST")),
        )
        assertEquals(
            "Invalid Globalping authentication method.",
            validateMonitorInput(JSONObject(http.toString()).put("authMethod", "digest")),
        )
        val basic = JSONObject(http.toString()).put("authMethod", "basic")
        assertNull(validateMonitorInput(basic))
        val oauth = JSONObject(http.toString()).put("authMethod", "oauth2-cc")
        assertEquals("OAuth token URL is required.", validateMonitorInput(oauth))
        oauth.put("oauth_token_url", "https://auth.example.com/token")
            .put("oauth_client_id", "id")
            .put("oauth_client_secret", "secret")
        assertNull(validateMonitorInput(oauth))
        assertNull(validateMonitorInput(JSONObject(http.toString()).put("responsecheck", "keyword")))
        assertNull(
            validateMonitorInput(
                JSONObject(http.toString()).put("responsecheck", "keyword").put("keyword", "healthy"),
            ),
        )
        assertEquals(
            "Expected value is required.",
            validateMonitorInput(JSONObject(http.toString()).put("responsecheck", "json-query")),
        )
        assertEquals(
            "JSON query is required.",
            validateMonitorInput(
                JSONObject(http.toString())
                    .put("responsecheck", "json-query")
                    .put("jsonPath", "")
                    .put("expectedValue", "ok"),
            ),
        )
        val jsonQuery = JSONObject(http.toString())
            .put("responsecheck", "json-query")
            .put("jsonPath", "$.status")
            .put("jsonPathOperator", "==")
            .put("expectedValue", "ok")
        assertNull(validateMonitorInput(jsonQuery))
        assertEquals(
            "Invalid JSON query operator.",
            validateMonitorInput(JSONObject(jsonQuery.toString()).put("jsonPathOperator", "~=")),
        )
    }
}
