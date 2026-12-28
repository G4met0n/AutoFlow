package com.meatproxy.autoflow.engine.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Strongly-typed immutable runtime value stored in variables, arrays, objects,
 * trigger payloads, and expression evaluation results.
 */
@Serializable
sealed interface VariableValue {

    @Serializable
    @SerialName("null")
    data object Null : VariableValue

    @Serializable
    @SerialName("bool")
    data class Bool(val value: Boolean) : VariableValue

    @Serializable
    @SerialName("int")
    data class IntVal(val value: Long) : VariableValue

    @Serializable
    @SerialName("double")
    data class DoubleVal(val value: Double) : VariableValue

    @Serializable
    @SerialName("str")
    data class Str(val value: String) : VariableValue

    @Serializable
    @SerialName("arr")
    data class Arr(val items: List<VariableValue>) : VariableValue

    @Serializable
    @SerialName("obj")
    data class Obj(val entries: Map<String, VariableValue>) : VariableValue

    val typeName: String
        get() = when (this) {
            Null -> "null"
            is Bool -> "bool"
            is IntVal -> "int"
            is DoubleVal -> "double"
            is Str -> "string"
            is Arr -> "array"
            is Obj -> "object"
        }

    fun asBool(): Boolean = when (this) {
        Null -> false
        is Bool -> value
        is IntVal -> value != 0L
        is DoubleVal -> value != 0.0 && !value.isNaN()
        is Str -> value.isNotEmpty() && !value.equals("false", ignoreCase = true) && value != "0"
        is Arr -> items.isNotEmpty()
        is Obj -> entries.isNotEmpty()
    }

    fun asDoubleOrNull(): Double? = when (this) {
        Null -> null
        is Bool -> if (value) 1.0 else 0.0
        is IntVal -> value.toDouble()
        is DoubleVal -> value
        is Str -> value.trim().toDoubleOrNull()
        is Arr, is Obj -> null
    }

    fun asLongOrNull(): Long? = when (this) {
        Null -> null
        is Bool -> if (value) 1L else 0L
        is IntVal -> value
        is DoubleVal -> if (value.isFinite()) value.toLong() else null
        is Str -> {
            val trimmed = value.trim()
            trimmed.toLongOrNull() ?: trimmed.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
        }
        is Arr, is Obj -> null
    }

    fun asDisplayString(): String = when (this) {
        Null -> ""
        is Bool -> value.toString()
        is IntVal -> value.toString()
        is DoubleVal -> {
            if (value.isFinite() && value == kotlin.math.floor(value) && kotlin.math.abs(value) < 1e15) {
                value.toLong().toString()
            } else {
                value.toString()
            }
        }
        is Str -> value
        is Arr -> toJsonElement().toString()
        is Obj -> toJsonElement().toString()
    }

    fun toJsonElement(): JsonElement = when (this) {
        Null -> JsonNull
        is Bool -> JsonPrimitive(value)
        is IntVal -> JsonPrimitive(value)
        is DoubleVal -> if (value.isFinite()) JsonPrimitive(value) else JsonNull
        is Str -> JsonPrimitive(value)
        is Arr -> JsonArray(items.map { it.toJsonElement() })
        is Obj -> JsonObject(entries.mapValues { (_, v) -> v.toJsonElement() })
    }

    fun structuralEquals(other: VariableValue): Boolean = when {
        this is Null && other is Null -> true
        this is Bool && other is Bool -> this.value == other.value
        this is IntVal && other is IntVal -> this.value == other.value
        this is DoubleVal && other is DoubleVal -> this.value == other.value
        this is IntVal && other is DoubleVal -> this.value.toDouble() == other.value
        this is DoubleVal && other is IntVal -> this.value == other.value.toDouble()
        this is Str && other is Str -> this.value == other.value
        this is Arr && other is Arr ->
            this.items.size == other.items.size &&
                this.items.indices.all { i -> this.items[i].structuralEquals(other.items[i]) }
        this is Obj && other is Obj ->
            this.entries.size == other.entries.size &&
                this.entries.all { (k, v) ->
                    val ov = other.entries[k]
                    ov != null && v.structuralEquals(ov)
                }
        else -> false
    }

    companion object {
        fun fromJsonElement(element: JsonElement?): VariableValue = when (element) {
            null, JsonNull -> Null
            is JsonPrimitive -> {
                if (element.isString) {
                    Str(element.content)
                } else {
                    element.booleanOrNull?.let(::Bool)
                        ?: element.longOrNull?.let(::IntVal)
                        ?: element.doubleOrNull?.let(::DoubleVal)
                        ?: Str(element.content)
                }
            }
            is JsonArray -> Arr(element.map { fromJsonElement(it) })
            is JsonObject -> Obj(element.mapValues { (_, v) -> fromJsonElement(v) })
        }

        fun fromNumber(number: Double): VariableValue =
            if (number.isFinite() && number == kotlin.math.floor(number) &&
                number >= Long.MIN_VALUE.toDouble() && number <= Long.MAX_VALUE.toDouble() &&
                kotlin.math.abs(number) < 9.007199254740992e15
            ) {
                IntVal(number.toLong())
            } else {
                DoubleVal(number)
            }
    }
}

/**
 * Pairs a [VariableValue] with a secret taint flag so derived values inherit taint
 * and are redacted from logs, UI previews, and exported JSON templates.
 */
data class TrackedValue(
    val value: VariableValue,
    val isSecret: Boolean = false
) {
    companion object {
        val NULL = TrackedValue(VariableValue.Null, isSecret = false)
        const val REDACTED = "[REDACTED]"
    }
}
