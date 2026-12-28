package com.meatproxy.autoflow.data.repo

import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.runtime.SystemFactsProvider
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.DeviceStateCachePort
import com.meatproxy.autoflow.engine.spi.DeviceStateSnapshot
import com.meatproxy.autoflow.engine.spi.TelemetryReadRepository
import com.meatproxy.autoflow.engine.spi.TelemetryRollupRecord
import com.meatproxy.autoflow.data.db.dao.TelemetryDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Event-driven in-memory device fact cache updated solely by active listeners.
 * Also implements [SystemFactsProvider] so `sys.*` expressions read live OS facts
 * with zero polling or Binder IPC overhead.
 */
@Singleton
class DeviceStateCacheImpl @Inject constructor(
    private val clock: Clock
) : DeviceStateCachePort, SystemFactsProvider {

    private val _state = MutableStateFlow(DeviceStateSnapshot())
    override val state: StateFlow<DeviceStateSnapshot> = _state.asStateFlow()

    override fun update(transform: (DeviceStateSnapshot) -> DeviceStateSnapshot) {
        _state.update(transform)
    }

    override fun read(name: String): VariableValue {
        val s = _state.value
        return when (name) {
            "now_ms" -> VariableValue.IntVal(clock.nowEpochMs())
            "battery" -> VariableValue.IntVal(s.batteryLevel.toLong())
            "charging" -> VariableValue.Bool(s.charging)
            "battery_temp" -> VariableValue.DoubleVal(s.batteryTempC)
            "screen_on" -> VariableValue.Bool(s.screenOn)
            "screen_locked" -> VariableValue.Bool(s.screenLocked)
            "headset" -> VariableValue.Bool(s.headsetConnected)
            "wifi_connected" -> VariableValue.Bool(s.wifiConnected)
            "wifi_ssid" -> s.wifiSsid?.let(VariableValue::Str) ?: VariableValue.Null
            "network_type" -> VariableValue.Str(s.networkType)
            "airplane_mode" -> VariableValue.Bool(s.airplaneMode)
            "power_save" -> VariableValue.Bool(s.powerSaveMode)
            "foreground_app" -> s.foregroundPackage?.let(VariableValue::Str) ?: VariableValue.Null
            "bt_devices" -> VariableValue.Arr(s.bluetoothDevices.map(VariableValue::Str))
            "geofences" -> VariableValue.Arr(s.activeGeofenceIds.map(VariableValue::Str))
            else -> VariableValue.Null
        }
    }
}

@Singleton
class RoomTelemetryReadRepository @Inject constructor(
    private val telemetryDao: TelemetryDao
) : TelemetryReadRepository {
    override fun observeRollups(): Flow<List<TelemetryRollupRecord>> =
        telemetryDao.observeAll().map { rows ->
            rows.map { r ->
                TelemetryRollupRecord(
                    automationId = r.automationId,
                    bucketHourEpoch = r.bucketHourEpoch,
                    triggerCount = r.triggerCount,
                    executionCount = r.executionCount,
                    totalDurationMs = r.totalDurationMs,
                    totalCpuMs = r.totalCpuMs,
                    totalWakeLockMs = r.totalWakeLockMs,
                    wakeupCount = r.wakeupCount,
                    errorCount = r.errorCount
                )
            }
        }
}
