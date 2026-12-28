package com.meatproxy.autoflow.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.ActiveResourcePlan
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.ConditionalBranch
import com.meatproxy.autoflow.engine.model.ConstraintNode
import com.meatproxy.autoflow.engine.model.ExecutionRunRecord
import com.meatproxy.autoflow.engine.model.TriggerRole
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.runtime.EventMacroOrchestrator
import com.meatproxy.autoflow.engine.spi.AutomationRepository
import com.meatproxy.autoflow.engine.spi.CatalogRegistry
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.ExecutionJournal
import com.meatproxy.autoflow.engine.spi.ResourcePlanSource
import com.meatproxy.autoflow.privilege.PrivilegeRouter
import com.meatproxy.autoflow.privilege.ProviderDiagnostic
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import javax.inject.Inject

data class DashboardUiState(
    val resourcePlan: ActiveResourcePlan = ActiveResourcePlan(),
    val rules: List<AutomationRule> = emptyList(),
    val recentRuns: List<ExecutionRunRecord> = emptyList(),
    val registeredBlockCount: Int = 0,
    val privilegeDiagnostics: List<ProviderDiagnostic> = emptyList()
)

@HiltViewModel
class AutoFlowDashboardViewModel @Inject constructor(
    private val automationRepository: AutomationRepository,
    private val executionJournal: ExecutionJournal,
    private val orchestrator: EventMacroOrchestrator,
    private val resourcePlanSource: ResourcePlanSource,
    private val catalogRegistry: CatalogRegistry,
    private val privilegeRouter: PrivilegeRouter,
    private val clock: Clock
) : ViewModel() {

    private val privilegeDiagnostics = MutableStateFlow<List<ProviderDiagnostic>>(emptyList())

    val uiState: StateFlow<DashboardUiState> = combine(
        resourcePlanSource.currentPlan,
        automationRepository.observeAllRules(),
        executionJournal.observeRecentRuns(limit = 20),
        privilegeDiagnostics
    ) { plan, rules, runs, diagnostics ->
        DashboardUiState(
            resourcePlan = plan,
            rules = rules,
            recentRuns = runs,
            registeredBlockCount = catalogRegistry.allDescriptors().size,
            privilegeDiagnostics = diagnostics
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DashboardUiState(registeredBlockCount = catalogRegistry.allDescriptors().size)
    )

    init {
        viewModelScope.launch {
            privilegeDiagnostics.value = privilegeRouter.diagnosticSnapshot()
        }
    }

    fun toggleRule(ruleId: String, enabled: Boolean) {
        viewModelScope.launch {
            automationRepository.setEnabled(ruleId, enabled)
        }
    }

    fun runRule(rule: AutomationRule) {
        viewModelScope.launch {
            orchestrator.runRuleManually(
                rule = rule,
                triggerPayload = mapOf(
                    "source" to VariableValue.Str("dashboard"),
                    "battery" to VariableValue.IntVal(82)
                )
            )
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
                triggers = listOf(
                    TriggerSpec(
                        id = "t1",
                        typeId = "trigger.manual",
                        role = TriggerRole.EVENT
                    )
                ),
                entryAst = ActionNode.Sequence(
                    id = "seq_root",
                    nodes = listOf(
                        ActionNode.SetVariable(
                            id = "sv_items",
                            scope = VariableScope.LOCAL,
                            name = "items",
                            expression = "['alpha', 'beta', 'gamma']"
                        ),
                        ActionNode.SetVariable(
                            id = "sv_count",
                            scope = VariableScope.LOCAL,
                            name = "total",
                            expression = "0"
                        ),
                        ActionNode.ForEachLoop(
                            id = "loop_items",
                            collectionExpr = "items",
                            itemVar = "item",
                            indexVar = "idx",
                            body = ActionNode.Sequence(
                                id = "seq_loop",
                                nodes = listOf(
                                    ActionNode.SetVariable(
                                        id = "sv_inc",
                                        scope = VariableScope.LOCAL,
                                        name = "total",
                                        expression = "total + 1"
                                    ),
                                    ActionNode.InvokeAction(
                                        id = "log_item",
                                        typeId = "action.log",
                                        config = buildJsonObject {
                                            put("message", "Item #{{ idx }} = {{ upper(item) }}")
                                        }
                                    )
                                )
                            )
                        ),
                        ActionNode.IfBranch(
                            id = "if_battery",
                            branches = listOf(
                                ConditionalBranch(
                                    condition = ConstraintNode.Leaf(
                                        id = "c_bat",
                                        typeId = "constraint.expression",
                                        config = buildJsonObject {
                                            put("expression", "trigger.battery >= 50")
                                        }
                                    ),
                                    body = ActionNode.InvokeAction(
                                        id = "log_ok",
                                        typeId = "action.log",
                                        config = buildJsonObject {
                                            put("message", "Processed {{ total }} items at {{ trigger.battery }}% battery")
                                        }
                                    )
                                )
                            ),
                            elseBranch = ActionNode.InvokeAction(
                                id = "log_low",
                                typeId = "action.log",
                                config = buildJsonObject {
                                    put("message", "Battery low: {{ trigger.battery }}%")
                                }
                            )
                        )
                    )
                ),
                createdAtMs = now,
                updatedAtMs = now
            )
            automationRepository.upsertRule(sample)
            orchestrator.runRuleManually(
                rule = sample,
                triggerPayload = mapOf("battery" to VariableValue.IntVal(82))
            )
        }
    }
}
