package com.meatproxy.autoflow.engine.expr

import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.Clock
import com.meatproxy.autoflow.engine.spi.SystemClock
import com.meatproxy.autoflow.engine.spi.VariableReadView
import kotlin.math.pow

/**
 * Evaluates parsed [Expr] trees against a [VariableReadView], propagating secret taint flags
 * so any value derived from a secret variable stays marked `isSecret = true`.
 */
class ExpressionEvaluator(
    private val clock: Clock = SystemClock
) {
    fun evaluate(expression: String, vars: VariableReadView): TrackedValue {
        val ast = PrattExpressionParser.parse(expression)
        return evalNode(ast, vars)
    }

    fun evalNode(expr: Expr, vars: VariableReadView): TrackedValue = when (expr) {
        is Expr.Literal -> TrackedValue(expr.value, isSecret = false)
        is Expr.VarRef -> vars.readBare(expr.name)
        is Expr.ScopedVarRef -> vars.readScoped(expr.scope, expr.name)
        is Expr.ArrayLiteral -> {
            var secret = false
            val items = expr.items.map { item ->
                val v = evalNode(item, vars)
                if (v.isSecret) secret = true
                v.value
            }
            TrackedValue(VariableValue.Arr(items), isSecret = secret)
        }
        is Expr.Unary -> {
            val operand = evalNode(expr.operand, vars)
            val result = when (expr.op) {
                UnaryOp.NEGATE -> {
                    when (val inner = operand.value) {
                        is VariableValue.IntVal -> VariableValue.IntVal(-inner.value)
                        else -> {
                            val d = inner.asDoubleOrNull()
                                ?: throw ExpressionEvaluationException("Cannot negate non-numeric value '${inner.typeName}'")
                            VariableValue.fromNumber(-d)
                        }
                    }
                }
                UnaryOp.NOT -> VariableValue.Bool(!operand.value.asBool())
            }
            TrackedValue(result, isSecret = operand.isSecret)
        }
        is Expr.Ternary -> {
            val cond = evalNode(expr.condition, vars)
            val chosen = if (cond.value.asBool()) {
                evalNode(expr.thenExpr, vars)
            } else {
                evalNode(expr.elseExpr, vars)
            }
            TrackedValue(chosen.value, isSecret = cond.isSecret || chosen.isSecret)
        }
        is Expr.IndexAccess -> {
            val target = evalNode(expr.target, vars)
            val index = evalNode(expr.index, vars)
            val result = when (val t = target.value) {
                is VariableValue.Arr -> {
                    val idxRaw = index.value.asLongOrNull()?.toInt()
                        ?: throw ExpressionEvaluationException("Array index must be an integer")
                    val resolved = if (idxRaw < 0) t.items.size + idxRaw else idxRaw
                    t.items.getOrNull(resolved) ?: VariableValue.Null
                }
                is VariableValue.Obj -> t.entries[index.value.asDisplayString()] ?: VariableValue.Null
                is VariableValue.Str -> {
                    val idxRaw = index.value.asLongOrNull()?.toInt()
                        ?: throw ExpressionEvaluationException("String index must be an integer")
                    val resolved = if (idxRaw < 0) t.value.length + idxRaw else idxRaw
                    t.value.getOrNull(resolved)?.let { VariableValue.Str(it.toString()) } ?: VariableValue.Null
                }
                VariableValue.Null -> VariableValue.Null
                else -> throw ExpressionEvaluationException("Cannot index type '${t.typeName}'")
            }
            TrackedValue(result, isSecret = target.isSecret || index.isSecret)
        }
        is Expr.PropertyAccess -> {
            val target = evalNode(expr.target, vars)
            val result = when (val t = target.value) {
                is VariableValue.Obj -> t.entries[expr.property] ?: VariableValue.Null
                is VariableValue.Arr -> if (expr.property == "length" || expr.property == "size") {
                    VariableValue.IntVal(t.items.size.toLong())
                } else VariableValue.Null
                is VariableValue.Str -> if (expr.property == "length") {
                    VariableValue.IntVal(t.value.length.toLong())
                } else VariableValue.Null
                else -> VariableValue.Null
            }
            TrackedValue(result, isSecret = target.isSecret)
        }
        is Expr.Call -> {
            var secret = false
            val args = expr.args.map { arg ->
                val v = evalNode(arg, vars)
                if (v.isSecret) secret = true
                v.value
            }
            val result = BuiltinFunctions.invoke(expr.name, args, clock)
            TrackedValue(result, isSecret = secret)
        }
        is Expr.Binary -> evalBinary(expr, vars)
    }

    private fun evalBinary(expr: Expr.Binary, vars: VariableReadView): TrackedValue {
        // Short-circuiting operators
        if (expr.op == BinaryOp.AND) {
            val left = evalNode(expr.left, vars)
            if (!left.value.asBool()) return TrackedValue(VariableValue.Bool(false), left.isSecret)
            val right = evalNode(expr.right, vars)
            return TrackedValue(VariableValue.Bool(right.value.asBool()), left.isSecret || right.isSecret)
        }
        if (expr.op == BinaryOp.OR) {
            val left = evalNode(expr.left, vars)
            if (left.value.asBool()) return TrackedValue(VariableValue.Bool(true), left.isSecret)
            val right = evalNode(expr.right, vars)
            return TrackedValue(VariableValue.Bool(right.value.asBool()), left.isSecret || right.isSecret)
        }
        if (expr.op == BinaryOp.NULL_COALESCE) {
            val left = evalNode(expr.left, vars)
            if (left.value !is VariableValue.Null) return left
            val right = evalNode(expr.right, vars)
            return TrackedValue(right.value, left.isSecret || right.isSecret)
        }

        val left = evalNode(expr.left, vars)
        val right = evalNode(expr.right, vars)
        val secret = left.isSecret || right.isSecret
        val l = left.value
        val r = right.value

        val value: VariableValue = when (expr.op) {
            BinaryOp.EQ -> VariableValue.Bool(l.structuralEquals(r))
            BinaryOp.NEQ -> VariableValue.Bool(!l.structuralEquals(r))
            BinaryOp.REGEX_MATCH -> {
                val pattern = BuiltinFunctions.compileSafeRegex(r.asDisplayString())
                VariableValue.Bool(pattern.containsMatchIn(l.asDisplayString()))
            }
            BinaryOp.IN -> {
                val matched = when (r) {
                    is VariableValue.Arr -> r.items.any { it.structuralEquals(l) }
                    is VariableValue.Str -> r.value.contains(l.asDisplayString())
                    is VariableValue.Obj -> r.entries.containsKey(l.asDisplayString())
                    else -> false
                }
                VariableValue.Bool(matched)
            }
            BinaryOp.LT -> VariableValue.Bool(compareValues(l, r) < 0)
            BinaryOp.LTE -> VariableValue.Bool(compareValues(l, r) <= 0)
            BinaryOp.GT -> VariableValue.Bool(compareValues(l, r) > 0)
            BinaryOp.GTE -> VariableValue.Bool(compareValues(l, r) >= 0)
            BinaryOp.ADD -> {
                if (l is VariableValue.Str || r is VariableValue.Str) {
                    VariableValue.Str(l.asDisplayString() + r.asDisplayString())
                } else {
                    val ln = l.asDoubleOrNull()
                    val rn = r.asDoubleOrNull()
                    if (ln != null && rn != null) {
                        if (l is VariableValue.IntVal && r is VariableValue.IntVal) {
                            VariableValue.IntVal(l.value + r.value)
                        } else {
                            VariableValue.fromNumber(ln + rn)
                        }
                    } else {
                        VariableValue.Str(l.asDisplayString() + r.asDisplayString())
                    }
                }
            }
            BinaryOp.SUB -> numericOp(l, r, Long::minus, Double::minus)
            BinaryOp.MUL -> numericOp(l, r, Long::times, Double::times)
            BinaryOp.DIV -> {
                val ln = requireNumeric(l, "/")
                val rn = requireNumeric(r, "/")
                if (rn == 0.0) throw ExpressionEvaluationException("Division by zero")
                VariableValue.fromNumber(ln / rn)
            }
            BinaryOp.MOD -> {
                val ln = requireNumeric(l, "%")
                val rn = requireNumeric(r, "%")
                if (rn == 0.0) throw ExpressionEvaluationException("Modulo by zero")
                VariableValue.fromNumber(ln % rn)
            }
            BinaryOp.POW -> {
                val ln = requireNumeric(l, "^")
                val rn = requireNumeric(r, "^")
                VariableValue.fromNumber(ln.pow(rn))
            }
            BinaryOp.AND, BinaryOp.OR, BinaryOp.NULL_COALESCE -> error("Handled above")
        }

        return TrackedValue(value, isSecret = secret)
    }

    private fun numericOp(
        l: VariableValue,
        r: VariableValue,
        intOp: (Long, Long) -> Long,
        doubleOp: (Double, Double) -> Double
    ): VariableValue {
        if (l is VariableValue.IntVal && r is VariableValue.IntVal) {
            return VariableValue.IntVal(intOp(l.value, r.value))
        }
        val ln = requireNumeric(l, "arithmetic")
        val rn = requireNumeric(r, "arithmetic")
        return VariableValue.fromNumber(doubleOp(ln, rn))
    }

    private fun requireNumeric(v: VariableValue, op: String): Double =
        v.asDoubleOrNull()
            ?: throw ExpressionEvaluationException("Operator '$op' expects numeric value, got '${v.typeName}'")

    private fun compareValues(l: VariableValue, r: VariableValue): Int {
        val ln = l.asDoubleOrNull()
        val rn = r.asDoubleOrNull()
        if (ln != null && rn != null && (l !is VariableValue.Str || r !is VariableValue.Str)) {
            return ln.compareTo(rn)
        }
        return l.asDisplayString().compareTo(r.asDisplayString())
    }
}
