package com.mytravel.widget

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class LoadedTripData(
    val trips: List<DayTrip>,
    val isCustomized: Boolean,
    val rawMarkdown: String
)

object TripRepository {
    private const val INTERNAL_FILE_NAME = "trip.md"
    private const val PREFS_NAME = "travel_repo_prefs"
    private const val KEY_IS_CUSTOMIZED = "is_customized"
    private const val INITIAL_DEFAULT_DAYS = 7

    fun load(context: Context): LoadedTripData {
        val internalFile = File(context.filesDir, INTERNAL_FILE_NAME)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        val markdown = if (internalFile.exists() && internalFile.length() > 0L) {
            internalFile.readText(Charsets.UTF_8)
        } else {
            val defaultTemplate = generateDefaultTemplateFromToday(INITIAL_DEFAULT_DAYS)
            internalFile.writeText(defaultTemplate, Charsets.UTF_8)
            prefs.edit().putBoolean(KEY_IS_CUSTOMIZED, false).apply()
            defaultTemplate
        }

        val isCustomized = prefs.getBoolean(KEY_IS_CUSTOMIZED, false)
        return LoadedTripData(
            trips = TripParser.parse(markdown),
            isCustomized = isCustomized,
            rawMarkdown = markdown
        )
    }

    fun saveImportedMarkdown(context: Context, content: String) {
        val internalFile = File(context.filesDir, INTERNAL_FILE_NAME)
        internalFile.writeText(content, Charsets.UTF_8)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_IS_CUSTOMIZED, true)
            .apply()
    }

    fun resetToDateRangeTemplate(
        context: Context,
        startUtcMillis: Long,
        endUtcMillis: Long
    ): LoadedTripData {
        val template = generateTemplateForDateRange(startUtcMillis, endUtcMillis)
        val internalFile = File(context.filesDir, INTERNAL_FILE_NAME)
        internalFile.writeText(template, Charsets.UTF_8)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_IS_CUSTOMIZED, false)
            .apply()
        return LoadedTripData(
            trips = TripParser.parse(template),
            isCustomized = false,
            rawMarkdown = template
        )
    }

    fun formatUtcDate(utcMillis: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return sdf.format(utcMillis)
    }

    fun countDaysInclusive(startUtcMillis: Long, endUtcMillis: Long): Int {
        val start = minOf(startUtcMillis, endUtcMillis)
        val end = maxOf(startUtcMillis, endUtcMillis)
        val millisPerDay = 24L * 60L * 60L * 1000L
        return ((end - start) / millisPerDay).toInt() + 1
    }

    fun generateTemplateForDateRange(startUtcMillis: Long, endUtcMillis: Long): String {
        val utc = TimeZone.getTimeZone("UTC")
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = utc
        }
        val cal = Calendar.getInstance(utc).apply {
            timeInMillis = minOf(startUtcMillis, endUtcMillis)
        }
        val totalDays = countDaysInclusive(startUtcMillis, endUtcMillis).coerceIn(1, 60)
        return buildTemplate(cal, sdf, totalDays)
    }

    private fun generateDefaultTemplateFromToday(days: Int): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val cal = Calendar.getInstance()
        return buildTemplate(cal, sdf, days)
    }

    private fun buildTemplate(cal: Calendar, sdf: SimpleDateFormat, totalDays: Int): String {
        val sb = StringBuilder()
        for (dayOffset in 0 until totalDays) {
            val dateStr = sdf.format(cal.time)
            if (dayOffset == 0) {
                sb.append("## $dateStr 城市名\n")
                sb.append("- **交通**: 填写航班/高铁车次与路线（如 G1234 08:30 上海虹桥站 → 杭州东站）\n")
                sb.append("- **住宿**: 填写酒店名称\n")
                sb.append("- **景点**:\n")
                sb.append("  - 10:00 填写上午景点名称\n")
                sb.append("  - 12:00 午餐：填写餐厅名称\n")
                sb.append("  - 14:30 填写下午景点名称\n")
                sb.append("- **备注**: 填写门票预约、行李或天气提醒\n")
            } else {
                sb.append("## $dateStr 城市名\n")
                sb.append("- **交通**: 填写当日交通方式与时间\n")
                sb.append("- **住宿**: 填写酒店名称\n")
                sb.append("- **景点**:\n")
                sb.append("  - 09:30 填写景点名称\n")
                sb.append("  - 12:00 午餐：填写餐厅名称\n")
                sb.append("- **备注**: 填写当日备注\n")
            }
            if (dayOffset < totalDays - 1) {
                sb.append("\n")
            }
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return sb.toString()
    }
}
