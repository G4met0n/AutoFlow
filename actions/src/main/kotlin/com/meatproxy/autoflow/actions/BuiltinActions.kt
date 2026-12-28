package com.meatproxy.autoflow.actions

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.SystemCapability
import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LogActionExecutor @Inject constructor() : ActionExecutor {
    override val typeId: String = TYPE_ID

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val rawMsg = config["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val interpolated = ctx.interpolate(rawMsg)
        val safeText = if (interpolated.containsSecret) TrackedValue.REDACTED else interpolated.text
        if (!ctx.isDryRun) {
            Log.i("AutoFlowMacro", "[${ctx.automationId}] $safeText")
        }
        return ActionResult.Success(
            output = VariableValue.Str(interpolated.text),
            summary = safeText,
            containsSecret = interpolated.containsSecret
        )
    }

    companion object {
        const val TYPE_ID = "action.log"
    }
}

@Singleton
class LogActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = LogActionExecutor.TYPE_ID
    override val displayName: String = "Log Message"
    override val kind: BlockKind = BlockKind.ACTION
    override val category: String = "Debug"

    override fun summarize(config: JsonObject): String =
        config["message"]?.jsonPrimitive?.contentOrNull?.take(48) ?: "Log message"
}

@Singleton
class ShowNotificationActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID
    private val nextId = AtomicInteger(40_000)

    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val titleRaw = config["title"]?.jsonPrimitive?.contentOrNull ?: "AutoFlow"
        val bodyRaw = config["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val title = ctx.interpolate(titleRaw)
        val body = ctx.interpolate(bodyRaw)
        val hasSecret = title.containsSecret || body.containsSecret

        if (ctx.isDryRun) {
            return ActionResult.Success(
                output = VariableValue.Bool(true),
                summary = if (hasSecret) TrackedValue.REDACTED else "dry-run notify: ${title.text}",
                containsSecret = hasSecret
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return ActionResult.Failure("PERMISSION_DENIED", "POST_NOTIFICATIONS permission not granted")
        }

        ensureChannel()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(if (title.containsSecret) TrackedValue.REDACTED else title.text)
            .setContentText(if (body.containsSecret) TrackedValue.REDACTED else body.text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(nextId.incrementAndGet(), notification)
        return ActionResult.Success(
            output = VariableValue.Bool(true),
            summary = if (hasSecret) TrackedValue.REDACTED else "Notified: ${title.text}",
            containsSecret = hasSecret
        )
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Macro Notifications", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }

    companion object {
        const val TYPE_ID = "action.notify"
        const val CHANNEL_ID = "autoflow_macro_notifications"
    }
}

@Singleton
class ShowNotificationActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = ShowNotificationActionExecutor.TYPE_ID
    override val displayName: String = "Show Notification"
    override val kind: BlockKind = BlockKind.ACTION
    override val category: String = "Notifications"
    override val requiredCapabilities: Set<SystemCapability> = setOf(SystemCapability.NOTIFICATIONS_POST)

    override fun summarize(config: JsonObject): String =
        config["title"]?.jsonPrimitive?.contentOrNull ?: "Show notification"
}
