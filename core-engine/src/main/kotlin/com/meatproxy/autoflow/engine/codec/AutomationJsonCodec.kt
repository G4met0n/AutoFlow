package com.meatproxy.autoflow.engine.codec

import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.VariableEntry
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.model.VariableValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ExportedVariable(
    val scope: VariableScope,
    val name: String,
    val value: VariableValue
)

@Serializable
data class AutomationExportEnvelope(
    val schemaVersion: Int = AutomationRule.CURRENT_SCHEMA_VERSION,
    val exportedAtMs: Long,
    val automations: List<AutomationRule>,
    val variables: List<ExportedVariable> = emptyList(),
    val redactedSecretCount: Int = 0
)

/**
 * Versioned JSON import/export codec that strips secret variables on export
 * and forces imported automations to `enabled = false` until user review.
 */
class AutomationJsonCodec(
    private val json: Json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "kind"
    }
) {
    fun exportToJson(
        automations: List<AutomationRule>,
        variables: List<VariableEntry> = emptyList(),
        exportedAtMs: Long
    ): String {
        val nonSecrets = variables.filter { !it.isSecret }.map {
            ExportedVariable(scope = it.scope, name = it.name, value = it.value)
        }
        val secretCount = variables.count { it.isSecret }
        val envelope = AutomationExportEnvelope(
            schemaVersion = AutomationRule.CURRENT_SCHEMA_VERSION,
            exportedAtMs = exportedAtMs,
            automations = automations,
            variables = nonSecrets,
            redactedSecretCount = secretCount
        )
        return json.encodeToString(envelope)
    }

    fun importFromJson(rawJson: String): AutomationExportEnvelope {
        val decoded = json.decodeFromString<AutomationExportEnvelope>(rawJson)
        val safeAutomations = decoded.automations.map { rule ->
            rule.copy(enabled = false)
        }
        return decoded.copy(automations = safeAutomations)
    }
}
