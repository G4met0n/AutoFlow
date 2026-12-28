package com.meatproxy.autoflow.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meatproxy.autoflow.engine.model.ActiveResourcePlan
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.ExecutionRunRecord
import com.meatproxy.autoflow.engine.model.ExecutionStepRecord
import com.meatproxy.autoflow.engine.model.VariableEntry
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.runtime.DebugCommand
import com.meatproxy.autoflow.engine.runtime.DebugSnapshot
import com.meatproxy.autoflow.engine.spi.TelemetryRollupRecord
import com.meatproxy.autoflow.privilege.ProviderDiagnostic

@Composable
fun LogsAndDebugScreen(
    rules: List<AutomationRule>,
    recentRuns: List<ExecutionRunRecord>,
    selectedRunSteps: List<ExecutionStepRecord>,
    onSelectRun: (String) -> Unit,
    variables: List<VariableEntry>,
    onSaveVariable: (VariableScope, String, String, Boolean) -> Unit,
    onDeleteVariable: (VariableScope, String, String) -> Unit,
    debugSnapshot: DebugSnapshot?,
    onToggleBreakpoint: (String, Boolean) -> Unit,
    breakpoints: Set<String>,
    onStartDebug: (AutomationRule, String) -> Unit,
    onDebugCommand: (DebugCommand) -> Unit
) {
    var subTab by remember { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = subTab) {
            Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("Logs") })
            Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("Variables") })
            Tab(selected = subTab == 2, onClick = { subTab = 2 }, text = { Text("Debugger") })
        }

        when (subTab) {
            0 -> ExecutionLogTab(recentRuns, selectedRunSteps, onSelectRun)
            1 -> VariableInspectorTab(variables, onSaveVariable, onDeleteVariable)
            2 -> InteractiveDebuggerTab(rules, debugSnapshot, breakpoints, onToggleBreakpoint, onStartDebug, onDebugCommand)
        }
    }
}

@Composable
private fun ExecutionLogTab(
    runs: List<ExecutionRunRecord>,
    selectedSteps: List<ExecutionStepRecord>,
    onSelectRun: (String) -> Unit
) {
    var expandedRunId by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (runs.isEmpty()) {
            item { Text("No execution history yet.", style = MaterialTheme.typography.bodyMedium) }
        }
        items(runs, key = { it.runId }) { run ->
            val isExpanded = expandedRunId == run.runId
            Card(
                onClick = {
                    expandedRunId = if (isExpanded) null else run.runId
                    if (!isExpanded) onSelectRun(run.runId)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(run.status.name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text("${run.durationMs}ms • wl=${run.wakeLockMs}ms • cpu=${run.cpuTimeMs}ms", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                    Text("rule=${run.automationId} trigger=${run.triggerTypeId}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    run.errorMessage?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (isExpanded && selectedSteps.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        selectedSteps.forEach { step ->
                            Text(
                                "  └ [${step.status.name}] ${step.actionTypeId} (${step.durationMs}ms): ${step.outputSummary}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VariableInspectorTab(
    variables: List<VariableEntry>,
    onSave: (VariableScope, String, String, Boolean) -> Unit,
    onDelete: (VariableScope, String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var valueText by remember { mutableStateOf("") }
    var isSecret by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Add / Update Global Variable", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = valueText, onValueChange = { valueText = it }, label = { Text("Value") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = isSecret, onCheckedChange = { isSecret = it })
                            Text(" Encrypt in SecretsVault", style = MaterialTheme.typography.bodySmall)
                        }
                        Button(
                            enabled = name.isNotBlank(),
                            onClick = {
                                onSave(VariableScope.GLOBAL, name.trim(), valueText, isSecret)
                                name = ""
                                valueText = ""
                                isSecret = false
                            }
                        ) { Text("Save") }
                    }
                }
            }
        }
        items(variables, key = { "${it.scope}:${it.ownerId}:${it.name}" }) { entry ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${entry.scope.name.lowercase()}.${entry.name}${if (entry.isSecret) " 🔒" else ""}",
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            if (entry.isSecret) "[REDACTED]" else entry.value.asDisplayString(),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    TextButton(onClick = { onDelete(entry.scope, entry.ownerId, entry.name) }) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
private fun InteractiveDebuggerTab(
    rules: List<AutomationRule>,
    snapshot: DebugSnapshot?,
    breakpoints: Set<String>,
    onToggleBreakpoint: (String, Boolean) -> Unit,
    onStartDebug: (AutomationRule, String) -> Unit,
    onDebugCommand: (DebugCommand) -> Unit
) {
    var selectedRuleId by remember(rules) { mutableStateOf(rules.firstOrNull()?.id) }
    var mockPayload by remember { mutableStateOf("""{"battery": 42, "title": "Test"}""") }
    val selectedRule = rules.firstOrNull { it.id == selectedRuleId }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Text("Mock Trigger Payload JSON", style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(
                value = mockPayload,
                onValueChange = { mockPayload = it },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rules.take(4).forEach { r ->
                    FilterChip(selected = r.id == selectedRuleId, onClick = { selectedRuleId = r.id }, label = { Text(r.name.take(12)) })
                }
            }
            Spacer(Modifier.height(6.dp))
            if (selectedRule != null) {
                Button(onClick = { onStartDebug(selectedRule, mockPayload) }) {
                    Text("Launch Paused Debug Run")
                }
            }
        }

        if (snapshot != null) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (snapshot.paused) "PAUSED at ${snapshot.nodeId} (${snapshot.nodeKind}) • depth=${snapshot.callDepth}"
                            else "Last node ${snapshot.nodeId}: ${snapshot.lastStatus?.name ?: ""}",
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = FontFamily.Monospace
                        )
                        if (snapshot.locals.isNotEmpty()) {
                            Text("Locals: ${snapshot.locals}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                        if (snapshot.paused) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilledTonalButton(onClick = { onDebugCommand(DebugCommand.STEP_INTO) }) { Text("Step Into") }
                                FilledTonalButton(onClick = { onDebugCommand(DebugCommand.STEP_OVER) }) { Text("Step Over") }
                                Button(onClick = { onDebugCommand(DebugCommand.RESUME) }) { Text("Resume") }
                                OutlinedButton(onClick = { onDebugCommand(DebugCommand.ABORT) }) { Text("Abort") }
                            }
                        }
                    }
                }
            }
        }

        if (selectedRule != null) {
            item { Text("Breakpoints (Entry AST)", style = MaterialTheme.typography.labelLarge) }
            val nodeIds = collectNodeIds(selectedRule.entryAst)
            items(nodeIds, key = { it.first }) { (nodeId, label) ->
                val enabled = nodeId in breakpoints
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("$nodeId ($label)", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        Switch(checked = enabled, onCheckedChange = { onToggleBreakpoint(nodeId, it) })
                    }
                }
            }
        }
    }
}

private fun collectNodeIds(node: com.meatproxy.autoflow.engine.model.ActionNode): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    out.add(node.id to (node::class.simpleName ?: "Node"))
    when (node) {
        is com.meatproxy.autoflow.engine.model.ActionNode.Sequence -> node.nodes.forEach { out.addAll(collectNodeIds(it)) }
        is com.meatproxy.autoflow.engine.model.ActionNode.IfBranch -> {
            node.branches.forEach { out.addAll(collectNodeIds(it.body)) }
            node.elseBranch?.let { out.addAll(collectNodeIds(it)) }
        }
        is com.meatproxy.autoflow.engine.model.ActionNode.ForEachLoop -> out.addAll(collectNodeIds(node.body))
        is com.meatproxy.autoflow.engine.model.ActionNode.WhileLoop -> out.addAll(collectNodeIds(node.body))
        is com.meatproxy.autoflow.engine.model.ActionNode.TryCatch -> {
            out.addAll(collectNodeIds(node.tryBody))
            out.addAll(collectNodeIds(node.catchBody))
        }
        else -> Unit
    }
    return out
}

@Composable
fun HealthAndProfilerScreen(
    plan: ActiveResourcePlan,
    rollups: List<TelemetryRollupRecord>,
    privilegeDiagnostics: List<ProviderDiagnostic>,
    installedPlugins: List<com.meatproxy.autoflow.engine.spi.TaskerPluginInfo>,
    onRefreshPlugins: () -> Unit,
    accessibilityConnected: Boolean,
    notificationListenerConnected: Boolean,
    isDirectFlavor: Boolean,
    onBootstrapSecureSettings: () -> Unit,
    bootstrapStatus: String?
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (plan.requiresForegroundService) MaterialTheme.colorScheme.tertiaryContainer
                    else MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Live OS Component Audit", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (plan.requiresForegroundService) "Foreground Service: RUNNING (${plan.fgsTypeFlags.joinToString()})"
                        else "Foreground Service: STOPPED (0 idle drain)",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (plan.fgsReasons.isNotEmpty()) {
                        plan.fgsReasons.forEach {
                            Text("  • ${it.automationName}: ${it.reason}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text(
                        "Accessibility mask: 0x${plan.accessibilityPlan.eventTypesMask.toString(16)} • pkgs=${plan.accessibilityPlan.watchedPackages ?: "ALL"}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        "NLS: ${if (plan.needsNotificationListener) "REQUIRED" else "UNBOUND"} • Manifest receivers: ${plan.enabledManifestComponents.size} • Sensors: ${plan.activeSensorTypes.size} • Geofences: ${plan.geofenceTriggerIds.size} • Alarms: ${plan.scheduledTriggerIds.size}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        "Privilege tiers: ${privilegeDiagnostics.joinToString { "${it.tier.name}:${if (it.available) "OK" else "OFF"}" }}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        item {
            Text("Battery & Performance Leaderboard", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        val grouped = rollups.groupBy { it.automationId }.map { (id, items) ->
            TelemetrySummary(
                automationId = id,
                wakeups = items.sumOf { it.wakeupCount },
                runs = items.sumOf { it.executionCount },
                durationMs = items.sumOf { it.totalDurationMs },
                wakeLockMs = items.sumOf { it.totalWakeLockMs },
                cpuMs = items.sumOf { it.totalCpuMs },
                errors = items.sumOf { it.errorCount }
            )
        }.sortedByDescending { it.wakeLockMs }

        if (grouped.isEmpty()) {
            item { Text("No telemetry rollups recorded yet. Run a macro to see WakeLock & CPU metrics.", style = MaterialTheme.typography.bodySmall) }
        } else {
            items(grouped, key = { it.automationId }) { stats ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(stats.automationId, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                        Text(
                            "wakeups=${stats.wakeups} • runs=${stats.runs} • dur=${stats.durationMs}ms • wl=${stats.wakeLockMs}ms • cpu=${stats.cpuMs}ms • errs=${stats.errors}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Installed Locale / Tasker Plugins (${installedPlugins.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        OutlinedButton(onClick = onRefreshPlugins) { Text("Refresh") }
                    }
                    if (installedPlugins.isEmpty()) {
                        Text("No third-party Locale/Tasker plugins detected.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        installedPlugins.forEach { plugin ->
                            Text(
                                "• [${plugin.kind.name}] ${plugin.label} (${plugin.packageName})",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        item {
            HealthPermissionsSection(
                accessibilityConnected = accessibilityConnected,
                notificationListenerConnected = notificationListenerConnected,
                isDirectFlavor = isDirectFlavor,
                onBootstrapSecureSettings = onBootstrapSecureSettings,
                bootstrapStatus = bootstrapStatus
            )
        }
    }
}

private data class TelemetrySummary(
    val automationId: String,
    val wakeups: Int,
    val runs: Int,
    val durationMs: Long,
    val wakeLockMs: Long,
    val cpuMs: Long,
    val errors: Int
)
