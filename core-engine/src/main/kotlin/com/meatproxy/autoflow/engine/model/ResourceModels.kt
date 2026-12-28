package com.meatproxy.autoflow.engine.model

import kotlinx.serialization.Serializable

@Serializable
enum class BlockKind {
    TRIGGER_EVENT,
    TRIGGER_STATE,
    CONSTRAINT,
    ACTION
}

@Serializable
enum class EvalCost(val rank: Int) {
    IN_MEMORY(0),
    OS_CACHED(1),
    IPC_QUERY(2),
    IO_OR_SENSOR(3)
}

@Serializable
enum class SystemCapability {
    NONE,
    NOTIFICATIONS_POST,
    NOTIFICATION_LISTENER,
    ACCESSIBILITY,
    LOCATION_FINE,
    LOCATION_BACKGROUND,
    BLUETOOTH_CONNECT,
    CALENDAR_READ,
    USAGE_STATS,
    OVERLAY,
    EXACT_ALARM,
    LOCAL_NETWORK,
    NFC
}

@Serializable
enum class PrivilegedCapability {
    NONE,
    WRITE_SECURE_SETTINGS,
    WIFI_CONTROL,
    MOBILE_DATA_CONTROL,
    BLUETOOTH_CONTROL,
    AIRPLANE_MODE_CONTROL,
    LOCATION_MODE_CONTROL,
    FORCE_STOP_APP,
    LOCK_SCREEN,
    SHELL_EXEC,
    DARK_MODE_CONTROL,
    NFC_CONTROL,
    HOTSPOT_CONTROL,
    APP_STATE_CONTROL
}

@Serializable
enum class TriggerLifecycleRequirement {
    NONE,
    MANIFEST_RECEIVER,
    OS_PERSISTENT_CALLBACK,
    NOTIFICATION_LISTENER,
    ACCESSIBILITY_SERVICE,
    FOREGROUND_SERVICE_SPECIAL_USE,
    FOREGROUND_SERVICE_CONNECTED_DEVICE
}

@Serializable
enum class FgsTypeFlag {
    SPECIAL_USE,
    CONNECTED_DEVICE
}

@Serializable
data class FgsReason(
    val automationId: String,
    val automationName: String,
    val triggerTypeId: String,
    val reason: String
)

/**
 * Pure JVM representation of the minimal AccessibilityServiceInfo configuration
 * required by currently enabled rules. Mirrors Android AccessibilityEvent constants
 * without importing android.*.
 */
@Serializable
data class AccessibilityMaskPlan(
    val enabled: Boolean = false,
    val eventTypesMask: Int = 0,
    val filterKeyEvents: Boolean = false,
    val reportViewIds: Boolean = false,
    val watchedPackages: Set<String>? = emptySet(),
    val notificationTimeoutMs: Long = 500L
) {
    companion object {
        const val EVENT_VIEW_CLICKED = 0x00000001
        const val EVENT_WINDOW_STATE_CHANGED = 0x00000020
        const val EVENT_WINDOW_CONTENT_CHANGED = 0x00000800

        fun idle(ownPackage: String) = AccessibilityMaskPlan(
            enabled = false,
            eventTypesMask = 0,
            filterKeyEvents = false,
            reportViewIds = false,
            watchedPackages = setOf(ownPackage),
            notificationTimeoutMs = 500L
        )
    }
}

@Serializable
data class ActiveResourcePlan(
    val enabledManifestComponents: Set<String> = emptySet(),
    val dynamicBroadcastActions: Set<String> = emptySet(),
    val accessibilityPlan: AccessibilityMaskPlan = AccessibilityMaskPlan(),
    val needsNotificationListener: Boolean = false,
    val activeSensorTypes: Set<String> = emptySet(),
    val geofenceTriggerIds: Set<String> = emptySet(),
    val scheduledTriggerIds: Set<String> = emptySet(),
    val requiresForegroundService: Boolean = false,
    val fgsTypeFlags: Set<FgsTypeFlag> = emptySet(),
    val fgsReasons: List<FgsReason> = emptyList()
)
