#pragma once
#include "theme.h"
#include "config.h"

#include <QDateTime>
#include <QSet>
#include <QStringList>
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

// The Settings window: connections, tag routing, shortcuts, general options, sync, phone sign-in,
// the outbox and About.
// Account edits go into a working copy until Save. Appearance is local and immediate.
class SettingsWindow : public QWidget {
public:
    enum Page { Connections, Routing, Shortcuts, AppearancePage, General, Sync, PhoneLogin, Outbox, About };  // also the nav row

    // `applied` runs after config.yaml is saved and returns a warning (empty if all is well),
    // e.g. when the new global hotkey could not be registered. `retryNow` kicks delivery.
    SettingsWindow(const AppConfig &initial, std::function<QString()> applied, std::function<void()> retryNow,
                   std::function<void()> syncNow, const Appearance &appearance,
                   std::function<void(const Appearance &)> onAppearanceChanged);
    void showPage(Page page);
    void refreshOutbox();
    void showSyncMessage(const QString &message, bool success);
    // After each sync pass: `adopted` means config.yaml now holds newer shared settings
    // from the account (`conflict`: because a save here lost to another device).
    void accountSettingsSynced(bool adopted, bool conflict);

protected:
    void closeEvent(QCloseEvent *event) override;
    void keyPressEvent(QKeyEvent *event) override;

private:
    QWidget *buildConnectionsPage();
    QWidget *buildRoutingPage();
    QWidget *buildShortcutsPage();
    QWidget *buildAppearancePage();
    QWidget *buildGeneralPage();
    QWidget *buildSyncPage();
    QWidget *buildPhoneLoginPage();
    QWidget *buildOutboxPage();
    QWidget *buildAboutPage();
    void showQrCode();
    void hideQrCode(const QString &why = QString());
    void tickQrCountdown();
    void refreshPhonePage();

    void markDirty();
    void save();
    void selectConnection(int row);
    void loadConnectionForm();
    void refreshConnectionState();
    void rebuildRouting();
    void refreshRoutePreview();
    void runConnectionTest();

    AppConfig draft;
    // Account settings revision the draft started from, and its shared sections as
    // last saved; a save that changes them is sent to the account with that base.
    QString draftRevision;
    QByteArray loadedShared;
    bool staleDraft = false;
    // Folder destinations approved for notes from other devices (sync_state), and the
    // folder keys of the last saved or adopted config, for the "new folder" notice.
    QStringList approvedFolderKeys;
    QSet<QString> savedFolders;
    void rememberSavedFolders();  // the account's settings were adopted while this draft had unsaved edits
    std::function<QString()> applied;
    std::function<void()> retryNow;
    std::function<void()> syncNow;
    Appearance appearance;
    ThemeColors colors;
    std::function<void(const Appearance &)> onAppearanceChanged;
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
    QLabel *folderNotice = nullptr;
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

    // Phone page: a sign-in QR (server address + one-time code) while signed in
    QWidget *qrSignedIn = nullptr;
    QWidget *qrSignedOut = nullptr;
    QLabel *qrImage = nullptr;
    QLabel *qrStatus = nullptr;
    QPushButton *qrShow = nullptr;
    QTimer *qrHideTimer = nullptr;  // 1 s countdown tick
    QDateTime qrExpires;
    bool qrBusy = false;

    // Sync page (server URL is a saved setting; the token lives sealed in
    // the OS credential store and never touches config.yaml or the QR code)
    QLineEdit *syncUrlEdit = nullptr;
    QLineEdit *syncUserEdit = nullptr;
    QLineEdit *syncPassEdit = nullptr;
    QLabel *syncStatus = nullptr;
    QWidget *syncSignedOut = nullptr;
    QWidget *syncSignedIn = nullptr;
    QLabel *syncAccountLabel = nullptr;
    QPushButton *syncButton = nullptr;
    QPushButton *syncRegisterButton = nullptr;
    QPushButton *syncSignOutButton = nullptr;
    QCheckBox *downloadAudioCheck = nullptr;
    QString lastSyncMessage;
    bool lastSyncSucceeded = false;
    void refreshSyncPage();
    void renderQrPayload(const QString &payload);

    // Outbox page
    QTableWidget *outboxTable = nullptr;
    QLabel *outboxSummary = nullptr;
    QPushButton *outboxRetry = nullptr;
    QPushButton *outboxMore = nullptr;
    QPushButton *outboxAll = nullptr;
    int outboxLimit = 20;  // rows shown; grows by 20 with "Load 20 more" until it covers the table
};
