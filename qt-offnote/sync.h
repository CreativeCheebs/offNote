#pragma once
#include <QByteArray>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QJsonValue>
#include <QList>
#include <QString>
#include <QStringList>
#include <functional>
#include <memory>
#include "config.h"
#include "secstore.h"

#include "store.h"

// Sync with the web hub: push finished text notes, pull everything newer.
// Bodies are immutable and keyed by client UUID, so retries dedupe instead
// of duplicating. Pulled rows land processed with no targets (delivered to
// the hub counts as delivered), except notes made after this PC was linked
// that local routing sends to a Markdown / Obsidian / Logseq connection:
// those are queued for normal delivery (see pulledNoteTargets).
struct SyncPushResult {
    bool ok = false;
    QString error;
    int inserted = 0;
    int duplicates = 0;
};

struct SyncPullResult {
    bool ok = false;
    QString error;
    QList<NoteRow> notes;  // processed = true, targets empty, synced = true (routing happens on insert)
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
bool bindSyncAccount(const QString &serverUrl, const QString &token, const QString &expectedUsername, QString *error);
bool revokeSyncDevice(const QString &serverUrl, const QString &token, QString *error);
bool resolveSyncCredential(const QString &serverUrl, SyncCredential *credential, QString *error);
bool sameSyncServerBase(const QString &left, const QString &right);
// Short-lived pairing code for QR enrollment (needs a signed-in device token).
bool requestPairingCode(const QString &serverUrl, QString *codeOut, QString *error);

// ---- Account settings (docs/ACCOUNT-SYNC-V2.md section 1)

// The plain message shown when a save lost to a newer change from another device.
extern const char kSettingsConflictMessage[];

struct AccountConfigReply {
    enum Kind { Error, Unchanged, Current, Saved, Conflict, Unsupported };
    Kind kind = Error;
    qint64 revision = 0;
    QByteArray yaml;
    QString error;
};
// GET /api/account/config: 200 Current, 204 Unchanged, 404/405 Unsupported (older server).
AccountConfigReply interpretAccountConfigGet(int status, const QByteArray &body);
// PUT /api/account/config: 200 Saved, 409 Conflict (with the server's yaml), 404/405 Unsupported.
AccountConfigReply interpretAccountConfigPut(int status, const QByteArray &body);
QByteArray buildAccountConfigPut(qint64 baseRevision, const QByteArray &yaml);

// sync_state keys. kConfigRevision: last account settings revision this PC
// holds (empty: not set up with the account yet). kConfigPushBase: revision
// a Settings save was based on, still to be sent. kLinkedAt: when this PC was
// linked to the account (UTC ISO); pulled notes from before it are not filed.
extern const char kConfigRevision[];
extern const char kConfigPushBase[];
extern const char kLinkedAt[];
// JSON array of folderKey()s this PC's user approved for filing notes from other
// devices: the folder connections present when Settings is saved here, plus those
// that existed before the first adoption. Adopted folders wait for a save.
extern const char kApprovedFolders[];
// The server asked this PC to slow down (HTTP 429): the pass stops quietly.
extern const char kServerBusy[];

// A folder connection's path as a comparable key (absolute, cleaned, lower case).
// Empty when the path is empty or has a ".." segment: such a folder is never approved.
QString folderKey(const QString &path);
QStringList approvedFolders(Store &store);
// Adds the folder connections of `config` to the approved list.
bool approveFolders(Store &store, const AppConfig &config);

// Replaces the shared sections of config.yaml with `serverYaml` (backing up
// the previous file as config.yaml.bak-qt). Writes nothing when the shared
// sections are already equal; `changed` says whether it wrote.
bool adoptAccountSettings(const QByteArray &serverYaml, bool *changed, QString *error);

// One HTTP exchange against the account server: `path` is relative to the
// server base (e.g. "/api/account/config?known=3"). Tests pass a fake.
using SyncHttp = std::function<bool(const QString &method, const QString &path, const QByteArray &body, int *status,
                                    QByteArray *response, QString *error)>;
struct SettingsSyncOutcome {
    bool ok = false;
    bool adopted = false;   // config.yaml now holds newer shared settings from the account
    bool conflict = false;  // a local save lost to a newer change from another device
    QString error;
};
// First pass after sign-in: GET; revision 0 seeds the account with this PC's
// sections, otherwise adopts them. Afterwards: PUT a pending save (409 adopts),
// or GET ?known= and adopt on 200.
SettingsSyncOutcome syncAccountSettings(Store &store, const SyncHttp &http);

// ---- Pulled notes (sections 3 and 4)

// Where a pulled note is filed on this PC: local routing, but only for notes
// created at or after `linkedAt` and only to Markdown / Obsidian / Logseq
// connections whose folder is in `approved` (folderKey()s). AFFiNE is delivered
// by the capturing device alone, so it is dropped. Empty means "keep as delivered".
QStringList pulledNoteTargets(const AppConfig &config, const NoteRow &note, const QString &linkedAt,
                              const QStringList &approved);
// True when `conn` may receive notes from other devices on this PC.
bool mayFilePulled(const Connection &conn, const QStringList &approved);
// "Audio downloaded" / "Audio on server" / "Audio not uploaded yet" for voice
// notes, empty for other notes.
QString audioStatus(const NoteRow &note);
// Full path of a downloaded attachment, empty when the sha256 is not valid.
QString attachmentPath(const NoteRow &note);
// GET /api/attachments/{sha256} into attachmentPath(), verifying the SHA-256.
// Already present: true without a request.
bool downloadAttachment(const QString &serverUrl, const QString &token, const NoteRow &note, QString *error);

struct SyncResult {
    bool skipped = false;  // another pass was already running
    bool ok = false;
    QString error;
    int pushed = 0;
    int pulled = 0;
    bool settingsAdopted = false;   // config.yaml was updated from the account
    bool settingsConflict = false;  // ... because a local save lost (show kSettingsConflictMessage)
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
