package com.meatproxy.autoflow.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meatproxy.autoflow.engine.spi.UiMode

@Composable
fun SettingsDialog(
    currentMode: UiMode,
    isDirectFlavor: Boolean,
    onSelectMode: (UiMode) -> Unit,
    onOpenPermissions: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "Automation Builder UI",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Choose how AutoFlow presents the dashboard and automation builder. Switch anytime.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                UiModeOptionCard(
                    title = "Simple / Guided UI (New)",
                    subtitle = "Step-by-step 'When → Do → Only if' builder, Quick Settings toggle grid, visual app picker, and plain-English dashboard.",
                    icon = Icons.Default.AutoAwesome,
                    selected = currentMode == UiMode.GUIDED,
                    onClick = { onSelectMode(UiMode.GUIDED) }
                )

                UiModeOptionCard(
                    title = "Legacy / Power-User UI",
                    subtitle = "Classic single-screen editor with direct AST blocks (SetVar / If / ForEach), priority sliders, {{ expr }} helper, and technical telemetry.",
                    icon = Icons.Default.Tune,
                    selected = currentMode == UiMode.LEGACY,
                    onClick = { onSelectMode(UiMode.LEGACY) }
                )

                Spacer(Modifier.height(2.dp))
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenPermissions()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Permissions & Battery Health")
                }

                Text(
                    "Flavor: ${if (isDirectFlavor) "Direct (Sideload)" else "Play"} • Package stays 100% local on device.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}

@Composable
private fun UiModeOptionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val bgColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    else MaterialTheme.colorScheme.surfaceContainerLow

    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
        colors = CardDefaults.cardColors(containerColor = bgColor)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
