package com.offnote.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Delivery state: an 8 dp dot plus one word, so colour is never the only signal. */
@Composable
private fun StatusDot(label: String, state: NoteState) {
    val colors = MaterialTheme.colorScheme
    val dotModifier = Modifier.size(8.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        when (state) {
            NoteState.Draft -> Box(dotModifier.border(1.5.dp, colors.outline, CircleShape))
            NoteState.Waiting -> Box(dotModifier.background(colors.outline, CircleShape))
            NoteState.Sent -> Box(dotModifier.background(offnoteExtras().success, CircleShape))
            NoteState.NotSent -> Box(dotModifier.background(colors.tertiary, CircleShape))
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (state == NoteState.NotSent) colors.tertiary else colors.onSurfaceVariant,
        )
    }
}

/**
 * Settings, Delivery log: every note with where it was sent, why it was not,
 * and one Try again for everything that failed. Newest first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeliveryLogScreen(
    items: List<NoteListItem>,
    failedCount: Int,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    var retrying by remember { mutableStateOf(false) }
    LaunchedEffect(retrying) {
        if (retrying) {
            delay(1500)
            retrying = false
        }
    }
    // Key on a copy: a SnapshotStateList filled in place keeps its identity.
    val current = items.toList()
    val rows = remember(current) { current.sortedByDescending { it.createdAt } }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Delivery log") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    "Where each note was sent. Notes are always kept on this phone first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (failedCount > 0) {
                item {
                    // One calm banner with the single retry, never red per row.
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (failedCount == 1) "1 note hasn't been sent yet. It's safe on this phone."
                                else "$failedCount notes haven't been sent yet. They're safe on this phone.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            FilledTonalButton(
                                onClick = {
                                    retrying = true
                                    onRetry()
                                },
                                enabled = !retrying,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                    contentColor = MaterialTheme.colorScheme.onTertiary,
                                    disabledContainerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f),
                                    disabledContentColor = MaterialTheme.colorScheme.onTertiary,
                                ),
                                modifier = Modifier.align(Alignment.End),
                            ) {
                                if (retrying) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onTertiary,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Trying…", style = MaterialTheme.typography.labelLarge)
                                } else {
                                    Text("Try again", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }
            if (rows.isEmpty()) {
                item {
                    Text(
                        "Nothing sent yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            items(rows, key = { it.id }) { item -> DeliveryLogRow(item) }
        }
    }
}

@Composable
private fun DeliveryLogRow(item: NoteListItem) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = offnoteExtras().card,
        border = cardBorder(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp).semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (item.kind) {
                    "ink" -> Icon(OffnoteIcons.Pen, contentDescription = "Drawing", tint = muted, modifier = Modifier.size(16.dp))
                    "voice" -> Icon(OffnoteIcons.Mic, contentDescription = "Voice note", tint = muted, modifier = Modifier.size(16.dp))
                }
                Text(
                    item.text,
                    style = noteTextStyle(MaterialTheme.typography.bodyMedium),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).readingWidth(),
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(item.status, noteState(item))
                Text(
                    listOf(item.dayLabel, item.timeLabel).filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { item.createdAt },
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                )
            }
            if (item.statusDetail.isNotBlank()) {
                Text(item.statusDetail, style = MaterialTheme.typography.bodySmall, color = muted)
            }
            if (item.transcription.isNotBlank()) {
                Text(item.transcription, modifier = Modifier.readingWidth(),
                    style = noteTextStyle(MaterialTheme.typography.bodySmall), color = muted)
            }
        }
    }
}
