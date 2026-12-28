package com.meatproxy.autoflow.engine.expr

import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.spi.Clock
import kotlinx.serialization.json.Json
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure built-in function library for AutoFlow's canonical expression language.
 */
object BuiltinFunctions {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun invoke(name: String, args: List<VariableValue>, clock: Clock): VariableValue {
        return when (name) {
            // --- Math ---
            "abs" -> {
                val n = requireNum(name, args, 0)
                val v = args[0]
                if (v is VariableValue.IntVal) VariableValue.IntVal(abs(v.value))
                else VariableValue.fromNumber(abs(n))
            }
            "round" -> {
                val n = requireNum(name, args, 0)
                val decimals = args.getOrNull(1)?.asLongOrNull()?.toInt() ?: 0
                if (decimals <= 0) {
                    VariableValue.IntVal(n.roundToLong())
                } else {
                    val factor = 10.0.pow(decimals)
                    VariableValue.DoubleVal((n * factor).roundToLong() / factor)
                }
            }
            "floor" -> VariableValue.IntVal(floor(requireNum(name, args, 0)).toLong())
            "ceil" -> VariableValue.IntVal(ceil(requireNum(name, args, 0)).toLong())
            "sqrt" -> VariableValue.fromNumber(sqrt(requireNum(name, args, 0)))
            "pow" -> VariableValue.fromNumber(requireNum(name, args, 0).pow(requireNum(name, args, 1)))
            "min" -> {
                require(args.isNotEmpty()) { "min() requires at least 1 argument" }
                val nums = args.map { it.asDoubleOrNull() ?: throw ExpressionEvaluationException("min() expects numbers") }
                VariableValue.fromNumber(nums.reduce { a, b -> min(a, b) })
            }
            "max" -> {
                require(args.isNotEmpty()) { "max() requires at least 1 argument" }
                val nums = args.map { it.asDoubleOrNull() ?: throw ExpressionEvaluationException("max() expects numbers") }
                VariableValue.fromNumber(nums.reduce { a, b -> max(a, b) })
            }
            "clamp" -> {
                val v = requireNum(name, args, 0)
                val lo = requireNum(name, args, 1)
                val hi = requireNum(name, args, 2)
                VariableValue.fromNumber(v.coerceIn(lo, hi))
            }
            "random" -> when (args.size) {
                0 -> VariableValue.DoubleVal(Random.nextDouble())
                1 -> {
                    val maxVal = requireNum(name, args, 0).toLong()
                    if (maxVal <= 0) VariableValue.IntVal(0) else VariableValue.IntVal(Random.nextLong(maxVal))
                }
                else -> {
                    val lo = requireNum(name, args, 0).toLong()
                    val hi = requireNum(name, args, 1).toLong()
                    if (hi <= lo) VariableValue.IntVal(lo) else VariableValue.IntVal(Random.nextLong(lo, hi + 1))
                }
            }

            // --- Conversion / Inspection ---
            "toInt" -> VariableValue.IntVal(args.getOrNull(0)?.asLongOrNull() ?: 0L)
            "toDouble" -> VariableValue.DoubleVal(args.getOrNull(0)?.asDoubleOrNull() ?: 0.0)
            "toBool" -> VariableValue.Bool(args.getOrNull(0)?.asBool() ?: false)
            "toString" -> VariableValue.Str(args.getOrNull(0)?.asDisplayString() ?: "")
            "typeOf" -> VariableValue.Str((args.getOrNull(0) ?: VariableValue.Null).typeName)
            "isNull" -> VariableValue.Bool((args.getOrNull(0) ?: VariableValue.Null) is VariableValue.Null)
            "len" -> {
                val v = args.getOrNull(0) ?: VariableValue.Null
                val length = when (v) {
                    is VariableValue.Str -> v.value.length
                    is VariableValue.Arr -> v.items.size
                    is VariableValue.Obj -> v.entries.size
                    VariableValue.Null -> 0
                    else -> v.asDisplayString().length
                }
                VariableValue.IntVal(length.toLong())
            }

            // --- Strings ---
            "lower" -> VariableValue.Str(requireStr(name, args, 0).lowercase())
            "upper" -> VariableValue.Str(requireStr(name, args, 0).uppercase())
            "trim" -> VariableValue.Str(requireStr(name, args, 0).trim())
            "substr" -> {
                val s = requireStr(name, args, 0)
                val startRaw = requireNum(name, args, 1).toInt()
                val start = (if (startRaw < 0) s.length + startRaw else startRaw).coerceIn(0, s.length)
                val lenArg = args.getOrNull(2)?.asLongOrNull()?.toInt()
                val end = if (lenArg == null) s.length else (start + lenArg.coerceAtLeast(0)).coerceIn(start, s.length)
                VariableValue.Str(s.substring(start, end))
            }
            "replace" -> {
                val s = requireStr(name, args, 0)
                val old = requireStr(name, args, 1)
                val newVal = requireStr(name, args, 2)
                VariableValue.Str(s.replace(old, newVal))
            }
            "contains" -> {
                val haystack = args.getOrNull(0) ?: VariableValue.Null
                val needle = args.getOrNull(1) ?: VariableValue.Null
                val result = when (haystack) {
                    is VariableValue.Str -> haystack.value.contains(needle.asDisplayString())
                    is VariableValue.Arr -> haystack.items.any { it.structuralEquals(needle) }
                    is VariableValue.Obj -> haystack.entries.containsKey(needle.asDisplayString())
                    else -> false
                }
                VariableValue.Bool(result)
            }
            "startsWith" -> VariableValue.Bool(requireStr(name, args, 0).startsWith(requireStr(name, args, 1)))
            "endsWith" -> VariableValue.Bool(requireStr(name, args, 0).endsWith(requireStr(name, args, 1)))
            "split" -> {
                val s = requireStr(name, args, 0)
                val delim = requireStr(name, args, 1)
                if (s.isEmpty()) VariableValue.Arr(emptyList())
                else VariableValue.Arr(s.split(delim).map(VariableValue::Str))
            }
            "join" -> {
                val arr = args.getOrNull(0) as? VariableValue.Arr
                    ?: throw ExpressionEvaluationException("join() expects an array as argument 0")
                val sep = args.getOrNull(1)?.asDisplayString() ?: ","
                VariableValue.Str(arr.items.joinToString(sep) { it.asDisplayString() })
            }
            "urlEncode" -> VariableValue.Str(
                URLEncoder.encode(requireStr(name, args, 0), StandardCharsets.UTF_8.name())
            )
            "base64Encode" -> VariableValue.Str(
                Base64.getEncoder().encodeToString(requireStr(name, args, 0).toByteArray(StandardCharsets.UTF_8))
            )
            "base64Decode" -> VariableValue.Str(
                String(Base64.getDecoder().decode(requireStr(name, args, 0)), StandardCharsets.UTF_8)
            )

            // --- Regex ---
            "regexMatch" -> {
                val text = requireStr(name, args, 0)
                val pattern = compileSafeRegex(requireStr(name, args, 1))
                VariableValue.Bool(pattern.containsMatchIn(text))
            }
            "regexExtract" -> {
                val text = requireStr(name, args, 0)
                val pattern = compileSafeRegex(requireStr(name, args, 1))
                val group = args.getOrNull(2)?.asLongOrNull()?.toInt() ?: 0
                val match = pattern.find(text)
                val extracted = match?.groupValues?.getOrNull(group)
                if (extracted == null) VariableValue.Null else VariableValue.Str(extracted)
            }
            "regexReplace" -> {
                val text = requireStr(name, args, 0)
                val pattern = compileSafeRegex(requireStr(name, args, 1))
                val replacement = requireStr(name, args, 2)
                VariableValue.Str(pattern.replace(text, replacement))
            }

            // --- Arrays ---
            "indexOf" -> {
                val target = args.getOrNull(0) ?: VariableValue.Null
                val needle = args.getOrNull(1) ?: VariableValue.Null
                val idx = when (target) {
                    is VariableValue.Arr -> target.items.indexOfFirst { it.structuralEquals(needle) }
                    is VariableValue.Str -> target.value.indexOf(needle.asDisplayString())
                    else -> -1
                }
                VariableValue.IntVal(idx.toLong())
            }
            "slice" -> {
                val arr = args.getOrNull(0) as? VariableValue.Arr
                    ?: throw ExpressionEvaluationException("slice() expects an array as argument 0")
                val size = arr.items.size
                val startRaw = requireNum(name, args, 1).toInt()
                val start = (if (startRaw < 0) size + startRaw else startRaw).coerceIn(0, size)
                val endArg = args.getOrNull(2)?.asLongOrNull()?.toInt()
                val end = if (endArg == null) size else {
                    (if (endArg < 0) size + endArg else endArg).coerceIn(start, size)
                }
                VariableValue.Arr(arr.items.subList(start, end))
            }
            "sort" -> {
                val arr = args.getOrNull(0) as? VariableValue.Arr
                    ?: throw ExpressionEvaluationException("sort() expects an array as argument 0")
                VariableValue.Arr(sortValues(arr.items))
            }
            "reverse" -> {
                val v = args.getOrNull(0) ?: VariableValue.Null
                when (v) {
                    is VariableValue.Arr -> VariableValue.Arr(v.items.reversed())
                    is VariableValue.Str -> VariableValue.Str(v.value.reversed())
                    else -> throw ExpressionEvaluationException("reverse() expects an array or string")
                }
            }
            "distinct" -> {
                val arr = args.getOrNull(0) as? VariableValue.Arr
                    ?: throw ExpressionEvaluationException("distinct() expects an array as argument 0")
                val out = ArrayList<VariableValue>()
                for (item in arr.items) {
                    if (out.none { it.structuralEquals(item) }) out.add(item)
                }
                VariableValue.Arr(out)
            }
            "first" -> {
                val arr = args.getOrNull(0) as? VariableValue.Arr
                    ?: throw ExpressionEvaluationException("first() expects an array as argument 0")
                arr.items.firstOrNull() ?: VariableValue.Null
            }
            "last" -> {
                val arr = args.getOrNull(0) as? VariableValue.Arr
                    ?: throw ExpressionEvaluationException("last() expects an array as argument 0")
                arr.items.lastOrNull() ?: VariableValue.Null
            }

            // --- JSON ---
            "jsonParse" -> {
                val raw = requireStr(name, args, 0)
                val element = json.parseToJsonElement(raw)
                VariableValue.fromJsonElement(element)
            }
            "jsonStringify" -> {
                val v = args.getOrNull(0) ?: VariableValue.Null
                VariableValue.Str(v.toJsonElement().toString())
            }
            "jsonPath" -> {
                val source = args.getOrNull(0) ?: VariableValue.Null
                val root = if (source is VariableValue.Str) {
                    VariableValue.fromJsonElement(json.parseToJsonElement(source.value))
                } else {
                    source
                }
                val path = requireStr(name, args, 1)
                evaluateJsonPath(root, path)
            }

            // --- Time ---
            "nowMs" -> VariableValue.IntVal(clock.nowEpochMs())
            "formatDate" -> {
                val epochMs = args.getOrNull(0)?.asLongOrNull() ?: clock.nowEpochMs()
                val pattern = args.getOrNull(1)?.asDisplayString() ?: "yyyy-MM-dd HH:mm:ss"
                val zoneId = args.getOrNull(2)?.asDisplayString()?.let(ZoneId::of) ?: ZoneId.systemDefault()
                val formatter = DateTimeFormatter.ofPattern(pattern).withZone(zoneId)
                VariableValue.Str(formatter.format(Instant.ofEpochMilli(epochMs)))
            }

            else -> throw ExpressionEvaluationException("Unknown function '$name'")
        }
    }

    fun sortValues(items: List<VariableValue>): List<VariableValue> {
        val allNumeric = items.all { it is VariableValue.IntVal || it is VariableValue.DoubleVal }
        return if (allNumeric) {
            items.sortedBy { it.asDoubleOrNull() ?: 0.0 }
        } else {
            items.sortedBy { it.asDisplayString() }
        }
    }

    fun compileSafeRegex(pattern: String): Regex {
        if (pattern.length > 512) {
            throw ExpressionEvaluationException("Regex pattern exceeds maximum length of 512 chars")
        }
        return Regex(pattern)
    }

    /**
     * Deterministic JSONPath subset supporting: `$`, `.field`, `["field"]`, `[0]`, `[-1]`, and `[*]`.
     */
    fun evaluateJsonPath(root: VariableValue, rawPath: String): VariableValue {
        val path = rawPath.trim()
        if (path.isEmpty() || path == "$") return root
        val normalized = if (path.startsWith("$")) path.substring(1) else path
        var current: List<VariableValue> = listOf(root)
        var wildcardSeen = false
        var i = 0
        val n = normalized.length

        while (i < n && current.isNotEmpty()) {
            when (normalized[i]) {
                '.' -> {
                    i++
                    val start = i
                    while (i < n && normalized[i] != '.' && normalized[i] != '[') i++
                    val segment = normalized.substring(start, i)
                    if (segment == "*") {
                        wildcardSeen = true
                        current = current.flatMap { node ->
                            when (node) {
                                is VariableValue.Obj -> node.entries.values
                                is VariableValue.Arr -> node.items
                                else -> emptyList()
                            }
                        }
                    } else if (segment.isNotEmpty()) {
                        current = current.mapNotNull { node ->
                            (node as? VariableValue.Obj)?.entries?.get(segment)
                        }
                    }
                }
                '[' -> {
                    val close = normalized.indexOf(']', i + 1)
                    if (close == -1) throw ExpressionEvaluationException("Unterminated '[' in jsonPath '$rawPath'")
                    val inside = normalized.substring(i + 1, close).trim()
                    i = close + 1
                    when {
                        inside == "*" -> {
                            wildcardSeen = true
                            current = current.flatMap { node ->
                                when (node) {
                                    is VariableValue.Arr -> node.items
                                    is VariableValue.Obj -> node.entries.values
                                    else -> emptyList()
                                }
                            }
                        }
                        (inside.startsWith("'") && inside.endsWith("'")) ||
                            (inside.startsWith("\"") && inside.endsWith("\"")) -> {
                            val key = inside.substring(1, inside.length - 1)
                            current = current.mapNotNull { node ->
                                (node as? VariableValue.Obj)?.entries?.get(key)
                            }
                        }
                        else -> {
                            val idx = inside.toIntOrNull()
                                ?: throw ExpressionEvaluationException("Invalid index '$inside' in jsonPath '$rawPath'")
                            current = current.mapNotNull { node ->
                                (node as? VariableValue.Arr)?.let { arr ->
                                    val resolved = if (idx < 0) arr.items.size + idx else idx
                                    arr.items.getOrNull(resolved)
                                }
                            }
                        }
                    }
                }
                else -> {
                    val start = i
                    while (i < n && normalized[i] != '.' && normalized[i] != '[') i++
                    val segment = normalized.substring(start, i)
                    current = current.mapNotNull { node ->
                        (node as? VariableValue.Obj)?.entries?.get(segment)
                    }
                }
            }
        }

        return if (wildcardSeen) {
            VariableValue.Arr(current)
        } else {
            current.firstOrNull() ?: VariableValue.Null
        }
    }

    private fun requireNum(fn: String, args: List<VariableValue>, index: Int): Double {
        val v = args.getOrNull(index)
            ?: throw ExpressionEvaluationException("$fn() missing argument $index")
        return v.asDoubleOrNull()
            ?: throw ExpressionEvaluationException("$fn() argument $index is not a number: ${v.asDisplayString()}")
    }

    private fun requireStr(fn: String, args: List<VariableValue>, index: Int): String {
        val v = args.getOrNull(index)
            ?: throw ExpressionEvaluationException("$fn() missing argument $index")
        return v.asDisplayString()
    }
}
