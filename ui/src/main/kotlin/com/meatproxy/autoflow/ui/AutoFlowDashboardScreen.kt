package com.meatproxy.autoflow.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meatproxy.autoflow.engine.model.ActiveResourcePlan
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.UiMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoFlowDashboardScreen(
    isDirectFlavor: Boolean = false,
    viewModel: AutoFlowDashboardViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by remember { mutableIntStateOf(0) }
    var editingRule by remember { mutableStateOf<AutomationRule?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (selectedTab) {
                            0 -> "AutoFlow"
                            1 -> "Templates & Import"
                            2 -> "Logs, Vars & Debug"
                            else -> "Health & Profiler"
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )
        },
        floatingActionButton = {
            if (selectedTab == 0) {
                if (state.uiMode == UiMode.GUIDED) {
                    ExtendedFloatingActionButton(
                        onClick = {
                            editingRule = null
                            showEditor = true
                        },
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        text = { Text("New Automation") }
                    )
                } else {
                    FloatingActionButton(
                        onClick = {
                            editingRule = null
                            showEditor = true
                        }
                    ) { Icon(Icons.Default.Add, contentDescription = "Create automation") }
                }
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Tune, null) },
                    label = { Text(if (state.uiMode == UiMode.GUIDED) "Automations" else "Rules") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.AutoAwesome, null) },
                    label = { Text("Templates") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.BugReport, null) },
                    label = { Text("Debug") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.HealthAndSafety, null) },
                    label = { Text("Health") }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (selectedTab) {
                0 -> AutomationsListTab(
                    uiMode = state.uiMode,
                    plan = state.resourcePlan,
                    rules = state.rules,
                    descriptors = state.descriptors,
                    onOpenTemplates = { selectedTab = 1 },
                    onCreateNew = { editingRule = null; showEditor = true },
                    onCreateSample = viewModel::createAndRunSampleMacro,
                    onEdit = { rule -> editingRule = rule; showEditor = true },
                    onToggle = viewModel::toggleRule,
                    onRun = viewModel::runRule,
                    onDelete = viewModel::deleteRule
                )
                1 -> TemplatesScreen(
                    onInstallTemplate = { tpl -> viewModel.saveRule(tpl); selectedTab = 0 },
                    onExportJson = viewModel::exportAllJson,
                    exportedJson = state.exportedJson,
                    onAnalyzeAndImport = viewModel::analyzeAndStageImport,
                    pendingImportReport = state.pendingImportReport,
                    onConfirmImport = { viewModel.confirmImport(); selectedTab = 0 },
                    onClearImport = viewModel::clearImport
                )
                2 -> LogsAndDebugScreen(
                    rules = state.rules,
                    recentRuns = state.recentRuns,
                    selectedRunSteps = state.selectedRunSteps,
                    onSelectRun = viewModel::selectRun,
                    variables = state.variables,
                    onSaveVariable = viewModel::saveVariable,
                    onDeleteVariable = viewModel::deleteVariable,
                    debugSnapshot = state.debugSnapshot,
                    onToggleBreakpoint = viewModel::toggleBreakpoint,
                    breakpoints = state.breakpoints,
                    onStartDebug = viewModel::startDebug,
                    onDebugCommand = viewModel::sendDebugCommand
                )
                3 -> HealthAndProfilerScreen(
                    plan = state.resourcePlan,
                    rollups = state.rollups,
                    privilegeDiagnostics = state.privilegeDiagnostics,
                    installedPlugins = state.installedPlugins,
                    onRefreshPlugins = viewModel::refreshInstalledPlugins,
                    accessibilityConnected = state.accessibilityConnected,
                    notificationListenerConnected = state.notificationListenerConnected,
                    isDirectFlavor = isDirectFlavor,
                    onBootstrapSecureSettings = viewModel::bootstrapSecureSettings,
                    bootstrapStatus = state.bootstrapStatus
                )
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            currentMode = state.uiMode,
            isDirectFlavor = isDirectFlavor,
            onSelectMode = { mode -> viewModel.setUiMode(mode) },
            onOpenPermissions = { selectedTab = 3 },
            onDismiss = { showSettings = false }
        )
    }

    if (showEditor) {
        if (state.uiMode == UiMode.GUIDED) {
            GuidedAutomationBuilder(
                initialRule = editingRule,
                descriptors = state.descriptors,
                installedApps = state.installedApps,
                onDismiss = { showEditor = false },
                onSwitchToLegacy = { viewModel.setUiMode(UiMode.LEGACY) },
                onTestRun = { rule -> viewModel.runRule(rule) },
                onSave = { rule ->
                    viewModel.saveRule(rule)
                    showEditor = false
                }
            )
        } else {
            RuleEditorDialog(
                initialRule = editingRule,
                descriptors = state.descriptors,
                installedApps = state.installedApps,
                onDismiss = { showEditor = false },
                onSave = { rule ->
                    viewModel.saveRule(rule)
                    showEditor = false
                }
            )
        }
    }
}

@Composable
private fun AutomationsListTab(
    uiMode: UiMode,
    plan: ActiveResourcePlan,
    rules: List<AutomationRule>,
    descriptors: List<BlockDescriptor>,
    onOpenTemplates: () -> Unit,
    onCreateNew: () -> Unit,
    onCreateSample: () -> Unit,
    onEdit: (AutomationRule) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onRun: (AutomationRule) -> Unit,
    onDelete: (String) -> Unit
) {
    var filterKind by remember { mutableStateOf<AutomationKind?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    val enabledCount = rules.count { it.enabled }

    val filtered = rules.filter { r ->
        (filterKind == null || r.kind == filterKind) &&
            (searchQuery.isBlank() || r.name.contains(searchQuery, ignoreCase = true) || r.description.contains(searchQuery, ignoreCase = true))
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            if (uiMode == UiMode.GUIDED) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (enabledCount > 0) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (enabledCount > 0) "$enabledCount automation(s) active"
                            else "AutoFlow is ready",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            if (plan.requiresForegroundService) "Monitoring active triggers efficiently."
                            else "Zero background battery drain while idle.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (plan.requiresForegroundService) MaterialTheme.colorScheme.tertiaryContainer
                        else MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (plan.requiresForegroundService) "FGS: ACTIVE (${plan.fgsReasons.size} monitor(s))"
                            else "FGS: STOPPED (0 idle drain)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Acc mask: 0x${plan.accessibilityPlan.eventTypesMask.toString(16)} • NLS: ${if (plan.needsNotificationListener) "ON" else "UNBOUND"} • Blocks: ${descriptors.size}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(if (uiMode == UiMode.GUIDED) "Search your automations..." else "Search macros, profiles, subroutines...")
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (uiMode == UiMode.LEGACY) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = filterKind == null, onClick = { filterKind = null }, label = { Text("All") })
                    FilterChip(selected = filterKind == AutomationKind.MACRO, onClick = { filterKind = AutomationKind.MACRO }, label = { Text("Macros") })
                    FilterChip(selected = filterKind == AutomationKind.PROFILE, onClick = { filterKind = AutomationKind.PROFILE }, label = { Text("Profiles") })
                    FilterChip(selected = filterKind == AutomationKind.SUBROUTINE, onClick = { filterKind = AutomationKind.SUBROUTINE }, label = { Text("Subs") })
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (uiMode == UiMode.GUIDED) {
                                "No automations yet. Create one step by step with Quick Settings toggles and app shortcuts, or start from a template."
                            } else {
                                "No automations match. Tap '+' to build one, visit Templates, or run a sample macro."
                            }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (uiMode == UiMode.GUIDED) {
                                FilledTonalButton(onClick = onCreateNew) {
                                    Icon(Icons.Default.Add, null)
                                    Text("Create Guided")
                                }
                                TextButton(onClick = onOpenTemplates) {
                                    Text("Browse Templates")
                                }
                            } else {
                                FilledTonalButton(onClick = onCreateSample) {
                                    Icon(Icons.Default.PlayArrow, null)
                                    Text("Create & Run Sample")
                                }
                            }
                        }
                    }
                }
            }
        } else {
            items(filtered, key = { it.id }) { rule ->
                Card(onClick = { onEdit(rule) }, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(rule.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            if (uiMode == UiMode.GUIDED) {
                                Text(
                                    buildPlainEnglishSummary(rule, descriptors),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    "${rule.kind.name} • ${rule.triggers.size} trigger(s) • P${rule.priority}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                if (rule.description.isNotBlank()) {
                                    Text(rule.description, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onRun(rule) }) { Text("Run") }
                            IconButton(onClick = { onDelete(rule.id) }) { Icon(Icons.Default.Delete, "Delete") }
                            Switch(checked = rule.enabled, onCheckedChange = { onToggle(rule.id, it) })
                        }
                    }
                }
            }
        }
    }
}
