package com.meatproxy.autoflow.engine.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
enum class AutomationKind {
    MACRO,
    PROFILE,
    SUBROUTINE
}

@Serializable
enum class ConcurrencyPolicy {
    QUEUE,
    CANCEL_PREVIOUS,
    DROP_IF_RUNNING,
    PARALLEL
}

@Serializable
enum class TriggerRole {
    EVENT,
    STATE
}

@Serializable
enum class VariableScope {
    LOCAL,
    PROFILE,
    GLOBAL
}

@Serializable
enum class ArrayOp {
    PUSH,
    POP,
    SET_AT,
    REMOVE_AT,
    SORT,
    REVERSE,
    SPLIT,
    JOIN,
    CLEAR
}

@Serializable
data class TriggerSpec(
    val id: String,
    val typeId: String,
    val role: TriggerRole = TriggerRole.EVENT,
    val capabilityKey: String = typeId,
    val config: JsonObject = JsonObject(emptyMap())
)

@Serializable
data class ParameterSpec(
    val name: String,
    val defaultExpr: String? = null,
    val required: Boolean = false
)

@Serializable
data class AutomationRule(
    val id: String,
    val name: String,
    val description: String = "",
    val kind: AutomationKind = AutomationKind.MACRO,
    val enabled: Boolean = true,
    val category: String = "General",
    val priority: Int = 0,
    val concurrencyPolicy: ConcurrencyPolicy = ConcurrencyPolicy.QUEUE,
    val debounceMs: Long = 0L,
    val cooldownMs: Long = 0L,
    val restoreSettingsOnExit: Boolean = true,
    val triggers: List<TriggerSpec> = emptyList(),
    val parameters: List<ParameterSpec> = emptyList(),
    val rootConstraint: ConstraintNode? = null,
    val entryAst: ActionNode,
    val exitAst: ActionNode? = null,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

@Serializable
data class TriggerSignal(
    val triggerTypeId: String,
    val triggerId: String? = null,
    val automationIdHint: String? = null,
    val timestampMs: Long,
    val payload: Map<String, VariableValue> = emptyMap(),
    val isStateActive: Boolean? = null
)

@Serializable
data class ActiveTriggerBinding(
    val automationId: String,
    val triggerId: String,
    val triggerTypeId: String,
    val role: TriggerRole,
    val config: JsonObject
)
