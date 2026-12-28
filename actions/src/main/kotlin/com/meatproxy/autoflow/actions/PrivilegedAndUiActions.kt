package com.meatproxy.autoflow.actions

import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.PrivilegedCapability
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import com.meatproxy.autoflow.engine.spi.UiAutomationPort
import com.meatproxy.autoflow.engine.spi.UiNodeSelector
import com.meatproxy.autoflow.privilege.PrivilegeRouter
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import javax.inject.Inject
import javax.inject.Singleton

private fun PrivilegeResult.toActionResult(): ActionResult = when (this) {
    is PrivilegeResult.Success -> ActionResult.Success(
        output = VariableValue.Obj(
            mapOf(
                "stdout" to VariableValue.Str(stdout),
                "exitCode" to VariableValue.IntVal(exitCode.toLong()),
                "tier" to VariableValue.Str(providerTier.name)
            )
        ),
        summary = "${providerTier.name}: ${stdout.take(60).ifBlank { "ok" }}"
    )
    is PrivilegeResult.Failure -> ActionResult.Failure(code, "[${providerTier.name}] $message")
}

// --- Restricted Connectivity & System Actions (via PrivilegeRouter) ---

@Singleton class WifiControlActionExecutor @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val router: PrivilegeRouter
) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val enabled = resolveToggleTarget(config) {
            runCatching { context.getSystemService(android.net.wifi.WifiManager::class.java)?.isWifiEnabled == true }.getOrDefault(false)
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Bool(enabled), "dry-run wifi=$enabled")
        return router.execute(PrivilegedCommand.SetWifiEnabled(enabled)).toActionResult()
    }
    companion object { const val TYPE_ID = "action.wifi" }
}
@Singleton class WifiControlDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = WifiControlActionExecutor.TYPE_ID
    override val displayName = "Wi-Fi"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredPrivileges = setOf(PrivilegedCapability.WIFI_CONTROL)
    override fun summarize(config: JsonObject) = summarizeToggle("Wi-Fi", config)
}

@Singleton class MobileDataControlActionExecutor @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val router: PrivilegeRouter
) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val enabled = resolveToggleTarget(config) {
            runCatching {
                android.provider.Settings.Global.getInt(context.contentResolver, "mobile_data", 1) != 0
            }.getOrDefault(true)
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Bool(enabled), "dry-run mobile_data=$enabled")
        return router.execute(PrivilegedCommand.SetMobileDataEnabled(enabled)).toActionResult()
    }
    companion object { const val TYPE_ID = "action.mobile_data" }
}
@Singleton class MobileDataControlDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = MobileDataControlActionExecutor.TYPE_ID
    override val displayName = "Mobile Data"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredPrivileges = setOf(PrivilegedCapability.MOBILE_DATA_CONTROL)
    override fun summarize(config: JsonObject) = summarizeToggle("Mobile Data", config)
}

@Singleton class BluetoothControlActionExecutor @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val router: PrivilegeRouter
) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val enabled = resolveToggleTarget(config) {
            runCatching { context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled == true }.getOrDefault(false)
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Bool(enabled), "dry-run bluetooth=$enabled")
        return router.execute(PrivilegedCommand.SetBluetoothEnabled(enabled)).toActionResult()
    }
    companion object { const val TYPE_ID = "action.bluetooth" }
}
@Singleton class BluetoothControlDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = BluetoothControlActionExecutor.TYPE_ID
    override val displayName = "Bluetooth"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredPrivileges = setOf(PrivilegedCapability.BLUETOOTH_CONTROL)
    override fun summarize(config: JsonObject) = summarizeToggle("Bluetooth", config)
}

@Singleton class LocationModeControlActionExecutor @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val router: PrivilegeRouter
) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val enabled = resolveToggleTarget(config) {
            runCatching { context.getSystemService(android.location.LocationManager::class.java)?.isLocationEnabled == true }.getOrDefault(false)
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Bool(enabled), "dry-run location=$enabled")
        return router.execute(PrivilegedCommand.SetLocationMode(enabled)).toActionResult()
    }
    companion object { const val TYPE_ID = "action.location_mode" }
}
@Singleton class LocationModeControlDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = LocationModeControlActionExecutor.TYPE_ID
    override val displayName = "Location / GPS"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredPrivileges = setOf(PrivilegedCapability.LOCATION_MODE_CONTROL)
    override fun summarize(config: JsonObject) = summarizeToggle("Location", config)
}

@Singleton class AirplaneModeControlActionExecutor @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val router: PrivilegeRouter
) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val enabled = resolveToggleTarget(config) {
            runCatching {
                android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.AIRPLANE_MODE_ON, 0) != 0
            }.getOrDefault(false)
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Bool(enabled), "dry-run airplane=$enabled")
        return router.execute(PrivilegedCommand.SetAirplaneMode(enabled)).toActionResult()
    }
    companion object { const val TYPE_ID = "action.airplane_mode" }
}
@Singleton class AirplaneModeControlDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = AirplaneModeControlActionExecutor.TYPE_ID
    override val displayName = "Airplane Mode"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredPrivileges = setOf(PrivilegedCapability.AIRPLANE_MODE_CONTROL)
    override fun summarize(config: JsonObject) = summarizeToggle("Airplane Mode", config)
}

@Singleton class LockScreenActionExecutor @Inject constructor(private val router: PrivilegeRouter) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        if (ctx.isDryRun) return ActionResult.Success(summary = "dry-run lock_screen")
        return router.execute(PrivilegedCommand.LockScreen()).toActionResult()
    }
    companion object { const val TYPE_ID = "action.lock_screen" }
}
@Singleton class LockScreenDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = LockScreenActionExecutor.TYPE_ID
    override val displayName = "Lock Screen"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredPrivileges = setOf(PrivilegedCapability.LOCK_SCREEN)
    override fun summarize(config: JsonObject) = "Lock screen"
}

@Singleton class ForceStopAppActionExecutor @Inject constructor(private val router: PrivilegeRouter) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val pkg = ctx.interpolate(config["packageName"]?.jsonPrimitive?.contentOrNull.orEmpty()).text.trim()
        if (pkg.isBlank()) return ActionResult.Failure("BAD_CONFIG", "Missing 'packageName'")
        if (ctx.isDryRun) return ActionResult.Success(summary = "dry-run force-stop $pkg")
        return router.execute(PrivilegedCommand.ForceStopPackage(pkg)).toActionResult()
    }
    companion object { const val TYPE_ID = "action.force_stop" }
}
@Singleton class ForceStopDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ForceStopAppActionExecutor.TYPE_ID
    override val displayName = "Force-Stop App"
    override val kind = BlockKind.ACTION
    override val category = "Apps"
    override val requiredPrivileges = setOf(PrivilegedCapability.FORCE_STOP_APP)
    override fun summarize(config: JsonObject): String {
        val label = config["appLabel"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            ?: config["packageName"]?.jsonPrimitive?.contentOrNull
            ?: "?"
        return "Force-stop $label"
    }
}

@Singleton class ShellCommandActionExecutor @Inject constructor(private val router: PrivilegeRouter) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val rawScript = config["script"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (rawScript.isBlank()) return ActionResult.Failure("BAD_CONFIG", "Missing 'script'")
        val script = ctx.interpolate(rawScript)
        if (ctx.isDryRun) return ActionResult.Success(summary = "dry-run shell")
        val timeout = (config["timeoutMs"]?.jsonPrimitive?.longOrNull ?: 30_000L).coerceIn(500L, 60_000L)
        return router.execute(PrivilegedCommand.ExecuteUserShell(script.text, timeout)).toActionResult()
    }
    companion object { const val TYPE_ID = "action.shell" }
}
@Singleton class ShellCommandDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ShellCommandActionExecutor.TYPE_ID
    override val displayName = "Run Shell Command"
    override val kind = BlockKind.ACTION
    override val category = "System"
    override val requiredPrivileges = setOf(PrivilegedCapability.SHELL_EXEC)
    override fun summarize(config: JsonObject) = config["script"]?.jsonPrimitive?.contentOrNull?.take(36) ?: "Shell command"
}

// --- AutoInput Equivalent UI Automation Actions ---

@Singleton class UiClickActionExecutor @Inject constructor(private val uiPort: UiAutomationPort) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val selector = UiNodeSelector(
            text = config["text"]?.jsonPrimitive?.contentOrNull?.let { ctx.interpolate(it).text },
            viewId = config["viewId"]?.jsonPrimitive?.contentOrNull,
            contentDescription = config["contentDescription"]?.jsonPrimitive?.contentOrNull,
            x = config["x"]?.jsonPrimitive?.floatOrNull,
            y = config["y"]?.jsonPrimitive?.floatOrNull,
            usePercentCoordinates = config["usePercent"]?.jsonPrimitive?.booleanOrNull == true,
            exactMatch = config["exact"]?.jsonPrimitive?.booleanOrNull == true
        )
        val longClick = config["longClick"]?.jsonPrimitive?.booleanOrNull == true
        if (ctx.isDryRun) return ActionResult.Success(summary = "dry-run ui_click")
        val ok = if (longClick) uiPort.longClick(selector) else uiPort.click(selector)
        return if (ok) ActionResult.Success(VariableValue.Bool(true), "UI click succeeded")
        else ActionResult.Failure("UI_NODE_NOT_FOUND", "Could not find or click target element")
    }
    companion object { const val TYPE_ID = "action.ui_click" }
}
@Singleton class UiClickDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = UiClickActionExecutor.TYPE_ID
    override val displayName = "UI Click / Long-Click"
    override val kind = BlockKind.ACTION
    override val category = "UI Automation"
    override val requiredCapabilities = setOf(SystemCapability.ACCESSIBILITY)
    override fun summarize(config: JsonObject) =
        "Click ${config["text"]?.jsonPrimitive?.contentOrNull ?: config["viewId"]?.jsonPrimitive?.contentOrNull ?: "coords"}"
}

@Singleton class UiGestureActionExecutor @Inject constructor(private val uiPort: UiAutomationPort) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val x1 = config["x1"]?.jsonPrimitive?.floatOrNull ?: 50f
        val y1 = config["y1"]?.jsonPrimitive?.floatOrNull ?: 75f
        val x2 = config["x2"]?.jsonPrimitive?.floatOrNull ?: 50f
        val y2 = config["y2"]?.jsonPrimitive?.floatOrNull ?: 25f
        val duration = config["durationMs"]?.jsonPrimitive?.longOrNull ?: 300L
        val usePercent = config["usePercent"]?.jsonPrimitive?.booleanOrNull ?: true
        if (ctx.isDryRun) return ActionResult.Success(summary = "dry-run swipe")
        val ok = uiPort.swipe(x1, y1, x2, y2, duration, usePercent)
        return if (ok) ActionResult.Success(VariableValue.Bool(true), "Swipe gesture completed")
        else ActionResult.Failure("GESTURE_FAILED", "AccessibilityService unavailable or gesture cancelled")
    }
    companion object { const val TYPE_ID = "action.ui_gesture" }
}
@Singleton class UiGestureDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = UiGestureActionExecutor.TYPE_ID
    override val displayName = "UI Swipe / Gesture"
    override val kind = BlockKind.ACTION
    override val category = "UI Automation"
    override val requiredCapabilities = setOf(SystemCapability.ACCESSIBILITY)
    override fun summarize(config: JsonObject) = "Swipe gesture"
}

@Singleton class UiTextInputActionExecutor @Inject constructor(private val uiPort: UiAutomationPort) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val selector = UiNodeSelector(
            text = config["targetText"]?.jsonPrimitive?.contentOrNull,
            viewId = config["viewId"]?.jsonPrimitive?.contentOrNull,
            contentDescription = config["contentDescription"]?.jsonPrimitive?.contentOrNull
        )
        val input = ctx.interpolate(config["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
        if (ctx.isDryRun) return ActionResult.Success(summary = "dry-run ui_input", containsSecret = input.containsSecret)
        val ok = uiPort.inputText(selector, input.text)
        return if (ok) ActionResult.Success(VariableValue.Bool(true), "Text entered", input.containsSecret)
        else ActionResult.Failure("UI_INPUT_FAILED", "Editable node not found")
    }
    companion object { const val TYPE_ID = "action.ui_input" }
}
@Singleton class UiTextInputDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = UiTextInputActionExecutor.TYPE_ID
    override val displayName = "UI Text Input"
    override val kind = BlockKind.ACTION
    override val category = "UI Automation"
    override val requiredCapabilities = setOf(SystemCapability.ACCESSIBILITY)
    override fun summarize(config: JsonObject) = "Type into ${config["viewId"]?.jsonPrimitive?.contentOrNull ?: "field"}"
}

@Singleton class UiReadScreenActionExecutor @Inject constructor(private val uiPort: UiAutomationPort) : ActionExecutor {
    override val typeId = TYPE_ID
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Obj(emptyMap()), "dry-run read_screen")
        val tree = uiPort.readScreenHierarchy()
            ?: return ActionResult.Failure("UI_UNAVAILABLE", "No active window hierarchy available")
        return ActionResult.Success(tree.toVariableValue(), "Read hierarchy for ${tree.packageName}")
    }
    companion object { const val TYPE_ID = "action.ui_read_screen" }
}
@Singleton class UiReadScreenDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = UiReadScreenActionExecutor.TYPE_ID
    override val displayName = "Read Screen Hierarchy"
    override val kind = BlockKind.ACTION
    override val category = "UI Automation"
    override val requiredCapabilities = setOf(SystemCapability.ACCESSIBILITY)
    override fun summarize(config: JsonObject) = "Dump active window UI tree"
}
