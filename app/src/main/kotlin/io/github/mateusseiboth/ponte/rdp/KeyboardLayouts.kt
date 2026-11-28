package io.github.mateusseiboth.ponte.rdp

import android.content.Context
import java.util.Locale

/**
 * The Windows keyboard layout (KLID) the session starts with, from the device language. Scancodes are positions, so the
 * remote layout has to match the keys under the user's fingers.
 */
object KeyboardLayouts {
    private const val US = 0x00000409

    /** Full language tags first, then the language alone. */
    private val BY_TAG: Map<String, Int> = mapOf(
        "pt-BR" to 0x00000416, "pt-PT" to 0x00000816, "pt" to 0x00000816,
        "en-US" to US, "en-GB" to 0x00000809, "en-IE" to 0x00001809, "en-CA" to 0x00001009, "en" to US,
        "es-419" to 0x0000080A, "es-MX" to 0x0000080A, "es-AR" to 0x0000080A, "es" to 0x0000040A,
        "fr-CA" to 0x00001009, "fr-CH" to 0x0000100C, "fr-BE" to 0x0000080C, "fr" to 0x0000040C,
        "de-CH" to 0x00000807, "de" to 0x00000407, "it" to 0x00000410, "nl-BE" to 0x00000813, "nl" to 0x00020409,
        "da" to 0x00000406, "nb" to 0x00000414, "no" to 0x00000414, "sv" to 0x0000041D, "fi" to 0x0000040B,
        "pl" to 0x00000415, "cs" to 0x00000405, "sk" to 0x0000041B, "hu" to 0x0000040E, "ro" to 0x00000418,
        "ru" to 0x00000419, "uk" to 0x00000422, "tr" to 0x0000041F, "el" to 0x00000408, "he" to 0x0000040D,
        "ar" to 0x00000401, "ja" to 0x00000411, "ko" to 0x00000412, "zh-TW" to 0x00000404, "zh" to 0x00000804,
        "hr" to 0x0000041A, "sl" to 0x00000424, "et" to 0x00000425, "lv" to 0x00000426, "lt" to 0x00010427,
        "bg" to 0x00000402, "sr" to 0x0000081A, "is" to 0x0000040F,
    )

    /** Android does not tell apps the layout of a physical keyboard; the language decides. */
    fun current(context: Context): Int {
        val locales = context.resources.configuration.locales
        val tag = if (locales.isEmpty) Locale.getDefault().toLanguageTag() else locales[0].toLanguageTag()
        return forTag(tag)
    }

    fun forTag(tag: String): Int {
        val locale = Locale.forLanguageTag(tag)
        val candidates = listOf(
            "${locale.language}-${locale.country}",
            locale.language,
        )
        return candidates.firstNotNullOfOrNull { BY_TAG[it] } ?: US
    }
}
