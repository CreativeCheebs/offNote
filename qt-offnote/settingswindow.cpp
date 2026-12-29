#include "settingswindow.h"

#include "delivery.h"
#include "qrlogin.h"
#include "router.h"
#include "secstore.h"
#include "shortcut.h"
#include "store.h"
#include "sync.h"
#include "taghighlighter.h"
#include "version.h"
#include "qr/qrcodegen.hpp"

#include <QAbstractTextDocumentLayout>
#include <QApplication>
#include <QCheckBox>
#include <QCloseEvent>
#include <QComboBox>
#include <QCoreApplication>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QFileDialog>
#include <QFormLayout>
#include <QFontInfo>
#include <QFrame>
#include <QHBoxLayout>
#include <QHeaderView>
#include <QImage>
#include <QKeyEvent>
#include <QPainter>
#include <QPixmap>
#include <QLabel>
#include <QLineEdit>
#include <QListWidget>
#include <QMessageBox>
#include <QPointer>
#include <QPushButton>
#include <QScrollArea>
#include <QSettings>
#include <QSignalBlocker>
#include <QStackedWidget>
#include <QStyle>
#include <QStyleOptionButton>
#include <QTableWidget>
#include <QTextEdit>
#include <QThreadPool>
#include <QTimer>
#include <QToolButton>
#include <QUrl>
#include <QVBoxLayout>
#include <windows.h>

// All text in this window is plain ASCII on purpose: one glyph missing from the UI font makes
// Windows load fallback fonts, which cost hundreds of MB of memory in an earlier experiment.

namespace {

const char kRunKey[] = "HKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Run";
const char kRunValue[] = "OffnoteQt";

bool autostartEnabled() { return QSettings(kRunKey, QSettings::NativeFormat).contains(kRunValue); }

void setAutostart(bool on) {
    QSettings run(kRunKey, QSettings::NativeFormat);
    if (on) run.setValue(kRunValue, "\"" + QDir::toNativeSeparators(QCoreApplication::applicationFilePath()) + "\"");
    else run.remove(kRunValue);
}

void setInvalid(QWidget *w, bool invalid) {
    if (w->property("invalid").toBool() == invalid) return;
    w->setProperty("invalid", invalid);
    w->style()->unpolish(w);
    w->style()->polish(w);
}

void setTone(QLabel *label, const char *tone, const QString &text) {
    label->setProperty("tone", tone);
    label->setText(text);
    label->style()->unpolish(label);
    label->style()->polish(label);
}

QLabel *heading(const QString &title, const QString &hint) {
    const auto size = qMax(13, QFontInfo(QApplication::font()).pointSize() + 4);
    auto *l = new QLabel(QStringLiteral("<b style='font-size:%1pt'>%2</b><br>%3").arg(size).arg(title, hint));
    l->setTextFormat(Qt::RichText);
    l->setWordWrap(true);
    return l;
}

// The Windows style drops the arrow and check mark when a custom background
// is used. Keep the native focus, keyboard and accessibility behaviour and
// draw just these two indicators with the active palette.
class SettingsCombo : public QComboBox {
    void paintEvent(QPaintEvent *event) override {
        QComboBox::paintEvent(event);
        QPainter p(this);
        p.setRenderHint(QPainter::Antialiasing);
        p.setPen(QPen(palette().text().color(), 1.8, Qt::SolidLine, Qt::RoundCap, Qt::RoundJoin));
        const int x = width() - 16, y = height() / 2;
        p.drawPolyline(QPolygon{QPoint(x - 4, y - 2), QPoint(x, y + 2), QPoint(x + 4, y - 2)});
    }
};

class SettingsCheck : public QCheckBox {
public:
    using QCheckBox::QCheckBox;
    void paintEvent(QPaintEvent *event) override {
        QCheckBox::paintEvent(event);
        QStyleOptionButton option;
        initStyleOption(&option);
        const QRect box = style()->subElementRect(QStyle::SE_CheckBoxIndicator, &option, this);
        QPainter p(this);
        p.setRenderHint(QPainter::Antialiasing);
        p.setBrush(isChecked() ? palette().highlight() : palette().base());
        p.setPen(isChecked() ? palette().highlight().color() : palette().mid().color());
        p.drawRoundedRect(box.adjusted(0, 0, -1, -1), 3, 3);
        if (isChecked()) {
            p.translate(box.topLeft());
            p.setPen(QPen(palette().highlightedText().color(), 2, Qt::SolidLine, Qt::RoundCap, Qt::RoundJoin));
            p.drawPolyline(QPolygon{QPoint(3, 8), QPoint(6, 11), QPoint(12, 4)});
        }
    }
};

QPushButton *makeButton(const QString &text, const char *role = nullptr) {
    auto *b = new QPushButton(text);
    b->setAutoDefault(false);
    b->setCursor(Qt::PointingHandCursor);
    if (role) b->setProperty("role", role);
    return b;
}

bool finishSyncConnection(const QString &serverUrl, const QString &token, const QString &username, QString *error) {
    if (!saveSyncCredential({token, serverUrl, username}, error)) {
        QString ignored;
        revokeSyncDevice(serverUrl, token, &ignored);
        return false;
    }
    if (!bindSyncAccount(serverUrl, token, username, error)) {
        clearSyncToken();
        QString ignored;
        revokeSyncDevice(serverUrl, token, &ignored);
        return false;
    }
    return true;
}

QString computerName() {
    wchar_t name[MAX_COMPUTERNAME_LENGTH + 1] = {};
    DWORD length = MAX_COMPUTERNAME_LENGTH + 1;
    if (GetComputerNameW(name, &length) && length > 0)
        return QString::fromWCharArray(name, static_cast<int>(length));
    return QStringLiteral("Windows PC");
}

const char kStyle[] = R"qss(
    QWidget#settings, QWidget#page, QScrollArea, QScrollArea > QWidget > QWidget, QMessageBox { background: @page; }
    QLabel { background: transparent; color: @ink; }
    QLabel[tone="error"] { color: @error; }
    QLabel[tone="ok"] { color: @success; }
    QLabel[tone="muted"] { color: @muted; }
    QLabel[tone="warn"] { color: @accent; }
    QListWidget#nav { background: @surface; border: none; border-right: 1px solid @line; padding-top: 8px; }
    QListWidget#nav::item { padding: 10px 16px; color: @muted; border-left: 3px solid transparent; }
    QListWidget#nav::item:selected { background: @soft; color: @accent; border-left: 3px solid @accent; }
    QListWidget#nav::item:hover:!selected { background: @page; }
    QListWidget#connList, QFrame#tryBox, QTextEdit#noteSample { background: @surface; border: 1px solid @line; border-radius: 8px; padding: 4px; }
    QListWidget#connList::item { padding: 8px 10px; border-radius: 6px; }
    QListWidget#connList::item:selected { background: @soft; color: @ink; }
    QLineEdit, QComboBox { background: @surface; color: @ink; placeholder-text-color: @muted; border: 1px solid @outline; border-radius: 7px;
        padding: 7px 9px; selection-background-color: @accent; selection-color: @onAccent; min-height: 18px; }
    QLineEdit:hover, QComboBox:hover { border-color: @accent; }
    QLineEdit:focus, QComboBox:focus, QPushButton:focus, QToolButton:focus { border: 2px solid @accent; }
    QLineEdit[invalid="true"], QComboBox[invalid="true"] { border-color: @error; }
    QComboBox::drop-down { border: none; width: 22px; }
    QComboBox QAbstractItemView { background: @surface; color: @ink; border: 1px solid @outline;
        selection-background-color: @accent; selection-color: @onAccent; }
    QPushButton, QToolButton { background: @surface; color: @ink; border: 1px solid @outline; border-radius: 7px; padding: 7px 14px; }
    QPushButton:hover, QToolButton:hover { background: @soft; }
    QPushButton:pressed, QToolButton:pressed { background: @page; }
    QPushButton:disabled { color: @muted; background: @page; border-color: @line; }
    QPushButton[role="primary"] { background: @accent; border-color: @accent; color: @onAccent; font-weight: 600; }
    QPushButton[role="primary"]:hover, QPushButton[role="primary"]:focus { border-color: @ink; text-decoration: underline; }
    QPushButton[role="primary"]:disabled { background: @soft; color: @muted; border-color: @line; }
    QPushButton[role="danger"] { color: @error; }
    QCheckBox { spacing: 8px; color: @ink; }
    QCheckBox:focus { color: @accent; text-decoration: underline; }
    QCheckBox::indicator { width: 16px; height: 16px; background: transparent; }
    QListWidget#nav:focus, QListWidget#connList:focus, QTableWidget:focus { border: 1px solid @accent; }
    QTableWidget { background: @surface; color: @ink; border: 1px solid @line; border-radius: 8px;
        gridline-color: @line; alternate-background-color: @page; }
    QTableWidget::item { padding: 5px 8px; }
    QTableWidget::item:selected { background: @soft; color: @ink; }
    QHeaderView::section { background: @surface; color: @muted; border: none; border-bottom: 1px solid @line; padding: 7px 8px; }
    QScrollArea { border: none; }
    QScrollBar:vertical { background: transparent; width: 10px; }
    QScrollBar::handle:vertical { background: @outline; border-radius: 5px; min-height: 24px; }
    QScrollBar::add-line, QScrollBar::sub-line { height: 0; }
    QFrame#footer { background: @surface; border-top: 1px solid @line; }
    QTextEdit#noteSample { padding: 10px; color: @ink; selection-background-color: @accent; selection-color: @onAccent; }
    QToolTip { color: @ink; background: @surface; border: 1px solid @outline; padding: 6px; }
)qss";

}  // namespace

// Click, then press a key combination: shows e.g. "Alt+Space".
class ShortcutEdit : public QLineEdit {
public:
    std::function<void()> onChanged;
    explicit ShortcutEdit(QWidget *parent = nullptr) : QLineEdit(parent) {
        setReadOnly(true);
        setPlaceholderText("Click here, then press the keys");
    }

protected:
    bool event(QEvent *e) override {
        if (e->type() == QEvent::ShortcutOverride) { e->accept(); return true; }  // take Alt+Space etc. ourselves
        return QLineEdit::event(e);
    }
    void keyPressEvent(QKeyEvent *e) override {
        const int key = e->key();
        if (key == Qt::Key_Control || key == Qt::Key_Shift || key == Qt::Key_Alt || key == Qt::Key_Meta) return;
        if (key == Qt::Key_Escape && e->modifiers() == Qt::NoModifier) { clearFocus(); return; }
        unsigned mods = 0;
        if (e->modifiers() & Qt::ControlModifier) mods |= kModControl;
        if (e->modifiers() & Qt::AltModifier) mods |= kModAlt;
        if (e->modifiers() & Qt::ShiftModifier) mods |= kModShift;
        if (e->modifiers() & Qt::MetaModifier) mods |= kModWin;
        const QString text = shortcutToString(mods, e->nativeVirtualKey());
        if (text.isEmpty()) return;  // a key we have no name for
        setText(text);
        if (onChanged) onChanged();
    }
};

SettingsWindow::SettingsWindow(const AppConfig &initial, std::function<QString()> appliedCallback,
                               std::function<void()> retry, std::function<void()> sync, const Appearance &initialAppearance,
                               std::function<void(const Appearance &)> changed)
    : draft(initial), applied(std::move(appliedCallback)), retryNow(std::move(retry)), syncNow(std::move(sync)),
      appearance(initialAppearance), colors(themeColors(appearance)), onAppearanceChanged(std::move(changed)) {
    setAttribute(Qt::WA_DeleteOnClose);
    setWindowTitle("Offnote Settings");
    resize(820, 600);
    setMinimumSize(700, 500);
    setObjectName("settings");
    QFont uiFont = font();
    uiFont.setPointSizeF(qMax(10.0, uiFont.pointSizeF()));
    setFont(uiFont);
    setStyleSheet(colors.css(kStyle));
    autostartWanted = autostartEnabled();
    loadedShared = sharedSectionsYaml(draft);
    rememberSavedFolders();
    {
        Store store;
        QString ignored;
        if (store.open(dbPath(), &ignored)) {
            draftRevision = store.syncState(kConfigRevision);
            approvedFolderKeys = approvedFolders(store);
        }
    }

    auto *outer = new QVBoxLayout(this);
    outer->setContentsMargins(0, 0, 0, 0);
    outer->setSpacing(0);

    auto *body = new QHBoxLayout();
    body->setSpacing(0);
    nav = new QListWidget();
    nav->setObjectName("nav");
    nav->setFixedWidth(qMax(170, fontMetrics().horizontalAdvance("Sign in a phone") + 50));
    nav->setAccessibleName("Settings sections");
    nav->setFocusPolicy(Qt::TabFocus);
    for (const char *name : {"Destinations", "Routing", "Shortcuts", "Appearance", "General", "Sync", "Sign in a phone", "Delivery log", "About"}) nav->addItem(name);
    body->addWidget(nav);

    stack = new QStackedWidget();
    stack->setObjectName("page");
    stack->addWidget(buildConnectionsPage());
    stack->addWidget(buildRoutingPage());
    stack->addWidget(buildShortcutsPage());
    stack->addWidget(buildAppearancePage());
    stack->addWidget(buildGeneralPage());
    stack->addWidget(buildSyncPage());
    stack->addWidget(buildPhoneLoginPage());
    stack->addWidget(buildOutboxPage());
    stack->addWidget(buildAboutPage());
    body->addWidget(stack, 1);
    outer->addLayout(body, 1);

    auto *footer = new QFrame();
    footer->setObjectName("footer");
    auto *footerLayout = new QHBoxLayout(footer);
    footerLayout->setContentsMargins(20, 12, 20, 12);
    auto *messages = new QVBoxLayout();
    errorLabel = new QLabel();
    errorLabel->setWordWrap(true);
    errorLabel->setProperty("tone", "error");
    errorLabel->hide();
    statusLabel = new QLabel();
    statusLabel->setProperty("tone", "muted");
    messages->addWidget(errorLabel);
    messages->addWidget(statusLabel);
    footerLayout->addLayout(messages, 1);
    saveButton = makeButton("Save", "primary");
    saveButton->setAccessibleName("Save settings");
    auto *closeButton = makeButton("Close");
    closeButton->setAccessibleName("Close settings");
    footerLayout->addWidget(saveButton);
    footerLayout->addWidget(closeButton);
    outer->addWidget(footer);

    // Windows accessibility clients can select a section without moving the
    // list's current index. Keep the displayed page in sync with that selection.
    connect(nav, &QListWidget::itemSelectionChanged, this, [this] {
        const auto selected = nav->selectedItems();
        if (selected.size() == 1 && nav->currentItem() != selected.first())
            nav->setCurrentItem(selected.first(), QItemSelectionModel::NoUpdate);
    });
    connect(nav, &QListWidget::currentRowChanged, stack, &QStackedWidget::setCurrentIndex);
    connect(nav, &QListWidget::currentRowChanged, this, [this](int row) {
        hideQrCode();  // never left on screen behind another page
        if (row == Outbox) { outboxLimit = 20; refreshOutbox(); }
        if (row == Sync) {
            const QSignalBlocker block(syncUrlEdit);  // showing the page is not an edit
            syncUrlEdit->setText(draft.serverUrl);
            refreshSyncPage();
        }
        if (row == PhoneLogin) refreshPhonePage();
    });
    connect(saveButton, &QPushButton::clicked, this, [this] { save(); });
    connect(closeButton, &QPushButton::clicked, this, &QWidget::close);

    nav->setCurrentRow(Connections);
    if (!draft.connections.isEmpty()) connList->setCurrentRow(0);
    rebuildRouting();
    refreshConnectionState();
    saveButton->setEnabled(false);
    const QString blocker = configSaveBlocker(draft);
    if (!blocker.isEmpty()) {
        setTone(errorLabel, "error", blocker);
        errorLabel->show();
    }
}

// Ctrl+S saves and Esc closes, like most settings dialogs.
void SettingsWindow::keyPressEvent(QKeyEvent *event) {
    if (event->key() == Qt::Key_S && (event->modifiers() & Qt::ControlModifier)) { save(); return; }
    if (event->key() == Qt::Key_Escape) { close(); return; }
    QWidget::keyPressEvent(event);
}

void SettingsWindow::showPage(Page page) {
    nav->setCurrentRow(page);
    show();
    raise();
    activateWindow();
}

void SettingsWindow::markDirty() {
    dirty = true;
    saveButton->setEnabled(true);
    setWindowTitle("Offnote Settings (unsaved changes)");
    setTone(statusLabel, "muted", "");
}

void SettingsWindow::closeEvent(QCloseEvent *event) {
    if (dirty) {
        const auto answer = QMessageBox::question(this, "Offnote Settings", "Discard your unsaved changes?",
                                                  QMessageBox::Discard | QMessageBox::Cancel, QMessageBox::Cancel);
        if (answer != QMessageBox::Discard) { event->ignore(); return; }
    }
    hideQrCode();
    event->accept();
}

void SettingsWindow::save() {
    const QString blocker = configSaveBlocker(draft);
    if (!blocker.isEmpty()) {
        setTone(errorLabel, "error", blocker);
        errorLabel->show();
        setTone(statusLabel, "muted", "Not saved.");
        return;
    }
    const QStringList errors = validateConfig(draft);
    if (!errors.isEmpty()) {
        setTone(errorLabel, "error", errors.join("\n"));
        errorLabel->show();
        setTone(statusLabel, "muted", "Not saved.");
        return;
    }
    errorLabel->hide();
    QString error;
    if (!saveConfig(draft, &error)) {
        setTone(errorLabel, "error", error);
        errorLabel->show();
        return;
    }
    // Shared sections changed while signed in: the next sync pass sends them to the
    // account, based on the revision this draft started from (a newer one there wins).
    const QByteArray shared = sharedSectionsYaml(draft);
    // A stale draft is always sent, so the account answers 409 instead of being overwritten.
    if ((shared != loadedShared || staleDraft) && !loadSyncToken().isEmpty()) {
        Store store;
        QString ignored;
        if (store.open(dbPath(), &ignored))
            store.setSyncState(kConfigPushBase, draftRevision.isEmpty() ? QStringLiteral("0") : draftRevision);
    }
    loadedShared = shared;
    staleDraft = false;
    {
        // Saving here approves this PC's folder destinations for notes from other devices.
        Store store;
        QString ignored;
        if (store.open(dbPath(), &ignored)) {
            approveFolders(store, draft);
            approvedFolderKeys = approvedFolders(store);
        }
        rememberSavedFolders();
        refreshConnectionState();
    }
    if (autostartWanted != autostartEnabled()) setAutostart(autostartWanted);
    dirty = false;
    saveButton->setEnabled(false);
    setWindowTitle("Offnote Settings");
    const QString warning = applied ? applied() : QString();
    if (warning.isEmpty()) setTone(statusLabel, "ok", "Saved and applied.");
    else setTone(statusLabel, "error", "Saved. " + warning);
}

void SettingsWindow::rememberSavedFolders() {
    savedFolders.clear();
    for (const Connection &c : draft.connections) {
        const QString key = folderKey(c.path);
        if (c.type != "affine" && !key.isEmpty()) savedFolders.insert(key);
    }
}

void SettingsWindow::accountSettingsSynced(bool adopted, bool conflict) {
    Store store;
    QString ignored;
    const QString revision = store.open(dbPath(), &ignored) ? store.syncState(kConfigRevision) : draftRevision;
    if (!adopted) {
        // config.yaml still holds what this draft started from (plus any unsaved edits),
        // unless an earlier pass replaced it under a dirty draft.
        if (!staleDraft) draftRevision = revision;
        return;
    }
    if (dirty) {
        staleDraft = true;  // saving it must be checked against the account
    } else {
        AppConfig fresh;
        if (loadConfig(fresh, &ignored)) {
            draft = fresh;
            draftRevision = revision;
            staleDraft = false;
            approvedFolderKeys = approvedFolders(store);
            rememberSavedFolders();
            loadedShared = sharedSectionsYaml(draft);
            loading = true;
            connList->clear();
            for (const Connection &c : draft.connections) connList->addItem(c.name);
            loading = false;
            connList->setCurrentRow(draft.connections.isEmpty() ? -1 : 0);
            loadConnectionForm();
            rebuildRouting();
            refreshConnectionState();
            toggleEdit->setText(draft.toggleNote);
            saveEdit->setText(draft.saveNote);
            const QSignalBlocker blockUrl(syncUrlEdit);
            syncUrlEdit->setText(draft.serverUrl);
            const QSignalBlocker blockAudio(downloadAudioCheck);
            downloadAudioCheck->setChecked(draft.downloadAudio);
        }
    }
    // A dirty draft keeps its older revision, so saving it is checked against the account.
    setTone(statusLabel, conflict ? "warn" : "ok",
            conflict ? QString::fromLatin1(kSettingsConflictMessage)
                     : QStringLiteral("Settings were updated from your account."));
}

// ---------------------------------------------------------------- Connections

QWidget *SettingsWindow::buildConnectionsPage() {
    auto *page = new QWidget();
    auto *root = new QVBoxLayout(page);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("Destinations", "Where your notes are delivered. Each note is saved locally first, then sent to its destination."));

    auto *columns = new QHBoxLayout();
    columns->setSpacing(18);

    auto *left = new QVBoxLayout();
    connList = new QListWidget();
    connList->setObjectName("connList");
    connList->setFixedWidth(200);
    connList->setAccessibleName("Connection list");
    auto *addButton = makeButton("Add connection");
    addButton->setAccessibleName("Add connection");
    left->addWidget(connList, 1);
    left->addWidget(addButton);
    columns->addLayout(left);

    auto *right = new QVBoxLayout();
    connEmpty = new QLabel("No connections yet. Add one to choose where notes are sent.");
    connEmpty->setProperty("tone", "muted");
    connEmpty->setAlignment(Qt::AlignCenter);
    connEmpty->setWordWrap(true);

    connForm = new QWidget();
    auto *formRoot = new QVBoxLayout(connForm);
    formRoot->setContentsMargins(0, 0, 0, 0);
    form = new QFormLayout();
    form->setHorizontalSpacing(14);
    form->setVerticalSpacing(12);
    form->setLabelAlignment(Qt::AlignRight | Qt::AlignVCenter);

    nameEdit = new QLineEdit();
    nameEdit->setAccessibleName("Connection name");
    nameEdit->setPlaceholderText("e.g. personal");
    typeCombo = new SettingsCombo();
    typeCombo->setAccessibleName("Connection type");
    typeCombo->addItem("Markdown folder", "markdown");
    typeCombo->addItem("Obsidian vault", "obsidian");
    typeCombo->addItem("Logseq graph", "logseq");
    typeCombo->addItem("AFFiNE", "affine");

    pathRow = new QWidget();
    auto *pathLayout = new QHBoxLayout(pathRow);
    pathLayout->setContentsMargins(0, 0, 0, 0);
    pathEdit = new QLineEdit();
    pathEdit->setAccessibleName("Folder path");
    pathEdit->setPlaceholderText("e.g. notes, or a full path");
    auto *browse = makeButton("Browse...");
    browse->setAccessibleName("Browse for folder");
    pathLayout->addWidget(pathEdit, 1);
    pathLayout->addWidget(browse);

    urlEdit = new QLineEdit();
    urlEdit->setAccessibleName("AFFiNE bridge address");
    urlEdit->setPlaceholderText("Ask whoever set up your AFFiNE server");
    tokenRow = new QWidget();
    auto *tokenLayout = new QHBoxLayout(tokenRow);
    tokenLayout->setContentsMargins(0, 0, 0, 0);
    tokenEdit = new QLineEdit();
    tokenEdit->setAccessibleName("Access key");
    tokenEdit->setEchoMode(QLineEdit::Password);
    tokenEdit->setPlaceholderText("Ask whoever set up your AFFiNE server");
    auto *showToken = new SettingsCheck("Show");
    showToken->setAccessibleName("Show access key");
    tokenLayout->addWidget(tokenEdit, 1);
    tokenLayout->addWidget(showToken);
    connectorEdit = new QLineEdit();
    connectorEdit->setAccessibleName("Workspace name");
    connectorEdit->setPlaceholderText("Ask whoever set up your AFFiNE server");

    form->addRow("Name", nameEdit);
    form->addRow("Type", typeCombo);
    form->addRow("Folder", pathRow);
    form->addRow("AFFiNE bridge address", urlEdit);
    form->addRow("Access key", tokenRow);
    form->addRow("Workspace name", connectorEdit);
    formRoot->addLayout(form);

    connError = new QLabel();
    connError->setWordWrap(true);
    connError->setProperty("tone", "error");
    formRoot->addWidget(connError);
    urlWarning = new QLabel();
    urlWarning->setWordWrap(true);
    urlWarning->setProperty("tone", "warn");
    urlWarning->setAccessibleName("Bridge address warning");
    urlWarning->hide();
    formRoot->addWidget(urlWarning);
    folderNotice = new QLabel();
    folderNotice->setWordWrap(true);
    folderNotice->setProperty("tone", "warn");
    folderNotice->setAccessibleName("Folder permission notice");
    folderNotice->hide();
    formRoot->addWidget(folderNotice);

    auto *actions = new QHBoxLayout();
    testButton = makeButton("Send test note");
    testButton->setAccessibleName("Send test note");
    auto *removeButton = makeButton("Remove", "danger");
    removeButton->setAccessibleName("Remove connection");
    testResult = new QLabel();
    testResult->setWordWrap(true);
    actions->addWidget(testButton);
    actions->addWidget(removeButton);
    actions->addStretch(1);
    formRoot->addLayout(actions);
    formRoot->addWidget(testResult);
    formRoot->addStretch(1);

    right->addWidget(connEmpty, 1);
    right->addWidget(connForm, 1);
    columns->addLayout(right, 1);
    root->addLayout(columns, 1);

    connect(connList, &QListWidget::currentRowChanged, this, [this](int row) { selectConnection(row); });
    connect(addButton, &QPushButton::clicked, this, [this] {
        QStringList used;
        for (const Connection &c : draft.connections) used << c.name;
        QString name = "connection";
        for (int n = 1; used.contains(name); ++n) name = QStringLiteral("connection%1").arg(n + 1);
        Connection c;
        c.name = name;
        draft.connections.append(c);
        connList->addItem(name);
        connList->setCurrentRow(connList->count() - 1);
        markDirty();
        rebuildRouting();
        refreshConnectionState();
        nameEdit->setFocus();
        nameEdit->selectAll();
    });
    connect(removeButton, &QPushButton::clicked, this, [this] {
        const int row = connList->currentRow();
        if (row < 0) return;
        const QString name = draft.connections[row].name;
        if (QMessageBox::question(this, "Remove connection", QStringLiteral("Remove \"%1\"?").arg(name)) != QMessageBox::Yes) return;
        draft.connections.removeAt(row);
        loading = true;
        delete connList->takeItem(row);
        loading = false;
        markDirty();
        rebuildRouting();
        selectConnection(connList->currentRow());
    });

    connect(nameEdit, &QLineEdit::textEdited, this, [this](const QString &text) {
        const int row = connList->currentRow();
        if (loading || row < 0) return;
        const QString old = draft.connections[row].name;
        draft.connections[row].name = text;
        // Keep routing pointing at the renamed connection.
        for (TagRoute &r : draft.tagRoutes) if (r.connection == old) r.connection = text;
        if (draft.defaultConnection == old) draft.defaultConnection = text;
        markDirty();
        rebuildRouting();
        refreshConnectionState();
    });
    connect(typeCombo, &QComboBox::currentIndexChanged, this, [this](int) {
        const int row = connList->currentRow();
        if (loading || row < 0) return;
        draft.connections[row].type = typeCombo->currentData().toString();
        markDirty();
        loadConnectionForm();
        refreshConnectionState();
    });
    auto bind = [this](QLineEdit *edit, QString Connection::*field) {
        connect(edit, &QLineEdit::textEdited, this, [this, field](const QString &text) {
            const int row = connList->currentRow();
            if (loading || row < 0) return;
            draft.connections[row].*field = text;
            markDirty();
            refreshConnectionState();
        });
    };
    bind(pathEdit, &Connection::path);
    bind(urlEdit, &Connection::sidecarUrl);
    bind(tokenEdit, &Connection::sidecarToken);
    bind(connectorEdit, &Connection::sidecarConnector);
    connect(showToken, &QCheckBox::toggled, this, [this](bool on) {
        tokenEdit->setEchoMode(on ? QLineEdit::Normal : QLineEdit::Password);
    });
    connect(browse, &QPushButton::clicked, this, [this] {
        const QString start = pathEdit->text().isEmpty() ? dataDir() : resolveDir(pathEdit->text());
        const QString chosen = QFileDialog::getExistingDirectory(this, "Choose a folder", start);
        const int row = connList->currentRow();
        if (chosen.isEmpty() || row < 0) return;
        draft.connections[row].path = chosen;
        pathEdit->setText(chosen);
        markDirty();
        refreshConnectionState();
    });
    connect(testButton, &QPushButton::clicked, this, [this] { runConnectionTest(); });

    for (const Connection &c : draft.connections) connList->addItem(c.name);
    return page;
}

void SettingsWindow::selectConnection(int row) {
    if (loading) return;
    setTone(testResult, "muted", "");
    loadConnectionForm();
    refreshConnectionState();
    Q_UNUSED(row);
}

void SettingsWindow::loadConnectionForm() {
    const int row = connList->currentRow();
    const bool has = row >= 0 && row < draft.connections.size();
    connForm->setVisible(has);
    connEmpty->setVisible(!has);
    if (!has) return;
    const Connection &c = draft.connections[row];
    loading = true;
    nameEdit->setText(c.name);
    typeCombo->setCurrentIndex(qMax(0, typeCombo->findData(c.type)));
    pathEdit->setText(c.path);
    urlEdit->setText(c.sidecarUrl);
    tokenEdit->setText(c.sidecarToken);
    connectorEdit->setText(c.sidecarConnector);
    loading = false;
    const bool affine = c.type == "affine";
    form->setRowVisible(pathRow, !affine);
    form->setRowVisible(urlEdit, affine);
    form->setRowVisible(tokenRow, affine);
    form->setRowVisible(connectorEdit, affine);
    if (QLabel *label = qobject_cast<QLabel *>(form->labelForField(pathRow)))
        label->setText(c.type == "obsidian" ? "Vault" : c.type == "logseq" ? "Graph" : "Folder");
}

// Live validation: red list entries, red field borders, and one message for the open connection.
void SettingsWindow::refreshConnectionState() {
    QStringList seen;
    QList<bool> duplicate;
    for (const Connection &c : draft.connections) {
        duplicate.append(!c.name.isEmpty() && seen.contains(c.name));
        seen << c.name;
    }
    for (int i = 0; i < draft.connections.size() && i < connList->count(); ++i) {
        const Connection &c = draft.connections[i];
        QListWidgetItem *item = connList->item(i);
        const bool bad = !validateConnection(c).isEmpty() || duplicate[i];
        item->setText(c.name.isEmpty() ? "(unnamed)" : c.name);
        item->setForeground(QColor(bad ? colors.error : colors.ink));
    }
    const int row = connList->currentRow();
    if (row < 0 || row >= draft.connections.size()) return;
    const Connection &c = draft.connections[row];
    const bool affine = c.type == "affine";
    setInvalid(nameEdit, c.name.trimmed().isEmpty() || c.name.contains(',') || duplicate[row]);
    setInvalid(pathEdit, !affine && c.path.trimmed().isEmpty());
    setInvalid(urlEdit, affine && c.sidecarUrl.trimmed().isEmpty());
    setInvalid(tokenEdit, affine && c.sidecarToken.trimmed().isEmpty());
    setInvalid(connectorEdit, affine && c.sidecarConnector.trimmed().isEmpty());
    QString why = validateConnection(c);
    if (why.isEmpty() && duplicate[row]) why = "uses a name another destination already has";
    QString message = why.isEmpty() ? QString() : "This destination " + why + ".";
    if (affine && !why.isEmpty()) {
        const QString url = c.sidecarUrl.trimmed().toLower();
        if (url.isEmpty() || (!url.startsWith("http://") && !url.startsWith("https://")))
            message = "Enter the bridge address (it starts with https://).";
        else if (c.sidecarToken.trimmed().isEmpty()) message = "Enter the access key.";
        else if (c.sidecarConnector.trimmed().isEmpty()) message = "Enter the workspace name.";
    }
    setTone(connError, "error", message);
    // Non-blocking: plain http is fine on this PC, a home network or a tailnet, but not beyond.
    const bool insecure = affine && isInsecureRemoteUrl(c.sidecarUrl);
    setTone(urlWarning, "warn", insecure ? QStringLiteral("This address is not encrypted. Only use it on your home network.")
                                         : QString());
    urlWarning->setVisible(insecure);
    // Folders that arrived with the account's settings are not written to until saved here.
    QString notice;
    if (!affine && !c.path.trimmed().isEmpty()) {
        const QString key = folderKey(c.path);
        if (key.isEmpty())
            notice = "This folder path contains \"..\", so notes from your other devices are not filed here.";
        else if (savedFolders.contains(key) && !approvedFolderKeys.contains(key))
            notice = "New folder from your account. Save settings to allow Offnote to write here.";
    }
    setTone(folderNotice, "warn", notice);
    folderNotice->setVisible(!notice.isEmpty());
    testButton->setEnabled(!testing && why.isEmpty());
}

void SettingsWindow::runConnectionTest() {
    const int row = connList->currentRow();
    if (row < 0 || testing) return;
    const Connection conn = draft.connections[row];
    testing = true;
    testButton->setEnabled(false);
    setTone(testResult, "muted", "Sending...");
    QPointer<SettingsWindow> self(this);
    QThreadPool::globalInstance()->start([self, conn] {
        QString error;
        const bool ok = writeToConnection(conn, "current time testing - " + QDateTime::currentDateTimeUtc().toString(Qt::ISODate), &error);
        QMetaObject::invokeMethod(QCoreApplication::instance(), [self, conn, ok, error] {
            if (!self) return;
            self->testing = false;
            const int now = self->connList->currentRow();
            if (now >= 0 && now < self->draft.connections.size() && self->draft.connections[now].name == conn.name) {
                if (ok) setTone(self->testResult, "ok", "Sent a test note. Check the destination.");
                else setTone(self->testResult, "error", error);
            }
            self->refreshConnectionState();
        }, Qt::QueuedConnection);
    });
}

// -------------------------------------------------------------------- Routing

QWidget *SettingsWindow::buildRoutingPage() {
    auto *page = new QWidget();
    auto *root = new QVBoxLayout(page);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("Routing", "A #tag in a note picks where it goes. Notes without a matching tag use the default connection."));

    auto *defaultRow = new QHBoxLayout();
    defaultRow->addWidget(new QLabel("Default connection"));
    defaultCombo = new SettingsCombo();
    defaultCombo->setAccessibleName("Default connection");
    defaultCombo->setMinimumWidth(240);
    defaultRow->addWidget(defaultCombo);
    defaultRow->addStretch(1);
    root->addLayout(defaultRow);

    root->addWidget(new QLabel("<b>Tag rules</b>"));
    auto *scroll = new QScrollArea();
    scroll->setWidgetResizable(true);
    auto *rulesHost = new QWidget();
    rulesLayout = new QVBoxLayout(rulesHost);
    rulesLayout->setContentsMargins(0, 0, 4, 0);
    rulesLayout->setSpacing(8);
    scroll->setWidget(rulesHost);
    root->addWidget(scroll, 1);
    auto *addRule = makeButton("Add tag rule");
    addRule->setAccessibleName("Add tag rule");
    auto *addRow = new QHBoxLayout();
    addRow->addWidget(addRule);
    addRow->addStretch(1);
    root->addLayout(addRow);

    auto *tryBox = new QFrame();
    tryBox->setObjectName("tryBox");
    auto *tryLayout = new QVBoxLayout(tryBox);
    tryLayout->addWidget(new QLabel("<b>Try it</b> - type a sample note to see where it would go"));
    previewEdit = new QLineEdit();
    previewEdit->setFont(appearance.reading() ? noteFont(appearance) : font());
    previewEdit->setAccessibleName("Sample note");
    previewEdit->setPlaceholderText("e.g. #work call the dentist");
    previewLabel = new QLabel();
    previewLabel->setWordWrap(true);
    tryLayout->addWidget(previewEdit);
    tryLayout->addWidget(previewLabel);
    root->addWidget(tryBox);

    connect(defaultCombo, &QComboBox::currentIndexChanged, this, [this](int index) {
        if (loading || index < 0) return;
        draft.defaultConnection = defaultCombo->itemData(index).toString();
        markDirty();
        refreshRoutePreview();
    });
    connect(addRule, &QPushButton::clicked, this, [this] {
        TagRoute r;
        r.connection = draft.connections.isEmpty() ? QString() : draft.connections.first().name;
        draft.tagRoutes.append(r);
        markDirty();
        rebuildRouting();
    });
    connect(previewEdit, &QLineEdit::textChanged, this, [this] { refreshRoutePreview(); });
    return page;
}

void SettingsWindow::rebuildRouting() {
    loading = true;
    QStringList names;
    for (const Connection &c : draft.connections)
        if (!c.name.trimmed().isEmpty() && !names.contains(c.name)) names << c.name;

    auto fill = [&names](QComboBox *combo, const QString &selected) {
        combo->clear();
        for (const QString &n : names) combo->addItem(n, n);
        if (!selected.isEmpty() && !names.contains(selected)) combo->addItem(selected + " (missing)", selected);
        combo->setCurrentIndex(combo->findData(selected));
        setInvalid(combo, combo->currentIndex() < 0 || !names.contains(selected));
    };
    fill(defaultCombo, draft.defaultConnection);
    if (defaultCombo->currentIndex() < 0 && !names.isEmpty()) {
        defaultCombo->setCurrentIndex(0);
        draft.defaultConnection = names.first();
    }

    while (QLayoutItem *item = rulesLayout->takeAt(0)) {
        delete item->widget();
        delete item;
    }
    if (draft.tagRoutes.isEmpty()) {
        auto *none = new QLabel("No tag rules. Every note goes to the default connection.");
        none->setProperty("tone", "muted");
        rulesLayout->addWidget(none);
    }
    for (int i = 0; i < draft.tagRoutes.size(); ++i) {
        auto *row = new QWidget();
        auto *layout = new QHBoxLayout(row);
        layout->setContentsMargins(0, 0, 0, 0);
        auto *hash = new QLabel("#");
        auto *tag = new QLineEdit(draft.tagRoutes[i].tag);
        tag->setAccessibleName("Tag");
        tag->setPlaceholderText("tag, without the #");
        tag->setMaximumWidth(220);
        auto *arrow = new QLabel("goes to");
        auto *target = new SettingsCombo();
        target->setAccessibleName("Connection for this tag");
        target->setMinimumWidth(200);
        fill(target, draft.tagRoutes[i].connection);
        auto *remove = makeButton("Remove", "danger");
        remove->setAccessibleName("Remove tag rule");
        layout->addWidget(hash);
        layout->addWidget(tag);
        layout->addWidget(arrow);
        layout->addWidget(target);
        layout->addWidget(remove);
        layout->addStretch(1);
        rulesLayout->addWidget(row);

        connect(tag, &QLineEdit::textEdited, this, [this, i](const QString &text) {
            draft.tagRoutes[i].tag = text.startsWith('#') ? text.mid(1) : text;
            markDirty();
            refreshRoutePreview();
        });
        connect(target, &QComboBox::currentIndexChanged, this, [this, i, target](int index) {
            if (loading || index < 0) return;
            draft.tagRoutes[i].connection = target->itemData(index).toString();
            markDirty();
            refreshRoutePreview();
        });
        connect(remove, &QPushButton::clicked, this, [this, i] {
            draft.tagRoutes.removeAt(i);
            markDirty();
            rebuildRouting();
        });
    }
    rulesLayout->addStretch(1);
    loading = false;
    refreshRoutePreview();
}

void SettingsWindow::refreshRoutePreview() {
    const QString text = previewEdit->text();
    if (text.trimmed().isEmpty()) { setTone(previewLabel, "muted", "Nothing typed yet."); return; }
    const QStringList tags = extractTags(text);
    const QStringList targets = resolveTargets(draft, tags);
    QStringList shown;
    for (const QString &t : tags) shown << "#" + t;
    setTone(previewLabel, "ok",
            (tags.isEmpty() ? QString("No tags found. ") : "Tags found: " + shown.join(", ") + ". ") + "Goes to: " +
                (targets.isEmpty() ? QString("nowhere (set a default connection)") : targets.join(", ")));
}

// ------------------------------------------------------------------ Shortcuts

QWidget *SettingsWindow::buildShortcutsPage() {
    auto *page = new QWidget();
    auto *root = new QVBoxLayout(page);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("Shortcuts", "Click a box and press the combination you want."));

    auto *grid = new QFormLayout();
    grid->setHorizontalSpacing(16);
    grid->setVerticalSpacing(14);
    toggleEdit = new ShortcutEdit();
    toggleEdit->setAccessibleName("Open note shortcut");
    toggleEdit->setText(draft.toggleNote);
    saveEdit = new ShortcutEdit();
    saveEdit->setAccessibleName("Save note shortcut");
    saveEdit->setText(draft.saveNote);
    auto *resetToggle = makeButton("Reset");
    auto *resetSave = makeButton("Reset");
    resetToggle->setAccessibleName("Reset open note shortcut");
    resetSave->setAccessibleName("Reset save note shortcut");

    auto rowFor = [](QWidget *edit, QPushButton *reset) {
        auto *w = new QWidget();
        auto *l = new QHBoxLayout(w);
        l->setContentsMargins(0, 0, 0, 0);
        edit->setMaximumWidth(260);
        l->addWidget(edit);
        l->addWidget(reset);
        l->addStretch(1);
        return w;
    };
    grid->addRow("Open or hide the note (works anywhere)", rowFor(toggleEdit, resetToggle));
    grid->addRow("Save the note (inside the note window)", rowFor(saveEdit, resetSave));
    root->addLayout(grid);

    shortcutError = new QLabel();
    shortcutError->setWordWrap(true);
    shortcutError->setProperty("tone", "error");
    root->addWidget(shortcutError);
    auto *note = new QLabel("Ctrl+Enter and Alt+Enter always save, whatever you choose here. Esc hides the note window.");
    note->setProperty("tone", "muted");
    note->setWordWrap(true);
    root->addWidget(note);
    root->addStretch(1);

    auto check = [this] {
        const Shortcut s = parseShortcut(draft.toggleNote);
        setInvalid(toggleEdit, !s.valid() || s.mods == 0);
        setTone(shortcutError, "error", (!s.valid() || s.mods == 0) ? "The open shortcut needs a modifier such as Alt or Ctrl plus a key." : QString());
    };
    toggleEdit->onChanged = [this, check] { draft.toggleNote = toggleEdit->text(); markDirty(); check(); };
    saveEdit->onChanged = [this] { draft.saveNote = saveEdit->text(); markDirty(); };
    connect(resetToggle, &QPushButton::clicked, this, [this, check] { toggleEdit->setText("Alt+Space"); draft.toggleNote = "Alt+Space"; markDirty(); check(); });
    connect(resetSave, &QPushButton::clicked, this, [this] { saveEdit->setText("Alt+Enter"); draft.saveNote = "Alt+Enter"; markDirty(); });
    return page;
}

// ----------------------------------------------------------------- Appearance

QWidget *SettingsWindow::buildAppearancePage() {
    auto *scroll = new QScrollArea();
    scroll->setWidgetResizable(true);
    auto *page = new QWidget();
    scroll->setWidget(page);
    auto *root = new QVBoxLayout(page);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("Appearance", "Changes apply right away and are saved on this PC."));

    auto *picker = new SettingsCombo();
    picker->setAccessibleName("Theme");
    picker->setIconSize({32, 22});
    for (const auto &id : {"dark", "paper", "sage", "night"}) {
        const auto c = themeColors(Appearance{id});
        QPixmap swatch(64, 44);
        swatch.setDevicePixelRatio(2);
        swatch.fill(Qt::transparent);
        QPainter painter(&swatch);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(QColor(c.outline));
        painter.setBrush(QColor(c.surface));
        painter.drawRoundedRect(1, 1, 30, 20, 4, 4);
        painter.setPen(QColor(c.ink));
        painter.drawText(QRect(1, 1, 30, 20), Qt::AlignCenter, "Aa");
        painter.end();
        QString label(id);
        label[0] = label.front().toUpper();
        picker->addItem(QIcon(swatch), label, id);
    }
    auto *themeRow = new QFormLayout();
    themeRow->setFieldGrowthPolicy(QFormLayout::AllNonFixedFieldsGrow);
    themeRow->addRow("&Theme", picker);
    root->addLayout(themeRow);
    auto *hint = new QLabel("Paper, Sage and Night each remember their own reading options.");
    hint->setProperty("tone", "muted");
    hint->setWordWrap(true);
    root->addWidget(hint);

    auto *sample = new QTextEdit();
    sample->setReadOnly(true);
    sample->setObjectName("noteSample");
    sample->setAccessibleName("Sample note");
    sample->setFocusPolicy(Qt::NoFocus);
    sample->setUndoRedoEnabled(false);
    sample->setVerticalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    sample->setPlainText("Take the long way home. #walk\nPick up bread at the corner shop.");
    auto *tags = new TagHighlighter(sample->document());
    connect(sample->document()->documentLayout(), &QAbstractTextDocumentLayout::documentSizeChanged,
            sample, [sample](const QSizeF &s) { sample->setFixedHeight(qCeil(s.height()) + 24); });
    root->addWidget(sample);

    auto *disclosure = new QToolButton();
    disclosure->setToolButtonStyle(Qt::ToolButtonTextBesideIcon);
    disclosure->setArrowType(Qt::RightArrow);
    disclosure->setCheckable(true);
    disclosure->setText("Reading options");
    root->addWidget(disclosure, 0, Qt::AlignLeft);

    auto *options = new QWidget();
    auto *fields = new QFormLayout(options);
    fields->setContentsMargins(0, 0, 0, 0);
    fields->setVerticalSpacing(10);
    fields->setRowWrapPolicy(QFormLayout::WrapLongRows);
    fields->setFieldGrowthPolicy(QFormLayout::AllNonFixedFieldsGrow);
    auto addChoice = [fields](const QString &name, const QStringList &items) {
        auto *combo = new SettingsCombo();
        combo->setAccessibleName(name);
        combo->addItems(items);
        fields->addRow(name, combo);
        return combo;
    };
    auto *size = addChoice("Note size", {"Standard", "Large", "Extra large"});
    auto *spacing = addChoice("Line spacing", {"Compact", "Relaxed", "Wide"});
    auto *face = addChoice("Typeface", {"Sans serif", "Serif"});
    auto *contrast = new SettingsCheck("Stronger contrast");
    fields->addRow(contrast);
    auto *reset = makeButton("Reset reading options");
    fields->addRow(reset);
    root->addWidget(options);
    auto *problem = new QLabel("Could not save appearance. Check that your data folder is writable.");
    problem->setProperty("tone", "error");
    problem->setWordWrap(true);
    problem->hide();
    root->addWidget(problem);
    root->addStretch();

    const auto refresh = [=] {
        const QSignalBlocker b1(picker), b2(size), b3(spacing), b4(face), b5(contrast);
        picker->setCurrentIndex(picker->findData(appearance.theme));
        size->setCurrentIndex((appearance.noteSize - 18) / 3);
        spacing->setCurrentIndex((appearance.spacing - 140) / 30);
        face->setCurrentIndex(appearance.serif ? 1 : 0);
        contrast->setChecked(appearance.strong);
        disclosure->setVisible(appearance.reading());
        options->setVisible(appearance.reading() && disclosure->isChecked());
        styleNoteEditor(sample, tags, appearance);
        previewEdit->setFont(appearance.reading() ? noteFont(appearance) : font());
    };
    const auto change = [=](const Appearance &next) {
        appearance = next;
        problem->setVisible(!saveAppearance(appearance));
        colors = themeColors(appearance);
        onAppearanceChanged(appearance);
        setStyleSheet(colors.css(kStyle));
        refreshConnectionState();
        refresh();
    };
    const auto updateReading = [=] {
        change({appearance.theme, 18 + 3 * size->currentIndex(), 140 + 30 * spacing->currentIndex(),
                face->currentIndex() == 1, contrast->isChecked()});
    };
    connect(picker, &QComboBox::currentIndexChanged, page, [=] { change(loadAppearance(picker->currentData().toString())); });
    connect(disclosure, &QToolButton::toggled, page, [=](bool expanded) {
        disclosure->setArrowType(expanded ? Qt::DownArrow : Qt::RightArrow);
        options->setVisible(expanded);
    });
    for (auto *combo : {size, spacing, face})
        connect(combo, &QComboBox::currentIndexChanged, page, updateReading);
    connect(contrast, &QCheckBox::toggled, page, updateReading);
    connect(reset, &QPushButton::clicked, page, [=] { change({appearance.theme}); });
    refresh();
    return scroll;
}

// -------------------------------------------------------------------- General

QWidget *SettingsWindow::buildGeneralPage() {
    auto *page = new QWidget();
    auto *root = new QVBoxLayout(page);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("General", "Startup and where your data lives."));

    auto *startup = new SettingsCheck("Start Offnote when I sign in to Windows");
    startup->setAccessibleName("Start with Windows");
    startup->setChecked(autostartWanted);
    root->addWidget(startup);
    connect(startup, &QCheckBox::toggled, this, [this](bool on) { autostartWanted = on; markDirty(); });

    auto *where = new QLabel(QStringLiteral("<b>Data folder</b><br>%1<br><br>"
                                            "<b>Config file</b><br>%2<br><br>"
                                            "<b>Note outbox</b><br>%3")
                                 .arg(QDir::toNativeSeparators(dataDir()).toHtmlEscaped(),
                                      QDir::toNativeSeparators(configPath()).toHtmlEscaped(),
                                      QDir::toNativeSeparators(dbPath()).toHtmlEscaped()));
    where->setTextFormat(Qt::RichText);
    where->setTextInteractionFlags(Qt::TextSelectableByMouse);
    root->addWidget(where);

    auto *open = makeButton("Open data folder");
    open->setAccessibleName("Open data folder");
    auto *openRow = new QHBoxLayout();
    openRow->addWidget(open);
    openRow->addStretch(1);
    root->addLayout(openRow);
    connect(open, &QPushButton::clicked, this, [] {
        QDir().mkpath(dataDir());
        QDesktopServices::openUrl(QUrl::fromLocalFile(dataDir()));
    });

    auto *note = new QLabel("Offnote keeps one running instance, so a queued note is never delivered twice. "
                            "Uninstalling leaves this folder in place.");
    note->setProperty("tone", "muted");
    note->setWordWrap(true);
    root->addWidget(note);
    root->addStretch(1);
    return page;
}

// --------------------------------------------------------------------- Sync

// The account this PC syncs with. The URL is a normal saved setting; the device
// token is sealed in the OS credential store and never appears here or in config.yaml.
QWidget *SettingsWindow::buildSyncPage() {
    auto *page = new QWidget();
    auto *pageLayout = new QVBoxLayout(page);
    pageLayout->setContentsMargins(0, 0, 0, 0);
    auto *scroll = new QScrollArea(page);
    scroll->setWidgetResizable(true);
    auto *content = new QWidget(scroll);
    auto *root = new QVBoxLayout(content);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("Sync", "Sign in to your Offnote account. Your notes and settings then match on this PC, "
                                    "the web and your phone."));
    auto *same = new QLabel("Web, desktop and phone all use the same account.");
    same->setWordWrap(true);
    root->addWidget(same);

    auto *form = new QFormLayout();
    syncUrlEdit = new QLineEdit(draft.serverUrl);
    syncUrlEdit->setAccessibleName("Server address");
    syncUrlEdit->setPlaceholderText("http://my-server:8091");
    form->addRow("Server address", syncUrlEdit);
    auto *urlHelp = new QLabel("The address of your Offnote website, for example http://my-server:8091");
    urlHelp->setWordWrap(true);
    urlHelp->setProperty("tone", "muted");
    form->addRow(QString(), urlHelp);
    connect(syncUrlEdit, &QLineEdit::textChanged, this, [this](const QString &text) {
        draft.serverUrl = text.trimmed();
        markDirty();
    });
    root->addLayout(form);

    // Signed out: name, password, Sign in, Create account on the website.
    syncSignedOut = new QWidget();
    auto *out = new QVBoxLayout(syncSignedOut);
    out->setContentsMargins(0, 0, 0, 0);
    out->setSpacing(10);
    auto *credentials = new QFormLayout();
    syncUserEdit = new QLineEdit();
    syncUserEdit->setAccessibleName("Username");
    credentials->addRow("Username", syncUserEdit);
    syncPassEdit = new QLineEdit();
    syncPassEdit->setAccessibleName("Password");
    syncPassEdit->setEchoMode(QLineEdit::Password);
    credentials->addRow("Password", syncPassEdit);
    out->addLayout(credentials);
    syncButton = makeButton("Sign in", "primary");
    syncButton->setAccessibleName("Sign in to your account");
    syncRegisterButton = makeButton("Create account on the website");
    syncRegisterButton->setAccessibleName("Create account on the website");
    auto *outRow = new QHBoxLayout();
    outRow->addWidget(syncButton);
    outRow->addWidget(syncRegisterButton);
    outRow->addStretch(1);
    out->addLayout(outRow);
    auto *passwordNote = new QLabel("Your password is used once to sign in and is not kept.");
    passwordNote->setWordWrap(true);
    passwordNote->setProperty("tone", "muted");
    out->addWidget(passwordNote);
    root->addWidget(syncSignedOut);

    // Signed in: the account name and Sign out of this PC.
    syncSignedIn = new QWidget();
    auto *in = new QVBoxLayout(syncSignedIn);
    in->setContentsMargins(0, 0, 0, 0);
    in->setSpacing(10);
    syncAccountLabel = new QLabel();
    syncAccountLabel->setTextFormat(Qt::PlainText);
    syncAccountLabel->setWordWrap(true);
    syncAccountLabel->setAccessibleName("Signed-in account");
    in->addWidget(syncAccountLabel);
    syncSignOutButton = makeButton("Sign out of this PC", "danger");
    syncSignOutButton->setAccessibleName("Sign out of this PC");
    auto *inRow = new QHBoxLayout();
    inRow->addWidget(syncSignOutButton);
    inRow->addStretch(1);
    in->addLayout(inRow);
    root->addWidget(syncSignedIn);

    syncStatus = new QLabel();
    syncStatus->setWordWrap(true);
    syncStatus->setProperty("tone", "muted");
    root->addWidget(syncStatus);

    downloadAudioCheck = new SettingsCheck("Download audio recordings");
    downloadAudioCheck->setAccessibleName("Download audio recordings");
    downloadAudioCheck->setChecked(draft.downloadAudio);
    root->addWidget(downloadAudioCheck);
    auto *audioHint = new QLabel("Voice notes from your phone always arrive here as text. Turn this on to also keep "
                                 "their recordings on this PC. Only this PC uses this setting.");
    audioHint->setWordWrap(true);
    audioHint->setProperty("tone", "muted");
    root->addWidget(audioHint);
    connect(downloadAudioCheck, &QCheckBox::toggled, this, [this](bool on) {
        draft.downloadAudio = on;
        markDirty();
    });

    root->addStretch(1);
    scroll->setWidget(content);
    pageLayout->addWidget(scroll);

    connect(syncRegisterButton, &QPushButton::clicked, this, [this] {
        QString base = syncUrlEdit->text().trimmed();
        while (base.endsWith('/')) base.chop(1);
        const QUrl url(base + "/register");
        if (base.isEmpty() || !url.isValid() || (url.scheme() != "http" && url.scheme() != "https") || url.host().isEmpty() ||
            !url.userInfo().isEmpty() || !url.query().isEmpty() || !url.fragment().isEmpty()) {
            setTone(syncStatus, "error", "Enter the server address first, for example http://my-server:8091");
            return;
        }
        if (!QDesktopServices::openUrl(url)) setTone(syncStatus, "error", "The web page could not be opened.");
    });

    connect(syncSignOutButton, &QPushButton::clicked, this, [this] {
        const SyncCredential stored = loadSyncCredential();
        syncSignOutButton->setEnabled(false);
        setTone(syncStatus, "muted", "Signing out of this PC...");
        QPointer<SettingsWindow> guard(this);
        const QString currentServer = syncUrlEdit->text().trimmed();
        QThreadPool::globalInstance()->start([guard, stored, currentServer] {
            SyncCredential bound = stored;
            QString ignored, revokeError;
            bool revoked = false;
            if (bound.serverUrl.isEmpty()) {
                if (resolveSyncCredential(currentServer, &bound, &ignored))
                    revoked = revokeSyncDevice(bound.serverUrl, bound.token, &revokeError);
            } else {
                revoked = revokeSyncDevice(bound.serverUrl, bound.token, &revokeError);
            }
            clearSyncToken();
            QDir(attachmentsDir()).removeRecursively();  // downloaded recordings leave with the account
            {
                // Signing in again sets up the account settings from the start.
                Store store;
                if (store.open(dbPath(), &ignored)) {
                    store.setSyncState(kConfigRevision, QString());
                    store.setSyncState(kConfigPushBase, QString());
                }
            }
            QMetaObject::invokeMethod(qApp, [guard, revoked] {
                if (!guard) return;
                guard->syncSignOutButton->setEnabled(true);
                guard->lastSyncMessage = revoked
                    ? QStringLiteral("Signed out of this PC. Notes already synced stay in your account.")
                    : QStringLiteral("Signed out of this PC. The server could not be reached to confirm it; you can "
                                     "remove this PC from the devices list on the web.");
                guard->lastSyncSucceeded = revoked;
                guard->refreshSyncPage();
                guard->refreshPhonePage();
            }, Qt::QueuedConnection);
        });
    });

    auto signIn = [this] {
        const QString serverUrl = syncUrlEdit->text().trimmed();
        const QString username = syncUserEdit->text().trimmed();
        const QString password = syncPassEdit->text();
        if (serverUrl.isEmpty() || username.isEmpty() || password.isEmpty()) {
            setTone(syncStatus, "error", "Enter the server address, username and password first.");
            return;
        }
        if (dirty) {
            save();  // the server address must be saved before this PC links to it
            if (dirty) {
                setTone(syncStatus, "error", "Settings could not be saved. Fix the problem shown at the bottom, then sign in.");
                return;
            }
        }
        syncButton->setEnabled(false);
        setTone(syncStatus, "muted", "Signing in...");
        QPointer<SettingsWindow> guard(this);
        const QString label = computerName();
        QThreadPool::globalInstance()->start([guard, serverUrl, username, password, label] {
            QString token, error;
            bool ok = loginAndMintToken(serverUrl, username, password, label, &token, &error);
            if (ok) ok = finishSyncConnection(serverUrl, token, username, &error);
            QMetaObject::invokeMethod(qApp, [guard, ok, error] {
                if (!guard) return;
                guard->syncButton->setEnabled(true);
                guard->syncPassEdit->clear();
                if (ok) {
                    guard->lastSyncMessage = QStringLiteral("Signed in. Notes and settings are syncing now.");
                    guard->lastSyncSucceeded = true;
                    guard->refreshSyncPage();
                    guard->refreshPhonePage();
                    if (guard->syncNow) guard->syncNow();
                } else {
                    guard->showSyncMessage(error, false);
                }
            }, Qt::QueuedConnection);
        });
    };
    connect(syncButton, &QPushButton::clicked, this, signIn);
    connect(syncPassEdit, &QLineEdit::returnPressed, this, signIn);
    return page;
}

void SettingsWindow::refreshSyncPage() {
    if (!syncStatus) return;
    const SyncCredential credential = loadSyncCredential();
    const bool signedIn = !credential.token.isEmpty();
    syncSignedOut->setVisible(!signedIn);
    syncSignedIn->setVisible(signedIn);
    syncUrlEdit->setReadOnly(signedIn);
    syncPassEdit->clear();
    if (!signedIn) {
        if (!lastSyncMessage.isEmpty()) setTone(syncStatus, lastSyncSucceeded ? "ok" : "error", lastSyncMessage);
        else setTone(syncStatus, "muted", "Not signed in. Notes stay on this PC until you sign in.");
        return;
    }
    SyncCredential resolved;
    QString problem;
    const bool bound = resolveSyncCredential(draft.serverUrl, &resolved, &problem);
    const QString name = bound ? resolved.username : credential.username;
    syncAccountLabel->setText(name.isEmpty() ? QStringLiteral("Signed in.") : QStringLiteral("Signed in as %1.").arg(name));
    if (!bound) setTone(syncStatus, "error", problem);
    else if (!lastSyncMessage.isEmpty()) setTone(syncStatus, lastSyncSucceeded ? "ok" : "error", lastSyncMessage);
    else setTone(syncStatus, "ok", "Notes and settings sync with your account.");
}

void SettingsWindow::showSyncMessage(const QString &message, bool success) {
    lastSyncMessage = message;
    lastSyncSucceeded = success;
    if (syncStatus) setTone(syncStatus, success ? "ok" : "error", message);
}

// ---------------------------------------------------------------- Phone login

QWidget *SettingsWindow::buildPhoneLoginPage() {
    auto *page = new QWidget();
    auto *root = new QVBoxLayout(page);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("Sign in a phone", "Sign in the Offnote app on your phone by scanning a code."));
    auto *same = new QLabel("Web, desktop and phone all use the same account.");
    same->setWordWrap(true);
    root->addWidget(same);

    // Signed out: point to the Sync page.
    qrSignedOut = new QWidget();
    auto *out = new QVBoxLayout(qrSignedOut);
    out->setContentsMargins(0, 0, 0, 0);
    auto *first = new QLabel("Sign in to your account first, then show the QR.");
    first->setWordWrap(true);
    out->addWidget(first);
    auto *goSync = makeButton("Go to the Sync page", "primary");
    goSync->setAccessibleName("Go to the Sync page to sign in");
    auto *outRow = new QHBoxLayout();
    outRow->addWidget(goSync);
    outRow->addStretch(1);
    out->addLayout(outRow);
    root->addWidget(qrSignedOut);
    connect(goSync, &QPushButton::clicked, this, [this] { nav->setCurrentRow(Sync); });

    // Signed in: the sign-in QR.
    qrSignedIn = new QWidget();
    auto *in = new QVBoxLayout(qrSignedIn);
    in->setContentsMargins(0, 0, 0, 0);
    in->setSpacing(14);
    auto *only = new QLabel("Scanning this signs in the phone only. It does not sign in this browser or this PC.");
    only->setWordWrap(true);
    only->setProperty("tone", "muted");
    in->addWidget(only);
    qrImage = new QLabel();
    qrImage->setAccessibleName("Phone sign-in QR code");
    qrImage->setAlignment(Qt::AlignCenter);
    qrImage->setMinimumSize(300, 300);
    in->addWidget(qrImage, 0, Qt::AlignHCenter);
    qrStatus = new QLabel();
    qrStatus->setWordWrap(true);
    qrStatus->setAlignment(Qt::AlignCenter);
    qrStatus->setProperty("tone", "muted");
    in->addWidget(qrStatus);
    auto *row = new QHBoxLayout();
    row->addStretch(1);
    qrShow = makeButton("Show sign-in QR", "primary");
    qrShow->setAccessibleName("Show sign-in QR");
    row->addWidget(qrShow);
    row->addStretch(1);
    in->addLayout(row);
    root->addWidget(qrSignedIn);
    root->addStretch(1);

    // The pairing code works once and for 10 minutes; the QR hides itself when it expires.
    qrHideTimer = new QTimer(this);
    qrHideTimer->setInterval(1000);
    connect(qrHideTimer, &QTimer::timeout, this, [this] { tickQrCountdown(); });
    connect(qrShow, &QPushButton::clicked, this, [this] {
        if (qrHideTimer->isActive()) hideQrCode();
        else showQrCode();
    });
    hideQrCode();
    refreshPhonePage();
    return page;
}

void SettingsWindow::tickQrCountdown() {
    const qint64 left = QDateTime::currentDateTimeUtc().secsTo(qrExpires);
    if (left <= 0) { hideQrCode("The code expired. Show a new one when your phone is ready."); return; }
    setTone(qrStatus, "muted",
            QStringLiteral("On your phone, open Offnote and choose Scan QR. This code works once and expires in %1:%2.")
                .arg(left / 60).arg(left % 60, 2, 10, QChar('0')));
}

void SettingsWindow::refreshPhonePage() {
    if (!qrSignedIn) return;
    const bool signedIn = !loadSyncToken().isEmpty();
    if (!signedIn) hideQrCode();
    qrSignedIn->setVisible(signedIn);
    qrSignedOut->setVisible(!signedIn);
}

// The page starts with no code: it is only drawn after "Show sign-in QR", and is cleared
// when it expires, on leaving the page, or when the window closes.
void SettingsWindow::hideQrCode(const QString &why) {
    if (!qrImage) return;
    qrHideTimer->stop();
    qrImage->clear();
    qrShow->setText("Show sign-in QR");
    qrShow->setAccessibleName("Show sign-in QR");
    setTone(qrStatus, "muted", why.isEmpty() ? QStringLiteral("Press Show sign-in QR when your phone is ready to scan.") : why);
}

void SettingsWindow::renderQrPayload(const QString &payload) {
    if (!qrImage) return;
    // MEDIUM error correction still reads when part of the window is covered.
    try {
        const qrcodegen::QrCode qr =
            qrcodegen::QrCode::encodeText(payload.toUtf8().constData(), qrcodegen::QrCode::Ecc::MEDIUM);
        const int border = 4;
        const int side = qr.getSize() + border * 2;
        QImage small(side, side, QImage::Format_RGB32);
        small.fill(0xffffff);
        for (int y = 0; y < qr.getSize(); y++)
            for (int x = 0; x < qr.getSize(); x++)
                if (qr.getModule(x, y)) small.setPixel(x + border, y + border, 0x000000);
        const int want = 300;
        qrImage->setPixmap(QPixmap::fromImage(small.scaled(want, want, Qt::KeepAspectRatio, Qt::FastTransformation)));
        qrShow->setText("Hide QR");
        qrShow->setAccessibleName("Hide sign-in QR");
        qrExpires = QDateTime::currentDateTimeUtc().addSecs(10 * 60);
        qrHideTimer->start();
        tickQrCountdown();  // show the countdown right away
    } catch (const std::exception &) {
        hideQrCode();
        setTone(qrStatus, "error", "The QR code could not be made. Try again.");
    }
}

void SettingsWindow::showQrCode() {
    if (!qrImage || qrBusy) return;
    if (loadSyncToken().isEmpty()) { refreshPhonePage(); return; }
    qrBusy = true;
    qrShow->setEnabled(false);
    setTone(qrStatus, "muted", "Making a one-time sign-in code...");
    QPointer<SettingsWindow> guard(this);
    const QString serverUrl = draft.serverUrl.trimmed();
    QThreadPool::globalInstance()->start([guard, serverUrl] {
        QString code, error;
        const bool ok = requestPairingCode(serverUrl, &code, &error);
        QMetaObject::invokeMethod(qApp, [guard, ok, code, error, serverUrl] {
            if (!guard) return;
            guard->qrBusy = false;
            guard->qrShow->setEnabled(true);
            if (!ok) {
                guard->hideQrCode();
                setTone(guard->qrStatus, "error", error);
                return;
            }
            // Only shown while the Phone page is open.
            if (guard->nav->currentRow() != PhoneLogin) return;
            guard->renderQrPayload(qrlogin::buildSigninUri(serverUrl, code));
        }, Qt::QueuedConnection);
    });
}

// --------------------------------------------------------------------- Outbox

QWidget *SettingsWindow::buildOutboxPage() {
    auto *page = new QWidget();
    auto *root = new QVBoxLayout(page);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("Delivery log", "Every saved note and whether it has been delivered. Pending notes are retried every 30 seconds."));

    outboxSummary = new QLabel();
    outboxSummary->setProperty("tone", "muted");
    outboxTable = new QTableWidget(0, 4);
    outboxTable->setAccessibleName("Recent notes");
    outboxTable->setHorizontalHeaderLabels({"Saved", "Status", "Destination", "Note"});
    outboxTable->setEditTriggers(QAbstractItemView::NoEditTriggers);
    outboxTable->setSelectionBehavior(QAbstractItemView::SelectRows);
    outboxTable->setAlternatingRowColors(true);
    outboxTable->verticalHeader()->hide();
    outboxTable->setShowGrid(false);
    outboxTable->horizontalHeader()->setSectionResizeMode(0, QHeaderView::ResizeToContents);
    outboxTable->horizontalHeader()->setSectionResizeMode(1, QHeaderView::ResizeToContents);
    outboxTable->horizontalHeader()->setSectionResizeMode(2, QHeaderView::ResizeToContents);
    outboxTable->horizontalHeader()->setStretchLastSection(true);

    auto *buttons = new QHBoxLayout();
    auto *more = makeButton("Load 20 more");
    more->setAccessibleName("Load 20 more notes");
    outboxMore = more;
    auto *all = makeButton("Load all");
    all->setAccessibleName("Load all notes");
    outboxAll = all;
    auto *refresh = makeButton("Refresh");
    refresh->setAccessibleName("Refresh outbox");
    auto *retry = makeButton("Retry pending now", "primary");
    outboxRetry = retry;
    retry->setAccessibleName("Retry pending notes now");
    buttons->addWidget(outboxSummary, 1);
    buttons->addWidget(more);
    buttons->addWidget(all);
    buttons->addWidget(refresh);
    buttons->addWidget(retry);

    root->addWidget(outboxTable, 1);
    root->addLayout(buttons);
    connect(more, &QPushButton::clicked, this, [this] { outboxLimit += 20; refreshOutbox(); });
    connect(all, &QPushButton::clicked, this, [this] { outboxLimit = -1; refreshOutbox(); });
    connect(refresh, &QPushButton::clicked, this, [this] { refreshOutbox(); });
    connect(retry, &QPushButton::clicked, this, [this] {
        if (retryNow) retryNow();
        setTone(outboxSummary, "muted", "Retrying...");
    });
    return page;
}

void SettingsWindow::refreshOutbox() {
    Store store;
    QString error;
    if (!store.open(dbPath(), &error)) { setTone(outboxSummary, "error", error); return; }
    const int total = store.totalCount();
    // A growing limit keeps the page fast on big databases; -1 loads everything.
    // A limit past the end simply returns what exists, so no clamping is needed.
    const QList<NoteRow> rows = store.recent(outboxLimit);
    const int pending = store.pendingCount();
    outboxRetry->setVisible(store.failedCount() > 0);
    const int shown = rows.size();
    const bool hasMore = shown < total;
    outboxMore->setVisible(hasMore);
    outboxAll->setVisible(hasMore);
    if (hasMore) outboxAll->setText(QStringLiteral("Load all (%1)").arg(total));
    const QFont bodyFont = appearance.reading() ? noteFont(appearance) : font();
    outboxTable->verticalHeader()->setDefaultSectionSize(QFontMetrics(bodyFont).height() + 16);
    outboxTable->setWordWrap(false);
    outboxTable->setRowCount(shown);
    for (int i = 0; i < rows.size(); ++i) {
        const NoteRow &r = rows[i];
        const QDateTime when = QDateTime::fromString(r.createdAt, Qt::ISODate).toLocalTime();
        const QString status = r.processed ? "Delivered" : r.error.isEmpty() ? "Queued" : "Retrying";
        auto *time = new QTableWidgetItem(when.isValid() ? when.toString("yyyy-MM-dd HH:mm") : r.createdAt);
        auto *state = new QTableWidgetItem(status);
        if (!r.processed && !r.error.isEmpty()) state->setToolTip(r.error.left(300).toHtmlEscaped());
        state->setForeground(QColor(r.processed ? colors.success : r.error.isEmpty() ? colors.accent : colors.error));
        auto *dest = new QTableWidgetItem(r.targets.isEmpty() ? "-" : r.targets.split(',').join(", "));
        QString firstLine = r.data.section('\n', 0, 0);
        if (r.kind == "voice") {
            // Voice notes show their transcript and where the recording is.
            firstLine = "Voice: " + (firstLine.trimmed().isEmpty() ? QStringLiteral("(no transcript)") : firstLine) +
                        " - " + audioStatus(r);
        } else if (r.kind == "ink") {
            firstLine = "Drawing" + (firstLine.trimmed().isEmpty() ? QString() : ": " + firstLine);
        }
        auto *note = new QTableWidgetItem(firstLine);
        note->setData(Qt::AccessibleTextRole, firstLine);
        note->setFont(bodyFont);
        note->setToolTip(QStringLiteral("<p style='white-space:pre-wrap; font-family:%1; font-size:%2pt; line-height:%3%'>%4</p>")
                            .arg(bodyFont.family()).arg(bodyFont.pointSizeF()).arg(appearance.reading() ? appearance.spacing : 120)
                            .arg(r.data.left(600).toHtmlEscaped()));
        outboxTable->setItem(i, 0, time);
        outboxTable->setItem(i, 1, state);
        outboxTable->setItem(i, 2, dest);
        outboxTable->setItem(i, 3, note);
    }
    const QString scope = hasMore ? QStringLiteral(" Showing the latest %1 of %2.").arg(shown).arg(total)
                                        : QStringLiteral(" Showing %1.").arg(shown);
    setTone(outboxSummary, pending ? "error" : "muted",
            pending ? QStringLiteral("%1 note(s) waiting for delivery.").arg(pending) + scope
                    : rows.isEmpty() ? QStringLiteral("No notes yet. Saved notes appear here.")
                                     : QStringLiteral("Everything delivered.") + scope);
    if (!store.readOnlyReason().isEmpty()) setTone(outboxSummary, "error", store.readOnlyReason());
}

// ---------------------------------------------------------------------- About

QWidget *SettingsWindow::buildAboutPage() {
    auto *page = new QWidget();
    auto *root = new QVBoxLayout(page);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("About", "Version, license and the decisions still open."));

    auto addText = [root](const QString &text, const char *tone, const QString &accessibleName) {
        auto *label = new QLabel(text);
        label->setTextFormat(Qt::PlainText);
        label->setWordWrap(true);
        label->setTextInteractionFlags(Qt::TextSelectableByMouse);
        if (tone) label->setProperty("tone", tone);
        label->setAccessibleName(accessibleName);
        root->addWidget(label);
        return label;
    };
    QLabel *name = addText(QStringLiteral("Offnote %1").arg(OFFNOTE_VERSION), nullptr, "App name and version");
    name->setStyleSheet("font-size: 15px; font-weight: 600;");
    addText("License: Apache-2.0", "muted", "License");
    addText("Notes stay on this device until sent to destinations you set up. Not a medical device.", nullptr, "Privacy");

    QLabel *open = addText("Open decisions", nullptr, "Open decisions heading");
    open->setStyleSheet("font-weight: 600; margin-top: 8px;");
    addText("- Name: keep \"Offnote\" or rename before store listings?\n"
            "- Delivered notes: keep 30 days, 90 days, or until you prune?\n"
            "- Encryption at rest: before or after public launch?\n"
            "- Voice transcription: default off; which provider to recommend?\n"
            "- Reminders when travelling: keep local clock time or original moment?",
            nullptr, "Open decisions");
    addText("See DECISIONS.md in the repository.", "muted", "Where decisions are recorded");
    root->addStretch(1);
    return page;
}
