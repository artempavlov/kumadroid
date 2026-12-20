package org.kumadroid.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kumadroid.app.data.Beat
import org.kumadroid.app.data.KumaStatus
import org.kumadroid.app.data.Monitor
import org.kumadroid.app.data.MonitorCatalog
import org.kumadroid.app.data.isSensitiveMonitorUrl
import org.kumadroid.app.data.restoreMonitorDraft
import org.kumadroid.app.data.sanitizeMonitorDraft
import org.kumadroid.app.data.validateMonitorInput
import org.kumadroid.app.data.validateMonitorPayloadBeforeSend
import org.kumadroid.app.ui.ApiKeySettingsLoadState
import org.kumadroid.app.ui.MaintenanceFormValues
import org.kumadroid.app.ui.aggregateGroupStatus
import org.kumadroid.app.ui.apiKeySettingsLoadState
import org.kumadroid.app.ui.apiKeysManagementAvailable
import org.kumadroid.app.ui.buildMaintenancePayload
import org.kumadroid.app.ui.importantEventsRequestOffset
import org.kumadroid.app.ui.mergeImportantEventsPage
import org.kumadroid.app.ui.mergeIncidentRows
import org.kumadroid.app.ui.planNotificationProviderSwitch
import org.kumadroid.app.ui.validateMaintenanceForm

class AuditFixesAdditionalTest {

    private fun monitor(id: Long, parent: Long?, active: Boolean = true, type: String = "http"): Monitor =
        Monitor(
            id,
            JSONObject()
                .put("id", id)
                .put("type", type)
                .put("parent", parent ?: JSONObject.NULL)
                .put("active", active),
        )

    private fun beat(
        id: Long,
        status: Int,
        time: String = "2026-12-20T12:00:00Z",
        msg: String = "event-$id-$status",
    ): Beat = Beat(
        JSONObject()
            .put("monitorID", id)
            .put("status", status)
            .put("time", time)
            .put("msg", msg),
    )

    @Test
    fun `group status uses direct children's own beats not descendant leaves`() {
        val parent = monitor(1, null, type = "group")
        val childGroup = monitor(2, 1, type = "group")
        val leaf = monitor(3, 2)

        val groupUpLeafDown = mapOf(
            2L to listOf(beat(2, KumaStatus.UP)),
            3L to listOf(beat(3, KumaStatus.DOWN)),
        )
        assertEquals(
            KumaStatus.UP,
            aggregateGroupStatus(parent, listOf(parent, childGroup, leaf), groupUpLeafDown),
        )
        // Aggregating the child group itself still looks at its direct leaf.
        assertEquals(
            KumaStatus.DOWN,
            aggregateGroupStatus(childGroup, listOf(parent, childGroup, leaf), groupUpLeafDown),
        )
        // A missing beat on the child group makes the parent pending even if the leaf is up.
        val onlyLeafUp = mapOf(3L to listOf(beat(3, KumaStatus.UP)))
        assertEquals(
            KumaStatus.PENDING,
            aggregateGroupStatus(parent, listOf(parent, childGroup, leaf), onlyLeafUp),
        )
    }

    @Test
    fun `group status matches Uptime Kuma direct child reduction`() {
        val group = monitor(1, null, type = "group")
        val empty = aggregateGroupStatus(group, listOf(group), emptyMap())
        assertEquals(KumaStatus.PENDING, empty)

        // All direct children inactive: worst remains UP.
        val inactiveA = monitor(2, 1, active = false)
        val inactiveB = monitor(3, 1, active = false)
        assertEquals(
            KumaStatus.UP,
            aggregateGroupStatus(group, listOf(group, inactiveA, inactiveB), emptyMap()),
        )

        // Maintenance status is ignored rather than propagated.
        val maintenance = monitor(2, 1)
        assertEquals(
            KumaStatus.UP,
            aggregateGroupStatus(
                group,
                listOf(group, maintenance),
                mapOf(2L to listOf(beat(2, KumaStatus.MAINTENANCE))),
            ),
        )
        val up = monitor(2, 1)
        val maint = monitor(3, 1)
        assertEquals(
            KumaStatus.UP,
            aggregateGroupStatus(
                group,
                listOf(group, up, maint),
                mapOf(
                    2L to listOf(beat(2, KumaStatus.UP)),
                    3L to listOf(beat(3, KumaStatus.MAINTENANCE)),
                ),
            ),
        )

        // Pending + DOWN collapses to DOWN regardless of order.
        val pending = monitor(2, 1)
        val down = monitor(3, 1)
        assertEquals(
            KumaStatus.DOWN,
            aggregateGroupStatus(
                group,
                listOf(group, pending, down),
                mapOf(
                    2L to listOf(beat(2, KumaStatus.PENDING)),
                    3L to listOf(beat(3, KumaStatus.DOWN)),
                ),
            ),
        )
        assertEquals(
            KumaStatus.DOWN,
            aggregateGroupStatus(
                group,
                listOf(group, down, pending),
                mapOf(
                    2L to listOf(beat(2, KumaStatus.DOWN)),
                    3L to listOf(beat(3, KumaStatus.PENDING)),
                ),
            ),
        )

        // Pending alone is pending.
        assertEquals(
            KumaStatus.PENDING,
            aggregateGroupStatus(
                group,
                listOf(group, pending),
                mapOf(2L to listOf(beat(2, KumaStatus.PENDING))),
            ),
        )

        // Missing beat after UP becomes PENDING; a later DOWN still wins.
        val missing = monitor(4, 1)
        assertEquals(
            KumaStatus.PENDING,
            aggregateGroupStatus(
                group,
                listOf(group, up, missing),
                mapOf(2L to listOf(beat(2, KumaStatus.UP))),
            ),
        )
        assertEquals(
            KumaStatus.DOWN,
            aggregateGroupStatus(
                group,
                listOf(group, missing, down),
                mapOf(3L to listOf(beat(3, KumaStatus.DOWN))),
            ),
        )
    }

    @Test
    fun `inactive direct group with active down leaf is ignored`() {
        val parent = monitor(1, null, type = "group")
        val pausedSubgroup = monitor(2, 1, active = false, type = "group")
        val leaf = monitor(3, 2)
        val beats = mapOf(
            2L to listOf(beat(2, KumaStatus.DOWN)),
            3L to listOf(beat(3, KumaStatus.DOWN)),
        )
        assertEquals(
            KumaStatus.UP,
            aggregateGroupStatus(parent, listOf(parent, pausedSubgroup, leaf), beats),
        )
    }

    @Test
    fun `maintenance flag does not shortcut group aggregation`() {
        val group = Monitor(
            1,
            JSONObject()
                .put("id", 1)
                .put("type", "group")
                .put("active", true)
                .put("maintenance", 1),
        )
        val child = monitor(2, 1)
        assertEquals(
            KumaStatus.DOWN,
            aggregateGroupStatus(
                group,
                listOf(group, child),
                mapOf(2L to listOf(beat(2, KumaStatus.DOWN))),
            ),
        )
    }

    private fun globalpingHttp(extra: JSONObject.() -> Unit = {}): JSONObject =
        MonitorCatalog.defaultFor("globalping")
            .put("subtype", "http")
            .put("location", "Europe")
            .put("url", "https://example.com")
            .put("protocol", "HTTP2")
            .put("method", "HEAD")
            .apply(extra)

    @Test
    fun `globalping response checks validate before responsecheck is stripped`() {
        val keywordMissing = globalpingHttp { put("responsecheck", "keyword") }
        assertEquals("Keyword is required.", validateMonitorPayloadBeforeSend(keywordMissing))
        assertTrue(keywordMissing.has("responsecheck"))

        val jsonPathMissing = globalpingHttp {
            put("responsecheck", "json-query")
            put("jsonPath", "")
            put("expectedValue", "ok")
        }
        assertEquals("JSON query is required.", validateMonitorPayloadBeforeSend(jsonPathMissing))
        assertTrue(jsonPathMissing.has("responsecheck"))

        val expectedMissing = globalpingHttp {
            put("responsecheck", "json-query")
            put("jsonPath", "$.status")
            put("jsonPathOperator", "==")
            put("expectedValue", "")
        }
        assertEquals("Expected value is required.", validateMonitorPayloadBeforeSend(expectedMissing))
        assertTrue(expectedMissing.has("responsecheck"))
    }

    @Test
    fun `globalping responsecheck is removed only after successful validation`() {
        val keyword = globalpingHttp {
            put("responsecheck", "keyword")
            put("keyword", "healthy")
        }
        assertNull(validateMonitorPayloadBeforeSend(keyword))
        assertFalse(keyword.has("responsecheck"))

        val jsonQuery = globalpingHttp {
            put("responsecheck", "json-query")
            put("jsonPath", "$.status")
            put("jsonPathOperator", "==")
            put("expectedValue", "ok")
        }
        assertNull(validateMonitorPayloadBeforeSend(jsonQuery))
        assertFalse(jsonQuery.has("responsecheck"))

        val invalidOperator = globalpingHttp {
            put("responsecheck", "json-query")
            put("jsonPath", "$.status")
            put("jsonPathOperator", "~=")
            put("expectedValue", "ok")
        }
        assertEquals("Invalid JSON query operator.", validateMonitorPayloadBeforeSend(invalidOperator))
        assertTrue(invalidOperator.has("responsecheck"))
    }

    @Test
    fun `api key settings state gates key management and retry`() {
        val settings = JSONObject().put("disableAuth", false)
        val disabled = JSONObject().put("disableAuth", true)

        assertEquals(ApiKeySettingsLoadState.LOADING, apiKeySettingsLoadState(null, loading = true, failed = false))
        assertEquals(ApiKeySettingsLoadState.FAILED, apiKeySettingsLoadState(null, loading = false, failed = false))
        assertEquals(ApiKeySettingsLoadState.FAILED, apiKeySettingsLoadState(null, loading = false, failed = true))
        assertEquals(ApiKeySettingsLoadState.READY, apiKeySettingsLoadState(settings, loading = false, failed = false))
        assertEquals(ApiKeySettingsLoadState.FAILED, apiKeySettingsLoadState(settings, loading = false, failed = true))

        assertFalse(apiKeysManagementAvailable(null, loading = true, failed = false))
        assertFalse(apiKeysManagementAvailable(null, loading = false, failed = true))
        assertTrue(apiKeysManagementAvailable(settings, loading = false, failed = false))
        assertFalse(apiKeysManagementAvailable(disabled, loading = false, failed = false))
        assertFalse(apiKeysManagementAvailable(settings, loading = false, failed = true))
    }

    @Test
    fun `notification provider switch preserves raw config and reports dropped fields`() {
        val rawSource = JSONObject()
            .put("id", 7)
            .put("type", "telegram")
            .put("name", "Stale")
            .put("telegramBotToken", "token-value")
            .put("customUnknown", "keep-me")
        val rawPlan = planNotificationProviderSwitch(rawSource, "SomeRawProvider")
        assertTrue(rawPlan.rawMode)
        assertTrue(rawPlan.droppedKeys.isEmpty())
        assertEquals("token-value", rawPlan.config.getString("telegramBotToken"))
        assertEquals("keep-me", rawPlan.config.getString("customUnknown"))
        assertFalse(rawPlan.config.has("id"))
        assertFalse(rawPlan.config.has("type"))
        assertFalse(rawPlan.config.has("name"))

        val guidedSource = JSONObject()
            .put("id", 9)
            .put("name", "Stale")
            .put("slackusername", "ops")
            .put("obsoleteField", "old")
            .put("blankField", "   ")
            .put("nullField", JSONObject.NULL)
            .put("emptyObject", JSONObject())
        val guidedPlan = planNotificationProviderSwitch(guidedSource, "slack")
        assertFalse(guidedPlan.rawMode)
        assertEquals("ops", guidedPlan.config.getString("slackusername"))
        assertTrue(guidedPlan.config.getBoolean("slackIncludeGroupName"))
        assertFalse(guidedPlan.config.has("obsoleteField"))
        assertEquals(listOf("obsoleteField"), guidedPlan.droppedKeys)
    }

    @Test
    fun `monitor draft sanitizer strips secrets while keeping nonsecret fields`() {
        val base = JSONObject()
            .put("name", "Old")
            .put("description", "old description")
            .put("type", "http")
            .put("interval", 60)
            .put("url", "https://example.com/health")
            .put("basic_auth_user", "user")
            .put("basic_auth_pass", "PASS_SENTINEL")
            .put("bearer_token", "BEARER_SENTINEL")
            .put("oauth_client_secret", "OAUTH_SENTINEL")
            .put("tlsCa", "CA_SENTINEL")
            .put("tlsCert", "CERT_SENTINEL")
            .put("tlsKey", "KEY_SENTINEL")
            .put("headers", JSONObject().put("Authorization", "HDR_SENTINEL"))
            .put("body", JSONObject().put("secret", "BODY_SENTINEL"))
            .put("grpcMetadata", JSONObject().put("authorization", "GRPC_SENTINEL"))
            .put("grpcBody", "GRPCBODY_SENTINEL")
            .put("mqttPassword", "MQTT_SENTINEL")
            .put("rabbitmqPassword", "RABBIT_SENTINEL")
            .put("radiusPassword", "RADIUS_SENTINEL")
            .put("radiusSecret", "RADIUSSECRET_SENTINEL")
            .put("sshPassword", "SSH_SENTINEL")
            .put("sshPrivateKey", "SSHKEY_SENTINEL")
            .put("sshPassphrase", "SSHPASS_SENTINEL")
            .put("gamedigToken", "GAMEDIG_SENTINEL")
            .put("pushToken", "PUSH_SENTINEL")
            .put("databaseConnectionString", "postgres://user:PASS_SENTINEL@host/db")
            .put("accessKeyId", "ACCESS_SENTINEL")
            .put("token_custom", "TOKEN_SENTINEL")
            .put("customSecret", "SECRET_SENTINEL")
            .put(
                "kafkaProducerSaslOptions",
                JSONObject()
                    .put("mechanism", "SCRAM-SHA-512")
                    .put("username", "kafka-user")
                    .put("authorizationIdentity", "auth-id")
                    .put("password", "KAFKA_PASSWORD_SENTINEL")
                    .put("secretAccessKey", "KAFKA_SECRET_SENTINEL")
                    .put("sessionToken", "KAFKA_SESSION_SENTINEL")
                    .put("accessKeyId", "KAFKA_ACCESS_SENTINEL"),
            )

        val sanitized = sanitizeMonitorDraft(base)
        val serialized = sanitized.toString()
        listOf(
            "PASS_SENTINEL", "BEARER_SENTINEL", "OAUTH_SENTINEL", "CA_SENTINEL", "CERT_SENTINEL",
            "KEY_SENTINEL", "HDR_SENTINEL", "BODY_SENTINEL", "GRPC_SENTINEL", "GRPCBODY_SENTINEL",
            "MQTT_SENTINEL", "RABBIT_SENTINEL", "RADIUS_SENTINEL", "RADIUSSECRET_SENTINEL",
            "SSH_SENTINEL", "SSHKEY_SENTINEL", "SSHPASS_SENTINEL", "GAMEDIG_SENTINEL",
            "PUSH_SENTINEL", "ACCESS_SENTINEL", "TOKEN_SENTINEL", "SECRET_SENTINEL",
            "KAFKA_PASSWORD_SENTINEL", "KAFKA_SECRET_SENTINEL", "KAFKA_SESSION_SENTINEL",
            "KAFKA_ACCESS_SENTINEL",
        ).forEach { sentinel ->
            assertFalse("sanitized draft leaked $sentinel", serialized.contains(sentinel))
        }
        assertEquals("Old", sanitized.getString("name"))
        assertEquals(60, sanitized.getInt("interval"))
        assertEquals("https://example.com/health", sanitized.getString("url"))
        assertEquals("user", sanitized.getString("basic_auth_user"))
        assertFalse(sanitized.has("basic_auth_pass"))
        val sasl = sanitized.getJSONObject("kafkaProducerSaslOptions")
        assertEquals("SCRAM-SHA-512", sasl.getString("mechanism"))
        assertEquals("kafka-user", sasl.getString("username"))
        assertEquals("auth-id", sasl.getString("authorizationIdentity"))
        assertFalse(sasl.has("password"))
        assertFalse(sasl.has("secretAccessKey"))
        assertFalse(sasl.has("sessionToken"))
        assertFalse(sasl.has("accessKeyId"))

        assertTrue(isSensitiveMonitorUrl("https://user:pass@example.com/path"))
        assertTrue(isSensitiveMonitorUrl("https://example.com/path?token=123"))
        assertTrue(isSensitiveMonitorUrl("https://example.com/path#frag"))
        assertFalse(isSensitiveMonitorUrl("https://example.com/health"))
        val queryBase = JSONObject(base.toString()).put("url", "https://example.com/health?token=SECRET")
        assertFalse(sanitizeMonitorDraft(queryBase).has("url"))
    }

    @Test
    fun `restoring a draft keeps base secrets and applies saved nonsecret edits`() {
        val base = JSONObject()
            .put("name", "Old")
            .put("description", "old description")
            .put("type", "http")
            .put("url", "https://example.com/old")
            .put("interval", 60)
            .put("basic_auth_user", "old-user")
            .put("basic_auth_pass", "BASE_PASS")
            .put("bearer_token", "BASE_BEARER")
            .put("tlsKey", "BASE_KEY")
            .put("headers", JSONObject().put("X", "BASE_HEADER"))
            .put(
                "kafkaProducerSaslOptions",
                JSONObject()
                    .put("mechanism", "PLAIN")
                    .put("username", "base-user")
                    .put("authorizationIdentity", "base-auth")
                    .put("password", "BASE_KAFKA_PASS")
                    .put("secretAccessKey", "BASE_KAFKA_SECRET")
                    .put("sessionToken", "BASE_KAFKA_SESSION")
                    .put("accessKeyId", "BASE_KAFKA_ACCESS"),
            )

        val saved = sanitizeMonitorDraft(base)
        saved.put("name", "Edited")
        saved.put("description", "edited description")
        saved.put("url", "https://example.com/new")
        saved.put("interval", 120)
        saved.put("basic_auth_user", "new-user")
        // Even if a saved state was tampered with, sensitive keys must be ignored.
        saved.put("basic_auth_pass", "EVIL_PASS")
        saved.put("bearer_token", "EVIL_BEARER")
        val savedSasl = saved.getJSONObject("kafkaProducerSaslOptions")
        savedSasl.put("mechanism", "SCRAM-SHA-256")
        savedSasl.put("username", "new-kafka-user")
        savedSasl.put("password", "EVIL_KAFKA_PASS")
        savedSasl.put("secretAccessKey", "EVIL_KAFKA_SECRET")

        val restored = restoreMonitorDraft(base, saved)
        assertEquals("Edited", restored.getString("name"))
        assertEquals("edited description", restored.getString("description"))
        assertEquals("https://example.com/new", restored.getString("url"))
        assertEquals(120, restored.getInt("interval"))
        assertEquals("new-user", restored.getString("basic_auth_user"))
        assertEquals("BASE_PASS", restored.getString("basic_auth_pass"))
        assertEquals("BASE_BEARER", restored.getString("bearer_token"))
        assertEquals("BASE_KEY", restored.getString("tlsKey"))
        assertEquals("BASE_HEADER", restored.getJSONObject("headers").getString("X"))
        val sasl = restored.getJSONObject("kafkaProducerSaslOptions")
        assertEquals("SCRAM-SHA-256", sasl.getString("mechanism"))
        assertEquals("new-kafka-user", sasl.getString("username"))
        assertEquals("base-auth", sasl.getString("authorizationIdentity"))
        assertEquals("BASE_KAFKA_PASS", sasl.getString("password"))
        assertEquals("BASE_KAFKA_SECRET", sasl.getString("secretAccessKey"))
        assertEquals("BASE_KAFKA_SESSION", sasl.getString("sessionToken"))
        assertEquals("BASE_KAFKA_ACCESS", sasl.getString("accessKeyId"))
    }

    private fun maintenanceValues(
        strategy: String = "single",
        title: String = "Window",
        cron: String = "30 3 * * *",
        duration: String = "60",
        intervalDay: String = "1",
        timezone: String = "UTC",
        dateStart: String = "2026-12-20T10:00:00Z",
        dateEnd: String = "2026-12-20T11:00:00Z",
        timeStart: String = "02:00",
        timeEnd: String = "03:00",
        weekdays: Set<Int> = emptySet(),
        daysOfMonth: Set<String> = emptySet(),
    ) = MaintenanceFormValues(
        title = title,
        description = "desc",
        strategy = strategy,
        active = true,
        cron = cron,
        duration = duration,
        intervalDay = intervalDay,
        timezone = timezone,
        dateStart = dateStart,
        dateEnd = dateEnd,
        timeStart = timeStart,
        timeEnd = timeEnd,
        weekdays = weekdays,
        daysOfMonth = daysOfMonth,
    )

    @Test
    fun `maintenance validation rejects invalid duration interval and daily times`() {
        assertEquals(
            "Title is required",
            validateMaintenanceForm(maintenanceValues(title = " "), "UTC", hasScope = true),
        )
        assertEquals(
            "Select at least one monitor or status page",
            validateMaintenanceForm(maintenanceValues(), "UTC", hasScope = false),
        )
        assertEquals(
            "Use a valid IANA timezone, UTC, or SAME_AS_SERVER",
            validateMaintenanceForm(maintenanceValues(timezone = "GMT+3"), "UTC", hasScope = true),
        )
        assertEquals(
            "Duration must be greater than zero",
            validateMaintenanceForm(maintenanceValues(strategy = "cron", duration = ""), "UTC", hasScope = true),
        )
        assertEquals(
            "Duration must be greater than zero",
            validateMaintenanceForm(maintenanceValues(strategy = "cron", duration = "abc"), "UTC", hasScope = true),
        )
        assertNull(
            validateMaintenanceForm(maintenanceValues(strategy = "cron", duration = "45"), "UTC", hasScope = true),
        )
        assertEquals(
            "Interval must be greater than zero",
            validateMaintenanceForm(
                maintenanceValues(strategy = "recurring-interval", intervalDay = ""),
                "UTC",
                hasScope = true,
            ),
        )
        assertEquals(
            "Interval must be greater than zero",
            validateMaintenanceForm(
                maintenanceValues(strategy = "recurring-interval", intervalDay = "0"),
                "UTC",
                hasScope = true,
            ),
        )
        assertNull(
            validateMaintenanceForm(
                maintenanceValues(strategy = "recurring-interval", intervalDay = "2"),
                "UTC",
                hasScope = true,
            ),
        )
        assertEquals(
            "Use HH:mm for the daily time window",
            validateMaintenanceForm(
                maintenanceValues(strategy = "recurring-weekday", weekdays = setOf(1), timeStart = "", timeEnd = ""),
                "UTC",
                hasScope = true,
            ),
        )
        assertEquals(
            "Use HH:mm for the daily time window",
            validateMaintenanceForm(
                maintenanceValues(strategy = "recurring-weekday", weekdays = setOf(1), timeStart = "25:00"),
                "UTC",
                hasScope = true,
            ),
        )
        assertEquals(
            "Enter both start and end daily times, or leave both empty",
            validateMaintenanceForm(
                maintenanceValues(strategy = "recurring-weekday", weekdays = setOf(1), timeStart = "02:00", timeEnd = ""),
                "UTC",
                hasScope = true,
            ),
        )
        assertEquals(
            "Start and end daily times must be different",
            validateMaintenanceForm(
                maintenanceValues(strategy = "recurring-weekday", weekdays = setOf(1), timeStart = "02:00", timeEnd = "02:00"),
                "UTC",
                hasScope = true,
            ),
        )
        assertNull(
            validateMaintenanceForm(
                maintenanceValues(strategy = "recurring-weekday", weekdays = setOf(1, 3)),
                "UTC",
                hasScope = true,
            ),
        )
        assertEquals(
            "Start and end are required for a single maintenance window",
            validateMaintenanceForm(maintenanceValues(dateStart = "", dateEnd = ""), "UTC", hasScope = true),
        )
        assertEquals(
            "End must be after start",
            validateMaintenanceForm(
                maintenanceValues(dateStart = "2026-12-20T11:00:00Z", dateEnd = "2026-12-20T10:00:00Z"),
                "UTC",
                hasScope = true,
            ),
        )
        assertTrue(
            validateMaintenanceForm(maintenanceValues(dateStart = "bad"), "UTC", hasScope = true)!!
                .startsWith("Start date:"),
        )
    }

    @Test
    fun `maintenance payload does not silently default invalid fields or keep stale time range`() {
        val draft = JSONObject()
            .put("id", 5)
            .put("timeRange", JSONArray().put(JSONObject().put("hours", 1)).put(JSONObject().put("hours", 2)))
            .put("durationMinutes", 60)
            .put("intervalDay", 1)
            .put("unknownField", "keep")

        val single = buildMaintenancePayload(
            draft,
            maintenanceValues(timeStart = "", timeEnd = "", duration = "bad", intervalDay = ""),
            includeId = false,
        )
        assertFalse(single.has("id"))
        assertFalse(single.has("timeRange"))
        assertFalse(single.has("durationMinutes"))
        assertFalse(single.has("intervalDay"))
        assertEquals("keep", single.getString("unknownField"))

        val cron = buildMaintenancePayload(
            draft,
            maintenanceValues(strategy = "cron", duration = "45", intervalDay = "", timeStart = "", timeEnd = ""),
            includeId = true,
        )
        assertEquals(5, cron.getInt("id"))
        assertEquals(45, cron.getInt("durationMinutes"))
        assertFalse(cron.has("intervalDay"))
        assertFalse(cron.has("timeRange"))

        val recurring = buildMaintenancePayload(
            draft,
            maintenanceValues(strategy = "recurring-weekday", weekdays = setOf(3, 1), duration = "", intervalDay = "4"),
            includeId = true,
        )
        assertEquals(4, recurring.getInt("intervalDay"))
        assertFalse(recurring.has("durationMinutes"))
        val range = recurring.getJSONArray("timeRange")
        assertEquals(2, range.getJSONObject(0).getInt("hours"))
        assertEquals(3, range.getJSONObject(1).getInt("hours"))
        assertEquals(JSONArray().put(1).put(3).toString(), recurring.getJSONArray("weekdays").toString())
    }

    @Test
    fun `important events offset counts distinct live rows above oldest fetched`() {
        val fetched = listOf(
            beat(1, 1, "2026-12-20T13:00:00Z", "fetched-newer"),
            beat(1, 1, "2026-12-20T12:00:00Z", "fetched-oldest"),
        )
        val live = listOf(
            beat(1, 1, "2026-12-20T15:00:00Z", "live-1"),
            beat(1, 1, "2026-12-20T14:00:00Z", "live-2"),
            beat(1, 0, "2026-12-20T14:00:00Z", "live-2b"),
            beat(1, 1, "2026-12-20T15:00:00Z", "live-1"),
            beat(1, 1, "2026-12-20T13:00:00Z", "fetched-newer"),
            beat(1, 1, "2026-12-20T11:00:00Z", "older-than-oldest"),
        )
        // Unique live identities above oldest: live-1, live-2, live-2b = 3.
        assertEquals(5, importantEventsRequestOffset(fetched, live, reset = false))
        assertEquals(0, importantEventsRequestOffset(fetched, live, reset = true))
        assertEquals(0, importantEventsRequestOffset(emptyList(), live, reset = false))
    }

    @Test
    fun `important events page merge deduplicates canonical identities`() {
        val a = beat(1, 1, "2026-12-20T13:00:00Z", "a")
        val b = beat(1, 0, "2026-12-20T12:00:00Z", "b")
        val c = beat(1, 1, "2026-12-20T11:00:00Z", "c")
        val merged = mergeImportantEventsPage(listOf(a, b), listOf(b, c, a), reset = false)
        assertEquals(listOf(a, b, c), merged)
        val reset = mergeImportantEventsPage(listOf(a, b), listOf(b, c), reset = true)
        assertEquals(listOf(b, c), reset)
    }

    @Test
    fun `incident pagination merge deduplicates rows by id`() {
        val existing = listOf(
            JSONObject().put("id", 1).put("title", "one"),
            JSONObject().put("id", 2).put("title", "two"),
        )
        val page = listOf(
            JSONObject().put("id", 2).put("title", "two-again"),
            JSONObject().put("id", 3).put("title", "three"),
        )
        val appended = mergeIncidentRows(existing, page, append = true)
        assertEquals(listOf(1L, 2L, 3L), appended.map { it.getLong("id") })
        val replaced = mergeIncidentRows(existing, page, append = false)
        assertEquals(listOf(2L, 3L), replaced.map { it.getLong("id") })
    }
}
