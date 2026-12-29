#include "../settingswindow.h"
#include "../taghighlighter.h"

#include <QApplication>
#include <QCheckBox>
#include <QComboBox>
#include <QDir>
#include <QFontInfo>
#include <QListWidget>
#include <QPushButton>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTextBlock>
#include <QTextEdit>
#include <QToolButton>
#include <cmath>
#include <cstdio>

#define CHECK(test) do { if (!(test)) { std::printf("FAIL line %d: %s\n", __LINE__, #test); return 1; } } while (0)

static double luminance(const QString &hex) {
    const QColor c(hex);
    const auto channel = [](double v) { return v <= 0.04045 ? v / 12.92 : std::pow((v + 0.055) / 1.055, 2.4); };
    return 0.2126 * channel(c.redF()) + 0.7152 * channel(c.greenF()) + 0.0722 * channel(c.blueF());
}

static double ratio(const QString &fg, const QString &bg) {
    const double f = luminance(fg), b = luminance(bg);
    return (qMax(f, b) + 0.05) / (qMin(f, b) + 0.05);
}

int main(int argc, char **argv) {
    qputenv("QT_QPA_PLATFORM", "offscreen");
    QApplication app(argc, argv);
    QTemporaryDir scratch;
    CHECK(scratch.isValid());
    QStandardPaths::setTestModeEnabled(true);
    qputenv("OFFNOTE_TEST_DATA_DIR", scratch.path().toLocal8Bit());
    const QString renderDir = qEnvironmentVariable("OFFNOTE_TEST_RENDER_DIR");
    const auto render = [&](QWidget &widget, const QString &name) {
        app.processEvents();
        if (!renderDir.isEmpty()) widget.grab().save(QDir(renderDir).filePath(name + ".png"));
    };

    Appearance current;
    app.setPalette(themeColors(current).palette());
    QTextEdit editor;
    editor.setAcceptRichText(false);
    TagHighlighter tags(editor.document());
    const QString draft = "One line. #walk\nAnother line.\n" + QString(120, 'X');
    editor.setPlainText(draft);
    QTextCursor cursor(editor.document());
    cursor.setPosition(4);
    cursor.setPosition(9, QTextCursor::KeepAnchor);
    editor.setTextCursor(cursor);
    int edits = 0;
    QObject::connect(&editor, &QTextEdit::textChanged, [&] { ++edits; });
    bool configSaved = false;
    SettingsWindow window({}, [&] { configSaved = true; return QString(); }, [] {}, [] {}, current,
        [&](const Appearance &a) {
            current = a;
            app.setPalette(themeColors(current).palette());
            styleNoteEditor(&editor, &tags, current);
        });
    window.showPage(SettingsWindow::General);
    auto *navigation = window.findChild<QListWidget *>("nav");
    CHECK(navigation != nullptr);
    // Windows accessibility clients can select a list item without moving
    // the keyboard's current index. The selected page still needs to open.
    navigation->selectionModel()->select(navigation->model()->index(SettingsWindow::AppearancePage, 0),
                                         QItemSelectionModel::ClearAndSelect | QItemSelectionModel::Rows);
    app.processEvents();
    CHECK(navigation->currentRow() == SettingsWindow::AppearancePage);
    const auto combo = [&](const QString &name) -> QComboBox * {
        for (auto *c : window.findChildren<QComboBox *>()) if (c->accessibleName() == name) return c;
        return nullptr;
    };
    auto *theme = combo("Theme"), *size = combo("Note size"), *spacing = combo("Line spacing"), *face = combo("Typeface");
    auto *options = window.findChild<QToolButton *>();
    auto *sample = window.findChild<QTextEdit *>("noteSample");
    QCheckBox *strong = nullptr;
    for (auto *c : window.findChildren<QCheckBox *>()) if (c->text() == "Stronger contrast") strong = c;
    QPushButton *reset = nullptr;
    for (auto *b : window.findChildren<QPushButton *>()) if (b->text() == "Reset reading options") reset = b;
    CHECK(theme && size && spacing && face && options && sample && strong && reset);
    CHECK(theme->isVisible() && sample->isVisible());
    CHECK(theme->currentData() == "dark" && !options->isVisible());
    render(window, "dark");
    for (const auto &id : {"paper", "sage", "night"}) {
        theme->setCurrentIndex(theme->findData(id));
        if (!options->isChecked()) options->click();
        app.processEvents();
        CHECK(current.theme == id && loadAppearance().theme == id);
        CHECK(!editor.document()->isUndoAvailable() && !editor.document()->isModified());
        CHECK(options->isVisible() && size->isVisible() && !strong->isChecked());
        CHECK(editor.toPlainText() == draft && editor.textCursor().selectedText() == "line.");
        CHECK(editor.document()->begin().layout()->formats().size() == 1);
        CHECK(editor.document()->begin().layout()->formats()[0].format.foreground().color() == QColor(themeColors(current).accent));
        CHECK(QFontInfo(sample->document()->defaultFont()).pixelSize() >= 18);
        CHECK(editor.document()->begin().blockFormat().lineHeight() >= 30);
        for (bool enhanced : {false, true}) {
            strong->setChecked(enhanced);
            const auto c = themeColors(current);
            for (const auto &bg : {c.page, c.surface, c.soft}) {
                for (const auto &fg : {c.ink, c.muted, c.accent, c.error, c.success})
                    CHECK(ratio(fg, bg) >= 4.5);
                CHECK(ratio(c.outline, bg) >= 3);
            }
            CHECK(ratio(c.onAccent, c.accent) >= 4.5);
            if (!enhanced) render(window, id);
        }
        size->setCurrentIndex(2);
        spacing->setCurrentIndex(2);
        face->setCurrentIndex(1);
        CHECK(loadAppearance().strong && loadAppearance().serif);
        CHECK(loadAppearance().noteSize == 24 && loadAppearance().spacing == 200);
        CHECK(editor.document()->begin().blockFormat().lineHeight() >= 48);
        window.resize(700, 500);
        render(window, QString(id) + "-large");
        window.resize(820, 600);
    }
    theme->setCurrentIndex(theme->findData("paper"));
    CHECK(strong->isChecked() && size->currentIndex() == 2 && face->currentIndex() == 1);
    reset->click();
    CHECK(!strong->isChecked() && size->currentIndex() == 0 && spacing->currentIndex() == 1);
    CHECK(loadAppearance("sage").strong && loadAppearance("sage").serif);
    CHECK(editor.toPlainText() == draft && !edits && !configSaved && !QFile::exists(configPath()));
    CHECK(editor.textCursor().selectedText() == "line.");
    editor.insertPlainText("change");
    editor.undo();
    CHECK(editor.toPlainText() == draft);
    CHECK(editor.document()->isRedoAvailable());
    theme->setCurrentIndex(theme->findData("night"));
    CHECK(editor.document()->isRedoAvailable());
    editor.redo();
    CHECK(editor.toPlainText().startsWith("One change"));
    styleNoteEditor(&editor, &tags, current);
    CHECK(editor.document()->firstBlock().blockFormat().lineHeight() >= 48);
    editor.clear();
    styleNoteEditor(&editor, &tags, current);
    CHECK(!editor.document()->isUndoAvailable() && !editor.document()->isModified());
    editor.insertPlainText("A new note.\nMore text.");
    CHECK(editor.document()->lastBlock().blockFormat().lineHeight() >= 48);
    theme->setCurrentIndex(theme->findData("dark"));
    CHECK(!options->isVisible() && !size->isVisible() && !current.reading());
    CHECK(editor.document()->begin().blockFormat().lineHeight() == 0);
    std::puts("appearance: passed");
    return 0;
}
