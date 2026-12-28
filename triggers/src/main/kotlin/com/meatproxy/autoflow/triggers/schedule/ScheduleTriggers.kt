package com.meatproxy.autoflow.triggers.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.schedule.CronExpression
import com.meatproxy.autoflow.engine.schedule.SolarEphemeris
import com.meatproxy.autoflow.engine.schedule.SolarEvent
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import com.meatproxy.autoflow.triggers.device.TriggerSignalBus
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure event-driven single-next-occurrence scheduler backed by `AlarmManager`.
 * Uses `setExactAndAllowWhileIdle` ONLY when rule explicitly opts into `exact = true`
 * and permission is granted; otherwise uses Doze-friendly `setAndAllowWhileIdle`.
 */
@Singleton
class ScheduleAlarmCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock
) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    fun computeNextFireMs(binding: ActiveTriggerBinding, afterMs: Long = clock.nowEpochMs()): Long? {
        val zone = ZoneId.systemDefault()
        return when (binding.triggerTypeId) {
            TYPE_TIME -> {
                val timeStr = binding.config["time"]?.jsonPrimitive?.contentOrNull ?: "08:00"
                val target = runCatching { LocalTime.parse(timeStr) }.getOrDefault(LocalTime.of(8, 0))
                val nowZ = Instant.ofEpochMilli(afterMs).atZone(zone)
                var candidate = ZonedDateTime.of(nowZ.toLocalDate(), target, zone)
                if (!candidate.toInstant().toEpochMilli().let { it > afterMs }) {
                    candidate = candidate.plusDays(1)
                }
                candidate.toInstant().toEpochMilli()
            }
            TYPE_INTERVAL -> {
                val minutes = (binding.config["intervalMinutes"]?.jsonPrimitive?.intOrNull ?: 60).coerceAtLeast(15)
                afterMs + minutes * 60_000L
            }
            TYPE_CRON -> {
                val expr = binding.config["cron"]?.jsonPrimitive?.contentOrNull ?: return null
                runCatching { CronExpression.parse(expr).nextFireEpochMs(afterMs, zone) }.getOrNull()
            }
            TYPE_SUN -> {
                val lat = binding.config["latitude"]?.jsonPrimitive?.doubleOrNull ?: 50.0755
                val lon = binding.config["longitude"]?.jsonPrimitive?.doubleOrNull ?: 14.4378
                val event = if (binding.config["event"]?.jsonPrimitive?.contentOrNull?.equals("sunrise", true) == true) {
                    SolarEvent.SUNRISE
                } else {
                    SolarEvent.SUNSET
                }
                val offsetMin = binding.config["offsetMinutes"]?.jsonPrimitive?.intOrNull ?: 0
                SolarEphemeris.nextSolarEventEpochMs(afterMs, lat, lon, event, offsetMin, zone)
            }
            else -> null
        }
    }

    fun scheduleBinding(binding: ActiveTriggerBinding) {
        val nextMs = computeNextFireMs(binding) ?: return
        val exact = binding.config["exact"]?.jsonPrimitive?.booleanOrNull == true
        val pi = pendingIntentFor(binding)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager?.canScheduleExactAlarms() == true
        if (exact && canExact) {
            alarmManager?.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextMs, pi)
        } else {
            alarmManager?.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextMs, pi)
        }
    }

    fun cancelBinding(binding: ActiveTriggerBinding) {
        alarmManager?.cancel(pendingIntentFor(binding))
    }

    private fun pendingIntentFor(binding: ActiveTriggerBinding): PendingIntent {
        val intent = Intent(context, ScheduleAlarmReceiver::class.java).apply {
            action = ACTION_ALARM_FIRE
            putExtra(EXTRA_AUTOMATION_ID, binding.automationId)
            putExtra(EXTRA_TRIGGER_ID, binding.triggerId)
            putExtra(EXTRA_TRIGGER_TYPE_ID, binding.triggerTypeId)
        }
        val reqCode = "${binding.automationId}:${binding.triggerId}".hashCode()
        return PendingIntent.getBroadcast(
            context, reqCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val ACTION_ALARM_FIRE = "com.meatproxy.autoflow.ACTION_SCHEDULE_ALARM"
        const val EXTRA_AUTOMATION_ID = "extra_automation_id"
        const val EXTRA_TRIGGER_ID = "extra_trigger_id"
        const val EXTRA_TRIGGER_TYPE_ID = "extra_trigger_type_id"

        const val TYPE_TIME = "trigger.time"
        const val TYPE_INTERVAL = "trigger.interval"
        const val TYPE_CRON = "trigger.cron"
        const val TYPE_SUN = "trigger.sun"
    }
}

abstract class BaseScheduleTriggerAdapter(
    private val coordinator: ScheduleAlarmCoordinator,
    override val typeId: String
) : TriggerAdapter {
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        bindings.forEach(coordinator::scheduleBinding)
        awaitClose { bindings.forEach(coordinator::cancelBinding) }
    }
}

@Singleton class TimeTriggerAdapter @Inject constructor(c: ScheduleAlarmCoordinator) :
    BaseScheduleTriggerAdapter(c, ScheduleAlarmCoordinator.TYPE_TIME)

@Singleton class IntervalTriggerAdapter @Inject constructor(c: ScheduleAlarmCoordinator) :
    BaseScheduleTriggerAdapter(c, ScheduleAlarmCoordinator.TYPE_INTERVAL)

@Singleton class CronTriggerAdapter @Inject constructor(c: ScheduleAlarmCoordinator) :
    BaseScheduleTriggerAdapter(c, ScheduleAlarmCoordinator.TYPE_CRON)

@Singleton class SunTriggerAdapter @Inject constructor(c: ScheduleAlarmCoordinator) :
    BaseScheduleTriggerAdapter(c, ScheduleAlarmCoordinator.TYPE_SUN)

@Singleton class TimeTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ScheduleAlarmCoordinator.TYPE_TIME
    override val displayName = "Specific Time"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Time"
    override val isScheduled = true
    override val requiredCapabilities = setOf(SystemCapability.EXACT_ALARM)
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK
    override fun summarize(config: JsonObject) = "Daily at ${config["time"]?.jsonPrimitive?.contentOrNull ?: "08:00"}"
}

@Singleton class IntervalTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ScheduleAlarmCoordinator.TYPE_INTERVAL
    override val displayName = "Repeating Interval"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Time"
    override val isScheduled = true
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK
    override fun summarize(config: JsonObject) = "Every ${config["intervalMinutes"]?.jsonPrimitive?.intOrNull ?: 60} min"
}

@Singleton class CronTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ScheduleAlarmCoordinator.TYPE_CRON
    override val displayName = "Cron Schedule"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Time"
    override val isScheduled = true
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK
    override fun summarize(config: JsonObject) = "Cron: ${config["cron"]?.jsonPrimitive?.contentOrNull ?: "0 9 * * *"}"
}

@Singleton class SunTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ScheduleAlarmCoordinator.TYPE_SUN
    override val displayName = "Sunrise / Sunset"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Time"
    override val isScheduled = true
    override val lifecycleRequirement = TriggerLifecycleRequirement.OS_PERSISTENT_CALLBACK
    override fun summarize(config: JsonObject) =
        "At ${config["event"]?.jsonPrimitive?.contentOrNull ?: "sunset"} (${config["offsetMinutes"]?.jsonPrimitive?.intOrNull ?: 0}m)"
}

@AndroidEntryPoint
class ScheduleAlarmReceiver : BroadcastReceiver() {
    @Inject lateinit var signalBus: TriggerSignalBus
    @Inject lateinit var clock: Clock
    @Inject lateinit var dynamicTriggerManager: com.meatproxy.autoflow.triggers.DynamicTriggerManager

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ScheduleAlarmCoordinator.ACTION_ALARM_FIRE) return
        val autoId = intent.getStringExtra(ScheduleAlarmCoordinator.EXTRA_AUTOMATION_ID) ?: return
        val trigId = intent.getStringExtra(ScheduleAlarmCoordinator.EXTRA_TRIGGER_ID) ?: return
        val typeId = intent.getStringExtra(ScheduleAlarmCoordinator.EXTRA_TRIGGER_TYPE_ID) ?: return
        val now = clock.nowEpochMs()

        signalBus.tryEmit(
            TriggerSignal(
                triggerTypeId = typeId,
                triggerId = trigId,
                automationIdHint = autoId,
                timestampMs = now,
                payload = mapOf("fired_at_ms" to VariableValue.IntVal(now))
            )
        )
        // Re-schedule next single occurrence safely via goAsync()
        val pending = goAsync()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        scope.launch {
            try {
                kotlinx.coroutines.withTimeout(7_000L) {
                    dynamicTriggerManager.reconcileNow()
                }
            } finally {
                pending.finish()
            }
        }
    }
}
