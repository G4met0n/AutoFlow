package com.meatproxy.autoflow.constraints

import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.ConstraintResult
import com.meatproxy.autoflow.engine.model.EvalCost
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.ConstraintEvaluator
import com.meatproxy.autoflow.engine.spi.EvaluationContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ExpressionConstraintEvaluator @Inject constructor() : ConstraintEvaluator {
    override val typeId: String = TYPE_ID
    override val evalCost: EvalCost = EvalCost.IN_MEMORY

    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val expr = config["expression"]?.jsonPrimitive?.contentOrNull
            ?: return ConstraintResult(false, "Missing 'expression'")
        return try {
            val res = ctx.evalExpression(expr)
            val matched = res.value.asBool()
            ConstraintResult(matched, if (res.isSecret) "expr=[REDACTED]" else "expr=$matched")
        } catch (e: Exception) {
            ConstraintResult(false, e.message ?: "Expression failed")
        }
    }

    companion object {
        const val TYPE_ID = "constraint.expression"
    }
}

@Singleton
class ExpressionConstraintDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = ExpressionConstraintEvaluator.TYPE_ID
    override val displayName: String = "Expression"
    override val kind: BlockKind = BlockKind.CONSTRAINT
    override val category: String = "Logic"
    override val evalCostHint: EvalCost = EvalCost.IN_MEMORY

    override fun summarize(config: JsonObject): String =
        config["expression"]?.jsonPrimitive?.contentOrNull ?: "Expression"
}

@Singleton
class VariableCompareConstraintEvaluator @Inject constructor() : ConstraintEvaluator {
    override val typeId: String = TYPE_ID
    override val evalCost: EvalCost = EvalCost.IN_MEMORY

    override suspend fun evaluate(config: JsonObject, ctx: EvaluationContext): ConstraintResult {
        val name = config["name"]?.jsonPrimitive?.contentOrNull
            ?: return ConstraintResult(false, "Missing 'name'")
        val op = config["op"]?.jsonPrimitive?.contentOrNull ?: "=="
        val rhs = config["valueExpr"]?.jsonPrimitive?.contentOrNull ?: "null"
        val expr = "$name $op $rhs"
        return try {
            val matched = ctx.evalExpression(expr).value.asBool()
            ConstraintResult(matched, "$name $op $rhs -> $matched")
        } catch (e: Exception) {
            ConstraintResult(false, e.message ?: "Compare failed")
        }
    }

    companion object {
        const val TYPE_ID = "constraint.variable_compare"
    }
}

@Singleton
class VariableCompareConstraintDescriptor @Inject constructor() : BlockDescriptor {
    override val typeId: String = VariableCompareConstraintEvaluator.TYPE_ID
    override val displayName: String = "Compare Variable"
    override val kind: BlockKind = BlockKind.CONSTRAINT
    override val category: String = "Variables"
    override val evalCostHint: EvalCost = EvalCost.IN_MEMORY

    override fun summarize(config: JsonObject): String {
        val n = config["name"]?.jsonPrimitive?.contentOrNull ?: "?"
        val op = config["op"]?.jsonPrimitive?.contentOrNull ?: "=="
        val v = config["valueExpr"]?.jsonPrimitive?.contentOrNull ?: "?"
        return "$n $op $v"
    }
}
