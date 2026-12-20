package org.kumadroid.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Api
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.kumadroid.app.BrandMark
import org.kumadroid.app.data.ConnectionStatus
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.ServerProfile
import org.kumadroid.app.data.bool
import org.kumadroid.app.data.runtimeLabel
import org.kumadroid.app.data.str
import org.kumadroid.app.ui.Screen

@Composable
fun SettingsScreen(
    repository: KumaRepository,
    onNavigate: (Screen) -> Unit,
    onLogout: () -> Unit,
    onAddServer: () -> Unit,
    onSwitchServer: (String) -> Unit,
) {
    val server by repository.serverInfo.collectAsStateWithLifecycle()
    val status by repository.status.collectAsStateWithLifecycle()
    val username by repository.username.collectAsStateWithLifecycle()
    val baseUrl by repository.serverUrlFlow.collectAsStateWithLifecycle()
    val profiles by repository.profiles.collectAsStateWithLifecycle()
    val activeProfileId by repository.activeProfileId.collectAsStateWithLifecycle()
    var logoutConfirm by rememberSaveable { mutableStateOf(false) }
    var deleteProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    val deleteProfile = deleteProfileId?.let { id -> profiles.firstOrNull { it.id == id } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
        item { PageTitle("Settings", "KumaDroid · ${server.version.ifBlank { "Uptime Kuma" }}") }
        item {
            KumaCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = KumaColors.Brand.copy(alpha = 0.16f),
                    ) {
                        Icon(
                            Icons.Default.Wifi,
                            contentDescription = null,
                            tint = KumaColors.Brand,
                            modifier = Modifier.padding(12.dp).size(24.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            baseUrl.ifBlank { "Not connected" },
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            buildString {
                                append(
                                    when (status) {
                                        ConnectionStatus.Connected -> "Connected"
                                        ConnectionStatus.Connecting -> "Connecting…"
                                        ConnectionStatus.Error -> "Connection error"
                                        ConnectionStatus.LoggedOut -> "Signed out"
                                        ConnectionStatus.Idle -> "Not connected"
                                    }
                                )
                                if (username.isNotBlank()) append(" · $username")
                                if (server.version.isNotBlank()) append(" · v${server.version}")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusDot(if (status == ConnectionStatus.Connected) 1 else 2)
                }
                val isContainer = server.raw.bool("isContainer")
                if (isContainer) {
                    val runtime = runtimeLabel(server.raw)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (runtime.isBlank()) "Docker container" else "Docker container · $runtime",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item { SettingsGroup("Servers") }
        item {
            if (profiles.isEmpty()) {
                Text(
                    "No saved servers yet",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
        items(profiles, key = { it.id }) { profile ->
            val active = profile.id == activeProfileId
            Surface(
                onClick = { if (!active) onSwitchServer(profile.id) },
                color = androidx.compose.ui.graphics.Color.Transparent,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 20.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            profile.url,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (active) "Current server" else "Tap to switch",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (active) {
                        Text(
                            "Active",
                            style = MaterialTheme.typography.labelMedium,
                            color = KumaColors.Brand,
                        )
                    } else {
                        TextButton(onClick = { onSwitchServer(profile.id) }) { Text("Switch") }
                    }
                    IconButton(onClick = { deleteProfileId = profile.id }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Delete server ${profile.url}",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
        item {
            TextButton(
                onClick = onAddServer,
                modifier = Modifier.padding(horizontal = 12.dp),
            ) { Text("+ Add server") }
        }

        item { SettingsGroup("Monitors") }
        item {
            SettingsRow(Icons.Default.Sell, "Tags", "Labels shared by monitors") { onNavigate(Screen.Tags) }
            SettingsRow(Icons.Default.Notifications, "Notifications", "Notification providers and defaults") { onNavigate(Screen.Notifications) }
        }

        item { SettingsGroup("App") }
        item {
            SettingsRow(Icons.Default.Palette, "Appearance", "Theme, heartbeat bars and elapsed time") { onNavigate(Screen.Appearance) }
        }

        item { SettingsGroup("Integrations") }
        item {
            SettingsRow(Icons.Default.Dns, "Docker hosts", "Remote Docker daemons") { onNavigate(Screen.DockerHosts) }
            SettingsRow(Icons.Default.Language, "Proxies", "HTTP and SOCKS proxies") { onNavigate(Screen.Proxies) }
            SettingsRow(Icons.Default.TravelExplore, "Remote browsers", "Browsers used by real-browser checks") { onNavigate(Screen.RemoteBrowsers) }
            SettingsRow(Icons.Default.Cloud, "Reverse proxy", "Cloudflare Tunnel and proxy guidance") { onNavigate(Screen.ReverseProxy) }
        }

        item { SettingsGroup("Account & server") }
        item {
            SettingsRow(Icons.Default.Settings, "General", "Timezone, entry page, retention and updates") { onNavigate(Screen.GeneralSettings) }
            SettingsRow(Icons.Default.Security, "Security", "Password and two-factor authentication") { onNavigate(Screen.SecuritySettings) }
            SettingsRow(Icons.Default.Storage, "Data", "Database size and statistics") { onNavigate(Screen.DataSettings) }
            SettingsRow(Icons.Default.Api, "API keys", "Keys for the push and badge endpoints") { onNavigate(Screen.ApiKeys) }
        }

        item { SettingsGroup("About") }
        item {
            SettingsRow(Icons.Default.Info, "About KumaDroid", "App and server version information") { onNavigate(Screen.About) }
            SettingsRow(Icons.AutoMirrored.Filled.Logout, "Sign out", "Forget the saved session", tint = MaterialTheme.colorScheme.error) {
                logoutConfirm = true
            }
        }

        item {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                BrandMark(size = 42)
                Spacer(Modifier.height(8.dp))
                Text("KumaDroid", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Native Android client for Uptime Kuma",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Uptime Kuma is © Louis Lam and contributors",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (logoutConfirm) {
        ConfirmDialog(
            title = "Sign out?",
            message = "The saved token is removed from this device. Your Uptime Kuma server is not changed.",
            confirmLabel = "Sign out",
            destructive = true,
            onDismiss = { logoutConfirm = false },
        ) {
            logoutConfirm = false
            onLogout()
        }
    }

    deleteProfile?.let { profile ->
        val deletingActive = profile.id == activeProfileId
        val deletingLast = profiles.size == 1
        ConfirmDialog(
            title = "Delete saved server?",
            message = when {
                deletingActive && deletingLast ->
                    "Remove ${profile.url} from this device and forget its saved token? You will need to add a server again to reconnect. The Uptime Kuma server is not changed."
                deletingActive ->
                    "Remove ${profile.url} from this device and switch to another saved server? The Uptime Kuma server is not changed."
                else ->
                    "Remove ${profile.url} and its saved token from this device? The Uptime Kuma server is not changed."
            },
            confirmLabel = "Delete",
            destructive = true,
            onDismiss = { deleteProfileId = null },
        ) {
            val target = profile
            deleteProfileId = null
            repository.removeProfile(target.id)
        }
    }
}

@Composable
private fun SettingsGroup(title: String) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 22.dp, top = 20.dp, bottom = 6.dp),
    )
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = androidx.compose.ui.graphics.Color.Transparent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = if (tint == MaterialTheme.colorScheme.onSurface) KumaColors.Brand else tint, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = tint)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (tint != MaterialTheme.colorScheme.error) {
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
