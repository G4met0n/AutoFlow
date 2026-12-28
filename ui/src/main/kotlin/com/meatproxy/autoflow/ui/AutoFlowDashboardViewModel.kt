package com.meatproxy.autoflow.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meatproxy.autoflow.engine.codec.AutomationExportEnvelope
import com.meatproxy.autoflow.engine.codec.AutomationJsonCodec
import com.meatproxy.autoflow.engine.codec.RiskReport
import com.meatproxy.autoflow.engine.codec.TemplateRiskAnalyzer
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.ActiveResourcePlan
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.ConditionalBranch
import com.meatproxy.autoflow.engine.model.ConstraintNode
import com.meatproxy.autoflow.engine.model.ExecutionRunRecord
import com.meatproxy.autoflow.engine.model.ExecutionStepRecord
import com.meatproxy.autoflow.engine.model.TriggerRole
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.model.VariableEntry
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.runtime.DebugCommand
import com.meatproxy.autoflow.engine.runtime.DebugSnapshot
import com.meatproxy.autoflow.engine.runtime.EventMacroOrchestrator
import com.meatproxy.autoflow.engine.runtime.InteractiveDebugController
import com.meatproxy.autoflow.engine.runtime.ScopedVariableStore
import com.meatproxy.autoflow.engine.spi.AccessibilityControllerPort
import com.meatproxy.autoflow.engine.spi.AutomationRepository
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.CatalogRegistry
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.ExecutionJournal
import com.meatproxy.autoflow.engine.spi.InstalledAppCatalogPort
import com.meatproxy.autoflow.engine.spi.InstalledAppInfo
import com.meatproxy.autoflow.engine.spi.NotificationListenerControllerPort
import com.meatproxy.autoflow.engine.spi.PrivilegeResult
import com.meatproxy.autoflow.engine.spi.PrivilegedCommand
import com.meatproxy.autoflow.engine.spi.ResourcePlanSource
import com.meatproxy.autoflow.engine.spi.TaskerPluginCatalogPort
import com.meatproxy.autoflow.engine.spi.TaskerPluginInfo
import com.meatproxy.autoflow.engine.spi.TaskerPluginKind
import com.meatproxy.autoflow.engine.spi.TelemetryReadRepository
import com.meatproxy.autoflow.engine.spi.TelemetryRollupRecord
import com.meatproxy.autoflow.engine.spi.UiMode
import com.meatproxy.autoflow.engine.spi.UiPreferencesPort
import com.meatproxy.autoflow.engine.spi.VariableInspectorPort
import com.meatproxy.autoflow.engine.spi.VariableRepository
import com.meatproxy.autoflow.privilege.PrivilegeRouter
import com.meatproxy.autoflow.privilege.ProviderDiagnostic
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import javax.inject.Inject

data class DashboardUiState(
    val uiMode: UiMode = UiMode.GUIDED,
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val resourcePlan: ActiveResourcePlan = ActiveResourcePlan(),
    val rules: List<AutomationRule> = emptyList(),
    val recentRuns: List<ExecutionRunRecord> = emptyList(),
    val selectedRunSteps: List<ExecutionStepRecord> = emptyList(),
    val variables: List<VariableEntry> = emptyList(),
    val rollups: List<TelemetryRollupRecord> = emptyList(),
    val descriptors: List<BlockDescriptor> = emptyList(),
    val privilegeDiagnostics: List<ProviderDiagnostic> = emptyList(),
    val installedPlugins: List<TaskerPluginInfo> = emptyList(),
    val accessibilityConnected: Boolean = false,
    val notificationListenerConnected: Boolean = false,
    val debugSnapshot: DebugSnapshot? = null,
    val breakpoints: Set<String> = emptySet(),
    val exportedJson: String? = null,
    val pendingImportReport: RiskReport? = null,
    val bootstrapStatus: String? = null
)

@HiltViewModel
class AutoFlowDashboardViewModel @Inject constructor(
    private val automationRepository: AutomationRepository,
    private val variableRepository: VariableRepository,
    private val variableInspector: VariableInspectorPort,
    private val executionJournal: ExecutionJournal,
    private val telemetryReadRepository: TelemetryReadRepository,
    private val orchestrator: EventMacroOrchestrator,
    private val resourcePlanSource: ResourcePlanSource,
    private val catalogRegistry: CatalogRegistry,
    private val privilegeRouter: PrivilegeRouter,
    private val pluginCatalog: TaskerPluginCatalogPort,
    private val uiPreferences: UiPreferencesPort,
    private val appCatalog: InstalledAppCatalogPort,
    private val accessibilityController: AccessibilityControllerPort,
    private val notificationListenerController: NotificationListenerControllerPort,
    private val debugController: InteractiveDebugController,
    private val jsonCodec: AutomationJsonCodec,
    private val riskAnalyzer: TemplateRiskAnalyzer,
    private val json: Json,
    private val clock: Clock
) : ViewModel() {

    private val privilegeDiagnostics = MutableStateFlow<List<ProviderDiagnostic>>(emptyList())
    private val installedPlugins = MutableStateFlow<List<TaskerPluginInfo>>(emptyList())
    private val installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val selectedRunSteps = MutableStateFlow<List<ExecutionStepRecord>>(emptyList())
    private val breakpoints = MutableStateFlow<Set<String>>(emptySet())
    private val exportedJson = MutableStateFlow<String?>(null)
    private val pendingImportEnvelope = MutableStateFlow<AutomationExportEnvelope?>(null)
    private val pendingImportReport = MutableStateFlow<RiskReport?>(null)
    private val bootstrapStatus = MutableStateFlow<String?>(null)
    private var stepsJob: Job? = null

    private val coreFlow = combine(
        resourcePlanSource.currentPlan,
        automationRepository.observeAllRules(),
        executionJournal.observeRecentRuns(limit = 40),
        selectedRunSteps,
        variableInspector.observeAllVariables()
    ) { plan, rules, runs, steps, vars ->
        CoreBundle(plan, rules, runs, steps, vars)
    }

    private val statusFlow = combine(
        telemetryReadRepository.observeRollups(),
        privilegeDiagnostics,
        accessibilityController.isServiceConnected,
        notificationListenerController.isConnected,
        debugController.state
    ) { rollups, diag, acc, nls, dbg ->
        StatusBundle(rollups, diag, acc, nls, dbg)
    }

    private val miscFlow = combine(
        breakpoints,
        exportedJson,
        pendingImportReport,
        bootstrapStatus,
        installedPlugins
    ) { bp, exp, rep, boot, plugins ->
        MiscBundle(bp, exp, rep, boot, plugins)
    }

    private val uiPrefFlow = combine(uiPreferences.uiMode, installedApps) { mode, apps ->
        mode to apps
    }

    val uiState: StateFlow<DashboardUiState> = combine(coreFlow, statusFlow, miscFlow, uiPrefFlow) { core, st, misc, (mode, apps) ->
        DashboardUiState(
            uiMode = mode,
            installedApps = apps,
            resourcePlan = core.plan,
            rules = core.rules,
            recentRuns = core.runs,
            selectedRunSteps = core.steps,
            variables = core.vars,
            rollups = st.rollups,
            descriptors = catalogRegistry.allDescriptors(),
            privilegeDiagnostics = st.diag,
            installedPlugins = misc.plugins,
            accessibilityConnected = st.acc,
            notificationListenerConnected = st.nls,
            debugSnapshot = st.dbg,
            breakpoints = misc.bp,
            exportedJson = misc.exp,
            pendingImportReport = misc.rep,
            bootstrapStatus = misc.boot
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DashboardUiState(uiMode = uiPreferences.uiMode.value, descriptors = catalogRegistry.allDescriptors())
    )

    init {
        refreshPrivileges()
        refreshInstalledPlugins()
        refreshInstalledApps()
    }

    fun setUiMode(mode: UiMode) {
        uiPreferences.setUiMode(mode)
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            installedApps.value = appCatalog.listLaunchableApps(includeSystem = true)
        }
    }

    fun refreshPrivileges() {
        viewModelScope.launch {
            privilegeDiagnostics.value = privilegeRouter.diagnosticSnapshot()
        }
    }

    fun refreshInstalledPlugins() {
        viewModelScope.launch {
            installedPlugins.value = withContext(Dispatchers.IO) {
                TaskerPluginKind.entries.flatMap { pluginCatalog.discoverPlugins(it) }
            }
        }
    }

    fun saveRule(rule: AutomationRule) {
        viewModelScope.launch { automationRepository.upsertRule(rule) }
    }

    fun deleteRule(ruleId: String) {
        viewModelScope.launch { automationRepository.deleteRule(ruleId) }
    }

    fun toggleRule(ruleId: String, enabled: Boolean) {
        viewModelScope.launch { automationRepository.setEnabled(ruleId, enabled) }
    }

    fun runRule(rule: AutomationRule) {
        viewModelScope.launch {
            orchestrator.runRuleManually(
                rule = rule,
                triggerPayload = mapOf("source" to VariableValue.Str("ui"), "battery" to VariableValue.IntVal(82))
            )
        }
    }

    fun selectRun(runId: String) {
        stepsJob?.cancel()
        stepsJob = viewModelScope.launch {
            executionJournal.observeStepsForRun(runId).collect { selectedRunSteps.value = it }
        }
    }

    fun saveVariable(scope: VariableScope, name: String, rawValue: String, isSecret: Boolean) {
        viewModelScope.launch {
            val ownerId = if (scope == VariableScope.GLOBAL) ScopedVariableStore.GLOBAL_OWNER_ID else ""
            variableRepository.putVariable(
                VariableEntry(scope, ownerId, name, VariableValue.Str(rawValue), isSecret, clock.nowEpochMs())
            )
        }
    }

    fun deleteVariable(scope: VariableScope, ownerId: String, name: String) {
        viewModelScope.launch { variableRepository.deleteVariable(scope, ownerId, name) }
    }

    fun toggleBreakpoint(nodeId: String, enabled: Boolean) {
        viewModelScope.launch {
            debugController.setBreakpoint(nodeId, enabled)
            breakpoints.value = if (enabled) breakpoints.value + nodeId else breakpoints.value - nodeId
        }
    }

    fun startDebug(rule: AutomationRule, mockPayloadJson: String) {
        viewModelScope.launch {
            val payloadObj = runCatching { json.decodeFromString<JsonObject>(mockPayloadJson) }.getOrNull()
            val payloadMap = payloadObj?.mapValues { (_, v) -> VariableValue.fromJsonElement(v) }.orEmpty()
            debugController.startPaused()
            orchestrator.runRuleManually(rule, triggerPayload = payloadMap, debugHook = debugController, isDryRun = true)
        }
    }

    fun sendDebugCommand(command: DebugCommand) {
        viewModelScope.launch { debugController.sendCommand(command) }
    }

    fun exportAllJson() {
        viewModelScope.launch {
            val rules = uiState.value.rules
            val vars = variableRepository.getAllForScope(VariableScope.GLOBAL, ScopedVariableStore.GLOBAL_OWNER_ID)
            exportedJson.value = jsonCodec.exportToJson(rules, vars, clock.nowEpochMs())
        }
    }

    fun analyzeAndStageImport(rawJson: String): RiskReport? {
        return runCatching {
            val env = jsonCodec.importFromJson(rawJson)
            val report = riskAnalyzer.analyze(env.automations)
            pendingImportEnvelope.value = env
            pendingImportReport.value = report
            report
        }.getOrNull()
    }

    fun confirmImport() {
        val env = pendingImportEnvelope.value ?: return
        viewModelScope.launch {
            env.automations.forEach { automationRepository.upsertRule(it.copy(enabled = false)) }
            pendingImportEnvelope.value = null
            pendingImportReport.value = null
        }
    }

    fun clearImport() {
        pendingImportEnvelope.value = null
        pendingImportReport.value = null
    }

    fun bootstrapSecureSettings() {
        viewModelScope.launch {
            val res = privilegeRouter.execute(
                PrivilegedCommand.GrantSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
            )
            bootstrapStatus.value = when (res) {
                is PrivilegeResult.Success -> "Granted via ${res.providerTier}"
                is PrivilegeResult.Failure -> "Unavailable (${res.code})"
            }
            refreshPrivileges()
        }
    }

    fun createAndRunSampleMacro() {
        viewModelScope.launch {
            val now = clock.nowEpochMs()
            val sample = AutomationRule(
                id = "sample-${UUID.randomUUID().toString().take(8)}",
                name = "Battery & Loop Check",
                description = "Demonstrates SetVariable, IfBranch, ForEachLoop, and canonical {{ expr }} interpolation.",
                kind = AutomationKind.MACRO,
                enabled = true,
                category = "Starter",
                triggers = listOf(TriggerSpec("t1", "trigger.manual", TriggerRole.EVENT)),
                entryAst = ActionNode.Sequence(
                    "seq_root",
                    listOf(
                        ActionNode.SetVariable("sv_items", VariableScope.LOCAL, "items", "['alpha', 'beta', 'gamma']"),
                        ActionNode.SetVariable("sv_count", VariableScope.LOCAL, "total", "0"),
                        ActionNode.ForEachLoop(
                            "loop_items", "items", "item", "idx",
                            ActionNode.Sequence(
                                "seq_loop",
                                listOf(
                                    ActionNode.SetVariable("sv_inc", VariableScope.LOCAL, "total", "total + 1"),
                                    ActionNode.InvokeAction("log_item", "action.log", buildJsonObject { put("message", "Item #{{ idx }} = {{ upper(item) }}") })
                                )
                            )
                        ),
                        ActionNode.IfBranch(
                            "if_battery",
                            listOf(
                                ConditionalBranch(
                                    ConstraintNode.Leaf("c_bat", "constraint.expression", buildJsonObject { put("expression", "trigger.battery >= 50") }),
                                    ActionNode.InvokeAction("log_ok", "action.log", buildJsonObject { put("message", "Processed {{ total }} items at {{ trigger.battery }}% battery") })
                                )
                            )
                        )
                    )
                ),
                createdAtMs = now,
                updatedAtMs = now
            )
            automationRepository.upsertRule(sample)
            orchestrator.runRuleManually(sample, triggerPayload = mapOf("battery" to VariableValue.IntVal(82)))
        }
    }

    private data class CoreBundle(
        val plan: ActiveResourcePlan,
        val rules: List<AutomationRule>,
        val runs: List<ExecutionRunRecord>,
        val steps: List<ExecutionStepRecord>,
        val vars: List<VariableEntry>
    )

    private data class StatusBundle(
        val rollups: List<TelemetryRollupRecord>,
        val diag: List<ProviderDiagnostic>,
        val acc: Boolean,
        val nls: Boolean,
        val dbg: DebugSnapshot?
    )

    private data class MiscBundle(
        val bp: Set<String>,
        val exp: String?,
        val rep: RiskReport?,
        val boot: String?,
        val plugins: List<TaskerPluginInfo>
    )
}
