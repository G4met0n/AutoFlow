package com.meatproxy.autoflow.actions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import com.meatproxy.autoflow.engine.spi.InterpolatedResult
import com.meatproxy.autoflow.engine.spi.VariableReadView
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BuiltinActionsTest {

    private fun fakeCtx(dryRun: Boolean = false) = object : ExecutionContext {
        override val automationId = "a1"
        override val runId = "r1"
        override val currentNodeId = "n1"
        override val isDryRun = dryRun
        override val triggerPayload = emptyMap<String, VariableValue>()
        override val variables = object : VariableReadView {
            override fun readBare(name: String) = TrackedValue.NULL
            override fun readScoped(scope: String, name: String) = TrackedValue.NULL
            override fun snapshotLocals() = emptyMap<String, TrackedValue>()
        }
        override fun interpolate(template: String) = InterpolatedResult(template, template.contains("SECRET"))
        override fun evalExpression(expression: String) = TrackedValue.NULL
    }

    @Test
    fun `file action writes reads appends copies and deletes inside app storage`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val executor = FileActionExecutor(ctx)
        val execCtx = fakeCtx()

        assertTrue(executor.execute(buildJsonObject { put("operation", "write"); put("path", "test/hello.txt"); put("content", "Hello ") }, execCtx) is ActionResult.Success)
        assertTrue(executor.execute(buildJsonObject { put("operation", "append"); put("path", "test/hello.txt"); put("content", "World") }, execCtx) is ActionResult.Success)
        val read = executor.execute(buildJsonObject { put("operation", "read"); put("path", "test/hello.txt") }, execCtx) as ActionResult.Success
        assertEquals("Hello World", read.output.asDisplayString())

        assertTrue(executor.execute(buildJsonObject { put("operation", "copy"); put("path", "test/hello.txt"); put("destination", "test/copy.txt") }, execCtx) is ActionResult.Success)
        val del = executor.execute(buildJsonObject { put("operation", "delete"); put("path", "test/copy.txt") }, execCtx) as ActionResult.Success
        assertEquals(true, del.output.asBool())
    }

    @Test
    fun `log action redacts secret tainted messages`() = runTest {
        val executor = LogActionExecutor()
        val res = executor.execute(buildJsonObject { put("message", "Bearer SECRET") }, fakeCtx()) as ActionResult.Success
        assertTrue(res.containsSecret)
        assertEquals(TrackedValue.REDACTED, res.summary)
    }

    @Test
    fun `volume action captures snapshot and executes cleanly in dry run`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val executor = VolumeActionExecutor(ctx)
        val snap = executor.captureRestorableSnapshot(buildJsonObject { put("stream", "media"); put("percent", 50) }, fakeCtx(true))
        assertTrue(snap != null && snap.settingKey == "volume.media")
        val res = executor.execute(buildJsonObject { put("stream", "media"); put("percent", 50) }, fakeCtx(true))
        assertTrue(res is ActionResult.Success)
    }
}
