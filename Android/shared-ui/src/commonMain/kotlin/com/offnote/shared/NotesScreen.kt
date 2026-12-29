package com.offnote.shared

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sin

data class VoicePreview(val durationMillis: Long)

@Composable
fun NotesScreen(
    items: List<NoteListItem>,
    onNewNote: () -> Unit,
    onSettings: () -> Unit,
    focusSearchOnStart: Boolean = false,
    playingId: Long? = null,
    onTogglePlay: (Long) -> Unit = {},
    inkThumbnail: (NoteListItem) -> ImageBitmap? = { null },
    voicePreview: @Composable (NoteListItem) -> VoicePreview? = { null },
    playbackFraction: () -> Float = { 0f },
    timeline: Boolean = false,
    onTimelineChange: (Boolean) -> Unit = {},
    onQuickSave: suspend (String) -> Boolean = { false },
    onRemove: ((Long) -> Unit)? = null,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val searchFocus = remember { FocusRequester() }
    fun focusSearch() {
        searchFocus.requestFocus()
        keyboard?.show()
    }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(NotesFilter.ALL) }
    var expanded by remember { mutableStateOf(emptySet<Long>()) }
    var removing by remember { mutableStateOf<NoteListItem?>(null) }

    // SnapshotStateList is filled in place after loading. Key derived data on its contents.
    val current = items.toList()
    val notes = remember(current) { current.filterNot { it.draft } }
    val options = remember(notes, filter) { filterOptions(notes, filter) }
    val activeFilter = if (options.any { it.id == filter }) filter else NotesFilter.ALL
    val groups = remember(notes, query, activeFilter) { groupByDay(filterNotes(notes, query, activeFilter)) }
    val hasUnsent = remember(notes) { notes.any { !it.delivered } }
    val grid = rememberLazyStaggeredGridState()
    val scope = rememberCoroutineScope()
    fun resetSearch() {
        query = ""
        filter = NotesFilter.ALL
    }
    LaunchedEffect(query, activeFilter) { grid.scrollToItem(0) }

    Scaffold(
        modifier = Modifier.imePadding(),
        bottomBar = {
            OffnoteBottomBar(
                onSearch = { focusSearch() },
                onNotes = { scope.launch { grid.scrollToItem(0) } },
                onSettings = onSettings,
                notesSelected = true,
                waitingCount = if (hasUnsent) 1 else 0,
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val short = maxHeight < 360.dp
            val showFilters = options.size > 1 && maxHeight >= 270.dp
            val largeType = LocalDensity.current.fontScale > 1.25f ||
                (LocalReadingOptions.current?.size?.sizeSp ?: 0) >= 21
            val compact = maxWidth < 355.dp
            val compactEntry = maxWidth < 320.dp * LocalDensity.current.fontScale || (largeType && maxWidth < 390.dp)
            Column(Modifier.fillMaxSize()) {
                if (!short) {
                    Row(Modifier.fillMaxWidth().padding(start = 19.dp, end = 10.dp).heightIn(min = 64.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { OffnoteTitle("Notes") }
                        IconButton(onClick = { onTimelineChange(!timeline) }) {
                            Icon(if (timeline) OffnoteIcons.Grid else Icons.AutoMirrored.Filled.List,
                                contentDescription = if (timeline) "Show grid" else "Show timeline")
                        }
                    }
                }
                LaunchedEffect(Unit) { if (focusSearchOnStart) focusSearch() }
                SearchNotes(query, { query = it }, searchFocus) { focusManager.clearFocus() }
                if (showFilters) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = if (short) 0.dp else 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        items(options, key = { it.id }) { option ->
                            val icon = when (option.id) {
                                NotesFilter.INK -> OffnoteIcons.Pen
                                NotesFilter.VOICE -> OffnoteIcons.Mic
                                else -> null
                            }
                            FilterChip(
                                selected = option.id == activeFilter,
                                onClick = { filter = option.id },
                                label = { Text(option.label, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                                leadingIcon = if (icon != null && !compact && !largeType) {
                                    { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                                shape = CircleShape,
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                border = if (activeFilter == option.id) null else inputBorder(),
                            )
                        }
                    }
                }
                if (groups.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                        NotesEmptyState(notes.isEmpty(), ::resetSearch)
                    }
                } else {
                    LazyVerticalStaggeredGrid(
                        state = grid,
                        columns = if (timeline) StaggeredGridCells.Fixed(1)
                            else StaggeredGridCells.Adaptive(if (largeType) 220.dp else 139.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalItemSpacing = 10.dp,
                    ) {
                        groups.forEach { group ->
                            if (group.label.isNotEmpty()) {
                                item(span = StaggeredGridItemSpan.FullLine, contentType = "date") {
                                    DayHeading(group.label, group.items.first().shortDate)
                                }
                            }
                            items(group.items, key = { it.id }, contentType = { it.kind },
                                span = { if (group.items.size == 1) StaggeredGridItemSpan.FullLine
                                    else StaggeredGridItemSpan.SingleLane }) { item ->
                                NoteCard(
                                    item = item, timeline = timeline, expanded = item.id in expanded,
                                    onToggle = { expanded = if (item.id in expanded) expanded - item.id else expanded + item.id },
                                    onTag = { query = ""; filter = NotesFilter.tag(it) },
                                    playing = playingId == item.id,
                                    onTogglePlay = { onTogglePlay(item.id) },
                                    thumbnail = if (item.kind == "ink") inkThumbnail(item) else null,
                                    audio = if (item.kind == "voice") voicePreview(item) else null,
                                    playbackFraction = playbackFraction,
                                    onRemove = if (onRemove != null) ({ removing = item }) else null,
                                )
                            }
                        }
                    }
                }
                QuickEntry(onNewNote, onQuickSave, compactEntry) {
                    resetSearch()
                    scope.launch { grid.scrollToItem(0) }
                }
            }
        }
    }
    removing?.let { item ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove from this phone?") },
            text = { Text("Copies already sent to your destinations or other devices will stay there.") },
            confirmButton = {
                TextButton(
                    onClick = { onRemove?.invoke(item.id); removing = null },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Keep note") } },
        )
    }
}

@Composable
private fun SearchNotes(query: String, onChange: (String) -> Unit, focus: FocusRequester, onSubmit: () -> Unit) {
    Surface(
        shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerLowest, border = inputBorder(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).heightIn(min = 49.dp),
    ) {
        Row(Modifier.padding(start = 15.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            BasicTextField(
                value = query, onValueChange = onChange, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Search your notes" },
                decorationBox = { inner -> FieldHint(query, "Search your notes", inner) },
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Clear, contentDescription = "Clear search") }
            }
        }
    }
}

@Composable
private fun FieldHint(
    text: String,
    hint: String,
    inner: @Composable () -> Unit,
    style: TextStyle = LocalTextStyle.current,
) {
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
        if (text.isEmpty()) Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        inner()
    }
}

@Composable
private fun QuickEntry(onNewNote: () -> Unit, save: suspend (String) -> Boolean, compact: Boolean, onSaved: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun submit() {
        if (saving || text.isBlank()) return
        scope.launch {
            saving = true
            try {
                failed = !save(text.trim())
                if (!failed) {
                    text = ""
                    onSaved()
                }
            } finally { saving = false }
        }
    }
    if (failed) {
        Text("Couldn't save. Your text is still here. Try again.", color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite })
    }
    val writing = noteTextStyle(MaterialTheme.typography.bodyLarge)
    val hintStyle = if (LocalReadingOptions.current != null) writing else LocalTextStyle.current
    Surface(
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = inputBorder(), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
    ) {
        Row(Modifier.padding(start = 15.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = text, onValueChange = { text = it; failed = false }, readOnly = saving, singleLine = true,
                textStyle = writing.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                visualTransformation = tagTransformation(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.weight(1f).semantics { contentDescription = "Quick note" },
                decorationBox = { inner -> FieldHint(text, if (compact) "Quick note" else "Any thoughts?", inner, style = hintStyle) },
            )
            val blank = text.isBlank()
            val action = if (blank) "New note" else "Save"
            Button(
                onClick = { if (blank) onNewNote() else submit() }, enabled = !saving,
                modifier = Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.small,
                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 8.dp),
            ) {
                Icon(if (blank) Icons.Filled.Add else Icons.Filled.Check,
                    contentDescription = if (compact) action else null, modifier = Modifier.size(if (compact) 24.dp else 19.dp))
                if (!compact) {
                    Spacer(Modifier.width(5.dp))
                    Text(action)
                }
            }
        }
    }
}

@Composable
private fun DayHeading(label: String, date: String) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (date.isNotEmpty()) Text(date, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.weight(1f))
    }
}

@Composable
private fun NotesEmptyState(noNotes: Boolean, clear: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(if (noNotes) OffnoteIcons.Note else Icons.Filled.Search, contentDescription = null,
            modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
        Text(if (noNotes) "No notes yet" else "No matching notes", style = MaterialTheme.typography.titleMedium)
        if (noNotes) {
            Text("Write a quick note below or tap New note for more space.", textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            TextButton(onClick = clear) { Text("Clear search and filters") }
        }
    }
}

@Composable
private fun NoteCard(
    item: NoteListItem,
    timeline: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onTag: (String) -> Unit,
    playing: Boolean,
    onTogglePlay: () -> Unit,
    thumbnail: ImageBitmap?,
    audio: VoicePreview?,
    playbackFraction: () -> Float,
    onRemove: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val readingProfile = LocalReadingOptions.current != null
    val voice = item.kind == "voice"
    val muted = colors.onSurfaceVariant
    var overflows by remember(item.text) { mutableStateOf(false) }
    val rail = if (!timeline) Modifier else Modifier.drawBehind {
        val x = 5.dp.toPx()
        drawLine(colors.outlineVariant, Offset(x, -5.dp.toPx()), Offset(x, size.height + 5.dp.toPx()), 1.dp.toPx())
        drawCircle(colors.primary, 3.5.dp.toPx(), Offset(x, 23.dp.toPx()))
    }.padding(start = 20.dp)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (voice && !readingProfile) colors.primaryContainer.copy(alpha = .38f) else colors.surfaceContainerLowest,
        contentColor = colors.onSurface,
        border = cardBorder(),
        modifier = Modifier.fillMaxWidth().then(rail),
    ) {
        Column(Modifier.padding(if (timeline) 16.dp else 13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (item.timeLabel.isNotBlank() || onRemove != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(item.timeLabel, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                        color = if (timeline) colors.primary else muted)
                    if (onRemove != null) {
                        var showMenu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { showMenu = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "Note actions", tint = muted)
                            }
                            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Remove from this phone") },
                                    onClick = { showMenu = false; onRemove() },
                                )
                            }
                        }
                    }
                }
            }
            if (voice) VoicePlayer(playing, audio, onTogglePlay, playbackFraction)
            if (item.kind == "ink" && thumbnail != null) {
                Image(
                    bitmap = thumbnail, contentDescription = "Drawing", contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).clip(MaterialTheme.shapes.small)
                        .background(colors.surfaceContainerLow),
                )
            } else {
                val annotated = if (item.kind == "text") {
                    highlightedNote(AnnotatedString(item.text), colors.primary, onTag, underlineLinks = readingProfile)
                } else AnnotatedString(item.text)
                val toggle = if (overflows || expanded) Modifier
                    .clickable(onClickLabel = if (expanded) "Show less" else "Show all", onClick = onToggle)
                    .semantics { stateDescription = if (expanded) "expanded" else "collapsed" }
                else Modifier
                Text(
                    annotated,
                    modifier = Modifier.readingWidth().fillMaxWidth().then(toggle),
                    style = noteTextStyle(if (timeline) MaterialTheme.typography.bodyLarge else
                        MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp, letterSpacing = 0.sp)),
                    maxLines = if (expanded) Int.MAX_VALUE else 10,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
                )
            }
            if (item.audioNote.isNotBlank()) Text(item.audioNote, style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}

@Composable
private fun VoicePlayer(playing: Boolean, audio: VoicePreview?, onToggle: () -> Unit, playbackFraction: () -> Float) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        IconButton(onClick = onToggle) {
            Box(Modifier.size(34.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                if (playing) {
                    Box(Modifier.size(12.dp).background(colors.onPrimary).semantics { contentDescription = "Stop playback" })
                } else {
                    Icon(Icons.Filled.PlayArrow, contentDescription = "Play recording", tint = colors.onPrimary)
                }
            }
        }
        // Stylized audio bars. Only the fill position represents playback progress.
        Canvas(Modifier.weight(1f).height(30.dp)) {
            val step = 5.dp.toPx()
            val elapsed = if (playing) playbackFraction().coerceIn(0f, 1f) else 0f
            repeat((size.width / step).toInt()) { i ->
                val x = (i + .5f) * step
                val h = size.height * (.1f + .35f * abs(sin(i * .39f) * sin(i * 1.91f)))
                drawLine(colors.primary.copy(alpha = if (x < elapsed * size.width) 1f else if (playing) .28f else .7f),
                    Offset(x, center.y - h), Offset(x, center.y + h), 2.5.dp.toPx(), StrokeCap.Round)
            }
        }
        if (audio != null) {
            Text(voiceDuration(audio.durationMillis), style = MaterialTheme.typography.labelMedium, color = colors.primary)
        }
    }
}
