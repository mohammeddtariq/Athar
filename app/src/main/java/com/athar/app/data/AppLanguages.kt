package com.athar.app.data

/**
 * One language Athar ships UI strings for.
 *
 * This list is the single source of truth for the onboarding picker, the
 * settings picker and right-to-left handling. Adding a translation means
 * dropping `values-<code>/strings.xml` into `res/` and adding one entry here.
 */
data class AppLanguage(
    val code: String,
    val nativeName: String,
    val englishName: String,
    val isRtl: Boolean = false
)

object AppLanguages {

    /** Ordered by audience size, with Arabic and English first as the originals. */
    val all: List<AppLanguage> = listOf(
        AppLanguage("ar", "العربية", "Arabic", isRtl = true),
        AppLanguage("en", "English", "English"),
        AppLanguage("fr", "Français", "French"),
        AppLanguage("es", "Español", "Spanish"),
        AppLanguage("de", "Deutsch", "German"),
        AppLanguage("pt", "Português", "Portuguese"),
        AppLanguage("ru", "Русский", "Russian"),
        AppLanguage("tr", "Türkçe", "Turkish"),
        AppLanguage("id", "Bahasa Indonesia", "Indonesian"),
        AppLanguage("ms", "Bahasa Melayu", "Malay"),
        AppLanguage("ur", "اردو", "Urdu", isRtl = true),
        AppLanguage("fa", "فارسی", "Persian", isRtl = true),
        AppLanguage("bn", "বাংলা", "Bengali"),
        AppLanguage("hi", "हिन्दी", "Hindi"),
        AppLanguage("zh", "简体中文", "Chinese (Simplified)")
    )

    private val rtlCodes: Set<String> = all.filter { it.isRtl }.map { it.code }.toSet()

    fun isRtl(code: String): Boolean = code in rtlCodes

    fun byCode(code: String): AppLanguage? = all.firstOrNull { it.code == code }

    fun nativeName(code: String): String = byCode(code)?.nativeName ?: code
}
