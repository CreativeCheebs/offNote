#pragma once
#include "config.h"

// Same rules as the Android client (SettingsLogic.kt): a tag is a '#' at the start of
// the text or after whitespace, followed by non-space, non-'#' characters; trailing
// punctuation is trimmed; duplicates are dropped.
struct TagSpan {
    qsizetype start;
    qsizetype length;
};
// UTF-16 ranges, shared by routing and the editor's syntax highlighting.
QList<TagSpan> tagSpans(const QString &text);
QStringList extractTags(const QString &text);
// Connections mapped by the note's tags (deduplicated), or the default connection.
QStringList resolveTargets(const AppConfig &config, const QStringList &tags);
