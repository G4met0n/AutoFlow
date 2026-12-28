package com.meatproxy.autoflow.ui

import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.meatproxy.autoflow.engine.spi.BlockDescriptor
import com.meatproxy.autoflow.engine.spi.InstalledAppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private val QUICK_TOGGLE_TYPES = setOf(
    "action.wifi", "action.bluetooth", "action.mobile_data",
    "action.location_mode", "action.airplane_mode", "action.rotation",
    "action.battery_saver", "action.nfc", "action.night_light", "action.auto_sync"
)

@Composable
fun AppIconImage(packageName: String?, size: Dp = 36.dp) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null, packageName) {
        value = if (packageName.isNullOrBlank()) null else withContext(Dispatchers.IO) {
            runCatching {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                drawable.toBitmap(96, 96).asImageBitmap()
            }.getOrNull()
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(bitmap = bmp, contentDescription = null, modifier = Modifier.size(size))
    } else {
        Icon(
            Icons.Default.Apps,
            contentDescription = null,
            modifier = Modifier.size(size),
            tint = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
fun InstalledAppPickerDialog(
    installedApps: List<InstalledAppInfo>,
    title: String = "Select an App",
    onDismiss: () -> Unit,
    onSelect: (packageName: String, appLabel: String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(true) }
    var manualMode by remember { mutableStateOf(false) }
    var manualPkg by remember { mutableStateOf("") }

    val filtered = remember(installedApps, query, showSystem) {
        installedApps.filter { app ->
            (showSystem || !app.isSystemApp) &&
                (query.isBlank() ||
                    app.label.contains(query, ignoreCase = true) ||
                    app.packageName.contains(query, ignoreCase = true))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (manualMode) {
                    OutlinedTextField(
                        value = manualPkg,
                        onValueChange = { manualPkg = it },
                        label = { Text("Package Name") },
                        placeholder = { Text("com.spotify.music") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(onClick = { manualMode = false }) {
                        Text("Back to App List")
                    }
                } else {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        placeholder = { Text("Search apps...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = showSystem,
                            onClick = { showSystem = !showSystem },
                            label = { Text(if (showSystem) "All Apps" else "User Apps") }
                        )
                        TextButton(onClick = { manualMode = true }) {
                            Text("Enter Manually")
                        }
                    }
                    if (filtered.isEmpty()) {
                        Text(
                            "No matching apps found. Try searching differently or tap 'Enter Manually'.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filtered, key = { it.packageName }) { app ->
                                Card(
                                    onClick = { onSelect(app.packageName, app.label) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        AppIconImage(app.packageName, size = 34.dp)
                                        Column(Modifier.weight(1f)) {
                                            Text(app.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                            Text(
                                                app.packageName,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (manualMode) {
                Button(
                    enabled = manualPkg.isNotBlank(),
                    onClick = { onSelect(manualPkg.trim(), manualPkg.trim()) }
                ) { Text("Select") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun AppSelectorField(
    packageName: String,
    appLabel: String,
    installedApps: List<InstalledAppInfo>,
    optional: Boolean = false,
    onPicked: (pkg: String, label: String) -> Unit,
    onClear: (() -> Unit)? = null
) {
    var showPicker by remember { mutableStateOf(false) }
    Card(
        onClick = { showPicker = true },
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AppIconImage(packageName.takeIf(String::isNotBlank), size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        appLabel.isNotBlank() -> appLabel
                        packageName.isNotBlank() -> packageName
                        optional -> "Any app (tap to filter)"
                        else -> "Tap to choose an app"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                if (packageName.isNotBlank()) {
                    Text(
                        packageName,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
            if (optional && packageName.isNotBlank() && onClear != null) {
                TextButton(onClick = onClear) { Text("Clear") }
            } else {
                Text("Pick", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    if (showPicker) {
        InstalledAppPickerDialog(
            installedApps = installedApps,
            onDismiss = { showPicker = false },
            onSelect = { pkg, lbl ->
                onPicked(pkg, lbl)
                showPicker = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActionConfigDialog(
    descriptor: BlockDescriptor,
    initialConfig: JsonObject,
    installedApps: List<InstalledAppInfo>,
    onDismiss: () -> Unit,
    onConfirm: (JsonObject) -> Unit
) {
    val typeId = descriptor.typeId
    var mode by remember {
        mutableStateOf(
            initialConfig["mode"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["state"]?.jsonPrimitive?.contentOrNull
                ?: when {
                    typeId in QUICK_TOGGLE_TYPES -> {
                        val legacyBool = initialConfig["enabled"]?.jsonPrimitive?.booleanOrNull
                            ?: initialConfig["autoRotate"]?.jsonPrimitive?.booleanOrNull
                        when (legacyBool) {
                            true -> "on"
                            false -> "off"
                            null -> "toggle"
                        }
                    }
                    typeId == "action.flashlight" -> "toggle"
                    typeId == "action.dnd" -> "priority"
                    typeId == "action.ringer_mode" -> "vibrate"
                    typeId == "action.dark_mode" -> "toggle"
                    typeId == "action.hotspot" -> "open_settings"
                    typeId == "action.launch_app" -> "launch"
                    typeId == "action.app_state" -> "disable"
                    else -> ""
                }
        )
    }
    var pkg by remember { mutableStateOf(initialConfig["packageName"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
    var appLabel by remember { mutableStateOf(initialConfig["appLabel"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
    var stream by remember { mutableStateOf(initialConfig["stream"]?.jsonPrimitive?.contentOrNull ?: "media") }
    var percent by remember { mutableFloatStateOf((initialConfig["percent"]?.jsonPrimitive?.intOrNull ?: 50).toFloat()) }
    var autoBrightness by remember { mutableStateOf(initialConfig["auto"]?.jsonPrimitive?.booleanOrNull == true) }
    var seconds by remember { mutableIntStateOf(initialConfig["seconds"]?.jsonPrimitive?.intOrNull ?: 60) }
    var panel by remember { mutableStateOf(initialConfig["panel"]?.jsonPrimitive?.contentOrNull ?: "quick_settings") }
    var mediaCmd by remember { mutableStateOf(initialConfig["command"]?.jsonPrimitive?.contentOrNull ?: "play_pause") }
    var titleText by remember { mutableStateOf(initialConfig["title"]?.jsonPrimitive?.contentOrNull ?: "AutoFlow") }
    var bodyText by remember {
        mutableStateOf(
            initialConfig["body"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["message"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["text"]?.jsonPrimitive?.contentOrNull
                ?: ""
        )
    }
    var urlOrHost by remember {
        mutableStateOf(
            initialConfig["url"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["host"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["brokerUri"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["mac"]?.jsonPrimitive?.contentOrNull
                ?: ""
        )
    }
    var secondaryField by remember {
        mutableStateOf(
            initialConfig["script"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["command"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["topic"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["path"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["viewId"]?.jsonPrimitive?.contentOrNull
                ?: ""
        )
    }
    var httpMethod by remember { mutableStateOf(initialConfig["method"]?.jsonPrimitive?.contentOrNull ?: "GET") }
    var fileOp by remember { mutableStateOf(initialConfig["operation"]?.jsonPrimitive?.contentOrNull ?: "write") }
    var rawJsonKey by remember { mutableStateOf("") }
    var rawJsonVal by remember { mutableStateOf("") }

    val canSave = when (typeId) {
        "action.launch_app", "action.force_stop", "action.app_state" -> pkg.isNotBlank()
        else -> true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(descriptor.displayName, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when {
                    typeId in QUICK_TOGGLE_TYPES -> {
                        Text("Choose what to do:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("on" to "Turn On", "off" to "Turn Off", "toggle" to "Toggle").forEach { (valKey, label) ->
                                FilterChip(selected = mode == valKey, onClick = { mode = valKey }, label = { Text(label) })
                            }
                        }
                        if (typeId in setOf("action.wifi", "action.mobile_data", "action.bluetooth", "action.airplane_mode", "action.nfc", "action.dark_mode")) {
                            Text(
                                "Uses Shizuku/Root when available, or opens the system settings panel automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    typeId == "action.flashlight" -> {
                        Text("Flashlight state:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("on" to "Turn On", "off" to "Turn Off", "toggle" to "Toggle").forEach { (v, l) ->
                                FilterChip(selected = mode == v, onClick = { mode = v }, label = { Text(l) })
                            }
                        }
                    }
                    typeId == "action.dnd" -> {
                        Text("Do Not Disturb mode:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "off" to "Off",
                                "priority" to "Priority",
                                "alarms" to "Alarms Only",
                                "none" to "Silent",
                                "toggle" to "Toggle"
                            ).forEach { (v, l) ->
                                FilterChip(selected = mode == v, onClick = { mode = v }, label = { Text(l) })
                            }
                        }
                    }
                    typeId == "action.ringer_mode" -> {
                        Text("Sound mode:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "normal" to "Normal",
                                "vibrate" to "Vibrate",
                                "silent" to "Silent",
                                "cycle" to "Cycle"
                            ).forEach { (v, l) ->
                                FilterChip(selected = mode == v, onClick = { mode = v }, label = { Text(l) })
                            }
                        }
                    }
                    typeId == "action.dark_mode" -> {
                        Text("Dark Mode:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("on" to "Dark On", "off" to "Light", "auto" to "Auto", "toggle" to "Toggle").forEach { (v, l) ->
                                FilterChip(selected = mode == v, onClick = { mode = v }, label = { Text(l) })
                            }
                        }
                    }
                    typeId == "action.hotspot" -> {
                        Text("Hotspot action:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("on" to "Turn On", "off" to "Turn Off", "open_settings" to "Open Settings").forEach { (v, l) ->
                                FilterChip(selected = mode == v, onClick = { mode = v }, label = { Text(l) })
                            }
                        }
                    }
                    typeId == "action.screen_timeout" -> {
                        Text("Turn screen off after:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(15 to "15s", 30 to "30s", 60 to "1 min", 120 to "2 min", 300 to "5 min", 600 to "10 min").forEach { (s, l) ->
                                FilterChip(selected = seconds == s, onClick = { seconds = s }, label = { Text(l) })
                            }
                        }
                    }
                    typeId == "action.system_panel" -> {
                        Text("Action:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "quick_settings" to "Quick Settings",
                                "notifications" to "Notifications",
                                "home" to "Home",
                                "back" to "Back",
                                "recents" to "Recents",
                                "screenshot" to "Screenshot",
                                "split_screen" to "Split Screen"
                            ).forEach { (p, l) ->
                                FilterChip(selected = panel == p, onClick = { panel = p }, label = { Text(l) })
                            }
                        }
                    }
                    typeId == "action.launch_app" -> {
                        Text("Pick the app:", style = MaterialTheme.typography.labelLarge)
                        AppSelectorField(
                            packageName = pkg,
                            appLabel = appLabel,
                            installedApps = installedApps,
                            onPicked = { p, l -> pkg = p; appLabel = l }
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = mode == "launch", onClick = { mode = "launch" }, label = { Text("Launch App") })
                            FilterChip(selected = mode == "app_info", onClick = { mode = "app_info" }, label = { Text("Open App Info") })
                        }
                    }
                    typeId == "action.force_stop" -> {
                        Text("Choose app to force-stop:", style = MaterialTheme.typography.labelLarge)
                        AppSelectorField(
                            packageName = pkg,
                            appLabel = appLabel,
                            installedApps = installedApps,
                            onPicked = { p, l -> pkg = p; appLabel = l }
                        )
                        Text(
                            "Requires Shizuku or Root permission.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    typeId == "action.app_state" -> {
                        Text("Choose app:", style = MaterialTheme.typography.labelLarge)
                        AppSelectorField(
                            packageName = pkg,
                            appLabel = appLabel,
                            installedApps = installedApps,
                            onPicked = { p, l -> pkg = p; appLabel = l }
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("enable" to "Enable", "disable" to "Disable", "toggle" to "Toggle").forEach { (v, l) ->
                                FilterChip(selected = mode == v, onClick = { mode = v }, label = { Text(l) })
                            }
                        }
                        Text(
                            "Requires Shizuku or Root to freeze/unfreeze apps.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    typeId == "action.volume" -> {
                        Text("Volume stream:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("media", "ring", "alarm", "notification", "call").forEach { s ->
                                FilterChip(selected = stream == s, onClick = { stream = s }, label = { Text(s.replaceFirstChar { it.uppercase() }) })
                            }
                        }
                        Text("Level: ${percent.toInt()}%", style = MaterialTheme.typography.labelMedium)
                        Slider(value = percent, onValueChange = { percent = it }, valueRange = 0f..100f)
                    }
                    typeId == "action.brightness" -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Auto Brightness")
                            Switch(checked = autoBrightness, onCheckedChange = { autoBrightness = it })
                        }
                        if (!autoBrightness) {
                            Text("Brightness: ${percent.toInt()}%", style = MaterialTheme.typography.labelMedium)
                            Slider(value = percent, onValueChange = { percent = it }, valueRange = 1f..100f)
                        }
                    }
                    typeId == "action.notify" -> {
                        OutlinedTextField(
                            value = titleText,
                            onValueChange = { titleText = it },
                            label = { Text("Title") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = bodyText,
                            onValueChange = { bodyText = it },
                            label = { Text("Message") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    typeId == "action.tts" -> {
                        OutlinedTextField(
                            value = bodyText,
                            onValueChange = { bodyText = it },
                            label = { Text("Text to speak") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    typeId == "action.log" -> {
                        OutlinedTextField(
                            value = bodyText,
                            onValueChange = { bodyText = it },
                            label = { Text("Log message") },
                            placeholder = { Text("Automation ran!") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    typeId == "action.media_control" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "play_pause" to "Play / Pause",
                                "play" to "Play",
                                "pause" to "Pause",
                                "next" to "Next",
                                "previous" to "Previous",
                                "stop" to "Stop"
                            ).forEach { (v, l) ->
                                FilterChip(selected = mediaCmd == v, onClick = { mediaCmd = v }, label = { Text(l) })
                            }
                        }
                    }
                    typeId == "action.lock_screen" -> {
                        Text("Immediately locks your phone screen (preserves biometric unlock when using Accessibility).")
                    }
                    typeId == "action.shell" -> {
                        OutlinedTextField(
                            value = secondaryField,
                            onValueChange = { secondaryField = it },
                            label = { Text("Shell command") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    typeId == "action.clipboard" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = fileOp == "write", onClick = { fileOp = "write" }, label = { Text("Write") })
                            FilterChip(selected = fileOp == "read", onClick = { fileOp = "read" }, label = { Text("Read") })
                        }
                        if (fileOp == "write") {
                            OutlinedTextField(value = bodyText, onValueChange = { bodyText = it }, label = { Text("Text to copy") }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    typeId == "action.http" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("GET", "POST", "PUT", "DELETE").forEach { m ->
                                FilterChip(selected = httpMethod == m, onClick = { httpMethod = m }, label = { Text(m) })
                            }
                        }
                        OutlinedTextField(value = urlOrHost, onValueChange = { urlOrHost = it }, label = { Text("URL") }, placeholder = { Text("https://example.com/hook") }, modifier = Modifier.fillMaxWidth())
                        if (httpMethod != "GET") {
                            OutlinedTextField(value = bodyText, onValueChange = { bodyText = it }, label = { Text("Body (JSON)") }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    typeId == "action.wol" -> {
                        OutlinedTextField(value = urlOrHost, onValueChange = { urlOrHost = it }, label = { Text("MAC Address") }, placeholder = { Text("AA:BB:CC:DD:EE:FF") }, modifier = Modifier.fillMaxWidth())
                    }
                    typeId == "action.ui_click" -> {
                        OutlinedTextField(value = bodyText, onValueChange = { bodyText = it }, label = { Text("Button text (optional)") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = secondaryField, onValueChange = { secondaryField = it }, label = { Text("View ID (optional)") }, modifier = Modifier.fillMaxWidth())
                    }
                    else -> {
                        Text(
                            "Optional parameter (leave blank to use defaults):",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedTextField(value = rawJsonKey, onValueChange = { rawJsonKey = it }, label = { Text("Key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = rawJsonVal, onValueChange = { rawJsonVal = it }, label = { Text("Value") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = canSave,
                onClick = {
                    val cfg = when {
                        typeId in QUICK_TOGGLE_TYPES -> buildJsonObject {
                            put("mode", mode)
                            if (mode == "on" || mode == "off") {
                                if (typeId == "action.rotation") put("autoRotate", mode == "on")
                                else put("enabled", mode == "on")
                            }
                        }
                        typeId == "action.flashlight" -> buildJsonObject { put("state", mode) }
                        typeId == "action.dnd" -> buildJsonObject { put("mode", mode) }
                        typeId == "action.ringer_mode" -> buildJsonObject { put("mode", mode) }
                        typeId == "action.dark_mode" -> buildJsonObject { put("mode", mode) }
                        typeId == "action.hotspot" -> buildJsonObject { put("mode", mode) }
                        typeId == "action.screen_timeout" -> buildJsonObject { put("seconds", seconds) }
                        typeId == "action.system_panel" -> buildJsonObject { put("panel", panel) }
                        typeId == "action.launch_app" -> buildJsonObject {
                            put("packageName", pkg.trim())
                            put("appLabel", appLabel.ifBlank { pkg.trim() })
                            put("mode", mode)
                        }
                        typeId == "action.force_stop" -> buildJsonObject {
                            put("packageName", pkg.trim())
                            put("appLabel", appLabel.ifBlank { pkg.trim() })
                        }
                        typeId == "action.app_state" -> buildJsonObject {
                            put("packageName", pkg.trim())
                            put("appLabel", appLabel.ifBlank { pkg.trim() })
                            put("mode", mode)
                        }
                        typeId == "action.volume" -> buildJsonObject {
                            put("stream", stream)
                            put("percent", percent.toInt())
                        }
                        typeId == "action.brightness" -> buildJsonObject {
                            if (autoBrightness) put("auto", true)
                            else {
                                put("auto", false)
                                put("percent", percent.toInt())
                            }
                        }
                        typeId == "action.notify" -> buildJsonObject {
                            put("title", titleText.ifBlank { "AutoFlow" })
                            put("body", bodyText.ifBlank { "Automation triggered!" })
                        }
                        typeId == "action.tts" -> buildJsonObject { put("text", bodyText) }
                        typeId == "action.log" -> buildJsonObject { put("message", bodyText.ifBlank { "Hello from AutoFlow" }) }
                        typeId == "action.media_control" -> buildJsonObject { put("command", mediaCmd) }
                        typeId == "action.shell" -> buildJsonObject { put("script", secondaryField) }
                        typeId == "action.clipboard" -> buildJsonObject {
                            put("operation", fileOp)
                            if (fileOp == "write") put("text", bodyText)
                        }
                        typeId == "action.http" -> buildJsonObject {
                            put("method", httpMethod)
                            put("url", urlOrHost)
                            if (httpMethod != "GET" && bodyText.isNotBlank()) put("body", bodyText)
                        }
                        typeId == "action.wol" -> buildJsonObject { put("mac", urlOrHost) }
                        typeId == "action.ui_click" -> buildJsonObject {
                            if (bodyText.isNotBlank()) put("text", bodyText)
                            if (secondaryField.isNotBlank()) put("viewId", secondaryField)
                        }
                        else -> buildJsonObject {
                            initialConfig.forEach { (k, v) -> put(k, v) }
                            if (rawJsonKey.isNotBlank()) put(rawJsonKey.trim(), rawJsonVal)
                        }
                    }
                    onConfirm(cfg)
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TriggerConfigDialog(
    descriptor: BlockDescriptor,
    initialConfig: JsonObject,
    installedApps: List<InstalledAppInfo>,
    onDismiss: () -> Unit,
    onConfirm: (JsonObject) -> Unit
) {
    val typeId = descriptor.typeId
    var timeStr by remember { mutableStateOf(initialConfig["time"]?.jsonPrimitive?.contentOrNull ?: "08:00") }
    var exactAlarm by remember { mutableStateOf(initialConfig["exact"]?.jsonPrimitive?.booleanOrNull == true) }
    var intervalMin by remember { mutableIntStateOf(initialConfig["intervalMinutes"]?.jsonPrimitive?.intOrNull ?: 60) }
    var sunEvent by remember { mutableStateOf(initialConfig["event"]?.jsonPrimitive?.contentOrNull ?: "sunset") }
    var offsetMin by remember { mutableIntStateOf(initialConfig["offsetMinutes"]?.jsonPrimitive?.intOrNull ?: 0) }
    var screenState by remember { mutableStateOf(initialConfig["state"]?.jsonPrimitive?.contentOrNull ?: "on") }
    var batteryLevel by remember { mutableFloatStateOf((initialConfig["belowLevel"]?.jsonPrimitive?.intOrNull ?: 20).toFloat()) }
    var batteryMode by remember {
        mutableStateOf(
            when {
                initialConfig["charging"]?.jsonPrimitive?.booleanOrNull == true -> "charging"
                initialConfig["charging"]?.jsonPrimitive?.booleanOrNull == false -> "unplugged"
                else -> "below"
            }
        )
    }
    var connected by remember { mutableStateOf(initialConfig["connected"]?.jsonPrimitive?.booleanOrNull ?: true) }
    var enabled by remember { mutableStateOf(initialConfig["enabled"]?.jsonPrimitive?.booleanOrNull ?: true) }
    var pkg by remember { mutableStateOf(initialConfig["packageName"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
    var appLabel by remember { mutableStateOf(initialConfig["appLabel"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
    var textFilter by remember {
        mutableStateOf(
            initialConfig["ssid"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["device"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["regex"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["action"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["tagId"]?.jsonPrimitive?.contentOrNull
                ?: ""
        )
    }
    var shakeG by remember { mutableFloatStateOf((initialConfig["thresholdG"]?.jsonPrimitive?.doubleOrNull ?: 2.4).toFloat()) }
    var webhookPort by remember { mutableStateOf((initialConfig["port"]?.jsonPrimitive?.intOrNull ?: 8765).toString()) }
    var webhookPath by remember { mutableStateOf(initialConfig["path"]?.jsonPrimitive?.contentOrNull ?: "/hook") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(descriptor.displayName, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (typeId) {
                    "trigger.time" -> {
                        OutlinedTextField(value = timeStr, onValueChange = { timeStr = it }, label = { Text("Time (HH:MM)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("07:00", "08:00", "12:00", "18:00", "22:00", "23:00").forEach { p ->
                                FilterChip(selected = timeStr == p, onClick = { timeStr = p }, label = { Text(p) })
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Exact alarm (wake on time)", style = MaterialTheme.typography.bodySmall)
                            Switch(checked = exactAlarm, onCheckedChange = { exactAlarm = it })
                        }
                    }
                    "trigger.interval" -> {
                        Text("Repeat every:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(15 to "15m", 30 to "30m", 60 to "1h", 180 to "3h", 360 to "6h").forEach { (m, l) ->
                                FilterChip(selected = intervalMin == m, onClick = { intervalMin = m }, label = { Text(l) })
                            }
                        }
                    }
                    "trigger.sun" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = sunEvent == "sunrise", onClick = { sunEvent = "sunrise" }, label = { Text("Sunrise") })
                            FilterChip(selected = sunEvent == "sunset", onClick = { sunEvent = "sunset" }, label = { Text("Sunset") })
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(-30 to "-30m", -15 to "-15m", 0 to "Exact", 15 to "+15m", 30 to "+30m").forEach { (o, l) ->
                                FilterChip(selected = offsetMin == o, onClick = { offsetMin = o }, label = { Text(l) })
                            }
                        }
                    }
                    "trigger.app_launch" -> {
                        Text("When this app opens:", style = MaterialTheme.typography.labelLarge)
                        AppSelectorField(
                            packageName = pkg,
                            appLabel = appLabel,
                            installedApps = installedApps,
                            optional = true,
                            onPicked = { p, l -> pkg = p; appLabel = l },
                            onClear = { pkg = ""; appLabel = "" }
                        )
                    }
                    "trigger.battery" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = batteryMode == "below", onClick = { batteryMode = "below" }, label = { Text("Below %") })
                            FilterChip(selected = batteryMode == "charging", onClick = { batteryMode = "charging" }, label = { Text("Charging") })
                            FilterChip(selected = batteryMode == "unplugged", onClick = { batteryMode = "unplugged" }, label = { Text("Unplugged") })
                        }
                        if (batteryMode == "below") {
                            Text("Trigger at or below ${batteryLevel.toInt()}%")
                            Slider(value = batteryLevel, onValueChange = { batteryLevel = it }, valueRange = 5f..95f)
                        }
                    }
                    "trigger.screen_state" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("on" to "Screen On", "off" to "Screen Off", "unlocked" to "Unlocked").forEach { (v, l) ->
                                FilterChip(selected = screenState == v, onClick = { screenState = v }, label = { Text(l) })
                            }
                        }
                    }
                    "trigger.headset" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = connected, onClick = { connected = true }, label = { Text("Plugged In") })
                            FilterChip(selected = !connected, onClick = { connected = false }, label = { Text("Unplugged") })
                        }
                    }
                    "trigger.wifi" -> {
                        OutlinedTextField(value = textFilter, onValueChange = { textFilter = it }, label = { Text("Wi-Fi SSID (optional)") }, placeholder = { Text("HomeWiFi") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    "trigger.bluetooth" -> {
                        OutlinedTextField(value = textFilter, onValueChange = { textFilter = it }, label = { Text("Device name (optional)") }, placeholder = { Text("Galaxy Buds") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    "trigger.airplane_mode" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = enabled, onClick = { enabled = true }, label = { Text("Turned On") })
                            FilterChip(selected = !enabled, onClick = { enabled = false }, label = { Text("Turned Off") })
                        }
                    }
                    "trigger.notification_received", "trigger.notification_dismissed" -> {
                        AppSelectorField(
                            packageName = pkg,
                            appLabel = appLabel,
                            installedApps = installedApps,
                            optional = true,
                            onPicked = { p, l -> pkg = p; appLabel = l },
                            onClear = { pkg = ""; appLabel = "" }
                        )
                        OutlinedTextField(value = textFilter, onValueChange = { textFilter = it }, label = { Text("Contains text / regex (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    "trigger.shake" -> {
                        Text("Shake sensitivity: ${"%.1f".format(shakeG)}G")
                        Slider(value = shakeG, onValueChange = { shakeG = it }, valueRange = 1.5f..4.5f)
                    }
                    "trigger.webhook" -> {
                        OutlinedTextField(value = webhookPort, onValueChange = { webhookPort = it }, label = { Text("Port") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = webhookPath, onValueChange = { webhookPath = it }, label = { Text("Path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    "trigger.manual" -> Text("Run manually from the dashboard, Quick Settings tile, or shortcut.")
                    else -> Text("Tap Save to add ${descriptor.displayName} with default settings.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val cfg = when (typeId) {
                    "trigger.time" -> buildJsonObject {
                        put("time", timeStr.trim().ifBlank { "08:00" })
                        put("exact", exactAlarm)
                    }
                    "trigger.interval" -> buildJsonObject { put("intervalMinutes", intervalMin) }
                    "trigger.sun" -> buildJsonObject {
                        put("event", sunEvent)
                        put("offsetMinutes", offsetMin)
                    }
                    "trigger.app_launch" -> buildJsonObject {
                        if (pkg.isNotBlank()) {
                            put("packageName", pkg)
                            put("appLabel", appLabel.ifBlank { pkg })
                        }
                    }
                    "trigger.battery" -> buildJsonObject {
                        when (batteryMode) {
                            "charging" -> put("charging", true)
                            "unplugged" -> put("charging", false)
                            else -> put("belowLevel", batteryLevel.toInt())
                        }
                    }
                    "trigger.screen_state" -> buildJsonObject { put("state", screenState) }
                    "trigger.headset" -> buildJsonObject { put("connected", connected) }
                    "trigger.wifi" -> buildJsonObject { if (textFilter.isNotBlank()) put("ssid", textFilter.trim()) }
                    "trigger.bluetooth" -> buildJsonObject { if (textFilter.isNotBlank()) put("device", textFilter.trim()) }
                    "trigger.airplane_mode" -> buildJsonObject { put("enabled", enabled) }
                    "trigger.notification_received", "trigger.notification_dismissed" -> buildJsonObject {
                        if (pkg.isNotBlank()) put("packageName", pkg)
                        if (textFilter.isNotBlank()) put("regex", textFilter.trim())
                    }
                    "trigger.shake" -> buildJsonObject { put("thresholdG", shakeG.toDouble()) }
                    "trigger.webhook" -> buildJsonObject {
                        put("port", webhookPort.toIntOrNull() ?: 8765)
                        put("path", webhookPath.ifBlank { "/hook" })
                        put("method", "POST")
                    }
                    else -> initialConfig
                }
                onConfirm(cfg)
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConstraintConfigDialog(
    descriptor: BlockDescriptor,
    initialConfig: JsonObject,
    installedApps: List<InstalledAppInfo>,
    onDismiss: () -> Unit,
    onConfirm: (JsonObject) -> Unit
) {
    val typeId = descriptor.typeId
    var startTime by remember { mutableStateOf(initialConfig["start"]?.jsonPrimitive?.contentOrNull ?: "09:00") }
    var endTime by remember { mutableStateOf(initialConfig["end"]?.jsonPrimitive?.contentOrNull ?: "17:00") }
    val selectedDays = remember {
        mutableStateListOf<Int>().apply {
            val arr = initialConfig["days"] as? JsonArray
            if (arr != null && arr.isNotEmpty()) arr.mapNotNull { it.jsonPrimitive.intOrNull }.forEach(::add)
            else addAll(listOf(1, 2, 3, 4, 5))
        }
    }
    var minBat by remember { mutableFloatStateOf((initialConfig["minLevel"]?.jsonPrimitive?.intOrNull ?: 20).toFloat()) }
    var charging by remember { mutableStateOf<Boolean?>(initialConfig["charging"]?.jsonPrimitive?.booleanOrNull) }
    var screenOn by remember { mutableStateOf<Boolean?>(initialConfig["screenOn"]?.jsonPrimitive?.booleanOrNull ?: true) }
    var wifiConnected by remember { mutableStateOf(initialConfig["connected"]?.jsonPrimitive?.booleanOrNull ?: true) }
    var textValue by remember {
        mutableStateOf(
            initialConfig["ssid"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["expression"]?.jsonPrimitive?.contentOrNull
                ?: initialConfig["device"]?.jsonPrimitive?.contentOrNull
                ?: ""
        )
    }
    var pkg by remember { mutableStateOf(initialConfig["packageName"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
    var appLabel by remember { mutableStateOf(initialConfig["appLabel"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
    var powerSaveOn by remember { mutableStateOf(initialConfig["enabled"]?.jsonPrimitive?.booleanOrNull ?: true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(descriptor.displayName, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (typeId) {
                    "constraint.time_window" -> {
                        OutlinedTextField(value = startTime, onValueChange = { startTime = it }, label = { Text("Start (HH:MM)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = endTime, onValueChange = { endTime = it }, label = { Text("End (HH:MM)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    "constraint.day_of_week" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat", 7 to "Sun").forEach { (d, label) ->
                                FilterChip(
                                    selected = d in selectedDays,
                                    onClick = { if (d in selectedDays) selectedDays.remove(d) else selectedDays.add(d) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                    "constraint.battery" -> {
                        Text("Minimum battery: ${minBat.toInt()}%")
                        Slider(value = minBat, onValueChange = { minBat = it }, valueRange = 0f..100f)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = charging == null, onClick = { charging = null }, label = { Text("Any") })
                            FilterChip(selected = charging == true, onClick = { charging = true }, label = { Text("Charging") })
                            FilterChip(selected = charging == false, onClick = { charging = false }, label = { Text("Not Charging") })
                        }
                    }
                    "constraint.screen_state" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = screenOn == true, onClick = { screenOn = true }, label = { Text("Screen On") })
                            FilterChip(selected = screenOn == false, onClick = { screenOn = false }, label = { Text("Screen Off") })
                        }
                    }
                    "constraint.wifi" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = wifiConnected, onClick = { wifiConnected = true }, label = { Text("Connected") })
                            FilterChip(selected = !wifiConnected, onClick = { wifiConnected = false }, label = { Text("Disconnected") })
                        }
                        if (wifiConnected) {
                            OutlinedTextField(value = textValue, onValueChange = { textValue = it }, label = { Text("Specific SSID (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    "constraint.active_app" -> {
                        AppSelectorField(
                            packageName = pkg,
                            appLabel = appLabel,
                            installedApps = installedApps,
                            onPicked = { p, l -> pkg = p; appLabel = l }
                        )
                    }
                    "constraint.power_save" -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = powerSaveOn, onClick = { powerSaveOn = true }, label = { Text("Battery Saver On") })
                            FilterChip(selected = !powerSaveOn, onClick = { powerSaveOn = false }, label = { Text("Battery Saver Off") })
                        }
                    }
                    "constraint.expression" -> {
                        OutlinedTextField(value = textValue, onValueChange = { textValue = it }, label = { Text("Expression") }, placeholder = { Text("sys.battery >= 30") }, modifier = Modifier.fillMaxWidth())
                    }
                    else -> Text("Save to apply ${descriptor.displayName}.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val cfg = when (typeId) {
                    "constraint.time_window" -> buildJsonObject {
                        put("start", startTime.trim().ifBlank { "00:00" })
                        put("end", endTime.trim().ifBlank { "23:59" })
                    }
                    "constraint.day_of_week" -> buildJsonObject {
                        put("days", JsonArray(selectedDays.sorted().map { JsonPrimitive(it) }))
                    }
                    "constraint.battery" -> buildJsonObject {
                        put("minLevel", minBat.toInt())
                        charging?.let { put("charging", it) }
                    }
                    "constraint.screen_state" -> buildJsonObject { screenOn?.let { put("screenOn", it) } }
                    "constraint.wifi" -> buildJsonObject {
                        put("connected", wifiConnected)
                        if (wifiConnected && textValue.isNotBlank()) put("ssid", textValue.trim())
                    }
                    "constraint.active_app" -> buildJsonObject {
                        put("packageName", pkg)
                        put("appLabel", appLabel.ifBlank { pkg })
                    }
                    "constraint.power_save" -> buildJsonObject { put("enabled", powerSaveOn) }
                    "constraint.expression" -> buildJsonObject { put("expression", textValue.ifBlank { "true" }) }
                    else -> initialConfig
                }
                onConfirm(cfg)
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WaitDurationDialog(
    initialSeconds: Int = 5,
    onDismiss: () -> Unit,
    onConfirm: (durationMs: Long) -> Unit
) {
    var secondsText by remember { mutableStateOf(initialSeconds.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Wait / Delay", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pause before running the next action:", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1 to "1s", 3 to "3s", 5 to "5s", 10 to "10s", 30 to "30s", 60 to "1m", 300 to "5m").forEach { (s, l) ->
                        FilterChip(selected = secondsText == s.toString(), onClick = { secondsText = s.toString() }, label = { Text(l) })
                    }
                }
                OutlinedTextField(
                    value = secondsText,
                    onValueChange = { secondsText = it.filter(Char::isDigit) },
                    label = { Text("Custom seconds") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val secs = (secondsText.toLongOrNull() ?: 5L).coerceIn(1L, 86_400L)
                    onConfirm(secs * 1_000L)
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
