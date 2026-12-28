package com.meatproxy.autoflow.actions

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.meatproxy.autoflow.data.plugin.PluginBundleCodec
import com.meatproxy.autoflow.engine.expr.ExpressionEvaluator
import com.meatproxy.autoflow.engine.expr.TemplateInterpolator
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.plugin.TaskerPluginContract
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import com.meatproxy.autoflow.engine.spi.InterpolatedResult
import com.meatproxy.autoflow.engine.spi.VariableReadView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskerPluginProtocolTest {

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
            override val runId = "run-plugin"
            override val automationId = "auto-plugin"
            override val currentNodeId = "node-plugin"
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
    fun `PluginBundleCodec round-trips bundles and rejects oversized payloads`() {
        val nested = Bundle().apply { putString("inner", "ok") }
        val original = Bundle().apply {
            putString("name", "AutoFlow")
            putInt("count", 7)
            putBoolean("flag", true)
            putBundle("nested", nested)
        }
        val encoded = PluginBundleCodec.encode(original)
        val decoded = PluginBundleCodec.decode(encoded)

        assertEquals("AutoFlow", decoded.getString("name"))
        assertEquals(7, decoded.getInt("count"))
        assertEquals(true, decoded.getBoolean("flag"))
        assertEquals("ok", decoded.getBundle("nested")?.getString("inner"))

        val huge = Bundle().apply {
            putString("blob", "A".repeat(TaskerPluginContract.MAX_BUNDLE_BYTES + 1024))
        }
        var threw = false
        try {
            PluginBundleCodec.encode(huge)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected oversized bundle to be rejected", threw)
    }

    @Test
    fun `replaceTaskerVariables substitutes listed keys and propagates secret taint`() {
        val bundle = Bundle().apply {
            putString("header", "Bearer %token at %battery%")
            putString("untouched", "Literal %token")
            putString(TaskerPluginContract.EXTRA_VARIABLE_REPLACE_KEYS, "header")
        }
        val (updated, isSecret) = PluginBundleCodec.replaceTaskerVariables(bundle) { key ->
            when (key) {
                "token" -> "s3cr3t" to true
                "battery" -> "88" to false
                else -> null to false
            }
        }
        assertTrue(isSecret)
        assertEquals("Bearer s3cr3t at 88%", updated.getString("header"))
        assertEquals("Literal %token", updated.getString("untouched"))

        val (cleanUpdated, cleanSecret) = PluginBundleCodec.replaceTaskerVariables(bundle) { key ->
            if (key == "battery") "90" to false else null to false
        }
        assertFalse(cleanSecret)
        assertEquals("Bearer %token at 90%", cleanUpdated.getString("header"))
    }

    @Test
    fun `TaskerSettingActionExecutor handles synchronous RESULT_CODE_OK and returns vars`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        var capturedHeader: String? = null
        val fakePlugin = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val b = intent.getBundleExtra(TaskerPluginContract.EXTRA_BUNDLE)
                capturedHeader = b?.getString("cmd")
                val vars = Bundle().apply {
                    putString("%status", "done")
                    putInt("code", 200)
                }
                val extras = getResultExtras(true)
                extras.putBundle(TaskerPluginContract.EXTRA_VARS_BUNDLE, vars)
                resultCode = TaskerPluginContract.RESULT_CODE_OK
            }
        }
        ContextCompat.registerReceiver(
            app,
            fakePlugin,
            IntentFilter(TaskerPluginContract.ACTION_FIRE_SETTING),
            ContextCompat.RECEIVER_EXPORTED
        )
        try {
            val payloadBundle = Bundle().apply {
                putString("cmd", "ping %target ({{ upper(env) }}) tok={{ apiKey }}")
                putString(TaskerPluginContract.EXTRA_VARIABLE_REPLACE_KEYS, "cmd")
            }
            val exec = TaskerSettingActionExecutor(app)
            val execCtx = fakeContext(
                mapOf(
                    "target" to TrackedValue(VariableValue.Str("router")),
                    "env" to TrackedValue(VariableValue.Str("prod")),
                    "apiKey" to TrackedValue(VariableValue.Str("k-99"), isSecret = true)
                )
            )
            val cfg = buildJsonObject {
                put("packageName", app.packageName)
                put("bundleBase64", PluginBundleCodec.encode(payloadBundle))
                put("blurb", "Ping Router")
                put("timeoutMs", 3_000L)
            }

            val deferred = async(Dispatchers.Default) { exec.execute(cfg, execCtx) }
            // Pump Robolectric main looper until ordered broadcast completes
            var waited = 0
            while (!deferred.isCompleted && waited < 300) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
                waited++
            }
            val res = deferred.await() as ActionResult.Success
            assertEquals("ping router (PROD) tok=k-99", capturedHeader)
            assertTrue(res.containsSecret)
            val obj = res.output as VariableValue.Obj
            assertEquals(VariableValue.Str("done"), obj.entries["status"])
            assertEquals(VariableValue.IntVal(200), obj.entries["code"])
        } finally {
            app.unregisterReceiver(fakePlugin)
        }
    }

    @Test
    fun `TaskerSettingActionExecutor handles async RESULT_CODE_PENDING via completion receiver`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val callbackUri = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val fakePlugin = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                resultCode = TaskerPluginContract.RESULT_CODE_PENDING
                callbackUri.set(intent.getStringExtra(TaskerPluginContract.EXTRA_RESULT_CALLBACK))
            }
        }
        ContextCompat.registerReceiver(
            app,
            fakePlugin,
            IntentFilter(TaskerPluginContract.ACTION_FIRE_SETTING),
            ContextCompat.RECEIVER_EXPORTED
        )
        try {
            val exec = TaskerSettingActionExecutor(app)
            val cfg = buildJsonObject {
                put("packageName", app.packageName)
                put("blurb", "Async Job")
                put("timeoutMs", 4_000L)
            }
            val deferred = async(Dispatchers.Default) { exec.execute(cfg, fakeContext()) }
            var waited = 0
            while (callbackUri.get() == null && waited < 200) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
                waited++
            }
            val uri = callbackUri.get() ?: error("Plugin never received callback URI")
            val completeIntent = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply {
                putExtra(TaskerPluginResultReceiver.EXTRA_RESULT_CODE, TaskerPluginContract.RESULT_CODE_OK)
                putExtra(
                    TaskerPluginContract.EXTRA_VARS_BUNDLE,
                    Bundle().apply { putString("%job_state", "finished") }
                )
            }
            TaskerPluginResultReceiver().onReceive(app, completeIntent)

            var finishWait = 0
            while (!deferred.isCompleted && finishWait < 200) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
                finishWait++
            }
            val rawRes = deferred.await()
            assertTrue("Expected ActionResult.Success but got $rawRes", rawRes is ActionResult.Success)
            val res = rawRes as ActionResult.Success
            val obj = res.output as VariableValue.Obj
            assertEquals(VariableValue.Str("finished"), obj.entries["job_state"])
        } finally {
            app.unregisterReceiver(fakePlugin)
        }
    }

    @Test
    fun `TaskerSettingActionExecutor maps RESULT_CODE_FAILED error vars to Failure`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fakePlugin = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val extras = getResultExtras(true)
                extras.putBundle(
                    TaskerPluginContract.EXTRA_VARS_BUNDLE,
                    Bundle().apply {
                        putInt(TaskerPluginContract.EXTRA_VAR_ERROR_CODE, 42)
                        putString(TaskerPluginContract.EXTRA_VAR_ERROR_MESSAGE, "Device offline")
                    }
                )
                resultCode = TaskerPluginContract.RESULT_CODE_FAILED
            }
        }
        ContextCompat.registerReceiver(
            app,
            fakePlugin,
            IntentFilter(TaskerPluginContract.ACTION_FIRE_SETTING),
            ContextCompat.RECEIVER_EXPORTED
        )
        try {
            val exec = TaskerSettingActionExecutor(app)
            val cfg = buildJsonObject {
                put("packageName", app.packageName)
                put("timeoutMs", 3_000L)
            }
            val deferred = async(Dispatchers.Default) { exec.execute(cfg, fakeContext()) }
            var waited = 0
            while (!deferred.isCompleted && waited < 300) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
                waited++
            }
            val fail = deferred.await() as ActionResult.Failure
            assertEquals("PLUGIN_FAILED_42", fail.code)
            assertEquals("Device offline", fail.message)
        } finally {
            app.unregisterReceiver(fakePlugin)
        }
    }
}
