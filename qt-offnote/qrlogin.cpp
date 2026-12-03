#include "qrlogin.h"

#include "config.h"

#include <QByteArray>
#include <QDir>
#include <QJsonDocument>
#include <QJsonObject>

namespace qrlogin {

const char kPrefix[] = "OFFNOTE1:";
const char kPrefix2[] = "OFFNOTE2:";
const int kMaxPayloadChars = 2000;

AppConfig phoneConfig(const AppConfig &config) {
    AppConfig phone = config;
    for (Connection &c : phone.connections) {
        // Android writes file-based notes under its own app folder (File(filesDir, path),
        // "notes" when there is none), so an absolute desktop folder means nothing there and
        // would only reveal where the files live on this PC. Relative paths are kept.
        const bool fileBased = c.type == "markdown" || c.type == "obsidian" || c.type == "logseq";
        const bool absolute = QDir::isAbsolutePath(c.path) || c.path.startsWith('/') || c.path.startsWith('\\') ||
                              (c.path.size() >= 2 && c.path.at(1) == ':');
        if (fileBased && absolute) c.path.clear();
    }
    // A photographed QR is exfiltrated forever: the billable transcription
    // key is never inside one. Re-enter it on the phone (open question 6).
    phone.extra = stripTranscriptionKey(phone.extra);
    return phone;
}

QByteArray stripTranscriptionKey(const QByteArray &extra) {
    // The transcription block lives inside the unknown-keys blob; drop just
    // the api_key line so the endpoint and model still carry over.
    QList<QByteArray> kept;
    for (const QByteArray &line : extra.split('\n')) {
        const QByteArray trimmed = line.trimmed();
        if (trimmed.startsWith("api_key:") || trimmed.startsWith("api_key :") ||
            (trimmed.startsWith("\"api_key\"") || trimmed.startsWith("'api_key'")))
            continue;
        kept.append(line);
    }
    return kept.join('\n');
}

QString buildPayload(const AppConfig &config) {
    const QByteArray yaml = serializeConfig(phoneConfig(config));
    return QString::fromLatin1(kPrefix) + QString::fromLatin1(yaml.toBase64());
}

QString buildPayloadV2(const QString &serverUrl, const QString &pairingCode, const AppConfig &config) {
    // {"url","code","yaml"} as compact JSON, then base64. The code is
    // single-use with a 10-minute life; the phone redeems it for its own
    // device token and never sees a long-lived credential in the QR.
    QJsonObject root;
    root["url"] = serverUrl;
    root["code"] = pairingCode;
    root["yaml"] = QString::fromUtf8(serializeConfig(phoneConfig(config)));
    const QByteArray json = QJsonDocument(root).toJson(QJsonDocument::Compact);
    return QString::fromLatin1(kPrefix2) + QString::fromLatin1(json.toBase64());
}

bool splitPayload(const QString &text, QByteArray *yamlOut, QString *error) {
    const QString prefix = QString::fromLatin1(kPrefix);
    if (!text.startsWith(prefix)) {
        if (error) *error = QStringLiteral("This QR code was not made by Offnote (missing prefix).");
        return false;
    }
    const QByteArray raw = text.mid(prefix.size()).toLatin1();
    const QByteArray decoded = QByteArray::fromBase64(raw, QByteArray::AbortOnBase64DecodingErrors);
    if (decoded.isEmpty() && !raw.isEmpty()) {
        if (error) *error = QStringLiteral("This QR code is damaged (bad encoding).");
        return false;
    }
    if (yamlOut) *yamlOut = decoded;
    return true;
}

}  // namespace qrlogin
