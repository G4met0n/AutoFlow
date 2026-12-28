package com.meatproxy.autoflow.actions

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.PrivilegedCapability
import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import com.meatproxy.autoflow.privilege.PrivilegeRouter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FileActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val op = config["operation"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "read"
        val pathRaw = ctx.interpolate(config["path"]?.jsonPrimitive?.contentOrNull.orEmpty()).text
        if (pathRaw.isBlank()) return ActionResult.Failure("BAD_CONFIG", "Missing 'path'")

        if (ctx.isDryRun) return ActionResult.Success(summary = "dry-run file $op $pathRaw")

        return try {
            if (pathRaw.startsWith("content://")) {
                val uri = Uri.parse(pathRaw)
                when (op) {
                    "read" -> {
                        val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: return ActionResult.Failure("FILE_ERROR", "Cannot open $uri")
                        ActionResult.Success(VariableValue.Str(content), "Read ${content.length} chars")
                    }
                    "write" -> {
                        val data = ctx.interpolate(config["content"]?.jsonPrimitive?.contentOrNull.orEmpty())
                        context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { it.write(data.text) }
                            ?: return ActionResult.Failure("FILE_ERROR", "Cannot write $uri")
                        ActionResult.Success(VariableValue.Bool(true), "Wrote SAF file", data.containsSecret)
                    }
                    else -> ActionResult.Failure("UNSUPPORTED", "SAF supports read/write only; use app-scoped path for $op")
                }
            } else {
                // Scope bare relative paths safely inside app external files dir
                val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
                val file = if (pathRaw.startsWith("/")) File(pathRaw) else File(baseDir, pathRaw)
                when (op) {
                    "read" -> {
                        if (!file.exists()) return ActionResult.Failure("NOT_FOUND", "File not found: ${file.name}")
                        val content = file.readText()
                        ActionResult.Success(VariableValue.Str(content), "Read ${content.length} chars")
                    }
                    "write" -> {
                        file.parentFile?.mkdirs()
                        val data = ctx.interpolate(config["content"]?.jsonPrimitive?.contentOrNull.orEmpty())
                        file.writeText(data.text)
                        ActionResult.Success(VariableValue.Bool(true), "Wrote ${file.name}", data.containsSecret)
                    }
                    "append" -> {
                        file.parentFile?.mkdirs()
                        val data = ctx.interpolate(config["content"]?.jsonPrimitive?.contentOrNull.orEmpty())
                        file.appendText(data.text)
                        ActionResult.Success(VariableValue.Bool(true), "Appended ${file.name}", data.containsSecret)
                    }
                    "copy" -> {
                        val destRaw = ctx.interpolate(config["destination"]?.jsonPrimitive?.contentOrNull.orEmpty()).text
                        val dest = if (destRaw.startsWith("/")) File(destRaw) else File(baseDir, destRaw)
                        dest.parentFile?.mkdirs()
                        file.copyTo(dest, overwrite = true)
                        ActionResult.Success(VariableValue.Bool(true), "Copied to ${dest.name}")
                    }
                    "delete" -> {
                        val deleted = file.delete()
                        ActionResult.Success(VariableValue.Bool(deleted), "Deleted=${deleted}")
                    }
                    else -> ActionResult.Failure("BAD_CONFIG", "Unknown file op '$op'")
                }
            }
        } catch (e: Exception) {
            ActionResult.Failure("FILE_ERROR", e.message ?: "File operation failed")
        }
    }

    companion object { const val TYPE_ID = "action.file" }
}

@Singleton
class FileActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = FileActionExecutor.TYPE_ID
    override val displayName = "File Operation"
    override val kind = BlockKind.ACTION
    override val category = "Files"
    override fun summarize(config: JsonObject) =
        "${config["operation"]?.jsonPrimitive?.contentOrNull ?: "read"}: ${config["path"]?.jsonPrimitive?.contentOrNull ?: "?"}"
}

@Singleton
class ClipboardActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val op = config["operation"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "write"
        val cm = context.getSystemService(ClipboardManager::class.java)
            ?: return ActionResult.Failure("NO_SERVICE", "ClipboardManager unavailable")
        return when (op) {
            "read" -> {
                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                ActionResult.Success(VariableValue.Str(clip), "Read clipboard (${clip.length} chars)")
            }
            else -> {
                val text = ctx.interpolate(config["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
                if (!ctx.isDryRun) {
                    cm.setPrimaryClip(ClipData.newPlainText("AutoFlow", text.text))
                }
                ActionResult.Success(
                    VariableValue.Str(text.text),
                    if (text.containsSecret) TrackedValue.REDACTED else "Copied to clipboard",
                    text.containsSecret
                )
            }
        }
    }

    companion object { const val TYPE_ID = "action.clipboard" }
}

@Singleton
class ClipboardActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = ClipboardActionExecutor.TYPE_ID
    override val displayName = "Clipboard Read/Write"
    override val kind = BlockKind.ACTION
    override val category = "System"
    override fun summarize(config: JsonObject) = "Clipboard: ${config["operation"]?.jsonPrimitive?.contentOrNull ?: "write"}"
}

@Singleton
class SendIntentActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val action = ctx.interpolate(config["action"]?.jsonPrimitive?.contentOrNull.orEmpty()).text
        if (action.isBlank()) return ActionResult.Failure("BAD_CONFIG", "Missing 'action'")
        val target = config["target"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "broadcast"
        val pkg = config["packageName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val dataUri = config["data"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?.let { Uri.parse(ctx.interpolate(it).text) }

        val intent = Intent(action).apply {
            if (pkg != null) setPackage(pkg)
            if (dataUri != null) data = dataUri
            config["extras"]?.jsonObject?.forEach { (key, value) ->
                val v = ctx.interpolate(value.jsonPrimitive.content)
                putExtra(key, v.text)
            }
        }

        if (ctx.isDryRun) return ActionResult.Success(summary = "dry-run intent $action")
        return try {
            when (target) {
                "activity" -> {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }
                "service" -> context.startService(intent)
                else -> context.sendBroadcast(intent)
            }
            ActionResult.Success(summary = "Sent $target $action")
        } catch (e: Exception) {
            ActionResult.Failure("INTENT_ERROR", e.message ?: "Failed to send intent")
        }
    }

    companion object { const val TYPE_ID = "action.send_intent" }
}

@Singleton
class SendIntentActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = SendIntentActionExecutor.TYPE_ID
    override val displayName = "Send Intent"
    override val kind = BlockKind.ACTION
    override val category = "System"
    override fun summarize(config: JsonObject) = config["action"]?.jsonPrimitive?.contentOrNull ?: "Send intent"
}

@Singleton
class LaunchAppActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val privilegeRouter: PrivilegeRouter
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val pkg = ctx.interpolate(config["packageName"]?.jsonPrimitive?.contentOrNull.orEmpty()).text.trim()
        if (pkg.isBlank()) return ActionResult.Failure("BAD_CONFIG", "Missing 'packageName'")
        val mode = config["mode"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "launch"
        val label = config["appLabel"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: pkg
        if (ctx.isDryRun) return ActionResult.Success(summary = "dry-run $mode $label")

        if (mode == "app_info") {
            return runCatching {
                val infoIntent = Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$pkg")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(infoIntent)
                ActionResult.Success(summary = "Opened App Info for $label")
            }.getOrElse {
                ActionResult.Failure("APP_INFO_FAILED", it.message ?: "Unable to open App Info for '$pkg'")
            }
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

        if (launchIntent != null) {
            val directOk = runCatching {
                context.startActivity(launchIntent)
                true
            }.getOrDefault(false)
            if (directOk) return ActionResult.Success(summary = "Launched $label")
        }

        // Fallback via Privilege Bridge (Shizuku/Root/ADB monkey/am start) to bypass BAL blocks
        val privRes = privilegeRouter.execute(
            PrivilegedCommand.ExecuteArgv(listOf("monkey", "-p", pkg, "-c", "android.intent.category.LAUNCHER", "1"))
        )
        if (privRes is PrivilegeResult.Success) {
            return ActionResult.Success(summary = "Launched $label via ${privRes.providerTier}")
        }

        // Graceful fallback: high-priority actionable notification (BAL-safe!)
        if (launchIntent != null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED)
        ) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(
                NotificationChannel("autoflow_bal_launch", "App Launch Prompts", NotificationManager.IMPORTANCE_HIGH)
            )
            val pi = PendingIntent.getActivity(
                context, pkg.hashCode(), launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(context, "autoflow_bal_launch")
                .setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentTitle("Tap to open $label")
                .setContentText("Background activity launch was restricted by Android.")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            NotificationManagerCompat.from(context).notify(pkg.hashCode(), notif)
            return ActionResult.Success(summary = "Posted BAL fallback notification for $label")
        }
        return ActionResult.Failure("APP_NOT_FOUND", "Unable to launch '$pkg'")
    }

    companion object { const val TYPE_ID = "action.launch_app" }
}

@Singleton
class LaunchAppActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = LaunchAppActionExecutor.TYPE_ID
    override val displayName = "Launch App"
    override val kind = BlockKind.ACTION
    override val category = "Apps"
    override val requiredPrivileges: Set<PrivilegedCapability> = emptySet()
    override fun summarize(config: JsonObject): String {
        val label = config["appLabel"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            ?: config["packageName"]?.jsonPrimitive?.contentOrNull
            ?: "?"
        return if (config["mode"]?.jsonPrimitive?.contentOrNull?.lowercase() == "app_info") {
            "App Info: $label"
        } else {
            "Open $label"
        }
    }
}
