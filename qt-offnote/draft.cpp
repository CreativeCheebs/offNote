#include "draft.h"

#include "config.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QSaveFile>

namespace {
const char kHeader[] = "offnote-draft 1 ";
const qint64 kMaxDraftBytes = 4 * 1024 * 1024;
}  // namespace

QString draftPath() { return dataDir() + "/draft.txt"; }

QByteArray encodeDraft(const QString &text, const QDateTime &savedAt) {
    return QByteArray(kHeader) + savedAt.toUTC().toString(Qt::ISODate).toLatin1() + "\n" + text.toUtf8();
}

bool decodeDraft(const QByteArray &bytes, Draft *out) {
    if (!bytes.startsWith(kHeader)) return false;
    const qsizetype newline = bytes.indexOf('\n');
    if (newline < 0) return false;
    const QByteArray stamp = bytes.mid(sizeof(kHeader) - 1, newline - qsizetype(sizeof(kHeader) - 1));
    Draft d;
    d.savedAt = QDateTime::fromString(QString::fromLatin1(stamp), Qt::ISODate);
    d.text = QString::fromUtf8(bytes.mid(newline + 1));
    if (!d.savedAt.isValid() || d.text.trimmed().isEmpty()) return false;
    if (out) *out = d;
    return true;
}

bool saveDraft(const QString &path, const QString &text, const QDateTime &savedAt, QString *error) {
    if (text.trimmed().isEmpty()) {
        clearDraft(path);
        return true;
    }
    const QByteArray bytes = encodeDraft(text, savedAt);
    // Same limit as loadDraft: refuse rather than write a file that could never be restored.
    // The previous draft file is left untouched.
    if (bytes.size() > kMaxDraftBytes) {
        if (error) *error = QStringLiteral("the draft is too large to save");
        return false;
    }
    QDir().mkpath(QFileInfo(path).absolutePath());
    QSaveFile file(path);
    if (!file.open(QIODevice::WriteOnly) || file.write(bytes) != bytes.size() || !file.commit()) {
        if (error) *error = QStringLiteral("could not save the draft: ") + file.errorString();
        return false;
    }
    return true;
}

bool loadDraft(const QString &path, Draft *out) {
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly) || file.size() > kMaxDraftBytes) return false;
    return decodeDraft(file.readAll(), out);
}

void clearDraft(const QString &path) { QFile::remove(path); }
