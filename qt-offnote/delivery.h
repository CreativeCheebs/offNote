#pragma once
#include "config.h"

#include <QDateTime>
#include <functional>
#include <memory>

// Writes `text` to one destination. Returns false and fills `error` on failure. Never
// logs the note text or the sidecar token.
// `clientId` lets the sidecar dedupe retries of the same note; empty generates a one-off id
// (the "Send test note" path).
bool writeToConnection(const Connection &conn, const QString &text, QString *error, const QDateTime &created = QDateTime(),
                       const QString &clientId = QString());

// Stable across retries: qt-<created_at epoch ms>-<notes.id>.
QString noteClientId(const QString &createdAtIso, qint64 noteId);
// The JSON body POSTed to <sidecar>/append.
QByteArray buildAffinePayload(const QString &connector, const QString &formattedText, const QDate &date, const QString &clientId);

// All destinations use a timestamped bullet with indented continuation lines.
QString formatNote(const QString &text, const QDateTime &when);
bool writeMarkdown(const QString &dir, const QString &text, const QDateTime &now, QString *error);
bool writeLogseq(const QString &dir, const QString &text, const QDateTime &now, QString *error);

struct NoteRow;
// The text filed for a pulled voice or drawing note: the transcript plus where the
// recording is ("(audio: offnote-....m4a)" when copied next to it, otherwise
// "(audio on server)" / "(audio not uploaded yet)"). Text notes come back unchanged.
QString pulledNoteText(const NoteRow &row, const QString &copiedName);
// offnote-<yyyy-MM-dd-HHmmss>.<ext> in local time, as the Android client names copied attachments.
QString attachmentCopyName(const QString &createdAtIso, const QString &sourcePath);

struct RetryResult {
    bool skipped = false;  // another pass was already running
    int delivered = 0;     // notes fully delivered in this pass
    int failed = 0;        // notes that still have undelivered targets
    int pending = 0;       // backlog size after the pass
    QString error;         // config/database problem, if any
};

// Attempts delivery of every pending note. Each row's `targets` shrinks to what is still
// undelivered, so a retry never re-sends to a destination that already succeeded. A row
// with no targets (queued before routing existed) is routed from the current config
// instead of being dropped. Notes pulled from the account are only ever filed to
// approved Markdown / Obsidian / Logseq folders, never to AFFiNE; a downloaded voice
// recording is copied next to the daily file. Call from a worker thread; overlapping
// calls are skipped.
RetryResult retryPending();

// Runs retryPending() on a worker thread. kick() and onFinished are used on the UI thread.
class Delivery {
public:
    std::function<void(const RetryResult &)> onFinished;
    void kick();
    static void waitForIdle(int msecs);

private:
    bool running = false;
    bool again = false;
    std::shared_ptr<bool> alive = std::make_shared<bool>(true);
};
