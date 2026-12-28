package com.meatproxy.autoflow.engine.runtime

import com.meatproxy.autoflow.engine.expr.ExpressionEvaluator
import com.meatproxy.autoflow.engine.expr.TemplateInterpolator
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.ProfileRuntimeState
import com.meatproxy.autoflow.engine.model.RestorableStateSnapshot
import com.meatproxy.autoflow.engine.model.SettingClaim
import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.TriggerRole
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.ActionExecutor
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.EvaluationContext
import com.meatproxy.autoflow.engine.spi.ExecutionContext
import com.meatproxy.autoflow.engine.spi.InterpolatedResult
import com.meatproxy.autoflow.engine.spi.ProfileStateRepository
import com.meatproxy.autoflow.engine.spi.SystemClock
import com.meatproxy.autoflow.engine.spi.VariableReadView
import com.meatproxy.autoflow.engine.spi.VariableRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class ProfileTransition {
    UNCHANGED_INACTIVE,
    UNCHANGED_ACTIVE,
    ACTIVATED,
    DEACTIVATED
}

/**
 * Reconciles Tasker-style State Profiles with automatic Entry/Exit task execution
 * and deterministic priority-ordered State Restoration across overlapping profiles.
 */
class StateProfileReconciler(
    private val profileStateRepository: ProfileStateRepository,
    private val variableRepository: VariableRepository,
    private val actionExecutors: Map<String, ActionExecutor>,
    private val constraintEvaluator: ConstraintTreeEvaluator,
    private val interpreter: AstInterpreter,
    private val expressionEvaluator: ExpressionEvaluator,
    private val templateInterpolator: TemplateInterpolator,
    private val clock: Clock = SystemClock,
    private val systemFacts: SystemFactsProvider = DefaultSystemFactsProvider
) {
    private val profileMutexes = ConcurrentHashMap<String, Mutex>()

    suspend fun reconcile(
        rule: AutomationRule,
        stateEvaluator: suspend (triggerId: String) -> Boolean,
        triggerPayload: Map<String, VariableValue> = emptyMap()
    ): ProfileTransition {
        require(rule.kind == AutomationKind.PROFILE) { "Rule '${rule.id}' is not a PROFILE" }

        val mutex = profileMutexes.getOrPut(rule.id) { Mutex() }
        return mutex.withLock {
            val prevState = profileStateRepository.getProfileState(rule.id)
            val wasActive = prevState?.isActive == true

            // Evaluate all STATE triggers (AND semantics)
            val stateTriggers = rule.triggers.filter { it.role == TriggerRole.STATE }
            var allStatesTrue = true
            var mask = 0L
            for ((index, trig) in stateTriggers.withIndex()) {
                val matched = stateEvaluator(trig.id)
                if (matched && index < 64) {
                    mask = mask or (1L shl index)
                }
                if (!matched) {
                    allStatesTrue = false
                }
            }

            // Evaluate root constraint tree if present
            val constraintsMatch = if (allStatesTrue && rule.rootConstraint != null) {
                val varStore = ScopedVariableStore.load(
                    automationId = rule.id,
                    variableRepository = variableRepository,
                    triggerPayload = triggerPayload,
                    systemFacts = systemFacts,
                    clock = clock
                )
                val evalCtx = makeEvalContext(rule.id, "profile-eval", varStore, triggerPayload)
                constraintEvaluator.evaluate(rule.rootConstraint, evalCtx).matched
            } else {
                allStatesTrue
            }

            val shouldBeActive = allStatesTrue && constraintsMatch

            when {
                !wasActive && shouldBeActive -> {
                    val now = clock.nowEpochMs()
                    profileStateRepository.saveProfileState(
                        ProfileRuntimeState(
                            automationId = rule.id,
                            isActive = true,
                            activatedAtMs = now,
                            stateMask = mask
                        )
                    )
                    if (rule.restoreSettingsOnExit) {
                        captureEntrySnapshots(rule, triggerPayload, now)
                    }
                    interpreter.execute(
                        runId = UUID.randomUUID().toString(),
                        automationId = rule.id,
                        rootNode = rule.entryAst,
                        triggerPayload = triggerPayload
                    )
                    ProfileTransition.ACTIVATED
                }

                wasActive && !shouldBeActive -> {
                    profileStateRepository.saveProfileState(
                        ProfileRuntimeState(
                            automationId = rule.id,
                            isActive = false,
                            activatedAtMs = 0L,
                            stateMask = mask
                        )
                    )
                    rule.exitAst?.let { exitAst ->
                        interpreter.execute(
                            runId = UUID.randomUUID().toString(),
                            automationId = rule.id,
                            rootNode = exitAst,
                            triggerPayload = triggerPayload
                        )
                    }
                    if (rule.restoreSettingsOnExit) {
                        restoreClaimsWithPriority(rule.id)
                    }
                    ProfileTransition.DEACTIVATED
                }

                wasActive -> ProfileTransition.UNCHANGED_ACTIVE
                else -> ProfileTransition.UNCHANGED_INACTIVE
            }
        }
    }

    private suspend fun captureEntrySnapshots(
        rule: AutomationRule,
        triggerPayload: Map<String, VariableValue>,
        nowMs: Long
    ) {
        val leaves = ArrayList<ActionNode.InvokeAction>()
        collectActionLeaves(rule.entryAst, leaves)
        if (leaves.isEmpty()) return

        val varStore = ScopedVariableStore.load(
            automationId = rule.id,
            variableRepository = variableRepository,
            triggerPayload = triggerPayload,
            systemFacts = systemFacts,
            clock = clock
        )

        for (leaf in leaves) {
            val executor = actionExecutors[leaf.typeId] ?: continue
            val execCtx = object : ExecutionContext {
                override val automationId: String = rule.id
                override val runId: String = "snapshot-${rule.id}"
                override val currentNodeId: String = leaf.id
                override val isDryRun: Boolean = false
                override val variables: VariableReadView = varStore
                override val triggerPayload: Map<String, VariableValue> = triggerPayload
                override fun interpolate(template: String): InterpolatedResult =
                    templateInterpolator.interpolate(template, varStore)
                override fun evalExpression(expression: String): TrackedValue =
                    expressionEvaluator.evaluate(expression, varStore)
            }
            val snap = executor.captureRestorableSnapshot(leaf.config, execCtx) ?: continue
            // If an earlier claim already exists for this settingKey, preserve the earliest original value
            val existingClaims = profileStateRepository.getClaimsForSetting(snap.settingKey)
            val trueOriginal = existingClaims.minByOrNull { it.acquiredAtMs }?.originalValueJson
                ?: snap.originalValueJson

            profileStateRepository.pushSettingClaim(
                SettingClaim(
                    settingKey = snap.settingKey,
                    actionTypeId = snap.actionTypeId,
                    automationId = rule.id,
                    priority = rule.priority,
                    originalValueJson = trueOriginal,
                    appliedValueJson = snap.appliedValueJson,
                    acquiredAtMs = nowMs
                )
            )
        }
    }

    /**
     * Priority-ordered restoration:
     * - If another active claim has equal or higher priority than the exiting claim -> leave OS value alone.
     * - If remaining active claims all have strictly lower priority -> re-apply the highest-priority remaining claim's target value.
     * - If NO other active claim owns `settingKey` -> restore the earliest captured `originalValueJson`.
     */
    private suspend fun restoreClaimsWithPriority(exitingAutomationId: String) {
        val ownedClaims = profileStateRepository.getClaimsForAutomation(exitingAutomationId)
        for (exitingClaim in ownedClaims) {
            val allClaimsBefore = profileStateRepository.getClaimsForSetting(exitingClaim.settingKey)
            val earliestOriginal = allClaimsBefore.minByOrNull { it.acquiredAtMs }?.originalValueJson
                ?: exitingClaim.originalValueJson

            profileStateRepository.deleteClaim(exitingClaim.claimId)

            val remaining = profileStateRepository.getClaimsForSetting(exitingClaim.settingKey)
            val executor = actionExecutors[exitingClaim.actionTypeId] ?: continue

            if (remaining.isEmpty()) {
                executor.restoreSnapshot(
                    RestorableStateSnapshot(
                        settingKey = exitingClaim.settingKey,
                        actionTypeId = exitingClaim.actionTypeId,
                        originalValueJson = earliestOriginal,
                        appliedValueJson = earliestOriginal
                    )
                )
            } else {
                val winner = remaining.maxWith(
                    compareBy<SettingClaim> { it.priority }.thenBy { it.acquiredAtMs }
                )
                if (winner.priority < exitingClaim.priority) {
                    // Exiting profile had strictly higher priority; step OS value back down to winner's target
                    executor.restoreSnapshot(
                        RestorableStateSnapshot(
                            settingKey = exitingClaim.settingKey,
                            actionTypeId = winner.actionTypeId,
                            originalValueJson = earliestOriginal,
                            appliedValueJson = winner.appliedValueJson
                        )
                    )
                }
                // Otherwise winner has equal or higher priority: leave its value untouched!
            }
        }
    }

    private fun collectActionLeaves(node: ActionNode, out: MutableList<ActionNode.InvokeAction>) {
        when (node) {
            is ActionNode.InvokeAction -> out.add(node)
            is ActionNode.Sequence -> node.nodes.forEach { collectActionLeaves(it, out) }
            is ActionNode.IfBranch -> {
                node.branches.forEach { collectActionLeaves(it.body, out) }
                node.elseBranch?.let { collectActionLeaves(it, out) }
            }
            is ActionNode.ForEachLoop -> collectActionLeaves(node.body, out)
            is ActionNode.WhileLoop -> collectActionLeaves(node.body, out)
            is ActionNode.TryCatch -> {
                collectActionLeaves(node.tryBody, out)
                collectActionLeaves(node.catchBody, out)
            }
            else -> Unit
        }
    }

    private fun makeEvalContext(
        automationId: String,
        runId: String,
        store: ScopedVariableStore,
        triggerPayload: Map<String, VariableValue>
    ): EvaluationContext = object : EvaluationContext {
        override val automationId: String = automationId
        override val runId: String = runId
        override val variables: VariableReadView = store
        override val triggerPayload: Map<String, VariableValue> = triggerPayload
        override fun interpolate(template: String): InterpolatedResult =
            templateInterpolator.interpolate(template, store)
        override fun evalExpression(expression: String): TrackedValue =
            expressionEvaluator.evaluate(expression, store)
    }
}
