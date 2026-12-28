package com.meatproxy.autoflow.triggers.sensor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.sqrt
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Battery-disciplined sensor listener wrapper:
 * - Uses `SENSOR_DELAY_NORMAL` / `SENSOR_DELAY_UI` with hardware FIFO batching (`maxReportLatencyUs`).
 * - Automatically unregisters on `ACTION_SCREEN_OFF` unless rule explicitly sets `keepActiveScreenOff = true`.
 */
abstract class BaseSensorTriggerAdapter(
    private val context: Context,
    private val clock: Clock,
    private val sensorType: Int,
    private val maxReportLatencyUs: Int = 200_000,
    private val samplingPeriodUs: Int = SensorManager.SENSOR_DELAY_NORMAL
) : TriggerAdapter {

    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE

    protected abstract fun onSensorSample(
        event: SensorEvent,
        binding: ActiveTriggerBinding,
        nowMs: Long
    ): TriggerSignal?

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val sm = context.getSystemService(SensorManager::class.java)
        val sensor = sm?.getDefaultSensor(sensorType)
        if (sm == null || sensor == null) {
            awaitClose { }
            return@callbackFlow
        }

        val allowScreenOff = bindings.any {
            it.config["keepActiveScreenOff"]?.jsonPrimitive?.booleanOrNull == true
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val now = clock.nowEpochMs()
                for (b in bindings) {
                    val sig = onSensorSample(event, b, now)
                    if (sig != null) trySend(sig)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        fun register() {
            sm.registerListener(listener, sensor, samplingPeriodUs, maxReportLatencyUs)
        }

        fun unregister() {
            runCatching { sm.unregisterListener(listener) }
        }

        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (allowScreenOff) return
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> unregister()
                    Intent.ACTION_SCREEN_ON -> register()
                }
            }
        }

        val pm = context.getSystemService(PowerManager::class.java)
        if (allowScreenOff || pm?.isInteractive != false) {
            register()
        }

        if (!allowScreenOff) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }

        awaitClose {
            unregister()
            if (!allowScreenOff) {
                runCatching { context.unregisterReceiver(screenReceiver) }
            }
        }
    }
}

@Singleton
class ShakeTriggerAdapter @Inject constructor(
    @ApplicationContext context: Context,
    clock: Clock
) : BaseSensorTriggerAdapter(
    context, clock, Sensor.TYPE_ACCELEROMETER,
    maxReportLatencyUs = 100_000, samplingPeriodUs = SensorManager.SENSOR_DELAY_UI
) {
    override val typeId: String = TYPE_ID
    private var lastShakeMs = 0L

    override fun onSensorSample(event: SensorEvent, binding: ActiveTriggerBinding, nowMs: Long): TriggerSignal? {
        val threshold = binding.config["thresholdG"]?.jsonPrimitive?.doubleOrNull ?: 2.4
        val x = event.values[0] / SensorManager.GRAVITY_EARTH
        val y = event.values[1] / SensorManager.GRAVITY_EARTH
        val z = event.values[2] / SensorManager.GRAVITY_EARTH
        val gForce = sqrt((x * x + y * y + z * z).toDouble())
        if (gForce >= threshold && nowMs - lastShakeMs > 800L) {
            lastShakeMs = nowMs
            return TriggerSignal(
                TYPE_ID, binding.triggerId, binding.automationId, nowMs,
                payload = mapOf("g_force" to VariableValue.DoubleVal(gForce))
            )
        }
        return null
    }

    companion object { const val TYPE_ID = "trigger.shake" }
}

@Singleton
class ShakeTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ShakeTriggerAdapter.TYPE_ID
    override val displayName = "Device Shake"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Sensors"
    override val sensorTypeId = "accelerometer"
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val fgsDescription = "Shake sensor (screen-on gated)"
    override fun summarize(config: JsonObject) = "Shake >= ${config["thresholdG"]?.jsonPrimitive?.doubleOrNull ?: 2.4}G"
}

@Singleton
class FlipTriggerAdapter @Inject constructor(
    @ApplicationContext context: Context,
    clock: Clock
) : BaseSensorTriggerAdapter(context, clock, Sensor.TYPE_ACCELEROMETER, maxReportLatencyUs = 300_000) {
    override val typeId: String = TYPE_ID
    private var wasFaceDown = false

    override fun onSensorSample(event: SensorEvent, binding: ActiveTriggerBinding, nowMs: Long): TriggerSignal? {
        val z = event.values[2]
        val faceDown = z < -7.5f
        if (faceDown != wasFaceDown && faceDown) {
            wasFaceDown = true
            return TriggerSignal(
                TYPE_ID, binding.triggerId, binding.automationId, nowMs,
                payload = mapOf("face_down" to VariableValue.Bool(true)),
                isStateActive = true
            )
        } else if (z > 5.0f) {
            wasFaceDown = false
        }
        return null
    }

    companion object { const val TYPE_ID = "trigger.flip" }
}

@Singleton
class FlipTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = FlipTriggerAdapter.TYPE_ID
    override val displayName = "Flip Face Down"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Sensors"
    override val sensorTypeId = "accelerometer"
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val fgsDescription = "Flip sensor (screen-on gated)"
    override fun summarize(config: JsonObject) = "Device flipped face down"
}

@Singleton
class ProximityTriggerAdapter @Inject constructor(
    @ApplicationContext context: Context,
    clock: Clock
) : BaseSensorTriggerAdapter(context, clock, Sensor.TYPE_PROXIMITY, maxReportLatencyUs = 0) {
    override val typeId: String = TYPE_ID

    override fun onSensorSample(event: SensorEvent, binding: ActiveTriggerBinding, nowMs: Long): TriggerSignal? {
        val near = event.values[0] < 3.0f
        val wantNear = binding.config["near"]?.jsonPrimitive?.booleanOrNull ?: true
        if (near == wantNear) {
            return TriggerSignal(
                TYPE_ID, binding.triggerId, binding.automationId, nowMs,
                payload = mapOf("near" to VariableValue.Bool(near)),
                isStateActive = near
            )
        }
        return null
    }

    companion object { const val TYPE_ID = "trigger.proximity" }
}

@Singleton
class ProximityTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ProximityTriggerAdapter.TYPE_ID
    override val displayName = "Proximity Sensor"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Sensors"
    override val sensorTypeId = "proximity"
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val fgsDescription = "Proximity sensor"
    override fun summarize(config: JsonObject) =
        if (config["near"]?.jsonPrimitive?.booleanOrNull == false) "Proximity far" else "Proximity near"
}

@Singleton
class LightTriggerAdapter @Inject constructor(
    @ApplicationContext context: Context,
    clock: Clock
) : BaseSensorTriggerAdapter(context, clock, Sensor.TYPE_LIGHT, maxReportLatencyUs = 500_000) {
    override val typeId: String = TYPE_ID

    override fun onSensorSample(event: SensorEvent, binding: ActiveTriggerBinding, nowMs: Long): TriggerSignal? {
        val lux = event.values[0].toDouble()
        val below = binding.config["belowLux"]?.jsonPrimitive?.doubleOrNull
        val above = binding.config["aboveLux"]?.jsonPrimitive?.doubleOrNull
        val matched = (below == null || lux <= below) && (above == null || lux >= above)
        return if (matched) TriggerSignal(
            TYPE_ID, binding.triggerId, binding.automationId, nowMs,
            payload = mapOf("lux" to VariableValue.DoubleVal(lux)),
            isStateActive = true
        ) else null
    }

    companion object { const val TYPE_ID = "trigger.light" }
}

@Singleton
class LightTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = LightTriggerAdapter.TYPE_ID
    override val displayName = "Ambient Light"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Sensors"
    override val sensorTypeId = "light"
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val fgsDescription = "Ambient light sensor (screen-on gated)"
    override fun summarize(config: JsonObject) = "Light level condition"
}

@Singleton
class StepCounterTriggerAdapter @Inject constructor(
    @ApplicationContext context: Context,
    clock: Clock
) : BaseSensorTriggerAdapter(context, clock, Sensor.TYPE_STEP_COUNTER, maxReportLatencyUs = 5_000_000) {
    override val typeId: String = TYPE_ID

    override fun onSensorSample(event: SensorEvent, binding: ActiveTriggerBinding, nowMs: Long): TriggerSignal? {
        val steps = event.values[0].toLong()
        return TriggerSignal(
            TYPE_ID, binding.triggerId, binding.automationId, nowMs,
            payload = mapOf("steps" to VariableValue.IntVal(steps))
        )
    }

    companion object { const val TYPE_ID = "trigger.step_counter" }
}

@Singleton
class StepCounterTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = StepCounterTriggerAdapter.TYPE_ID
    override val displayName = "Step Counter"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Sensors"
    override val sensorTypeId = "step_counter"
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val fgsDescription = "Hardware-batched step counter"
    override fun summarize(config: JsonObject) = "Step count updated"
}
