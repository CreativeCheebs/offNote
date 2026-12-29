#include "theme.h"
#include "taghighlighter.h"

#include <QApplication>
#include <QFontInfo>
#include <QSignalBlocker>
#include <QTextBlock>
#include <QTextEdit>
#include <windows.h>

ThemeColors themeColors(const Appearance &a) {
    HIGHCONTRASTW contrast{sizeof(HIGHCONTRASTW)};
    if (SystemParametersInfoW(SPI_GETHIGHCONTRAST, sizeof(contrast), &contrast, 0)
        && (contrast.dwFlags & HCF_HIGHCONTRASTON)) {
        const auto systemColor = [](int role) {
            const COLORREF c = GetSysColor(role);
            return QColor(GetRValue(c), GetGValue(c), GetBValue(c)).name();
        };
        const auto paper = systemColor(COLOR_WINDOW), text = systemColor(COLOR_WINDOWTEXT);
        return {paper, paper, text, text, systemColor(COLOR_HIGHLIGHT), paper,
                systemColor(COLOR_HIGHLIGHTTEXT), text, text, text, text};
    }
    ThemeColors c;
    QString strong;
    if (a.theme == "paper") {
        c = {"#e9e2d4", "#f3eddf", "#50483b", "#655b4a", "#76492e", "#e2d3b9",
             "#fff9ed", "#80715b", "#d1c5ae", "#942c30", "#365d3f"};
        strong = "#281f16";
    } else if (a.theme == "sage") {
        c = {"#cdd3c7", "#dcded3", "#384b42", "#44584d", "#25583e", "#c2d1bf",
             "#f3f8ef", "#607366", "#b1bcad", "#892f2d", "#24553a"};
        strong = "#14261e";
    } else if (a.theme == "night") {
        c = {"#1a1b1b", "#232526", "#d2d0ca", "#b3b3ad", "#e1bf90", "#383733",
             "#352712", "#858780", "#424543", "#ffaaa2", "#94d6ae"};
        strong = "#faf9f6";
    } else {
        // Original desktop dark palette.
        return {"#15171d", "#20242e", "#eef0f7", "#aab1c5", "#9eb0ff", "#2b3350",
                "#151b35", "#68738a", "#363b48", "#ff8a7a", "#5ae08a"};
    }
    if (a.strong) c.ink = c.muted = c.outline = strong;
    return c;
}

QString ThemeColors::css(QString rules) const {
    return rules.replace("@page", page).replace("@surface", surface).replace("@ink", ink)
        .replace("@muted", muted).replace("@accent", accent).replace("@soft", soft)
        .replace("@onAccent", onAccent).replace("@outline", outline).replace("@line", line)
        .replace("@error", error).replace("@success", success);
}

QPalette ThemeColors::palette() const {
    QPalette p;
    p.setColor(QPalette::Window, QColor(page));
    p.setColor(QPalette::Base, QColor(surface));
    p.setColor(QPalette::AlternateBase, QColor(page));
    p.setColor(QPalette::WindowText, QColor(ink));
    p.setColor(QPalette::Text, QColor(ink));
    p.setColor(QPalette::Button, QColor(surface));
    p.setColor(QPalette::ButtonText, QColor(ink));
    p.setColor(QPalette::Mid, QColor(outline));
    p.setColor(QPalette::PlaceholderText, QColor(muted));
    p.setColor(QPalette::ToolTipBase, QColor(surface));
    p.setColor(QPalette::ToolTipText, QColor(ink));
    p.setColor(QPalette::Highlight, QColor(accent));
    p.setColor(QPalette::HighlightedText, QColor(onAccent));
    p.setColor(QPalette::Link, QColor(accent));
    p.setColor(QPalette::Disabled, QPalette::ButtonText, QColor(muted));
    return p;
}

QFont noteFont(const Appearance &a) {
    QFont font = QApplication::font();
    if (a.reading()) {
        font.setFamilies(a.serif ? QStringList{"Georgia", "Times New Roman"}
                                 : QStringList{"Verdana", font.family()});
        // At the normal 9 pt Windows UI default, 13.5 pt is 18 logical px.
        font.setPointSizeF(qMax(9.0, font.pointSizeF()) * a.noteSize / 12.0);
    } else {
        font.setPixelSize(15);
    }
    return font;
}

void styleNoteEditor(QTextEdit *editor, TagHighlighter *tags, const Appearance &a) {
    // Only change presentation. In particular, do not touch the active cursor,
    // replace the document, or schedule an autosave when switching themes.
    const QSignalBlocker block(editor);
    const auto c = themeColors(a);
    const auto font = noteFont(a);
    editor->setFont(font);
    editor->document()->setDefaultFont(font);
    editor->setPalette(c.palette());
    editor->setWordWrapMode(QTextOption::WrapAtWordBoundaryOrAnywhere);
    tags->setColors(QColor(a.reading() ? c.accent : "#7de3e8"), QColor(a.reading() ? c.soft : "#233e48"));
    const int height = a.reading() ? qRound(QFontInfo(font).pixelSize() * a.spacing / 100.0) : 0;
    auto *doc = editor->document();
    QTextCursor cursor(doc);
    // A format change would discard the user's redo stack. Capture reapplies
    // the spacing when the last redo is used or the next edit replaces it.
    if (doc->isRedoAvailable() || cursor.blockFormat().lineHeight() == height) return;
    const bool wasModified = doc->isModified();
    const bool hasEdits = doc->isUndoAvailable();
    QTextBlockFormat format;
    format.setLineHeight(height, height ? QTextBlockFormat::MinimumHeight : QTextBlockFormat::SingleHeight);
    cursor.select(QTextCursor::Document);
    // Never put a separate formatting step ahead of the user's last edit.
    cursor.joinPreviousEditBlock();
    cursor.mergeBlockFormat(format);
    cursor.endEditBlock();
    // Empty editors and freshly restored drafts have no edit to join.
    if (!hasEdits) doc->clearUndoRedoStacks();
    doc->setModified(wasModified);
}
