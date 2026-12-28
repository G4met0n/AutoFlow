package com.meatproxy.autoflow.triggers.plugin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.meatproxy.autoflow.data.plugin.PluginBundleCodec
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.TriggerLifecycleRequirement
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.plugin.TaskerPluginContract
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import com.meatproxy.autoflow.triggers.device.TriggerSignalBus
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory registry of active Locale / Tasker condition & event plugin bindings.
 * Updated strictly by [TaskerConditionTriggerAdapter] and [TaskerEventTriggerAdapter]
 * when enabled rules change.
 */
object TaskerPluginBindingRegistry {
    private val bindingsByType = ConcurrentHashMap<String, List<ActiveTriggerBinding>>()

    @Volatile
    var testSignalSink: ((TriggerSignal) -> Unit)? = null

    fun setBindings(triggerTypeId: String, bindings: List<ActiveTriggerBinding>) {
        if (bindings.isEmpty()) bindingsByType.remove(triggerTypeId)
        else bindingsByType[triggerTypeId] = bindings
    }

    fun matchingBindings(activityClassName: String?): List<ActiveTriggerBinding> {
        val all = bindingsByType.values.flatten()
        if (activityClassName.isNullOrBlank()) return all
        return all.filter { b ->
            val configured = b.config["activityClassName"]?.jsonPrimitive?.contentOrNull
            configured == activityClassName
        }
    }

    fun clearAll() {
        bindingsByType.clear()
        testSignalSink = null
    }
}

internal object TaskerConditionQueryHelper {
    @Suppress("DEPRECATION")
    suspend fun queryPlugin(
        context: Context,
        binding: ActiveTriggerBinding,
        passThroughData: Bundle?,
        timeoutMs: Long = 3_000L
    ): Pair<Int, Map<String, VariableValue>> {
        val pkg = binding.config["packageName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (pkg.isBlank()) return TaskerPluginContract.RESULT_CONDITION_UNKNOWN to emptyMap()
        val activityClass = binding.config["activityClassName"]?.jsonPrimitive?.contentOrNull
        val storedBundle = runCatching {
            PluginBundleCodec.decode(binding.config["bundleBase64"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }.getOrDefault(Bundle())

        val queryIntent = Intent(TaskerPluginContract.ACTION_QUERY_CONDITION).apply {
            setPackage(pkg)
            if (!activityClass.isNullOrBlank()) {
                putExtra(TaskerPluginContract.EXTRA_STRING_ACTIVITY_CLASS_NAME, activityClass)
            }
            putExtra(TaskerPluginContract.EXTRA_BUNDLE, storedBundle)
            if (passThroughData != null) {
                putExtra(TaskerPluginContract.EXTRA_EVENT_PASS_THROUGH_DATA, passThroughData)
            }
        }

        val deferred = CompletableDeferred<Pair<Int, Map<String, VariableValue>>>()
        val resultReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                val extras = getResultExtras(false)
                val varsBundle = extras?.getBundle(TaskerPluginContract.EXTRA_VARS_BUNDLE)
                    ?: i?.getBundleExtra(TaskerPluginContract.EXTRA_VARS_BUNDLE)
                val vars = PluginBundleCodec.extractVariablesFromBundle(varsBundle)
                deferred.complete(resultCode to vars)
            }
        }

        context.sendOrderedBroadcast(
            queryIntent,
            null,
            resultReceiver,
            null,
            TaskerPluginContract.RESULT_CONDITION_UNKNOWN,
            null,
            Bundle()
        )
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
            ?: (TaskerPluginContract.RESULT_CONDITION_UNKNOWN to emptyMap())
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface TaskerPluginTriggerEntryPoint {
    fun signalBus(): TriggerSignalBus
    fun clock(): Clock
    fun dynamicTriggerManager(): com.meatproxy.autoflow.triggers.DynamicTriggerManager
}

/**
 * Manifest-toggled receiver (`android:enabled="false"` by default!) that handles
 * `com.twofortyfouram.locale.intent.action.REQUEST_QUERY` ONLY when at least one
 * enabled rule references `trigger.tasker_condition` or `trigger.tasker_event`.
 */
class TaskerPluginQueryReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TaskerPluginContract.ACTION_REQUEST_QUERY) return
        val activityClass = intent.getStringExtra(TaskerPluginContract.EXTRA_STRING_ACTIVITY_CLASS_NAME)
        val passThroughData = intent.getBundleExtra(TaskerPluginContract.EXTRA_EVENT_PASS_THROUGH_DATA)
        val initialMatches = TaskerPluginBindingRegistry.matchingBindings(activityClass)
        if (initialMatches.isEmpty() && TaskerPluginBindingRegistry.testSignalSink != null) return

        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                withTimeoutOrNull(QUERY_BATCH_TIMEOUT_MS) {
                    val matches = initialMatches.ifEmpty {
                        if (TaskerPluginBindingRegistry.testSignalSink == null) {
                            runCatching {
                                EntryPointAccessors.fromApplication(
                                    context.applicationContext,
                                    TaskerPluginTriggerEntryPoint::class.java
                                ).dynamicTriggerManager().reconcileNow()
                            }
                        }
                        TaskerPluginBindingRegistry.matchingBindings(activityClass)
                    }
                    if (matches.isEmpty()) return@withTimeoutOrNull

                    val nowMs = resolveClockMs(context)
                    for (binding in matches) {
                        val (code, vars) = TaskerConditionQueryHelper.queryPlugin(
                            context = context,
                            binding = binding,
                            passThroughData = passThroughData,
                            timeoutMs = 3_000L
                        )
                        val signal = buildSignal(binding, code, vars, nowMs) ?: continue
                        emitSignal(context, signal)
                    }
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }

    private fun buildSignal(
        binding: ActiveTriggerBinding,
        resultCode: Int,
        vars: Map<String, VariableValue>,
        nowMs: Long
    ): TriggerSignal? {
        val isEvent = binding.triggerTypeId == TaskerEventTriggerAdapter.TYPE_ID
        return when (resultCode) {
            TaskerPluginContract.RESULT_CONDITION_SATISFIED -> TriggerSignal(
                triggerTypeId = binding.triggerTypeId,
                triggerId = binding.triggerId,
                automationIdHint = binding.automationId,
                timestampMs = nowMs,
                payload = vars,
                isStateActive = if (isEvent) null else true
            )
            TaskerPluginContract.RESULT_CONDITION_UNSATISFIED -> if (isEvent) {
                null
            } else {
                TriggerSignal(
                    triggerTypeId = binding.triggerTypeId,
                    triggerId = binding.triggerId,
                    automationIdHint = binding.automationId,
                    timestampMs = nowMs,
                    payload = vars,
                    isStateActive = false
                )
            }
            else -> null
        }
    }

    private fun resolveClockMs(context: Context): Long =
        runCatching {
            EntryPointAccessors.fromApplication(
                context.applicationContext,
                TaskerPluginTriggerEntryPoint::class.java
            ).clock().nowEpochMs()
        }.getOrDefault(System.currentTimeMillis())

    private suspend fun emitSignal(context: Context, signal: TriggerSignal) {
        val sink = TaskerPluginBindingRegistry.testSignalSink
        if (sink != null) {
            sink(signal)
            return
        }
        runCatching {
            EntryPointAccessors.fromApplication(
                context.applicationContext,
                TaskerPluginTriggerEntryPoint::class.java
            ).signalBus().emit(signal)
        }
    }

    companion object {
        private const val QUERY_BATCH_TIMEOUT_MS = 7_000L
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}

@Singleton
class TaskerConditionTriggerAdapter @Inject constructor(
    @ApplicationContext private val context: Context
) : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.MANIFEST_RECEIVER

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        TaskerPluginBindingRegistry.setBindings(TYPE_ID, bindings)
        awaitClose {
            TaskerPluginBindingRegistry.setBindings(TYPE_ID, emptyList())
        }
    }

    override suspend fun queryCurrentState(binding: ActiveTriggerBinding): Boolean {
        val (code, _) = TaskerConditionQueryHelper.queryPlugin(context, binding, passThroughData = null)
        return code == TaskerPluginContract.RESULT_CONDITION_SATISFIED
    }

    companion object {
        const val TYPE_ID = "trigger.tasker_condition"
    }
}

@Singleton
class TaskerConditionTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = TaskerConditionTriggerAdapter.TYPE_ID
    override val displayName = "Locale / Tasker Condition"
    override val kind = BlockKind.TRIGGER_STATE
    override val category = "Plugins"
    override val lifecycleRequirement = TriggerLifecycleRequirement.MANIFEST_RECEIVER
    override val manifestComponentName: String = TaskerPluginQueryReceiver::class.java.name
    override fun summarize(config: kotlinx.serialization.json.JsonObject): String =
        config["blurb"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            ?: config["packageName"]?.jsonPrimitive?.contentOrNull
            ?: "Plugin condition"
}

@Singleton
class TaskerEventTriggerAdapter @Inject constructor() : TriggerAdapter {
    override val typeId: String = TYPE_ID
    override val lifecycleRequirement = TriggerLifecycleRequirement.MANIFEST_RECEIVER

    override fun observe(bindings: List<ActiveTriggerBinding>): Flow<TriggerSignal> = callbackFlow {
        TaskerPluginBindingRegistry.setBindings(TYPE_ID, bindings)
        awaitClose {
            TaskerPluginBindingRegistry.setBindings(TYPE_ID, emptyList())
        }
    }

    companion object {
        const val TYPE_ID = "trigger.tasker_event"
    }
}

@Singleton
class TaskerEventTriggerDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId = TaskerEventTriggerAdapter.TYPE_ID
    override val displayName = "Locale / Tasker Event"
    override val kind = BlockKind.TRIGGER_EVENT
    override val category = "Plugins"
    override val lifecycleRequirement = TriggerLifecycleRequirement.MANIFEST_RECEIVER
    override val manifestComponentName: String = TaskerPluginQueryReceiver::class.java.name
    override fun summarize(config: kotlinx.serialization.json.JsonObject): String =
        config["blurb"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            ?: config["packageName"]?.jsonPrimitive?.contentOrNull
            ?: "Plugin event"
}
