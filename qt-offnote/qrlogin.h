#pragma once
#include <QByteArray>
#include <QString>

#include "config.h"

// QR phone login: the desktop Settings window shows a QR code encoding the
// whole config (connections, routing, shortcuts) so the Android app can scan
// it in Settings instead of pasting YAML by hand. The payload is
// "OFFNOTE1:" followed by base64(config.yaml); the phone strips the prefix,
// decodes, and parses it with its normal YAML config reader, so the format
// stays compatible by construction.
namespace qrlogin {

extern const char kPrefix[];  // "OFFNOTE1:"
extern const char kPrefix2[];  // "OFFNOTE2:" + base64({"url","code","yaml"})
extern const int kMaxPayloadChars;  // largest payload text that still scans reliably (fits QR version 40-M)

// The config as the phone receives it: absolute desktop folder paths of markdown, obsidian
// and logseq connections are left out (the phone falls back to its own "notes" folder).
// Keys this client does not know, such as Android's transcription: block, are included -
// except the transcription api_key, which is stripped so a photographed QR cannot spend it.
AppConfig phoneConfig(const AppConfig &config);
// Drops just the api_key line from a raw transcription block, keeping the endpoint/model.
QByteArray stripTranscriptionKey(const QByteArray &extra);
QString buildPayload(const AppConfig &config);
QString buildPayloadV2(const QString &serverUrl, const QString &pairingCode, const AppConfig &config);

// Splits a scanned payload back into its YAML bytes. Returns false (with a
// short ASCII reason) when the prefix is missing or the base64 is bad.
bool splitPayload(const QString &text, QByteArray *yamlOut, QString *error);

}  // namespace qrlogin
