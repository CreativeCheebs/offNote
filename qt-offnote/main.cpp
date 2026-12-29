#include "config.h"
#include "delivery.h"
#include "draft.h"
#include "router.h"
#include "settingswindow.h"
#include "shortcut.h"
#include "store.h"
#include "sync.h"
#include "taghighlighter.h"
#include "theme.h"

#include <QAbstractNativeEventFilter>
#include <QAction>
#include <QApplication>
#include <QCloseEvent>
#include <QCursor>
#include <QDateTime>
#include <QDir>
#include <QFrame>
#include <QGuiApplication>
#include <QHBoxLayout>
#include <QIcon>
#include <QKeyEvent>
#include <QLabel>
#include <QMenu>
#include <QMessageBox>
#include <QMouseEvent>
#include <QPointer>
#include <QPropertyAnimation>
#include <QScreen>
#include <QSystemTrayIcon>
#include <QTextCursor>
#include <QTextEdit>
#include <QTimer>
#include <QVBoxLayout>
#include <QWidget>
#include <QWindow>
#include <windows.h>

class CaptureWindow : public QWidget {
public:
    std::function<void()> onSaved;  // called after a note has been written to the outbox

    explicit CaptureWindow(const Appearance &initial) {
        setObjectName("capture");
        setWindowTitle("Offnote");
        setWindowFlags(Qt::Window | Qt::FramelessWindowHint);
        resize(480, 250);
        setMinimumSize(420, 210);
        auto *layout = new QVBoxLayout(this);
        layout->setContentsMargins(1, 1, 1, 1);
        layout->setSpacing(0);

        auto *content = new QFrame(this);
        content->setObjectName("content");
        auto *body = new QVBoxLayout(content);
        body->setContentsMargins(23, 21, 23, 21);
        body->setSpacing(12);
        auto *eyebrow = new QLabel("QUICK CAPTURE");
        eyebrow->setObjectName("eyebrow");
        body->addWidget(eyebrow);
        editor = new QTextEdit();
        editor->setAcceptRichText(false);
        tagHighlight = new TagHighlighter(editor->document());
        editor->setPlaceholderText("What’s on your mind?");
        body->addWidget(editor, 1);
        auto *footer = new QHBoxLayout();
        status = new QLabel();
        status->setObjectName("status");
        status->setWordWrap(true);
        footer->addWidget(status, 1);
        draftLabel = new QLabel();
        draftLabel->setObjectName("draft");
        draftLabel->setAccessibleName("Restored draft");
        draftLabel->hide();
        footer->addWidget(draftLabel);
        body->addLayout(footer);
        layout->addWidget(content, 1);
        setHotkey("Alt+Space");
        followTimer.setInterval(500);
        connect(&followTimer, &QTimer::timeout, this, [this] { followMouse(); });
        followTimer.start();
        saveTimer.setSingleShot(true);
        connect(&saveTimer, &QTimer::timeout, this, [this] {
            setFeedback(Hint);
            status->setText(hint);
            hideNote();
        });
        editor->installEventFilter(this);
        editor->setAccessibleName("Quick note");
        // Unsaved text survives Esc, a quit or a crash: it is written to draft.txt on hide and
        // about a second after typing stops, restored here, and cleared on save or when emptied.
        Draft restored;
        if (loadDraft(draftPath(), &restored)) {
            editor->setPlainText(restored.text);
            editor->moveCursor(QTextCursor::End);
            draftLabel->setText("Draft from " + restored.savedAt.toLocalTime().toString("HH:mm"));
            draftLabel->show();
        }
        draftTimer.setSingleShot(true);
        connect(&draftTimer, &QTimer::timeout, this, [this] { flushDraft(); });
        connect(editor, &QTextEdit::textChanged, this, [this] {
            draftChanged = true;
            if (editor->toPlainText().trimmed().isEmpty()) {
                draftTimer.stop();
                flushDraft();
            } else {
                draftTimer.start(1000);
            }
        });
        fade = new QPropertyAnimation(this, "windowOpacity", this);
        fade->setDuration(70);
        fade->setEasingCurve(QEasingCurve::OutCubic);
        connect(fade, &QPropertyAnimation::finished, this, [this] {
            if (hiding) { hide(); setWindowOpacity(1.0); hiding = false; }
        });
        connect(editor, &QTextEdit::redoAvailable, this, [this](bool available) {
            if (!available) styleNoteEditor(editor, tagHighlight, appearance);
        }, Qt::QueuedConnection);
        applyAppearance(initial);
    }
    void applyAppearance(const Appearance &a) {
        colors = themeColors(a);
        appearance = a;
        fade->setDuration(a.reading() ? 0 : 70);
        setStyleSheet(colors.css(
            "QWidget#capture { background: @line; }"
            "QFrame#content { background: @page; }"
            "QLabel { background: transparent; color: @ink; }"
            "QLabel#eyebrow { color: @accent; font-weight: 700; letter-spacing: 2px; }"
            "QLabel#status, QLabel#draft { color: @muted; }"
            "QTextEdit { background: @surface; color: @ink; placeholder-text-color: @muted; border: 1px solid @outline;"
            " border-radius: 10px; padding: 11px; selection-background-color: @accent; selection-color: @onAccent; }"
            "QTextEdit:hover, QTextEdit:focus { border-color: @accent; }"
            "QScrollBar:vertical { background: @surface; width: 9px; }"
            "QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical { height: 0; }"
            "QScrollBar::handle:vertical { background: @outline; border-radius: 4px; min-height: 20px; }"
            "QScrollBar::handle:vertical:hover { background: @accent; }"));
        styleNoteEditor(editor, tagHighlight, a);
        setFeedback(feedback);
    }
    // The footer hint follows the configured shortcut; empty text means no global hotkey.
    void setHotkey(const QString &text, const QString &saveText = "Alt+Enter") {
        const QString open = text.isEmpty() ? QString("OPEN FROM THE TRAY ICON")
                                            : text.toUpper().replace("+", " + ") + "  TO OPEN";
        QString save = "CTRL + ENTER";  // always works
        if (saveText != "Alt+Enter" && saveText != "Ctrl+Enter") save += " OR " + saveText.toUpper().replace("+", " + ");
        hint = open + "    ·    " + save + "  TO SAVE    ·    ESC  TO HIDE";
        status->setText(hint);
        setFeedback(Hint);
    }
    void setSaveShortcut(const Shortcut &s) { saveShortcut = s; }
    void showNotice(const QString &text) { status->setText(text); }
    // The window lives on the monitor holding the mouse: it opens there, and a
    // timer moves it along while it is visible so it follows the cursor across
    // screens. The move keeps the window's relative spot on the new screen and
    // never fires while a mouse button is held, so dragging the window (or
    // clicking anywhere) never fights the follow.
    void moveToCursorScreen() {
        QScreen *target = QGuiApplication::screenAt(QCursor::pos());
        if (!target) return;
        QScreen *here = screen();
        if (target == here) return;
        const QRect avail = target->availableGeometry();
        QPoint rel(80, 80);  // first show on this screen: a modest offset from the corner
        if (here) {
            const QRect from = here->availableGeometry();
            const double fx = from.width() > 1 ? double(pos().x() - from.x()) / from.width() : 0.0;
            const double fy = from.height() > 1 ? double(pos().y() - from.y()) / from.height() : 0.0;
            rel = QPoint(int(fx * avail.width()), int(fy * avail.height()));
        }
        rel.rx() = qBound(0, rel.x(), qMax(0, avail.width() - width()));
        rel.ry() = qBound(0, rel.y(), qMax(0, avail.height() - height()));
        move(avail.topLeft() + rel);
    }
    void followMouse() {
        if (!isVisible() || isMinimized()) return;
        if (QApplication::mouseButtons() != Qt::NoButton) return;
        moveToCursorScreen();
    }
    void openNote() {
        saveTimer.stop();  // a reopen must not be hidden by the previous save's timer
        setFeedback(Hint);
        status->setText(hint);
        fade->stop();
        hiding = false;
        setWindowOpacity(0.0);
        moveToCursorScreen();
        showNormal();
        raise();
        activateWindow();
        fade->setStartValue(0.0);
        fade->setEndValue(1.0);
        fade->start();
        editor->setFocus();
    }
    // Writes the box's text to draft.txt if it changed since the last write (blank text removes it).
    void flushDraft() {
        draftTimer.stop();
        if (!draftChanged) return;
        const QString text = editor->toPlainText();
        // Only clear the flag on success so a failed write is retried on the next flush.
        if (!saveDraft(draftPath(), text, QDateTime::currentDateTimeUtc(), nullptr)) return;
        draftChanged = false;
        if (text.trimmed().isEmpty()) draftLabel->hide();
    }
    void toggleNote() { isVisible() && !isMinimized() ? hideNote() : openNote(); }

protected:
    void mousePressEvent(QMouseEvent *event) override {
        if (event->button() == Qt::LeftButton && windowHandle()) windowHandle()->startSystemMove();
        else QWidget::mousePressEvent(event);
    }
    void closeEvent(QCloseEvent *event) override { hideNote(); event->ignore(); }
    bool eventFilter(QObject *watched, QEvent *event) override {
        if (watched == editor && event->type() == QEvent::KeyPress) {
            auto *key = static_cast<QKeyEvent *>(event);
            if (key->key() == Qt::Key_Escape) { hideNote(); return true; }
            if (isSaveKey(key)) { saveNote(); return true; }
        }
        return QWidget::eventFilter(watched, event);
    }

private:
    bool isSaveKey(const QKeyEvent *key) const {
        const bool enter = key->key() == Qt::Key_Return || key->key() == Qt::Key_Enter;
        if (enter && (key->modifiers() & (Qt::ControlModifier | Qt::AltModifier))) return true;  // always work
        if (!saveShortcut.valid() || key->nativeVirtualKey() != saveShortcut.vk) return false;
        unsigned mods = 0;
        if (key->modifiers() & Qt::ControlModifier) mods |= kModControl;
        if (key->modifiers() & Qt::AltModifier) mods |= kModAlt;
        if (key->modifiers() & Qt::ShiftModifier) mods |= kModShift;
        if (key->modifiers() & Qt::MetaModifier) mods |= kModWin;
        return mods == saveShortcut.mods;
    }
    enum Feedback { Hint, Saved, Error };
    void setFeedback(Feedback state) {
        feedback = state;
        // A quiet border and message keep the reading surface steady on save.
        editor->setStyleSheet(state == Saved ? colors.css(
            "QTextEdit, QTextEdit:hover, QTextEdit:focus { border: 2px solid @success; " +
            QString(appearance.reading() ? "}" : "background: #173e2b; }")) : QString());
        status->setStyleSheet(state == Hint ? QString() : colors.css(state == Saved
            ? "QLabel#status { color: @success; font-weight: bold; }" : "QLabel#status { color: @error; }"));
    }
    void showSaved(const QString &message, int holdMs) {
        setFeedback(Saved);
        status->setText(message);
        saveTimer.start(holdMs);
    }
    void showError(const QString &message) {
        setFeedback(Error);
        status->setText(message);
    }
    void hideNote() {
        flushDraft();
        if (!isVisible()) return;
        fade->stop();
        hiding = true;
        fade->setStartValue(windowOpacity());
        fade->setEndValue(0.0);
        fade->start();
    }
    // The note is written to the local outbox first, with its tags and routed destinations;
    // delivery happens in the background, so saving never waits on the network.
    void saveNote() {
        const QString note = editor->toPlainText().trimmed();
        if (note.isEmpty()) { showError("Write a note first."); return; }

        AppConfig config;
        QString configError;
        const bool configOk = loadConfig(config, &configError);
        const QStringList tags = extractTags(note);
        // With an unreadable config the note is still saved (no targets); delivery routes it later.
        const QStringList targets = configOk ? resolveTargets(config, tags) : QStringList();

        Store store;
        QString error;
        if (!store.open(dbPath(), &error) ||
            !store.insert(QDateTime::currentDateTimeUtc().toString(Qt::ISODate), note, tags.join(','), targets.join(','), "qt", &error)) {
            showError(error.isEmpty() ? QString("Could not save the note.") : error);
            return;  // the text stays in the box
        }
        // Saved to the outbox: the draft goes now, not on a timer, so a crash cannot bring it back.
        draftTimer.stop();
        clearDraft(draftPath());
        editor->clear();
        // clear() drops the paragraph format along with the saved note.
        styleNoteEditor(editor, tagHighlight, appearance);
        draftChanged = false;
        draftLabel->hide();
        if (!configOk) showSaved("Saved locally. config.yaml has a problem: open Settings from the tray", 1800);
        else if (targets.isEmpty()) showSaved("Saved locally, but no default connection is set: open Settings", 1800);
        else showSaved("Saved to local outbox", 500);
        if (onSaved) onSaved();
    }
    QTextEdit *editor;
    TagHighlighter *tagHighlight;
    ThemeColors colors;
    Feedback feedback = Hint;
    Appearance appearance;
    QLabel *status;
    QPropertyAnimation *fade;
    QTimer saveTimer;
    QTimer followTimer;
    QTimer draftTimer;
    QLabel *draftLabel;
    bool draftChanged = false;
    QString hint;
    Shortcut saveShortcut;
    bool hiding = false;
};

class HotkeyFilter : public QAbstractNativeEventFilter {
public:
    explicit HotkeyFilter(CaptureWindow *window) : window(window) {}
    std::function<void()> onSettings;
    UINT settingsMessage = 0;
    bool nativeEventFilter(const QByteArray &, void *message, qintptr *) override {
        MSG *msg = static_cast<MSG *>(message);
        if (msg->message == settingsMessage && onSettings) { onSettings(); return true; }
        if (msg->message == WM_HOTKEY && msg->wParam == 1) { window->toggleNote(); return true; }
        return false;
    }
private:
    CaptureWindow *window;
};

int main(int argc, char **argv) {
    const UINT settingsMessage = RegisterWindowMessageW(L"Offnote.OpenSettings.1");
    HANDLE instance = CreateMutexW(nullptr, FALSE, L"Local\\Offnote.Qt.SingleInstance");
    if (instance && GetLastError() == ERROR_ALREADY_EXISTS) {
        PostMessageW(HWND_BROADCAST, settingsMessage, 0, 0);
        CloseHandle(instance);
        return 0;
    }
    QApplication app(argc, argv);
    app.setQuitOnLastWindowClosed(false);
    const QIcon icon(":/app.png");
    app.setWindowIcon(icon);

    Appearance appearance = loadAppearance();
    app.setPalette(themeColors(appearance).palette());
    CaptureWindow window(appearance);
    HotkeyFilter filter(&window);
    app.installNativeEventFilter(&filter);
    const HWND hwnd = reinterpret_cast<HWND>(window.winId());

    Delivery delivery;
    Sync sync;
    QPointer<SettingsWindow> settings;
    Shortcut registered;
    bool hotkeyOn = false;
    int pendingCount = 0;
    int failedCount = 0;

    QSystemTrayIcon tray(icon, &app);
    QMenu menu;
    QAction *outboxAction = nullptr;
    QAction *retryAction = nullptr;

    auto updateTray = [&] {
        tray.setToolTip(pendingCount > 0 ? QStringLiteral("Offnote - %1 note(s) waiting to be delivered").arg(pendingCount)
                                         : QStringLiteral("Offnote"));
        if (outboxAction) outboxAction->setText(pendingCount > 0 ? QStringLiteral("Delivery log (%1 waiting)").arg(pendingCount) : QStringLiteral("Delivery log"));
        if (retryAction) retryAction->setVisible(failedCount > 0);
    };

    // Reads config.yaml and applies it: save shortcut, hint text and the global hotkey. Returns
    // a warning for the caller to show, or an empty string when everything took effect.
    auto applyConfig = [&]() -> QString {
        AppConfig config;  // defaults (Alt+Space) if the file cannot be read
        QString error;
        const bool loaded = loadConfig(config, &error);
        const QString problem = loaded ? QString() : "Config problem: " + error;
        if (!loaded && hotkeyOn) return problem;  // keep what is registered
        const Shortcut want = parseShortcut(config.toggleNote);
        if (!want.valid() || want.mods == 0) return "The open-note shortcut in config.yaml is not valid; keeping the previous one.";
        window.setSaveShortcut(parseShortcut(config.saveNote));
        if (hotkeyOn && want.mods == registered.mods && want.vk == registered.vk) {
            window.setHotkey(config.toggleNote, config.saveNote);
            return problem;
        }
        const bool had = hotkeyOn;
        if (had) UnregisterHotKey(hwnd, 1);
        if (RegisterHotKey(hwnd, 1, want.mods | MOD_NOREPEAT, want.vk)) {
            registered = want;
            hotkeyOn = true;
            window.setHotkey(config.toggleNote, config.saveNote);
            return problem;
        }
        hotkeyOn = had && RegisterHotKey(hwnd, 1, registered.mods | MOD_NOREPEAT, registered.vk);
        if (!hotkeyOn) window.setHotkey(QString());
        return QStringLiteral("%1 is already used by another program; the previous shortcut was kept.").arg(config.toggleNote);
    };

    auto openSettings = [&](SettingsWindow::Page page) {
        if (!settings) {
            AppConfig config;
            QString error;
            if (!loadConfig(config, &error)) {
                // Never open the editor on an unreadable file: saving would replace it with an empty config.
                QMessageBox::warning(nullptr, "Offnote Settings",
                                     "config.yaml could not be read, so Settings was not opened.\n\n" + error +
                                         "\n\nFix the file by hand (" + QDir::toNativeSeparators(configPath()) + "), then try again.");
                return;
            }
            settings = new SettingsWindow(config, [&] {
                const QString warning = applyConfig();
                sync.kick();
                return warning;
            }, [&] { delivery.kick(); }, [&] { sync.kick(); }, appearance, [&](const Appearance &changed) {
                appearance = changed;
                app.setPalette(themeColors(appearance).palette());
                window.applyAppearance(appearance);
            });
        }
        settings->showPage(page);
    };
    filter.settingsMessage = settingsMessage;
    filter.onSettings = [&] { openSettings(SettingsWindow::Connections); };

    delivery.onFinished = [&](const RetryResult &result) {
        if (!result.skipped && result.error.isEmpty()) {
            pendingCount = result.pending;
            failedCount = result.failed;
            updateTray();
        }
        if (settings) settings->refreshOutbox();
    };
    sync.onFinished = [&](const SyncResult &result) {
        if (result.settingsAdopted) {
            // config.yaml now holds the account's shared settings: apply them and file
            // anything waiting with the new routing.
            applyConfig();
            delivery.kick();
        }
        if (!settings || result.skipped) return;
        settings->accountSettingsSynced(result.settingsAdopted, result.settingsConflict);
        if (result.ok) settings->showSyncMessage("Last sync completed.", true);
        else settings->showSyncMessage(result.error, false);
    };
    window.onSaved = [&] {
        ++pendingCount;  // until the background pass reports the real number
        updateTray();
        delivery.kick();
        sync.kick();
    };

    menu.addAction("New note", &window, &CaptureWindow::openNote);
    outboxAction = menu.addAction("Delivery log");
    QObject::connect(outboxAction, &QAction::triggered, [&] { openSettings(SettingsWindow::Outbox); });
    QObject::connect(menu.addAction("Settings..."), &QAction::triggered, [&] { openSettings(SettingsWindow::Connections); });
    QObject::connect(menu.addAction("Sign in to your account..."), &QAction::triggered, [&] { openSettings(SettingsWindow::Sync); });
    retryAction = menu.addAction("Retry pending now");
    QObject::connect(retryAction, &QAction::triggered, [&] { delivery.kick(); });
    QObject::connect(menu.addAction("Reload config"), &QAction::triggered, [&] {
        const QString warning = applyConfig();
        tray.showMessage("Offnote", warning.isEmpty() ? QString("Config reloaded.") : warning);
        delivery.kick();
        sync.kick();
    });
    menu.addSeparator();
    menu.addAction("Quit", &app, &QApplication::quit);
    tray.setContextMenu(&menu);
    QObject::connect(&tray, &QSystemTrayIcon::activated, &window, [&](QSystemTrayIcon::ActivationReason reason) {
        if (reason == QSystemTrayIcon::Trigger || reason == QSystemTrayIcon::DoubleClick) window.openNote();
    });
    tray.show();

    const QString warning = applyConfig();
    if (!warning.isEmpty()) window.showNotice(warning);
    {
        Store store;
        QString ignored;
        if (store.open(dbPath(), &ignored)) { pendingCount = store.pendingCount(); failedCount = store.failedCount(); }
        updateTray();
    }

    // Deliver and sync after startup and every 30 seconds. Both paths retry
    // from the durable local outbox and sync never gets between save and local persistence.
    QTimer sweep;
    QObject::connect(&sweep, &QTimer::timeout, [&] { delivery.kick(); sync.kick(); });
    sweep.start(30000);
    delivery.kick();
    sync.kick();

    QObject::connect(&app, &QApplication::aboutToQuit, [&] {
        tray.hide();
        window.flushDraft();
        Delivery::waitForIdle(5000);
        Sync::waitForIdle(5000);
    });

    openSettings(loadSyncToken().isEmpty() ? SettingsWindow::Sync : SettingsWindow::Connections);
    const int result = app.exec();
    if (hotkeyOn) UnregisterHotKey(hwnd, 1);
    if (instance) CloseHandle(instance);
    return result;
}
