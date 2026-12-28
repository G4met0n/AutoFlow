package com.meatproxy.autoflow.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meatproxy.autoflow.engine.codec.RiskReport
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.ConstraintNode
import com.meatproxy.autoflow.engine.model.TriggerRole
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.model.VariableScope
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.InstalledAppInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

private val EXPRESSION_CHIPS = listOf(
    "local.", "global.", "trigger.", "sys.battery", "sys.wifi_ssid",
    "upper(", "lower(", "len(", "jsonPath(", "regexExtract(", "nowMs()"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RuleEditorDialog(
    initialRule: AutomationRule?,
    descriptors: List<BlockDescriptor>,
    installedApps: List<InstalledAppInfo> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (AutomationRule) -> Unit
) {
    var name by remember { mutableStateOf(initialRule?.name ?: "New Automation") }
    var description by remember { mutableStateOf(initialRule?.description.orEmpty()) }
    var kind by remember { mutableStateOf(initialRule?.kind ?: AutomationKind.MACRO) }
    var priority by remember { mutableFloatStateOf((initialRule?.priority ?: 0).toFloat()) }
    var restoreOnExit by remember { mutableStateOf(initialRule?.restoreSettingsOnExit ?: true) }

    val triggers = remember { mutableStateListOf<TriggerSpec>().apply { initialRule?.triggers?.let(::addAll) } }
    val actions = remember {
        mutableStateListOf<ActionNode>().apply {
            when (val ast = initialRule?.entryAst) {
                is ActionNode.Sequence -> addAll(ast.nodes)
                null -> Unit
                else -> add(ast)
            }
        }
    }
    val exitActions = remember {
        mutableStateListOf<ActionNode>().apply {
            when (val ast = initialRule?.exitAst) {
                is ActionNode.Sequence -> addAll(ast.nodes)
                null -> Unit
                else -> add(ast)
            }
        }
    }
    val constraints = remember {
        mutableStateListOf<ConstraintNode.Leaf>().apply {
            when (val c = initialRule?.rootConstraint) {
                is ConstraintNode.AllOf -> addAll(c.children.filterIsInstance<ConstraintNode.Leaf>())
                is ConstraintNode.Leaf -> add(c)
                else -> Unit
            }
        }
    }

    var pickerKind by remember { mutableStateOf<BlockKind?>(null) }
    var pickerForExit by remember { mutableStateOf(false) }
    var quickExpr by remember { mutableStateOf("") }
    var pendingTriggerConfig by remember { mutableStateOf<Pair<BlockDescriptor, Int?>?>(null) }
    var pendingActionConfig by remember { mutableStateOf<Triple<BlockDescriptor, Boolean, Int?>?>(null) }
    var pendingConstraintConfig by remember { mutableStateOf<Pair<BlockDescriptor, Int?>?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialRule == null) "Create Automation" else "Edit Automation") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                item {
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Description") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AutomationKind.entries.forEach { k ->
                            FilterChip(
                                selected = kind == k,
                                onClick = { kind = k },
                                label = { Text(k.name) }
                            )
                        }
                    }
                }
                if (kind == AutomationKind.PROFILE) {
                    item {
                        Column {
                            Text("Priority: ${priority.toInt()}", style = MaterialTheme.typography.labelMedium)
                            Slider(value = priority, onValueChange = { priority = it }, valueRange = 0f..100f)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Restore settings on exit", style = MaterialTheme.typography.bodySmall)
                                Switch(checked = restoreOnExit, onCheckedChange = { restoreOnExit = it })
                            }
                        }
                    }
                }

                // MacroDroid-style Color-Coded Cards: Triggers (Coral)
                item {
                    BuilderSectionCard(
                        title = "Triggers (${triggers.size})",
                        accentColor = Color(0xFFEF4444).copy(alpha = 0.14f),
                        onAdd = { pickerKind = BlockKind.TRIGGER_EVENT }
                    ) {
                        triggers.forEachIndexed { idx, t ->
                            val desc = descriptors.firstOrNull { it.typeId == t.typeId }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = { if (desc != null) pendingTriggerConfig = desc to idx },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("${desc?.summarize(t.config) ?: t.typeId} (${t.role.name})", style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton(onClick = { triggers.removeAt(idx) }) { Text("Remove") }
                            }
                        }
                    }
                }

                // Actions / Entry AST (Blue)
                item {
                    BuilderSectionCard(
                        title = if (kind == AutomationKind.PROFILE) "Entry Task (${actions.size})" else "Actions (${actions.size})",
                        accentColor = Color(0xFF0284C7).copy(alpha = 0.14f),
                        onAdd = {
                            pickerForExit = false
                            pickerKind = BlockKind.ACTION
                        }
                    ) {
                        actions.forEachIndexed { idx, node ->
                            AstNodeRow(
                                node = node,
                                descriptors = descriptors,
                                onEdit = {
                                    if (node is ActionNode.InvokeAction) {
                                        descriptors.firstOrNull { it.typeId == node.typeId }?.let { d ->
                                            pendingActionConfig = Triple(d, false, idx)
                                        }
                                    }
                                },
                                onRemove = { actions.removeAt(idx) }
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            AssistChip(
                                onClick = {
                                    actions.add(ActionNode.SetVariable(uid("sv"), VariableScope.LOCAL, "count", "1"))
                                },
                                label = { Text("+ SetVar") }
                            )
                            AssistChip(
                                onClick = {
                                    actions.add(
                                        ActionNode.IfBranch(
                                            uid("if"),
                                            emptyList(),
                                            ActionNode.InvokeAction(uid("lg"), "action.log", buildJsonObject { put("message", "If branch") })
                                        )
                                    )
                                },
                                label = { Text("+ If") }
                            )
                            AssistChip(
                                onClick = {
                                    actions.add(
                                        ActionNode.ForEachLoop(
                                            uid("fe"), "['a','b']", "item", null,
                                            ActionNode.InvokeAction(uid("lg"), "action.log", buildJsonObject { put("message", "{{ item }}") })
                                        )
                                    )
                                },
                                label = { Text("+ ForEach") }
                            )
                        }
                    }
                }

                // Exit Task for Profiles
                if (kind == AutomationKind.PROFILE) {
                    item {
                        BuilderSectionCard(
                            title = "Exit Task (${exitActions.size})",
                            accentColor = Color(0xFF6366F1).copy(alpha = 0.14f),
                            onAdd = {
                                pickerForExit = true
                                pickerKind = BlockKind.ACTION
                            }
                        ) {
                            exitActions.forEachIndexed { idx, node ->
                                AstNodeRow(
                                    node = node,
                                    descriptors = descriptors,
                                    onEdit = {
                                        if (node is ActionNode.InvokeAction) {
                                            descriptors.firstOrNull { it.typeId == node.typeId }?.let { d ->
                                                pendingActionConfig = Triple(d, true, idx)
                                            }
                                        }
                                    },
                                    onRemove = { exitActions.removeAt(idx) }
                                )
                            }
                        }
                    }
                }

                // Constraints (Green)
                item {
                    BuilderSectionCard(
                        title = "Constraints — AND (${constraints.size})",
                        accentColor = Color(0xFF16A34A).copy(alpha = 0.14f),
                        onAdd = { pickerKind = BlockKind.CONSTRAINT }
                    ) {
                        constraints.forEachIndexed { idx, c ->
                            val desc = descriptors.firstOrNull { it.typeId == c.typeId }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = { if (desc != null) pendingConstraintConfig = desc to idx },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(desc?.summarize(c.config) ?: c.typeId, style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton(onClick = { constraints.removeAt(idx) }) { Text("Remove") }
                            }
                        }
                    }
                }

                // Canonical {{ expr }} chip bar
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Expression Helper ({{ expr }})", style = MaterialTheme.typography.labelMedium)
                        OutlinedTextField(
                            value = quickExpr,
                            onValueChange = { quickExpr = it },
                            placeholder = { Text("{{ upper(trigger.title) }}") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            EXPRESSION_CHIPS.forEach { chip ->
                                AssistChip(
                                    onClick = { quickExpr += chip },
                                    label = { Text(chip, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace) }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val now = System.currentTimeMillis()
                val entryAst = if (actions.isEmpty()) ActionNode.StopExecution(uid("stop"))
                else ActionNode.Sequence(uid("seq"), actions.toList())
                val exitAst = if (exitActions.isEmpty()) null else ActionNode.Sequence(uid("exseq"), exitActions.toList())
                val rootConstraint = when (constraints.size) {
                    0 -> null
                    1 -> constraints.first()
                    else -> ConstraintNode.AllOf(constraints.toList())
                }
                onSave(
                    AutomationRule(
                        id = initialRule?.id ?: "rule-${UUID.randomUUID().toString().take(8)}",
                        name = name.ifBlank { "Untitled" },
                        description = description,
                        kind = kind,
                        enabled = initialRule?.enabled ?: true,
                        priority = priority.toInt(),
                        restoreSettingsOnExit = restoreOnExit,
                        triggers = if (triggers.isEmpty()) listOf(TriggerSpec(uid("t"), "trigger.manual")) else triggers.toList(),
                        rootConstraint = rootConstraint,
                        entryAst = entryAst,
                        exitAst = exitAst,
                        createdAtMs = initialRule?.createdAtMs ?: now,
                        updatedAtMs = now
                    )
                )
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )

    pickerKind?.let { activeKind ->
        val filtered = when (activeKind) {
            BlockKind.TRIGGER_EVENT -> descriptors.filter { it.kind == BlockKind.TRIGGER_EVENT || it.kind == BlockKind.TRIGGER_STATE }
            else -> descriptors.filter { it.kind == activeKind }
        }
        AlertDialog(
            onDismissRequest = { pickerKind = null },
            title = { Text("Add ${activeKind.name.replace('_', ' ')}") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(filtered, key = { it.typeId }) { desc ->
                        Card(
                            onClick = {
                                when (activeKind) {
                                    BlockKind.TRIGGER_EVENT, BlockKind.TRIGGER_STATE -> pendingTriggerConfig = desc to null
                                    BlockKind.ACTION -> pendingActionConfig = Triple(desc, pickerForExit, null)
                                    BlockKind.CONSTRAINT -> pendingConstraintConfig = desc to null
                                }
                                pickerKind = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(desc.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                Text("${desc.category} • ${desc.typeId}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickerKind = null }) { Text("Close") } }
        )
    }

    pendingTriggerConfig?.let { (desc, editIdx) ->
        TriggerConfigDialog(
            descriptor = desc,
            initialConfig = editIdx?.let { triggers[it].config } ?: JsonObject(emptyMap()),
            installedApps = installedApps,
            onDismiss = { pendingTriggerConfig = null },
            onConfirm = { cfg ->
                val spec = TriggerSpec(
                    id = editIdx?.let { triggers[it].id } ?: uid("t"),
                    typeId = desc.typeId,
                    role = if (desc.kind == BlockKind.TRIGGER_STATE || kind == AutomationKind.PROFILE) TriggerRole.STATE else TriggerRole.EVENT,
                    config = cfg
                )
                if (editIdx != null) triggers[editIdx] = spec else triggers.add(spec)
                pendingTriggerConfig = null
            }
        )
    }

    pendingActionConfig?.let { (desc, forExit, editIdx) ->
        val list = if (forExit) exitActions else actions
        val initialCfg = editIdx?.let { (list[it] as? ActionNode.InvokeAction)?.config } ?: JsonObject(emptyMap())
        ActionConfigDialog(
            descriptor = desc,
            initialConfig = initialCfg,
            installedApps = installedApps,
            onDismiss = { pendingActionConfig = null },
            onConfirm = { cfg ->
                val node = ActionNode.InvokeAction(
                    id = editIdx?.let { list[it].id } ?: uid("a"),
                    typeId = desc.typeId,
                    config = cfg
                )
                if (editIdx != null) list[editIdx] = node else list.add(node)
                pendingActionConfig = null
            }
        )
    }

    pendingConstraintConfig?.let { (desc, editIdx) ->
        ConstraintConfigDialog(
            descriptor = desc,
            initialConfig = editIdx?.let { constraints[it].config } ?: JsonObject(emptyMap()),
            installedApps = installedApps,
            onDismiss = { pendingConstraintConfig = null },
            onConfirm = { cfg ->
                val leaf = ConstraintNode.Leaf(
                    id = editIdx?.let { constraints[it].id } ?: uid("c"),
                    typeId = desc.typeId,
                    config = cfg
                )
                if (editIdx != null) constraints[editIdx] = leaf else constraints.add(leaf)
                pendingConstraintConfig = null
            }
        )
    }
}

@Composable
private fun BuilderSectionCard(
    title: String,
    accentColor: Color,
    onAdd: () -> Unit,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = accentColor)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onAdd) { Text("+ Add") }
            }
            content()
        }
    }
}

@Composable
private fun AstNodeRow(
    node: ActionNode,
    descriptors: List<BlockDescriptor>,
    onEdit: () -> Unit,
    onRemove: () -> Unit
) {
    val label = when (node) {
        is ActionNode.InvokeAction -> {
            val d = descriptors.firstOrNull { it.typeId == node.typeId }
            d?.summarize(node.config) ?: node.typeId
        }
        is ActionNode.SetVariable -> "SET ${node.scope.name}.${node.name} = ${node.expression}"
        is ActionNode.IfBranch -> "IF (${node.branches.size} branch(es))"
        is ActionNode.ForEachLoop -> "FOR ${node.itemVar} IN ${node.collectionExpr}"
        is ActionNode.WhileLoop -> "WHILE (loop cap ${node.maxIterations})"
        is ActionNode.WaitDuration -> "WAIT ${node.durationExpr} ms"
        is ActionNode.WaitUntil -> "WAIT UNTIL condition"
        is ActionNode.CallSubroutine -> "CALL ${node.targetAutomationId}"
        is ActionNode.ArrayMutate -> "ARRAY ${node.operation} ${node.arrayName}"
        is ActionNode.TryCatch -> "TRY / CATCH (${node.errorVar})"
        else -> node::class.simpleName ?: "Node"
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = onEdit, modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth())
        }
        TextButton(onClick = onRemove) { Text("Remove") }
    }
}

@Composable
fun TemplatesScreen(
    onInstallTemplate: (AutomationRule) -> Unit,
    onExportJson: () -> Unit,
    exportedJson: String?,
    onAnalyzeAndImport: (String) -> RiskReport?,
    pendingImportReport: RiskReport?,
    onConfirmImport: () -> Unit,
    onClearImport: () -> Unit
) {
    var importText by remember { mutableStateOf("") }
    val templates = remember { StarterTemplates.all() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Starter Templates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("All templates install disabled so you can review permissions first.", style = MaterialTheme.typography.bodySmall)
        }
        items(templates, key = { it.id }) { tpl ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(tpl.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("${tpl.kind.name} • ${tpl.category}", style = MaterialTheme.typography.labelSmall)
                        }
                        FilledTonalButton(onClick = { onInstallTemplate(tpl.copy(id = "tpl-${UUID.randomUUID().toString().take(8)}", enabled = false)) }) {
                            Text("Install")
                        }
                    }
                    Text(tpl.description, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Spacer(Modifier.height(6.dp))
            Text("JSON Import / Export", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onExportJson) { Text("Export All (Secrets Redacted)") }
            }
            exportedJson?.let { json ->
                OutlinedTextField(
                    value = json,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Exported JSON") },
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                )
            }
            OutlinedTextField(
                value = importText,
                onValueChange = { importText = it },
                label = { Text("Paste JSON template to audit & import") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
            Button(
                onClick = { onAnalyzeAndImport(importText) },
                enabled = importText.isNotBlank(),
                modifier = Modifier.padding(top = 6.dp)
            ) { Text("Analyze & Import") }
        }
    }

    pendingImportReport?.let { report ->
        AlertDialog(
            onDismissRequest = onClearImport,
            title = { Text("Static Template Risk Audit: ${report.overallLevel.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (report.findings.isEmpty()) {
                        Text("No elevated-risk actions detected. Template will import disabled.")
                    } else {
                        report.findings.forEach { f ->
                            Text("• [${f.level.name}] ${f.code}: ${f.message}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = onConfirmImport) { Text("Import Disabled") } },
            dismissButton = { TextButton(onClick = onClearImport) { Text("Cancel") } }
        )
    }
}

@Composable
fun HealthPermissionsSection(
    accessibilityConnected: Boolean,
    notificationListenerConnected: Boolean,
    isDirectFlavor: Boolean,
    onBootstrapSecureSettings: () -> Unit,
    bootstrapStatus: String?
) {
    val context = LocalContext.current
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Permissions & OEM Battery Health", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

        PermissionCard(
            title = "Accessibility Service",
            status = if (accessibilityConnected) "Connected" else "Off",
            detail = "Required only for App Launch, Volume Key, and AutoInput UI actions. Event masks revert to 0 when idle.",
            actionLabel = "Configure",
            onAction = { showAccessibilityDisclosure = true }
        )
        PermissionCard(
            title = "Notification Listener",
            status = if (notificationListenerConnected) "Bound" else "Unbound",
            detail = "Automatically calls requestUnbind() when no active rule uses notifications.",
            actionLabel = "Open Settings",
            onAction = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        )
        PermissionCard(
            title = "Battery Optimization (${Build.MANUFACTURER})",
            status = "Recommended",
            detail = oemBatteryGuidance(Build.MANUFACTURER),
            actionLabel = "Battery Settings",
            onAction = {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                runCatching { context.startActivity(intent) }
            }
        )
        PermissionCard(
            title = "One-Tap WRITE_SECURE_SETTINGS Bootstrap",
            status = bootstrapStatus ?: "Optional",
            detail = "If Shizuku, Wireless ADB, or Root is active, grants persistent secure settings access surviving reboots.",
            actionLabel = "Bootstrap",
            onAction = onBootstrapSecureSettings
        )
        if (isDirectFlavor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PermissionCard(
                title = "Sideloaded Restricted Settings Guide",
                status = "Direct Build",
                detail = "If Accessibility is greyed out: App Info → ⋮ (More) → Allow restricted settings → confirm lock screen.",
                actionLabel = "App Info",
                onAction = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    runCatching { context.startActivity(intent) }
                }
            )
        }
    }

    // Mandatory Play Store Prominent Disclosure & Affirmative Consent modal
    if (showAccessibilityDisclosure) {
        AlertDialog(
            onDismissRequest = { showAccessibilityDisclosure = false },
            title = { Text("AccessibilityService Disclosure") },
            text = {
                Text(
                    "AutoFlow uses Android's AccessibilityService API only to perform automations you explicitly create: " +
                        "detecting app launches, volume key presses, reading screen text/IDs for UI triggers, and performing " +
                        "clicks, gestures, or text input. AutoFlow never collects, sells, or transmits accessibility data off your device. " +
                        "Tap Agree & Continue to open Android Accessibility settings."
                )
            },
            confirmButton = {
                Button(onClick = {
                    showAccessibilityDisclosure = false
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) { Text("Agree & Continue") }
            },
            dismissButton = {
                TextButton(onClick = { showAccessibilityDisclosure = false }) { Text("Decline") }
            }
        )
    }
}

@Composable
private fun PermissionCard(
    title: String,
    status: String,
    detail: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("$title — $status", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

private fun oemBatteryGuidance(manufacturer: String): String = when (manufacturer.lowercase()) {
    "xiaomi", "redmi", "poco" -> "HyperOS/MIUI: Set Battery saver to 'No restrictions', enable Autostart, and lock AutoFlow in Recents."
    "samsung" -> "One UI: Set Battery to 'Unrestricted' and add AutoFlow to 'Never sleeping apps'."
    "oneplus", "oppo", "realme" -> "ColorOS/OxygenOS: Enable 'Allow background activity' and 'Auto-launch'."
    "vivo", "iqoo" -> "Funtouch/OriginOS: Allow high background power usage and Autostart."
    "huawei", "honor" -> "EMUI/MagicOS: Disable automatic App Launch management and allow run in background."
    else -> "Set AutoFlow battery usage to 'Unrestricted' so Doze alarms and geofences fire reliably."
}

private fun uid(prefix: String): String = "${prefix}_${UUID.randomUUID().toString().take(6)}"
