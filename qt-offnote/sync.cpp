#include "sync.h"

#include "config.h"
#include "router.h"
#include "secstore.h"
#include "store.h"

#include <QCoreApplication>
#include <QCryptographicHash>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QMetaObject>
#include <QSaveFile>
#include <QThreadPool>
#include <QUrl>
#include <functional>
#include <memory>
#include <windows.h>
#include <winhttp.h>

// Sync HTTP against the web hub: the same WinHTTP shape as delivery.cpp's
// postJson, plus GET with a Bearer token. No QtNetwork, off the UI thread.

namespace {

QString baseOf(const QString &serverUrl);

QString winHttpMessage(DWORD code) {
    switch (code) {
    case ERROR_WINHTTP_TIMEOUT: return "timed out";
    case ERROR_WINHTTP_NAME_NOT_RESOLVED: return "host name not found";
    case ERROR_WINHTTP_CANNOT_CONNECT: return "connection refused";
    case ERROR_WINHTTP_CONNECTION_ERROR: return "connection lost";
    case ERROR_WINHTTP_SECURE_FAILURE: return "TLS/certificate problem";
    case ERROR_WINHTTP_INVALID_URL: return "invalid URL";
    default: return QStringLiteral("error %1").arg(code);
    }
}

bool disableRedirects(HINTERNET session, QString *error) {
    DWORD policy = WINHTTP_OPTION_REDIRECT_POLICY_NEVER;
    if (WinHttpSetOption(session, WINHTTP_OPTION_REDIRECT_POLICY, &policy, sizeof(policy))) return true;
    if (error) *error = QStringLiteral("sync failed: could not disable redirects (error %1)").arg(GetLastError());
    return false;
}

bool validServerUrl(const QString &value, QString *error, bool allowQuery = false) {
    const QUrl url(value.trimmed());
    if (!url.isValid() || (url.scheme() != "http" && url.scheme() != "https") || url.host().isEmpty() ||
        !url.userInfo().isEmpty() || (!allowQuery && !url.query().isEmpty()) || !url.fragment().isEmpty()) {
        if (error) *error = QStringLiteral("Enter a valid web server URL using http:// or https://.");
        return false;
    }
    return true;
}

QString syncOwnerValue(const QString &serverUrl, const QString &username) {
    QJsonObject identity;
    identity["server"] = baseOf(serverUrl);
    identity["username"] = username;
    return QString::fromUtf8(QJsonDocument(identity).toJson(QJsonDocument::Compact));
}

struct Handle {
    HINTERNET h = nullptr;
    explicit Handle(HINTERNET h = nullptr) : h(h) {}
    ~Handle() { if (h) WinHttpCloseHandle(h); }
    Handle(const Handle &) = delete;
    Handle &operator=(const Handle &) = delete;
};

// method is "GET", "POST", "PUT" or "DELETE". Bodies are read up to 1 MB. With a
// `sink`, a 200 body goes there instead (up to `maxBytes`; more fails the call).
bool httpRequest(const QString &method, const QString &url, const QString &token, const QByteArray &body,
                 int *status, QByteArray *responseBody, QString *error,
                 const std::function<bool(const char *, qint64)> &sink = {}, qint64 maxBytes = 0) {
    for (const QChar ch : token) {
        if (ch.unicode() < 0x21 || ch.unicode() > 0x7E) {
            if (error) *error = "sync failed: the token has characters that are not allowed in a header";
            return false;
        }
    }
    if (!validServerUrl(url, error, true)) return false;
    const std::wstring wurl = url.toStdWString();
    URL_COMPONENTS parts{};
    parts.dwStructSize = sizeof(parts);
    parts.dwSchemeLength = parts.dwHostNameLength = parts.dwUrlPathLength = parts.dwExtraInfoLength = static_cast<DWORD>(-1);
    if (!WinHttpCrackUrl(wurl.c_str(), 0, 0, &parts) || !parts.lpszHostName) {
        if (error) *error = "sync failed: invalid server URL";
        return false;
    }
    const std::wstring host(parts.lpszHostName, parts.dwHostNameLength);
    const std::wstring target = std::wstring(parts.lpszUrlPath, parts.dwUrlPathLength) +
                                std::wstring(parts.lpszExtraInfo ? parts.lpszExtraInfo : L"", parts.dwExtraInfoLength);
    const bool secure = parts.nScheme == INTERNET_SCHEME_HTTPS;

    Handle session(WinHttpOpen(L"Offnote-Qt/1.0", WINHTTP_ACCESS_TYPE_DEFAULT_PROXY, WINHTTP_NO_PROXY_NAME,
                               WINHTTP_NO_PROXY_BYPASS, 0));
    if (!session.h) { if (error) *error = QStringLiteral("sync failed: ") + winHttpMessage(GetLastError()); return false; }
    WinHttpSetTimeouts(session.h, 10000, 10000, 30000, 30000);
    if (!disableRedirects(session.h, error)) return false;
    Handle connect(WinHttpConnect(session.h, host.c_str(), parts.nPort, 0));
    if (!connect.h) { if (error) *error = QStringLiteral("sync failed: ") + winHttpMessage(GetLastError()); return false; }
    Handle request(WinHttpOpenRequest(connect.h, method.toStdWString().c_str(), target.c_str(), nullptr,
                                      WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES, secure ? WINHTTP_FLAG_SECURE : 0));
    if (!request.h) { if (error) *error = QStringLiteral("sync failed: ") + winHttpMessage(GetLastError()); return false; }

    std::wstring headers = L"Content-Type: application/json\r\n";
    if (!token.isEmpty()) headers += L"Authorization: Bearer " + token.toStdWString() + L"\r\n";
    const char *data = body.isEmpty() ? nullptr : body.constData();
    const DWORD len = static_cast<DWORD>(body.size());
    if (!WinHttpSendRequest(request.h, headers.c_str(), static_cast<DWORD>(-1), const_cast<char *>(data), len, len, 0) ||
        !WinHttpReceiveResponse(request.h, nullptr)) {
        if (error) *error = QStringLiteral("sync failed: ") + winHttpMessage(GetLastError());
        return false;
    }
    DWORD code = 0, size = sizeof(code);
    WinHttpQueryHeaders(request.h, WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER, WINHTTP_HEADER_NAME_BY_INDEX, &code,
                        &size, WINHTTP_NO_HEADER_INDEX);
    if (status) *status = static_cast<int>(code);
    QByteArray out;
    DWORD available = 0;
    if (sink && code == 200) {
        qint64 total = 0;
        while (true) {
            if (!WinHttpQueryDataAvailable(request.h, &available)) {
                if (error) *error = QStringLiteral("download failed: ") + winHttpMessage(GetLastError());
                return false;
            }
            if (available == 0) break;
            QByteArray chunk(static_cast<qsizetype>(available), Qt::Uninitialized);
            DWORD read = 0;
            if (!WinHttpReadData(request.h, chunk.data(), available, &read)) {
                if (error) *error = QStringLiteral("download failed: ") + winHttpMessage(GetLastError());
                return false;
            }
            if (read == 0) break;
            total += read;
            if (total > maxBytes) {
                if (error) *error = QStringLiteral("download failed: the file is larger than expected");
                return false;
            }
            if (!sink(chunk.constData(), read)) {
                if (error) *error = QStringLiteral("download failed: could not write the file");
                return false;
            }
        }
        return true;
    }
    while (out.size() < 1 * 1024 * 1024 && WinHttpQueryDataAvailable(request.h, &available) && available > 0) {
        QByteArray chunk(static_cast<qsizetype>(available), Qt::Uninitialized);
        DWORD read = 0;
        if (!WinHttpReadData(request.h, chunk.data(), available, &read) || read == 0) break;
        out.append(chunk.constData(), read);
    }
    if (responseBody) *responseBody = out;
    return true;
}

QString baseOf(const QString &serverUrl) {
    QString base = serverUrl.trimmed();
    while (base.endsWith('/')) base.chop(1);
    return base;
}

}  // namespace

QByteArray buildPushBody(const QList<NoteRow> &rows) {
    QJsonArray notes;
    for (const NoteRow &r : rows) {
        QJsonArray tags;
        for (const QString &t : r.tags.split(',', Qt::SkipEmptyParts)) tags.append(t.trimmed());
        QJsonObject note;
        note["uuid"] = r.uuid;
        note["body"] = r.data;
        note["created_at"] = r.createdAt;
        note["location"] = QString();
        note["tags"] = tags;
        notes.append(note);
    }
    QJsonObject root;
    root["notes"] = notes;
    return QJsonDocument(root).toJson(QJsonDocument::Compact);
}

bool pushConfirmed(const QByteArray &body, QString *error) {
    const QJsonDocument doc = QJsonDocument::fromJson(body);
    if (!doc.isObject()) {
        if (error) *error = QStringLiteral("sync failed: the server answered with unreadable JSON");
        return false;
    }
    // inserted + duplicates must cover the batch; anything else is a
    // partial write and must be retried, never marked.
    const QJsonObject root = doc.object();
    const int inserted = root.value("inserted").toInt(-1);
    const int dups = root.value("duplicates").toInt(-1);
    if (inserted < 0 || dups < 0) {
        if (error) *error = QStringLiteral("sync failed: the server answer was missing its counts");
        return false;
    }
    return true;
}

QList<NoteRow> parsePullNotes(const QByteArray &body, QString *watermarkOut) {
    QList<NoteRow> out;
    const QJsonDocument doc = QJsonDocument::fromJson(body);
    if (!doc.isObject()) return out;
    const QJsonArray notes = doc.object().value("notes").toArray();
    for (const QJsonValue &v : notes) {
        if (!v.isObject()) continue;
        const QJsonObject o = v.toObject();
        const QString uuid = o.value("uuid").toString();
        const QString text = o.value("body").toString();
        QString kind = o.value("kind").toString().trimmed().toLower();
        if (kind != "voice" && kind != "ink") kind = QStringLiteral("text");
        const QJsonObject attachment = o.value("attachment").toObject();
        // The sha256 names a file on this PC and a URL path, so only plain hex is accepted.
        const QString sha = attachment.value("sha256").toString().trimmed().toLower();
        const bool hasFile = !attachmentFileName(sha, QString()).isEmpty();
        // A voice or drawing note's text may be empty (transcription off or failed, or
        // the recording kept on the phone); skipping it would stall the pull cursor.
        if (uuid.isEmpty() || (text.isEmpty() && kind == "text")) continue;
        NoteRow r;
        r.uuid = uuid;
        r.data = text;
        r.kind = kind;
        if (hasFile) {
            r.attachmentSha256 = sha;
            r.attachmentMime = attachment.value("mime").toString().trimmed();
            r.attachmentSize = static_cast<qint64>(attachment.value("size").toDouble(0));
            r.attachmentAvailable = o.value("attachment_available").toBool(false);
        }
        r.createdAt = o.value("created_at").toString();
        r.tags = [&o]() {
            QStringList tags;
            for (const QJsonValue &t : o.value("tags").toArray()) {
                const QString tag = t.toString().trimmed();
                if (!tag.isEmpty()) tags.append(tag);
            }
            return tags.join(',');
        }();
        r.targets.clear();
        r.processed = true;
        r.synced = true;
        r.source = QStringLiteral("sync");
        out.append(r);
        const QString updated = o.value("updated_at").toString();
        if (watermarkOut && !updated.isEmpty() &&
            (watermarkOut->isEmpty() || *watermarkOut < updated))
            *watermarkOut = updated;
    }
    return out;
}

SyncPushResult pushNotes(const QString &serverUrl, const QString &token, const QList<NoteRow> &rows) {
    SyncPushResult result;
    if (serverUrl.isEmpty() || token.isEmpty()) {
        result.error = QStringLiteral("sync is not signed in");
        return result;
    }
    if (rows.isEmpty()) {
        result.ok = true;
        return result;
    }
    int status = 0;
    QByteArray response;
    QString error;
    if (!httpRequest("POST", baseOf(serverUrl) + "/api/sync/push", token, buildPushBody(rows), &status, &response, &error)) {
        result.error = error;
        return result;
    }
    if (status == 401) {
        result.error = QStringLiteral("sync sign-in expired - sign in again in Settings");
        return result;
    }
    if (status == 429) {
        result.error = QString::fromLatin1(kServerBusy);
        return result;
    }
    if (status < 200 || status > 299) {
        result.error = QStringLiteral("sync failed (HTTP %1)").arg(status);
        return result;
    }
    QString problem;
    if (!pushConfirmed(response, &problem)) {
        result.error = problem;
        return result;
    }
    result.ok = true;
    result.inserted = 0;
    result.duplicates = 0;
    const QJsonDocument doc = QJsonDocument::fromJson(response);
    result.inserted = doc.object().value("inserted").toInt(0);
    result.duplicates = doc.object().value("duplicates").toInt(0);
    if (result.inserted + result.duplicates != rows.size()) {
        result.ok = false;
        result.error = QStringLiteral("sync failed: incomplete acknowledgement");
    }
    return result;
}

// One authenticated POST that also captures the Set-Cookie reply header
// (the login handshake): used once per sign-in, never in a loop.
static bool postWithCookie(const QString &serverUrl, const QString &path, const QByteArray &body,
                           const QString &cookie, QString *setCookieOut, QString *bodyOut, int *statusOut,
                           QString *error) {
    // A bearer call would drop the cookie, so this one WinHTTP pass stands alone.
    if (!validServerUrl(serverUrl, error)) return false;
    const std::wstring wurl = (baseOf(serverUrl) + path).toStdWString();
    URL_COMPONENTS parts{};
    parts.dwStructSize = sizeof(parts);
    parts.dwSchemeLength = parts.dwHostNameLength = parts.dwUrlPathLength = parts.dwExtraInfoLength = static_cast<DWORD>(-1);
    if (!WinHttpCrackUrl(wurl.c_str(), 0, 0, &parts) || !parts.lpszHostName) {
        if (error) *error = QStringLiteral("sync failed: invalid server URL");
        return false;
    }
    const std::wstring host(parts.lpszHostName, parts.dwHostNameLength);
    const std::wstring target = std::wstring(parts.lpszUrlPath, parts.dwUrlPathLength) +
                                std::wstring(parts.lpszExtraInfo ? parts.lpszExtraInfo : L"", parts.dwExtraInfoLength);
    const bool secure = parts.nScheme == INTERNET_SCHEME_HTTPS;
    Handle session(WinHttpOpen(L"Offnote-Qt/1.0", WINHTTP_ACCESS_TYPE_DEFAULT_PROXY, WINHTTP_NO_PROXY_NAME,
                               WINHTTP_NO_PROXY_BYPASS, 0));
    if (!session.h) { if (error) *error = QStringLiteral("sync failed: ") + winHttpMessage(GetLastError()); return false; }
    WinHttpSetTimeouts(session.h, 10000, 10000, 30000, 30000);
    if (!disableRedirects(session.h, error)) return false;
    Handle connect(WinHttpConnect(session.h, host.c_str(), parts.nPort, 0));
    if (!connect.h) { if (error) *error = QStringLiteral("sync failed: ") + winHttpMessage(GetLastError()); return false; }
    Handle request(WinHttpOpenRequest(connect.h, L"POST", target.c_str(), nullptr, WINHTTP_NO_REFERER,
                                      WINHTTP_DEFAULT_ACCEPT_TYPES, secure ? WINHTTP_FLAG_SECURE : 0));
    if (!request.h) { if (error) *error = QStringLiteral("sync failed: ") + winHttpMessage(GetLastError()); return false; }
    std::wstring headers = L"Content-Type: application/json\r\n";
    if (!cookie.isEmpty()) headers += L"Cookie: " + cookie.toStdWString() + L"\r\n";
    if (!WinHttpSendRequest(request.h, headers.c_str(), static_cast<DWORD>(-1),
                            const_cast<char *>(body.constData()), static_cast<DWORD>(body.size()),
                            static_cast<DWORD>(body.size()), 0) ||
        !WinHttpReceiveResponse(request.h, nullptr)) {
        if (error) *error = QStringLiteral("sync failed: ") + winHttpMessage(GetLastError());
        return false;
    }
    DWORD code = 0, size = sizeof(code);
    WinHttpQueryHeaders(request.h, WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER, WINHTTP_HEADER_NAME_BY_INDEX,
                        &code, &size, WINHTTP_NO_HEADER_INDEX);
    if (statusOut) *statusOut = static_cast<int>(code);
    if (setCookieOut) {
        DWORD len = 0;
        WinHttpQueryHeaders(request.h, WINHTTP_QUERY_SET_COOKIE, WINHTTP_HEADER_NAME_BY_INDEX, nullptr, &len,
                            WINHTTP_NO_HEADER_INDEX);
        if (GetLastError() == ERROR_INSUFFICIENT_BUFFER && len > 0) {
            std::wstring raw(len / sizeof(wchar_t), L'\0');
            if (WinHttpQueryHeaders(request.h, WINHTTP_QUERY_SET_COOKIE, WINHTTP_HEADER_NAME_BY_INDEX, raw.data(), &len,
                                    WINHTTP_NO_HEADER_INDEX))
                *setCookieOut = QString::fromStdWString(raw).split(';').first().trimmed();
        }
    }
    QByteArray out;
    DWORD available = 0;
    while (out.size() < 1 * 1024 * 1024 && WinHttpQueryDataAvailable(request.h, &available) && available > 0) {
        QByteArray chunk(static_cast<qsizetype>(available), Qt::Uninitialized);
        DWORD read = 0;
        if (!WinHttpReadData(request.h, chunk.data(), available, &read) || read == 0) break;
        out.append(chunk.constData(), read);
    }
    if (bodyOut) *bodyOut = QString::fromUtf8(out);
    return true;
}

bool loginAndMintToken(const QString &serverUrl, const QString &username, const QString &password,
                       const QString &label, QString *tokenOut, QString *error) {
    if (!validServerUrl(serverUrl, error)) return false;
    if (serverUrl.trimmed().isEmpty() || username.trimmed().isEmpty() || password.isEmpty()) {
        if (error) *error = QStringLiteral("Enter the server address, username and password.");
        return false;
    }
    QJsonObject login;
    login["username"] = username.trimmed();
    login["password"] = password;  // kept only in this call; never stored
    QString setCookie, reply;
    int status = 0;
    if (!postWithCookie(serverUrl, "/api/login", QJsonDocument(login).toJson(QJsonDocument::Compact), QString(),
                        &setCookie, &reply, &status, error))
        return false;
    if (status == 401 || setCookie.isEmpty()) {
        if (error) *error = QStringLiteral("That did not work. Check the address, name and password.");
        return false;
    }
    if (status < 200 || status > 299) {
        if (error) *error = QStringLiteral("Sign in failed (HTTP %1).").arg(status);
        return false;
    }
    QJsonObject mint;
    mint["label"] = label;
    if (!postWithCookie(serverUrl, "/api/devices", QJsonDocument(mint).toJson(QJsonDocument::Compact), setCookie,
                        nullptr, &reply, &status, error))
        return false;
    if (status < 200 || status > 299) {
        if (error) *error = QStringLiteral("Sign in worked, but no device token came back (HTTP %1).").arg(status);
        return false;
    }
    const QString token = QJsonDocument::fromJson(reply.toUtf8()).object().value("token").toString();
    if (token.isEmpty()) {
        if (error) *error = QStringLiteral("Sign in worked, but no device token came back.");
        return false;
    }
    if (tokenOut) *tokenOut = token;
    return true;
}

bool requestPairingCode(const QString &serverUrl, QString *codeOut, QString *error) {
    SyncCredential credential;
    if (!resolveSyncCredential(serverUrl, &credential, error)) return false;
    QByteArray body;
    int status = 0;
    if (!httpRequest("POST", baseOf(serverUrl) + "/api/pair", credential.token, QByteArray(), &status, &body, error))
        return false;
    if (status == 401) {
        if (error) *error = QStringLiteral("This PC is no longer signed in. Sign in again on the Sync page.");
        return false;
    }
    if (status == 429) {
        if (error) *error = QStringLiteral("Too many codes were requested. Wait a minute and try again.");
        return false;
    }
    const QString code = QJsonDocument::fromJson(body).object().value("code").toString();
    if (status < 200 || status > 299 || code.isEmpty()) {
        if (error) *error = QStringLiteral("The server did not return a sign-in code. Try again in a moment.");
        return false;
    }
    if (codeOut) *codeOut = code;
    return true;
}

bool bindSyncAccount(const QString &serverUrl, const QString &token, const QString &expectedUsername, QString *error) {
    if (!validServerUrl(serverUrl, error)) return false;
    QByteArray body;
    int status = 0;
    if (!httpRequest("GET", baseOf(serverUrl) + "/api/me", token, QByteArray(), &status, &body, error)) return false;
    const QString username = QJsonDocument::fromJson(body).object().value("username").toString();
    if (status != 200 || username.isEmpty() || username != expectedUsername) {
        if (error) *error = QStringLiteral("Could not verify the sync account.");
        return false;
    }
    Store store;
    if (!store.open(dbPath(), error)) return false;
    const QString owner = syncOwnerValue(serverUrl, username);
    const QString previous = store.syncOwner();
    if (!previous.isEmpty() && previous != owner) {
        // Same account at a new address (e.g. moving to HTTPS)? The new token
        // only works on the server that issued it, so if the old address
        // accepts it for the same username, both addresses are one server.
        const QJsonObject old = QJsonDocument::fromJson(previous.toUtf8()).object();
        const QString oldServer = old.value("server").toString();
        bool sameServer = false;
        if (old.value("username").toString() == username && !oldServer.isEmpty()) {
            QByteArray oldBody;
            int oldStatus = 0;
            QString ignored;
            if (httpRequest("GET", oldServer + "/api/me", token, QByteArray(), &oldStatus, &oldBody, &ignored) &&
                oldStatus == 200 &&
                QJsonDocument::fromJson(oldBody).object().value("username").toString() == username) {
                sameServer = true;
            }
        }
        if (!sameServer) {
            if (error) {
                *error = old.value("username").toString() == username
                    ? QStringLiteral("These notes are linked to the same account at %1, which can't be reached "
                                     "to confirm it is the same server. Connect to it once, then try again.").arg(oldServer)
                    : QStringLiteral("These notes are already linked to another sync account.");
            }
            return false;
        }
        if (!store.replaceSyncOwner(owner) || store.syncOwner() != owner) {
            if (error) *error = QStringLiteral("Could not save the new server address.");
            return false;
        }
    }
    if ((!store.syncOwner().isEmpty() && store.syncOwner() != owner) ||
        !store.setSyncOwner(owner) || store.syncOwner() != owner) {
        if (error) *error = QStringLiteral("These notes are already linked to another sync account.");
        return false;
    }
    // First link wins: notes made on other devices before this moment are not filed here.
    if (store.syncState(kLinkedAt).isEmpty())
        store.setSyncState(kLinkedAt, QDateTime::currentDateTimeUtc().toString(Qt::ISODateWithMs));
    // A fresh sign-in sets up the account settings again (section 1).
    store.setSyncState(kConfigRevision, QString());
    store.setSyncState(kConfigPushBase, QString());
    return true;
}

bool revokeSyncDevice(const QString &serverUrl, const QString &token, QString *error) {
    if (!validServerUrl(serverUrl, error)) return false;
    int status = 0;
    QByteArray response;
    if (!httpRequest("DELETE", baseOf(serverUrl) + "/api/device/self", token, QByteArray(), &status, &response, error))
        return false;
    if (status != 204 && status != 200) {
        if (error) *error = status == 401 ? QStringLiteral("The server no longer recognizes this device token.")
                                          : QStringLiteral("Could not revoke this device (HTTP %1).").arg(status);
        return false;
    }
    return true;
}

bool sameSyncServerBase(const QString &left, const QString &right) {
    const QUrl a(left.trimmed()), b(right.trimmed());
    if (!a.isValid() || !b.isValid() || a.host().isEmpty() || b.host().isEmpty() ||
        !a.query().isEmpty() || !b.query().isEmpty() || !a.fragment().isEmpty() || !b.fragment().isEmpty() ||
        !a.userInfo().isEmpty() || !b.userInfo().isEmpty()) return false;
    const QString schemeA = a.scheme().toLower(), schemeB = b.scheme().toLower();
    if ((schemeA != "http" && schemeA != "https") || schemeA != schemeB) return false;
    const int defaultPort = schemeA == "https" ? 443 : 80;
    QString pathA = a.adjusted(QUrl::NormalizePathSegments).path(QUrl::FullyEncoded);
    QString pathB = b.adjusted(QUrl::NormalizePathSegments).path(QUrl::FullyEncoded);
    while (pathA.size() > 1 && pathA.endsWith('/')) pathA.chop(1);
    while (pathB.size() > 1 && pathB.endsWith('/')) pathB.chop(1);
    if (pathA.isEmpty()) pathA = QStringLiteral("/");
    if (pathB.isEmpty()) pathB = QStringLiteral("/");
    return a.host().compare(b.host(), Qt::CaseInsensitive) == 0 &&
           a.port(defaultPort) == b.port(defaultPort) && pathA == pathB;
}

bool resolveSyncCredential(const QString &serverUrl, SyncCredential *credential, QString *error) {
    if (!validServerUrl(serverUrl, error)) return false;
    SyncCredential saved = loadSyncCredential();
    if (saved.token.isEmpty()) {
        if (error) *error = QStringLiteral("This PC is not connected to web sync.");
        return false;
    }
    Store store;
    if (!store.open(dbPath(), error)) return false;
    const QString ownerText = store.syncOwner();
    const QJsonDocument ownerDoc = QJsonDocument::fromJson(ownerText.toUtf8());
    const QJsonObject owner = ownerDoc.object();
    const QString ownerServer = owner.value("server").toString();
    const QString ownerUser = owner.value("username").toString();
    if (ownerText.isEmpty() || ownerServer.isEmpty() || ownerUser.isEmpty()) {
        if (error) *error = QStringLiteral("This token has no saved account binding. Connect again to protect your notes.");
        return false;
    }
    if (saved.serverUrl.isEmpty()) {
        // Older builds sealed only the token. Migrate it only when the existing
        // local owner record proves which origin it belongs to.
        if (!sameSyncServerBase(serverUrl, ownerServer)) {
            if (error) *error = QStringLiteral("The saved sync token belongs to another server. Reconnect before syncing.");
            return false;
        }
        saved.serverUrl = ownerServer;
        saved.username = ownerUser;
        QString saveError;
        if (!saveSyncCredential(saved, &saveError)) {
            if (error) *error = QStringLiteral("Could not safely update the saved sync credential: ") + saveError;
            return false;
        }
    }
    if (!sameSyncServerBase(serverUrl, saved.serverUrl) ||
        !sameSyncServerBase(ownerServer, saved.serverUrl) || ownerUser != saved.username) {
        if (error) *error = QStringLiteral("The saved sync token belongs to another server or account. Reconnect before syncing.");
        return false;
    }
    if (credential) *credential = saved;
    return true;
}

SyncPullResult pullNotes(const QString &serverUrl, const QString &token, const QString &since, int limit) {
    SyncPullResult result;
    if (serverUrl.isEmpty() || token.isEmpty()) {
        result.error = QStringLiteral("sync is not signed in");
        return result;
    }
    if (limit <= 0 || limit > 500) limit = 200;
    bool validCursor = false;
    const qlonglong cursor = since.startsWith("id:") ? since.mid(3).toLongLong(&validCursor) : 0;
    const qlonglong after = validCursor && cursor >= 0 ? cursor : 0;
    QString url = baseOf(serverUrl) + "/api/sync/pull?limit=" + QString::number(limit) + "&cursor=" + QString::number(after);
    int status = 0;
    QByteArray response;
    QString error;
    if (!httpRequest("GET", url, token, QByteArray(), &status, &response, &error)) {
        result.error = error;
        return result;
    }
    if (status == 401) {
        result.error = QStringLiteral("sync sign-in expired - sign in again in Settings");
        return result;
    }
    if (status == 429) {
        result.error = QString::fromLatin1(kServerBusy);
        return result;
    }
    if (status < 200 || status > 299) {
        result.error = QStringLiteral("sync failed (HTTP %1)").arg(status);
        return result;
    }
    const QJsonDocument doc = QJsonDocument::fromJson(response);
    const QJsonObject root = doc.object();
    bool validNext = false;
    const qlonglong next = root.value("next_cursor").toString().toLongLong(&validNext);
    result.notes = parsePullNotes(response, nullptr);
    if (!doc.isObject() || !root.value("notes").isArray() || !validNext || next < after ||
        result.notes.size() != root.value("notes").toArray().size() || (!result.notes.isEmpty() && next == after)) {
        result.error = QStringLiteral("sync failed: invalid pull response");
        return result;
    }
    result.watermark = QStringLiteral("id:") + QString::number(next);
    result.ok = true;
    return result;
}

const char kSettingsConflictMessage[] =
    "Settings were changed on another device, so this device now uses those. Check your changes and make them again "
    "if you still want them.";
const char kConfigRevision[] = "config_revision";
const char kConfigPushBase[] = "config_push_base";
const char kLinkedAt[] = "linked_at";
const char kApprovedFolders[] = "approved_folders";
const char kServerBusy[] = "The server is busy. Sync will try again shortly.";

QString folderKey(const QString &path) {
    const QString trimmed = path.trimmed();
    if (trimmed.isEmpty()) return QString();
    for (const QString &segment : QDir::fromNativeSeparators(trimmed).split('/'))
        if (segment.trimmed() == "..") return QString();
    return QDir::cleanPath(QDir::fromNativeSeparators(resolveDir(trimmed))).toLower();
}

QStringList approvedFolders(Store &store) {
    QStringList out;
    for (const QJsonValue &v : QJsonDocument::fromJson(store.syncState(kApprovedFolders).toUtf8()).array())
        if (!v.toString().isEmpty()) out.append(v.toString());
    return out;
}

bool approveFolders(Store &store, const AppConfig &config) {
    QStringList approved = approvedFolders(store);
    for (const Connection &c : config.connections) {
        if (c.type != "markdown" && c.type != "obsidian" && c.type != "logseq") continue;
        const QString key = folderKey(c.path);
        if (!key.isEmpty() && !approved.contains(key)) approved.append(key);
    }
    return store.setSyncState(kApprovedFolders,
                              QString::fromUtf8(QJsonDocument(QJsonArray::fromStringList(approved)).toJson(QJsonDocument::Compact)));
}

bool mayFilePulled(const Connection &conn, const QStringList &approved) {
    if (conn.type != "markdown" && conn.type != "obsidian" && conn.type != "logseq") return false;
    const QString key = folderKey(conn.path);
    return !key.isEmpty() && approved.contains(key);
}

namespace {

bool readRevision(const QJsonObject &root, qint64 *out) {
    const QJsonValue v = root.value("revision");
    if (!v.isDouble()) return false;
    const double d = v.toDouble(-1);
    if (d < 0 || d != static_cast<double>(static_cast<qint64>(d))) return false;
    *out = static_cast<qint64>(d);
    return true;
}

AccountConfigReply replyError(int status) {
    AccountConfigReply reply;
    reply.kind = AccountConfigReply::Error;
    if (status == 401) reply.error = QStringLiteral("sync sign-in expired - sign in again in Settings");
    else if (status == 429) reply.error = QString::fromLatin1(kServerBusy);
    else if (status == 400) reply.error = QStringLiteral("The server did not accept these settings. Check them and save again.");
    else if (status == 413) reply.error = QStringLiteral("These settings are too large for the account.");
    else reply.error = QStringLiteral("settings sync failed (HTTP %1)").arg(status);
    return reply;
}

}  // namespace

AccountConfigReply interpretAccountConfigGet(int status, const QByteArray &body) {
    AccountConfigReply reply;
    if (status == 204) { reply.kind = AccountConfigReply::Unchanged; return reply; }
    if (status == 404 || status == 405) { reply.kind = AccountConfigReply::Unsupported; return reply; }
    if (status != 200) return replyError(status);
    const QJsonDocument doc = QJsonDocument::fromJson(body);
    qint64 revision = 0;
    if (!doc.isObject() || !readRevision(doc.object(), &revision) || !doc.object().value("yaml").isString()) {
        reply.error = QStringLiteral("settings sync failed: the server answer was not readable");
        return reply;
    }
    reply.kind = AccountConfigReply::Current;
    reply.revision = revision;
    reply.yaml = doc.object().value("yaml").toString().toUtf8();
    return reply;
}

AccountConfigReply interpretAccountConfigPut(int status, const QByteArray &body) {
    AccountConfigReply reply;
    if (status == 404 || status == 405) { reply.kind = AccountConfigReply::Unsupported; return reply; }
    if (status != 200 && status != 409) return replyError(status);
    const QJsonDocument doc = QJsonDocument::fromJson(body);
    qint64 revision = 0;
    if (!doc.isObject() || !readRevision(doc.object(), &revision) ||
        (status == 409 && !doc.object().value("yaml").isString())) {
        reply.error = QStringLiteral("settings sync failed: the server answer was not readable");
        return reply;
    }
    reply.kind = status == 200 ? AccountConfigReply::Saved : AccountConfigReply::Conflict;
    reply.revision = revision;
    if (status == 409) reply.yaml = doc.object().value("yaml").toString().toUtf8();
    return reply;
}

QByteArray buildAccountConfigPut(qint64 baseRevision, const QByteArray &yaml) {
    QJsonObject root;
    root["base_revision"] = static_cast<double>(baseRevision);
    root["yaml"] = QString::fromUtf8(yaml);
    return QJsonDocument(root).toJson(QJsonDocument::Compact);
}

bool adoptAccountSettings(const QByteArray &serverYaml, bool *changed, QString *error) {
    if (changed) *changed = false;
    // An account that holds no sections yet has nothing to adopt.
    if (serverYaml.trimmed().isEmpty()) return true;
    AppConfig local;
    if (!loadConfig(local, error)) return false;
    AppConfig merged;
    if (!adoptSharedSections(local, serverYaml, &merged, error)) return false;
    if (sharedSectionsYaml(merged) == sharedSectionsYaml(local)) return true;
    // saveConfig keeps the previous file as config.yaml.bak-qt and writes atomically.
    if (!saveConfig(merged, error)) return false;
    if (changed) *changed = true;
    return true;
}

SettingsSyncOutcome syncAccountSettings(Store &store, const SyncHttp &http) {
    SettingsSyncOutcome outcome;
    const QString stored = store.syncState(kConfigRevision);
    const QString pushBase = store.syncState(kConfigPushBase);
    const QString path = QStringLiteral("/api/account/config");
    int status = 0;
    QByteArray body;
    QString error;
    // Folders this PC already had are approved before any account settings arrive.
    if (store.syncState(kApprovedFolders).isEmpty()) {
        AppConfig local;
        QString why;
        if (loadConfig(local, &why)) approveFolders(store, local);
    }
    auto fail = [&outcome](const QString &why) {
        outcome.error = why;
        return outcome;
    };
    auto adopt = [&](const AccountConfigReply &reply) -> bool {
        bool changed = false;
        QString why;
        if (!adoptAccountSettings(reply.yaml, &changed, &why)) {
            outcome.error = QStringLiteral("could not use the account settings: ") + why;
            return false;
        }
        outcome.adopted = outcome.adopted || changed;
        return store.setSyncState(kConfigRevision, QString::number(reply.revision)) &&
               store.setSyncState(kConfigPushBase, QString());
    };
    // Sends this PC's shared sections on top of `base`; a 409 adopts the server's.
    auto push = [&](qint64 base, bool tellConflict) -> bool {
        AppConfig local;
        QString why;
        if (!loadConfig(local, &why)) { outcome.error = why; return false; }
        if (!http("PUT", path, buildAccountConfigPut(base, sharedSectionsYaml(local)), &status, &body, &why)) {
            outcome.error = why;
            return false;
        }
        const AccountConfigReply reply = interpretAccountConfigPut(status, body);
        switch (reply.kind) {
        case AccountConfigReply::Saved:
            return store.setSyncState(kConfigRevision, QString::number(reply.revision)) &&
                   store.setSyncState(kConfigPushBase, QString());
        case AccountConfigReply::Conflict:
            if (!adopt(reply)) return false;
            outcome.conflict = tellConflict;
            return true;
        case AccountConfigReply::Unsupported:
            return true;
        default:
            outcome.error = reply.error;
            return false;
        }
    };

    if (!stored.isEmpty() && !pushBase.isEmpty()) {
        bool valid = false;
        const qint64 base = pushBase.toLongLong(&valid);
        if (!push(valid && base >= 0 ? base : 0, true)) return outcome;
        outcome.ok = true;
        return outcome;
    }
    const QString query = stored.isEmpty() ? QString() : QStringLiteral("?known=") + stored;
    if (!http("GET", path + query, QByteArray(), &status, &body, &error)) return fail(error);
    const AccountConfigReply reply = interpretAccountConfigGet(status, body);
    switch (reply.kind) {
    case AccountConfigReply::Unchanged:
    case AccountConfigReply::Unsupported:
        break;
    case AccountConfigReply::Current:
        if (reply.revision == 0) {
            // The account has no settings yet: this PC seeds it, unless it has nothing
            // to share (an empty seed would wipe the next device that signs in).
            AppConfig local;
            QString why;
            if (!loadConfig(local, &why)) return fail(why);
            if (!sharedSectionsEmpty(local) && !push(0, false)) return outcome;
        } else if (stored != QString::number(reply.revision) || stored.isEmpty()) {
            if (!adopt(reply)) return outcome;
        }
        break;
    default:
        return fail(reply.error);
    }
    outcome.ok = true;
    return outcome;
}

QStringList pulledNoteTargets(const AppConfig &config, const NoteRow &note, const QString &linkedAt,
                              const QStringList &approved) {
    const QDateTime linked = QDateTime::fromString(linkedAt, Qt::ISODateWithMs);
    const QDateTime created = QDateTime::fromString(note.createdAt, Qt::ISODateWithMs);
    // Unknown times never dump a backlog into the notes folders.
    if (!linked.isValid() || !created.isValid() || created.toUTC() < linked.toUTC()) return {};
    QStringList tags = extractTags(note.data);
    for (const QString &t : note.tags.split(',', Qt::SkipEmptyParts))
        if (!tags.contains(t.trimmed())) tags.append(t.trimmed());
    QStringList targets;
    for (const QString &name : resolveTargets(config, tags)) {
        const Connection *conn = config.find(name);
        if (conn && mayFilePulled(*conn, approved)) targets.append(name);
    }
    return targets;
}

QString attachmentPath(const NoteRow &note) {
    const QString name = attachmentFileName(note.attachmentSha256, note.attachmentMime);
    return name.isEmpty() ? QString() : attachmentsDir() + "/" + name;
}

QString audioStatus(const NoteRow &note) {
    if (note.kind != "voice") return QString();
    const QString path = attachmentPath(note);
    if (!path.isEmpty() && QFile::exists(path)) return QStringLiteral("Audio downloaded");
    if (!path.isEmpty() && note.attachmentAvailable) return QStringLiteral("Audio on server");
    return QStringLiteral("Audio not uploaded yet");
}

bool downloadAttachment(const QString &serverUrl, const QString &token, const NoteRow &note, QString *error) {
    const QString path = attachmentPath(note);
    if (path.isEmpty()) {
        if (error) *error = QStringLiteral("download failed: the recording has no valid id");
        return false;
    }
    if (QFile::exists(path)) return true;
    if (!QDir().mkpath(attachmentsDir())) {
        if (error) *error = QStringLiteral("download failed: could not create the attachments folder");
        return false;
    }
    QSaveFile file(path);
    if (!file.open(QIODevice::WriteOnly)) {
        if (error) *error = QStringLiteral("download failed: could not write the file");
        return false;
    }
    QCryptographicHash hash(QCryptographicHash::Sha256);
    const qint64 limit = 50LL * 1024 * 1024;
    int status = 0;
    QByteArray body;
    const bool ok = httpRequest("GET", baseOf(serverUrl) + "/api/attachments/" + note.attachmentSha256, token, QByteArray(),
                                &status, &body, error,
                                [&](const char *data, qint64 size) {
                                    hash.addData(QByteArrayView(data, size));
                                    return file.write(data, size) == size;
                                },
                                limit);
    if (!ok) { file.cancelWriting(); return false; }
    if (status != 200) {
        file.cancelWriting();
        if (error) *error = status == 404   ? QStringLiteral("download failed: the recording is not on the server yet")
                            : status == 429 ? QString::fromLatin1(kServerBusy)
                                            : QStringLiteral("download failed (HTTP %1)").arg(status);
        return false;
    }
    if (QString::fromLatin1(hash.result().toHex()) != note.attachmentSha256.toLower()) {
        file.cancelWriting();
        if (error) *error = QStringLiteral("download failed: the file did not match its checksum");
        return false;
    }
    if (!file.commit()) {
        if (error) *error = QStringLiteral("download failed: could not save the file");
        return false;
    }
    return true;
}

namespace {

SyncResult runPass() {
    SyncResult result;
    Store store;
    QString error;
    if (!store.open(dbPath(), &error)) {
        result.error = error;
        return result;
    }
    AppConfig config;
    if (!loadConfig(config, &error) || config.serverUrl.trimmed().isEmpty()) {
        // Not an error: sync is simply not set up.
        result.skipped = true;
        return result;
    }
    const QString serverUrl = config.serverUrl.trimmed();
    SyncCredential credential;
    if (!resolveSyncCredential(serverUrl, &credential, &error)) {
        if (loadSyncToken().isEmpty()) {
            result.skipped = true;
            return result;
        }
        result.error = error;
        return result;
    }
    const QString token = credential.token;
    if (token.isEmpty()) {
        result.skipped = true;
        return result;
    }
    // Account settings first, so pulled notes below use the current routing. A
    // settings problem is reported but never holds back the notes themselves.
    const SettingsSyncOutcome settings = syncAccountSettings(
        store, [&](const QString &method, const QString &path, const QByteArray &body, int *status, QByteArray *response,
                   QString *why) { return httpRequest(method, baseOf(serverUrl) + path, token, body, status, response, why); });
    result.settingsAdopted = settings.adopted;
    result.settingsConflict = settings.conflict;
    if (settings.adopted) {
        AppConfig fresh;
        if (loadConfig(fresh, &error)) config = fresh;
    }
    // Push this device's finished text notes first, oldest first.
    const QList<NoteRow> unsynced = store.unsynced(200);
    if (!unsynced.isEmpty()) {
        const SyncPushResult pushed = pushNotes(serverUrl, token, unsynced);
        if (!pushed.ok) {
            if (pushed.error == QLatin1String(kServerBusy)) { result.skipped = true; return result; }
            result.error = pushed.error;
            return result;
        }
        result.pushed = pushed.inserted + pushed.duplicates;
        QList<qint64> ids;
        for (const NoteRow &r : unsynced) ids.append(r.id);
        if (!store.markSynced(ids)) {
            result.error = QStringLiteral("sync uploaded notes but the outbox could not be marked");
            return result;
        }
    }
    // PCs linked before link times were recorded start filing from now on.
    QString linkedAt = store.syncState(kLinkedAt);
    if (linkedAt.isEmpty()) {
        linkedAt = QDateTime::currentDateTimeUtc().toString(Qt::ISODateWithMs);
        if (!store.setSyncState(kLinkedAt, linkedAt)) {
            result.error = QStringLiteral("sync could not record when this PC was linked");
            return result;
        }
    }
    const QStringList approved = approvedFolders(store);
    // Then pull everything newer than the watermark, oldest first.
    QString watermark = store.syncWatermark();
    for (int page = 0; page < 20; ++page) {
        SyncPullResult pulled = pullNotes(serverUrl, token, watermark, 200);
        if (!pulled.ok) {
            if (pulled.error == QLatin1String(kServerBusy)) {
                // Keep what was filed so far; the next pass continues from here.
                store.setSyncWatermark(watermark);
                result.skipped = true;
                return result;
            }
            result.error = pulled.error;
            return result;
        }
        for (const NoteRow &n : pulled.notes) {
            NoteRow row = n;
            const QStringList targets = pulledNoteTargets(config, n, linkedAt, approved);
            row.targets = targets.join(',');
            row.processed = targets.isEmpty();
            // Fetch the recording before filing, so delivery can copy it next to the note.
            if (config.downloadAudio && row.kind == "voice" && row.attachmentAvailable) {
                QString ignored;  // retried on the next pass; the note itself must not wait
                downloadAttachment(serverUrl, token, row, &ignored);
            }
            QString why;
            if (!store.insertPulled(row, &why)) {
                result.error = why.isEmpty() ? QStringLiteral("sync could not file a pulled note") : why;
                return result;
            }
        }
        if (!pulled.watermark.isEmpty()) watermark = pulled.watermark;
        result.pulled += pulled.notes.size();
        if (pulled.notes.size() < 200) break;
    }
    if (!store.setSyncWatermark(watermark)) {
        result.error = QStringLiteral("sync finished but the watermark could not be saved");
        return result;
    }
    // Recordings of earlier notes, a few per pass (e.g. right after the setting is turned on).
    if (config.downloadAudio) {
        int fetched = 0;
        for (const NoteRow &row : store.serverAudio(200)) {
            if (fetched >= 10) break;
            const QString path = attachmentPath(row);
            if (path.isEmpty() || QFile::exists(path)) continue;
            QString ignored;
            downloadAttachment(serverUrl, token, row, &ignored);
            ++fetched;
        }
    }
    if (!settings.ok && settings.error != QLatin1String(kServerBusy)) {
        result.error = settings.error;
        return result;
    }
    result.ok = true;
    return result;
}

}  // namespace

void Sync::kick() {
    if (running) { again = true; return; }
    running = true;
    const std::weak_ptr<bool> guard = alive;  // the worker may outlive this object on quit
    QThreadPool::globalInstance()->start([this, guard] {
        const SyncResult result = runPass();
        QCoreApplication *app = QCoreApplication::instance();
        if (!app || guard.expired()) return;
        QMetaObject::invokeMethod(app, [this, guard, result] {
            if (guard.expired()) return;
            running = false;
            if (onFinished) onFinished(result);
            if (again) { again = false; kick(); }
        }, Qt::QueuedConnection);
    });
}

void Sync::waitForIdle(int msecs) { QThreadPool::globalInstance()->waitForDone(msecs); }
