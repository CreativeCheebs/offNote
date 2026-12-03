// The per-device sync token, sealed with DPAPI (CryptProtectData) so only
// this Windows user can read it back. The file holds the ciphertext only;
// the token itself never touches config.yaml, logs, or the QR code.
#pragma once
#include <QString>

// Empty when no device is paired.
QString loadSyncToken();
// False only when Windows refuses to seal or the file cannot be written.
bool saveSyncToken(const QString &token, QString *error);
void clearSyncToken();
