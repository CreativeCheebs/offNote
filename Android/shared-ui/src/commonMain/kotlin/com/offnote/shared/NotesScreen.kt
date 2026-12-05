package com.offnote.shared

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/*
 * Notes list in the style of a plain note-taking app: a rounded search bar,
 * a staggered grid of note cards and a "New note" button. Delivery status is
 * deliberately not shown here; it lives in Settings, Delivery log.
 */

/** Lines a card shows before it is tapped open. */
private const val CARD_MAX_LINES = 10

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NotesScreen(
    items: List<NoteListItem>,
    onNewNote: () -> Unit,
    onSettings: () -> Unit,
    /** Open with the search field focused and the keyboard up (bottom-bar Search from capture). */
    focusSearchOnStart: Boolean = false,
    playingId: Long? = null,
    onTogglePlay: (Long) -> Unit = {},
    /** Drawing notes: the host's decoded picture, or null to show an icon. */
    inkThumbnail: (NoteListItem) -> ImageBitmap? = { null },
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocus = remember { FocusRequester() }
    fun focusSearch() {
        runCatching { searchFocus.requestFocus() }
        keyboardController?.show()
    }
    LaunchedEffect(Unit) {
        if (focusSearchOnStart) {
            withFrameNanos { }
            focusSearch()
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(NotesFilter.ALL) }
    var expanded by remember { mutableStateOf(emptySet<Long>()) }
    // Drafts are still being written on the capture screen; they are not notes yet.
    // Key on a copy, not on `items`: hosts pass a SnapshotStateList that is
    // filled in place after loading, and its identity never changes, so
    // remember(items) kept the first (empty) result forever.
    val current = items.toList()
    val notes = remember(current) { current.filter { !it.draft } }
    val options = remember(notes) { filterOptions(notes) }
    // A chip that disappeared (tag gone) falls back to All.
    val activeFilter = if (options.any { it.id == filter }) filter else NotesFilter.ALL
    val visible = remember(notes, query, activeFilter) {
        filterNotes(notes, query, activeFilter).sortedByDescending { it.createdAt }
    }

    // Notes still on their way (waiting or failed): a dot on the Notes item, no counts.
    val hasUnsent = remember(notes) { notes.any { it.failed || it.status == "Waiting" || it.status == "Not sent" } }

    Scaffold(
        // imePadding: the bar and button stay above the keyboard while searching.
        modifier = Modifier.imePadding(),
        bottomBar = {
            OffnoteBottomBar(
                onSearch = { focusSearch() },
                onNotes = {},
                onSettings = onSettings,
                notesSelected = true,
                waitingCount = if (hasUnsent) 1 else 0,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewNote,
                icon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                text = { Text("New note") },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Rounded search bar; Settings lives in the bottom bar.
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp).heightIn(min = 52.dp),
            ) {
                Row(
                    Modifier.padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                        }),
                        modifier = Modifier.weight(1f).focusRequester(searchFocus).semantics { contentDescription = "Search your notes" },
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) {
                                    Text(
                                        "Search your notes",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                        }
                    }
                }
            }
            if (options.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(options, key = { it.id }) { option ->
                        val selected = option.id == activeFilter
                        FilterChip(
                            selected = selected,
                            onClick = { filter = option.id },
                            label = { Text(option.label, style = MaterialTheme.typography.labelMedium) },
                            leadingIcon = if (selected) {
                                { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
                            } else null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                selectedLeadingIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ),
                        )
                    }
                }
            }
            if (visible.isEmpty()) {
                if (notes.isEmpty()) {
                    // The New note button is already on screen; no second one here.
                    NotesEmptyState(
                        heading = "No notes yet",
                        sentence = "Whatever you write will wait here, safe on this phone.",
                    )
                } else {
                    NotesEmptyState(
                        heading = if (query.isNotBlank()) "No notes match “${query.trim()}”" else "Nothing matches this filter",
                        sentence = "Try a shorter word, or clear the search.",
                        button = "Clear",
                        onClick = {
                            query = ""
                            filter = NotesFilter.ALL
                        },
                    )
                }
            } else {
                // Two columns on a phone held upright, more on wider screens.
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Adaptive(160.dp),
                    modifier = Modifier.weight(1f),
                    // Bottom padding keeps the FAB off the last cards.
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalItemSpacing = 8.dp,
                ) {
                    items(visible, key = { it.id }) { item ->
                        GridNoteCard(
                            item = item,
                            expanded = item.id in expanded,
                            onToggle = { expanded = if (item.id in expanded) expanded - item.id else expanded + item.id },
                            playing = playingId == item.id,
                            onTogglePlay = onTogglePlay,
                            thumbnail = if (item.kind == "ink") inkThumbnail(item) else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotesEmptyState(heading: String, sentence: String, button: String? = null, onClick: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(72.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(heading, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            sentence,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (button != null) {
            OutlinedButton(onClick = onClick, shape = CircleShape) { Text(button, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

/** One note: text (or drawing / recording), tag chips and a small time. No delivery status. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GridNoteCard(
    item: NoteListItem,
    expanded: Boolean,
    onToggle: () -> Unit,
    playing: Boolean,
    onTogglePlay: (Long) -> Unit,
    thumbnail: ImageBitmap?,
) {
    val tags = noteTags(item)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var overflows by remember(item.id) { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = offnoteExtras().card,
        border = cardBorder(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // The text part is one TalkBack node; the play button stays its own control.
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = if (expanded) "Show less" else "Show all", onClick = onToggle)
                    .semantics(mergeDescendants = true) {
                        if (overflows || expanded) stateDescription = if (expanded) "expanded" else "collapsed"
                    },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (item.kind) {
                    "ink" -> {
                        if (thumbnail != null) {
                            Image(
                                bitmap = thumbnail,
                                contentDescription = "Drawing",
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 240.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                            )
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(OffnoteIcons.Pen, contentDescription = null, tint = muted, modifier = Modifier.size(20.dp))
                                Text("Drawing", style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    "voice" -> Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            OffnoteIcons.Mic,
                            contentDescription = "Voice note",
                            tint = muted,
                            modifier = Modifier.padding(top = 2.dp).size(18.dp),
                        )
                        Text(
                            item.text,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = if (expanded) Int.MAX_VALUE else CARD_MAX_LINES,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
                        )
                    }
                    else -> Text(
                        item.text,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = if (expanded) Int.MAX_VALUE else CARD_MAX_LINES,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
                    )
                }
                if (item.audioNote.isNotBlank()) {
                    Text(item.audioNote, style = MaterialTheme.typography.labelSmall, color = muted)
                }
                if (tags.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        tags.forEach { TagChip(it) }
                    }
                }
                val time = cardTimeLabel(item)
                if (time.isNotEmpty()) {
                    Text(time, style = MaterialTheme.typography.labelSmall, color = muted)
                }
            }
            if (item.kind == "voice") {
                FilledTonalIconButton(
                    onClick = { onTogglePlay(item.id) },
                    modifier = Modifier.size(40.dp).semantics { role = Role.Button },
                ) {
                    if (playing) {
                        // Simple stop square (Stop icon isn't in the core set).
                        Box(
                            Modifier
                                .size(12.dp)
                                .background(MaterialTheme.colorScheme.onSecondaryContainer)
                                .semantics { contentDescription = "Stop playback" },
                        )
                    } else {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Play recording")
                    }
                }
            }
        }
    }
}
