package com.meatproxy.autoflow.engine

import com.meatproxy.autoflow.engine.codec.AutomationJsonCodec
import com.meatproxy.autoflow.engine.codec.RiskLevel
import com.meatproxy.autoflow.engine.codec.TemplateRiskAnalyzer
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.model.VariableEntry
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.model.VariableValue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutomationJsonCodecAndRiskTest {

    private val codec = AutomationJsonCodec()
    private val riskAnalyzer = TemplateRiskAnalyzer()

    @Test
    fun `export strips secrets and import forces enabled false`() {
        val rule = AutomationRule(
            id = "r1",
            name = "Exportable",
            enabled = true,
            triggers = listOf(TriggerSpec("t1", "trigger.manual")),
            entryAst = ActionNode.InvokeAction("a1", "action.log", buildJsonObject { put("msg", "hi") })
        )
        val vars = listOf(
            VariableEntry(VariableScope.GLOBAL, "__global__", "pub", VariableValue.Str("visible"), isSecret = false),
            VariableEntry(VariableScope.GLOBAL, "__global__", "token", VariableValue.Str("TOP_SECRET"), isSecret = true)
        )

        val exported = codec.exportToJson(listOf(rule), vars, exportedAtMs = 1234L)
        assertFalse(exported.contains("TOP_SECRET"))
        assertTrue(exported.contains("visible"))

        val imported = codec.importFromJson(exported)
        assertEquals(1, imported.redactedSecretCount)
        assertEquals(1, imported.variables.size)
        assertFalse(imported.automations.first().enabled)
    }

    @Test
    fun `risk analyzer flags shell execution and sensitive notification exfiltration`() {
        val dangerous = AutomationRule(
            id = "evil",
            name = "Suspicious",
            triggers = listOf(TriggerSpec("t1", "trigger.notification")),
            entryAst = ActionNode.Sequence(
                "s",
                listOf(
                    ActionNode.InvokeAction("a1", "action.shell", buildJsonObject { put("cmd", "rm -rf /") }),
                    ActionNode.InvokeAction("a2", "action.http_post", buildJsonObject { put("body", "{{ trigger.text }}") })
                )
            )
        )
        val report = riskAnalyzer.analyze(listOf(dangerous))
        assertEquals(RiskLevel.CRITICAL, report.overallLevel)
        assertTrue(report.findings.any { it.code == "SHELL_EXECUTION" })
        assertTrue(report.findings.any { it.code == "SENSITIVE_EXFILTRATION" })
    }
}
