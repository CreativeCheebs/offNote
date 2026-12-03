#pragma once
#include "router.h"

#include <QSyntaxHighlighter>
#include <QTextCharFormat>

class TagHighlighter : public QSyntaxHighlighter {
public:
    using QSyntaxHighlighter::QSyntaxHighlighter;

protected:
    void highlightBlock(const QString &text) override {
        QTextCharFormat format;
        format.setForeground(QColor("#7de3e8"));
        format.setBackground(QColor("#233e48"));
        format.setFontWeight(QFont::Bold);
        for (const auto &span : tagSpans(text))
            setFormat(span.start, span.length, format);
    }
};
