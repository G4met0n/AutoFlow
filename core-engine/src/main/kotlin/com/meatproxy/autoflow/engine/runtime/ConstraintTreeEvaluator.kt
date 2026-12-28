package com.meatproxy.autoflow.engine.runtime

import com.meatproxy.autoflow.engine.model.ConstraintNode
import com.meatproxy.autoflow.engine.model.ConstraintResult
import com.meatproxy.autoflow.engine.model.EvalCost
import com.meatproxy.autoflow.engine.spi.ConstraintEvaluator
import com.meatproxy.autoflow.engine.spi.EvaluationContext

sealed interface CompiledConstraint {
    val estimatedCost: EvalCost

    data class AllOf(
        val children: List<CompiledConstraint>,
        override val estimatedCost: EvalCost
    ) : CompiledConstraint

    data class AnyOf(
        val children: List<CompiledConstraint>,
        override val estimatedCost: EvalCost
    ) : CompiledConstraint

    data class Not(
        val child: CompiledConstraint,
        override val estimatedCost: EvalCost
    ) : CompiledConstraint

    data class Leaf(
        val node: ConstraintNode.Leaf,
        override val estimatedCost: EvalCost
    ) : CompiledConstraint
}

/**
 * Compiles nested boolean constraint trees with siblings sorted by ascending [EvalCost]
 * so cheap in-memory checks short-circuit before Binder IPC or I/O queries.
 */
class ConstraintTreeEvaluator(
    private val evaluators: Map<String, ConstraintEvaluator>
) {
    fun compile(node: ConstraintNode): CompiledConstraint = when (node) {
        is ConstraintNode.Leaf -> {
            val cost = evaluators[node.typeId]?.evalCost ?: EvalCost.IO_OR_SENSOR
            CompiledConstraint.Leaf(node, cost)
        }
        is ConstraintNode.Not -> {
            val child = compile(node.child)
            CompiledConstraint.Not(child, child.estimatedCost)
        }
        is ConstraintNode.AllOf -> {
            val sorted = node.children.map(::compile).sortedBy { it.estimatedCost.rank }
            val maxCost = sorted.maxOfOrNull { it.estimatedCost } ?: EvalCost.IN_MEMORY
            CompiledConstraint.AllOf(sorted, maxCost)
        }
        is ConstraintNode.AnyOf -> {
            val sorted = node.children.map(::compile).sortedBy { it.estimatedCost.rank }
            val maxCost = sorted.maxOfOrNull { it.estimatedCost } ?: EvalCost.IN_MEMORY
            CompiledConstraint.AnyOf(sorted, maxCost)
        }
    }

    suspend fun evaluate(node: ConstraintNode, ctx: EvaluationContext): ConstraintResult =
        evaluateCompiled(compile(node), ctx)

    suspend fun evaluateCompiled(node: CompiledConstraint, ctx: EvaluationContext): ConstraintResult = when (node) {
        is CompiledConstraint.AllOf -> {
            for (child in node.children) {
                val res = evaluateCompiled(child, ctx)
                if (!res.matched) return res
            }
            ConstraintResult(true, "All conditions matched")
        }
        is CompiledConstraint.AnyOf -> {
            if (node.children.isEmpty()) return ConstraintResult(true)
            var lastDetail = ""
            for (child in node.children) {
                val res = evaluateCompiled(child, ctx)
                if (res.matched) return res
                lastDetail = res.detail
            }
            ConstraintResult(false, lastDetail.ifEmpty { "No condition matched" })
        }
        is CompiledConstraint.Not -> {
            val inner = evaluateCompiled(node.child, ctx)
            ConstraintResult(!inner.matched, "NOT(${inner.detail})")
        }
        is CompiledConstraint.Leaf -> {
            val evaluator = evaluators[node.node.typeId]
                ?: return ConstraintResult(false, "Unknown constraint '${node.node.typeId}'")
            evaluator.evaluate(node.node.config, ctx)
        }
    }
}
