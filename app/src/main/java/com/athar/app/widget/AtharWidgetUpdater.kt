package com.athar.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import com.athar.app.MainActivity
import com.athar.app.R
import com.athar.app.data.AppPreferences
import com.athar.app.data.AppPrefsSnapshot
import com.athar.app.data.CalcMethod
import com.athar.app.data.DayPrayers
import com.athar.app.data.HijriDateHelper
import com.athar.app.data.MadhabOption
import com.athar.app.data.NumberStylePreference
import com.athar.app.data.WidgetBgStyle
import com.athar.app.data.WidgetFontStyle
import com.athar.app.data.computeDayPrayers
import com.athar.app.data.fallbackDayPrayers
import com.athar.app.data.findNextPrayer
import com.athar.app.data.formatDigits
import com.athar.app.data.prayerDateToday
import com.athar.app.ui.theme.AtharPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object AtharWidgetUpdater {

    private val timeFmt = DateTimeFormatter.ofPattern("H:mm")

    suspend fun updateAllWidgetsSuspend(context: Context, overrideSnapshot: AppPrefsSnapshot? = null) {
        val appContext = context.applicationContext
        val appWidgetManager = AppWidgetManager.getInstance(appContext) ?: return
        val nextPrayerComponent = ComponentName(appContext, NextPrayerWidgetProvider::class.java)
        val wideComponent = ComponentName(appContext, PrayersWideWidgetProvider::class.java)

        val nextPrayerIds = appWidgetManager.getAppWidgetIds(nextPrayerComponent)
        val wideIds = appWidgetManager.getAppWidgetIds(wideComponent)

        if (nextPrayerIds.isEmpty() && wideIds.isEmpty()) return

        val snapshot = overrideSnapshot ?: AppPreferences(appContext).getPreferencesSnapshot()

        val day = if (snapshot.lat != null && snapshot.lng != null) {
            runCatching {
                computeDayPrayers(
                    snapshot.lat,
                    snapshot.lng,
                    date = LocalDate.now(),
                    method = CalcMethod.fromId(snapshot.methodId),
                    madhab = MadhabOption.fromId(snapshot.madhabId)
                )
            }.getOrNull() ?: fallbackDayPrayers()
        } else {
            fallbackDayPrayers()
        }

        val next = findNextPrayer(day)

        nextPrayerIds.forEach { widgetId ->
            renderNextPrayerWidget(appContext, appWidgetManager, widgetId, snapshot, day, next)
        }

        wideIds.forEach { widgetId ->
            renderPrayersWideWidget(appContext, appWidgetManager, widgetId, snapshot, day, next)
        }

        val requiresMinuteTick = (snapshot.widgetNumberStyle == NumberStylePreference.ARABIC_INDIC)
        scheduleNextAlarm(appContext, next.time, next.isTomorrow, requiresMinuteTick = requiresMinuteTick)
    }


    fun updateAllWidgets(context: Context, overrideSnapshot: AppPrefsSnapshot? = null) {
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            updateAllWidgetsSuspend(appContext, overrideSnapshot)
        }
    }

    fun renderImmediate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        widgetIds: IntArray,
        isWide: Boolean
    ) {
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            val prefs = AppPreferences(appContext)
            val snapshot = prefs.getPreferencesSnapshot()
            val isAr = (snapshot.widgetLanguage == "ar")
            val palette = snapshot.themeId.paletteFor(snapshot.accentTone)
            for (widgetId in widgetIds) {
                val layoutRes = if (isWide) {
                    if (isAr) R.layout.widget_prayers_wide_rtl else R.layout.widget_prayers_wide
                } else {
                    if (isAr) R.layout.widget_next_prayer_rtl else R.layout.widget_next_prayer
                }
                val views = RemoteViews(appContext.packageName, layoutRes)
                tintWidgetText(views, palette, wide = isWide)
                val options = appWidgetManager.getAppWidgetOptions(widgetId)
                if (isWide) {
                    val heightDp = options
                        .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 70)
                        .coerceAtLeast(45)
                    val scale = (heightDp / 70f).coerceIn(0.75f, 2f)
                    tintCountdownPill(appContext, views, palette, 62f * scale, 20f * scale)
                } else {
                    val heightDp = options
                        .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 150)
                        .coerceAtLeast(100)
                    val metrics = nextWidgetMetrics(
                        appContext,
                        heightDp,
                        snapshot.widgetNumberStyle
                    )
                    applyCountdownDirection(views, snapshot.widgetNumberStyle)
                    tintCountdownPill(
                        appContext,
                        views,
                        palette,
                        metrics.pillWidthDp.toFloat(),
                        metrics.pillHeightDp.toFloat()
                    )
                    applyNextWidgetTextSizes(views, metrics)
                    views.setViewVisibility(
                        R.id.widget_gregorian_date,
                        if (metrics.showGregorian) View.VISIBLE else View.GONE
                    )
                    views.setViewVisibility(
                        R.id.widget_prayer_sub,
                        if (metrics.showAdhanSub) View.VISIBLE else View.GONE
                    )
                }
                if (snapshot.widgetNumberStyle == NumberStylePreference.ARABIC_INDIC) {
                    views.setViewVisibility(R.id.widget_countdown_chrono, View.GONE)
                    views.setViewVisibility(R.id.widget_countdown_text, View.VISIBLE)
                    views.setTextViewText(R.id.widget_countdown_text, "٠٠:٠٠")
                } else {
                    views.setViewVisibility(R.id.widget_countdown_chrono, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_countdown_text, View.GONE)
                }
                setupClickIntent(appContext, views)
                runCatching {
                    appWidgetManager.updateAppWidget(widgetId, views)
                }
            }
        }
    }

    /** Everything the small capsule needs, derived from the size the launcher reports. */
    private data class NextWidgetMetrics(
        val nameSp: Float,
        val timeSp: Float,
        val subSp: Float,
        val dateSp: Float,
        val labelSp: Float,
        val locationSp: Float,
        val pillSp: Float,
        val pillWidthDp: Int,
        val pillHeightDp: Int,
        val showGregorian: Boolean,
        val showAdhanSub: Boolean
    )

    /**
     * Launchers report the cell they gave us, and that cell is a different size
     * on every OEM (One UI, ColorOS, Pixel…). Every type size is therefore a
     * multiple of one scale, so the capsule grows and shrinks with the widget
     * instead of being tuned for a single grid.
     */
    private fun nextWidgetMetrics(
        context: Context,
        heightDp: Int,
        numberStyle: NumberStylePreference
    ): NextWidgetMetrics {
        val scale = (heightDp / 155f).coerceIn(0.78f, 2.4f)
        val pillSp = 9.5f * scale
        val density = context.resources.displayMetrics.density
        // The capsule is measured against the exact countdown shape it will
        // hold: hours:minutes:seconds for Western digits, hours:minutes for
        // Arabic-Indic ones. That keeps the digits hugging the leading edge
        // instead of floating inside a capsule sized for another format.
        val sample = if (numberStyle == NumberStylePreference.ARABIC_INDIC) "٠٠:٠٠" else "0:00:00"
        val widestCountdownDp = runCatching {
            // The chronometer is drawn by the system face, so measure with it
            // and leave a little slack for wide digit variants.
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                textSize = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP,
                    pillSp,
                    context.resources.displayMetrics
                )
            }
            paint.measureText(sample) / density
        }.getOrDefault(38f)
        return NextWidgetMetrics(
            nameSp = 20.5f * scale,
            timeSp = 21.5f * scale,
            subSp = 9.25f * scale,
            dateSp = (8.75f * scale).coerceAtMost(14f),
            labelSp = 9.25f * scale,
            locationSp = 8.25f * scale,
            pillSp = pillSp,
            pillWidthDp = (widestCountdownDp + 16f).toInt().coerceIn(40, 160),
            pillHeightDp = (pillSp * 1.45f + 5f).toInt().coerceIn(16, 48),
            showGregorian = heightDp >= 185,
            showAdhanSub = heightDp >= 142
        )
    }

    /**
     * Pins the countdown capsule to the edge its digits read from: Western
     * digits begin at the far left, Arabic-Indic ones at the far right. The row
     * therefore follows the number style, not the interface language.
     */
    private fun applyCountdownDirection(views: RemoteViews, numberStyle: NumberStylePreference) {
        views.setInt(
            R.id.widget_countdown_row,
            "setLayoutDirection",
            if (numberStyle == NumberStylePreference.ARABIC_INDIC) {
                View.LAYOUT_DIRECTION_RTL
            } else {
                View.LAYOUT_DIRECTION_LTR
            }
        )
    }

    private fun applyNextWidgetTextSizes(views: RemoteViews, metrics: NextWidgetMetrics) {
        fun size(id: Int, sp: Float) =
            views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, sp)

        size(R.id.widget_label_next, metrics.labelSp)
        size(R.id.widget_remaining_label, metrics.labelSp)
        size(R.id.widget_hijri_date, metrics.dateSp)
        size(R.id.widget_gregorian_date, metrics.dateSp)
        size(R.id.widget_location_text, metrics.locationSp)
        size(R.id.widget_prayer_name, metrics.nameSp)
        size(R.id.widget_prayer_sub, metrics.subSp)
        size(R.id.widget_prayer_time, metrics.timeSp)
        size(R.id.widget_countdown_chrono, metrics.pillSp)
        size(R.id.widget_countdown_text, metrics.pillSp)
    }

    private fun renderNextPrayerWidget(
        context: Context,
        appWidgetManager: AppWidgetManager,
        widgetId: Int,
        snapshot: AppPrefsSnapshot,
        day: DayPrayers,
        next: com.athar.app.data.NextPrayer
    ) {
        val isAr = (snapshot.widgetLanguage == "ar")
        val palette = snapshot.themeId.paletteFor(snapshot.accentTone)
        val layoutRes = if (isAr) R.layout.widget_next_prayer_rtl else R.layout.widget_next_prayer
        val views = RemoteViews(context.packageName, layoutRes)

        // Dynamic background
        val options = appWidgetManager.getAppWidgetOptions(widgetId)
        val widthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 160).coerceAtLeast(110)
        val heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 150).coerceAtLeast(100)
        val metrics = nextWidgetMetrics(context, heightDp, snapshot.widgetNumberStyle)
        val bgBitmap = generateWidgetBackground(
            context,
            widthDp,
            heightDp,
            snapshot.widgetBgStyle,
            snapshot.widgetBlurIntensity,
            palette.cardSurface.toArgb(),
            palette.cardBorder.toArgb()
        )
        tintWidgetText(views, palette, wide = false)
        applyCountdownDirection(views, snapshot.widgetNumberStyle)
        tintCountdownPill(
            context,
            views,
            palette,
            metrics.pillWidthDp.toFloat(),
            metrics.pillHeightDp.toFloat()
        )
        applyNextWidgetTextSizes(views, metrics)
        if (bgBitmap != null) {
            views.setImageViewBitmap(R.id.widget_bg, bgBitmap)
        } else {
            views.setImageViewResource(R.id.widget_bg, R.drawable.bg_widget_theme_surface)
        }

        // Labels
        val nextLabel = if (isAr) "التالية" else "Next"
        val remainingLabel = if (isAr) "المتبقي" else "Left"
        views.setTextViewText(R.id.widget_label_next, nextLabel)
        views.setTextViewText(R.id.widget_remaining_label, remainingLabel)

        // Narrow widgets cannot fit both date lines and the adhan caption:
        // keep the Hijri date always, reveal the rest only when there is room.
        val showGregorian = metrics.showGregorian
        val showAdhanSub = metrics.showAdhanSub
        views.setViewVisibility(
            R.id.widget_gregorian_date,
            if (showGregorian) View.VISIBLE else View.GONE
        )
        views.setViewVisibility(
            R.id.widget_prayer_sub,
            if (showAdhanSub) View.VISIBLE else View.GONE
        )

        // Hijri date
        val targetDate = LocalDate.now().plusDays(if (next.isTomorrow) 1L else 0L)
        val hijriDateText = HijriDateHelper.formatHijriDateCompact(
            date = targetDate,
            isArabic = isAr,
            numberStyle = snapshot.widgetNumberStyle
        )
        views.setTextViewText(R.id.widget_hijri_date, hijriDateText)

        // Gregorian date
        val gregorianDateText = HijriDateHelper.formatGregorianDateCompact(
            date = targetDate,
            isArabic = isAr,
            numberStyle = snapshot.widgetNumberStyle
        )
        views.setTextViewText(R.id.widget_gregorian_date, gregorianDateText)

        // Location
        val locationText = snapshot.city ?: if (isAr) "موقعي" else "My Location"
        views.setTextViewText(R.id.widget_location_text, locationText)

        // Prayer name & Adhan
        val prayerName = getPrayerName(next.key, isAr)
        val adhanText = if (isAr) "أذان $prayerName" else "Adhan for $prayerName"
        views.setTextViewText(R.id.widget_prayer_sub, adhanText)

        // Prayer time
        val formattedTime = formatDigits(next.time.format(timeFmt), snapshot.widgetNumberStyle)

        // Typography: App Font bitmap rendering vs System Font
        if (snapshot.widgetFontStyle == WidgetFontStyle.APP_FONT) {
            val nameBmp = renderTextToBitmap(
                context = context,
                text = prayerName,
                fontResId = R.font.thmanyah_serif_display_bold,
                textSizeSp = metrics.nameSp,
                textColor = palette.textPrimary.toArgb(),
                maxWidthDp = widthDp - 20f
            )
            val timeBmp = renderTextToBitmap(
                context = context,
                text = formattedTime,
                fontResId = R.font.thmanyah_sans_bold,
                textSizeSp = metrics.timeSp,
                textColor = palette.primaryLight.toArgb(),
                maxWidthDp = widthDp - 20f
            )

            if (nameBmp != null) {
                views.setViewVisibility(R.id.widget_prayer_name, View.GONE)
                views.setImageViewBitmap(R.id.widget_prayer_name_image, nameBmp)
                views.setViewVisibility(R.id.widget_prayer_name_image, View.VISIBLE)
            } else {
                views.setTextViewText(R.id.widget_prayer_name, prayerName)
                views.setViewVisibility(R.id.widget_prayer_name, View.VISIBLE)
                views.setViewVisibility(R.id.widget_prayer_name_image, View.GONE)
            }

            if (timeBmp != null) {
                views.setViewVisibility(R.id.widget_prayer_time, View.GONE)
                views.setImageViewBitmap(R.id.widget_prayer_time_image, timeBmp)
                views.setViewVisibility(R.id.widget_prayer_time_image, View.VISIBLE)
            } else {
                views.setTextViewText(R.id.widget_prayer_time, formattedTime)
                views.setViewVisibility(R.id.widget_prayer_time, View.VISIBLE)
                views.setViewVisibility(R.id.widget_prayer_time_image, View.GONE)
            }
        } else {
            views.setTextViewText(R.id.widget_prayer_name, prayerName)
            views.setViewVisibility(R.id.widget_prayer_name, View.VISIBLE)
            views.setViewVisibility(R.id.widget_prayer_name_image, View.GONE)

            views.setTextViewText(R.id.widget_prayer_time, formattedTime)
            views.setViewVisibility(R.id.widget_prayer_time, View.VISIBLE)
            views.setViewVisibility(R.id.widget_prayer_time_image, View.GONE)
        }

        // Live Countdown via Chronometer (or localized TextView for Arabic numerals)
        setupCountdown(
            views = views,
            chronoId = R.id.widget_countdown_chrono,
            textId = R.id.widget_countdown_text,
            targetTime = next.time,
            isTomorrow = next.isTomorrow,
            numberStyle = snapshot.widgetNumberStyle
        )

        // Tap to open app
        setupClickIntent(context, views)

        appWidgetManager.updateAppWidget(widgetId, views)
    }

    private fun renderPrayersWideWidget(
        context: Context,
        appWidgetManager: AppWidgetManager,
        widgetId: Int,
        snapshot: AppPrefsSnapshot,
        day: DayPrayers,
        next: com.athar.app.data.NextPrayer
    ) {
        val isAr = (snapshot.widgetLanguage == "ar")
        val palette = snapshot.themeId.paletteFor(snapshot.accentTone)
        val layoutRes = if (isAr) R.layout.widget_prayers_wide_rtl else R.layout.widget_prayers_wide
        val views = RemoteViews(context.packageName, layoutRes)

        // Dynamic background
        val options = appWidgetManager.getAppWidgetOptions(widgetId)
        val widthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 300).coerceAtLeast(140)
        val heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 80).coerceAtLeast(45)
        val bgBitmap = generateWidgetBackground(
            context,
            widthDp,
            heightDp,
            snapshot.widgetBgStyle,
            snapshot.widgetBlurIntensity,
            palette.cardSurface.toArgb(),
            palette.cardBorder.toArgb()
        )
        tintWidgetText(views, palette, wide = true)
        val wideScale = (heightDp / 70f).coerceIn(0.75f, 2f)
        tintCountdownPill(context, views, palette, 62f * wideScale, 20f * wideScale)
        if (bgBitmap != null) {
            views.setImageViewBitmap(R.id.widget_bg, bgBitmap)
        } else {
            views.setImageViewResource(R.id.widget_bg, R.drawable.bg_widget_theme_surface)
        }

        // Next prayer summary
        val nextName = getPrayerName(next.key, isAr)
        val nextFormattedTime = formatDigits(next.time.format(timeFmt), snapshot.widgetNumberStyle)

        if (snapshot.widgetFontStyle == WidgetFontStyle.APP_FONT) {
            val nameBmp = renderTextToBitmap(
                context = context,
                text = nextName,
                fontResId = R.font.thmanyah_serif_display_bold,
                textSizeSp = 14f,
                textColor = palette.textPrimary.toArgb()
            )
            val timeBmp = renderTextToBitmap(
                context = context,
                text = nextFormattedTime,
                fontResId = R.font.thmanyah_sans_bold,
                textSizeSp = 14f,
                textColor = palette.primaryLight.toArgb()
            )

            if (nameBmp != null) {
                views.setViewVisibility(R.id.widget_next_name, View.GONE)
                views.setImageViewBitmap(R.id.widget_next_name_image, nameBmp)
                views.setViewVisibility(R.id.widget_next_name_image, View.VISIBLE)
            } else {
                views.setTextViewText(R.id.widget_next_name, nextName)
                views.setViewVisibility(R.id.widget_next_name, View.VISIBLE)
                views.setViewVisibility(R.id.widget_next_name_image, View.GONE)
            }

            if (timeBmp != null) {
                views.setViewVisibility(R.id.widget_next_time, View.GONE)
                views.setImageViewBitmap(R.id.widget_next_time_image, timeBmp)
                views.setViewVisibility(R.id.widget_next_time_image, View.VISIBLE)
            } else {
                views.setTextViewText(R.id.widget_next_time, nextFormattedTime)
                views.setViewVisibility(R.id.widget_next_time, View.VISIBLE)
                views.setViewVisibility(R.id.widget_next_time_image, View.GONE)
            }
        } else {
            views.setTextViewText(R.id.widget_next_name, nextName)
            views.setViewVisibility(R.id.widget_next_name, View.VISIBLE)
            views.setViewVisibility(R.id.widget_next_name_image, View.GONE)

            views.setTextViewText(R.id.widget_next_time, nextFormattedTime)
            views.setViewVisibility(R.id.widget_next_time, View.VISIBLE)
            views.setViewVisibility(R.id.widget_next_time_image, View.GONE)
        }

        val locationText = snapshot.city ?: if (isAr) "موقعي" else "My Location"
        views.setTextViewText(R.id.widget_next_location, locationText)

        // Hijri date
        val targetDate = LocalDate.now().plusDays(if (next.isTomorrow) 1L else 0L)
        val hijriDateText = HijriDateHelper.formatHijriDateCompact(
            date = targetDate,
            isArabic = isAr,
            numberStyle = snapshot.widgetNumberStyle
        )
        views.setTextViewText(R.id.widget_hijri_date, hijriDateText)

        // Gregorian date
        val gregorianDateText = HijriDateHelper.formatGregorianDateCompact(
            date = targetDate,
            isArabic = isAr,
            numberStyle = snapshot.widgetNumberStyle
        )
        views.setTextViewText(R.id.widget_gregorian_date, gregorianDateText)

        // A single-row strip cannot fit the full hero column: keep the next
        // prayer, its Hijri date and the countdown, and reveal the rest when
        // the widget is resized taller.
        val showWideDetails = heightDp >= 90
        views.setViewVisibility(
            R.id.widget_next_location,
            if (showWideDetails) View.VISIBLE else View.GONE
        )
        views.setViewVisibility(
            R.id.widget_gregorian_date,
            if (showWideDetails) View.VISIBLE else View.GONE
        )

        // Live Countdown via Chronometer (or localized TextView for Arabic numerals)
        setupCountdown(
            views = views,
            chronoId = R.id.widget_countdown_chrono,
            textId = R.id.widget_countdown_text,
            targetTime = next.time,
            isTomorrow = next.isTomorrow,
            numberStyle = snapshot.widgetNumberStyle
        )

        // All prayers row configuration
        val prayerRows = listOf(
            Triple("fajr", R.id.widget_item_fajr, Pair(R.id.widget_name_fajr, R.id.widget_time_fajr)),
            Triple("sunrise", R.id.widget_item_sunrise, Pair(R.id.widget_name_sunrise, R.id.widget_time_sunrise)),
            Triple("dhuhr", R.id.widget_item_dhuhr, Pair(R.id.widget_name_dhuhr, R.id.widget_time_dhuhr)),
            Triple("asr", R.id.widget_item_asr, Pair(R.id.widget_name_asr, R.id.widget_time_asr)),
            Triple("maghrib", R.id.widget_item_maghrib, Pair(R.id.widget_name_maghrib, R.id.widget_time_maghrib)),
            Triple("isha", R.id.widget_item_isha, Pair(R.id.widget_name_isha, R.id.widget_time_isha))
        )

        for ((key, containerId, textIds) in prayerRows) {
            val isNext = (next.key == key)
            val pName = getPrayerName(key, isAr)
            val pTime = when (key) {
                "fajr" -> day.fajr
                "sunrise" -> day.sunrise
                "dhuhr" -> day.dhuhr
                "asr" -> day.asr
                "maghrib" -> day.maghrib
                else -> day.isha
            }
            val formatted = formatDigits(pTime.format(timeFmt), snapshot.widgetNumberStyle)

            views.setTextViewText(textIds.first, pName)
            views.setTextViewText(textIds.second, formatted)

            if (isNext) {
                views.setInt(containerId, "setBackgroundColor", palette.primarySubtle.toArgb())
                views.setTextColor(textIds.first, palette.primaryLight.toArgb())
                views.setTextColor(textIds.second, palette.textPrimary.toArgb())
            } else {
                views.setInt(containerId, "setBackgroundColor", android.graphics.Color.TRANSPARENT)
                views.setTextColor(textIds.first, palette.textSecondary.toArgb())
                views.setTextColor(textIds.second, palette.textPrimary.toArgb())
            }
        }

        // Tap to open app
        setupClickIntent(context, views)

        appWidgetManager.updateAppWidget(widgetId, views)
    }

    private fun setupCountdown(
        views: RemoteViews,
        chronoId: Int,
        textId: Int,
        targetTime: LocalTime,
        isTomorrow: Boolean,
        numberStyle: NumberStylePreference
    ) {
        val targetDate = prayerDateToday(targetTime, isTomorrow)
        val diffMillis = targetDate.time - System.currentTimeMillis()

        if (numberStyle == NumberStylePreference.ARABIC_INDIC) {
            views.setViewVisibility(chronoId, View.GONE)
            views.setViewVisibility(textId, View.VISIBLE)
            val totalSeconds = (diffMillis / 1000L).coerceAtLeast(0L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val formatted = String.format(Locale.ROOT, "%02d:%02d", hours, minutes)
            val localizedText = formatDigits(formatted, numberStyle)
            views.setTextViewText(textId, localizedText)
        } else {
            views.setViewVisibility(textId, View.GONE)
            views.setViewVisibility(chronoId, View.VISIBLE)
            if (diffMillis > 0) {
                val base = SystemClock.elapsedRealtime() + diffMillis
                views.setChronometerCountDown(chronoId, true)
                views.setChronometer(chronoId, base, null, true)
            } else {
                views.setChronometerCountDown(chronoId, false)
                views.setChronometer(chronoId, SystemClock.elapsedRealtime(), "00:00", false)
            }
        }
    }


    private fun setupClickIntent(context: Context, views: RemoteViews) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

        val settingsIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_widget_settings", true)
        }
        val settingsPending = PendingIntent.getActivity(
            context,
            1,
            settingsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_btn_settings, settingsPending)
    }

    private fun scheduleNextAlarm(
        context: Context,
        nextTime: LocalTime,
        isTomorrow: Boolean,
        requiresMinuteTick: Boolean = false
    ) {
        val targetDate = prayerDateToday(nextTime, isTomorrow)
        val prayerTimeMillis = targetDate.time + 1000 // 1 second after prayer time
        val now = System.currentTimeMillis()

        val triggerAtMillis = if (requiresMinuteTick && prayerTimeMillis > now) {
            val nextMinute = ((now / 60000L) + 1L) * 60000L
            minOf(nextMinute, prayerTimeMillis)
        } else {
            prayerTimeMillis
        }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, WidgetAlarmReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            9191,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        } catch (_: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
    }

    private fun getPrayerName(key: String, isAr: Boolean): String {
        val isFriday = LocalDate.now().dayOfWeek == DayOfWeek.FRIDAY
        return when (key) {
            "fajr" -> if (isAr) "الفجر" else "Fajr"
            "sunrise" -> if (isAr) "الشروق" else "Sunrise"
            "dhuhr" -> if (isFriday) {
                if (isAr) "الجمعة" else "Jumu'ah"
            } else {
                if (isAr) "الظهر" else "Dhuhr"
            }
            "asr" -> if (isAr) "العصر" else "Asr"
            "maghrib" -> if (isAr) "المغرب" else "Maghrib"
            "isha" -> if (isAr) "العشاء" else "Isha"
            else -> key
        }
    }

    /**
     * Repaints every text slot in the widget from the active palette, so the
     * widget follows the same theme as the app instead of the layout defaults.
     */
    private fun tintWidgetText(views: RemoteViews, palette: AtharPalette, wide: Boolean) {
        val muted = palette.textSecondary.toArgb()
        val strong = palette.textPrimary.toArgb()
        val accent = palette.primaryLight.toArgb()

        if (wide) {
            listOf(
                R.id.widget_hijri_date,
                R.id.widget_gregorian_date,
                R.id.widget_next_location
            ).forEach { views.setTextColor(it, muted) }
            views.setTextColor(R.id.widget_next_name, strong)
            views.setTextColor(R.id.widget_next_time, accent)
        } else {
            listOf(
                R.id.widget_hijri_date,
                R.id.widget_gregorian_date,
                R.id.widget_location_text,
                R.id.widget_prayer_sub
            ).forEach { views.setTextColor(it, muted) }
            views.setTextColor(R.id.widget_label_next, accent)
            views.setTextColor(R.id.widget_remaining_label, accent)
            views.setTextColor(R.id.widget_prayer_name, strong)
            views.setTextColor(R.id.widget_prayer_time, accent)
        }
        views.setTextColor(R.id.widget_countdown_chrono, accent)
        views.setTextColor(R.id.widget_countdown_text, accent)
        views.setInt(R.id.widget_btn_settings, "setColorFilter", palette.primaryMuted.toArgb())
    }

    /**
     * Paints the countdown capsule from the palette instead of the XML default.
     *
     * The bitmap is generated at the exact size the capsule should occupy: an
     * ImageView sizes itself to its drawable, so a fixed 120×44 bitmap would
     * claim that much room in every launcher grid and squeeze the caption
     * beside it down to an ellipsis.
     */
    private fun tintCountdownPill(
        context: Context,
        views: RemoteViews,
        palette: AtharPalette,
        widthDp: Float,
        heightDp: Float
    ) {
        val bitmap = runCatching {
            val density = context.resources.displayMetrics.density
            val width = (widthDp * density).toInt().coerceAtLeast(1)
            val height = (heightDp * density).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.primary.copy(alpha = 0.20f).toArgb()
                style = Paint.Style.FILL
            }
            val radius = height / 2f
            canvas.drawRoundRect(
                RectF(0f, 0f, width.toFloat(), height.toFloat()),
                radius,
                radius,
                paint
            )
            bitmap
        }.getOrNull()

        if (bitmap != null) {
            views.setImageViewBitmap(R.id.widget_countdown_pill, bitmap)
        } else {
            views.setImageViewResource(
                R.id.widget_countdown_pill,
                R.drawable.bg_widget_countdown_pill_neutral
            )
        }
    }

    fun generateWidgetBackground(
        context: Context,
        widthDp: Int,
        heightDp: Int,
        bgStyle: WidgetBgStyle,
        blurIntensity: Int,
        background: Int,
        border: Int
    ): Bitmap? {
        return runCatching {
            val density = context.resources.displayMetrics.density
            val w = (widthDp * density).toInt().coerceIn(100, 1920)
            val h = (heightDp * density).toInt().coerceIn(60, 1080)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val cornerRadius = 22f * density

            val rect = RectF(1.5f * density, 1.5f * density, w - 1.5f * density, h - 1.5f * density)

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                when (bgStyle) {
                    WidgetBgStyle.THEME -> {
                        color = background
                    }
                    WidgetBgStyle.TRANSLUCENT -> {
                        val alpha = ((blurIntensity / 100f) * 235).toInt().coerceIn(30, 240)
                        color = android.graphics.Color.argb(
                            alpha,
                            android.graphics.Color.red(background),
                            android.graphics.Color.green(background),
                            android.graphics.Color.blue(background)
                        )
                    }
                }
            }
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, bgPaint)

            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.2f * density
                when (bgStyle) {
                    WidgetBgStyle.THEME -> {
                        color = border
                    }
                    WidgetBgStyle.TRANSLUCENT -> {
                        val strokeAlpha = (((blurIntensity / 100f) * 55) + 20).toInt().coerceIn(25, 95)
                        color = android.graphics.Color.argb(strokeAlpha, 255, 255, 255)
                    }
                }
            }
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, strokePaint)

            bitmap
        }.getOrNull()
    }

    fun renderTextToBitmap(
        context: Context,
        text: String,
        fontResId: Int,
        textSizeSp: Float,
        textColor: Int,
        maxWidthDp: Float? = null
    ): Bitmap? {
        return runCatching {
            val displayMetrics = context.resources.displayMetrics
            val typeface = ResourcesCompat.getFont(context, fontResId) ?: return null
            var pxSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                textSizeSp,
                displayMetrics
            )
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface
                this.textSize = pxSize
                this.color = textColor
            }
            val pad = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                2f,
                displayMetrics
            ).toInt()
            // A long name or a wide time must never spill past the capsule, so
            // the glyphs shrink to the width the launcher actually gave us.
            if (maxWidthDp != null) {
                val limit = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    maxWidthDp,
                    displayMetrics
                ) - pad * 2
                val measured = paint.measureText(text)
                if (measured > limit && measured > 0f) {
                    pxSize *= (limit / measured).coerceAtLeast(0.5f)
                    paint.textSize = pxSize
                }
            }
            val fontMetrics = paint.fontMetrics
            val textWidth = paint.measureText(text)
            val width = (textWidth + pad * 2).toInt().coerceAtLeast(1)
            val height = ((fontMetrics.descent - fontMetrics.ascent) + pad * 2).toInt().coerceAtLeast(1)

            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val y = -fontMetrics.ascent + pad
            val x = pad.toFloat()
            canvas.drawText(text, x, y, paint)
            bitmap
        }.getOrNull()
    }
}
