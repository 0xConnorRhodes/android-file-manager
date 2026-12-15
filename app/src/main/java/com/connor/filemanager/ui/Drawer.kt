package com.connor.filemanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.connor.filemanager.UiState
import com.connor.filemanager.data.Telemetry
import com.connor.filemanager.fs.Location
import com.connor.filemanager.humanSize

@Composable
fun AppDrawer(
    ui: UiState,
    localFree: Long?,
    localTotal: Long?,
    onOpenLocal: () -> Unit,
    onOpenConnection: (com.connor.filemanager.data.StoredConnection) -> Unit,
    onAddConnection: () -> Unit,
    onDeleteConnection: (String) -> Unit,
    onClose: () -> Unit,
) {
    ModalDrawerSheet {
        val context = LocalContext.current
        Column(Modifier.verticalScroll(rememberScrollState())) {
            // Header
            Row(
                Modifier.fillMaxWidth().padding(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "F",
                        color = MaterialTheme.colorScheme.onPrimary,
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text("File Manager", style = MaterialTheme.typography.titleLarge)
            }
            HorizontalDivider()

            DrawerSection("Storages")
            DrawerItem(
                icon = { Icon(Icons.Filled.Storage, null, tint = MaterialTheme.colorScheme.primary) },
                title = "Internal Memory",
                subtitle = freeText(localFree, localTotal),
                onClick = { onOpenLocal(); onClose() },
            )

            DrawerSection("Connections")
            ui.connections.forEach { conn ->
                DrawerItem(
                    icon = { Icon(Icons.Filled.Cloud, null, tint = MaterialTheme.colorScheme.primary) },
                    title = conn.name,
                    subtitle = "${conn.user}@${conn.host}:${conn.port}",
                    onClick = { onOpenConnection(conn) },
                    trailing = {
                        IconButton(onClick = { onDeleteConnection(conn.id) }) {
                            Icon(
                                Icons.Filled.Close, "Delete ${conn.name}",
                                tint = MaterialTheme.colorScheme.outline,
                            )
                        }
                    },
                )
            }
            DrawerItem(
                icon = { Icon(Icons.Filled.Add, null) },
                title = "Add connection",
                subtitle = "SFTP",
                onClick = { onAddConnection() },
            )

            DrawerSection("Diagnostics")
            var diag by remember { mutableStateOf(Telemetry.isLoggingEnabled()) }
            Row(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Local event log", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "On-device only; off by default, never uploaded",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = diag,
                    onCheckedChange = {
                        Telemetry.setLoggingEnabled(context, it)
                        diag = it
                    },
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun freeText(free: Long?, total: Long?): String = when {
    free == null -> "Storage unavailable"
    total != null -> {
        val pct = ((total - free) * 100 / total).toInt().coerceIn(0, 100)
        "${humanSize(free)} free of ${humanSize(total)} ($pct%)"
    }
    else -> "${humanSize(free)} free"
}

@Composable
private fun DrawerSection(title: String) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
}

@Composable
private fun DrawerItem(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        trailing?.invoke()
    }
}
