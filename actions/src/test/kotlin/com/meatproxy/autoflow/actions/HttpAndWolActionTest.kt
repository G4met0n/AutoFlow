package com.meatproxy.autoflow.actions

import com.meatproxy.autoflow.engine.expr.ExpressionEvaluator
import com.meatproxy.autoflow.engine.expr.TemplateInterpolator
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import com.meatproxy.autoflow.engine.spi.InterpolatedResult
import com.meatproxy.autoflow.engine.spi.UiAutomationPort
import com.meatproxy.autoflow.engine.spi.UiNodeInfo
import com.meatproxy.autoflow.engine.spi.UiNodeSelector
import com.meatproxy.autoflow.engine.spi.VariableReadView
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HttpAndWolActionTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private val fakeClock = object : Clock {
        override fun nowEpochMs() = 1_700_000_000_000L
        override fun nowNanoTime() = System.nanoTime()
        override fun currentThreadCpuTimeNanos() = 0L
    }

    private fun fakeContext(vars: Map<String, TrackedValue> = emptyMap()): ExecutionContext {
        val readView = object : VariableReadView {
            override fun readBare(name: String) = vars[name] ?: TrackedValue.NULL
            override fun readScoped(scope: String, name: String) = vars[name] ?: TrackedValue.NULL
            override fun snapshotLocals() = vars
        }
        val evaluator = ExpressionEvaluator(fakeClock)
        val interpolator = TemplateInterpolator(evaluator)
        return object : ExecutionContext {
            override val runId = "run-1"
            override val automationId = "auto-1"
            override val currentNodeId = "node-1"
            override val isDryRun = false
            override val triggerPayload = emptyMap<String, VariableValue>()
            override val variables = readView
            override fun interpolate(template: String): InterpolatedResult =
                interpolator.interpolate(template, readView)
            override fun evalExpression(expression: String): TrackedValue =
                evaluator.evaluate(expression, readView)
        }
    }

    @Test
    fun `http GET interpolates headers, parses JSON, extracts jsonPath, and propagates secret taint`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"user":{"name":"Ada","role":"admin"}}""")
        )
        val exec = HttpRequestActionExecutor()
        val ctx = fakeContext(
            mapOf("apiToken" to TrackedValue(VariableValue.Str("super-secret"), isSecret = true))
        )
        val config = buildJsonObject {
            put("method", "GET")
            put("url", server.url("/v1/profile").toString())
            putJsonObject("headers") {
                put("Authorization", "Bearer {{ apiToken }}")
            }
            put("jsonPath", "$.user.name")
        }

        val res = exec.execute(config, ctx) as ActionResult.Success
        val obj = res.output as VariableValue.Obj
        assertEquals(VariableValue.IntVal(200), obj.entries["status"])
        assertEquals(VariableValue.Bool(true), obj.entries["ok"])
        assertEquals(VariableValue.Str("Ada"), obj.entries["extracted"])
        assertTrue(res.containsSecret)

        val recorded = server.takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("Bearer super-secret", recorded.getHeader("Authorization"))
    }

    @Test
    fun `http POST sends JSON body`() = runTest {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":42}"""))
        val exec = HttpRequestActionExecutor()
        val ctx = fakeContext(mapOf("city" to TrackedValue(VariableValue.Str("Prague"))))
        val config = buildJsonObject {
            put("method", "POST")
            put("url", server.url("/items").toString())
            put("body", """{"city":"{{ city }}"}""")
            put("jsonPath", "$.id")
        }

        val res = exec.execute(config, ctx) as ActionResult.Success
        val obj = res.output as VariableValue.Obj
        assertEquals(VariableValue.IntVal(201), obj.entries["status"])
        assertEquals(VariableValue.IntVal(42), obj.entries["extracted"])
        assertFalse(res.containsSecret)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("""{"city":"Prague"}""", req.body.readUtf8())
    }

    @Test
    fun `wake on lan magic packet has 6 FF bytes and 16 MAC repetitions`() {
        val packet = WakeOnLanActionExecutor.buildMagicPacket("AA:BB:CC:DD:EE:FF")
        assertEquals(102, packet.size)
        for (i in 0 until 6) assertEquals(0xFF.toByte(), packet[i])
        val expected = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte())
        for (rep in 0 until 16) {
            for (b in 0 until 6) {
                assertEquals(expected[b], packet[6 + rep * 6 + b])
            }
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `wake on lan rejects invalid MAC address`() {
        WakeOnLanActionExecutor.buildMagicPacket("not-a-mac")
    }

    @Test
    fun `ui automation actions delegate to UiAutomationPort`() = runTest {
        var lastClick: UiNodeSelector? = null
        var lastLongClick: UiNodeSelector? = null
        var lastSwipe: String? = null
        var lastInput: Pair<UiNodeSelector, String>? = null
        val port = object : UiAutomationPort {
            override suspend fun click(selector: UiNodeSelector): Boolean {
                lastClick = selector
                return true
            }
            override suspend fun longClick(selector: UiNodeSelector): Boolean {
                lastLongClick = selector
                return true
            }
            override suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long, usePercent: Boolean): Boolean {
                lastSwipe = "$x1,$y1->$x2,$y2:$durationMs:$usePercent"
                return true
            }
            override suspend fun inputText(selector: UiNodeSelector, text: String): Boolean {
                lastInput = selector to text
                return true
            }
            override suspend fun readScreenHierarchy(): UiNodeInfo =
                UiNodeInfo(text = "OK", viewId = "btn_ok", packageName = "com.example", clickable = true)
        }
        val ctx = fakeContext(mapOf("msg" to TrackedValue(VariableValue.Str("Hello"))))

        assertTrue(UiClickActionExecutor(port).execute(buildJsonObject { put("text", "Submit") }, ctx) is ActionResult.Success)
        assertEquals("Submit", lastClick?.text)

        assertTrue(UiClickActionExecutor(port).execute(buildJsonObject { put("viewId", "row_1"); put("longClick", true) }, ctx) is ActionResult.Success)
        assertEquals("row_1", lastLongClick?.viewId)

        assertTrue(UiGestureActionExecutor(port).execute(buildJsonObject { put("x1", 10f); put("y1", 80f); put("x2", 10f); put("y2", 20f); put("durationMs", 250L) }, ctx) is ActionResult.Success)
        assertEquals("10.0,80.0->10.0,20.0:250:true", lastSwipe)

        assertTrue(UiTextInputActionExecutor(port).execute(buildJsonObject { put("viewId", "et_msg"); put("text", "{{ msg }}!") }, ctx) is ActionResult.Success)
        assertEquals("et_msg", lastInput?.first?.viewId)
        assertEquals("Hello!", lastInput?.second)

        val readRes = UiReadScreenActionExecutor(port).execute(buildJsonObject {}, ctx) as ActionResult.Success
        val rootObj = readRes.output as VariableValue.Obj
        assertEquals(VariableValue.Str("com.example"), rootObj.entries["package"])
        assertEquals(VariableValue.Str("btn_ok"), rootObj.entries["viewId"])
    }
}
