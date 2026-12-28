package com.meatproxy.autoflow.actions

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.PrivilegedCapability
import com.meatproxy.autoflow.engine.model.RestorableStateSnapshot
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.AccessibilityControllerPort
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import com.meatproxy.autoflow.engine.spi.SettingTable
import com.meatproxy.autoflow.engine.spi.UiAutomationPort
import com.meatproxy.autoflow.privilege.PrivilegeRouter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolves `"on" | "off" | "toggle"` (with fallback to legacy boolean keys like `"enabled"`).
 */
internal fun resolveToggleTarget(
    config: JsonObject,
    legacyBooleanKey: String = "enabled",
    defaultValue: Boolean = true,
    currentState: () -> Boolean
): Boolean {
    return when (config["mode"]?.jsonPrimitive?.contentOrNull?.lowercase()) {
        "on", "true", "enable", "enabled" -> true
        "off", "false", "disable", "disabled" -> false
        "toggle" -> !currentState()
        else -> config[legacyBooleanKey]?.jsonPrimitive?.booleanOrNull ?: defaultValue
    }
}

internal fun summarizeToggle(label: String, config: JsonObject, legacyBooleanKey: String = "enabled"): String {
    return when (config["mode"]?.jsonPrimitive?.contentOrNull?.lowercase()) {
        "on", "true", "enable", "enabled" -> "Turn $label On"
        "off", "false", "disable", "disabled" -> "Turn $label Off"
        "toggle" -> "Toggle $label"
        else -> if (config[legacyBooleanKey]?.jsonPrimitive?.booleanOrNull == false) "Turn $label Off" else "Turn $label On"
    }
}

// 1. Sound / Ringer Mode
@Singleton
class RingerModeActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    private fun modeToInt(mode: String, current: Int): Int = when (mode.lowercase()) {
        "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
        "silent" -> AudioManager.RINGER_MODE_SILENT
        "cycle" -> when (current) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        else -> AudioManager.RINGER_MODE_NORMAL
    }

    override suspend fun captureRestorableSnapshot(config: JsonObject, ctx: ExecutionContext): RestorableStateSnapshot? {
        val am = context.getSystemService(AudioManager::class.java) ?: return null
        val cur = am.ringerMode
        val target = modeToInt(config["mode"]?.jsonPrimitive?.contentOrNull ?: "normal", cur)
        return RestorableStateSnapshot("system.ringer_mode", typeId, cur.toString(), target.toString())
    }

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val am = context.getSystemService(AudioManager::class.java)
            ?: return ActionResult.Failure("NO_SERVICE", "AudioManager unavailable")
        val mode = config["mode"]?.jsonPrimitive?.contentOrNull ?: "normal"
        val target = modeToInt(mode, am.ringerMode)
        if (target == AudioManager.RINGER_MODE_SILENT) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm?.isNotificationPolicyAccessGranted != true) {
                return ActionResult.Failure("PERMISSION_DENIED", "DND / Notification Policy access required for Silent mode")
            }
        }
        if (!ctx.isDryRun) {
            am.ringerMode = target
        }
        return ActionResult.Success(VariableValue.IntVal(target.toLong()), "Sound mode -> $mode")
    }

    override suspend fun restoreSnapshot(snapshot: RestorableStateSnapshot): ActionResult {
        val am = context.getSystemService(AudioManager::class.java)
            ?: return ActionResult.Failure("NO_SERVICE", "AudioManager unavailable")
        val target = snapshot.appliedValueJson.toIntOrNull() ?: AudioManager.RINGER_MODE_NORMAL
        runCatching { am.ringerMode = target }
        return ActionResult.Success(summary = "Restored sound mode")
    }

    companion object { const val TYPE_ID = "action.ringer_mode" }
}

@Singleton
class RingerModeActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = RingerModeActionExecutor.TYPE_ID
    override val displayName = "Sound / Ringer Mode"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override fun summarize(config: JsonObject) =
        "Sound: ${(config["mode"]?.jsonPrimitive?.contentOrNull ?: "normal").replaceFirstChar { it.uppercase() }}"
}

// 2. Battery Saver
@Singleton
class BatterySaverActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val router: PrivilegeRouter
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val target = resolveToggleTarget(config) {
            context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Bool(target), "dry-run battery_saver=$target")
        return when (val res = router.execute(PrivilegedCommand.WriteSystemSetting(SettingTable.GLOBAL, "low_power", if (target) "1" else "0"))) {
            is PrivilegeResult.Success -> ActionResult.Success(VariableValue.Bool(target), "Battery Saver -> ${if (target) "On" else "Off"} (${res.providerTier.name})")
            is PrivilegeResult.Failure -> ActionResult.Failure(res.code, "[${res.providerTier.name}] ${res.message}")
        }
    }

    companion object { const val TYPE_ID = "action.battery_saver" }
}

@Singleton
class BatterySaverActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = BatterySaverActionExecutor.TYPE_ID
    override val displayName = "Battery Saver"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredPrivileges = setOf(PrivilegedCapability.WRITE_SECURE_SETTINGS)
    override fun summarize(config: JsonObject) = summarizeToggle("Battery Saver", config)
}

// 3. Dark Mode
@Singleton
class DarkModeActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val router: PrivilegeRouter
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val rawMode = config["mode"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "toggle"
        val resolvedMode = if (rawMode == "toggle") {
            val isDarkNow = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            if (isDarkNow) "off" else "on"
        } else {
            rawMode
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Str(resolvedMode), "dry-run dark_mode=$resolvedMode")
        return when (val res = router.execute(PrivilegedCommand.SetDarkMode(resolvedMode))) {
            is PrivilegeResult.Success -> ActionResult.Success(VariableValue.Str(resolvedMode), "Dark Mode -> $resolvedMode (${res.providerTier.name})")
            is PrivilegeResult.Failure -> ActionResult.Failure(res.code, "[${res.providerTier.name}] ${res.message}")
        }
    }

    companion object { const val TYPE_ID = "action.dark_mode" }
}

@Singleton
class DarkModeActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = DarkModeActionExecutor.TYPE_ID
    override val displayName = "Dark Mode"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredPrivileges = setOf(PrivilegedCapability.DARK_MODE_CONTROL)
    override fun summarize(config: JsonObject) = when (config["mode"]?.jsonPrimitive?.contentOrNull?.lowercase()) {
        "on", "yes", "dark" -> "Turn Dark Mode On"
        "off", "no", "light" -> "Turn Dark Mode Off"
        "auto" -> "Dark Mode: Auto"
        else -> "Toggle Dark Mode"
    }
}

// 4. NFC Toggle
@Singleton
class NfcControlActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val router: PrivilegeRouter
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val target = resolveToggleTarget(config) {
            runCatching { NfcAdapter.getDefaultAdapter(context)?.isEnabled == true }.getOrDefault(false)
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Bool(target), "dry-run nfc=$target")
        return when (val res = router.execute(PrivilegedCommand.SetNfcEnabled(target))) {
            is PrivilegeResult.Success -> ActionResult.Success(VariableValue.Bool(target), "NFC -> ${if (target) "On" else "Off"} (${res.providerTier.name})")
            is PrivilegeResult.Failure -> ActionResult.Failure(res.code, "[${res.providerTier.name}] ${res.message}")
        }
    }

    companion object { const val TYPE_ID = "action.nfc" }
}

@Singleton
class NfcControlActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = NfcControlActionExecutor.TYPE_ID
    override val displayName = "NFC"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredPrivileges = setOf(PrivilegedCapability.NFC_CONTROL)
    override fun summarize(config: JsonObject) = summarizeToggle("NFC", config)
}

// 5. Night Light / Eye Comfort
@Singleton
class NightLightActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val router: PrivilegeRouter
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val target = resolveToggleTarget(config) {
            runCatching {
                Settings.Secure.getInt(context.contentResolver, "night_display_activated", 0) == 1
            }.getOrDefault(false)
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Bool(target), "dry-run night_light=$target")
        return when (val res = router.execute(PrivilegedCommand.WriteSystemSetting(SettingTable.SECURE, "night_display_activated", if (target) "1" else "0"))) {
            is PrivilegeResult.Success -> ActionResult.Success(VariableValue.Bool(target), "Night Light -> ${if (target) "On" else "Off"} (${res.providerTier.name})")
            is PrivilegeResult.Failure -> ActionResult.Failure(res.code, "[${res.providerTier.name}] ${res.message}")
        }
    }

    companion object { const val TYPE_ID = "action.night_light" }
}

@Singleton
class NightLightActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = NightLightActionExecutor.TYPE_ID
    override val displayName = "Night Light"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredPrivileges = setOf(PrivilegedCapability.WRITE_SECURE_SETTINGS)
    override fun summarize(config: JsonObject) = summarizeToggle("Night Light", config)
}

// 6. Screen Timeout
@Singleton
class ScreenTimeoutActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun captureRestorableSnapshot(config: JsonObject, ctx: ExecutionContext): RestorableStateSnapshot? {
        if (!Settings.System.canWrite(context)) return null
        val cur = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 60_000)
        val seconds = (config["seconds"]?.jsonPrimitive?.intOrNull ?: 60).coerceIn(15, 1800)
        return RestorableStateSnapshot("screen.timeout", typeId, cur.toString(), (seconds * 1000).toString())
    }

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val seconds = (config["seconds"]?.jsonPrimitive?.intOrNull ?: 60).coerceIn(15, 1800)
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.IntVal(seconds.toLong()), "dry-run timeout=${seconds}s")
        if (!Settings.System.canWrite(context)) {
            return ActionResult.Failure("PERMISSION_DENIED", "WRITE_SETTINGS permission required")
        }
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, seconds * 1000)
        return ActionResult.Success(VariableValue.IntVal(seconds.toLong()), "Screen timeout -> ${formatSeconds(seconds)}")
    }

    override suspend fun restoreSnapshot(snapshot: RestorableStateSnapshot): ActionResult {
        if (!Settings.System.canWrite(context)) return ActionResult.Failure("PERMISSION_DENIED", "WRITE_SETTINGS required")
        val ms = snapshot.appliedValueJson.toIntOrNull() ?: 60_000
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, ms)
        return ActionResult.Success(summary = "Restored screen timeout")
    }

    companion object {
        const val TYPE_ID = "action.screen_timeout"
        fun formatSeconds(sec: Int): String = if (sec >= 60 && sec % 60 == 0) "${sec / 60} min" else "${sec}s"
    }
}

@Singleton
class ScreenTimeoutActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ScreenTimeoutActionExecutor.TYPE_ID
    override val displayName = "Screen Timeout"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override fun summarize(config: JsonObject): String {
        val sec = (config["seconds"]?.jsonPrimitive?.intOrNull ?: 60).coerceIn(15, 1800)
        return "Screen timeout: ${ScreenTimeoutActionExecutor.formatSeconds(sec)}"
    }
}

// 7. Auto-Sync
@Singleton
class AutoSyncActionExecutor @Inject constructor() : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val target = resolveToggleTarget(config) {
            runCatching { ContentResolver.getMasterSyncAutomatically() }.getOrDefault(true)
        }
        if (!ctx.isDryRun) {
            runCatching { ContentResolver.setMasterSyncAutomatically(target) }
                .onFailure { return ActionResult.Failure("SYNC_ERROR", it.message ?: "Failed to update Auto-Sync") }
        }
        return ActionResult.Success(VariableValue.Bool(target), "Auto-Sync -> ${if (target) "On" else "Off"}")
    }

    companion object { const val TYPE_ID = "action.auto_sync" }
}

@Singleton
class AutoSyncActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = AutoSyncActionExecutor.TYPE_ID
    override val displayName = "Auto-Sync"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override fun summarize(config: JsonObject) = summarizeToggle("Auto-Sync", config)
}

// 8. Hotspot / Tethering
@Singleton
class HotspotActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val router: PrivilegeRouter
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val mode = config["mode"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "open_settings"
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Str(mode), "dry-run hotspot=$mode")
        if (mode == "open_settings") {
            return runCatching {
                context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                ActionResult.Success(VariableValue.Str("open_settings"), "Opened Hotspot settings")
            }.getOrElse {
                ActionResult.Failure("INTENT_FAILED", it.message ?: "Unable to open Hotspot settings")
            }
        }
        val enable = mode == "on" || mode == "true" || mode == "enable"
        return when (val res = router.execute(PrivilegedCommand.SetHotspotEnabled(enable))) {
            is PrivilegeResult.Success -> ActionResult.Success(VariableValue.Bool(enable), "Hotspot -> ${if (enable) "On" else "Off"} (${res.providerTier.name})")
            is PrivilegeResult.Failure -> ActionResult.Failure(res.code, "[${res.providerTier.name}] ${res.message}")
        }
    }

    companion object { const val TYPE_ID = "action.hotspot" }
}

@Singleton
class HotspotActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = HotspotActionExecutor.TYPE_ID
    override val displayName = "Hotspot / Tethering"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredPrivileges = setOf(PrivilegedCapability.HOTSPOT_CONTROL)
    override fun summarize(config: JsonObject) = when (config["mode"]?.jsonPrimitive?.contentOrNull?.lowercase()) {
        "on", "true" -> "Turn Hotspot On"
        "off", "false" -> "Turn Hotspot Off"
        else -> "Open Hotspot Settings"
    }
}

// 9. System Panel / Global Navigation
@Singleton
class SystemPanelActionExecutor @Inject constructor(
    private val accessibilityController: AccessibilityControllerPort
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val panel = config["panel"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "quick_settings"
        val actionId = when (panel) {
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "screenshot" -> AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT
            "split_screen" -> AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN
            else -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Str(panel), "dry-run panel=$panel")
        val ok = accessibilityController.performGlobalAction(actionId)
        return if (ok) ActionResult.Success(VariableValue.Str(panel), "System action: $panel")
        else ActionResult.Failure("ACCESSIBILITY_OFF", "Enable AutoFlow AccessibilityService to perform '$panel'")
    }

    companion object { const val TYPE_ID = "action.system_panel" }
}

@Singleton
class SystemPanelActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = SystemPanelActionExecutor.TYPE_ID
    override val displayName = "System Panel / Navigation"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override val requiredCapabilities = setOf(SystemCapability.ACCESSIBILITY)
    override fun summarize(config: JsonObject): String = when (config["panel"]?.jsonPrimitive?.contentOrNull?.lowercase()) {
        "notifications" -> "Open Notifications"
        "home" -> "Press Home"
        "back" -> "Press Back"
        "recents" -> "Open Recents"
        "screenshot" -> "Take Screenshot"
        "split_screen" -> "Toggle Split Screen"
        else -> "Open Quick Settings"
    }
}

// 10. Enable / Disable App (App State Toggle)
@Singleton
class AppStateToggleActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val router: PrivilegeRouter
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val pkg = ctx.interpolate(config["packageName"]?.jsonPrimitive?.contentOrNull.orEmpty()).text.trim()
        if (pkg.isBlank()) return ActionResult.Failure("BAD_CONFIG", "Missing 'packageName'")
        val label = config["appLabel"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: pkg
        val target = resolveToggleTarget(config) {
            runCatching { context.packageManager.getApplicationInfo(pkg, 0).enabled }.getOrDefault(true)
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Bool(target), "dry-run app_state $label=$target")
        return when (val res = router.execute(PrivilegedCommand.SetAppEnabled(pkg, target))) {
            is PrivilegeResult.Success -> ActionResult.Success(
                VariableValue.Bool(target),
                "${if (target) "Enabled" else "Disabled"} $label (${res.providerTier.name})"
            )
            is PrivilegeResult.Failure -> ActionResult.Failure(res.code, "[${res.providerTier.name}] ${res.message}")
        }
    }

    companion object { const val TYPE_ID = "action.app_state" }
}

@Singleton
class AppStateToggleActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = AppStateToggleActionExecutor.TYPE_ID
    override val displayName = "Enable / Disable App"
    override val kind = BlockKind.ACTION
    override val category = "Apps"
    override val requiredPrivileges = setOf(PrivilegedCapability.APP_STATE_CONTROL)
    override fun summarize(config: JsonObject): String {
        val label = config["appLabel"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            ?: config["packageName"]?.jsonPrimitive?.contentOrNull
            ?: "app"
        return when (config["mode"]?.jsonPrimitive?.contentOrNull?.lowercase()) {
            "enable", "on" -> "Enable $label"
            "disable", "off" -> "Disable $label"
            else -> "Toggle $label"
        }
    }
}
