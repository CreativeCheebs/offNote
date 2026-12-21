package com.offnote.app

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Recording quality, chosen in Settings. Sizes are approximate for speech:
 * compact is fine for speech and keeps the transcription backlog small,
 * standard matches the previous fixed quality, high is clearest when the
 * transcription service mishears.
 */
enum class AudioQuality(val bitRate: Int, val sampleRate: Int) {
    COMPACT(48_000, 32_000),
    STANDARD(96_000, 44_100),
    HIGH(128_000, 44_100);

    companion object {
        /** Unknown names (for example a hand-edited typo) fall back to standard. */
        fun fromName(name: String): AudioQuality =
            values().firstOrNull { it.name.equals(name, ignoreCase = true) } ?: STANDARD
    }
}

/**
 * Records a voice note to the app's private `audio/` folder as AAC/m4a.
 *
 * While recording, [amplitude] (0..1, polled by the UI every ~100 ms) drives
 * the waveform animation - it is the real microphone loudness, not a fake
 * animation. Finished files are retained for the notes that reference them.
 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null

    fun start(quality: AudioQuality = AudioQuality.STANDARD): File {
        check(recorder == null) { "already recording" }
        val dir = File(context.filesDir, "audio")
        dir.mkdirs()

        val fmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        val file = File(dir, "offnote-${fmt.format(Date())}-${UUID.randomUUID()}.m4a")

        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(quality.bitRate)
            r.setAudioSamplingRate(quality.sampleRate)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            r.release()
            file.delete()
            throw e
        }

        recorder = r
        outputFile = file
        return file
    }

    /** Current loudness, 0..1, polled by the waveform on the UI thread. */
    @Synchronized
    fun pollAmplitude(): Float =
        recorder?.let { (it.maxAmplitude / 32767f).coerceIn(0f, 1f) } ?: 0f

    /** Stops and keeps the file; returns its absolute path. */
    @Synchronized
    fun stop(): File? {
        val r = recorder ?: return null
        val file = outputFile
        try {
            r.stop()
        } finally {
            r.release()
            recorder = null
        }
        return file
    }

    companion object {
        /** Same as [relativePath] without needing a recorder instance. */
        fun relativePath(context: Context, file: File): String =
            file.relativeTo(context.filesDir).invariantSeparatorsPath
    }
}
