#include "appearance.h"
#include "config.h"

#include <QSettings>

namespace {
QString path() { return dataDir() + "/appearance.ini"; }
}

Appearance loadAppearance(const QString &theme) {
    QSettings prefs(path(), QSettings::IniFormat);
    Appearance a;
    a.theme = theme.isEmpty() ? prefs.value("theme", "dark").toString() : theme;
    if (!a.reading()) return {};
    prefs.beginGroup(a.theme);
    const int size = prefs.value("size").toInt();
    if (size == 18 || size == 21 || size == 24) a.noteSize = size;
    const int spacing = prefs.value("spacing").toInt();
    if (spacing == 140 || spacing == 170 || spacing == 200) a.spacing = spacing;
    a.serif = prefs.value("face") == "serif";
    a.strong = prefs.value("contrast") == "strong";
    return a;
}

bool saveAppearance(const Appearance &a) {
    if (!a.reading() && a.theme != "dark") return false;
    QSettings prefs(path(), QSettings::IniFormat);
    prefs.setValue("theme", a.theme);
    if (a.reading()) {
        prefs.beginGroup(a.theme);
        prefs.setValue("size", a.noteSize);
        prefs.setValue("spacing", a.spacing);
        prefs.setValue("face", a.serif ? "serif" : "sans");
        prefs.setValue("contrast", a.strong ? "strong" : "normal");
    }
    prefs.sync();
    return prefs.status() == QSettings::NoError;
}
