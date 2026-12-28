package com.meatproxy.autoflow.triggers.system

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.meatproxy.autoflow.engine.model.AccessibilityMaskPlan
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.AccessibilityControllerPort
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.DeviceStateCachePort
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import com.meatproxy.autoflow.engine.spi.UiAutomationPort
import com.meatproxy.autoflow.engine.spi.UiNodeInfo
import com.meatproxy.autoflow.engine.spi.UiNodeSelector
import com.meatproxy.autoflow.triggers.device.TriggerSignalBus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Dynamic, minimal-footprint AccessibilityService implementing both:
 * - Zero-jank `AccessibilityMaskPlan` narrowing (`eventTypes = 0` when idle!)
 * - Full Phase 3 AutoInput-equivalent UI automation (`click`, `longClick`, `swipe`, `inputText`, `readScreenHierarchy`)
 *   with guaranteed `try { ... } finally { restoreMask() }` flag reversion!
 *
 * Never declares `android:isAccessibilityTool="true"`.
 */
@AndroidEntryPoint
class AutomationAccessibilityService : AccessibilityService() {

    @Inject lateinit var signalBus: TriggerSignalBus
    @Inject lateinit var deviceStateCache: DeviceStateCachePort
    @Inject lateinit var clock: Clock
    @Inject lateinit var controller: AccessibilityControllerImpl

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeRef = WeakReference(this)
        _connected.value = true
        applyPlanToSystem(controller.lastPlan)
    }

    override fun onDestroy() {
        _connected.value = false
        if (activeRef?.get() === this) activeRef = null
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString().orEmpty()
        val now = clock.nowEpochMs()

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg.isNotBlank() && pkg != packageName) {
                    val prev = deviceStateCache.state.value.foregroundPackage
                    deviceStateCache.update { it.copy(foregroundPackage = pkg) }
                    if (prev != pkg) {
                        signalBus.tryEmit(
                            TriggerSignal(
                                triggerTypeId = AppLaunchTriggerAdapter.TYPE_ID,
                                timestampMs = now,
                                payload = mapOf(
                                    "package" to VariableValue.Str(pkg),
                                    "previous_package" to VariableValue.Str(prev.orEmpty())
                                ),
                                isStateActive = true
                            )
                        )
                    }
                }
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val text = event.text.joinToString(" ")
                val viewId = event.source?.viewIdResourceName.orEmpty()
                signalBus.tryEmit(
                    TriggerSignal(
                        triggerTypeId = UiClickTriggerAdapter.TYPE_ID,
                        timestampMs = now,
                        payload = mapOf(
                            "package" to VariableValue.Str(pkg),
                            "text" to VariableValue.Str(text),
                            "view_id" to VariableValue.Str(viewId)
                        )
                    )
                )
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                val text = event.text.joinToString(" ")
                if (text.isNotBlank()) {
                    signalBus.tryEmit(
                        TriggerSignal(
                            triggerTypeId = ScreenContentTriggerAdapter.TYPE_ID,
                            timestampMs = now,
                            payload = mapOf(
                                "package" to VariableValue.Str(pkg),
                                "text" to VariableValue.Str(text)
                            )
                        )
                    )
                }
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        event ?: return false
        if (event.action == KeyEvent.ACTION_DOWN &&
            (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            val keyName = if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) "volume_up" else "volume_down"
            signalBus.tryEmit(
                TriggerSignal(
                    triggerTypeId = HardwareKeyTriggerAdapter.TYPE_ID,
                    timestampMs = clock.nowEpochMs(),
                    payload = mapOf(
                        "key" to VariableValue.Str(keyName),
                        "long_press" to VariableValue.Bool(event.isLongPress)
                    )
                )
            )
        }
        return false // Do not swallow normal volume behavior unless rule consumes it
    }

    internal fun applyPlanToSystem(plan: AccessibilityMaskPlan) {
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
        info.eventTypes = if (plan.enabled) plan.eventTypesMask else 0
        var flags = 0
        if (plan.enabled && plan.filterKeyEvents) flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        if (plan.enabled && plan.reportViewIds) flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        info.flags = flags
        info.packageNames = when {
            !plan.enabled -> arrayOf(packageName)
            plan.watchedPackages == null -> null
            else -> plan.watchedPackages!!.toTypedArray()
        }
        info.notificationTimeout = plan.notificationTimeoutMs
        serviceInfo = info
    }

    internal fun elevateForUiAction() {
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.flags = info.flags or
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        serviceInfo = info
    }

    companion object {
        @Volatile private var activeRef: WeakReference<AutomationAccessibilityService>? = null
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()
        fun getActive(): AutomationAccessibilityService? = activeRef?.get()
    }
}

/** Pure JVM-testable bridge wrapping `AccessibilityServiceInfo` mutation & guaranteed reversion. */
@Singleton
class AccessibilityControllerImpl @Inject constructor() : AccessibilityControllerPort, UiAutomationPort {
    @Volatile var lastPlan: AccessibilityMaskPlan = AccessibilityMaskPlan()
        private set

    // Test hook allowing Robolectric/JVM unit tests to verify mask reversion deterministically
    var maskApplierForTest: ((AccessibilityMaskPlan) -> Unit)? = null
    var tempElevateForTest: (() -> Unit)? = null

    override val isServiceConnected: StateFlow<Boolean> = AutomationAccessibilityService.connected

    override fun applyMaskPlan(plan: AccessibilityMaskPlan) {
        lastPlan = plan
        maskApplierForTest?.invoke(plan)
        AutomationAccessibilityService.getActive()?.applyPlanToSystem(plan)
    }

    override fun performGlobalLockScreen(): Boolean =
        AutomationAccessibilityService.getActive()
            ?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) == true

    override fun performGlobalAction(action: Int): Boolean =
        AutomationAccessibilityService.getActive()?.performGlobalAction(action) == true

    suspend fun <T> withTemporaryInspectionFlags(timeoutMs: Long = 5_000L, block: suspend () -> T): T? {
        tempElevateForTest?.invoke()
        AutomationAccessibilityService.getActive()?.elevateForUiAction()
        return try {
            withTimeoutOrNull(timeoutMs) { block() }
        } finally {
            // Guaranteed reversion back to minimal idle mask (eventTypes = 0 when idle!)
            applyMaskPlan(lastPlan)
        }
    }

    override suspend fun click(selector: UiNodeSelector): Boolean = withTemporaryInspectionFlags {
        val svc = AutomationAccessibilityService.getActive() ?: return@withTemporaryInspectionFlags false
        if (selector.x != null && selector.y != null) {
            return@withTemporaryInspectionFlags dispatchTap(svc, selector.x!!, selector.y!!, selector.usePercentCoordinates, longPress = false)
        }
        val node = findNode(svc.rootInActiveWindow, selector) ?: return@withTemporaryInspectionFlags false
        clickNodeOrParent(node, longClick = false)
    } ?: false

    override suspend fun longClick(selector: UiNodeSelector): Boolean = withTemporaryInspectionFlags {
        val svc = AutomationAccessibilityService.getActive() ?: return@withTemporaryInspectionFlags false
        if (selector.x != null && selector.y != null) {
            return@withTemporaryInspectionFlags dispatchTap(svc, selector.x!!, selector.y!!, selector.usePercentCoordinates, longPress = true)
        }
        val node = findNode(svc.rootInActiveWindow, selector) ?: return@withTemporaryInspectionFlags false
        clickNodeOrParent(node, longClick = true)
    } ?: false

    override suspend fun swipe(
        x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long, usePercent: Boolean
    ): Boolean = withTemporaryInspectionFlags {
        val svc = AutomationAccessibilityService.getActive() ?: return@withTemporaryInspectionFlags false
        val dm = svc.resources.displayMetrics
        val ax1 = if (usePercent) x1 * dm.widthPixels / 100f else x1
        val ay1 = if (usePercent) y1 * dm.heightPixels / 100f else y1
        val ax2 = if (usePercent) x2 * dm.widthPixels / 100f else x2
        val ay2 = if (usePercent) y2 * dm.heightPixels / 100f else y2
        val path = Path().apply { moveTo(ax1, ay1); lineTo(ax2, ay2) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(50L, 5_000L)))
            .build()
        awaitGesture(svc, gesture)
    } ?: false

    override suspend fun inputText(selector: UiNodeSelector, text: String): Boolean = withTemporaryInspectionFlags {
        val svc = AutomationAccessibilityService.getActive() ?: return@withTemporaryInspectionFlags false
        val node = findNode(svc.rootInActiveWindow, selector) ?: return@withTemporaryInspectionFlags false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    } ?: false

    override suspend fun readScreenHierarchy(): UiNodeInfo? = withTemporaryInspectionFlags {
        val svc = AutomationAccessibilityService.getActive() ?: return@withTemporaryInspectionFlags null
        val root = svc.rootInActiveWindow ?: return@withTemporaryInspectionFlags null
        toUiNodeInfo(root, depth = 0)
    }

    private fun toUiNodeInfo(node: AccessibilityNodeInfo, depth: Int): UiNodeInfo {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val children = if (depth < 12) {
            (0 until node.childCount).mapNotNull { i -> node.getChild(i)?.let { toUiNodeInfo(it, depth + 1) } }
        } else emptyList()
        return UiNodeInfo(
            text = node.text?.toString(),
            viewId = node.viewIdResourceName,
            contentDescription = node.contentDescription?.toString(),
            className = node.className?.toString(),
            packageName = node.packageName?.toString(),
            boundsLeft = rect.left, boundsTop = rect.top, boundsRight = rect.right, boundsBottom = rect.bottom,
            clickable = node.isClickable,
            editable = node.isEditable,
            children = children
        )
    }

    private fun findNode(root: AccessibilityNodeInfo?, sel: UiNodeSelector): AccessibilityNodeInfo? {
        root ?: return null
        if (!sel.viewId.isNullOrBlank()) {
            val byId = root.findAccessibilityNodeInfosByViewId(sel.viewId!!)
            if (byId.isNotEmpty()) return byId.first()
        }
        if (!sel.text.isNullOrBlank()) {
            val byText = root.findAccessibilityNodeInfosByText(sel.text!!)
            if (byText.isNotEmpty()) {
                return byText.firstOrNull {
                    if (sel.exactMatch) it.text?.toString() == sel.text else true
                }
            }
        }
        if (!sel.contentDescription.isNullOrBlank()) {
            return findByContentDesc(root, sel.contentDescription!!, sel.exactMatch)
        }
        return null
    }

    private fun findByContentDesc(node: AccessibilityNodeInfo, target: String, exact: Boolean): AccessibilityNodeInfo? {
        val desc = node.contentDescription?.toString()
        if (desc != null && (if (exact) desc == target else desc.contains(target, ignoreCase = true))) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = node.getChild(i)?.let { findByContentDesc(it, target, exact) }
            if (found != null) return found
        }
        return null
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo, longClick: Boolean): Boolean {
        val action = if (longClick) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var cur: AccessibilityNodeInfo? = node
        var hops = 0
        while (cur != null && hops < 5) {
            if (cur.isClickable || longClick) {
                if (cur.performAction(action)) return true
            }
            cur = cur.parent
            hops++
        }
        return false
    }

    private suspend fun dispatchTap(svc: AccessibilityService, x: Float, y: Float, usePercent: Boolean, longPress: Boolean): Boolean {
        val dm = svc.resources.displayMetrics
        val ax = if (usePercent) x * dm.widthPixels / 100f else x
        val ay = if (usePercent) y * dm.heightPixels / 100f else y
        val path = Path().apply { moveTo(ax, ay) }
        val duration = if (longPress) 700L else 50L
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()
        return awaitGesture(svc, gesture)
    }

    private suspend fun awaitGesture(svc: AccessibilityService, gesture: GestureDescription): Boolean {
        val done = CompletableDeferred<Boolean>()
        val started = svc.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { done.complete(true) }
            override fun onCancelled(gestureDescription: GestureDescription?) { done.complete(false) }
        }, null)
        return if (started) done.await() else false
    }
}

@Singleton class AppLaunchTriggerAdapter @Inject constructor() : TriggerAdapter {
    override val typeId = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.ACCESSIBILITY_SERVICE
    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = emptyFlow()
    companion object { const val TYPE_ID = "trigger.app_launch" }
}

@Singleton class AppLaunchTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = AppLaunchTriggerAdapter.TYPE_ID
    override val displayName = "App Launched / Closed"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Apps"
    override val requiredCapabilities = setOf(SystemCapability.ACCESSIBILITY)
    override val lifecycleRequirement = TriggerLifecycleRequirement.ACCESSIBILITY_SERVICE
    override val accessibilityEventMask = AccessibilityMaskPlan.EVENT_WINDOW_STATE_CHANGED
    override fun summarize(config: JsonObject) =
        config["packageName"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let { "App: $it" } ?: "Any app change"
}

@Singleton class HardwareKeyTriggerAdapter @Inject constructor() : TriggerAdapter {
    override val typeId = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.ACCESSIBILITY_SERVICE
    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = emptyFlow()
    companion object { const val TYPE_ID = "trigger.hardware_key" }
}

@Singleton class HardwareKeyTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = HardwareKeyTriggerAdapter.TYPE_ID
    override val displayName = "Volume Button Press"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "User Input"
    override val requiredCapabilities = setOf(SystemCapability.ACCESSIBILITY)
    override val lifecycleRequirement = TriggerLifecycleRequirement.ACCESSIBILITY_SERVICE
    override val accessibilityFilterKeyEvents = true
    override fun summarize(config: JsonObject) = "Volume key press"
}

@Singleton class UiClickTriggerAdapter @Inject constructor() : TriggerAdapter {
    override val typeId = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.ACCESSIBILITY_SERVICE
    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = emptyFlow()
    companion object { const val TYPE_ID = "trigger.ui_click" }
}

@Singleton class UiClickTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = UiClickTriggerAdapter.TYPE_ID
    override val displayName = "UI Element Clicked"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "UI Automation"
    override val requiredCapabilities = setOf(SystemCapability.ACCESSIBILITY)
    override val lifecycleRequirement = TriggerLifecycleRequirement.ACCESSIBILITY_SERVICE
    override val accessibilityEventMask = AccessibilityMaskPlan.EVENT_VIEW_CLICKED
    override val accessibilityReportViewIds = true
    override val accessibilityPackageConfigKey = "packages"
    override fun summarize(config: JsonObject) = "UI click: ${config["text"]?.jsonPrimitive?.contentOrNull ?: config["viewId"]?.jsonPrimitive?.contentOrNull ?: "any"}"
}

@Singleton class ScreenContentTriggerAdapter @Inject constructor() : TriggerAdapter {
    override val typeId = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.ACCESSIBILITY_SERVICE
    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = emptyFlow()
    companion object { const val TYPE_ID = "trigger.screen_content" }
}

@Singleton class ScreenContentTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ScreenContentTriggerAdapter.TYPE_ID
    override val displayName = "Screen Content Changed"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "UI Automation"
    override val requiredCapabilities = setOf(SystemCapability.ACCESSIBILITY)
    override val lifecycleRequirement = TriggerLifecycleRequirement.ACCESSIBILITY_SERVICE
    override val accessibilityEventMask = AccessibilityMaskPlan.EVENT_WINDOW_CONTENT_CHANGED
    override val accessibilityReportViewIds = true
    override val accessibilityPackageConfigKey = "packages"
    override fun summarize(config: JsonObject) = "Screen content changed"
}
