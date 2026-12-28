package com.meatproxy.autoflow.constraints

import android.app.KeyguardManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.ConstraintResult
import com.meatproxy.autoflow.engine.model.EvalCost
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.ConstraintEvaluator
import com.meatproxy.autoflow.engine.spi.DeviceStateCachePort
import com.meatproxy.autoflow.engine.spi.EvaluationContext
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TimeWindowConstraintEvaluator @Inject constructor(
    private val clock: Clock
) : ConstraintEvaluator {
    override val typeId: String = TYPE_ID
    override val evalCost: EvalCost = EvalCost.IN_MEMORY

    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val startStr = config["start"]?.jsonPrimitive?.contentOrNull ?: "00:00"
        val endStr = config["end"]?.jsonPrimitive?.contentOrNull ?: "23:59"
        val start = LocalTime.parse(startStr)
        val end = LocalTime.parse(endStr)
        val now = Instant.ofEpochMilli(clock.nowEpochMs()).atZone(ZoneId.systemDefault()).toLocalTime()
        val matched = if (!start.isAfter(end)) {
            !now.isBefore(start) && !now.isAfter(end)
        } else {
            // Overnight window e.g. 22:00 -> 07:00
            !now.isBefore(start) || !now.isAfter(end)
        }
        return ConstraintResult(matched, "now=$now in $start..$end -> $matched")
    }

    companion object { const val TYPE_ID = "constraint.time_window" }
}

@Singleton
class TimeWindowConstraintDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = TimeWindowConstraintEvaluator.TYPE_ID
    override val displayName: String = "Time Window"
    override val kind: BlockKind = BlockKind.CONSTRAINT
    override val category: String = "Time"
    override val evalCostHint: EvalCost = EvalCost.IN_MEMORY
    override fun summarize(config: JsonObject): String =
        "${config["start"]?.jsonPrimitive?.contentOrNull ?: "00:00"} – ${config["end"]?.jsonPrimitive?.contentOrNull ?: "23:59"}"
}

@Singleton
class DayOfWeekConstraintEvaluator @Inject constructor(
    private val clock: Clock
) : ConstraintEvaluator {
    override val typeId: String = TYPE_ID
    override val evalCost: EvalCost = EvalCost.IN_MEMORY

    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val daysArr = config["days"] as? JsonArray ?: return ConstraintResult(true, "Any day")
        val allowed = daysArr.mapNotNull { it.jsonPrimitive.intOrNull }.toSet()
        if (allowed.isEmpty()) return ConstraintResult(true, "Any day")
        // ISO DayOfWeek: 1=Mon .. 7=Sun
        val today = Instant.ofEpochMilli(clock.nowEpochMs()).atZone(ZoneId.systemDefault()).dayOfWeek.value
        val matched = today in allowed
        return ConstraintResult(matched, "day=$today in $allowed -> $matched")
    }

    companion object { const val TYPE_ID = "constraint.day_of_week" }
}

@Singleton
class DayOfWeekConstraintDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = DayOfWeekConstraintEvaluator.TYPE_ID
    override val displayName: String = "Day of Week"
    override val kind: BlockKind = BlockKind.CONSTRAINT
    override val category: String = "Time"
    override val evalCostHint: EvalCost = EvalCost.IN_MEMORY
    override fun summarize(config: JsonObject): String = "Days: ${config["days"] ?: "Any"}"
}

@Singleton
class BatteryConstraintEvaluator @Inject constructor(
    @ApplicationContext private val context: Context
) : ConstraintEvaluator {
    override val typeId: String = TYPE_ID
    override val evalCost: EvalCost = EvalCost.OS_CACHED

    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = sticky?.let {
            val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            if (l >= 0) (l * 100) / s else -1
        } ?: -1
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val tempC = (sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0

        val minLevel = config["minLevel"]?.jsonPrimitive?.intOrNull
        val maxLevel = config["maxLevel"]?.jsonPrimitive?.intOrNull
        val requireCharging = config["charging"]?.jsonPrimitive?.booleanOrNull
        val maxTempC = config["maxTempC"]?.jsonPrimitive?.doubleOrNull

        if (minLevel != null && level < minLevel) return ConstraintResult(false, "level=$level < $minLevel")
        if (maxLevel != null && level > maxLevel) return ConstraintResult(false, "level=$level > $maxLevel")
        if (requireCharging != null && charging != requireCharging) return ConstraintResult(false, "charging=$charging != $requireCharging")
        if (maxTempC != null && tempC > maxTempC) return ConstraintResult(false, "temp=${tempC}C > ${maxTempC}C")
        return ConstraintResult(true, "level=$level% charging=$charging temp=${tempC}C")
    }

    companion object { const val TYPE_ID = "constraint.battery" }
}

@Singleton
class BatteryConstraintDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = BatteryConstraintEvaluator.TYPE_ID
    override val displayName: String = "Battery / Charging"
    override val kind: BlockKind = BlockKind.CONSTRAINT
    override val category: String = "Device"
    override val evalCostHint: EvalCost = EvalCost.OS_CACHED
    override fun summarize(config: JsonObject): String {
        val parts = mutableListOf<String>()
        config["minLevel"]?.jsonPrimitive?.intOrNull?.let { parts.add(">=$it%") }
        config["maxLevel"]?.jsonPrimitive?.intOrNull?.let { parts.add("<=$it%") }
        config["charging"]?.jsonPrimitive?.booleanOrNull?.let { parts.add(if (it) "Charging" else "Discharging") }
        return if (parts.isEmpty()) "Battery state" else parts.joinToString(", ")
    }
}

@Singleton
class ScreenStateConstraintEvaluator @Inject constructor(
    @ApplicationContext private val context: Context
) : ConstraintEvaluator {
    override val typeId: String = TYPE_ID
    override val evalCost: EvalCost = EvalCost.OS_CACHED

    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val pm = context.getSystemService(PowerManager::class.java)
        val km = context.getSystemService(KeyguardManager::class.java)
        val screenOn = pm?.isInteractive == true
        val locked = km?.isKeyguardLocked == true
        val expectOn = config["screenOn"]?.jsonPrimitive?.booleanOrNull
        val expectLocked = config["locked"]?.jsonPrimitive?.booleanOrNull

        if (expectOn != null && screenOn != expectOn) return ConstraintResult(false, "screenOn=$screenOn")
        if (expectLocked != null && locked != expectLocked) return ConstraintResult(false, "locked=$locked")
        return ConstraintResult(true, "screenOn=$screenOn locked=$locked")
    }

    companion object { const val TYPE_ID = "constraint.screen_state" }
}

@Singleton
class ScreenStateConstraintDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = ScreenStateConstraintEvaluator.TYPE_ID
    override val displayName: String = "Screen / Lock State"
    override val kind: BlockKind = BlockKind.CONSTRAINT
    override val category: String = "Device"
    override val evalCostHint: EvalCost = EvalCost.OS_CACHED
    override fun summarize(config: JsonObject): String {
        val on = config["screenOn"]?.jsonPrimitive?.booleanOrNull
        val locked = config["locked"]?.jsonPrimitive?.booleanOrNull
        return listOfNotNull(
            on?.let { if (it) "Screen On" else "Screen Off" },
            locked?.let { if (it) "Locked" else "Unlocked" }
        ).joinToString(", ").ifEmpty { "Screen state" }
    }
}

@Singleton
class PowerSaveConstraintEvaluator @Inject constructor(
    @ApplicationContext private val context: Context
) : ConstraintEvaluator {
    override val typeId: String = TYPE_ID
    override val evalCost: EvalCost = EvalCost.OS_CACHED

    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val expect = config["enabled"]?.jsonPrimitive?.booleanOrNull ?: true
        val active = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        return ConstraintResult(active == expect, "powerSave=$active")
    }

    companion object { const val TYPE_ID = "constraint.power_save" }
}

@Singleton
class PowerSaveConstraintDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = PowerSaveConstraintEvaluator.TYPE_ID
    override val displayName: String = "Power Saver Mode"
    override val kind: BlockKind = BlockKind.CONSTRAINT
    override val category: String = "Device"
    override val evalCostHint: EvalCost = EvalCost.OS_CACHED
    override fun summarize(config: JsonObject): String =
        if (config["enabled"]?.jsonPrimitive?.booleanOrNull == false) "Battery Saver Off" else "Battery Saver On"
}

@Singleton
class ActiveAppConstraintEvaluator @Inject constructor(
    private val deviceStateCache: DeviceStateCachePort
) : ConstraintEvaluator {
    override val typeId: String = TYPE_ID
    override val evalCost: EvalCost = EvalCost.IN_MEMORY

    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val expected = config["packageName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val current = deviceStateCache.state.value.foregroundPackage
        val matched = expected.isNotEmpty() && current == expected
        return ConstraintResult(matched, "fg=$current expected=$expected")
    }

    companion object { const val TYPE_ID = "constraint.active_app" }
}

@Singleton
class ActiveAppConstraintDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = ActiveAppConstraintEvaluator.TYPE_ID
    override val displayName: String = "Active Foreground App"
    override val kind: BlockKind = BlockKind.CONSTRAINT
    override val category: String = "Apps"
    override val evalCostHint: EvalCost = EvalCost.IN_MEMORY
    override val requiredCapabilities: Set<SystemCapability> = setOf(SystemCapability.ACCESSIBILITY)
    override fun summarize(config: JsonObject): String =
        "App: ${config["packageName"]?.jsonPrimitive?.contentOrNull ?: "?"}"
}

@Singleton
class WifiConstraintEvaluator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceStateCache: DeviceStateCachePort
) : ConstraintEvaluator {
    override val typeId: String = TYPE_ID
    override val evalCost: EvalCost = EvalCost.IPC_QUERY

    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.activeNetwork?.let(cm::getNetworkCapabilities)
        val connected = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
            deviceStateCache.state.value.wifiConnected
        val expectConnected = config["connected"]?.jsonPrimitive?.booleanOrNull
        val expectedSsid = config["ssid"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

        if (expectConnected != null && connected != expectConnected) {
            return ConstraintResult(false, "wifiConnected=$connected")
        }
        if (expectedSsid != null) {
            val actualSsid = deviceStateCache.state.value.wifiSsid?.trim('"')
            val matched = actualSsid != null && actualSsid.equals(expectedSsid.trim('"'), ignoreCase = true)
            return ConstraintResult(matched, "ssid=$actualSsid expected=$expectedSsid")
        }
        return ConstraintResult(true, "wifiConnected=$connected")
    }

    companion object { const val TYPE_ID = "constraint.wifi" }
}

@Singleton
class WifiConstraintDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = WifiConstraintEvaluator.TYPE_ID
    override val displayName: String = "Wi-Fi State / SSID"
    override val kind: BlockKind = BlockKind.CONSTRAINT
    override val category: String = "Connectivity"
    override val evalCostHint: EvalCost = EvalCost.IPC_QUERY
    override fun summarize(config: JsonObject): String =
        config["ssid"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { "Wi-Fi: $it" }
            ?: if (config["connected"]?.jsonPrimitive?.booleanOrNull == false) "Wi-Fi Disconnected" else "Wi-Fi Connected"
}

@Singleton
class BluetoothConstraintEvaluator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceStateCache: DeviceStateCachePort
) : ConstraintEvaluator {
    override val typeId: String = TYPE_ID
    override val evalCost: EvalCost = EvalCost.OS_CACHED

    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val expectEnabled = config["enabled"]?.jsonPrimitive?.booleanOrNull
        val deviceFilter = config["device"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val enabled = adapter?.isEnabled == true
        if (expectEnabled != null && enabled != expectEnabled) return ConstraintResult(false, "btEnabled=$enabled")
        if (deviceFilter != null) {
            val connected = deviceStateCache.state.value.bluetoothDevices.any {
                it.equals(deviceFilter, ignoreCase = true) || it.contains(deviceFilter, ignoreCase = true)
            }
            return ConstraintResult(connected, "btDevice=$deviceFilter connected=$connected")
        }
        return ConstraintResult(true, "btEnabled=$enabled")
    }

    companion object { const val TYPE_ID = "constraint.bluetooth" }
}

@Singleton
class BluetoothConstraintDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = BluetoothConstraintEvaluator.TYPE_ID
    override val displayName: String = "Bluetooth State / Device"
    override val kind: BlockKind = BlockKind.CONSTRAINT
    override val category: String = "Connectivity"
    override val evalCostHint: EvalCost = EvalCost.OS_CACHED
    override val requiredCapabilities: Set<SystemCapability> = setOf(SystemCapability.BLUETOOTH_CONNECT)
    override fun summarize(config: JsonObject): String =
        config["device"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { "BT: $it" } ?: "Bluetooth state"
}

@Singleton
class GeofencePresenceConstraintEvaluator @Inject constructor(
    private val deviceStateCache: DeviceStateCachePort
) : ConstraintEvaluator {
    override val typeId: String = TYPE_ID
    override val evalCost: EvalCost = EvalCost.IN_MEMORY

    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val fenceId = config["geofenceId"]?.jsonPrimitive?.contentOrNull ?: return ConstraintResult(false, "Missing geofenceId")
        val inside = config["inside"]?.jsonPrimitive?.booleanOrNull ?: true
        val currentlyInside = fenceId in deviceStateCache.state.value.activeGeofenceIds
        return ConstraintResult(currentlyInside == inside, "fence=$fenceId inside=$currentlyInside")
    }

    companion object { const val TYPE_ID = "constraint.geofence" }
}

@Singleton
class GeofencePresenceConstraintDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = GeofencePresenceConstraintEvaluator.TYPE_ID
    override val displayName: String = "Geofence Presence"
    override val kind: BlockKind = BlockKind.CONSTRAINT
    override val category: String = "Location"
    override val evalCostHint: EvalCost = EvalCost.IN_MEMORY
    override fun summarize(config: JsonObject): String =
        "${if (config["inside"]?.jsonPrimitive?.booleanOrNull == false) "Outside" else "Inside"} ${config["geofenceId"]?.jsonPrimitive?.contentOrNull ?: "?"}"
}
