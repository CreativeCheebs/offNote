package com.offnote.shared.settings

enum class NoteSize(val id: String, val label: String, val sizeSp: Int) {
    Standard("standard", "Standard", 18),
    Large("large", "Large", 21),
    ExtraLarge("extra_large", "Extra large", 24);
}

enum class NoteSpacing(val id: String, val label: String, val multiplier: Float) {
    Compact("compact", "Compact", 1.4f),
    Relaxed("relaxed", "Relaxed", 1.7f),
    Wide("wide", "Wide", 2.0f);
}

enum class NoteTypeface(val id: String, val label: String) {
    SansSerif("sans_serif", "Sans serif"),
    Serif("serif", "Serif");
}

data class ReadingOptions(
    val size: NoteSize = NoteSize.Standard,
    val spacing: NoteSpacing = NoteSpacing.Relaxed,
    val typeface: NoteTypeface = NoteTypeface.SansSerif,
    val strongerContrast: Boolean = false,
) {
    companion object {
        fun fromStored(size: String?, spacing: String?, typeface: String?, strongerContrast: Boolean) =
            ReadingOptions(
                size = NoteSize.entries.firstOrNull { it.id == size } ?: NoteSize.Standard,
                spacing = NoteSpacing.entries.firstOrNull { it.id == spacing } ?: NoteSpacing.Relaxed,
                typeface = NoteTypeface.entries.firstOrNull { it.id == typeface } ?: NoteTypeface.SansSerif,
                strongerContrast = strongerContrast,
            )
    }
}
