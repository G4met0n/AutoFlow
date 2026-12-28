package com.meatproxy.autoflow.constraints

import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.DeviceStateCachePort
import com.meatproxy.autoflow.engine.spi.DeviceStateSnapshot
import com.meatproxy.autoflow.engine.spi.EvaluationContext
import com.meatproxy.autoflow.engine.spi.InterpolatedResult
import com.meatproxy.autoflow.engine.spi.VariableReadView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BuiltinConstraintsTest {

    private class FixedClock(val epochMs: Long) : Clock {
        override fun nowEpochMs() = epochMs
        override fun nowNanoTime() = 0L
    }

    private class FakeCache(initial: DeviceStateSnapshot = DeviceStateSnapshot()) : DeviceStateCachePort {
        private val flow = MutableStateFlow(initial)
        override val state: StateFlow<DeviceStateSnapshot> = flow
        override fun update(transform: (DeviceStateSnapshot) -> DeviceStateSnapshot) = flow.update(transform)
    }

    private val dummyCtx = object : EvaluationContext {
        override val automationId = "a1"
        override val runId = "r1"
        override val triggerPayload = emptyMap<String, VariableValue>()
        override val variables = object : VariableReadView {
            override fun readBare(name: String) = TrackedValue.NULL
            override fun readScoped(scope: String, name: String) = TrackedValue.NULL
            override fun snapshotLocals() = emptyMap<String, TrackedValue>()
        }
        override fun interpolate(template: String) = InterpolatedResult(template, false)
        override fun evalExpression(expression: String) = TrackedValue(VariableValue.Bool(expression == "true"))
    }

    @Test
    fun `time window handles daytime and overnight wraparound`() = runTest {
        val lateNight = ZonedDateTime.of(2026, 6, 1, 23, 30, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
        val eval = TimeWindowConstraintEvaluator(FixedClock(lateNight))

        assertTrue(eval.evaluate(buildJsonObject { put("start", "22:00"); put("end", "06:00") }, dummyCtx).matched)
        assertFalse(eval.evaluate(buildJsonObject { put("start", "09:00"); put("end", "17:00") }, dummyCtx).matched)
    }

    @Test
    fun `day of week matches ISO day number`() = runTest {
        // 2026-12-28 is Monday (1)
        val monday = ZonedDateTime.of(2026, 12, 28, 12, 0, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
        val eval = DayOfWeekConstraintEvaluator(FixedClock(monday))
        assertTrue(eval.evaluate(buildJsonObject { put("days", JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(2)))) }, dummyCtx).matched)
        assertFalse(eval.evaluate(buildJsonObject { put("days", JsonArray(listOf(JsonPrimitive(6), JsonPrimitive(7)))) }, dummyCtx).matched)
    }

    @Test
    fun `active app and geofence presence evaluate directly from cache`() = runTest {
        val cache = FakeCache(DeviceStateSnapshot(foregroundPackage = "com.example.video", activeGeofenceIds = setOf("home")))
        val appEval = ActiveAppConstraintEvaluator(cache)
        val geoEval = GeofencePresenceConstraintEvaluator(cache)

        assertTrue(appEval.evaluate(buildJsonObject { put("packageName", "com.example.video") }, dummyCtx).matched)
        assertFalse(appEval.evaluate(buildJsonObject { put("packageName", "com.other") }, dummyCtx).matched)
        assertTrue(geoEval.evaluate(buildJsonObject { put("geofenceId", "home"); put("inside", true) }, dummyCtx).matched)
        assertFalse(geoEval.evaluate(buildJsonObject { put("geofenceId", "office"); put("inside", true) }, dummyCtx).matched)
    }
}
