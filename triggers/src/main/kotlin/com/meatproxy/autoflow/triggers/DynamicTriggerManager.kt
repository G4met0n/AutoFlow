package com.meatproxy.autoflow.triggers

import android.content.Context
import android.content.Intent
import android.util.Log
import com.meatproxy.autoflow.engine.model.ActiveResourcePlan
import com.meatproxy.autoflow.engine.model.ActiveTriggerBinding
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.FgsTypeFlag
import com.meatproxy.autoflow.engine.model.TriggerSignal
import com.meatproxy.autoflow.engine.runtime.CompiledRuleRegistry
import com.meatproxy.autoflow.engine.runtime.EventMacroOrchestrator
import com.meatproxy.autoflow.engine.runtime.ResourceGraphPlanner
import com.meatproxy.autoflow.engine.runtime.StateProfileReconciler
import com.meatproxy.autoflow.engine.spi.AccessibilityControllerPort
import com.meatproxy.autoflow.engine.spi.AutomationRepository
import com.meatproxy.autoflow.engine.spi.CatalogRegistry
import com.meatproxy.autoflow.engine.spi.NotificationListenerControllerPort
import com.meatproxy.autoflow.engine.spi.ResourcePlanSource
import com.meatproxy.autoflow.engine.spi.TriggerAdapter
import com.meatproxy.autoflow.triggers.device.TriggerSignalBus
import com.meatproxy.autoflow.triggers.service.AdaptiveAutomationService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Observes enabled automations from Room, compiles [CompiledRuleRegistry], computes the
 * exact minimal [ActiveResourcePlan] via [ResourceGraphPlanner], and reconciles:
 * - manifest BroadcastReceiver component states
 * - AccessibilityService event/package mask (eventTypes = 0 when idle!)
 * - NotificationListenerService bind/unbind (API 30+)
 * - active [TriggerAdapter] coroutine subscriptions & shared [TriggerSignalBus]
 * - [StateProfileReconciler] for active state profiles
 * - [AdaptiveAutomationService] lifecycle (starts ONLY when active rules require FGS!)
 */
@Singleton
class DynamicTriggerManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val automationRepository: AutomationRepository,
    private val catalogRegistry: CatalogRegistry,
    private val ruleRegistry: CompiledRuleRegistry,
    private val resourcePlanner: ResourceGraphPlanner,
    private val orchestrator: EventMacroOrchestrator,
    private val profileReconciler: StateProfileReconciler,
    private val componentToggler: ManifestComponentToggler,
    private val accessibilityController: AccessibilityControllerPort,
    private val notificationListenerController: NotificationListenerControllerPort,
    private val signalBus: TriggerSignalBus,
    private val triggerAdapters: Map<String, @JvmSuppressWildcards TriggerAdapter>
) : ResourcePlanSource {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val reconcileMutex = Mutex()
    private val activeAdapterJobs = ConcurrentHashMap<String, Job>()
    private val managedManifestComponents: Set<String> by lazy {
        catalogRegistry.allDescriptors().mapNotNull { it.manifestComponentName }.toSet()
    }
    private var previousManifestComponents: Set<String> = emptySet()
    private var started = false

    private val _currentPlan = MutableStateFlow(ActiveResourcePlan())
    override val currentPlan: StateFlow<ActiveResourcePlan> = _currentPlan.asStateFlow()

    fun start() {
        if (started) return
        started = true
        scope.launch {
            signalBus.signals.collect { signal ->
                handleSignal(signal)
            }
        }
        scope.launch {
            automationRepository.observeEnabledRules().collectLatest { enabledRules ->
                applyRules(enabledRules)
            }
        }
    }

    suspend fun reconcileNow() {
        val enabledRules = automationRepository.getEnabledRules()
        applyRules(enabledRules)
    }

    private suspend fun handleSignal(signal: TriggerSignal) {
        orchestrator.dispatchSignal(signal, scope)

        // Also reconcile any enabled State Profiles referencing this triggerTypeId
        val matchingProfiles = ruleRegistry.rulesForTrigger(signal.triggerTypeId)
            .map { it.rule }
            .filter { it.kind == AutomationKind.PROFILE }
        for (profile in matchingProfiles) {
            profileReconciler.reconcile(
                rule = profile,
                stateEvaluator = { triggerId ->
                    val trig = profile.triggers.firstOrNull { it.id == triggerId } ?: return@reconcile false
                    if (trig.typeId == signal.triggerTypeId && signal.isStateActive != null) {
                        return@reconcile signal.isStateActive!!
                    }
                    val adapter = triggerAdapters[trig.typeId] ?: return@reconcile false
                    adapter.queryCurrentState(
                        ActiveTriggerBinding(profile.id, trig.id, trig.typeId, trig.role, trig.config)
                    )
                },
                triggerPayload = signal.payload
            )
        }
    }

    private suspend fun applyRules(enabledRules: List<AutomationRule>) {
        reconcileMutex.withLock {
            ruleRegistry.rebuild(enabledRules)
            val plan = resourcePlanner.plan(enabledRules)
            _currentPlan.value = plan

            // 1. Toggle ALL managed manifest components idempotently across restarts/upgrades
            val allManaged = managedManifestComponents + previousManifestComponents
            for (cls in allManaged - plan.enabledManifestComponents) {
                componentToggler.setEnabled(cls, false)
            }
            for (cls in plan.enabledManifestComponents) {
                componentToggler.setEnabled(cls, true)
            }
            previousManifestComponents = plan.enabledManifestComponents

            // 2. Narrow AccessibilityService mask & bind/unbind NotificationListenerService
            accessibilityController.applyMaskPlan(plan.accessibilityPlan)
            notificationListenerController.applyEnabled(plan.needsNotificationListener)

            // 3. Reconcile active TriggerAdapter flows
            val bindingsByType = HashMap<String, MutableList<ActiveTriggerBinding>>()
            for (rule in enabledRules) {
                for (trig in rule.triggers) {
                    bindingsByType.getOrPut(trig.typeId) { ArrayList() }.add(
                        ActiveTriggerBinding(rule.id, trig.id, trig.typeId, trig.role, trig.config)
                    )
                }
            }

            val obsolete = activeAdapterJobs.keys - bindingsByType.keys
            for (typeId in obsolete) {
                activeAdapterJobs.remove(typeId)?.cancel()
            }

            for ((typeId, bindings) in bindingsByType) {
                val adapter = triggerAdapters[typeId] ?: continue
                activeAdapterJobs.remove(typeId)?.cancel()
                activeAdapterJobs[typeId] = scope.launch {
                    adapter.observe(bindings).collect { signal ->
                        handleSignal(signal)
                    }
                }
            }

            // 4. Adaptive Foreground Service
            reconcileForegroundService(plan)
        }
    }

    private fun reconcileForegroundService(plan: ActiveResourcePlan) {
        val intent = Intent(context, AdaptiveAutomationService::class.java)
        if (!plan.requiresForegroundService) {
            runCatching { context.stopService(intent) }
            return
        }

        val reasonsSummary = plan.fgsReasons.joinToString(", ") { "${it.automationName}: ${it.reason}" }
        intent.putExtra(AdaptiveAutomationService.EXTRA_REASONS_SUMMARY, reasonsSummary)
        intent.putExtra(AdaptiveAutomationService.EXTRA_REASON_COUNT, plan.fgsReasons.size)
        intent.putExtra(
            AdaptiveAutomationService.EXTRA_INCLUDE_CONNECTED_DEVICE,
            FgsTypeFlag.CONNECTED_DEVICE in plan.fgsTypeFlags
        )

        runCatching {
            context.startForegroundService(intent)
        }.onFailure { err ->
            Log.w(TAG, "Unable to start AdaptiveAutomationService: ${err.message}")
        }
    }

    companion object {
        private const val TAG = "DynamicTriggerMgr"
    }
}
