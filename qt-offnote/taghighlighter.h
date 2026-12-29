#pragma once
#include "router.h"

#include <QSyntaxHighlighter>
#include <QTextCharFormat>

class TagHighlighter : public QSyntaxHighlighter {
public:
    using QSyntaxHighlighter::QSyntaxHighlighter;

    void setColors(const QColor &ink, const QColor &background) {
        if (ink == foreground && background == fill) return;
        foreground = ink;
        fill = background;
        rehighlight();
    }

protected:
    void highlightBlock(const QString &text) override {
        QTextCharFormat format;
        format.setForeground(foreground);
        format.setBackground(fill);
        format.setFontWeight(QFont::Bold);
        for (const auto &span : tagSpans(text))
            setFormat(span.start, span.length, format);
    }

private:
    QColor foreground{"#7de3e8"};
    QColor fill{"#233e48"};
};
