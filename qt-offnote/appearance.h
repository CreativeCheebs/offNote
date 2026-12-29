#pragma once
#include <QString>

// Local presentation only. These values never enter config.yaml or account sync.
struct Appearance {
    QString theme = "dark";
    int noteSize = 18;
    int spacing = 170;  // percent of the font size
    bool serif = false;
    bool strong = false;

    bool reading() const { return theme == "paper" || theme == "sage" || theme == "night"; }
};

// With no argument, restore the active theme. Passing a name loads that
// theme's last reading options without changing the active selection.
Appearance loadAppearance(const QString &theme = {});
bool saveAppearance(const Appearance &appearance);
