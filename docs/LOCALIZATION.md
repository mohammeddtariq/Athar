# Localization

Athar ships its interface in 15 languages. English
(`app/src/main/res/values/strings.xml`) is the source of truth; Arabic
(`values-ar`) is the original and is maintained by hand.

| Code | Language | Layout |
| --- | --- | --- |
| `ar` | العربية | RTL |
| `en` | English | LTR |
| `fr` | Français | LTR |
| `es` | Español | LTR |
| `de` | Deutsch | LTR |
| `pt` | Português | LTR |
| `ru` | Русский | LTR |
| `tr` | Türkçe | LTR |
| `id` | Bahasa Indonesia | LTR |
| `ms` | Bahasa Melayu | LTR |
| `ur` | اردو | RTL |
| `fa` | فارسی | RTL |
| `bn` | বাংলা | LTR |
| `hi` | हिन्दी | LTR |
| `zh` | 简体中文 | LTR |

## How a language is wired

1. `app/src/main/res/values-<code>/strings.xml` holds the translation.
2. `app/src/main/java/com/athar/app/data/AppLanguages.kt` lists the language so
   it appears in onboarding and settings. Add `isRtl = true` for right-to-left
   scripts.
3. `app/src/main/res/xml/locales_config.xml` exposes it to the Android 13+
   per-app language picker.
4. Missing keys fall back to English automatically, so a partial translation is
   safe to ship.

## Rules for translators

- Never change `%1$s`, `%2$s`, `%1$d`, `%3$s`, `%%` or `\n` — keep them exactly
  as they appear, and keep the same number of them.
- Escape apostrophes as `\'` and ampersands as `&amp;`.
- Keep brand and proper names: Athar, Al-Yaqut, Al-Amanah, Al-Furqan,
  Al Dirayah, Hisn al-Muslim, Thmanyah.
- Keep prayer names transliterated (Fajr, Dhuhr, Asr, Maghrib, Isha, Jumu'ah).
- Arabic script strings (`language_arabic`, `language_bismillah`,
  `onboarding_greeting_ar`, `app_name`) stay in Arabic in every file.
- Plurals must use the CLDR categories of the target language (Russian needs
  `one`/`few`/`many`/`other`; Chinese, Indonesian and Malay use `other` only).

## Crowdin

`crowdin.yml` is ready for [Crowdin](https://crowdin.com). Create a project with
English as the source language, add the target languages, then set
`CROWDIN_PROJECT_ID` and `CROWDIN_PERSONAL_TOKEN` and run `crowdin upload sources`
and `crowdin download`. Arabic is deliberately excluded so community edits never
overwrite the original text.

The translations currently in the repository were machine-seeded and should be
reviewed by native speakers before a stable release. Crowdin is the right place
for that review: it gives translators context, screenshots, glossary control and
pull requests back into this repo.

## Known limitation

A number of screens still keep their copy inline as
`if (isArabic) "…" else "…"` (mostly Al-Amanah, Al-Dirayah, announcements and
share cards). Those screens fall back to English for the new languages until
their copy is moved into `strings.xml`. The resource-backed interface — home,
settings, notifications, widgets, onboarding, Quran chrome, Duas and search —
is fully translated.
