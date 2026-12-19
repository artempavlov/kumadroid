package org.kumadroid.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.json.JSONObject
import org.kumadroid.app.data.Beat
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.KumaStatus

@Composable
fun AppearanceScreen(repository: KumaRepository, onBack: () -> Unit) {
    val theme by repository.appTheme.collectAsStateWithLifecycle()
    val barStyle by repository.heartbeatBarStyle.collectAsStateWithLifecycle()
    val elapsedStyle by repository.elapsedTimeStyle.collectAsStateWithLifecycle()
    var confirmReset by remember { mutableStateOf(false) }
    val previewBeats = remember {
        val pattern = listOf(1, 1, 1, 1, 1, 0, 1, 1, 1, 1, 1, 1, 1, 1, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1)
        pattern.map { status ->
            Beat(
                JSONObject()
                    .put("status", status)
                    .put("important", status == KumaStatus.DOWN)
            )
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
        item {
            TopBar(
                "Appearance",
                subtitle = "Saved on this device",
                onBack = onBack,
                actions = {
                    IconButton(onClick = { confirmReset = true }) {
                        Icon(Icons.Default.RestartAlt, contentDescription = "Reset appearance")
                    }
                },
            )
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                FormSection("Preview", "How a monitor card looks with your current choices.") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(KumaStatus.UP, 11)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Example monitor", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "https://example.com",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (barStyle == "normal") {
                        HeartbeatBars(previewBeats, count = 30, height = 28)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Up",
                            style = MaterialTheme.typography.labelMedium,
                            color = statusColor(KumaStatus.UP),
                        )
                        if (elapsedStyle == "with-line") {
                            DotDivider()
                            Text(
                                "12s ago",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (elapsedStyle == "no-line") {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "12s ago",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            "42 ms",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (barStyle == "bottom") {
                        HeartbeatBars(previewBeats, count = 30, height = 20)
                    }
                }
                Spacer(Modifier.height(12.dp))
                FormSection("Theme", "Choose how KumaDroid looks. Auto follows the Android system setting.") {
                    PickerField(
                        "Color theme",
                        theme,
                        listOf(
                            "auto" to "Auto — follow system",
                            "light" to "Light",
                            "dark" to "Dark",
                        ),
                        { repository.setAppTheme(it) },
                    )
                }
                Spacer(Modifier.height(12.dp))
                FormSection("Heartbeat bar", "The compact history strip shown for each monitor.") {
                    PickerField(
                        "Position",
                        barStyle,
                        listOf(
                            "normal" to "Normal — above status details",
                            "bottom" to "Bottom — below status details",
                            "none" to "None — hide heartbeat bars",
                        ),
                        { repository.setHeartbeatBarStyle(it) },
                    )
                    Text(
                        "Hidden bars are still recorded on the server; only this device hides them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                FormSection("Elapsed time", "How last-check age is separated from the monitor status.") {
                    PickerField(
                        "Style",
                        elapsedStyle,
                        listOf(
                            "with-line" to "Dot separator — Up · 12s ago",
                            "no-line" to "Space separator — Up 12s ago",
                            "none" to "Hide elapsed time",
                        ),
                        { repository.setElapsedTimeStyle(it) },
                    )
                }
            }
        }
    }

    if (confirmReset) {
        ConfirmDialog(
            title = "Reset appearance?",
            message = "Theme, heartbeat bar position and elapsed time will return to their defaults.",
            confirmLabel = "Reset",
            onDismiss = { confirmReset = false },
        ) {
            confirmReset = false
            repository.setAppTheme("auto")
            repository.setHeartbeatBarStyle("normal")
            repository.setElapsedTimeStyle("with-line")
            repository.notify("Appearance reset to defaults.")
        }
    }
}
