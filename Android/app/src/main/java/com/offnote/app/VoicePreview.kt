package com.offnote.app

import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.offnote.shared.NoteListItem
import com.offnote.shared.VoicePreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import java.io.File

private data class RecordingKey(val path: String, val length: Long, val modified: Long)

private val previewCache = LruCache<RecordingKey, VoicePreview>(128)
@OptIn(ExperimentalCoroutinesApi::class)
private val previewIo = Dispatchers.IO.limitedParallelism(2)

/** Reads local audio metadata only while its notes card is composed. */
@Composable
internal fun voicePreview(item: NoteListItem): VoicePreview? {
    if (item.kind != "voice") return null
    val context = LocalContext.current.applicationContext
    val payload = item.payload
    val sha = item.attachmentSha
    var preview by remember(context, payload, sha, item.audioNote) { mutableStateOf<VoicePreview?>(null) }
    LaunchedEffect(context, payload, sha, item.audioNote) {
        preview = withContext(previewIo) {
            val directory: File
            val filename: String
            when {
                payload.isNotBlank() -> {
                    directory = context.filesDir
                    filename = payload
                }
                Attachments.isSha256(sha) -> {
                    directory = File(context.cacheDir, "attachments")
                    filename = sha
                }
                else -> return@withContext null
            }
            readVoicePreview(directory, filename)
        }
    }
    return preview
}

private fun readVoicePreview(directory: File, filename: String): VoicePreview? = runCatching {
    val root = directory.canonicalFile
    val file = File(root, filename).canonicalFile
    if (!file.toPath().startsWith(root.toPath()) || !file.isFile) return null
    val key = RecordingKey(file.path, file.length(), file.lastModified())
    previewCache.get(key)?.let { return it }

    val duration = file.inputStream().use { input ->
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(input.fd)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } finally {
            retriever.release()
        }
    }
    if (duration == null || duration <= 0) return null
    VoicePreview(duration).also { previewCache.put(key, it) }
}.getOrNull()
