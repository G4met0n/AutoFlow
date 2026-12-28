package com.meatproxy.autoflow.engine.codec

import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.AutomationRule

enum class RiskLevel(val rank: Int) {
    LOW(0),
    MEDIUM(1),
    HIGH(2),
    CRITICAL(3)
}

data class RiskFinding(
    val level: RiskLevel,
    val code: String,
    val nodeId: String,
    val message: String
)

data class RiskReport(
    val overallLevel: RiskLevel,
    val findings: List<RiskFinding>
)

/**
 * Static analyzer run before enabling imported third-party automation templates.
 */
class TemplateRiskAnalyzer {

    fun analyze(rules: List<AutomationRule>): RiskReport {
        val findings = ArrayList<RiskFinding>()

        for (rule in rules) {
            val readsSensitiveTrigger = rule.triggers.any { t ->
                t.typeId.contains("notification") ||
                    t.typeId.contains("ui_content") ||
                    t.typeId.contains("screen_content")
            }

            for (trigger in rule.triggers) {
                if (trigger.typeId.contains("ui_") || trigger.typeId.contains("accessibility")) {
                    val pkg = trigger.config["packages"] ?: trigger.config["packageName"]
                    if (pkg == null || pkg.toString().contains("\"*\"") || pkg.toString().isBlank()) {
                        findings.add(
                            RiskFinding(
                                level = RiskLevel.MEDIUM,
                                code = "WILDCARD_UI_TRIGGER",
                                nodeId = trigger.id,
                                message = "Rule '${rule.name}' observes UI events across all apps (battery & privacy impact)."
                            )
                        )
                    }
                }
            }

            val leaves = ArrayList<ActionNode.InvokeAction>()
            collectLeaves(rule.entryAst, leaves)
            rule.exitAst?.let { collectLeaves(it, leaves) }

            for (leaf in leaves) {
                val type = leaf.typeId
                val configStr = leaf.config.toString()
                when {
                    type.contains("shell") -> findings.add(
                        RiskFinding(
                            level = RiskLevel.CRITICAL,
                            code = "SHELL_EXECUTION",
                            nodeId = leaf.id,
                            message = "Rule '${rule.name}' executes shell commands."
                        )
                    )
                    type.contains("http") && readsSensitiveTrigger && configStr.contains("trigger.") -> findings.add(
                        RiskFinding(
                            level = RiskLevel.CRITICAL,
                            code = "SENSITIVE_EXFILTRATION",
                            nodeId = leaf.id,
                            message = "Rule '${rule.name}' sends trigger payload from notification/screen events over HTTP."
                        )
                    )
                    type.contains("ui_click") || type.contains("ui_input") || type.contains("ui_gesture") -> findings.add(
                        RiskFinding(
                            level = RiskLevel.HIGH,
                            code = "UI_AUTOMATION",
                            nodeId = leaf.id,
                            message = "Rule '${rule.name}' performs automated UI clicks/typing via Accessibility."
                        )
                    )
                    type.contains("force_stop") -> findings.add(
                        RiskFinding(
                            level = RiskLevel.MEDIUM,
                            code = "FORCE_STOP_APP",
                            nodeId = leaf.id,
                            message = "Rule '${rule.name}' force-stops other applications."
                        )
                    )
                    type.contains("file_delete") -> findings.add(
                        RiskFinding(
                            level = RiskLevel.HIGH,
                            code = "FILE_DELETE",
                            nodeId = leaf.id,
                            message = "Rule '${rule.name}' deletes files from storage."
                        )
                    )
                }
            }
        }

        val overall = findings.maxOfOrNull { it.level } ?: RiskLevel.LOW
        return RiskReport(overallLevel = overall, findings = findings)
    }

    private fun collectLeaves(node: ActionNode, out: MutableList<ActionNode.InvokeAction>) {
        when (node) {
            is ActionNode.InvokeAction -> out.add(node)
            is ActionNode.Sequence -> node.nodes.forEach { collectLeaves(it, out) }
            is ActionNode.IfBranch -> {
                node.branches.forEach { collectLeaves(it.body, out) }
                node.elseBranch?.let { collectLeaves(it, out) }
            }
            is ActionNode.ForEachLoop -> collectLeaves(node.body, out)
            is ActionNode.WhileLoop -> collectLeaves(node.body, out)
            is ActionNode.TryCatch -> {
                collectLeaves(node.tryBody, out)
                collectLeaves(node.catchBody, out)
            }
            else -> Unit
        }
    }
}
