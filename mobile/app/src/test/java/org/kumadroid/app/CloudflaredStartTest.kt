package org.kumadroid.app

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.kumadroid.app.data.CloudflaredStartOutcome
import org.kumadroid.app.data.awaitCloudflaredStart

class CloudflaredStartTest {

    @Test
    fun `start resolves when cloudflared reports running`() = runBlocking {
        val running = MutableStateFlow(false)
        val error = MutableStateFlow("")
        val event = launch {
            delay(20)
            running.value = true
        }
        assertEquals(
            CloudflaredStartOutcome.Started,
            awaitCloudflaredStart(running, error, timeoutMs = 5_000),
        )
        event.join()
    }

    @Test
    fun `start fails immediately when the server emits an error`() = runBlocking {
        val running = MutableStateFlow(false)
        val error = MutableStateFlow("")
        val event = launch {
            delay(20)
            error.value = "Invalid tunnel token"
        }
        val startedAt = System.currentTimeMillis()
        assertEquals(
            CloudflaredStartOutcome.Failed,
            awaitCloudflaredStart(running, error, timeoutMs = 5_000),
        )
        event.join()
        assertEquals(true, System.currentTimeMillis() - startedAt < 2_000)
    }

    @Test
    fun `start times out when nothing happens`() = runBlocking {
        val running = MutableStateFlow(false)
        val error = MutableStateFlow("")
        assertEquals(
            CloudflaredStartOutcome.TimedOut,
            awaitCloudflaredStart(running, error, timeoutMs = 50),
        )
    }
}
