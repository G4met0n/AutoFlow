package com.meatproxy.autoflow.actions

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.meatproxy.autoflow.data.plugin.PluginBundleCodec
import com.meatproxy.autoflow.engine.model.ActionResult
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.plugin.TaskerPluginContract
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class TaskerPluginCallbackResult(
    val resultCode: Int,
    val vars: Map<String, VariableValue>,
    val errMsg: String?
)

object PendingPluginResultRegistry {
    private val pending = ConcurrentHashMap<String, CompletableDeferred<TaskerPluginCallbackResult>>()

    fun register(requestId: String): CompletableDeferred<TaskerPluginCallbackResult> =
        CompletableDeferred<TaskerPluginCallbackResult>().also { pending[requestId] = it }

    fun complete(requestId: String, result: TaskerPluginCallbackResult): Boolean =
        pending.remove(requestId)?.complete(result) ?: false

    fun remove(requestId: String) {
        pending.remove(requestId)
    }
}

/**
 * Receives asynchronous completion callbacks from Locale / Tasker plugins that
 * responded with [TaskerPluginContract.RESULT_CODE_PENDING].
 */
class TaskerPluginResultReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, resultCode)
        val varsBundle = intent.getBundleExtra(TaskerPluginContract.EXTRA_VARS_BUNDLE)
            ?: getResultExtras(false)?.getBundle(TaskerPluginContract.EXTRA_VARS_BUNDLE)
        val vars = PluginBundleCodec.extractVariablesFromBundle(varsBundle)
        val errMsg = vars[TaskerPluginContract.EXTRA_VAR_ERROR_MESSAGE]?.asDisplayString()
            ?: intent.getStringExtra(TaskerPluginContract.EXTRA_VAR_ERROR_MESSAGE)
        PendingPluginResultRegistry.complete(
            requestId,
            TaskerPluginCallbackResult(resultCode = resultCode, vars = vars, errMsg = errMsg)
        )
    }

    companion object {
        const val ACTION_PLUGIN_COMPLETE = "com.meatproxy.autoflow.ACTION_TASKER_PLUGIN_COMPLETE"
        const val EXTRA_REQUEST_ID = "com.meatproxy.autoflow.extra.PLUGIN_REQUEST_ID"
        const val EXTRA_RESULT_CODE = "net.dinglisch.android.tasker.extras.RESULT_CODE"
    }
}

/**
 * Fires third-party Locale / Tasker setting plugins via explicit `ACTION_FIRE_SETTING`
 * ordered broadcasts with `VARIABLE_REPLACE_KEYS` translation, secret taint propagation,
 * synchronous and async (`RESULT_CODE_PENDING`) completion handling, and returned
 * `EXTRA_VARS_BUNDLE` ingestion into AutoFlow output variables.
 */
@Singleton
class TaskerSettingActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context
) : ActionExecutor {
    override val typeId: String = TYPE_ID

    @Suppress("DEPRECATION")
    override suspend fun execute(config: JsonObject, ctx: ExecutionContext): ActionResult {
        val packageName = config["packageName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val activityClass = config["activityClassName"]?.jsonPrimitive?.contentOrNull?.trim()
        val bundleBase64 = config["bundleBase64"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val blurb = config["blurb"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val timeoutMs = (config["timeoutMs"]?.jsonPrimitive?.longOrNull ?: DEFAULT_TIMEOUT_MS)
            .coerceIn(1_000L, 60_000L)

        if (packageName.isBlank()) {
            return ActionResult.Failure("BAD_CONFIG", "Missing 'packageName' for Tasker/Locale plugin")
        }

        val rawBundle = try {
            PluginBundleCodec.decode(bundleBase64)
        } catch (e: IllegalArgumentException) {
            return ActionResult.Failure("BUNDLE_TOO_LARGE", e.message ?: "Plugin bundle exceeds size limit")
        }

        val (resolvedBundle, hasSecret) = PluginBundleCodec.replaceTaskerVariables(
            bundle = rawBundle,
            postProcess = { text ->
                val interp = ctx.interpolate(text)
                interp.text to interp.containsSecret
            }
        ) { varName ->
            val tv = ctx.evalExpression(varName)
            if (tv.value is VariableValue.Null) {
                null to false
            } else {
                tv.value.asDisplayString() to tv.isSecret
            }
        }

        if (ctx.isDryRun) {
            return ActionResult.Success(
                output = VariableValue.Obj(emptyMap()),
                summary = "dry-run plugin $packageName${if (blurb.isNotBlank()) " ($blurb)" else ""}",
                containsSecret = hasSecret
            )
        }

        val requestId = UUID.randomUUID().toString()
        val asyncDeferred = PendingPluginResultRegistry.register(requestId)
        val initialDeferred = CompletableDeferred<TaskerPluginCallbackResult>()

        val callbackIntent = Intent(TaskerPluginResultReceiver.ACTION_PLUGIN_COMPLETE).apply {
            setClass(context, TaskerPluginResultReceiver::class.java)
            putExtra(TaskerPluginResultReceiver.EXTRA_REQUEST_ID, requestId)
        }

        val fireIntent = Intent(TaskerPluginContract.ACTION_FIRE_SETTING).apply {
            setPackage(packageName)
            if (!activityClass.isNullOrBlank()) {
                putExtra(TaskerPluginContract.EXTRA_STRING_ACTIVITY_CLASS_NAME, activityClass)
            }
            putExtra(TaskerPluginContract.EXTRA_BUNDLE, resolvedBundle)
            putExtra(TaskerPluginContract.EXTRA_REQUEST_TIMEOUT, timeoutMs.toInt())
            putExtra(TaskerPluginContract.EXTRA_RESULT_CALLBACK, callbackIntent.toUri(Intent.URI_INTENT_SCHEME))
            putExtra(TaskerPluginContract.EXTRA_PASS_THROUGH_MESSAGE_ID, requestId)
        }

        val startMs = System.currentTimeMillis()
        try {
            val resultReceiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) {
                    val extras = getResultExtras(true)
                    val varsBundle = extras?.getBundle(TaskerPluginContract.EXTRA_VARS_BUNDLE)
                    val vars = PluginBundleCodec.extractVariablesFromBundle(varsBundle)
                    val errMsg = vars[TaskerPluginContract.EXTRA_VAR_ERROR_MESSAGE]?.asDisplayString()
                        ?: extras?.getString(TaskerPluginContract.EXTRA_VAR_ERROR_MESSAGE)
                    initialDeferred.complete(
                        TaskerPluginCallbackResult(
                            resultCode = resultCode,
                            vars = vars,
                            errMsg = errMsg
                        )
                    )
                }
            }

            context.sendOrderedBroadcast(
                fireIntent,
                null,
                resultReceiver,
                null,
                Activity.RESULT_OK,
                null,
                Bundle()
            )

            val initial = withTimeoutOrNull(timeoutMs) { initialDeferred.await() }
                ?: return ActionResult.Failure("PLUGIN_TIMEOUT", "Plugin $packageName timed out after ${timeoutMs}ms")

            val finalResult = if (initial.resultCode == TaskerPluginContract.RESULT_CODE_PENDING) {
                val remainingMs = (timeoutMs - (System.currentTimeMillis() - startMs)).coerceAtLeast(1_000L)
                withTimeoutOrNull(remainingMs) { asyncDeferred.await() }
                    ?: return ActionResult.Failure("PLUGIN_TIMEOUT", "Async plugin $packageName timed out after ${timeoutMs}ms")
            } else {
                initial
            }

            return mapCallbackResult(packageName, blurb, finalResult, hasSecret)
        } finally {
            PendingPluginResultRegistry.remove(requestId)
        }
    }

    private fun mapCallbackResult(
        packageName: String,
        blurb: String,
        result: TaskerPluginCallbackResult,
        containsSecret: Boolean
    ): ActionResult {
        val code = result.resultCode
        return when {
            code == TaskerPluginContract.RESULT_CODE_OK || code == Activity.RESULT_CANCELED -> {
                val label = blurb.ifBlank { packageName }
                ActionResult.Success(
                    output = VariableValue.Obj(result.vars),
                    summary = "Plugin OK: $label (${result.vars.size} vars)",
                    containsSecret = containsSecret
                )
            }
            code >= TaskerPluginContract.RESULT_CODE_FAILED -> {
                val errCode = result.vars[TaskerPluginContract.EXTRA_VAR_ERROR_CODE]?.asDisplayString()
                    ?: code.toString()
                val errMsg = result.errMsg?.ifBlank { null } ?: "Plugin returned error code $code"
                ActionResult.Failure("PLUGIN_FAILED_$errCode", errMsg)
            }
            else -> ActionResult.Success(
                output = VariableValue.Obj(result.vars),
                summary = "Plugin completed (code=$code)",
                containsSecret = containsSecret
            )
        }
    }

    companion object {
        const val TYPE_ID = "action.tasker_plugin"
        const val DEFAULT_TIMEOUT_MS = 15_000L
    }
}

@Singleton
class TaskerSettingActionDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = TaskerSettingActionExecutor.TYPE_ID
    override val displayName = "Locale / Tasker Plugin Action"
    override val kind = BlockKind.ACTION
    override val category = "Plugins"
    override fun summarize(config: JsonObject): String {
        val blurb = config["blurb"]?.jsonPrimitive?.contentOrNull
        val pkg = config["packageName"]?.jsonPrimitive?.contentOrNull
        return blurb?.takeIf(String::isNotBlank) ?: pkg ?: "Tasker plugin"
    }
}
