package com.meatproxy.autoflow.actions

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.KeyEvent
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.RestorableStateSnapshot
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class VolumeActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    private fun streamId(name: String): Int = when (name.lowercase()) {
        "ring" -> AudioManager.STREAM_RING
        "alarm" -> AudioManager.STREAM_ALARM
        "notification", "notif" -> AudioManager.STREAM_NOTIFICATION
        "call", "voice" -> AudioManager.STREAM_VOICE_CALL
        else -> AudioManager.STREAM_MUSIC
    }

    override suspend fun captureRestorableSnapshot(config: JsonObject, ctx: ExecutionContext): RestorableStateSnapshot? {
        val am = context.getSystemService(AudioManager::class.java) ?: return null
        val streamName = config["stream"]?.jsonPrimitive?.contentOrNull ?: "media"
        val stream = streamId(streamName)
        val current = am.getStreamVolume(stream)
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        val targetPct = config["percent"]?.jsonPrimitive?.intOrNull ?: return null
        val targetAbs = ((targetPct.coerceIn(0, 100) * max) / 100.0).toInt().coerceIn(0, max)
        return RestorableStateSnapshot(
            settingKey = "volume.$streamName",
            actionTypeId = typeId,
            originalValueJson = "$stream:$current",
            appliedValueJson = "$stream:$targetAbs"
        )
    }

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val am = context.getSystemService(AudioManager::class.java)
            ?: return ActionResult.Failure("NO_SERVICE", "AudioManager unavailable")
        val streamName = config["stream"]?.jsonPrimitive?.contentOrNull ?: "media"
        val stream = streamId(streamName)
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        val pct = config["percent"]?.jsonPrimitive?.intOrNull
            ?: config["levelExpr"]?.jsonPrimitive?.contentOrNull?.let { ctx.evalExpression(it).value.asLongOrNull()?.toInt() }
            ?: return ActionResult.Failure("BAD_CONFIG", "Missing 'percent'")
        val target = ((pct.coerceIn(0, 100) * max) / 100.0).toInt().coerceIn(0, max)
        if (!ctx.isDryRun) {
            am.setStreamVolume(stream, target, 0)
        }
        return ActionResult.Success(VariableValue.IntVal(target.toLong()), "$streamName volume -> $pct%")
    }

    override suspend fun restoreSnapshot(snapshot: RestorableStateSnapshot): ActionResult {
        val am = context.getSystemService(AudioManager::class.java)
            ?: return ActionResult.Failure("NO_SERVICE", "AudioManager unavailable")
        val parts = snapshot.appliedValueJson.split(":")
        if (parts.size != 2) return ActionResult.Failure("BAD_SNAPSHOT", "Invalid volume snapshot")
        am.setStreamVolume(parts[0].toInt(), parts[1].toInt(), 0)
        return ActionResult.Success(summary = "Restored ${snapshot.settingKey}")
    }

    companion object { const val TYPE_ID = "action.volume" }
}

@Singleton
class VolumeActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = VolumeActionExecutor.TYPE_ID
    override val displayName = "Set Volume"
    override val kind = BlockKind.ACTION
    override val category = "Device"
    override fun summarize(config: JsonObject) =
        "${config["stream"]?.jsonPrimitive?.contentOrNull ?: "media"} -> ${config["percent"]?.jsonPrimitive?.intOrNull ?: "?"}%"
}

@Singleton
class BrightnessActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun captureRestorableSnapshot(config: JsonObject, ctx: ExecutionContext): RestorableStateSnapshot? {
        if (!Settings.System.canWrite(context)) return null
        val curLevel = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        val curMode = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
        val targetAuto = config["auto"]?.jsonPrimitive?.booleanOrNull
        val targetPct = config["percent"]?.jsonPrimitive?.intOrNull
        val targetLevel = targetPct?.let { ((it.coerceIn(0, 100) * 255) / 100) } ?: curLevel
        val mode = if (targetAuto == true) 1 else 0
        return RestorableStateSnapshot(
            settingKey = "screen.brightness",
            actionTypeId = typeId,
            originalValueJson = "$curMode:$curLevel",
            appliedValueJson = "$mode:$targetLevel"
        )
    }

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        if (ctx.isDryRun) return ActionResult.Success(summary = "dry-run brightness")
        if (!Settings.System.canWrite(context)) {
            return ActionResult.Failure("PERMISSION_DENIED", "WRITE_SETTINGS permission required")
        }
        val auto = config["auto"]?.jsonPrimitive?.booleanOrNull
        val pct = config["percent"]?.jsonPrimitive?.intOrNull
        if (auto != null) {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                if (auto) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
        }
        if (pct != null) {
            val value = ((pct.coerceIn(0, 100) * 255) / 100).coerceIn(1, 255)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
        }
        return ActionResult.Success(summary = "Brightness updated")
    }

    override suspend fun restoreSnapshot(snapshot: RestorableStateSnapshot): ActionResult {
        if (!Settings.System.canWrite(context)) return ActionResult.Failure("PERMISSION_DENIED", "WRITE_SETTINGS required")
        val parts = snapshot.appliedValueJson.split(":")
        if (parts.size != 2) return ActionResult.Failure("BAD_SNAPSHOT", "Invalid brightness snapshot")
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, parts[0].toInt())
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, parts[1].toInt())
        return ActionResult.Success(summary = "Restored brightness")
    }

    companion object { const val TYPE_ID = "action.brightness" }
}

@Singleton
class BrightnessActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = BrightnessActionExecutor.TYPE_ID
    override val displayName = "Set Brightness"
    override val kind = BlockKind.ACTION
    override val category = "Device"
    override fun summarize(config: JsonObject) =
        if (config["auto"]?.jsonPrimitive?.booleanOrNull == true) "Auto brightness"
        else "Brightness ${config["percent"]?.jsonPrimitive?.intOrNull ?: "?"}%"
}

@Singleton
class DndActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    private fun filterForMode(mode: String, currentFilter: Int): Int = when (mode.lowercase()) {
        "priority" -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
        "alarms" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
        "none", "total_silence" -> NotificationManager.INTERRUPTION_FILTER_NONE
        "toggle" -> if (currentFilter == NotificationManager.INTERRUPTION_FILTER_ALL) {
            NotificationManager.INTERRUPTION_FILTER_PRIORITY
        } else {
            NotificationManager.INTERRUPTION_FILTER_ALL
        }
        else -> NotificationManager.INTERRUPTION_FILTER_ALL
    }

    override suspend fun captureRestorableSnapshot(config: JsonObject, ctx: ExecutionContext): RestorableStateSnapshot? {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return null
        if (!nm.isNotificationPolicyAccessGranted) return null
        val cur = nm.currentInterruptionFilter
        val target = filterForMode(config["mode"]?.jsonPrimitive?.contentOrNull ?: "off", cur)
        return RestorableStateSnapshot("system.dnd", typeId, cur.toString(), target.toString())
    }

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val nm = context.getSystemService(NotificationManager::class.java)
            ?: return ActionResult.Failure("NO_SERVICE", "NotificationManager unavailable")
        if (!nm.isNotificationPolicyAccessGranted) {
            return ActionResult.Failure("PERMISSION_DENIED", "Notification Policy (DND) access required")
        }
        val mode = config["mode"]?.jsonPrimitive?.contentOrNull ?: "off"
        val target = filterForMode(mode, nm.currentInterruptionFilter)
        if (!ctx.isDryRun) {
            nm.setInterruptionFilter(target)
        }
        return ActionResult.Success(VariableValue.IntVal(target.toLong()), "DND -> $mode")
    }

    override suspend fun restoreSnapshot(snapshot: RestorableStateSnapshot): ActionResult {
        val nm = context.getSystemService(NotificationManager::class.java)
            ?: return ActionResult.Failure("NO_SERVICE", "NotificationManager unavailable")
        if (!nm.isNotificationPolicyAccessGranted) return ActionResult.Failure("PERMISSION_DENIED", "DND access required")
        nm.setInterruptionFilter(snapshot.appliedValueJson.toInt())
        return ActionResult.Success(summary = "Restored DND")
    }

    companion object { const val TYPE_ID = "action.dnd" }
}

@Singleton
class DndActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = DndActionExecutor.TYPE_ID
    override val displayName = "Do Not Disturb"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override fun summarize(config: JsonObject) = when (config["mode"]?.jsonPrimitive?.contentOrNull?.lowercase()) {
        "toggle" -> "Toggle DND"
        "priority" -> "DND: Priority"
        "alarms" -> "DND: Alarms"
        "none", "total_silence" -> "DND: Total Silence"
        else -> "DND: Off"
    }
}

@Singleton
class RotationActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    private fun readCurrent(): Boolean =
        Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 1

    override suspend fun captureRestorableSnapshot(config: JsonObject, ctx: ExecutionContext): RestorableStateSnapshot? {
        if (!Settings.System.canWrite(context)) return null
        val cur = if (readCurrent()) 1 else 0
        val target = if (resolveToggleTarget(config, "autoRotate", true) { cur == 1 }) 1 else 0
        return RestorableStateSnapshot("screen.rotation", typeId, cur.toString(), target.toString())
    }

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val enable = resolveToggleTarget(config, "autoRotate", true) {
            runCatching { readCurrent() }.getOrDefault(true)
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Bool(enable), "dry-run rotate=$enable")
        if (!Settings.System.canWrite(context)) {
            return ActionResult.Failure("PERMISSION_DENIED", "WRITE_SETTINGS permission required")
        }
        Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (enable) 1 else 0)
        return ActionResult.Success(VariableValue.Bool(enable), "Auto-rotate -> $enable")
    }

    override suspend fun restoreSnapshot(snapshot: RestorableStateSnapshot): ActionResult {
        if (!Settings.System.canWrite(context)) return ActionResult.Failure("PERMISSION_DENIED", "WRITE_SETTINGS required")
        Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, snapshot.appliedValueJson.toInt())
        return ActionResult.Success(summary = "Restored auto-rotate")
    }

    companion object { const val TYPE_ID = "action.rotation" }
}

@Singleton
class RotationActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = RotationActionExecutor.TYPE_ID
    override val displayName = "Auto-Rotate"
    override val kind = BlockKind.ACTION
    override val category = "Quick Settings"
    override fun summarize(config: JsonObject) = summarizeToggle("Auto-Rotate", config, legacyBooleanKey = "autoRotate")
}

@Singleton
class FlashlightActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    @Volatile private var currentState = false

    private fun findTorchCameraId(): String? {
        val cm = context.getSystemService(CameraManager::class.java) ?: return null
        return cm.cameraIdList.firstOrNull { id ->
            val chars = cm.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
    }

    override suspend fun captureRestorableSnapshot(config: JsonObject, ctx: ExecutionContext): RestorableStateSnapshot {
        val target = when (config["state"]?.jsonPrimitive?.contentOrNull?.lowercase()) {
            "on", "true" -> true
            "off", "false" -> false
            else -> !currentState
        }
        return RestorableStateSnapshot("device.torch", typeId, currentState.toString(), target.toString())
    }

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val mode = config["state"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "toggle"
        val target = when (mode) {
            "on", "true" -> true
            "off", "false" -> false
            else -> !currentState
        }
        if (ctx.isDryRun) return ActionResult.Success(VariableValue.Bool(target), "dry-run torch=$target")
        val camId = findTorchCameraId() ?: return ActionResult.Failure("NO_TORCH", "No flashlight available")
        return try {
            context.getSystemService(CameraManager::class.java)?.setTorchMode(camId, target)
            currentState = target
            ActionResult.Success(VariableValue.Bool(target), "Flashlight -> $target")
        } catch (e: Exception) {
            ActionResult.Failure("TORCH_ERROR", e.message ?: "Flashlight failed")
        }
    }

    override suspend fun restoreSnapshot(snapshot: RestorableStateSnapshot): ActionResult {
        val camId = findTorchCameraId() ?: return ActionResult.Success(summary = "No torch")
        val target = snapshot.appliedValueJson.toBooleanStrictOrNull() ?: false
        runCatching {
            context.getSystemService(CameraManager::class.java)?.setTorchMode(camId, target)
            currentState = target
        }
        return ActionResult.Success(summary = "Restored flashlight -> $target")
    }

    companion object { const val TYPE_ID = "action.flashlight" }
}

@Singleton
class FlashlightActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = FlashlightActionExecutor.TYPE_ID
    override val displayName = "Flashlight / Torch"
    override val kind = BlockKind.ACTION
    override val category = "Device"
    override fun summarize(config: JsonObject) = "Torch: ${config["state"]?.jsonPrimitive?.contentOrNull ?: "toggle"}"
}

@Singleton
class TtsActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val text = ctx.interpolate(config["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
        if (text.text.isBlank()) return ActionResult.Success(summary = "Empty TTS text")
        if (ctx.isDryRun) return ActionResult.Success(summary = "dry-run TTS")

        val done = CompletableDeferred<Boolean>()
        var tts: TextToSpeech? = null
        try {
            tts = TextToSpeech(context) { status ->
                if (status != TextToSpeech.SUCCESS) {
                    done.complete(false)
                    return@TextToSpeech
                }
                val engine = tts ?: return@TextToSpeech
                engine.language = Locale.getDefault()
                val uttId = UUID.randomUUID().toString()
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) { done.complete(true) }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { done.complete(false) }
                })
                engine.speak(text.text, TextToSpeech.QUEUE_FLUSH, null, uttId)
            }
            val ok = withTimeoutOrNull(12_000L) { done.await() } ?: false
            return if (ok) ActionResult.Success(summary = "Spoke text", containsSecret = text.containsSecret)
            else ActionResult.Failure("TTS_FAILED", "TTS timed out or failed to initialize")
        } finally {
            tts?.shutdown()
        }
    }

    companion object { const val TYPE_ID = "action.tts" }
}

@Singleton
class TtsActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = TtsActionExecutor.TYPE_ID
    override val displayName = "Text to Speech"
    override val kind = BlockKind.ACTION
    override val category = "Media"
    override fun summarize(config: JsonObject) =
        config["text"]?.jsonPrimitive?.contentOrNull?.take(36) ?: "Speak text"
}

@Singleton
class MediaControlActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val cmd = config["command"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "play_pause"
        val keyCode = when (cmd) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        if (!ctx.isDryRun) {
            val am = context.getSystemService(AudioManager::class.java)
                ?: return ActionResult.Failure("NO_SERVICE", "AudioManager unavailable")
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        }
        return ActionResult.Success(summary = "Media -> $cmd")
    }

    companion object { const val TYPE_ID = "action.media_control" }
}

@Singleton
class MediaControlActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = MediaControlActionExecutor.TYPE_ID
    override val displayName = "Media Control"
    override val kind = BlockKind.ACTION
    override val category = "Media"
    override fun summarize(config: JsonObject) = "Media: ${config["command"]?.jsonPrimitive?.contentOrNull ?: "play_pause"}"
}
