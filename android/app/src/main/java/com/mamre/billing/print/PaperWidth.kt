package com.mamre.billing.print

import com.mamre.billing.data.repo.SettingsRepository

/** The paper roll, as the number of dots the print head has across it (8 dots per mm). */
enum class PaperWidth(val dots: Int, val label: String) {
    MM_80(576, "80 mm"),
    MM_58(384, "58 mm"),
    ;

    fun other(): PaperWidth = if (this == MM_80) MM_58 else MM_80

    companion object {
        /** The Owner's handheld takes 80 mm rolls; a missing or damaged setting means that. */
        fun of(stored: String?): PaperWidth = entries.firstOrNull { it.dots.toString() == stored } ?: MM_80
    }
}

private const val PAPER_DOTS = "paper_dots"

/** Keeps the paper width in the settings table under paper_dots (no schema change). */
class PaperWidthStore(private val settings: SettingsRepository) {
    suspend fun get(): PaperWidth = PaperWidth.of(settings.get(PAPER_DOTS))

    suspend fun set(width: PaperWidth) = settings.put(PAPER_DOTS, width.dots.toString())
}
