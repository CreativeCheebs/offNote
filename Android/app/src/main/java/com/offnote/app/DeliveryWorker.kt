package com.offnote.app

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Background retry pass: walk every unprocessed row, attempt delivery to
 * each remaining target, and
 * narrow the row's targets to only what's still undelivered on partial
 * success - never re-post to a target that already succeeded.
 */
class DeliveryWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    private fun nowIso(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    override suspend fun doWork(): Result {
        val dao = NoteDatabase.get(applicationContext).noteDao()
        val config = ConfigStore.load(applicationContext)

        for (note in dao.pending()) {
            val targets = when (val plan = planTargets(note.targets, note.tags, config)) {
                is TargetPlan.NoDestination -> {
                    // Never report "Delivered" for a note that went nowhere:
                    // keep it pending with a visible, retryable error.
                    dao.markError(note.id, NO_DESTINATION_ERROR)
                    continue
                }
                is TargetPlan.Deliver -> {
                    if (plan.rerouted) dao.updateTargets(note.id, plan.targets.joinToString(","))
                    plan.targets
                }
            }

            val remaining = mutableListOf<String>()
            val errors = mutableListOf<String>()
            for (name in targets) {
                if (dao.byId(note.id) == null) break
                val connection = config.connection(name)
                val failure = if (connection == null) {
                    RuntimeException("routing points to connection '$name' which is not defined")
                } else if (note.kind == "voice" || note.kind == "ink") {
                    // Attachment notes: copy the recorded/inked file into the
                    // destination folder instead of posting text.
                    val file = File(applicationContext.filesDir, note.data)
                    if (!file.isFile) {
                        RuntimeException("the ${note.kind} file for this note is missing")
                    } else {
                        NoteDelivery.deliverAttachment(applicationContext, connection, file, note.createdAt)
                    }
                } else {
                    NoteDelivery.deliver(applicationContext, connection, note.data, note.createdAt, note.id)
                }
                if (failure != null) {
                    remaining.add(name)
                    errors.add("$name: ${plainError(failure)}")
                }
            }

            if (remaining.isEmpty()) {
                dao.markProcessed(note.id, nowIso())
            } else {
                dao.updateTargets(note.id, remaining.joinToString(","))
                dao.markError(note.id, errors.joinToString("; "))
            }
        }
        return Result.success()
    }

    companion object {
        /** Turns platform network errors into plain words; other messages pass through. */
        internal fun plainError(failure: Throwable): String {
            val message = failure.message.orEmpty()
            return when {
                message.contains("Cleartext HTTP traffic", ignoreCase = true) ||
                    message.contains("CLEARTEXT communication", ignoreCase = true) ->
                    "this address starts with http://. The phone only sends over https:// - use the https address in Settings."
                failure is java.net.UnknownHostException ->
                    "could not find that address. Check the network or Tailscale."
                failure is java.net.ConnectException || failure is java.net.SocketTimeoutException ->
                    "could not reach it right now. It will try again."
                failure is javax.net.ssl.SSLException ->
                    "the secure connection failed. Check the https address."
                else -> message
            }
        }

        /** Stored in Room and shown in Notes. Never contains note text. */
        const val NO_DESTINATION_ERROR =
            "no destination configured: set a default connection or a matching tag rule in Settings, then retry"

        /**
         * Qt `retryPending` parity: a row saved with no targets (no default,
         * no matching tag, or an unreadable config at save time) is routed
         * again with the current config. Routing uses the stored `tags`
         * column, never `data`, because voice/ink rows keep a file path there.
         * If routing still finds nothing, the note must stay pending.
         */
        internal fun planTargets(storedTargets: String, storedTags: String, config: AppConfig): TargetPlan {
            val targets = splitList(storedTargets)
            if (targets.isNotEmpty()) return TargetPlan.Deliver(targets, rerouted = false)
            val rerouted = TagRouter.resolveTargets(config, splitList(storedTags))
            return if (rerouted.isEmpty()) TargetPlan.NoDestination else TargetPlan.Deliver(rerouted, rerouted = true)
        }

        private fun splitList(value: String): List<String> =
            value.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }
}

internal sealed interface TargetPlan {
    data class Deliver(val targets: List<String>, val rerouted: Boolean) : TargetPlan
    data object NoDestination : TargetPlan
}
