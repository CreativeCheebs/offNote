#pragma once
#include <QByteArray>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QJsonValue>
#include <QList>
#include <QString>
#include "secstore.h"

#include "store.h"

// Sync with the web hub: push finished text notes, pull everything newer.
// Bodies are immutable and keyed by client UUID, so retries dedupe instead
// of duplicating. Pulled rows land processed with no targets: delivered to
// the hub counts as delivered, so delivery never re-posts them.
struct SyncPushResult {
    bool ok = false;
    QString error;
    int inserted = 0;
    int duplicates = 0;
};

struct SyncPullResult {
    bool ok = false;
    QString error;
    QList<NoteRow> notes;  // processed = true, targets empty, synced = true
    QString watermark;     // server insertion cursor; store it
};

// JSON bodies, built once and unit-tested (see tests/core_tests.cpp).
QByteArray buildPushBody(const QList<NoteRow> &rows);
QList<NoteRow> parsePullNotes(const QByteArray &body, QString *watermarkOut);
// Server answers {inserted, duplicates}; all-or-duplicates counts as done.
bool pushConfirmed(const QByteArray &body, QString *error);

SyncPushResult pushNotes(const QString &serverUrl, const QString &token, const QList<NoteRow> &rows);
SyncPullResult pullNotes(const QString &serverUrl, const QString &token, const QString &since, int limit);

// Sign in with a password (kept only in this call) and mint a per-device
// token. The caller seals it with its server/account binding in the OS store.
bool loginAndMintToken(const QString &serverUrl, const QString &username, const QString &password,
                       const QString &label, QString *tokenOut, QString *error);
bool redeemPairingCode(const QString &serverUrl, const QString &code, const QString &label,
                       QString *tokenOut, QString *usernameOut, QString *error);
bool bindSyncAccount(const QString &serverUrl, const QString &token, const QString &expectedUsername, QString *error);
bool revokeSyncDevice(const QString &serverUrl, const QString &token, QString *error);
bool resolveSyncCredential(const QString &serverUrl, SyncCredential *credential, QString *error);
bool sameSyncServerBase(const QString &left, const QString &right);
// Short-lived pairing code for QR enrollment (needs a signed-in device token).
bool requestPairingCode(const QString &serverUrl, QString *codeOut, QString *error);

struct SyncResult {
    bool skipped = false;  // another pass was already running
    bool ok = false;
    QString error;
    int pushed = 0;
    int pulled = 0;
};

// Runs one push-then-pull pass on a worker thread, mirroring Delivery.
// kick() and onFinished are used on the UI thread.
class Sync {
public:
    std::function<void(const SyncResult &)> onFinished;
    void kick();
    static void waitForIdle(int msecs);

private:
    bool running = false;
    bool again = false;
    std::shared_ptr<bool> alive = std::make_shared<bool>(true);
};
