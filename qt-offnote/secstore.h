// The per-device sync token and its server/account binding, sealed with DPAPI
// (CryptProtectData) so only this Windows user can read them back. The file
// holds the ciphertext only; secrets never touch config.yaml or diagnostics.
#pragma once
#include <QString>

struct SyncCredential {
    QString token;
    QString serverUrl;
    QString username;
};

// Empty when no device is paired.
QString loadSyncToken();
SyncCredential loadSyncCredential();
// False only when Windows refuses to seal or the file cannot be written.
bool saveSyncCredential(const SyncCredential &credential, QString *error);
void clearSyncToken();
