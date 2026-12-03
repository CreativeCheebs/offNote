#pragma once
#include <QByteArray>
#include <QDateTime>
#include <QString>

// The unsaved text of the capture window, kept in <data dir>/draft.txt so a hidden note
// survives a restart. Written atomically; never logged.
struct Draft {
    QString text;
    QDateTime savedAt;  // UTC
};

QString draftPath();

// File format: a header line "offnote-draft 1 <ISO-8601 UTC time>" then the text as UTF-8.
QByteArray encodeDraft(const QString &text, const QDateTime &savedAt);
// False for anything that is not a draft file or holds only whitespace.
bool decodeDraft(const QByteArray &bytes, Draft *out);

// Writes the draft atomically, or removes the file when the text is blank.
bool saveDraft(const QString &path, const QString &text, const QDateTime &savedAt, QString *error);
bool loadDraft(const QString &path, Draft *out);
void clearDraft(const QString &path);
