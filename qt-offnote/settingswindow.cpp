#include "settingswindow.h"

#include "delivery.h"
#include "qrlogin.h"
#include "router.h"
#include "secstore.h"
#include "shortcut.h"
#include "store.h"
#include "sync.h"
#include "version.h"
#include "qr/qrcodegen.hpp"

#include <QCheckBox>
#include <QCloseEvent>
#include <QComboBox>
#include <QCoreApplication>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QFileDialog>
#include <QFormLayout>
#include <QFrame>
#include <QHBoxLayout>
#include <QHeaderView>
#include <QImage>
#include <QKeyEvent>
#include <QPixmap>
#include <QLabel>
#include <QLineEdit>
#include <QListWidget>
#include <QMessageBox>
#include <QPointer>
#include <QPushButton>
#include <QScrollArea>
#include <QSettings>
#include <QStackedWidget>
#include <QStyle>
#include <QTableWidget>
#include <QThreadPool>
#include <QTimer>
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
    auto *l = new QLabel("<b style='font-size:17px'>" + title + "</b><br><span style='color:#8d94a7'>" + hint + "</span>");
    l->setTextFormat(Qt::RichText);
    l->setWordWrap(true);
    return l;
}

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

const char kStyle[] =
    "SettingsWindow, QWidget#page { background: #15171d; }"
    "QWidget { color: #eef0f7; font-size: 13px; }"
    "QLabel { background: transparent; }"
    "QLabel[tone=\"error\"] { color: #ff8a7a; }"
    "QLabel[tone=\"ok\"] { color: #5ae08a; }"
    "QLabel[tone=\"muted\"] { color: #8d94a7; }"
    "QLabel[tone=\"warn\"] { color: #f2c46d; }"
    "QListWidget#nav { background: #101218; border: none; border-right: 1px solid #262a35; padding-top: 8px; outline: 0; }"
    "QListWidget#nav::item { padding: 10px 18px; color: #aab1c5; border-left: 3px solid transparent; }"
    "QListWidget#nav::item:selected { background: #1b1e27; color: #ffffff; border-left: 3px solid #8ba0f4; }"
    "QListWidget#nav::item:hover:!selected { background: #161922; }"
    "QListWidget#connList { background: #1b1e27; border: 1px solid #2e3340; border-radius: 8px; padding: 4px; outline: 0; }"
    "QListWidget#connList::item { padding: 8px 10px; border-radius: 6px; }"
    "QListWidget#connList::item:selected { background: #2b3350; }"
    "QLineEdit, QComboBox { background: #20242e; border: 1px solid #393f4f; border-radius: 7px; padding: 7px 9px;"
    " selection-background-color: #5d72c6; min-height: 18px; }"
    "QLineEdit:hover, QComboBox:hover { border-color: #596278; }"
    "QLineEdit:focus, QComboBox:focus { border: 1px solid #8ba0f4; }"
    "QLineEdit[invalid=\"true\"], QComboBox[invalid=\"true\"] { border: 1px solid #e5604f; }"
    "QLineEdit:read-only { color: #eef0f7; }"
    "QComboBox::drop-down { border: none; width: 22px; }"
    "QComboBox QAbstractItemView { background: #20242e; border: 1px solid #393f4f; selection-background-color: #2b3350; outline: 0; }"
    "QPushButton { background: #262b38; border: 1px solid #3a4152; border-radius: 7px; padding: 7px 14px; }"
    "QPushButton:hover { background: #2f3546; }"
    "QPushButton:pressed { background: #202431; }"
    "QPushButton:disabled { color: #6c7388; background: #1d2029; }"
    "QPushButton:focus { border: 1px solid #8ba0f4; }"
    "QCheckBox:focus { color: #ffffff; }"
    "QCheckBox::indicator:focus { border: 1px solid #8ba0f4; }"
    "QListWidget:focus { border: 1px solid #8ba0f4; }"
    "QPushButton[role=\"primary\"] { background: #5d72c6; border-color: #6f84d8; color: #ffffff; font-weight: 600; }"
    "QPushButton[role=\"primary\"]:hover { background: #6a80d6; }"
    "QPushButton[role=\"primary\"]:disabled { background: #2c3454; color: #8d94a7; border-color: #2c3454; }"
    "QPushButton[role=\"danger\"] { color: #ff8a7a; }"
    "QCheckBox { spacing: 8px; }"
    "QCheckBox::indicator { width: 16px; height: 16px; border: 1px solid #4a5166; border-radius: 4px; background: #20242e; }"
    "QCheckBox::indicator:checked { background: #5d72c6; border-color: #8ba0f4; }"
    "QTableWidget { background: #1b1e27; border: 1px solid #2e3340; border-radius: 8px; gridline-color: #262a35;"
    " alternate-background-color: #1e2230; outline: 0; }"
    "QTableWidget::item { padding: 5px 8px; }"
    "QTableWidget::item:selected { background: #2b3350; color: #ffffff; }"
    "QHeaderView::section { background: #101218; color: #8d94a7; border: none; border-bottom: 1px solid #262a35; padding: 7px 8px; }"
    "QScrollArea { border: none; background: #15171d; }"
    "QScrollArea > QWidget > QWidget { background: #15171d; }"
    "QScrollBar:vertical { background: transparent; width: 10px; }"
    "QScrollBar::handle:vertical { background: #484f63; border-radius: 5px; min-height: 24px; }"
    "QScrollBar::add-line, QScrollBar::sub-line { height: 0; }"
    "QFrame#footer { background: #101218; border-top: 1px solid #262a35; }"
    "QMessageBox { background: #15171d; }";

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
                               std::function<void()> retry, std::function<void()> sync)
    : draft(initial), applied(std::move(appliedCallback)), retryNow(std::move(retry)), syncNow(std::move(sync)) {
    setAttribute(Qt::WA_DeleteOnClose);
    setWindowTitle("Offnote Settings");
    resize(820, 600);
    setMinimumSize(700, 500);
    setStyleSheet(kStyle);
    autostartWanted = autostartEnabled();

    auto *outer = new QVBoxLayout(this);
    outer->setContentsMargins(0, 0, 0, 0);
    outer->setSpacing(0);

    auto *body = new QHBoxLayout();
    body->setSpacing(0);
    nav = new QListWidget();
    nav->setObjectName("nav");
    nav->setFixedWidth(170);
    nav->setAccessibleName("Settings sections");
    nav->setFocusPolicy(Qt::TabFocus);
    for (const char *name : {"Connections", "Routing", "Shortcuts", "General", "Sync", "Phone login", "Outbox", "About"}) nav->addItem(name);
    body->addWidget(nav);

    stack = new QStackedWidget();
    stack->setObjectName("page");
    stack->addWidget(buildConnectionsPage());
    stack->addWidget(buildRoutingPage());
    stack->addWidget(buildShortcutsPage());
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

    connect(nav, &QListWidget::currentRowChanged, stack, &QStackedWidget::setCurrentIndex);
    connect(nav, &QListWidget::currentRowChanged, this, [this](int row) {
        hideQrCode();  // never left on screen behind another page
        if (row == Outbox) { outboxLimit = 20; refreshOutbox(); }
        if (row == Sync) {
            syncUrlEdit->setText(draft.serverUrl);
            refreshSyncPage();
        }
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
    if (qrHideTimer && qrHideTimer->isActive()) hideQrCode("Settings changed, so the code was hidden. Save, then show it again.");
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
    if (autostartWanted != autostartEnabled()) setAutostart(autostartWanted);
    dirty = false;
    saveButton->setEnabled(false);
    setWindowTitle("Offnote Settings");
    const QString warning = applied ? applied() : QString();
    if (warning.isEmpty()) setTone(statusLabel, "ok", "Saved and applied.");
    else setTone(statusLabel, "error", "Saved. " + warning);
}

// ---------------------------------------------------------------- Connections

QWidget *SettingsWindow::buildConnectionsPage() {
    auto *page = new QWidget();
    auto *root = new QVBoxLayout(page);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("Connections", "Where your notes are delivered. Each note is saved locally first, then sent to its connection."));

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
    typeCombo = new QComboBox();
    typeCombo->setAccessibleName("Connection type");
    typeCombo->addItem("Markdown folder", "markdown");
    typeCombo->addItem("Obsidian vault", "obsidian");
    typeCombo->addItem("Logseq graph", "logseq");
    typeCombo->addItem("AFFiNE (via sidecar)", "affine");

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
    urlEdit->setAccessibleName("Sidecar URL");
    urlEdit->setPlaceholderText("http://your-sidecar-host:8787");
    tokenRow = new QWidget();
    auto *tokenLayout = new QHBoxLayout(tokenRow);
    tokenLayout->setContentsMargins(0, 0, 0, 0);
    tokenEdit = new QLineEdit();
    tokenEdit->setAccessibleName("Sidecar token");
    tokenEdit->setEchoMode(QLineEdit::Password);
    tokenEdit->setPlaceholderText("token printed by the sidecar's install.sh");
    auto *showToken = new QCheckBox("Show");
    showToken->setAccessibleName("Show sidecar token");
    tokenLayout->addWidget(tokenEdit, 1);
    tokenLayout->addWidget(showToken);
    connectorEdit = new QLineEdit();
    connectorEdit->setAccessibleName("Sidecar connector name");
    connectorEdit->setPlaceholderText("a name from the sidecar's connectors.json");

    form->addRow("Name", nameEdit);
    form->addRow("Type", typeCombo);
    form->addRow("Folder", pathRow);
    form->addRow("Sidecar URL", urlEdit);
    form->addRow("Token", tokenRow);
    form->addRow("Connector", connectorEdit);
    formRoot->addLayout(form);

    connError = new QLabel();
    connError->setWordWrap(true);
    connError->setProperty("tone", "error");
    formRoot->addWidget(connError);
    urlWarning = new QLabel();
    urlWarning->setWordWrap(true);
    urlWarning->setProperty("tone", "warn");
    urlWarning->setAccessibleName("Sidecar URL warning");
    urlWarning->hide();
    formRoot->addWidget(urlWarning);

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
        item->setForeground(bad ? QColor("#ff8a7a") : QColor("#eef0f7"));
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
    if (why.isEmpty() && duplicate[row]) why = "uses a name another connection already has";
    setTone(connError, "error", why.isEmpty() ? QString() : "This connection " + why + ".");
    // Non-blocking: plain http is fine on this PC, a home network or a tailnet, but not beyond.
    const bool insecure = affine && isInsecureRemoteUrl(c.sidecarUrl);
    setTone(urlWarning, "warn", insecure ? QStringLiteral("Warning: this http:// address is not on this PC, a private "
                                                          "network or a Tailscale tailnet, so the token and your notes "
                                                          "would travel unencrypted. Use https:// if you can.")
                                         : QString());
    urlWarning->setVisible(insecure);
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
    defaultCombo = new QComboBox();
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
    tryBox->setStyleSheet("QFrame { background: #1b1e27; border: 1px solid #2e3340; border-radius: 8px; }"
                          "QLabel { border: none; }");
    auto *tryLayout = new QVBoxLayout(tryBox);
    tryLayout->addWidget(new QLabel("<b>Try it</b> - type a sample note to see where it would go"));
    previewEdit = new QLineEdit();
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
        auto *target = new QComboBox();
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

// -------------------------------------------------------------------- General

QWidget *SettingsWindow::buildGeneralPage() {
    auto *page = new QWidget();
    auto *root = new QVBoxLayout(page);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("General", "Startup and where your data lives."));

    auto *startup = new QCheckBox("Start Offnote when I sign in to Windows");
    startup->setAccessibleName("Start with Windows");
    startup->setChecked(autostartWanted);
    root->addWidget(startup);
    connect(startup, &QCheckBox::toggled, this, [this](bool on) { autostartWanted = on; markDirty(); });

    auto *where = new QLabel(QStringLiteral("<b>Data folder</b><br><span style='color:#8d94a7'>%1</span><br><br>"
                                            "<b>Config file</b><br><span style='color:#8d94a7'>%2</span><br><br>"
                                            "<b>Note outbox</b><br><span style='color:#8d94a7'>%3</span>")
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

// The hub this PC syncs notes with, plus the sign-in that mints this PC's
// device token. The URL is a normal saved setting; the token is sealed in
// the OS credential store and never appears here, in config.yaml, or in QR.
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
    root->addWidget(heading("Sync", "Connect this PC to your Offnote web account. Eligible unsynced notes already "
                                    "in this PC's outbox and future notes will join that account; notes from the account "
                                    "will appear on this PC."));

    auto *form = new QFormLayout();
    syncUrlEdit = new QLineEdit(draft.serverUrl);
    syncUrlEdit->setAccessibleName("Sync server URL");
    syncUrlEdit->setPlaceholderText("https://notes.example.org");
    form->addRow("Server URL", syncUrlEdit);
    connect(syncUrlEdit, &QLineEdit::textChanged, this, [this](const QString &text) {
        draft.serverUrl = text.trimmed();
        markDirty();
    });
    root->addLayout(form);

    syncWebButton = makeButton("Open web account to register or sign in");
    syncWebButton->setAccessibleName("Open web account to register or sign in");
    root->addWidget(syncWebButton);
    auto *webSteps = new QLabel("In the web account, choose Connect desktop and copy the one-time code here. "
                                "Or sign in below with your account name and password.");
    webSteps->setWordWrap(true);
    webSteps->setProperty("tone", "muted");
    root->addWidget(webSteps);
    connect(syncWebButton, &QPushButton::clicked, this, [this] {
        const QUrl url(syncUrlEdit->text().trimmed());
        if (!url.isValid() || (url.scheme() != "http" && url.scheme() != "https") || url.host().isEmpty() ||
            !url.userInfo().isEmpty() || !url.query().isEmpty() || !url.fragment().isEmpty()) {
            setTone(syncStatus, "error", "Enter and save a valid web server URL first.");
            return;
        }
        if (!QDesktopServices::openUrl(url))
            setTone(syncStatus, "error", "The web account page could not be opened.");
    });

    auto *codeRow = new QHBoxLayout();
    syncCodeEdit = new QLineEdit();
    syncCodeEdit->setAccessibleName("One-time web connection code");
    syncCodeEdit->setPlaceholderText("One-time code from web Settings");
    codeRow->addWidget(syncCodeEdit, 1);
    syncCodeButton = makeButton("Connect with code", "primary");
    syncCodeButton->setAccessibleName("Connect with one-time code");
    codeRow->addWidget(syncCodeButton);
    root->addLayout(codeRow);

    syncUserEdit = new QLineEdit();
    syncUserEdit->setAccessibleName("Sync username");
    syncUserEdit->setPlaceholderText("Username");
    root->addWidget(syncUserEdit);
    syncPassEdit = new QLineEdit();
    syncPassEdit->setAccessibleName("Sync password");
    syncPassEdit->setPlaceholderText("Password (used once to sign in, never stored)");
    syncPassEdit->setEchoMode(QLineEdit::Password);
    root->addWidget(syncPassEdit);

    syncStatus = new QLabel();
    syncStatus->setWordWrap(true);
    syncStatus->setProperty("tone", "muted");
    root->addWidget(syncStatus);

    syncButton = makeButton("Sign in and sync", "primary");
    syncButton->setAccessibleName("Sign in to sync");
    auto *row = new QHBoxLayout();
    row->addWidget(syncButton);
    row->addStretch(1);
    root->addLayout(row);
    root->addStretch(1);
    scroll->setWidget(content);
    pageLayout->addWidget(scroll);

    connect(syncCodeButton, &QPushButton::clicked, this, [this] {
        const QString serverUrl = syncUrlEdit->text().trimmed();
        const QString code = syncCodeEdit->text().trimmed();
        if (serverUrl.isEmpty() || code.isEmpty()) {
            setTone(syncStatus, "error", "Enter the web server URL and one-time code first.");
            return;
        }
        if (dirty) {
            setTone(syncStatus, "error", "Save the web server URL before connecting.");
            return;
        }
        syncCodeButton->setEnabled(false);
        syncButton->setEnabled(false);
        setTone(syncStatus, "muted", "Connecting this PC…");
        QPointer<SettingsWindow> guard(this);
        QThreadPool::globalInstance()->start([guard, serverUrl, code] {
            QString token, username, error;
            bool ok = redeemPairingCode(serverUrl, code, QStringLiteral("windows"), &token, &username, &error);
            if (ok) ok = finishSyncConnection(serverUrl, token, username, &error);
            QMetaObject::invokeMethod(qApp, [guard, ok, error] {
                if (!guard) return;
                guard->syncCodeButton->setEnabled(true);
                guard->syncButton->setEnabled(true);
                guard->syncCodeEdit->clear();
                if (ok) {
                    guard->lastSyncMessage = QStringLiteral("Connected. Sync is starting.");
                    guard->lastSyncSucceeded = true;
                    guard->refreshSyncPage();
                    if (guard->syncNow) guard->syncNow();
                } else {
                    guard->showSyncMessage(error, false);
                }
            }, Qt::QueuedConnection);
        });
    });

    connect(syncButton, &QPushButton::clicked, this, [this] {
        const SyncCredential stored = loadSyncCredential();
        if (!stored.token.isEmpty()) {
            syncButton->setEnabled(false);
            syncCodeButton->setEnabled(false);
            setTone(syncStatus, "muted", "Disconnecting this PC…");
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
                QMetaObject::invokeMethod(qApp, [guard, revoked] {
                    if (!guard) return;
                    guard->syncButton->setEnabled(true);
                    guard->syncCodeButton->setEnabled(true);
                    guard->syncPassEdit->clear();
                    guard->lastSyncMessage = revoked
                        ? QStringLiteral("Disconnected on this PC. Notes already synced stay on the server.")
                        : QStringLiteral("Disconnected on this PC. The server could not confirm token revocation; remove this device in web Settings if needed.");
                    guard->lastSyncSucceeded = revoked;
                    guard->refreshSyncPage();
                }, Qt::QueuedConnection);
            });
            return;
        }
        const QString serverUrl = syncUrlEdit->text().trimmed();
        const QString username = syncUserEdit->text().trimmed();
        const QString password = syncPassEdit->text();
        if (serverUrl.isEmpty() || username.isEmpty() || password.isEmpty()) {
            setTone(syncStatus, "error", "Enter the server URL, username and password first.");
            return;
        }
        if (dirty) {
            setTone(syncStatus, "error", "You have unsaved changes. Save them first, then sign in.");
            return;
        }
        syncButton->setEnabled(false);
        syncCodeButton->setEnabled(false);
        setTone(syncStatus, "muted", "Signing in\u2026");
        QPointer<SettingsWindow> guard(this);
        QThreadPool::globalInstance()->start([guard, serverUrl, username, password] {
            QString token, error;
            bool ok = loginAndMintToken(serverUrl, username, password, QStringLiteral("windows"), &token, &error);
            if (ok) ok = finishSyncConnection(serverUrl, token, username, &error);
            QMetaObject::invokeMethod(qApp, [guard, ok, error] {
                if (!guard) return;
                guard->syncButton->setEnabled(true);
                guard->syncCodeButton->setEnabled(true);
                guard->syncPassEdit->clear();
                if (ok) {
                    guard->lastSyncMessage = QStringLiteral("Connected. Sync is starting.");
                    guard->lastSyncSucceeded = true;
                    guard->refreshSyncPage();
                    if (guard->syncNow) guard->syncNow();
                } else {
                    guard->showSyncMessage(error, false);
                }
            }, Qt::QueuedConnection);
        });
    });
    return page;
}

void SettingsWindow::refreshSyncPage() {
    if (!syncStatus) return;
    const SyncCredential credential = loadSyncCredential();
    syncUserEdit->setText(QString());
    syncPassEdit->clear();
    if (credential.token.isEmpty()) {
        syncButton->setText("Sign in and sync");
        syncButton->setAccessibleName("Sign in to sync");
        syncCodeEdit->setEnabled(true);
        syncCodeButton->setEnabled(true);
        syncWebButton->setEnabled(true);
        if (!lastSyncMessage.isEmpty()) setTone(syncStatus, lastSyncSucceeded ? "ok" : "error", lastSyncMessage);
        else setTone(syncStatus, "muted", "Not connected. Notes stay on this PC until you connect.");
    } else {
        syncButton->setText("Disconnect this PC");
        syncButton->setAccessibleName("Disconnect this PC from web sync");
        syncCodeEdit->setEnabled(false);
        syncCodeButton->setEnabled(false);
        syncWebButton->setEnabled(true);
        SyncCredential resolved;
        QString problem;
        if (!resolveSyncCredential(draft.serverUrl, &resolved, &problem)) {
            setTone(syncStatus, "error", problem);
        } else if (!lastSyncMessage.isEmpty()) {
            setTone(syncStatus, lastSyncSucceeded ? "ok" : "error", lastSyncMessage);
        } else {
            setTone(syncStatus, "ok", "Connected to " + resolved.username + ". Text notes sync both ways.");
        }
    }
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
    root->addWidget(heading("Phone login", "Scan a code with the Offnote app on your phone to copy these settings over."));

    auto *warn = new QLabel("Anyone who scans this code gets your connections, including sidecar tokens. "
                            "Your sync pairing code also travels in it when this PC is signed in; it is single-use and "
                            "dies in 10 minutes. The transcription API key never does. Only scan it with your own phone. "
                            "The code hides itself after 60 seconds.");
    warn->setProperty("tone", "error");
    warn->setWordWrap(true);
    root->addWidget(warn);

    qrImage = new QLabel();
    qrImage->setAccessibleName("Login QR code");
    qrImage->setAlignment(Qt::AlignCenter);
    qrImage->setMinimumSize(300, 300);
    root->addWidget(qrImage, 0, Qt::AlignHCenter);

    qrStatus = new QLabel();
    qrStatus->setWordWrap(true);
    qrStatus->setAlignment(Qt::AlignCenter);
    qrStatus->setProperty("tone", "muted");
    root->addWidget(qrStatus);

    auto *row = new QHBoxLayout();
    row->addStretch(1);
    qrShow = makeButton("Show QR code", "primary");
    qrShow->setAccessibleName("Show login QR code");
    row->addWidget(qrShow);
    row->addStretch(1);
    root->addLayout(row);
    root->addStretch(1);

    qrHideTimer = new QTimer(this);
    qrHideTimer->setSingleShot(true);
    qrHideTimer->setInterval(60000);
    connect(qrHideTimer, &QTimer::timeout, this, [this] { hideQrCode("The code was hidden after 60 seconds."); });
    connect(qrShow, &QPushButton::clicked, this, [this] {
        if (qrHideTimer->isActive()) hideQrCode();
        else showQrCode();
    });
    hideQrCode();
    return page;
}

// The page starts with no code: it is only drawn after "Show QR code", and is cleared again
// after 60 seconds, on leaving the page, or when the window closes.
void SettingsWindow::hideQrCode(const QString &why) {
    if (!qrImage) return;
    qrHideTimer->stop();
    qrImage->clear();
    qrShow->setText("Show QR code");
    qrShow->setAccessibleName("Show login QR code");
    setTone(qrStatus, "muted", why.isEmpty() ? QStringLiteral("Press Show QR code when your phone is ready to scan.") : why);
}

void SettingsWindow::renderQrPayload(const QString &payload, const QString &doneMessage) {
    if (!qrImage) return;
    if (payload.size() > qrlogin::kMaxPayloadChars) {
        hideQrCode();
        setTone(qrStatus, "error", "These settings are too large for a QR code. Remove a connection and try again.");
        return;
    }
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
        qrShow->setText("Hide QR code");
        qrShow->setAccessibleName("Hide login QR code");
        qrHideTimer->start();
        setTone(qrStatus, "muted", doneMessage);
    } catch (const std::exception &) {
        hideQrCode();
        setTone(qrStatus, "error", "The QR code could not be made. Remove a connection and try again.");
    }
}

void SettingsWindow::showQrCode() {
    if (!qrImage) return;
    // The code must match config.yaml on disk, so unsaved edits are never encoded.
    if (dirty) {
        hideQrCode();
        setTone(qrStatus, "error", "You have unsaved changes. Save them first, then show the code.");
        return;
    }
    const QStringList errors = validateConfig(draft);
    if (!errors.isEmpty()) {
        hideQrCode();
        setTone(qrStatus, "error", "Fix the settings first (" + errors.first() + "), then show the code.");
        return;
    }
    SyncCredential credential;
    QString bindingError;
    const bool linked = !draft.serverUrl.trimmed().isEmpty() &&
                        resolveSyncCredential(draft.serverUrl.trimmed(), &credential, &bindingError);
    if (!linked) {
        // Not signed in: plain config handoff, no sync pairing.
        renderQrPayload(qrlogin::buildPayload(draft),
                        "On your phone: Offnote Settings, Scan QR, then Save. Folder paths of this PC are "
                        "left out. Sync is not included; connect this PC to the same account first. The code hides "
                        "itself in 60 seconds.");
        return;
    }
    // Signed in: mint a single-use pairing code so the phone gets its own
    // device token, then show the v2 envelope.
    if (qrBusy) return;
    qrBusy = true;
    qrShow->setEnabled(false);
    setTone(qrStatus, "muted", "Making a one-time pairing code\u2026");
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
            guard->renderQrPayload(qrlogin::buildPayloadV2(serverUrl, code, guard->draft),
                                   "On your phone: Offnote Settings, Scan QR, then Save. This code pairs sync too "
                                   "and dies in 10 minutes. The code hides itself in 60 seconds.");
        }, Qt::QueuedConnection);
    });
}

// --------------------------------------------------------------------- Outbox

QWidget *SettingsWindow::buildOutboxPage() {
    auto *page = new QWidget();
    auto *root = new QVBoxLayout(page);
    root->setContentsMargins(24, 20, 24, 16);
    root->setSpacing(14);
    root->addWidget(heading("Outbox", "Every saved note and whether it has been delivered. Pending notes are retried every 30 seconds."));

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
    outboxTable->setRowCount(shown);
    for (int i = 0; i < rows.size(); ++i) {
        const NoteRow &r = rows[i];
        const QDateTime when = QDateTime::fromString(r.createdAt, Qt::ISODate).toLocalTime();
        const QString status = r.processed ? "Delivered" : r.error.isEmpty() ? "Queued" : "Retrying";
        auto *time = new QTableWidgetItem(when.isValid() ? when.toString("yyyy-MM-dd HH:mm") : r.createdAt);
        auto *state = new QTableWidgetItem(status);
        if (!r.processed && !r.error.isEmpty()) state->setToolTip(r.error.left(300).toHtmlEscaped());
        state->setForeground(r.processed ? QColor("#5ae08a") : r.error.isEmpty() ? QColor("#8ba0f4") : QColor("#ff8a7a"));
        auto *dest = new QTableWidgetItem(r.targets.isEmpty() ? "-" : r.targets.split(',').join(", "));
        const QString firstLine = r.data.section('\n', 0, 0);
        auto *note = new QTableWidgetItem(firstLine);
        note->setToolTip("<p style='white-space:pre'>" + r.data.left(600).toHtmlEscaped() + "</p>");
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
            "- Reminders when travelling: keep local clock time or original moment?\n"
            "- Phone-login QR: include the transcription API key, or re-enter it on the phone?",
            nullptr, "Open decisions");
    addText("See DECISIONS.md in the repository.", "muted", "Where decisions are recorded");
    root->addStretch(1);
    return page;
}
