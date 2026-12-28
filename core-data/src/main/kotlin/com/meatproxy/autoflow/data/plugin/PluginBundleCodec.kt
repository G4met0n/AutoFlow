package com.meatproxy.autoflow.data.plugin

import android.os.BadParcelableException
import android.os.Bundle
import android.os.Parcel
import android.util.Base64
import com.meatproxy.autoflow.engine.model.VariableValue
import com.meatproxy.autoflow.engine.plugin.TaskerPluginContract
import java.util.regex.Pattern

/**
 * Safe marshalling codec for opaque third-party Locale / Tasker plugin [Bundle]s.
 * Enforces [TaskerPluginContract.MAX_BUNDLE_BYTES] (512 KB), recycles every [Parcel]
 * in `finally`, and tolerates custom/unknown parcelables cleanly.
 */
object PluginBundleCodec {
    private val TASKER_VAR_PATTERN: Pattern = Pattern.compile("%([A-Za-z_][A-Za-z0-9_]*)")

    fun encode(bundle: Bundle): String {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(bundle)
            val bytes = parcel.marshall()
            require(bytes.size <= TaskerPluginContract.MAX_BUNDLE_BYTES) {
                "Plugin bundle exceeds max size (${bytes.size} > ${TaskerPluginContract.MAX_BUNDLE_BYTES} bytes)"
            }
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } finally {
            parcel.recycle()
        }
    }

    fun decode(base64: String): Bundle {
        if (base64.isBlank()) return Bundle()
        val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull() ?: return Bundle()
        require(bytes.size <= TaskerPluginContract.MAX_BUNDLE_BYTES) {
            "Encoded plugin bundle exceeds max size (${bytes.size} > ${TaskerPluginContract.MAX_BUNDLE_BYTES} bytes)"
        }
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            val bundle = parcel.readBundle(PluginBundleCodec::class.java.classLoader) ?: Bundle()
            bundle.classLoader = PluginBundleCodec::class.java.classLoader
            bundle
        } catch (_: BadParcelableException) {
            Bundle()
        } catch (_: RuntimeException) {
            Bundle()
        } finally {
            parcel.recycle()
        }
    }

    /**
     * Converts a Tasker `EXTRA_VARS_BUNDLE` into typed AutoFlow [VariableValue] entries,
     * stripping a leading `%` if supplied by the plugin.
     */
    @Suppress("DEPRECATION")
    fun extractVariablesFromBundle(varsBundle: Bundle?): Map<String, VariableValue> {
        if (varsBundle == null) return emptyMap()
        val out = LinkedHashMap<String, VariableValue>()
        for (rawKey in runCatching { varsBundle.keySet() }.getOrDefault(emptySet())) {
            val cleanKey = rawKey.removePrefix("%").trim()
            if (cleanKey.isEmpty()) continue
            val value = runCatching { varsBundle.get(rawKey) }.getOrNull() ?: continue
            out[cleanKey] = toVariableValue(value)
        }
        return out
    }

    private fun toVariableValue(value: Any?): VariableValue = when (value) {
        null -> VariableValue.Null
        is VariableValue -> value
        is Boolean -> VariableValue.Bool(value)
        is Byte -> VariableValue.IntVal(value.toLong())
        is Short -> VariableValue.IntVal(value.toLong())
        is Int -> VariableValue.IntVal(value.toLong())
        is Long -> VariableValue.IntVal(value)
        is Float -> VariableValue.DoubleVal(value.toDouble())
        is Double -> VariableValue.DoubleVal(value)
        is CharSequence -> VariableValue.Str(value.toString())
        is Array<*> -> VariableValue.Arr(value.map { toVariableValue(it) })
        is List<*> -> VariableValue.Arr(value.map { toVariableValue(it) })
        is IntArray -> VariableValue.Arr(value.map { VariableValue.IntVal(it.toLong()) })
        is LongArray -> VariableValue.Arr(value.map { VariableValue.IntVal(it) })
        is DoubleArray -> VariableValue.Arr(value.map { VariableValue.DoubleVal(it) })
        is BooleanArray -> VariableValue.Arr(value.map { VariableValue.Bool(it) })
        is Bundle -> VariableValue.Obj(extractVariablesFromBundle(value))
        else -> VariableValue.Str(value.toString())
    }

    /**
     * Clones [bundle] and replaces `%varName` placeholders inside keys listed in
     * [TaskerPluginContract.EXTRA_VARIABLE_REPLACE_KEYS] (space-separated).
     *
     * @param resolveVar returns `(resolvedValueOrNull, isSecret)`.
     * @return `(updatedBundle, containsSecret)`.
     */
    @Suppress("DEPRECATION")
    fun replaceTaskerVariables(
        bundle: Bundle,
        postProcess: ((String) -> Pair<String, Boolean>)? = null,
        resolveVar: (String) -> Pair<String?, Boolean>
    ): Pair<Bundle, Boolean> {
        val copy = Bundle(bundle)
        val replaceKeysSpec = copy.getString(TaskerPluginContract.EXTRA_VARIABLE_REPLACE_KEYS)
            ?.trim()
            .orEmpty()
        if (replaceKeysSpec.isEmpty()) return copy to false

        var anySecret = false
        val keys = replaceKeysSpec.split(Regex("\\s+")).filter { it.isNotBlank() }
        for (key in keys) {
            val raw = runCatching { copy.get(key) }.getOrNull()
            if (raw is String) {
                val (replaced, secret) = substituteTaskerTokens(raw, resolveVar)
                if (secret) anySecret = true
                val (finalText, postSecret) = postProcess?.invoke(replaced) ?: (replaced to false)
                if (postSecret) anySecret = true
                copy.putString(key, finalText)
            } else if (raw is Array<*> && raw.all { it is String }) {
                val updated = raw.map { entry ->
                    val (replaced, secret) = substituteTaskerTokens(entry as String, resolveVar)
                    if (secret) anySecret = true
                    val (finalText, postSecret) = postProcess?.invoke(replaced) ?: (replaced to false)
                    if (postSecret) anySecret = true
                    finalText
                }.toTypedArray()
                copy.putStringArray(key, updated)
            }
        }
        return copy to anySecret
    }

    private fun substituteTaskerTokens(
        input: String,
        resolveVar: (String) -> Pair<String?, Boolean>
    ): Pair<String, Boolean> {
        val matcher = TASKER_VAR_PATTERN.matcher(input)
        val sb = StringBuffer()
        var secret = false
        while (matcher.find()) {
            val name = matcher.group(1) ?: continue
            val (resolved, isSec) = resolveVar(name)
            if (resolved != null) {
                if (isSec) secret = true
                matcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(resolved))
            } else {
                matcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(matcher.group(0)!!))
            }
        }
        matcher.appendTail(sb)
        return sb.toString() to secret
    }
}
