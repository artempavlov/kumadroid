package org.kumadroid.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.kumadroid.app.data.ConnectionStatus
import org.kumadroid.app.data.KumaRepository
import org.kumadroid.app.data.bool

@Composable
fun ReverseProxyScreen(repository: KumaRepository, onBack: () -> Unit, onOpenGeneralSettings: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val installed by repository.cloudflaredInstalled.collectAsStateWithLifecycle()
    val running by repository.cloudflaredRunning.collectAsStateWithLifecycle()
    val message by repository.cloudflaredMessage.collectAsStateWithLifecycle()
    val serverError by repository.cloudflaredError.collectAsStateWithLifecycle()
    val savedToken by repository.cloudflaredToken.collectAsStateWithLifecycle()
    val status by repository.status.collectAsStateWithLifecycle()

    var token by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var settingsLoadError by remember { mutableStateOf("") }
    var settingsReloadKey by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var askPassword by remember { mutableStateOf(false) }
    var stopDisabledAuth by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }

    LaunchedEffect(savedToken) {
        // Do not replace a token the user is currently typing when the server pushes an update.
        if (token.isBlank()) token = savedToken
    }

    LaunchedEffect(settingsReloadKey) {
        if (repository.settings.value == null) {
            settingsLoadError = ""
            try {
                repository.loadSettings()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                settingsLoadError = e.message ?: "Could not load server settings"
            }
        }
    }

    val connected = status == ConnectionStatus.Connected
    LaunchedEffect(connected) {
        if (!connected) return@LaunchedEffect
        try {
            repository.joinCloudflared()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Could not load Cloudflare Tunnel status"
        }
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { repository.leaveCloudflared() }
        }
    }

    fun start() {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                repository.startCloudflared(token.trim())
                repository.notify("Cloudflare Tunnel started.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not start cloudflared"
            } finally {
                busy = false
            }
        }
    }

    suspend fun performStop(secret: String) {
        try {
            repository.stopCloudflared(secret)
            repository.notify("Cloudflare Tunnel stopped.")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Could not stop cloudflared"
        } finally {
            busy = false
        }
    }

    fun stop(secret: String) {
        if (busy) return
        busy = true
        error = ""
        scope.launch { performStop(secret) }
    }

    fun requestStop() {
        if (busy) return
        busy = true
        error = ""
        settingsLoadError = ""
        // Always read fresh settings: disableAuth may have changed since the
        // screen loaded, and the stop RPC needs the correct password policy.
        scope.launch {
            val loadedSettings = try {
                repository.loadSettings()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                settingsLoadError = e.message ?: "Could not load server settings"
                null
            }
            if (loadedSettings == null) {
                busy = false
                return@launch
            }
            stopDisabledAuth = loadedSettings.bool("disableAuth")
            busy = false
            password = ""
            askPassword = true
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar("Reverse proxy", "Cloudflare Tunnel", onBack = onBack)
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            KumaCard {
                InfoRow("cloudflared", if (installed) "Installed" else "Not installed")
                InfoRow("Status", if (running) "Running" else "Not running")
                if (!installed) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Install cloudflared on the Uptime Kuma host, then reopen this screen. " +
                            "The web interface has the installation guide.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (message.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (installed) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                KumaCard {
                    PasswordField(
                        "Tunnel token",
                        token,
                        { token = it },
                        placeholder = "eyJhIjoi…",
                        supporting = if (running) "Stop the tunnel to change the token." else "Token from the Cloudflare Zero Trust dashboard.",
                        enabled = !running && !busy,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            if (running) requestStop() else start()
                        },
                        enabled = !busy && (running || token.isNotBlank()),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            when {
                                busy && running -> "Stopping…"
                                busy -> "Starting…"
                                running -> "Stop cloudflared"
                                else -> "Start cloudflared"
                            },
                        )
                    }
                    if (savedToken.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        TextButton(
                            onClick = {
                                val previousSavedToken = savedToken
                                busy = true
                                error = ""
                                scope.launch {
                                    try {
                                        repository.removeCloudflaredToken()
                                        if (token == previousSavedToken) token = ""
                                        repository.notify("Saved tunnel token removed.")
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = e.message ?: "Could not remove token"
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !running && !busy,
                        ) { Text("Remove saved token") }
                    }
                }
            }
        }
        if (error.isNotBlank()) {
            InfoBanner(error, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down)
        }
        if (serverError.isNotBlank()) {
            InfoBanner(serverError, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), KumaColors.Down)
        }
        if (settingsLoadError.isNotBlank()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                InfoBanner(settingsLoadError, Modifier.fillMaxWidth(), KumaColors.Down)
                OutlinedButton(
                    onClick = { settingsReloadKey++ },
                    modifier = Modifier.padding(top = 6.dp),
                ) { Text("Retry settings") }
            }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            KumaCard {
                Text("HTTP headers", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Trust proxy is configured in General settings. Enable it when Uptime Kuma runs behind nginx, Traefik, Cloudflare or another reverse proxy.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onOpenGeneralSettings != null) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onOpenGeneralSettings) { Text("Open General settings") }
                }
            }
        }
    }

    if (askPassword) {
        var dialogError by remember { mutableStateOf("") }
        AlertInputDialog(
            title = "Stop cloudflared?",
            message = if (stopDisabledAuth) {
                "The current tunnel connection will be closed."
            } else {
                "The current connection may be lost if you use this tunnel. Enter your password to stop it."
            },
            value = password,
            onValueChange = { password = it; dialogError = "" },
            password = !stopDisabledAuth,
            error = dialogError,
            confirmLabel = "Stop",
            onDismiss = { askPassword = false; password = "" },
            onConfirm = {
                if (!stopDisabledAuth && password.isBlank()) {
                    dialogError = "Password is required"
                } else {
                    val secret = password
                    askPassword = false
                    password = ""
                    stop(secret)
                }
            },
        )
    }
}

@Composable
private fun AlertInputDialog(
    title: String,
    message: String,
    value: String,
    onValueChange: (String) -> Unit,
    password: Boolean,
    error: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(message, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                if (password) {
                    PasswordField("Current password", value, onValueChange)
                }
                if (error.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = if (confirmLabel.equals("Stop", ignoreCase = true)) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
