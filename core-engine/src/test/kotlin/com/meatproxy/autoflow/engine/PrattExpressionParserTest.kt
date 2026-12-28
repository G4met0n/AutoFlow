package com.meatproxy.autoflow.engine

import com.meatproxy.autoflow.engine.expr.ExpressionEvaluator
import com.meatproxy.autoflow.engine.expr.ExpressionSyntaxException
import com.meatproxy.autoflow.engine.expr.TemplateInterpolator
import com.meatproxy.autoflow.engine.model.TrackedValue
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.VariableReadView
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PrattExpressionParserTest {

    private val clock = FakeClock(epochMs = 1_700_000_000_000L)
    private val evaluator = ExpressionEvaluator(clock)
    private val interpolator = TemplateInterpolator(evaluator)

    private val vars = object : VariableReadView {
        val locals = mapOf(
            "x" to TrackedValue(VariableValue.IntVal(10)),
            "arr" to TrackedValue(VariableValue.Arr(listOf(VariableValue.Str("a"), VariableValue.Str("b"), VariableValue.Str("c")))),
            "nums" to TrackedValue(VariableValue.Arr(listOf(VariableValue.IntVal(3), VariableValue.IntVal(1), VariableValue.IntVal(2)))),
            "apiToken" to TrackedValue(VariableValue.Str("super-secret-token"), isSecret = true),
            "payload" to TrackedValue(
                VariableValue.Str("""{"user":{"name":"Alice","roles":["admin","dev"]}}""")
            )
        )
        val profile = mapOf("x" to TrackedValue(VariableValue.IntVal(20)), "p" to TrackedValue(VariableValue.IntVal(99)))
        val global = mapOf("g" to TrackedValue(VariableValue.Str("glob")), "x" to TrackedValue(VariableValue.IntVal(30)))
        val trigger = mapOf("battery" to TrackedValue(VariableValue.IntVal(75)))

        override fun readBare(name: String): TrackedValue =
            locals[name] ?: profile[name] ?: global[name] ?: TrackedValue.NULL

        override fun readScoped(scope: String, name: String): TrackedValue = when (scope) {
            "local" -> locals[name] ?: TrackedValue.NULL
            "profile" -> profile[name] ?: TrackedValue.NULL
            "global" -> global[name] ?: TrackedValue.NULL
            "trigger" -> trigger[name] ?: TrackedValue.NULL
            "sys" -> if (name == "now_ms") TrackedValue(VariableValue.IntVal(clock.nowEpochMs())) else TrackedValue.NULL
            else -> TrackedValue.NULL
        }

        override fun snapshotLocals(): Map<String, TrackedValue> = locals
    }

    @Test
    fun `precedence and right associative power`() {
        assertEquals(14L, evaluator.evaluate("2 + 3 * 4", vars).value.asLongOrNull())
        assertEquals(20L, evaluator.evaluate("(2 + 3) * 4", vars).value.asLongOrNull())
        assertEquals(512L, evaluator.evaluate("2 ^ 3 ^ 2", vars).value.asLongOrNull())
        assertEquals(-9L, evaluator.evaluate("-3 ^ 2", vars).value.asLongOrNull())
        assertEquals(0.125, evaluator.evaluate("2 ^ -3", vars).value.asDoubleOrNull())
    }

    @Test
    fun `variable scope resolution order and explicit prefixes`() {
        assertEquals(10L, evaluator.evaluate("x", vars).value.asLongOrNull())
        assertEquals(20L, evaluator.evaluate("profile.x", vars).value.asLongOrNull())
        assertEquals(30L, evaluator.evaluate("global.x", vars).value.asLongOrNull())
        assertEquals(99L, evaluator.evaluate("p", vars).value.asLongOrNull())
        assertEquals("glob", evaluator.evaluate("g", vars).value.asDisplayString())
        assertEquals(75L, evaluator.evaluate("trigger.battery", vars).value.asLongOrNull())
        assertEquals(VariableValue.Null, evaluator.evaluate("missingVar", vars).value)
    }

    @Test
    fun `ternary null coalesce and boolean operators`() {
        assertEquals("fallback", evaluator.evaluate("missing ?? 'fallback'", vars).value.asDisplayString())
        assertEquals("high", evaluator.evaluate("trigger.battery >= 50 ? 'high' : 'low'", vars).value.asDisplayString())
        assertTrue(evaluator.evaluate("trigger.battery > 50 && 'a' in arr", vars).value.asBool())
        assertTrue(evaluator.evaluate("'hello123' ~= '\\\\d+'", vars).value.asBool())
        assertFalse(evaluator.evaluate("false && (1 / 0 == 0)", vars).value.asBool())
    }

    @Test
    fun `zero indexed and negative array indexing`() {
        assertEquals("a", evaluator.evaluate("arr[0]", vars).value.asDisplayString())
        assertEquals("c", evaluator.evaluate("arr[-1]", vars).value.asDisplayString())
        assertEquals(3L, evaluator.evaluate("len(arr)", vars).value.asLongOrNull())
        assertEquals(VariableValue.Null, evaluator.evaluate("arr[99]", vars).value)
    }

    @Test
    fun `builtin math string regex array json and time functions`() {
        assertEquals(5L, evaluator.evaluate("abs(-5)", vars).value.asLongOrNull())
        assertEquals(3.14, evaluator.evaluate("round(3.14159, 2)", vars).value.asDoubleOrNull())
        assertEquals(10L, evaluator.evaluate("clamp(25, 0, 10)", vars).value.asLongOrNull())
        assertEquals("HELLO", evaluator.evaluate("upper(trim('  hello  '))", vars).value.asDisplayString())
        assertEquals("a|b|c", evaluator.evaluate("join(arr, '|')", vars).value.asDisplayString())
        assertEquals("42", evaluator.evaluate("regexExtract('id=42;', 'id=(\\\\d+)', 1)", vars).value.asDisplayString())
        assertEquals("1,2,3", evaluator.evaluate("join(sort(nums), ',')", vars).value.asDisplayString())
        assertEquals("Alice", evaluator.evaluate("jsonPath(payload, '$.user.name')", vars).value.asDisplayString())
        assertEquals("dev", evaluator.evaluate("jsonPath(payload, '$.user.roles[-1]')", vars).value.asDisplayString())
        assertEquals(clock.nowEpochMs(), evaluator.evaluate("nowMs()", vars).value.asLongOrNull())
        assertEquals("hello", evaluator.evaluate("base64Decode(base64Encode('hello'))", vars).value.asDisplayString())
    }

    @Test
    fun `template interpolator keeps single braces percent and dollar untouched and supports escape`() {
        val raw = """{"q":"hello%20world","re":"$1","val":"{{ upper(arr[0]) }}","lit":"\{{notExpr}}"}"""
        val res = interpolator.interpolate(raw, vars)
        assertEquals("""{"q":"hello%20world","re":"$1","val":"A","lit":"{{notExpr}}"}""", res.text)
        assertFalse(res.containsSecret)
    }

    @Test
    fun `secret taint propagates through expressions and templates`() {
        val exprRes = evaluator.evaluate("'Bearer ' + apiToken", vars)
        assertTrue(exprRes.isSecret)
        assertEquals("Bearer super-secret-token", exprRes.value.asDisplayString())

        val tplRes = interpolator.interpolate("Auth: {{ apiToken }}", vars)
        assertTrue(tplRes.containsSecret)
    }

    @Test
    fun `unterminated template throws syntax error`() {
        assertThrows(ExpressionSyntaxException::class.java) {
            interpolator.interpolate("Hello {{ x", vars)
        }
    }
}
