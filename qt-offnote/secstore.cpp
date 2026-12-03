#include "secstore.h"

#include "config.h"

#include <QDir>
#include <QFile>
#include <windows.h>
#include <wincrypt.h>

namespace {

QString tokenPath() {
    QDir().mkpath(dataDir());
    return dataDir() + "/sync_token.dat";
}

}  // namespace

QString loadSyncToken() {
    QFile file(tokenPath());
    if (!file.open(QIODevice::ReadOnly)) return QString();
    const QByteArray blob = file.readAll();
    if (blob.isEmpty()) return QString();
    DATA_BLOB in{static_cast<DWORD>(blob.size()), reinterpret_cast<BYTE *>(const_cast<char *>(blob.constData()))};
    DATA_BLOB out{};
    if (!CryptUnprotectData(&in, nullptr, nullptr, nullptr, nullptr, 0, &out)) return QString();
    const QString token = QString::fromUtf8(reinterpret_cast<char *>(out.pbData), static_cast<int>(out.cbData)).trimmed();
    LocalFree(out.pbData);
    return token;
}

bool saveSyncToken(const QString &token, QString *error) {
    const QByteArray raw = token.toUtf8();
    DATA_BLOB in{static_cast<DWORD>(raw.size()), reinterpret_cast<BYTE *>(const_cast<char *>(raw.constData()))};
    DATA_BLOB out{};
    // Sealed to this Windows user on this machine; roaming or copying the
    // file elsewhere does not decrypt it.
    if (!CryptProtectData(&in, L"Offnote sync token", nullptr, nullptr, nullptr, CRYPTPROTECT_UI_FORBIDDEN, &out)) {
        if (error) *error = QStringLiteral("Windows would not seal the sync token.");
        return false;
    }
    QFile file(tokenPath());
    const bool ok = file.open(QIODevice::WriteOnly | QIODevice::Truncate) &&
                    file.write(reinterpret_cast<char *>(out.pbData), static_cast<qsizetype>(out.cbData)) == static_cast<qint64>(out.cbData);
    LocalFree(out.pbData);
    if (!ok && error) *error = QStringLiteral("could not write the sync token file: ") + file.errorString();
    return ok;
}

void clearSyncToken() {
    QFile::remove(tokenPath());
}
