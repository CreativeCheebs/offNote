package com.offnote.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.lifecycleScope
import com.offnote.shared.DeliveryLogScreen
import com.offnote.shared.NoteListItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Settings, Delivery log: each note's delivery status, with Try again for failures. */
class DeliveryLogActivity : ComponentActivity() {
    private val rows = mutableStateListOf<NoteListItem>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Shows note text: keep it out of Recents thumbnails.
        secureWindow()
        val failedCount = NoteDatabase.get(applicationContext).noteDao().failedCount()
        setContent {
            val failed by failedCount.collectAsState(initial = 0)
            OffnoteAppTheme {
                DeliveryLogScreen(
                    items = rows,
                    failedCount = failed,
                    onRetry = {
                        lifecycleScope.launch {
                            NoteListRows.retryFailed(applicationContext)
                            delay(1500)
                            reload()
                        }
                    },
                    onBack = { finish() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { reload() }
    }

    private suspend fun reload() {
        val loaded = NoteListRows.load(applicationContext)
        rows.clear()
        rows.addAll(loaded)
    }
}
