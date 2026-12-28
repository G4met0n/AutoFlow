package com.meatproxy.autoflow.triggers.device

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.DeviceStateCachePort
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

/** Shared event bus for manifest-declared receivers (boot, notification buttons, NFC, geofence, alarm, QS tile, widget). */
@Singleton
class TriggerSignalBus @Inject constructor() {
    private val _signals = MutableSharedFlow<TriggerSignal>(extraBufferCapacity = 64)
    val signals = _signals.asSharedFlow()

    fun tryEmit(signal: TriggerSignal) {
        _signals.tryEmit(signal)
    }

    suspend fun emit(signal: TriggerSignal) {
        _signals.emit(signal)
    }
}

@Singleton
class BootTriggerAdapter @Inject constructor(
    private val signalBus: TriggerSignalBus
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.MANIFEST_RECEIVER
    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = emptyFlow()

    suspend fun emitBoot(nowMs: Long) {
        signalBus.emit(TriggerSignal(TYPE_ID, timestampMs = nowMs))
    }

    companion object { const val TYPE_ID = "trigger.boot" }
}

@Singleton
class BootTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = BootTriggerAdapter.TYPE_ID
    override val displayName = "Device Boot"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Device"
    override val lifecycleRequirement = TriggerLifecycleRequirement.MANIFEST_RECEIVER
    override fun summarize(config: JsonObject) = "On device boot completed"
}

@Singleton
class ScreenStateTriggerAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceStateCache: DeviceStateCachePort,
    private val clock: Clock
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val action = intent.action ?: return
                val eventName = when (action) {
                    Intent.ACTION_SCREEN_ON -> {
                        deviceStateCache.update { it.copy(screenOn = true) }
                        "on"
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        deviceStateCache.update { it.copy(screenOn = false, screenLocked = true) }
                        "off"
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        deviceStateCache.update { it.copy(screenOn = true, screenLocked = false) }
                        "unlock"
                    }
                    else -> return
                }
                for (b in bindings) {
                    val expected = b.config["state"]?.jsonPrimitive?.contentOrNull?.lowercase()
                    if (expected == null || expected == "any" || expected == eventName) {
                        trySend(
                            TriggerSignal(
                                triggerTypeId = TYPE_ID,
                                triggerId = b.triggerId,
                                automationIdHint = b.automationId,
                                timestampMs = clock.nowEpochMs(),
                                payload = mapOf("state" to VariableValue.Str(eventName)),
                                isStateActive = eventName != "off"
                            )
                        )
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }

    override suspend fun queryCurrentState(binding: ActiveTriggerBinding): Boolean {
        val expected = binding.config["state"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "on"
        val snap = deviceStateCache.state.value
        return when (expected) {
            "off" -> !snap.screenOn
            "unlock" -> snap.screenOn && !snap.screenLocked
            else -> snap.screenOn
        }
    }

    companion object { const val TYPE_ID = "trigger.screen_state" }
}

@Singleton
class ScreenStateTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ScreenStateTriggerAdapter.TYPE_ID
    override val displayName = "Screen On / Off / Unlock"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Device"
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val dynamicBroadcastActions = setOf(
        Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF, Intent.ACTION_USER_PRESENT
    )
    override val fgsDescription = "Screen state listener"
    override fun summarize(config: JsonObject) =
        "Screen ${config["state"]?.jsonPrimitive?.contentOrNull ?: "any"}"
}

@Singleton
class BatteryTriggerAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceStateCache: DeviceStateCachePort,
    private val clock: Clock
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != Intent.ACTION_BATTERY_CHANGED) return
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val pct = if (level >= 0) (level * 100) / scale else 0
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                val tempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0

                deviceStateCache.update {
                    it.copy(batteryLevel = pct, charging = charging, batteryTempC = tempC)
                }

                for (b in bindings) {
                    val matched = matches(b, pct, charging, tempC)
                    trySend(
                        TriggerSignal(
                            triggerTypeId = TYPE_ID,
                            triggerId = b.triggerId,
                            automationIdHint = b.automationId,
                            timestampMs = clock.nowEpochMs(),
                            payload = mapOf(
                                "level" to VariableValue.IntVal(pct.toLong()),
                                "charging" to VariableValue.Bool(charging),
                                "temp_c" to VariableValue.DoubleVal(tempC)
                            ),
                            isStateActive = matched
                        )
                    )
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }

    override suspend fun queryCurrentState(binding: ActiveTriggerBinding): Boolean {
        val s = deviceStateCache.state.value
        return matches(binding, s.batteryLevel, s.charging, s.batteryTempC)
    }

    private fun matches(b: ActiveTriggerBinding, pct: Int, charging: Boolean, tempC: Double): Boolean {
        val below = b.config["belowLevel"]?.jsonPrimitive?.intOrNull
        val above = b.config["aboveLevel"]?.jsonPrimitive?.intOrNull
        val reqCharge = b.config["charging"]?.jsonPrimitive?.booleanOrNull
        val aboveTemp = b.config["aboveTempC"]?.jsonPrimitive?.intOrNull
        if (below != null && pct > below) return false
        if (above != null && pct < above) return false
        if (reqCharge != null && charging != reqCharge) return false
        if (aboveTemp != null && tempC < aboveTemp) return false
        return true
    }

    companion object { const val TYPE_ID = "trigger.battery" }
}

@Singleton
class BatteryTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = BatteryTriggerAdapter.TYPE_ID
    override val displayName = "Battery Level / Charging / Temp"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Device"
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val dynamicBroadcastActions = setOf(Intent.ACTION_BATTERY_CHANGED)
    override val fgsDescription = "Battery state listener"
    override fun summarize(config: JsonObject): String {
        config["belowLevel"]?.jsonPrimitive?.intOrNull?.let { return "Battery <= $it%" }
        config["charging"]?.jsonPrimitive?.booleanOrNull?.let { return if (it) "Charging" else "Unplugged" }
        return "Battery event"
    }
}

@Singleton
class HeadsetTriggerAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceStateCache: DeviceStateCachePort,
    private val clock: Clock
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != AudioManager.ACTION_HEADSET_PLUG) return
                val plugged = intent.getIntExtra("state", 0) == 1
                deviceStateCache.update { it.copy(headsetConnected = plugged) }
                for (b in bindings) {
                    val expect = b.config["connected"]?.jsonPrimitive?.booleanOrNull
                    if (expect == null || expect == plugged) {
                        trySend(
                            TriggerSignal(
                                triggerTypeId = TYPE_ID,
                                triggerId = b.triggerId,
                                automationIdHint = b.automationId,
                                timestampMs = clock.nowEpochMs(),
                                payload = mapOf("connected" to VariableValue.Bool(plugged)),
                                isStateActive = plugged
                            )
                        )
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(AudioManager.ACTION_HEADSET_PLUG), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }

    override suspend fun queryCurrentState(binding: ActiveTriggerBinding): Boolean =
        deviceStateCache.state.value.headsetConnected

    companion object { const val TYPE_ID = "trigger.headset" }
}

@Singleton
class HeadsetTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = HeadsetTriggerAdapter.TYPE_ID
    override val displayName = "Wired Headset Plug/Unplug"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Device"
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val dynamicBroadcastActions = setOf(AudioManager.ACTION_HEADSET_PLUG)
    override val fgsDescription = "Headset plug listener"
    override fun summarize(config: JsonObject) =
        if (config["connected"]?.jsonPrimitive?.booleanOrNull == false) "Headset unplugged" else "Headset plugged"
}

@Singleton
class CalendarTriggerAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                for (b in bindings) {
                    trySend(
                        TriggerSignal(
                            triggerTypeId = TYPE_ID,
                            triggerId = b.triggerId,
                            automationIdHint = b.automationId,
                            timestampMs = clock.nowEpochMs(),
                            payload = mapOf("calendar_changed" to VariableValue.Bool(true))
                        )
                    )
                }
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(CalendarContract.Events.CONTENT_URI, true, observer)
        }
        awaitClose { runCatching { context.contentResolver.unregisterContentObserver(observer) } }
    }

    companion object { const val TYPE_ID = "trigger.calendar" }
}

@Singleton
class CalendarTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = CalendarTriggerAdapter.TYPE_ID
    override val displayName = "Calendar Event"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Time"
    override val requiredCapabilities = setOf(SystemCapability.CALENDAR_READ)
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK
    override fun summarize(config: JsonObject) =
        config["titleContains"]?.jsonPrimitive?.contentOrNull?.let { "Calendar: $it" } ?: "Calendar event"
}

@Singleton
class IntentReceivedTriggerAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        val actions = bindings.mapNotNull { it.config["action"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) }.toSet()
        if (actions.isEmpty()) {
            awaitClose { }
            return@callbackFlow
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val action = intent.action ?: return
                val payload = HashMap<String, VariableValue>()
                payload["action"] = VariableValue.Str(action)
                intent.extras?.keySet()?.forEach { key ->
                    @Suppress("DEPRECATION")
                    val v = intent.extras?.get(key)
                    if (v != null) payload[key] = VariableValue.Str(v.toString())
                }
                bindings.filter { it.config["action"]?.jsonPrimitive?.contentOrNull == action }.forEach { b ->
                    trySend(
                        TriggerSignal(
                            triggerTypeId = TYPE_ID,
                            triggerId = b.triggerId,
                            automationIdHint = b.automationId,
                            timestampMs = clock.nowEpochMs(),
                            payload = payload
                        )
                    )
                }
            }
        }
        val filter = IntentFilter().apply { actions.forEach(::addAction) }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }

    companion object { const val TYPE_ID = "trigger.intent_received" }
}

@Singleton
class IntentReceivedTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = IntentReceivedTriggerAdapter.TYPE_ID
    override val displayName = "Intent Received"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "System"
    override val lifecycleRequirement = TriggerLifecycleRequirement.FOREGROUND_SERVICE_SPECIAL_USE
    override val fgsDescription = "Custom intent receiver"
    override fun summarize(config: JsonObject) =
        config["action"]?.jsonPrimitive?.contentOrNull ?: "Broadcast intent"
}
