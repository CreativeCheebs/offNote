#pragma once
#include "config.h"

#include <QWidget>
#include <functional>

class QCheckBox;
class QKeyEvent;
class QComboBox;
class QLabel;
class QLineEdit;
class QListWidget;
class QPushButton;
class QStackedWidget;
class QTableWidget;
class QTimer;
class QVBoxLayout;
class QFormLayout;
class ShortcutEdit;

// The Settings window: connections, tag routing, shortcuts, general options, phone login,
// the outbox and About.
// Edits go into a working copy and are only written to config.yaml on Save.
class SettingsWindow : public QWidget {
public:
    enum Page { Connections, Routing, Shortcuts, General, Sync, PhoneLogin, Outbox, About };  // also the nav row

    // `applied` runs after config.yaml is saved and returns a warning (empty if all is well),
    // e.g. when the new global hotkey could not be registered. `retryNow` kicks delivery.
    SettingsWindow(const AppConfig &initial, std::function<QString()> applied, std::function<void()> retryNow,
                   std::function<void()> syncNow);
    void showPage(Page page);
    void refreshOutbox();
    void showSyncMessage(const QString &message, bool success);

protected:
    void closeEvent(QCloseEvent *event) override;
    void keyPressEvent(QKeyEvent *event) override;

private:
    QWidget *buildConnectionsPage();
    QWidget *buildRoutingPage();
    QWidget *buildShortcutsPage();
    QWidget *buildGeneralPage();
    QWidget *buildSyncPage();
    QWidget *buildPhoneLoginPage();
    QWidget *buildOutboxPage();
    QWidget *buildAboutPage();
    void showQrCode();
    void hideQrCode(const QString &why = QString());

    void markDirty();
    void save();
    void selectConnection(int row);
    void loadConnectionForm();
    void refreshConnectionState();
    void rebuildRouting();
    void refreshRoutePreview();
    void runConnectionTest();

    AppConfig draft;
    std::function<QString()> applied;
    std::function<void()> retryNow;
    std::function<void()> syncNow;
    bool dirty = false;
    bool loading = false;
    bool testing = false;
    bool autostartWanted = false;

    QListWidget *nav = nullptr;
    QStackedWidget *stack = nullptr;
    QLabel *errorLabel = nullptr;
    QLabel *statusLabel = nullptr;
    QPushButton *saveButton = nullptr;

    // Connections page
    QListWidget *connList = nullptr;
    QWidget *connForm = nullptr;
    QLabel *connEmpty = nullptr;
    QFormLayout *form = nullptr;
    QLineEdit *nameEdit = nullptr;
    QComboBox *typeCombo = nullptr;
    QWidget *pathRow = nullptr;
    QLineEdit *pathEdit = nullptr;
    QLineEdit *urlEdit = nullptr;
    QWidget *tokenRow = nullptr;
    QLineEdit *tokenEdit = nullptr;
    QLineEdit *connectorEdit = nullptr;
    QLabel *connError = nullptr;
    QLabel *urlWarning = nullptr;
    QLabel *testResult = nullptr;
    QPushButton *testButton = nullptr;

    // Routing page
    QComboBox *defaultCombo = nullptr;
    QVBoxLayout *rulesLayout = nullptr;
    QLineEdit *previewEdit = nullptr;
    QLabel *previewLabel = nullptr;

    // Shortcuts page
    ShortcutEdit *toggleEdit = nullptr;
    ShortcutEdit *saveEdit = nullptr;
    QLabel *shortcutError = nullptr;

    // Phone login page
    QLabel *qrImage = nullptr;
    QLabel *qrStatus = nullptr;
    QPushButton *qrShow = nullptr;
    QTimer *qrHideTimer = nullptr;
    bool qrBusy = false;

    // Sync page (server URL is a saved setting; the token lives sealed in
    // the OS credential store and never touches config.yaml or the QR code)
    QLineEdit *syncUrlEdit = nullptr;
    QLineEdit *syncUserEdit = nullptr;
    QLineEdit *syncPassEdit = nullptr;
    QLabel *syncStatus = nullptr;
    QPushButton *syncButton = nullptr;
    QPushButton *syncWebButton = nullptr;
    QLineEdit *syncCodeEdit = nullptr;
    QPushButton *syncCodeButton = nullptr;
    QString lastSyncMessage;
    bool lastSyncSucceeded = false;
    void refreshSyncPage();
    void renderQrPayload(const QString &payload, const QString &doneMessage);

    // Outbox page
    QTableWidget *outboxTable = nullptr;
    QLabel *outboxSummary = nullptr;
    QPushButton *outboxRetry = nullptr;
    QPushButton *outboxMore = nullptr;
    QPushButton *outboxAll = nullptr;
    int outboxLimit = 20;  // rows shown; grows by 20 with "Load 20 more" until it covers the table
};
