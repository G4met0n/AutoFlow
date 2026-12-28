package com.meatproxy.autoflow.triggers.system

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.NotificationListenerControllerPort
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import com.meatproxy.autoflow.triggers.device.TriggerSignalBus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Battery-disciplined NotificationListenerService:
 * - Calls `requestUnbind()` on API 30+ when zero active automations need notifications.
 * - Rebinds on demand via `NotificationListenerService.requestRebind(...)`.
 * - Pre-compiles regex filters and returns in O(1) when idle.
 */
@AndroidEntryPoint
class AutomationNotificationListenerService : NotificationListenerService() {

    @Inject lateinit var signalBus: TriggerSignalBus
    @Inject lateinit var clock: Clock
    @Inject lateinit var registry: NotificationTriggerFilterHolder

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeRef = WeakReference(this)
        _connected.value = true
        if (!desiredEnabled) {
            runCatching { requestUnbind() }
        }
    }

    override fun onListenerDisconnected() {
        _connected.value = false
        if (activeRef?.get() === this) activeRef = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName) return
        val filters = registry.receivedFilters
        if (filters.isEmpty()) return // O(1) fast path
        dispatch(sbn, filters, NotificationReceivedTriggerAdapter.TYPE_ID)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName) return
        val filters = registry.dismissedFilters
        if (filters.isEmpty()) return
        dispatch(sbn, filters, NotificationDismissedTriggerAdapter.TYPE_ID)
    }

    private fun dispatch(sbn: StatusBarNotification, filters: List<CompiledNotifFilter>, typeId: String) {
        val extras = sbn.notification?.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val pkg = sbn.packageName.orEmpty()
        val combined = "$title\n$text"

        for (f in filters) {
            if (f.packageFilter != null && f.packageFilter != pkg) continue
            val regexMatch = f.textRegex?.find(combined)
            if (f.textRegex != null && regexMatch == null) continue

            val payload = LinkedHashMap<String, VariableValue>()
            payload["package"] = VariableValue.Str(pkg)
            payload["title"] = VariableValue.Str(title)
            payload["text"] = VariableValue.Str(text)
            payload["key"] = VariableValue.Str(sbn.key.orEmpty())
            regexMatch?.groupValues?.forEachIndexed { idx, group ->
                payload["match_$idx"] = VariableValue.Str(group)
            }
            signalBus.tryEmit(
                TriggerSignal(
                    triggerTypeId = typeId,
                    triggerId = f.binding.triggerId,
                    automationIdHint = f.binding.automationId,
                    timestampMs = clock.nowEpochMs(),
                    payload = payload
                )
            )
        }
    }

    companion object {
        @Volatile private var activeRef: WeakReference<AutomationNotificationListenerService>? = null
        @Volatile var desiredEnabled: Boolean = false
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()

        fun getActive(): AutomationNotificationListenerService? = activeRef?.get()
    }
}

data class CompiledNotifFilter(
    val binding: ActiveTriggerBinding,
    val packageFilter: String?,
    val textRegex: Regex?
)

@Singleton
class NotificationTriggerFilterHolder @Inject constructor() {
    @Volatile var receivedFilters: List<CompiledNotifFilter> = emptyList()
    @Volatile var dismissedFilters: List<CompiledNotifFilter> = emptyList()

    fun compile(bindings: List<ActiveTriggerBinding>): List<CompiledNotifFilter> = bindings.map { b ->
        val pkg = b.config["packageName"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
        val pattern = b.config["regex"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
        val regex = pattern?.let { runCatching { Regex(it) }.getOrNull() }
        CompiledNotifFilter(b, pkg, regex)
    }
}

@Singleton
class NotificationListenerControllerImpl @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context
) : NotificationListenerControllerPort {

    override val isConnected: StateFlow<Boolean> = AutomationNotificationListenerService.connected

    override fun applyEnabled(enabled: Boolean) {
        AutomationNotificationListenerService.desiredEnabled = enabled
        val svc = AutomationNotificationListenerService.getActive()
        if (!enabled) {
            if (svc != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { svc.requestUnbind() }
            }
        } else if (svc == null) {
            runCatching {
                android.service.notification.NotificationListenerService.requestRebind(
                    ComponentName(context, AutomationNotificationListenerService::class.java)
                )
            }
        }
    }

    override fun dismissNotification(key: String): Boolean {
        val svc = AutomationNotificationListenerService.getActive() ?: return false
        return runCatching { svc.cancelNotification(key); true }.getOrDefault(false)
    }

    override fun getActiveNotificationSummaries(): List<Map<String, String>> {
        val svc = AutomationNotificationListenerService.getActive() ?: return emptyList()
        return runCatching {
            svc.activeNotifications.map { sbn ->
                mapOf(
                    "package" to sbn.packageName.orEmpty(),
                    "key" to sbn.key.orEmpty(),
                    "title" to (sbn.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()),
                    "text" to (sbn.notification.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty())
                )
            }
        }.getOrDefault(emptyList())
    }
}

@Singleton
class NotificationReceivedTriggerAdapter @Inject constructor(
    private val filterHolder: NotificationTriggerFilterHolder
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.NOTIFICATION_LISTENER

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> {
        filterHolder.receivedFilters = filterHolder.compile(bindings)
        return emptyFlow()
    }

    companion object { const val TYPE_ID = "trigger.notification_received" }
}

@Singleton
class NotificationDismissedTriggerAdapter @Inject constructor(
    private val filterHolder: NotificationTriggerFilterHolder
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.NOTIFICATION_LISTENER

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> {
        filterHolder.dismissedFilters = filterHolder.compile(bindings)
        return emptyFlow()
    }

    companion object { const val TYPE_ID = "trigger.notification_dismissed" }
}

@Singleton class NotificationReceivedDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = NotificationReceivedTriggerAdapter.TYPE_ID
    override val displayName = "Notification Received"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Notifications"
    override val requiredCapabilities = setOf(SystemCapability.NOTIFICATION_LISTENER)
    override val lifecycleRequirement = TriggerLifecycleRequirement.NOTIFICATION_LISTENER
    override fun summarize(config: JsonObject) =
        config["packageName"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let { "Notif from $it" }
            ?: "Any notification"
}

@Singleton class NotificationDismissedDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = NotificationDismissedTriggerAdapter.TYPE_ID
    override val displayName = "Notification Dismissed"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Notifications"
    override val requiredCapabilities = setOf(SystemCapability.NOTIFICATION_LISTENER)
    override val lifecycleRequirement = TriggerLifecycleRequirement.NOTIFICATION_LISTENER
    override fun summarize(config: JsonObject) = "Notification dismissed"
}
