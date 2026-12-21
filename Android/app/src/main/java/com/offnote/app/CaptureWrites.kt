package com.offnote.app

import android.content.Context
import com.offnote.shared.InkPage
import com.offnote.shared.settings.RecordingMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import java.io.File

// A save can outlive the Activity that initiated it. The Activity can also
// await the same write when it stops, without running it a second time.
internal val captureWrites = CoroutineScope(Dispatchers.IO)

internal suspend fun saveInk(context: Context, page: InkPage) {
    val path = InkRenderer.render(context, page)
    NoteRepository.saveAttachment(context, "ink", path, source = "ink")
}

internal class VoiceCapture(context: Context, private val source: String) {
    private val app = context.applicationContext
    private var session: Session? = null

    private class Session {
        val started = CompletableDeferred<Result<VoiceRecorder>>()
        val stop = CompletableDeferred<Unit>()
        lateinit var written: Deferred<Result<RecordingMode>>
        @Volatile var recorder: VoiceRecorder? = null
    }

    val active: Boolean get() = session != null

    // Called from the main thread. Only the worker starts or stops the recorder.
    suspend fun start(): Result<Unit> {
        if (session != null) return Result.failure(IllegalStateException("Recording already started"))
        val current = Session()
        session = current
        current.written = captureWrites.async {
            val started = runCatching {
                val quality = AudioQuality.fromName(ConfigStore.load(app).transcription.audioQuality)
                VoiceRecorder(app).apply { start(quality) }
            }
            current.recorder = started.getOrNull()
            current.started.complete(started)
            started.mapCatching { recorder ->
                current.stop.await()
                current.recorder = null
                val file = checkNotNull(recorder.stop())
                saveVoice(file)
            }
        }
        val result = current.started.await()
        if (result.isFailure && session === current) session = null
        return result.map { }
    }

    fun amplitude(): Float = session?.recorder?.pollAmplitude() ?: 0f

    fun finish(): Deferred<Result<RecordingMode>>? = session?.let { current ->
        current.stop.complete(Unit)
        current.written
    }

    fun reset(write: Deferred<*>): Boolean {
        if (session?.written !== write) return false
        session = null
        return true
    }

    private suspend fun saveVoice(file: File): RecordingMode {
        val config = ConfigStore.load(app).transcription
        val mode = RecordingMode.fromName(config.defaultMode)
        NoteRepository.saveAttachment(
            app, "voice", VoiceRecorder.relativePath(app, file), source = source,
            transcribeState = if (mode == RecordingMode.NEVER) "none" else "pending",
        )
        if (mode == RecordingMode.NOW && config.enabled) TranscribeWorker.enqueue(app)
        return mode
    }
}
