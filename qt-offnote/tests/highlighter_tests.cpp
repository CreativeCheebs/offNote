#include "../taghighlighter.h"

#include <QGuiApplication>
#include <QTextBlock>
#include <QTextCursor>
#include <QTextDocument>
#include <QTextLayout>
#include <cstdio>

int main(int argc, char **argv) {
    qputenv("QT_QPA_PLATFORM", "offscreen");
    QGuiApplication app(argc, argv);
    QTextDocument doc;
    TagHighlighter highlighter(&doc);
    int failures = 0;
    const auto check = [&](bool ok) { if (!ok) ++failures; };
    for (const auto &text : QStringList{
             "#work #work, #nested/tag #todo!", "# heading a#b.com ##no #!!!",
             QString::fromUtf8("\xf0\x9f\x98\x80 #caf\xc3\xa9 #\xf0\x90\x90\x80!"),
             "first\n#idea second", "#one#two #three"}) {
        doc.setPlainText(text);
        highlighter.rehighlight();
        for (auto block = doc.begin(); block.isValid(); block = block.next()) {
            const auto spans = tagSpans(block.text());
            const auto formats = block.layout()->formats();
            check(formats.size() == spans.size());
            for (qsizetype i = 0; i < qMin(formats.size(), spans.size()); ++i) {
                check(formats[i].start == spans[i].start && formats[i].length == spans[i].length);
                check(formats[i].format.foreground().color() == QColor("#7de3e8"));
            }
        }
        check(doc.toPlainText() == text);  // highlighting never changes saved text
    }
    // A newly typed tag is highlighted; deleting its name removes the highlight.
    doc.setPlainText("#");
    QTextCursor cursor(&doc);
    cursor.movePosition(QTextCursor::End);
    cursor.insertText("work");
    highlighter.rehighlight();
    check(doc.begin().layout()->formats().size() == 1);
    for (int i = 0; i < 4; ++i) cursor.deletePreviousChar();
    highlighter.rehighlight();
    check(doc.begin().layout()->formats().isEmpty());
    doc.undo();
    highlighter.rehighlight();
    check(doc.begin().layout()->formats().size() == 1);
    std::printf("highlighter: %d failure(s)\n", failures);
    return failures ? 1 : 0;
}
