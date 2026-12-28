package com.meatproxy.autoflow.ui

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AirplanemodeActive
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.NightlightRound
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.ToggleOn
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.meatproxy.autoflow.engine.model.ActionNode
import com.meatproxy.autoflow.engine.model.AutomationKind
import com.meatproxy.autoflow.engine.model.AutomationRule
import com.meatproxy.autoflow.engine.model.BlockKind
import com.meatproxy.autoflow.engine.model.ConstraintNode
import com.meatproxy.autoflow.engine.model.TriggerRole
import com.meatproxy.autoflow.engine.model.TriggerSpec
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.InstalledAppInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

private data class QuickTileSpec(
    val typeId: String,
    val title: String,
    val icon: ImageVector,
    val presetConfig: JsonObject = JsonObject(emptyMap())
)

private val QUICK_SETTINGS_TILES = listOf(
    QuickTileSpec("action.wifi", "Wi-Fi", Icons.Default.Wifi),
    QuickTileSpec("action.bluetooth", "Bluetooth", Icons.Default.Bluetooth),
    QuickTileSpec("action.mobile_data", "Mobile Data", Icons.Default.SignalCellularAlt),
    QuickTileSpec("action.flashlight", "Flashlight", Icons.Default.FlashlightOn),
    QuickTileSpec("action.dnd", "Do Not Disturb", Icons.Default.DoNotDisturbOn),
    QuickTileSpec("action.ringer_mode", "Sound Mode", Icons.Default.Vibration),
    QuickTileSpec("action.rotation", "Auto-Rotate", Icons.Default.ScreenRotation),
    QuickTileSpec("action.battery_saver", "Battery Saver", Icons.Default.BatterySaver),
    QuickTileSpec("action.dark_mode", "Dark Mode", Icons.Default.DarkMode),
    QuickTileSpec("action.brightness", "Brightness", Icons.Default.Brightness6),
    QuickTileSpec("action.volume", "Volume", Icons.Default.VolumeUp),
    QuickTileSpec("action.location_mode", "Location / GPS", Icons.Default.LocationOn),
    QuickTileSpec("action.airplane_mode", "Airplane Mode", Icons.Default.AirplanemodeActive),
    QuickTileSpec("action.nfc", "NFC", Icons.Default.Nfc),
    QuickTileSpec("action.night_light", "Night Light", Icons.Default.NightlightRound),
    QuickTileSpec("action.auto_sync", "Auto-Sync", Icons.Default.Sync),
    QuickTileSpec("action.hotspot", "Hotspot", Icons.Default.WifiTethering),
    QuickTileSpec("action.screen_timeout", "Screen Timeout", Icons.Default.Timer),
    QuickTileSpec("action.lock_screen", "Lock Screen", Icons.Default.Lock),
    QuickTileSpec("action.system_panel", "Panels / Shot", Icons.Default.ViewModule)
)

private val POPULAR_TRIGGER_IDS = listOf(
    "trigger.manual" to Icons.Default.TouchApp,
    "trigger.time" to Icons.Default.AccessTime,
    "trigger.app_launch" to Icons.Default.Apps,
    "trigger.battery" to Icons.Default.BatteryChargingFull,
    "trigger.wifi" to Icons.Default.Wifi,
    "trigger.bluetooth" to Icons.Default.Bluetooth,
    "trigger.headset" to Icons.Default.Headphones,
    "trigger.screen_state" to Icons.Default.PhoneAndroid,
    "trigger.shake" to Icons.Default.Vibration,
    "trigger.notification_received" to Icons.Default.Notifications
)

private val POPULAR_CONSTRAINT_IDS = listOf(
    "constraint.time_window" to Icons.Default.AccessTime,
    "constraint.day_of_week" to Icons.Default.Timer,
    "constraint.battery" to Icons.Default.BatteryChargingFull,
    "constraint.wifi" to Icons.Default.Wifi,
    "constraint.active_app" to Icons.Default.Apps,
    "constraint.screen_state" to Icons.Default.PhoneAndroid,
    "constraint.power_save" to Icons.Default.BatterySaver
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GuidedAutomationBuilder(
    initialRule: AutomationRule?,
    descriptors: List<BlockDescriptor>,
    installedApps: List<InstalledAppInfo>,
    onDismiss: () -> Unit,
    onSwitchToLegacy: () -> Unit,
    onTestRun: (AutomationRule) -> Unit,
    onSave: (AutomationRule) -> Unit
) {
    var step by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf(initialRule?.name.orEmpty()) }
    var nameManuallyEdited by remember { mutableStateOf(initialRule != null) }
    var description by remember { mutableStateOf(initialRule?.description.orEmpty()) }
    var undoWhenEnded by remember { mutableStateOf(initialRule?.kind == AutomationKind.PROFILE && initialRule.restoreSettingsOnExit) }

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
    val constraints = remember {
        mutableStateListOf<ConstraintNode.Leaf>().apply {
            when (val c = initialRule?.rootConstraint) {
                is ConstraintNode.AllOf -> addAll(c.children.filterIsInstance<ConstraintNode.Leaf>())
                is ConstraintNode.Leaf -> add(c)
                else -> Unit
            }
        }
    }

    var showAllTriggers by remember { mutableStateOf(false) }
    var showAdvancedActions by remember { mutableStateOf(false) }

    var pendingTriggerDesc by remember { mutableStateOf<Pair<BlockDescriptor, Int?>?>(null) }
    var pendingActionDesc by remember { mutableStateOf<Triple<BlockDescriptor, JsonObject, Int?>?>(null) }
    var pendingConstraintDesc by remember { mutableStateOf<Pair<BlockDescriptor, Int?>?>(null) }
    var pendingWaitIndex by remember { mutableStateOf<Int?>(null) }
    var showWaitDialog by remember { mutableStateOf(false) }

    fun buildRule(forceEnabled: Boolean = initialRule?.enabled ?: true): AutomationRule {
        val now = System.currentTimeMillis()
        val finalTriggers = if (triggers.isEmpty()) listOf(TriggerSpec(uid("t"), "trigger.manual")) else triggers.toList()
        val hasStateTrigger = finalTriggers.any { it.role == TriggerRole.STATE }
        val kind = if (undoWhenEnded && hasStateTrigger) AutomationKind.PROFILE else (initialRule?.kind ?: AutomationKind.MACRO)
        val entryAst = if (actions.isEmpty()) ActionNode.StopExecution(uid("stop"))
        else ActionNode.Sequence(uid("seq"), actions.toList())
        val rootConstraint = when (constraints.size) {
            0 -> null
            1 -> constraints.first()
            else -> ConstraintNode.AllOf(constraints.toList())
        }
        val autoName = buildPlainEnglishTitle(finalTriggers, actions, descriptors)
        return AutomationRule(
            id = initialRule?.id ?: "rule-${UUID.randomUUID().toString().take(8)}",
            name = name.ifBlank { autoName },
            description = description,
            kind = kind,
            enabled = forceEnabled,
            priority = initialRule?.priority ?: 0,
            restoreSettingsOnExit = undoWhenEnded,
            triggers = finalTriggers,
            rootConstraint = rootConstraint,
            entryAst = entryAst,
            exitAst = initialRule?.exitAst,
            createdAtMs = initialRule?.createdAtMs ?: now,
            updatedAtMs = now
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close") }
                    },
                    title = {
                        Column {
                            Text(
                                when (step) {
                                    0 -> "Step 1 of 4 • When"
                                    1 -> "Step 2 of 4 • Do"
                                    2 -> "Step 3 of 4 • Only If"
                                    else -> "Step 4 of 4 • Review"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                when (step) {
                                    0 -> "Choose what starts this automation"
                                    1 -> "Pick Quick Settings, apps, or alerts"
                                    2 -> "Optional conditions"
                                    else -> "Check summary and save"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = {
                        TextButton(onClick = onSwitchToLegacy) { Text("Legacy") }
                    }
                )
            },
            bottomBar = {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (step > 0) {
                            OutlinedButton(onClick = { step-- }, modifier = Modifier.weight(1f)) {
                                Text("Back")
                            }
                        }
                        when {
                            step < 3 -> Button(
                                onClick = {
                                    if (step == 2 && !nameManuallyEdited && name.isBlank()) {
                                        name = buildPlainEnglishTitle(triggers, actions, descriptors)
                                    }
                                    step++
                                },
                                enabled = when (step) {
                                    1 -> actions.isNotEmpty()
                                    else -> true
                                },
                                modifier = Modifier.weight(1.6f)
                            ) {
                                Text(if (step == 2 && constraints.isEmpty()) "Skip to Review" else "Next")
                            }
                            else -> {
                                OutlinedButton(
                                    onClick = { onTestRun(buildRule()) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                                    Text("Test")
                                }
                                Button(
                                    onClick = { onSave(buildRule()) },
                                    modifier = Modifier.weight(1.4f)
                                ) { Text("Save") }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                LinearProgressIndicator(
                    progress = { (step + 1) / 4f },
                    modifier = Modifier.fillMaxWidth()
                )

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (step) {
                        0 -> {
                            if (triggers.isNotEmpty()) {
                                item {
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                                    ) {
                                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text("Selected triggers (${triggers.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                            triggers.forEachIndexed { idx, t ->
                                                val desc = descriptors.firstOrNull { it.typeId == t.typeId }
                                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                    TextButton(onClick = { if (desc != null) pendingTriggerDesc = desc to idx }) {
                                                        Text(desc?.summarize(t.config) ?: t.typeId)
                                                    }
                                                    IconButton(onClick = { triggers.removeAt(idx) }) { Icon(Icons.Default.Delete, "Remove") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            item {
                                Text("Popular Triggers", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            }
                            val popularDescs = POPULAR_TRIGGER_IDS.mapNotNull { (id, icon) ->
                                descriptors.firstOrNull { it.typeId == id }?.let { it to icon }
                            }
                            items(popularDescs.chunked(2)) { pair ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    pair.forEach { (desc, icon) ->
                                        GuidedChoiceTile(
                                            title = desc.displayName,
                                            subtitle = desc.category,
                                            icon = icon,
                                            accent = Color(0xFFEF4444).copy(alpha = 0.10f),
                                            modifier = Modifier.weight(1f),
                                            onClick = { pendingTriggerDesc = desc to null }
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                            item {
                                TextButton(onClick = { showAllTriggers = !showAllTriggers }) {
                                    Text(if (showAllTriggers) "Hide Advanced Triggers" else "Show All Triggers")
                                }
                            }
                            if (showAllTriggers) {
                                val popularIds = POPULAR_TRIGGER_IDS.map { it.first }.toSet()
                                val more = descriptors.filter {
                                    (it.kind == BlockKind.TRIGGER_EVENT || it.kind == BlockKind.TRIGGER_STATE) &&
                                        it.typeId !in popularIds
                                }
                                items(more, key = { it.typeId }) { desc ->
                                    Card(onClick = { pendingTriggerDesc = desc to null }, modifier = Modifier.fillMaxWidth()) {
                                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Icon(Icons.Default.ToggleOn, null, tint = MaterialTheme.colorScheme.primary)
                                            Column {
                                                Text(desc.displayName, style = MaterialTheme.typography.titleSmall)
                                                Text(desc.category, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            if (actions.isNotEmpty()) {
                                item {
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f))
                                    ) {
                                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text("Actions in order (${actions.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                            actions.forEachIndexed { idx, node ->
                                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                    TextButton(
                                                        modifier = Modifier.weight(1f),
                                                        onClick = {
                                                            when (node) {
                                                                is ActionNode.InvokeAction -> {
                                                                    val d = descriptors.firstOrNull { it.typeId == node.typeId }
                                                                    if (d != null) pendingActionDesc = Triple(d, node.config, idx)
                                                                }
                                                                is ActionNode.WaitDuration -> {
                                                                    pendingWaitIndex = idx
                                                                    showWaitDialog = true
                                                                }
                                                                else -> Unit
                                                            }
                                                        }
                                                    ) {
                                                        Text("${idx + 1}. ${friendlyActionLabel(node, descriptors)}", modifier = Modifier.fillMaxWidth())
                                                    }
                                                    if (idx > 0) {
                                                        IconButton(onClick = {
                                                            val item = actions.removeAt(idx)
                                                            actions.add(idx - 1, item)
                                                        }) { Icon(Icons.Default.ArrowUpward, "Move up", modifier = Modifier.size(18.dp)) }
                                                    }
                                                    if (idx < actions.lastIndex) {
                                                        IconButton(onClick = {
                                                            val item = actions.removeAt(idx)
                                                            actions.add(idx + 1, item)
                                                        }) { Icon(Icons.Default.ArrowDownward, "Move down", modifier = Modifier.size(18.dp)) }
                                                    }
                                                    IconButton(onClick = { actions.removeAt(idx) }) { Icon(Icons.Default.Delete, "Remove", modifier = Modifier.size(18.dp)) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            item {
                                Text("Quick Settings Toggles", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            }
                            items(QUICK_SETTINGS_TILES.chunked(2)) { pair ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    pair.forEach { tile ->
                                        val desc = descriptors.firstOrNull { it.typeId == tile.typeId }
                                        GuidedChoiceTile(
                                            title = tile.title,
                                            subtitle = "On / Off / Toggle",
                                            icon = tile.icon,
                                            accent = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                            modifier = Modifier.weight(1f),
                                            onClick = { if (desc != null) pendingActionDesc = Triple(desc, tile.presetConfig, null) }
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }

                            item {
                                Text("Apps", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            }
                            item {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    descriptors.firstOrNull { it.typeId == "action.launch_app" }?.let { desc ->
                                        GuidedChoiceTile(
                                            title = "Launch App",
                                            subtitle = "Pick installed app",
                                            icon = Icons.Default.OpenInNew,
                                            accent = Color(0xFF0EA5E9).copy(alpha = 0.14f),
                                            modifier = Modifier.weight(1f),
                                            onClick = { pendingActionDesc = Triple(desc, buildJsonObject { put("mode", "launch") }, null) }
                                        )
                                    }
                                    descriptors.firstOrNull { it.typeId == "action.launch_app" }?.let { desc ->
                                        GuidedChoiceTile(
                                            title = "Open App Info",
                                            subtitle = "App settings page",
                                            icon = Icons.Default.Apps,
                                            accent = Color(0xFF0EA5E9).copy(alpha = 0.14f),
                                            modifier = Modifier.weight(1f),
                                            onClick = { pendingActionDesc = Triple(desc, buildJsonObject { put("mode", "app_info") }, null) }
                                        )
                                    }
                                }
                            }
                            item {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    descriptors.firstOrNull { it.typeId == "action.force_stop" }?.let { desc ->
                                        GuidedChoiceTile(
                                            title = "Force-Stop App",
                                            subtitle = "Shizuku / Root",
                                            icon = Icons.Default.StopCircle,
                                            accent = Color(0xFFF97316).copy(alpha = 0.14f),
                                            modifier = Modifier.weight(1f),
                                            onClick = { pendingActionDesc = Triple(desc, JsonObject(emptyMap()), null) }
                                        )
                                    }
                                    descriptors.firstOrNull { it.typeId == "action.app_state" }?.let { desc ->
                                        GuidedChoiceTile(
                                            title = "Enable / Disable App",
                                            subtitle = "Freeze / unfreeze",
                                            icon = Icons.Default.PowerSettingsNew,
                                            accent = Color(0xFFF97316).copy(alpha = 0.14f),
                                            modifier = Modifier.weight(1f),
                                            onClick = { pendingActionDesc = Triple(desc, buildJsonObject { put("mode", "disable") }, null) }
                                        )
                                    }
                                }
                            }

                            item {
                                Text("Alerts, Media & Delay", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            }
                            item {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    descriptors.firstOrNull { it.typeId == "action.notify" }?.let { desc ->
                                        GuidedChoiceTile("Notification", "Show alert", Icons.Default.Notifications, Color(0xFF8B5CF6).copy(alpha = 0.12f), Modifier.weight(1f)) {
                                            pendingActionDesc = Triple(desc, JsonObject(emptyMap()), null)
                                        }
                                    }
                                    descriptors.firstOrNull { it.typeId == "action.tts" }?.let { desc ->
                                        GuidedChoiceTile("Speak Text", "Text to speech", Icons.Default.RecordVoiceOver, Color(0xFF8B5CF6).copy(alpha = 0.12f), Modifier.weight(1f)) {
                                            pendingActionDesc = Triple(desc, JsonObject(emptyMap()), null)
                                        }
                                    }
                                }
                            }
                            item {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    descriptors.firstOrNull { it.typeId == "action.media_control" }?.let { desc ->
                                        GuidedChoiceTile("Media Control", "Play / Pause / Next", Icons.Default.MusicNote, Color(0xFF8B5CF6).copy(alpha = 0.12f), Modifier.weight(1f)) {
                                            pendingActionDesc = Triple(desc, JsonObject(emptyMap()), null)
                                        }
                                    }
                                    GuidedChoiceTile("Wait / Delay", "Pause between steps", Icons.Default.HourglassTop, Color(0xFF8B5CF6).copy(alpha = 0.12f), Modifier.weight(1f)) {
                                        pendingWaitIndex = null
                                        showWaitDialog = true
                                    }
                                }
                            }

                            item {
                                TextButton(onClick = { showAdvancedActions = !showAdvancedActions }) {
                                    Text(if (showAdvancedActions) "Hide Advanced Actions" else "More / Advanced Actions (HTTP, Shell, UI, Plugins)")
                                }
                            }
                            if (showAdvancedActions) {
                                val shownIds = QUICK_SETTINGS_TILES.map { it.typeId }.toSet() +
                                    setOf("action.launch_app", "action.force_stop", "action.app_state", "action.notify", "action.tts", "action.media_control")
                                val extra = descriptors.filter { it.kind == BlockKind.ACTION && it.typeId !in shownIds }
                                items(extra, key = { it.typeId }) { desc ->
                                    Card(onClick = { pendingActionDesc = Triple(desc, JsonObject(emptyMap()), null) }, modifier = Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(12.dp)) {
                                            Text(desc.displayName, style = MaterialTheme.typography.titleSmall)
                                            Text(desc.category, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }

                        2 -> {
                            item {
                                Text(
                                    "Only run when these conditions are true (optional — tap Next to skip):",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            if (constraints.isNotEmpty()) {
                                item {
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = Color(0xFF16A34A).copy(alpha = 0.14f))
                                    ) {
                                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text("Conditions (${constraints.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                            constraints.forEachIndexed { idx, c ->
                                                val desc = descriptors.firstOrNull { it.typeId == c.typeId }
                                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                    TextButton(onClick = { if (desc != null) pendingConstraintDesc = desc to idx }) {
                                                        Text(desc?.summarize(c.config) ?: c.typeId)
                                                    }
                                                    IconButton(onClick = { constraints.removeAt(idx) }) { Icon(Icons.Default.Delete, "Remove") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            val condPairs = POPULAR_CONSTRAINT_IDS.mapNotNull { (id, icon) ->
                                descriptors.firstOrNull { it.typeId == id }?.let { it to icon }
                            }
                            items(condPairs.chunked(2)) { pair ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    pair.forEach { (desc, icon) ->
                                        GuidedChoiceTile(
                                            title = desc.displayName,
                                            subtitle = desc.category,
                                            icon = icon,
                                            accent = Color(0xFF16A34A).copy(alpha = 0.10f),
                                            modifier = Modifier.weight(1f),
                                            onClick = { pendingConstraintDesc = desc to null }
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }

                        else -> {
                            val previewRule = buildRule()
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                                ) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Summary", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            buildPlainEnglishSummary(previewRule, descriptors),
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                }
                            }
                            item {
                                OutlinedTextField(
                                    value = name,
                                    onValueChange = {
                                        name = it
                                        nameManuallyEdited = true
                                    },
                                    label = { Text("Automation Name") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            item {
                                OutlinedTextField(
                                    value = description,
                                    onValueChange = { description = it },
                                    label = { Text("Notes (optional)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (triggers.any { it.role == TriggerRole.STATE }) {
                                item {
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text("Undo changes when trigger ends", style = MaterialTheme.typography.titleSmall)
                                                Text("Automatically restores volume, brightness, DND, rotation, and sound mode.", style = MaterialTheme.typography.bodySmall)
                                            }
                                            Switch(checked = undoWhenEnded, onCheckedChange = { undoWhenEnded = it })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingTriggerDesc?.let { (desc, editIdx) ->
        TriggerConfigDialog(
            descriptor = desc,
            initialConfig = editIdx?.let { triggers[it].config } ?: JsonObject(emptyMap()),
            installedApps = installedApps,
            onDismiss = { pendingTriggerDesc = null },
            onConfirm = { cfg ->
                val spec = TriggerSpec(
                    id = editIdx?.let { triggers[it].id } ?: uid("t"),
                    typeId = desc.typeId,
                    role = if (desc.kind == BlockKind.TRIGGER_STATE) TriggerRole.STATE else TriggerRole.EVENT,
                    config = cfg
                )
                if (editIdx != null) triggers[editIdx] = spec else triggers.add(spec)
                pendingTriggerDesc = null
            }
        )
    }

    pendingActionDesc?.let { (desc, cfg, editIdx) ->
        ActionConfigDialog(
            descriptor = desc,
            initialConfig = cfg,
            installedApps = installedApps,
            onDismiss = { pendingActionDesc = null },
            onConfirm = { updatedCfg ->
                val node = ActionNode.InvokeAction(
                    id = editIdx?.let { actions[it].id } ?: uid("a"),
                    typeId = desc.typeId,
                    config = updatedCfg
                )
                if (editIdx != null) actions[editIdx] = node else actions.add(node)
                pendingActionDesc = null
            }
        )
    }

    pendingConstraintDesc?.let { (desc, editIdx) ->
        ConstraintConfigDialog(
            descriptor = desc,
            initialConfig = editIdx?.let { constraints[it].config } ?: JsonObject(emptyMap()),
            installedApps = installedApps,
            onDismiss = { pendingConstraintDesc = null },
            onConfirm = { cfg ->
                val leaf = ConstraintNode.Leaf(
                    id = editIdx?.let { constraints[it].id } ?: uid("c"),
                    typeId = desc.typeId,
                    config = cfg
                )
                if (editIdx != null) constraints[editIdx] = leaf else constraints.add(leaf)
                pendingConstraintDesc = null
            }
        )
    }

    if (showWaitDialog) {
        val currentSec = pendingWaitIndex?.let { idx ->
            (actions[idx] as? ActionNode.WaitDuration)?.durationExpr?.toLongOrNull()?.div(1000L)?.toInt()
        } ?: 5
        WaitDurationDialog(
            initialSeconds = currentSec,
            onDismiss = { showWaitDialog = false; pendingWaitIndex = null },
            onConfirm = { durationMs ->
                val node = ActionNode.WaitDuration(
                    id = pendingWaitIndex?.let { actions[it].id } ?: uid("w"),
                    durationExpr = durationMs.toString()
                )
                val idx = pendingWaitIndex
                if (idx != null) actions[idx] = node else actions.add(node)
                showWaitDialog = false
                pendingWaitIndex = null
            }
        )
    }
}

@Composable
private fun GuidedChoiceTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = accent)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurface)
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

fun friendlyActionLabel(node: ActionNode, descriptors: List<BlockDescriptor>): String = when (node) {
    is ActionNode.InvokeAction -> descriptors.firstOrNull { it.typeId == node.typeId }?.summarize(node.config) ?: node.typeId
    is ActionNode.WaitDuration -> {
        val ms = node.durationExpr.toLongOrNull()
        if (ms != null) "Wait ${ms / 1000}s" else "Wait ${node.durationExpr} ms"
    }
    is ActionNode.SetVariable -> "Set ${node.name} = ${node.expression}"
    is ActionNode.IfBranch -> "If condition (${node.branches.size} branch)"
    is ActionNode.ForEachLoop -> "Repeat for each ${node.itemVar}"
    is ActionNode.WhileLoop -> "Repeat while condition"
    is ActionNode.CallSubroutine -> "Run subroutine ${node.targetAutomationId}"
    is ActionNode.TryCatch -> "Try / Catch"
    else -> node::class.simpleName ?: "Step"
}

fun buildPlainEnglishSummary(rule: AutomationRule, descriptors: List<BlockDescriptor>): String {
    val whenText = rule.triggers.joinToString(" or ") { t ->
        descriptors.firstOrNull { it.typeId == t.typeId }?.summarize(t.config) ?: t.typeId
    }.ifBlank { "Manually triggered" }

    val actionNodes = when (val ast = rule.entryAst) {
        is ActionNode.Sequence -> ast.nodes
        is ActionNode.StopExecution -> emptyList()
        else -> listOf(ast)
    }
    val doText = actionNodes.take(3).joinToString(", ") { friendlyActionLabel(it, descriptors) } +
        if (actionNodes.size > 3) " +${actionNodes.size - 3} more" else ""

    val condNodes = when (val c = rule.rootConstraint) {
        is ConstraintNode.AllOf -> c.children.filterIsInstance<ConstraintNode.Leaf>()
        is ConstraintNode.Leaf -> listOf(c)
        else -> emptyList()
    }
    val ifText = if (condNodes.isEmpty()) "" else {
        " • Only if " + condNodes.joinToString(" & ") { c ->
            descriptors.firstOrNull { it.typeId == c.typeId }?.summarize(c.config) ?: c.typeId
        }
    }
    return "When $whenText → Do ${doText.ifBlank { "nothing yet" }}$ifText"
}

private fun buildPlainEnglishTitle(
    triggers: List<TriggerSpec>,
    actions: List<ActionNode>,
    descriptors: List<BlockDescriptor>
): String {
    val t = triggers.firstOrNull()?.let { descriptors.firstOrNull { d -> d.typeId == it.typeId }?.summarize(it.config) }
    val a = actions.firstOrNull()?.let { friendlyActionLabel(it, descriptors) }
    return when {
        t != null && a != null -> "$t → $a"
        a != null -> a
        t != null -> t
        else -> "New Automation"
    }
}

private fun uid(prefix: String): String = "${prefix}_${UUID.randomUUID().toString().take(6)}"
