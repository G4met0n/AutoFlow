package com.meatproxy.autoflow.engine.expr

import com.meatproxy.autoflow.engine.spi.InterpolatedResult
import com.meatproxy.autoflow.engine.spi.VariableReadView

/**
 * Interpolates AutoFlow's single canonical `{{ expression }}` template syntax.
 *
 * Rules:
 * - Only `{{ ... }}` is interpreted as an expression.
 * - Single `{` / `}` JSON braces, `%20` URL escapes, and `$1` regex backreferences pass through untouched.
 * - Escape a literal opening delimiter as `\{{`.
 */
class TemplateInterpolator(
    private val evaluator: ExpressionEvaluator
) {
    fun interpolate(template: String, vars: VariableReadView): InterpolatedResult {
        if (!template.contains("{{")) {
            return InterpolatedResult(text = template, containsSecret = false)
        }

        val sb = StringBuilder(template.length)
        var containsSecret = false
        var i = 0
        val n = template.length

        while (i < n) {
            if (template[i] == '\\' && i + 2 < n && template[i + 1] == '{' && template[i + 2] == '{') {
                sb.append("{{")
                i += 3
                continue
            }

            if (template[i] == '{' && i + 1 < n && template[i + 1] == '{') {
                val exprStart = i + 2
                val exprEnd = findClosingDoubleBrace(template, exprStart)
                if (exprEnd == -1) {
                    throw ExpressionSyntaxException(i, "Unterminated template delimiter '{{'")
                }
                val exprText = template.substring(exprStart, exprEnd)
                val tracked = evaluator.evaluate(exprText, vars)
                if (tracked.isSecret) containsSecret = true
                sb.append(tracked.value.asDisplayString())
                i = exprEnd + 2
            } else {
                sb.append(template[i])
                i++
            }
        }

        return InterpolatedResult(text = sb.toString(), containsSecret = containsSecret)
    }

    /** Extracts all expression snippets inside `{{ ... }}` for static taint/risk inspection. */
    fun extractExpressions(template: String): List<String> {
        if (!template.contains("{{")) return emptyList()
        val results = ArrayList<String>()
        var i = 0
        val n = template.length
        while (i < n) {
            if (template[i] == '\\' && i + 2 < n && template[i + 1] == '{' && template[i + 2] == '{') {
                i += 3
                continue
            }
            if (template[i] == '{' && i + 1 < n && template[i + 1] == '{') {
                val exprStart = i + 2
                val exprEnd = findClosingDoubleBrace(template, exprStart)
                if (exprEnd == -1) break
                results.add(template.substring(exprStart, exprEnd).trim())
                i = exprEnd + 2
            } else {
                i++
            }
        }
        return results
    }

    /** Skips over string literals so `{{ "a}}b" }}` parses accurately. */
    private fun findClosingDoubleBrace(s: String, start: Int): Int {
        var i = start
        val n = s.length
        var inQuote: Char? = null
        while (i < n) {
            val ch = s[i]
            if (inQuote != null) {
                if (ch == '\\') {
                    i += 2
                    continue
                }
                if (ch == inQuote) {
                    inQuote = null
                }
                i++
            } else {
                if (ch == '\'' || ch == '"') {
                    inQuote = ch
                    i++
                } else if (ch == '}' && i + 1 < n && s[i + 1] == '}') {
                    return i
                } else {
                    i++
                }
            }
        }
        return -1
    }
}
