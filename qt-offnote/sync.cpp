#include "sync.h"

#include "config.h"
#include "secstore.h"
#include "store.h"

#include <QCoreApplication>
#include <QMetaObject>
#include <QThreadPool>
#include <QUrl>
#include <functional>
#include <memory>
#include <windows.h>
#include <winhttp.h>

// Sync HTTP against the web hub: the same WinHTTP shape as delivery.cpp's
// postJson, plus GET with a Bearer token. No QtNetwork, off the UI thread.

namespace {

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

struct Handle {
    HINTERNET h = nullptr;
    explicit Handle(HINTERNET h = nullptr) : h(h) {}
    ~Handle() { if (h) WinHttpCloseHandle(h); }
    Handle(const Handle &) = delete;
    Handle &operator=(const Handle &) = delete;
};

// method is "GET" or "POST"; an empty userAgent keeps the default.
bool httpRequest(const QString &method, const QString &url, const QString &token, const QByteArray &body,
                 int *status, QString *responseBody, QString *error) {
    for (const QChar ch : token) {
        if (ch.unicode() < 0x21 || ch.unicode() > 0x7E) {
            if (error) *error = "sync failed: the token has characters that are not allowed in a header";
            return false;
        }
    }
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
    DWORD redirectPolicy = WINHTTP_OPTION_REDIRECT_POLICY_DISALLOW_HTTPS_TO_HTTP;
    WinHttpSetOption(session.h, WINHTTP_OPTION_REDIRECT_POLICY, &redirectPolicy, sizeof(redirectPolicy));
    Handle connect(WinHttpConnect(session.h, host.c_str(), parts.nPort, 0));
    if (!connect.h) { if (error) *error = QStringLiteral("sync failed: ") + winHttpMessage(GetLastError()); return false; }
    Handle request(WinHttpOpenRequest(connect.h, method.toStdWString().c_str(), target.c_str(), nullptr,
                                      WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES, secure ? WINHTTP_FLAG_SECURE : 0));
    if (!request.h) { if (error) *error = QStringLiteral("sync failed: ") + winHttpMessage(GetLastError()); return false; }

    const std::wstring headers = L"Content-Type: application/json\r\nAuthorization: Bearer " + token.toStdWString() + L"\r\n";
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
    while (out.size() < 1 * 1024 * 1024 && WinHttpQueryDataAvailable(request.h, &available) && available > 0) {
        QByteArray chunk(static_cast<qsizetype>(available), Qt::Uninitialized);
        DWORD read = 0;
        if (!WinHttpReadData(request.h, chunk.data(), available, &read) || read == 0) break;
        out.append(chunk.constData(), read);
    }
    if (responseBody) *responseBody = QString::fromUtf8(out);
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
        if (uuid.isEmpty() || text.isEmpty()) continue;
        NoteRow r;
        r.uuid = uuid;
        r.data = text;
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
    QString response, error;
    if (!httpRequest("POST", baseOf(serverUrl) + "/api/sync/push", token, buildPushBody(rows), &status, &response, &error)) {
        result.error = error;
        return result;
    }
    if (status == 401) {
        result.error = QStringLiteral("sync sign-in expired - sign in again in Settings");
        return result;
    }
    if (status < 200 || status > 299) {
        result.error = QStringLiteral("sync failed (HTTP %1)").arg(status);
        return result;
    }
    QString problem;
    if (!pushConfirmed(response.toUtf8(), &problem)) {
        result.error = problem;
        return result;
    }
    result.ok = true;
    result.inserted = 0;
    result.duplicates = 0;
    const QJsonDocument doc = QJsonDocument::fromJson(response.toUtf8());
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
    DWORD redirectPolicy = WINHTTP_OPTION_REDIRECT_POLICY_DISALLOW_HTTPS_TO_HTTP;
    WinHttpSetOption(session.h, WINHTTP_OPTION_REDIRECT_POLICY, &redirectPolicy, sizeof(redirectPolicy));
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

bool requestPairingCode(const QString &serverUrl, const QString &token, QString *codeOut, QString *error) {
    QString body;
    int status = 0;
    if (!httpRequest("POST", baseOf(serverUrl) + "/api/pair", token, QByteArray(), &status, &body, error))
        return false;
    const QString code = QJsonDocument::fromJson(body.toUtf8()).object().value("code").toString();
    if (code.isEmpty()) {
        if (error) *error = QStringLiteral("The server did not return a pairing code.");
        return false;
    }
    if (codeOut) *codeOut = code;
    return true;
}

bool bindSyncAccount(const QString &serverUrl, const QString &token, QString *error) {
    QString body;
    int status = 0;
    if (!httpRequest("GET", baseOf(serverUrl) + "/api/me", token, QByteArray(), &status, &body, error)) return false;
    const QString username = QJsonDocument::fromJson(body.toUtf8()).object().value("username").toString();
    if (status != 200 || username.isEmpty()) {
        if (error) *error = QStringLiteral("Could not verify the sync account.");
        return false;
    }
    Store store;
    if (!store.open(dbPath(), error)) return false;
    QJsonObject identity;
    identity["server"] = baseOf(serverUrl);
    identity["username"] = username;
    const QString owner = QString::fromUtf8(QJsonDocument(identity).toJson(QJsonDocument::Compact));
    if ((!store.syncOwner().isEmpty() && store.syncOwner() != owner) ||
        !store.setSyncOwner(owner) || store.syncOwner() != owner) {
        if (error) *error = QStringLiteral("These notes are already linked to another sync account.");
        return false;
    }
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
    QString response, error;
    if (!httpRequest("GET", url, token, QByteArray(), &status, &response, &error)) {
        result.error = error;
        return result;
    }
    if (status == 401) {
        result.error = QStringLiteral("sync sign-in expired - sign in again in Settings");
        return result;
    }
    if (status < 200 || status > 299) {
        result.error = QStringLiteral("sync failed (HTTP %1)").arg(status);
        return result;
    }
    const QJsonDocument doc = QJsonDocument::fromJson(response.toUtf8());
    const QJsonObject root = doc.object();
    bool validNext = false;
    const qlonglong next = root.value("next_cursor").toString().toLongLong(&validNext);
    result.notes = parsePullNotes(response.toUtf8(), nullptr);
    if (!doc.isObject() || !root.value("notes").isArray() || !validNext || next < after ||
        result.notes.size() != root.value("notes").toArray().size() || (!result.notes.isEmpty() && next == after)) {
        result.error = QStringLiteral("sync failed: invalid pull response");
        return result;
    }
    result.watermark = QStringLiteral("id:") + QString::number(next);
    result.ok = true;
    return result;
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
    const QString token = loadSyncToken();
    if (token.isEmpty()) {
        result.skipped = true;
        return result;
    }
    if (!bindSyncAccount(serverUrl, token, &error)) {
        result.error = error;
        return result;
    }
    // Push this device's finished text notes first, oldest first.
    const QList<NoteRow> unsynced = store.unsynced(200);
    if (!unsynced.isEmpty()) {
        const SyncPushResult pushed = pushNotes(serverUrl, token, unsynced);
        if (!pushed.ok) {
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
    // Then pull everything newer than the watermark, oldest first.
    QString watermark = store.syncWatermark();
    for (int page = 0; page < 20; ++page) {
        SyncPullResult pulled = pullNotes(serverUrl, token, watermark, 200);
        if (!pulled.ok) {
            result.error = pulled.error;
            return result;
        }
        for (const NoteRow &n : pulled.notes) {
            QString why;
            if (!store.insertPulled(n.createdAt, n.data, n.tags, n.uuid, &why)) {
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
