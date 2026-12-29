#pragma once
#include "appearance.h"

#include <QFont>
#include <QPalette>

class QTextEdit;
class TagHighlighter;

struct ThemeColors {
    QString page, surface, ink, muted, accent, soft, onAccent, outline, line, error, success;
    QString css(QString rules) const;
    QPalette palette() const;
};

ThemeColors themeColors(const Appearance &a);
QFont noteFont(const Appearance &a);
void styleNoteEditor(QTextEdit *editor, TagHighlighter *tags, const Appearance &a);
