#include "secstore.h"

#include "config.h"

#include <QJsonDocument>
#include <QJsonObject>
#include <QDir>
#include <QFile>
#include <QSaveFile>
#include <windows.h>
#include <wincrypt.h>

namespace {

QString tokenPath() {
    QDir().mkpath(dataDir());
    return dataDir() + "/sync_token.dat";
}

}  // namespace

SyncCredential loadSyncCredential() {
    SyncCredential credential;
    QFile file(tokenPath());
    if (!file.open(QIODevice::ReadOnly)) return credential;
    const QByteArray blob = file.readAll();
    if (blob.isEmpty()) return credential;
    DATA_BLOB in{static_cast<DWORD>(blob.size()), reinterpret_cast<BYTE *>(const_cast<char *>(blob.constData()))};
    DATA_BLOB out{};
    if (!CryptUnprotectData(&in, nullptr, nullptr, nullptr, nullptr, 0, &out)) return credential;
    const QByteArray plain(reinterpret_cast<char *>(out.pbData), static_cast<int>(out.cbData));
    LocalFree(out.pbData);
    const QJsonDocument doc = QJsonDocument::fromJson(plain);
    if (doc.isObject()) {
        const QJsonObject value = doc.object();
        credential.token = value.value("token").toString();
        credential.serverUrl = value.value("server_url").toString();
        credential.username = value.value("username").toString();
    } else {
        // Legacy files held only the raw token. sync_owner in quicknote.db is
        // the authority used to bind these safely during migration.
        credential.token = QString::fromUtf8(plain).trimmed();
    }
    return credential;
}

QString loadSyncToken() {
    return loadSyncCredential().token;
}

bool saveSyncCredential(const SyncCredential &credential, QString *error) {
    if (credential.token.isEmpty() || credential.serverUrl.isEmpty() || credential.username.isEmpty()) {
        if (error) *error = QStringLiteral("Sync account details are incomplete.");
        return false;
    }
    QJsonObject value;
    value["token"] = credential.token;
    value["server_url"] = credential.serverUrl;
    value["username"] = credential.username;
    const QByteArray raw = QJsonDocument(value).toJson(QJsonDocument::Compact);
    DATA_BLOB in{static_cast<DWORD>(raw.size()), reinterpret_cast<BYTE *>(const_cast<char *>(raw.constData()))};
    DATA_BLOB out{};
    // Sealed to this Windows user on this machine; roaming or copying the
    // file elsewhere does not decrypt it.
    if (!CryptProtectData(&in, L"Offnote sync token", nullptr, nullptr, nullptr, CRYPTPROTECT_UI_FORBIDDEN, &out)) {
        if (error) *error = QStringLiteral("Windows would not seal the sync token.");
        return false;
    }
    QSaveFile file(tokenPath());
    const bool ok = file.open(QIODevice::WriteOnly) &&
                    file.write(reinterpret_cast<char *>(out.pbData), static_cast<qsizetype>(out.cbData)) == static_cast<qint64>(out.cbData) &&
                    file.commit();
    LocalFree(out.pbData);
    if (!ok && error) *error = QStringLiteral("could not write the sync token file: ") + file.errorString();
    return ok;
}

void clearSyncToken() {
    QFile::remove(tokenPath());
}
