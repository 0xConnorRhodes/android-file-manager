package com.connor.filemanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.connor.filemanager.data.AuthType
import com.connor.filemanager.data.StoredConnection
import com.connor.filemanager.fs.SftpFs
import kotlinx.coroutines.launch
import java.util.UUID

private enum class Step { TYPE, SERVER, AUTH, REVIEW }

/** Connection wizard: type -> server details -> auth -> review/connect. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ConnectionWizard(
    onClose: () -> Unit,
    onSaveAndOpen: (StoredConnection, hostKey: String?) -> Unit,
) {
    var step by remember { mutableStateOf(Step.TYPE) }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("22") }
    var name by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var authType by remember { mutableStateOf(AuthType.PASSWORD) }
    var password by remember { mutableStateOf("") }
    var keyText by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Back = previous step (wizard convention); never let it exit the app mid-wizard.
    BackHandler {
        if (step == Step.TYPE) onClose() else step = Step.entries[step.ordinal - 1]
    }
    val keyFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // The picker callback runs on the main thread: read the key
            // file on Dispatchers.IO (cold-start check pattern).
            scope.launch {
                val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (text != null) keyText = text
            }
        }
    }

    fun draft(): StoredConnection = StoredConnection(
        id = UUID.randomUUID().toString(),
        name = name.ifBlank { host },
        host = host.trim(),
        port = port.toIntOrNull() ?: 22,
        user = user.trim(),
        authType = authType,
        secret = if (authType == AuthType.PASSWORD) password else keyText,
    )

    fun validateTo(step: Step): Boolean = when (step) {
        Step.SERVER -> host.isNotBlank() && (port.toIntOrNull() ?: 0) in 1..65535
        Step.AUTH -> user.isNotBlank() && when (authType) {
            AuthType.PASSWORD -> password.isNotEmpty()
            AuthType.KEY -> keyText.isNotBlank()
        }
        else -> true
    }

    // Read outside this wizard's own Scaffold for the same reason as
    // FilesApp: Scaffold consumes the nav inset for its bottomBar slot.
    val navBottomInset = navigationBarBottomInset()
    Surface(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = {
                            if (step == Step.TYPE) onClose() else step = Step.entries[step.ordinal - 1]
                        }) { Icon(Icons.Filled.ArrowBack, "Back") }
                    },
                    title = { Text("New connection") },
                )
            },
            bottomBar = {
                Surface(shadowElevation = 8.dp) {
                    Row(
                        // Raised by nav inset + 8.dp like the main
                        // selection bar; the Surface background still
                        // extends to the screen edge.
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 8.dp + navBottomInset),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        if (step != Step.TYPE) {
                            TextButton(onClick = { step = Step.entries[step.ordinal - 1] }) {
                                Text("PREVIOUS")
                            }
                        } else {
                            Spacer(Modifier.width(64.dp))
                        }
                        Button(
                            enabled = !testing && validateTo(step),
                            onClick = {
                                when (step) {
                                    Step.TYPE -> step = Step.SERVER
                                    Step.SERVER -> step = Step.AUTH
                                    Step.AUTH -> step = Step.REVIEW
                                    Step.REVIEW -> {
                                        testing = true
                                        error = null
                                        val d = draft()
                                        var hostKey: String? = null
                                        scope.launch {
                                            try {
                                                val fs = SftpFs(d) { fp -> hostKey = fp }
                                                fs.list("") // test connect + listing
                                                fs.disconnect()
                                                testing = false
                                                com.connor.filemanager.data.Telemetry.report(
                                                    "sftp_connected",
                                                    "auth=${d.authType} host=${d.host}:${d.port}",
                                                )
                                                onSaveAndOpen(d, hostKey)
                                            } catch (e: Exception) {
                                                testing = false
                                                error = e.message ?: e.javaClass.simpleName
                                                com.connor.filemanager.data.Telemetry.report(
                                                    "sftp_connect_failed",
                                                    "${e.javaClass.simpleName}: ${e.message} (auth=${d.authType} host=${d.host}:${d.port})",
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                        ) {
                            Text(if (step == Step.REVIEW) "CONNECT" else "NEXT")
                        }
                    }
                }
            },
        ) { padding ->
            Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StepHeader(step)
                when (step) {
                    Step.TYPE -> {
                        ListItem(
                            headlineContent = { Text("SFTP") },
                            supportingContent = { Text("Browse files on a remote server over SSH") },
                            leadingContent = { Icon(Icons.Filled.Cloud, null) },
                            trailingContent = { RadioButton(selected = true, onClick = null) },
                        )
                        Text(
                            "Other protocols (SMB, FTP, cloud drives) are not supported yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Step.SERVER -> {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("Display name") },
                            placeholder = { Text("Defaults to host") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it },
                            label = { Text("Server name or IP address") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = port,
                            onValueChange = { port = it.filter { c -> c.isDigit() } },
                            label = { Text("Port number") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Step.AUTH -> {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = authType == AuthType.PASSWORD,
                                onClick = { authType = AuthType.PASSWORD },
                                label = { Text("Password") },
                            )
                            FilterChip(
                                selected = authType == AuthType.KEY,
                                onClick = { authType = AuthType.KEY },
                                label = { Text("SSH private key") },
                            )
                        }
                        OutlinedTextField(
                            value = user,
                            onValueChange = { user = it },
                            label = { Text("Username") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (authType == AuthType.PASSWORD) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("Password") },
                                singleLine = true,
                                visualTransformation = if (showPassword) VisualTransformation.None
                                else PasswordVisualTransformation(),
                                trailingIcon = {
                                    TextButton(onClick = { showPassword = !showPassword }) {
                                        Text(if (showPassword) "Hide" else "Show")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            OutlinedTextField(
                                value = keyText,
                                onValueChange = { keyText = it },
                                label = { Text("Private key (OpenSSH format)") },
                                placeholder = { Text("-----BEGIN OPENSSH PRIVATE KEY-----") },
                                minLines = 4,
                                maxLines = 8,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            TextButton(onClick = {
                                keyFilePicker.launch(arrayOf("*/*"))
                            }) { Text("Load from file") }
                        }
                    }
                    Step.REVIEW -> {
                        val d = draft()
                        ReviewRow("Type", "SFTP")
                        ReviewRow("Name", d.name)
                        ReviewRow("Server", "${d.host}:${d.port}")
                        ReviewRow("Username", d.user)
                        ReviewRow("Auth", if (d.authType == AuthType.PASSWORD) "Password" else "SSH key")
                        if (testing) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("Connecting…", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (error != null) {
                            Text(
                                "Connection failed: $error",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepHeader(step: Step) {
    val labels = listOf("Type", "Server details", "Authentication", "Review")
    val idx = step.ordinal
    Text(
        labels[idx],
        style = MaterialTheme.typography.headlineMedium,
        color = MaterialTheme.colorScheme.primary,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { i, _ ->
            Surface(
                color = if (i <= idx) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.weight(1f).height(4.dp),
            ) {}
        }
    }
}

@Composable
private fun ReviewRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
