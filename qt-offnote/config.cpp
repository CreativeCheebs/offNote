#include "config.h"

#include "shortcut.h"

#include <QDir>
#include <QFile>
#include <QSaveFile>
#include <QSet>
#include <QStandardPaths>
#include <QUrl>
#include <initializer_list>
#include <string>
#include <yaml-cpp/yaml.h>

namespace {

const char kSeedConfig[] =
    "# QuickNote configuration (live)\n"
    "#\n"
    "# Shared by the Offnote desktop and Android clients. Edit it in Offnote's\n"
    "# Settings window, or by hand and use the tray's \"Reload config\".\n"
    "shortcuts:\n"
    "  toggle_note: \"Alt+Space\"\n"
    "  save_note: \"Alt+Enter\"\n"
    "\n"
    "connections:\n"
    "  - name: personal\n"
    "    type: markdown\n"
    "    path: \"notes\"\n"
    "\n"
    "routing:\n"
    "  tags: {}\n"
    "  default: personal\n";

QString scalar(const YAML::Node &n) {
    return (n && n.IsScalar()) ? QString::fromStdString(n.Scalar()) : QString();
}

void emitValue(YAML::Emitter &out, const QString &value) {
    out << YAML::DoubleQuoted << value.toStdString();
}

void emitField(YAML::Emitter &out, const char *key, const QString &value) {
    out << YAML::Key << key << YAML::Value;
    emitValue(out, value);
}

// Re-emits a subtree this client does not understand. A scalar that was quoted in the source
// (yaml-cpp tags it "!") stays double-quoted, so "0123" or "yes" never turns into a number or
// a boolean for the Android client's YAML 1.1 reader; plain scalars stay plain.
void emitNode(YAML::Emitter &out, const YAML::Node &node) {
    switch (node.Type()) {
    case YAML::NodeType::Map:
        if (node.Style() == YAML::EmitterStyle::Flow) out << YAML::Flow;
        out << YAML::BeginMap;
        for (const auto &entry : node) {
            out << YAML::Key;
            emitNode(out, entry.first);
            out << YAML::Value;
            emitNode(out, entry.second);
        }
        out << YAML::EndMap;
        break;
    case YAML::NodeType::Sequence:
        if (node.Style() == YAML::EmitterStyle::Flow) out << YAML::Flow;
        out << YAML::BeginSeq;
        for (const auto &item : node) emitNode(out, item);
        out << YAML::EndSeq;
        break;
    case YAML::NodeType::Scalar: {
        const std::string &tag = node.Tag();
        if (!tag.empty() && tag != "?" && tag != "!") out << YAML::VerbatimTag(tag);
        if (tag == "!") out << YAML::DoubleQuoted;
        out << node.Scalar();
        break;
    }
    default:
        out << YAML::Null;
        break;
    }
}

bool isKnownKey(const YAML::Node &key, std::initializer_list<const char *> known) {
    if (!key.IsScalar()) return false;
    for (const char *k : known)
        if (key.Scalar() == k) return true;
    return false;
}

// The entries of `map` whose keys are not in `known`, as YAML text (empty when there are none).
QByteArray unknownKeys(const YAML::Node &map, std::initializer_list<const char *> known) {
    if (!map.IsDefined() || !map.IsMap()) return QByteArray();
    YAML::Emitter out;
    out << YAML::BeginMap;
    int count = 0;
    for (const auto &entry : map) {
        if (isKnownKey(entry.first, known)) continue;
        out << YAML::Key;
        emitNode(out, entry.first);
        out << YAML::Value;
        emitNode(out, entry.second);
        ++count;
    }
    out << YAML::EndMap;
    return count ? QByteArray(out.c_str()) : QByteArray();
}

// Writes the entries kept by unknownKeys() into the mapping currently being emitted.
void emitUnknownKeys(YAML::Emitter &out, const QByteArray &extra) {
    if (extra.isEmpty()) return;
    try {
        const YAML::Node map = YAML::Load(std::string(extra.constData(), static_cast<size_t>(extra.size())));
        if (!map.IsMap()) return;
        for (const auto &entry : map) {
            out << YAML::Key;
            emitNode(out, entry.first);
            out << YAML::Value;
            emitNode(out, entry.second);
        }
    } catch (const std::exception &) {
        // Only produced by unknownKeys(), so this does not happen; the known fields are still written.
    }
}

const std::initializer_list<const char *> kTopKeys = {"version", "shortcuts", "connections", "routing", "sync"};
const std::initializer_list<const char *> kSyncKeys = {"server_url", "download_audio"};
const std::initializer_list<const char *> kSharedKeys = {"connections", "routing", "transcription"};
const std::initializer_list<const char *> kShortcutKeys = {"toggle_note", "save_note"};
const std::initializer_list<const char *> kConnectionKeys = {"name", "type", "path", "sidecar_url", "sidecar_token", "sidecar_connector"};
const std::initializer_list<const char *> kRoutingKeys = {"tags", "default"};

}  // namespace

const Connection *AppConfig::find(const QString &name) const {
    for (const Connection &c : connections)
        if (c.name == name) return &c;
    return nullptr;
}

QStringList connectionTypes() { return {"markdown", "obsidian", "logseq", "affine"}; }

QString configSaveBlocker(const AppConfig &config) {
    if (config.versionMajor < 0)
        return QStringLiteral("config.yaml has a version this Offnote does not understand, so Settings will not "
                              "save over it. Fix the version line by hand or update Offnote.");
    if (config.versionMajor > kConfigVersion)
        return QStringLiteral("config.yaml was written by a newer Offnote (version %1). Update Offnote to change "
                              "settings here; nothing was saved.").arg(config.versionMajor);
    return QString();
}

QString dataDir() {
    if (QStandardPaths::isTestModeEnabled()) {
        const QString testRoot = qEnvironmentVariable("OFFNOTE_TEST_DATA_DIR");
        if (!testRoot.isEmpty()) return QDir::cleanPath(testRoot + "/QuickNote");
    }
    QString base = qEnvironmentVariable("APPDATA");
    if (base.isEmpty()) base = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation);
    return base + "/QuickNote";
}

QString configPath() { return dataDir() + "/config.yaml"; }
QString dbPath() { return dataDir() + "/quicknote.db"; }

QString resolveDir(const QString &path) {
    return QDir::isAbsolutePath(path) ? path : dataDir() + "/" + path;
}

bool parseConfig(const QByteArray &yaml, AppConfig &out, QString *error) {
    try {
        const YAML::Node root = YAML::Load(std::string(yaml.constData(), static_cast<size_t>(yaml.size())));
        AppConfig cfg;
        if (root.IsNull() || !root.IsDefined()) { out = cfg; return true; }
        if (!root.IsMap()) throw YAML::Exception(YAML::Mark::null_mark(), "top level must be a mapping");

        const YAML::Node version = root["version"];
        if (version.IsDefined() && !version.IsNull()) {
            cfg.versionText = scalar(version);
            bool ok = false;
            const int major = cfg.versionText.section('.', 0, 0).trimmed().toInt(&ok);
            cfg.versionMajor = ok && major >= 0 ? major : -1;
        }
        cfg.extra = unknownKeys(root, kTopKeys);

        const YAML::Node shortcuts = root["shortcuts"];
        if (shortcuts.IsDefined() && shortcuts.IsMap()) {
            const QString toggle = scalar(shortcuts["toggle_note"]);
            const QString save = scalar(shortcuts["save_note"]);
            if (!toggle.isEmpty()) cfg.toggleNote = toggle;
            if (!save.isEmpty()) cfg.saveNote = save;
            cfg.shortcutsExtra = unknownKeys(shortcuts, kShortcutKeys);
        }

        const YAML::Node connections = root["connections"];
        if (connections.IsDefined() && connections.IsSequence()) {
            for (const YAML::Node &item : connections) {
                if (!item.IsMap()) continue;
                Connection c;
                c.name = scalar(item["name"]);
                c.type = scalar(item["type"]);
                c.path = scalar(item["path"]);
                c.sidecarUrl = scalar(item["sidecar_url"]);
                c.sidecarToken = scalar(item["sidecar_token"]);
                c.sidecarConnector = scalar(item["sidecar_connector"]);
                c.extra = unknownKeys(item, kConnectionKeys);
                cfg.connections.append(c);
            }
        }

        const YAML::Node routing = root["routing"];
        if (routing.IsDefined() && routing.IsMap()) {
            cfg.defaultConnection = scalar(routing["default"]);
            cfg.routingExtra = unknownKeys(routing, kRoutingKeys);
            const YAML::Node tags = routing["tags"];
            if (tags.IsDefined() && tags.IsMap()) {
                for (const auto &entry : tags)
                    cfg.tagRoutes.append({scalar(entry.first), scalar(entry.second)});
            }
        }

        const YAML::Node sync = root["sync"];
        if (sync.IsDefined() && sync.IsMap()) {
            cfg.serverUrl = scalar(sync["server_url"]);
            const QString audio = scalar(sync["download_audio"]).trimmed().toLower();
            cfg.downloadAudio = audio == "true" || audio == "yes" || audio == "on";
            cfg.syncExtra = unknownKeys(sync, kSyncKeys);
        }
        out = cfg;
        return true;
    } catch (const YAML::Exception &e) {
        // e.what() names a line/column but never echoes values, so tokens stay out of messages.
        if (error) *error = QStringLiteral("could not parse config.yaml: ") + QString::fromUtf8(e.what());
        return false;
    } catch (const std::exception &) {
        if (error) *error = QStringLiteral("could not parse config.yaml");
        return false;
    }
}

QByteArray serializeConfig(const AppConfig &config) {
    YAML::Emitter out;
    out << YAML::Comment("QuickNote configuration (live) - written by the Offnote Settings window.");
    out << YAML::BeginMap;

    // A plain number, so readers see an integer; missing means 1.
    out << YAML::Key << "version" << YAML::Value
        << (config.versionText.isEmpty() ? std::to_string(kConfigVersion) : config.versionText.toStdString());

    out << YAML::Key << "shortcuts" << YAML::Value << YAML::BeginMap;
    emitField(out, "toggle_note", config.toggleNote);
    emitField(out, "save_note", config.saveNote);
    emitUnknownKeys(out, config.shortcutsExtra);
    out << YAML::EndMap;

    out << YAML::Key << "connections" << YAML::Value << YAML::BeginSeq;
    for (const Connection &c : config.connections) {
        out << YAML::BeginMap;
        emitField(out, "name", c.name);
        emitField(out, "type", c.type);
        if (c.type == "affine") {
            if (!c.sidecarUrl.isEmpty()) emitField(out, "sidecar_url", c.sidecarUrl);
            if (!c.sidecarToken.isEmpty()) emitField(out, "sidecar_token", c.sidecarToken);
            if (!c.sidecarConnector.isEmpty()) emitField(out, "sidecar_connector", c.sidecarConnector);
        } else if (!c.path.isEmpty()) {
            emitField(out, "path", c.path);
        }
        emitUnknownKeys(out, c.extra);
        out << YAML::EndMap;
    }
    out << YAML::EndSeq;

    out << YAML::Key << "routing" << YAML::Value << YAML::BeginMap;
    out << YAML::Key << "tags" << YAML::Value;
    if (config.tagRoutes.isEmpty()) {
        out << YAML::Flow << YAML::BeginMap << YAML::EndMap;  // "{}": a map, never null
    } else {
        out << YAML::BeginMap;
        for (const TagRoute &r : config.tagRoutes) {
            out << YAML::Key;
            emitValue(out, r.tag);
            out << YAML::Value;
            emitValue(out, r.connection);
        }
        out << YAML::EndMap;
    }
    emitField(out, "default", config.defaultConnection);
    emitUnknownKeys(out, config.routingExtra);
    out << YAML::EndMap;

    if (!config.serverUrl.isEmpty() || config.downloadAudio || !config.syncExtra.isEmpty()) {
        out << YAML::Key << "sync" << YAML::Value << YAML::BeginMap;
        if (!config.serverUrl.isEmpty()) emitField(out, "server_url", config.serverUrl);
        if (config.downloadAudio) out << YAML::Key << "download_audio" << YAML::Value << true;
        emitUnknownKeys(out, config.syncExtra);
        out << YAML::EndMap;
    }

    emitUnknownKeys(out, config.extra);
    out << YAML::EndMap;
    return QByteArray(out.c_str()) + "\n";
}

bool loadConfig(AppConfig &out, QString *error) {
    const QString path = configPath();
    if (!QFile::exists(path)) {
        QDir().mkpath(dataDir());
        QSaveFile seed(path);
        if (!seed.open(QIODevice::WriteOnly) || seed.write(kSeedConfig) < 0 || !seed.commit()) {
            if (error) *error = QStringLiteral("could not create config.yaml in ") + dataDir();
            return false;
        }
    }
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        if (error) *error = QStringLiteral("could not read config.yaml: ") + file.errorString();
        return false;
    }
    if (file.size() > 1024 * 1024) {
        if (error) *error = QStringLiteral("config.yaml is larger than 1 MB");
        return false;
    }
    return parseConfig(file.readAll(), out, error);
}

bool saveConfig(const AppConfig &config, QString *error) {
    const QString blocker = configSaveBlocker(config);
    if (!blocker.isEmpty()) {
        if (error) *error = blocker;
        return false;
    }
    const QString path = configPath();
    QDir().mkpath(dataDir());

    QSaveFile file(path);
    if (!file.open(QIODevice::WriteOnly)) {
        if (error) *error = QStringLiteral("could not write config.yaml: ") + file.errorString();
        return false;
    }
    file.write(serializeConfig(config));
    // Refresh the backup from the file about to be replaced, so config.yaml.bak-qt is always
    // the previous version (atomic too, so a crash never leaves a half-written backup).
    QFile previous(path);
    if (previous.open(QIODevice::ReadOnly)) {
        const QByteArray old = previous.readAll();
        previous.close();
        // One-time copy of the very first file we replaced (the pre-Qt original); never refreshed.
        const QString orig = path + ".bak-qt-orig";
        if (!QFile::exists(orig)) {
            QSaveFile once(orig);
            if (once.open(QIODevice::WriteOnly)) {
                once.write(old);
                once.commit();
            }
        }
        QSaveFile backup(path + ".bak-qt");
        if (backup.open(QIODevice::WriteOnly)) {
            backup.write(old);
            backup.commit();
        }
    }
    if (!file.commit()) {
        if (error) *error = QStringLiteral("could not replace config.yaml: ") + file.errorString();
        return false;
    }
    return true;
}

QByteArray sharedSectionsYaml(const AppConfig &config) {
    const QByteArray full = serializeConfig(config);
    const YAML::Node root = YAML::Load(std::string(full.constData(), static_cast<size_t>(full.size())));
    YAML::Emitter out;
    out << YAML::BeginMap;
    for (const auto &entry : root) {
        if (!isKnownKey(entry.first, kSharedKeys)) continue;
        out << YAML::Key;
        emitNode(out, entry.first);
        out << YAML::Value;
        emitNode(out, entry.second);
    }
    out << YAML::EndMap;
    return QByteArray(out.c_str()) + "\n";
}

bool sharedSectionsEmpty(const AppConfig &config) {
    if (!config.connections.isEmpty() || !config.tagRoutes.isEmpty() || !config.defaultConnection.trimmed().isEmpty() ||
        !config.routingExtra.isEmpty())
        return false;
    try {
        const YAML::Node extra = YAML::Load(std::string(config.extra.constData(), static_cast<size_t>(config.extra.size())));
        return !(extra.IsMap() && extra["transcription"].IsDefined());
    } catch (const std::exception &) {
        return true;
    }
}

bool adoptSharedSections(const AppConfig &local, const QByteArray &serverYaml, AppConfig *out, QString *error) {
    try {
        const YAML::Node server = YAML::Load(std::string(serverYaml.constData(), static_cast<size_t>(serverYaml.size())));
        if (server.IsDefined() && !server.IsNull() && !server.IsMap())
            throw YAML::Exception(YAML::Mark::null_mark(), "account settings must be a mapping");
        if (server.IsMap()) {
            for (const auto &entry : server)
                if (!isKnownKey(entry.first, kSharedKeys))
                    throw YAML::Exception(YAML::Mark::null_mark(), "account settings hold a section this app does not share");
        }
        const QByteArray full = serializeConfig(local);
        const YAML::Node root = YAML::Load(std::string(full.constData(), static_cast<size_t>(full.size())));
        YAML::Emitter merged;
        merged << YAML::BeginMap;
        for (const auto &entry : root) {  // device-local keys, in their order
            if (isKnownKey(entry.first, kSharedKeys)) continue;
            merged << YAML::Key;
            emitNode(merged, entry.first);
            merged << YAML::Value;
            emitNode(merged, entry.second);
        }
        if (server.IsMap()) {
            for (const auto &entry : server) {
                merged << YAML::Key;
                emitNode(merged, entry.first);
                merged << YAML::Value;
                emitNode(merged, entry.second);
            }
        }
        merged << YAML::EndMap;
        AppConfig result;
        if (!parseConfig(QByteArray(merged.c_str()), result, error)) return false;
        if (out) *out = result;
        return true;
    } catch (const YAML::Exception &e) {
        // e.what() names a line/column or the reason above, never the values.
        if (error) *error = QStringLiteral("could not read the account settings: ") + QString::fromUtf8(e.what());
        return false;
    } catch (const std::exception &) {
        if (error) *error = QStringLiteral("could not read the account settings");
        return false;
    }
}

QString attachmentsDir() { return dataDir() + "/attachments"; }

QString attachmentFileName(const QString &sha256, const QString &mime) {
    if (sha256.size() != 64) return QString();
    for (const QChar ch : sha256)
        if (!((ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F'))) return QString();
    const QString type = mime.section(';', 0, 0).trimmed().toLower();
    QString ext = "bin";
    if (type == "audio/mp4" || type == "audio/m4a" || type == "audio/x-m4a" || type == "audio/aac") ext = "m4a";
    else if (type == "audio/mpeg" || type == "audio/mp3") ext = "mp3";
    else if (type == "audio/ogg" || type == "audio/opus") ext = "ogg";
    else if (type == "audio/webm") ext = "webm";
    else if (type == "audio/wav" || type == "audio/x-wav" || type == "audio/wave") ext = "wav";
    else if (type == "audio/3gpp") ext = "3gp";
    else if (type == "image/png") ext = "png";
    return sha256.toLower() + "." + ext;
}

QString validateConnection(const Connection &c) {
    if (c.name.trimmed().isEmpty()) return "needs a name";
    if (c.name.contains(',')) return "name cannot contain a comma";
    if (c.type == "markdown" || c.type == "obsidian" || c.type == "logseq") {
        if (c.path.trimmed().isEmpty()) return "needs a folder path";
    } else if (c.type == "affine") {
        if (c.sidecarUrl.trimmed().isEmpty()) return "needs the AFFiNE bridge address";
        const QString url = c.sidecarUrl.trimmed().toLower();
        if (!url.startsWith("http://") && !url.startsWith("https://")) return "needs a bridge address starting with https://";
        if (c.sidecarToken.trimmed().isEmpty()) return "needs the access key";
        if (c.sidecarConnector.trimmed().isEmpty()) return "needs the workspace name";
        // The token goes into an HTTP header: visible ASCII only, so it can never inject a header.
        for (const QChar ch : c.sidecarToken)
            if (ch.unicode() < 0x21 || ch.unicode() > 0x7E) return "has an access key with spaces, line breaks or non-ASCII characters";
    } else {
        return QStringLiteral("has unknown type '%1'").arg(c.type);
    }
    return QString();
}

QStringList validateConfig(const AppConfig &config) {
    QStringList errors;
    QSet<QString> names;
    for (const Connection &c : config.connections) {
        const QString why = validateConnection(c);
        const QString label = c.name.trimmed().isEmpty() ? QStringLiteral("(unnamed)") : c.name;
        if (!why.isEmpty()) {
            errors << QStringLiteral("Connection \"%1\" %2.").arg(label, why);
            continue;
        }
        if (names.contains(c.name)) errors << QStringLiteral("Duplicate connection name \"%1\".").arg(c.name);
        names.insert(c.name);
    }
    if (config.defaultConnection.trimmed().isEmpty()) errors << "Pick a default connection.";
    else if (!names.contains(config.defaultConnection)) errors << "The default connection does not match any connection.";

    QSet<QString> tags;
    for (const TagRoute &r : config.tagRoutes) {
        const QString tag = r.tag.trimmed();
        if (tag.isEmpty()) continue;
        if (!names.contains(r.connection)) errors << QStringLiteral("Tag rule \"#%1\" points to a connection that does not exist.").arg(tag);
        if (tags.contains(tag)) errors << QStringLiteral("Tag \"#%1\" is listed twice.").arg(tag);
        tags.insert(tag);
    }

    const Shortcut toggle = parseShortcut(config.toggleNote);
    if (!toggle.valid()) errors << "The open-note shortcut is not a valid key combination.";
    else if (toggle.mods == 0) errors << "The open-note shortcut needs a modifier such as Alt or Ctrl.";
    const Shortcut save = parseShortcut(config.saveNote);
    if (!save.valid()) errors << "The save shortcut is not a valid key combination.";
    else if (save.mods == 0) errors << "The save shortcut needs a modifier such as Alt or Ctrl, or it would block typing.";
    return errors;
}

bool isInsecureRemoteUrl(const QString &url) {
    const QUrl parsed(url.trimmed());
    if (parsed.scheme().toLower() != "http") return false;
    QString host = parsed.host().toLower();
    while (host.endsWith('.')) host.chop(1);
    if (host.isEmpty()) return false;  // validation reports a bad URL separately
    if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".ts.net")) return false;
    if (host.contains(':')) return !(host == "::1" || host.startsWith("fd7a:115c:a1e0:"));

    // Strict dotted IPv4: exactly four decimal parts, so "10.0.0.1.example.com" is a host name.
    const QStringList parts = host.split('.');
    int octet[4] = {0, 0, 0, 0};
    bool ipv4 = parts.size() == 4;
    for (int i = 0; ipv4 && i < 4; ++i) {
        ipv4 = !parts[i].isEmpty() && parts[i].size() <= 3;
        for (const QChar ch : parts[i]) ipv4 = ipv4 && ch >= '0' && ch <= '9';
        octet[i] = ipv4 ? parts[i].toInt() : 0;
        ipv4 = ipv4 && octet[i] <= 255;
    }
    if (!ipv4) return true;  // a public or unknown host name
    const int a = octet[0], b = octet[1];
    const bool trusted = a == 127 || a == 10 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168) ||
                         (a == 100 && b >= 64 && b <= 127);
    return !trusted;
}
