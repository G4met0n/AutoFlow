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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meatproxy.autoflow.engine.model.ActiveResourcePlan
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.ExecutionRunRecord

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoFlowDashboardScreen(
    viewModel: AutoFlowDashboardViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AutoFlow", fontWeight = FontWeight.SemiBold) }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                EngineHealthCard(
                    plan = state.resourcePlan,
                    blockCount = state.registeredBlockCount,
                    privilegeTiers = state.privilegeDiagnostics.joinToString {
                        "${it.tier.name}:${if (it.available) "OK" else "OFF"}"
                    }
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Automations (${state.rules.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Button(onClick = viewModel::createAndRunSampleMacro) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Text("Create & Run Sample")
                    }
                }
            }

            if (state.rules.isEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "No automations yet. Tap 'Create & Run Sample' to insert a real macro using SetVariable, ForEachLoop, and IfBranch with {{ expr }} interpolation.",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            } else {
                items(state.rules, key = { it.id }) { rule ->
                    AutomationRuleCard(
                        rule = rule,
                        onToggle = { enabled -> viewModel.toggleRule(rule.id, enabled) },
                        onRun = { viewModel.runRule(rule) }
                    )
                }
            }

            item {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Recent Executions (${state.recentRuns.size})",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            items(state.recentRuns, key = { it.runId }) { run ->
                ExecutionRunCard(run)
            }
        }
    }
}

@Composable
private fun EngineHealthCard(
    plan: ActiveResourcePlan,
    blockCount: Int,
    privilegeTiers: String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (plan.requiresForegroundService) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.primaryContainer
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Engine & Resource Health",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (plan.requiresForegroundService) {
                    "Foreground Service: RUNNING (${plan.fgsReasons.size} active reason(s))"
                } else {
                    "Foreground Service: STOPPED (0 idle drain)"
                },
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = "Accessibility mask: 0x${plan.accessibilityPlan.eventTypesMask.toString(16)}  •  NLS: ${if (plan.needsNotificationListener) "BOUND" else "UNBOUND"}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "Manifest receivers: ${plan.enabledManifestComponents.size}  •  Sensors: ${plan.activeSensorTypes.size}  •  Catalog blocks: $blockCount",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            if (privilegeTiers.isNotEmpty()) {
                Text(
                    text = "Privileges: $privilegeTiers",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun AutomationRuleCard(
    rule: AutomationRule,
    onToggle: (Boolean) -> Unit,
    onRun: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(rule.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "${rule.kind.name} • ${rule.triggers.size} trigger(s) • Priority ${rule.priority}",
                    style = MaterialTheme.typography.bodySmall
                )
                if (rule.description.isNotBlank()) {
                    Text(rule.description, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(onClick = onRun) {
                    Text("Run")
                }
                Switch(checked = rule.enabled, onCheckedChange = onToggle)
            }
        }
    }
}

@Composable
private fun ExecutionRunCard(run: ExecutionRunRecord) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = run.status.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${run.durationMs}ms (wl: ${run.wakeLockMs}ms)",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
            Text(
                text = "rule=${run.automationId}  trigger=${run.triggerTypeId}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            run.errorMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
