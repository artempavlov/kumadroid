package org.kumadroid.app

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kumadroid.app.ui.Navigator
import org.kumadroid.app.ui.NavigatorSaver
import org.kumadroid.app.ui.Screen

class NavigatorSaverTest {

    private val scope = object : SaverScope {
        override fun canBeSaved(value: Any): Boolean = true
    }

    @Test
    fun `round trips every navigation argument`() {
        val navigator = Navigator()
        navigator.push(Screen.MonitorDetail(42))
        navigator.push(Screen.MonitorEdit(id = 7, parent = 3, cloneFrom = 9))
        navigator.push(Screen.NotificationEdit(notificationId = 12))
        navigator.push(Screen.MaintenanceEdit(id = 5, cloneFrom = 6))
        navigator.push(Screen.StatusPageEdit("status-page"))

        val encoded = with(NavigatorSaver) { scope.save(navigator) }
        assertNotNull(encoded)

        val restored = NavigatorSaver.restore(encoded!!)
        assertNotNull(restored)
        assertEquals(navigator.stack.toList(), restored!!.stack.toList())
    }

    @Test
    fun `notification route saves only its id and no draft JSON`() {
        val navigator = Navigator()
        navigator.push(Screen.NotificationEdit(notificationId = 42))

        val encoded = with(NavigatorSaver) { scope.save(navigator) }
        assertNotNull(encoded)
        assertTrue(encoded!!.contains("\"id\":42"))
        assertFalse(encoded.contains("draft"))
        assertFalse(encoded.contains("discordWebhookUrl"))
    }

    @Test
    fun `restores null notification draft instead of literal null string`() {
        val restored = NavigatorSaver.restore("""[{"kind":"notificationEdit","draft":null}]""")
        assertNotNull(restored)
        assertEquals(listOf(Screen.NotificationEdit(null)), restored!!.stack.toList())
    }

    @Test
    fun `restores legacy notification draft as id without retaining secrets`() {
        val restored = NavigatorSaver.restore(
            """[{"kind":"notificationEdit","draft":"{\"id\":17,\"name\":\"Discord\",\"discordWebhookUrl\":\"https://secret\"}"}]""",
        )
        assertNotNull(restored)
        assertEquals(listOf(Screen.NotificationEdit(17)), restored!!.stack.toList())
        val encoded = with(NavigatorSaver) { scope.save(restored) }
        assertNotNull(encoded)
        assertFalse(encoded!!.contains("secret"))
        assertFalse(encoded.contains("draft"))
    }
}
