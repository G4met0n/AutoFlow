package com.meatproxy.autoflow.engine.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Nested boolean constraint tree evaluated lazily with short-circuiting and cost ordering.
 */
@Serializable
sealed interface ConstraintNode {

    @Serializable
    @SerialName("all")
    data class AllOf(val children: List<ConstraintNode>) : ConstraintNode

    @Serializable
    @SerialName("any")
    data class AnyOf(val children: List<ConstraintNode>) : ConstraintNode

    @Serializable
    @SerialName("not")
    data class Not(val child: ConstraintNode) : ConstraintNode

    @Serializable
    @SerialName("leaf")
    data class Leaf(
        val id: String,
        val typeId: String,
        val config: JsonObject = JsonObject(emptyMap())
    ) : ConstraintNode
}

@Serializable
data class ConditionalBranch(
    val condition: ConstraintNode,
    val body: ActionNode
)

/**
 * Serializable control-flow and action AST interpreted iteratively on the heap
 * by [com.meatproxy.autoflow.engine.runtime.AstInterpreter].
 */
@Serializable
sealed interface ActionNode {
    val id: String

    @Serializable
    @SerialName("seq")
    data class Sequence(
        override val id: String,
        val nodes: List<ActionNode>
    ) : ActionNode

    @Serializable
    @SerialName("action")
    data class InvokeAction(
        override val id: String,
        val typeId: String,
        val config: JsonObject = JsonObject(emptyMap()),
        val outputVar: String? = null,
        val continueOnError: Boolean = false,
        val timeoutMs: Long = 15_000L,
        val retryCount: Int = 0
    ) : ActionNode

    @Serializable
    @SerialName("if")
    data class IfBranch(
        override val id: String,
        val branches: List<ConditionalBranch>,
        val elseBranch: ActionNode? = null
    ) : ActionNode

    @Serializable
    @SerialName("for_each")
    data class ForEachLoop(
        override val id: String,
        val collectionExpr: String,
        val itemVar: String,
        val indexVar: String? = null,
        val body: ActionNode,
        val maxIterations: Int = DEFAULT_MAX_ITERATIONS
    ) : ActionNode

    @Serializable
    @SerialName("while")
    data class WhileLoop(
        override val id: String,
        val condition: ConstraintNode,
        val body: ActionNode,
        val maxIterations: Int = DEFAULT_MAX_ITERATIONS
    ) : ActionNode

    @Serializable
    @SerialName("wait")
    data class WaitDuration(
        override val id: String,
        val durationExpr: String,
        val exact: Boolean = false
    ) : ActionNode

    @Serializable
    @SerialName("wait_until")
    data class WaitUntil(
        override val id: String,
        val condition: ConstraintNode,
        val watchedTriggerTypes: Set<String> = emptySet(),
        val timeoutExpr: String? = null
    ) : ActionNode

    @Serializable
    @SerialName("call")
    data class CallSubroutine(
        override val id: String,
        val targetAutomationId: String,
        val arguments: Map<String, String> = emptyMap(),
        val returnVar: String? = null
    ) : ActionNode

    @Serializable
    @SerialName("set_var")
    data class SetVariable(
        override val id: String,
        val scope: VariableScope = VariableScope.LOCAL,
        val name: String,
        val expression: String
    ) : ActionNode

    @Serializable
    @SerialName("array_op")
    data class ArrayMutate(
        override val id: String,
        val scope: VariableScope = VariableScope.LOCAL,
        val arrayName: String,
        val operation: ArrayOp,
        val argExpr: String? = null,
        val indexExpr: String? = null,
        val outputVar: String? = null
    ) : ActionNode

    @Serializable
    @SerialName("try_catch")
    data class TryCatch(
        override val id: String,
        val tryBody: ActionNode,
        val errorVar: String = "err",
        val catchBody: ActionNode
    ) : ActionNode

    @Serializable
    @SerialName("break")
    data class Break(override val id: String) : ActionNode

    @Serializable
    @SerialName("continue")
    data class Continue(override val id: String) : ActionNode

    @Serializable
    @SerialName("return")
    data class Return(
        override val id: String,
        val valueExpr: String? = null
    ) : ActionNode

    @Serializable
    @SerialName("stop")
    data class StopExecution(override val id: String) : ActionNode

    companion object {
        const val DEFAULT_MAX_ITERATIONS = 10_000
    }
}
