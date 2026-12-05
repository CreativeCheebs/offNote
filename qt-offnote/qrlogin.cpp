#include "qrlogin.h"

#include <QUrl>

namespace qrlogin {

QString buildSigninUri(const QString &serverUrl, const QString &pairingCode) {
    QString base = serverUrl.trimmed();
    while (base.endsWith('/')) base.chop(1);
    return QStringLiteral("offnote://signin?server=") + QString::fromLatin1(QUrl::toPercentEncoding(base, "!*'()")) +
           QStringLiteral("&code=") + QString::fromLatin1(QUrl::toPercentEncoding(pairingCode.trimmed(), "!*'()"));
}

}  // namespace qrlogin
