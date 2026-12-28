package com.meatproxy.autoflow.engine.spi

import com.meatproxy.autoflow.engine.model.AccessibilityMaskPlan
import com.meatproxy.autoflow.engine.model.VariableEntry
import com.meatproxy.autoflow.engine.model.VariableValue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/**
 * In-memory snapshot of latest OS-event-driven device facts (never polled).
 * Updated strictly by active event listeners (`BroadcastReceiver`, `NetworkCallback`,
 * `GeofenceBroadcastReceiver`, `AccessibilityService`).
 */
data class DeviceStateSnapshot(
    val foregroundPackage: String? = null,
    val activeGeofenceIds: Set<String> = emptySet(),
    val screenOn: Boolean = true,
    val screenLocked: Boolean = false,
    val batteryLevel: Int = 100,
    val charging: Boolean = false,
    val batteryTempC: Double = 25.0,
    val headsetConnected: Boolean = false,
    val wifiConnected: Boolean = false,
    val wifiSsid: String? = null,
    val bluetoothDevices: Set<String> = emptySet(),
    val networkType: String = "UNKNOWN",
    val airplaneMode: Boolean = false,
    val powerSaveMode: Boolean = false
)

interface DeviceStateCachePort {
    val state: StateFlow<DeviceStateSnapshot>
    fun update(transform: (DeviceStateSnapshot) -> DeviceStateSnapshot)
}

interface AccessibilityControllerPort {
    val isServiceConnected: StateFlow<Boolean>
    fun applyMaskPlan(plan: AccessibilityMaskPlan)
    fun performGlobalLockScreen(): Boolean
    fun performGlobalAction(action: Int): Boolean
}

@Serializable
data class UiNodeSelector(
    val text: String? = null,
    val viewId: String? = null,
    val contentDescription: String? = null,
    val x: Float? = null,
    val y: Float? = null,
    val usePercentCoordinates: Boolean = false,
    val exactMatch: Boolean = false
)

@Serializable
data class UiNodeInfo(
    val text: String? = null,
    val viewId: String? = null,
    val contentDescription: String? = null,
    val className: String? = null,
    val packageName: String? = null,
    val boundsLeft: Int = 0,
    val boundsTop: Int = 0,
    val boundsRight: Int = 0,
    val boundsBottom: Int = 0,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val children: List<UiNodeInfo> = emptyList()
) {
    fun toVariableValue(): VariableValue = VariableValue.Obj(
        buildMap {
            text?.let { put("text", VariableValue.Str(it)) }
            viewId?.let { put("viewId", VariableValue.Str(it)) }
            contentDescription?.let { put("desc", VariableValue.Str(it)) }
            className?.let { put("className", VariableValue.Str(it)) }
            packageName?.let { put("package", VariableValue.Str(it)) }
            put("clickable", VariableValue.Bool(clickable))
            put("editable", VariableValue.Bool(editable))
            put(
                "bounds",
                VariableValue.Obj(
                    mapOf(
                        "left" to VariableValue.IntVal(boundsLeft.toLong()),
                        "top" to VariableValue.IntVal(boundsTop.toLong()),
                        "right" to VariableValue.IntVal(boundsRight.toLong()),
                        "bottom" to VariableValue.IntVal(boundsBottom.toLong())
                    )
                )
            )
            if (children.isNotEmpty()) {
                put("children", VariableValue.Arr(children.map { it.toVariableValue() }))
            }
        }
    )
}

interface UiAutomationPort {
    suspend fun click(selector: UiNodeSelector): Boolean
    suspend fun longClick(selector: UiNodeSelector): Boolean
    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long, usePercent: Boolean): Boolean
    suspend fun inputText(selector: UiNodeSelector, text: String): Boolean
    suspend fun readScreenHierarchy(): UiNodeInfo?
}

interface NotificationListenerControllerPort {
    val isConnected: StateFlow<Boolean>
    fun applyEnabled(enabled: Boolean)
    fun dismissNotification(key: String): Boolean
    fun getActiveNotificationSummaries(): List<Map<String, String>>
}

@Serializable
data class WebhookEndpointConfig(
    val automationId: String,
    val triggerId: String,
    val port: Int = 8765,
    val path: String = "/hook",
    val method: String = "POST",
    val authToken: String? = null
)

interface WebhookServerPort {
    val isRunning: StateFlow<Boolean>
    suspend fun reconcileEndpoints(endpoints: List<WebhookEndpointConfig>)
}

enum class TaskerPluginKind {
    SETTING,
    CONDITION,
    EVENT
}

data class TaskerPluginInfo(
    val packageName: String,
    val activityClassName: String,
    val label: String,
    val kind: TaskerPluginKind
)

interface TaskerPluginCatalogPort {
    fun discoverPlugins(kind: TaskerPluginKind): List<TaskerPluginInfo>
}

data class TelemetryRollupRecord(
    val automationId: String,
    val bucketHourEpoch: Long,
    val triggerCount: Int,
    val executionCount: Int,
    val totalDurationMs: Long,
    val totalCpuMs: Long,
    val totalWakeLockMs: Long,
    val wakeupCount: Int,
    val errorCount: Int
)

interface TelemetryReadRepository {
    fun observeRollups(): Flow<List<TelemetryRollupRecord>>
}

interface VariableInspectorPort {
    fun observeAllVariables(): Flow<List<VariableEntry>>
}

enum class UiMode {
    GUIDED,
    LEGACY
}

interface UiPreferencesPort {
    val uiMode: StateFlow<UiMode>
    fun setUiMode(mode: UiMode)
}

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean = false,
    val isEnabled: Boolean = true
)

interface InstalledAppCatalogPort {
    suspend fun listLaunchableApps(includeSystem: Boolean = true): List<InstalledAppInfo>
}
