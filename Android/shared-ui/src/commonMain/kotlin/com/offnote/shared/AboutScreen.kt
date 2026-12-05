package com.offnote.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * All About-screen text, supplied by the host from its string resources so
 * this module stays free of Android types.
 */
data class AboutText(
    val title: String,
    val backDescription: String,
    val appLine: String,
    val licenseLabel: String,
    val license: String,
    val privacyLabel: String,
    val privacy: String,
    val changesLabel: String,
    val changes: List<String>,
    val decisionsLabel: String,
    val decisions: List<String>,
    val decisionsFooter: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(text: AboutText, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text.title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = text.backDescription)
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text(text.appLine, style = MaterialTheme.typography.titleMedium) }
            item { AboutSection(text.changesLabel, text.changes) }
            item { AboutSection(text.licenseLabel, listOf(text.license)) }
            item { AboutSection(text.privacyLabel, listOf(text.privacy)) }
            item {
                AboutSection(
                    text.decisionsLabel,
                    text.decisions.map { "• $it" } + text.decisionsFooter,
                )
            }
        }
    }
}

@Composable
private fun AboutSection(label: String, lines: List<String>) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() },
            )
            lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/**
 * Confirmation before a scanned config replaces the editor: lists where
 * notes, tokens or audio would be sent differently. Tokens are never shown.
 */
@Composable
fun ImportConfirmDialog(changes: List<String>, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Use the scanned settings?") },
        text = {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (changes.isEmpty()) {
                    Text("No addresses, connections or keys change.")
                } else {
                    Text("This will change:")
                    changes.forEach { Row { Text("• $it", style = MaterialTheme.typography.bodyMedium) } }
                }
                Text(
                    "Only continue if you made this code yourself. Nothing is saved until you press Save.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Use settings") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
