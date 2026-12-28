package com.meatproxy.autoflow.engine.runtime

import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.CatalogRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class CatalogRegistryImpl(
    descriptors: Set<BlockDescriptor>
) : CatalogRegistry {
    private val byId = descriptors.associateBy { it.typeId }
    private val all = descriptors.sortedWith(compareBy({ it.kind.ordinal }, { it.category }, { it.displayName }))

    override fun allDescriptors(): List<BlockDescriptor> = all
    override fun findDescriptor(typeId: String): BlockDescriptor? = byId[typeId]
    override fun descriptorsByKind(kind: BlockKind): List<BlockDescriptor> = all.filter { it.kind == kind }
}

data class CompiledRule(
    val rule: AutomationRule,
    val compiledConstraint: CompiledConstraint?
)

data class CompiledRuleSnapshot(
    val byId: Map<String, CompiledRule> = emptyMap(),
    val byTriggerTypeId: Map<String, List<CompiledRule>> = emptyMap(),
    val allEnabled: List<CompiledRule> = emptyList()
)

/**
 * Immutable in-memory snapshot indexed by triggerTypeId for O(1) hot-path dispatch
 * with zero SQLite reads when OS events arrive.
 */
class CompiledRuleRegistry(
    private val constraintEvaluator: ConstraintTreeEvaluator
) {
    private val _snapshot = MutableStateFlow(CompiledRuleSnapshot())
    val snapshot: StateFlow<CompiledRuleSnapshot> = _snapshot.asStateFlow()

    fun rebuild(enabledRules: List<AutomationRule>): CompiledRuleSnapshot {
        val compiledList = enabledRules.filter { it.enabled }.map { rule ->
            CompiledRule(
                rule = rule,
                compiledConstraint = rule.rootConstraint?.let(constraintEvaluator::compile)
            )
        }
        val byId = compiledList.associateBy { it.rule.id }
        val byTrigger = HashMap<String, MutableList<CompiledRule>>()
        for (compiled in compiledList) {
            val seenTypes = HashSet<String>()
            for (trigger in compiled.rule.triggers) {
                if (seenTypes.add(trigger.typeId)) {
                    byTrigger.getOrPut(trigger.typeId) { ArrayList() }.add(compiled)
                }
            }
        }
        val built = CompiledRuleSnapshot(
            byId = byId,
            byTriggerTypeId = byTrigger.mapValues { (_, v) -> v.sortedByDescending { it.rule.priority } },
            allEnabled = compiledList
        )
        _snapshot.value = built
        return built
    }

    fun rulesForTrigger(triggerTypeId: String): List<CompiledRule> =
        _snapshot.value.byTriggerTypeId[triggerTypeId].orEmpty()

    fun findRule(automationId: String): CompiledRule? =
        _snapshot.value.byId[automationId]
}
