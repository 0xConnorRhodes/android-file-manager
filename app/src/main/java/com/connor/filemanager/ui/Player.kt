package com.connor.filemanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.connor.filemanager.iconFor
import com.connor.filemanager.play.PlayerUi
import com.connor.filemanager.play.formatTime

/** Docked mini player: sits in the Scaffold bottomBar slot, rounded top
 *  corners, thin progress line along the top edge. Tapping the bar expands
 *  the [PlayerSheet]; pause/play and X act directly. The root carries a
 *  "Now playing: <name>" content description so e2e can find the player
 *  independently of the file list row with the same text. */
@Composable
fun PlayerBar(
    player: PlayerUi,
    onTogglePause: () -> Unit,
    onClose: () -> Unit,
    onExpand: () -> Unit,
    // Raised-bottom amount (nav inset + 8.dp) when this bar is the
    // bottommost surface; 0 when the selection bar sits below it.
    // The spacer is inside the Surface, so its background still
    // extends to the screen edge and only the controls move up.
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    Surface(
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Now playing: ${player.name}" },
    ) {
        Column {
            PlayerProgress(
                positionMs = player.positionMs,
                durationMs = player.durationMs,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onExpand)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.AudioFile, null, tint = MaterialTheme.colorScheme.onSecondary)
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                ) {
                    Text(
                        player.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        when {
                            player.preparing -> "Loading…"
                            player.durationMs > 0 -> "${formatTime(player.positionMs)} / ${formatTime(player.durationMs)}"
                            else -> ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                IconButton(onClick = onTogglePause, modifier = Modifier.semantics {
                    contentDescription = if (player.playing) "Pause" else "Play"
                }) {
                    if (player.preparing) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            if (player.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            null,
                        )
                    }
                }
                IconButton(onClick = onClose, modifier = Modifier.semantics {
                    contentDescription = "Stop playback"
                }) {
                    Icon(Icons.Filled.Close, null, modifier = Modifier.size(20.dp))
                }
            }
            if (bottomPadding > 0.dp) Spacer(Modifier.height(bottomPadding))
        }
    }
}

/** Thin non-interactive progress line across the player's top edge: track in
 *  primaryContainer, fill in primary, round thumb riding the fill edge
 *  (scrubbing happens in the expanded sheet only). */
@Composable
fun PlayerProgress(positionMs: Long, durationMs: Long) {
    val pct = if (durationMs > 0) {
        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else 0f
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(12.dp),
    ) {
        val trackW = maxWidth
        Box(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(4.dp)
                .background(MaterialTheme.colorScheme.primaryContainer),
        )
        if (durationMs > 0) {
            val fillW = trackW * pct
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .width(fillW)
                    .height(4.dp)
                    .background(MaterialTheme.colorScheme.primary),
            )
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = fillW - 6.dp)
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

/** Expanded player: bottom sheet over a dim scrim with a draggable seek
 *  slider, times, big pause button, and an X that dismisses the sheet
 *  (playback keeps going; the mini bar stays underneath). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSheet(
    player: PlayerUi,
    pathFolder: String,
    sizeLabel: String,
    ext: String,
    onDismiss: () -> Unit,
    onSeek: (ms: Long) -> Unit,
    onTogglePause: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // While the thumb is dragged, show the scrub position; commit on release.
    var scrubMs by remember { mutableStateOf<Long?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Box(Modifier.fillMaxWidth()) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .semantics { contentDescription = "Dismiss player" },
            ) {
                Icon(Icons.Filled.Close, null)
            }
            Column(Modifier.padding(horizontal = 24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.AudioFile, null, tint = MaterialTheme.colorScheme.onSecondary)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                        Text(
                            player.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "$sizeLabel · ${ext.uppercase()} · $pathFolder",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(48.dp)) // clears the corner X
                }

                val shown = scrubMs ?: player.positionMs
                val duration = player.durationMs.coerceAtLeast(1)
                Slider(
                    value = (shown.toFloat() / duration).coerceIn(0f, 1f),
                    onValueChange = { scrubMs = (it * duration).toLong() },
                    onValueChangeFinished = {
                        scrubMs?.let { onSeek(it) }
                        scrubMs = null
                    },
                    enabled = !player.preparing && player.durationMs > 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 28.dp)
                        .semantics { contentDescription = "Seek slider" },
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        formatTime(shown),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        formatTime(player.durationMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (player.preparing) {
                        CircularProgressIndicator(Modifier.size(48.dp))
                    } else {
                        IconButton(onClick = onTogglePause, modifier = Modifier.size(64.dp).semantics {
                            contentDescription = if (player.playing) "Pause" else "Play"
                        }) {
                            Icon(
                                if (player.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                null,
                                modifier = Modifier.size(48.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
