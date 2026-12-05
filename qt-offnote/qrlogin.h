#pragma once
#include <QString>

// Phone sign-in QR (docs/ACCOUNT-SYNC-V2.md section 2). The QR carries only the
// server address and a single-use 10-minute pairing code, so its size never grows:
//   offnote://signin?server=<percent-encoded base URL>&code=<code>
// The phone redeems the code for its own device token, then pulls the account
// settings. No connections, tokens or keys ever ride in the QR.
namespace qrlogin {

// Trailing slashes are dropped from the server URL; both values are percent-encoded the
// way JavaScript's encodeURIComponent does (the web Settings page makes the same link).
QString buildSigninUri(const QString &serverUrl, const QString &pairingCode);

}  // namespace qrlogin
