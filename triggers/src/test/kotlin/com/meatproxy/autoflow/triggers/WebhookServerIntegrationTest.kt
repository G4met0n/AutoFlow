package com.meatproxy.autoflow.triggers

import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.WebhookEndpointConfig
import com.meatproxy.autoflow.triggers.network.LocalWebhookServerManager
import com.meatproxy.autoflow.triggers.network.MqttTriggerAdapter
import com.meatproxy.autoflow.triggers.network.WebhookTriggerAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

class WebhookServerIntegrationTest {

    private val fakeClock = object : Clock {
        override fun nowEpochMs() = 1_700_000_000_000L
        override fun nowNanoTime() = System.nanoTime()
        override fun currentThreadCpuTimeNanos() = 0L
    }

    @Test
    fun `webhook server enforces bearer auth, emits TriggerSignal, and stops cleanly`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val mgr = LocalWebhookServerManager(fakeClock)
        try {
            mgr.reconcileEndpoints(
                listOf(
                    WebhookEndpointConfig(
                        automationId = "auto-wh",
                        triggerId = "t-wh",
                        port = port,
                        path = "/hook",
                        method = "POST",
                        authToken = "secret123"
                    )
                )
            )
            assertTrue(mgr.isRunning.value)

            val signalDeferred = async {
                withTimeout(5_000L) { mgr.events.first() }
            }

            // Unauthorized request -> 401
            val unauthCode = withContext(Dispatchers.IO) {
                val conn = (URL("http://127.0.0.1:$port/hook").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 3_000
                    readTimeout = 3_000
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { it.write("""{"temp":24}""".toByteArray()) }
                conn.responseCode.also { conn.disconnect() }
            }
            assertEquals(401, unauthCode)

            // Authorized request -> 200 and emits TriggerSignal
            val authCode = withContext(Dispatchers.IO) {
                val conn = (URL("http://127.0.0.1:$port/hook").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 3_000
                    readTimeout = 3_000
                    setRequestProperty("Authorization", "Bearer secret123")
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { it.write("""{"temp":24}""".toByteArray()) }
                conn.responseCode.also { conn.disconnect() }
            }
            assertEquals(200, authCode)

            val sig: TriggerSignal = signalDeferred.await()
            assertEquals(WebhookTriggerAdapter.TYPE_ID, sig.triggerTypeId)
            assertEquals("auto-wh", sig.automationIdHint)
            assertEquals(VariableValue.Str("POST"), sig.payload["method"])
            assertEquals(VariableValue.Str("/hook"), sig.payload["path"])
            val jsonObj = sig.payload["json"] as VariableValue.Obj
            assertEquals(VariableValue.IntVal(24), jsonObj.entries["temp"])
        } finally {
            mgr.reconcileEndpoints(emptyList())
        }
        assertFalse(mgr.isRunning.value)
    }

    @Test
    fun `mqttTopicMatches handles exact, single-level +, and multi-level # wildcards`() {
        assertTrue(MqttTriggerAdapter.mqttTopicMatches("home/living/temp", "home/living/temp"))
        assertFalse(MqttTriggerAdapter.mqttTopicMatches("home/living/temp", "home/kitchen/temp"))
        assertTrue(MqttTriggerAdapter.mqttTopicMatches("home/+/temp", "home/kitchen/temp"))
        assertFalse(MqttTriggerAdapter.mqttTopicMatches("home/+/temp", "home/floor1/kitchen/temp"))
        assertTrue(MqttTriggerAdapter.mqttTopicMatches("home/#", "home/floor1/kitchen/temp"))
        assertTrue(MqttTriggerAdapter.mqttTopicMatches("#", "anything/at/all"))
        assertFalse(MqttTriggerAdapter.mqttTopicMatches("", "home/temp"))
    }
}
