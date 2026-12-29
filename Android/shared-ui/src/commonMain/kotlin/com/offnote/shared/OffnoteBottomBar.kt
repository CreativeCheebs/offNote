package com.offnote.shared

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Thumb-reach navigation shared by the capture screen and the notes list:
 * Search, Notes, Settings, each an icon with a short word. Plain text labels
 * (no counts); the only status is a small dot on Notes when something is
 * still waiting to be sent.
 */

/**
 * @param notesSelected true on the notes list (the current place).
 * @param windowInsets Pass `WindowInsets(0)` when the parent already pads for
 * the navigation bar and keyboard (capture screen); leave default as a Scaffold bottomBar.
 */
@Composable
fun OffnoteBottomBar(
    onSearch: () -> Unit,
    onNotes: () -> Unit,
    onSettings: () -> Unit,
    notesSelected: Boolean = false,
    waitingCount: Int = 0,
    windowInsets: WindowInsets = NavigationBarDefaults.windowInsets,
    modifier: Modifier = Modifier,
) {
    val labelStyle = if (LocalDensity.current.fontScale > 1.6f)
        MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)
    else MaterialTheme.typography.labelMedium
    val colors = NavigationBarItemDefaults.colors(
        selectedIconColor = MaterialTheme.colorScheme.primary,
        selectedTextColor = MaterialTheme.colorScheme.primary,
        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    NavigationBar(
        modifier = modifier.windowInsetsPadding(windowInsets)
            .heightIn(max = 64.dp + 28.dp * (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        tonalElevation = 0.dp,
        windowInsets = WindowInsets(0),
    ) {
        NavigationBarItem(
            selected = false,
            onClick = onSearch,
            icon = { Icon(Icons.Filled.Search, contentDescription = null) },
            label = { Text("Search", style = labelStyle) },
            colors = colors,
        )
        NavigationBarItem(
            selected = notesSelected,
            onClick = onNotes,
            icon = {
                BadgedBox(
                    badge = {
                        if (waitingCount > 0) {
                            Badge(containerColor = MaterialTheme.colorScheme.tertiary, modifier = Modifier.offset(x = 3.dp).size(8.dp))
                        }
                    },
                ) { Icon(OffnoteIcons.Note, contentDescription = null) }
            },
            label = { Text("Notes", style = labelStyle) },
            colors = colors,
            modifier = Modifier.semantics {
                if (waitingCount > 0) stateDescription = "some not sent yet"
            },
        )
        NavigationBarItem(
            selected = false,
            onClick = onSettings,
            icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
            label = { Text("Settings", style = labelStyle) },
            colors = colors,
        )
    }
}
