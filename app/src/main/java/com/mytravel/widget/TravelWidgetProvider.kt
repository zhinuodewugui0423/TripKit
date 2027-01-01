package com.mytravel.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

open class TravelWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val trips = TripRepository.load(context).trips
        PlatformQueryScheduler.scheduleTodayPlatformQueries(context, trips)
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(
                context = context,
                appWidgetManager = appWidgetManager,
                appWidgetId = appWidgetId,
                providerClass = this::class.java,
                useSavedIndex = false
            )
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateAppWidget(
            context = context,
            appWidgetManager = appWidgetManager,
            appWidgetId = appWidgetId,
            providerClass = this::class.java,
            useSavedIndex = true
        )
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_PREV_DAY, ACTION_NEXT_DAY, ACTION_REFRESH -> {
                val appWidgetId = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return

                val appWidgetManager = AppWidgetManager.getInstance(context)
                val trips = TripRepository.load(context).trips

                if (intent.action == ACTION_REFRESH) {
                    clearSavedIndex(context, appWidgetId)
                    updateAppWidget(
                        context = context,
                        appWidgetManager = appWidgetManager,
                        appWidgetId = appWidgetId,
                        providerClass = this::class.java,
                        useSavedIndex = false
                    )
                } else if (trips.isNotEmpty()) {
                    val currentIndex = resolveIndex(context, appWidgetId, trips, useSavedIndex = true)
                    val delta = if (intent.action == ACTION_PREV_DAY) -1 else 1
                    val nextIndex = (currentIndex + delta).coerceIn(0, trips.lastIndex)
                    saveIndex(context, appWidgetId, nextIndex)
                    updateAppWidget(
                        context = context,
                        appWidgetManager = appWidgetManager,
                        appWidgetId = appWidgetId,
                        providerClass = this::class.java,
                        useSavedIndex = true
                    )
                }
            }
            else -> super.onReceive(context, intent)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (appWidgetId in appWidgetIds) {
            clearSavedIndex(context, appWidgetId)
        }
    }

    companion object {
        private const val PREFS_NAME = "travel_widget_prefs"
        private const val KEY_INDEX_PREFIX = "selected_index_"

        const val ACTION_PREV_DAY = "com.mytravel.widget.ACTION_PREV_DAY"
        const val ACTION_NEXT_DAY = "com.mytravel.widget.ACTION_NEXT_DAY"
        const val ACTION_REFRESH = "com.mytravel.widget.ACTION_REFRESH"

        fun refreshAllWidgets(context: Context) {
            val providers = listOf(
                TravelWidgetProvider::class.java,
                TravelWidgetLargeProvider::class.java
            )
            val appWidgetManager = AppWidgetManager.getInstance(context)
            for (providerClass in providers) {
                val componentName = ComponentName(context, providerClass)
                val appWidgetIds = appWidgetManager.getAppWidgetIds(componentName)
                if (appWidgetIds.isEmpty()) continue
                for (id in appWidgetIds) {
                    clearSavedIndex(context, id)
                }
                val updateIntent = Intent(context, providerClass).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, appWidgetIds)
                }
                context.sendBroadcast(updateIntent)
            }
        }

        fun refreshAllWidgetsPreserveDay(context: Context) {
            val providers = listOf(
                TravelWidgetProvider::class.java,
                TravelWidgetLargeProvider::class.java
            )
            val appWidgetManager = AppWidgetManager.getInstance(context)
            for (providerClass in providers) {
                val componentName = ComponentName(context, providerClass)
                val appWidgetIds = appWidgetManager.getAppWidgetIds(componentName)
                if (appWidgetIds.isEmpty()) continue
                for (id in appWidgetIds) {
                    updateAppWidget(
                        context = context,
                        appWidgetManager = appWidgetManager,
                        appWidgetId = id,
                        providerClass = providerClass,
                        useSavedIndex = true
                    )
                }
            }
        }

        private fun getTodayDateString(): String {
            return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        }

        private fun saveIndex(context: Context, appWidgetId: Int, index: Int) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_INDEX_PREFIX + appWidgetId, index)
                .apply()
        }

        private fun clearSavedIndex(context: Context, appWidgetId: Int) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_INDEX_PREFIX + appWidgetId)
                .apply()
        }

        private fun resolveIndex(
            context: Context,
            appWidgetId: Int,
            trips: List<DayTrip>,
            useSavedIndex: Boolean
        ): Int {
            if (trips.isEmpty()) return 0
            if (useSavedIndex) {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val saved = prefs.getInt(KEY_INDEX_PREFIX + appWidgetId, -1)
                if (saved in trips.indices) return saved
            }
            val today = getTodayDateString()
            val todayIndex = trips.indexOfFirst { it.date == today }
            return if (todayIndex >= 0) todayIndex else 0
        }

        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            providerClass: Class<out TravelWidgetProvider>,
            useSavedIndex: Boolean
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_travel)
            val trips = TripRepository.load(context).trips

            views.setOnClickPendingIntent(
                R.id.btn_prev,
                buildActionPendingIntent(context, appWidgetId, providerClass, ACTION_PREV_DAY, 1)
            )
            views.setOnClickPendingIntent(
                R.id.btn_next,
                buildActionPendingIntent(context, appWidgetId, providerClass, ACTION_NEXT_DAY, 2)
            )
            views.setOnClickPendingIntent(
                R.id.header_date_area,
                buildActionPendingIntent(context, appWidgetId, providerClass, ACTION_REFRESH, 3)
            )

            val activeColor = ContextCompat.getColor(context, R.color.text_primary)
            val disabledColor = ContextCompat.getColor(context, R.color.text_arrow_disabled)

            if (trips.isEmpty()) {
                views.setOnClickPendingIntent(
                    R.id.widget_body,
                    buildOpenAppPendingIntent(context, appWidgetId, 0, "")
                )
                views.setTextViewText(R.id.tv_date_city, "TripKit")
                views.setTextViewText(R.id.tv_badge, "未加载行程  ↻")
                views.setViewVisibility(R.id.tv_empty, View.VISIBLE)
                views.setViewVisibility(R.id.row_transport, View.GONE)
                views.setViewVisibility(R.id.row_hotel, View.GONE)
                views.setViewVisibility(R.id.row_spots, View.GONE)
                views.setViewVisibility(R.id.row_note, View.GONE)
                views.setViewVisibility(R.id.widget_bottom_actions, View.GONE)
                views.setTextColor(R.id.btn_prev, disabledColor)
                views.setTextColor(R.id.btn_next, disabledColor)
                appWidgetManager.updateAppWidget(appWidgetId, views)
                return
            }

            val today = getTodayDateString()
            val todayIndex = trips.indexOfFirst { it.date == today }
            val index = resolveIndex(context, appWidgetId, trips, useSavedIndex)
            val day = trips[index]

            views.setOnClickPendingIntent(
                R.id.widget_body,
                buildOpenAppPendingIntent(context, appWidgetId, index, day.date)
            )

            val title = if (day.city.isNotEmpty()) "${day.date} ${day.city}" else day.date
            views.setTextViewText(R.id.tv_date_city, title)

            val badgeText = when {
                todayIndex < 0 -> "行程预览 · ${index + 1}/${trips.size}  ↻"
                index == todayIndex -> "今日行程 · ${index + 1}/${trips.size}  ↻"
                else -> "第 ${index + 1}/${trips.size} 天 · 点此回今天 ↻"
            }
            views.setTextViewText(R.id.tv_badge, badgeText)

            views.setTextColor(R.id.btn_prev, if (index > 0) activeColor else disabledColor)
            views.setTextColor(R.id.btn_next, if (index < trips.lastIndex) activeColor else disabledColor)
            views.setViewVisibility(R.id.tv_empty, View.GONE)

            // Transport with subtle reassurance hint when past trains are auto-hidden
            if (day.transport.isNotEmpty()) {
                val now = Calendar.getInstance()
                val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
                val isToday = (day.date == today)
                val allLines = day.transport.lines().map { it.trim() }.filter { it.isNotEmpty() }
                val transportLines = TripParser.selectWidgetTransportLines(
                    transport = day.transport,
                    isToday = isToday,
                    nowMinutes = nowMinutes,
                    maxCount = 4
                )
                if (transportLines.isNotEmpty()) {
                    views.setViewVisibility(R.id.row_transport, View.VISIBLE)
                    if (isToday && allLines.size > 1) {
                        val passedCount = allLines.count { line ->
                            val endMin = TripParser.extractTransportEndMinutes(line)
                            endMin != null && endMin < nowMinutes
                        }
                        if (passedCount in 1 until allLines.size) {
                            views.setViewVisibility(R.id.tv_transport_hint, View.VISIBLE)
                            views.setTextViewText(R.id.tv_transport_hint, "已自动隐藏 $passedCount 班已过车次")
                        } else if (passedCount == allLines.size) {
                            views.setViewVisibility(R.id.tv_transport_hint, View.VISIBLE)
                            views.setTextViewText(R.id.tv_transport_hint, "今日车次均已过时间，保留末段")
                        } else {
                            views.setViewVisibility(R.id.tv_transport_hint, View.GONE)
                        }
                    } else {
                        views.setViewVisibility(R.id.tv_transport_hint, View.GONE)
                    }

                    val decoratedLines = transportLines.map { line ->
                        val leg = TripParser.parseTransportLeg(line)
                        val platform = PlatformCache.getPlatformLabel(context, day.date, leg)
                        if (platform != null) "[$platform] $line" else line
                    }
                    val transportDisplay = if (decoratedLines.size > 1) {
                        decoratedLines.joinToString("\n") { "• $it" }
                    } else {
                        decoratedLines.first()
                    }
                    views.setTextViewText(R.id.tv_transport, transportDisplay)
                } else {
                    views.setViewVisibility(R.id.row_transport, View.GONE)
                }
            } else {
                views.setViewVisibility(R.id.row_transport, View.GONE)
            }

            if (day.hotel.isNotEmpty()) {
                views.setViewVisibility(R.id.row_hotel, View.VISIBLE)
                views.setTextViewText(R.id.tv_hotel, day.hotel)
            } else {
                views.setViewVisibility(R.id.row_hotel, View.GONE)
            }

            if (day.spots.isNotEmpty()) {
                views.setViewVisibility(R.id.row_spots, View.VISIBLE)
                views.setTextViewText(R.id.tv_spots, day.spots.joinToString("\n") { "• $it" })
            } else {
                views.setViewVisibility(R.id.row_spots, View.GONE)
            }

            if (day.note.isNotEmpty()) {
                views.setViewVisibility(R.id.row_note, View.VISIBLE)
                views.setTextViewText(R.id.tv_note, day.note)
            } else {
                views.setViewVisibility(R.id.row_note, View.GONE)
            }

            // Bottom quick action buttons ([去导航] & [查站台])
            views.setViewVisibility(R.id.widget_bottom_actions, View.VISIBLE)
            val nowForNav = Calendar.getInstance()
            val nowMinForNav = nowForNav.get(Calendar.HOUR_OF_DAY) * 60 + nowForNav.get(Calendar.MINUTE)
            val primaryNavTarget = TripParser.resolveWidgetPrimaryNavTarget(
                day = day,
                isToday = (day.date == today),
                nowMinutes = nowMinForNav
            )
            views.setOnClickPendingIntent(
                R.id.btn_widget_nav,
                buildWidgetQuickActionIntent(
                    context = context,
                    appWidgetId = appWidgetId,
                    mode = WidgetPlatformPickerActivity.MODE_NAV,
                    dayIndex = index,
                    dayDate = day.date,
                    navTarget = primaryNavTarget,
                    codeOffset = 5
                )
            )
            views.setOnClickPendingIntent(
                R.id.btn_widget_platform,
                buildWidgetQuickActionIntent(
                    context = context,
                    appWidgetId = appWidgetId,
                    mode = WidgetPlatformPickerActivity.MODE_PLATFORM,
                    dayIndex = index,
                    dayDate = day.date,
                    navTarget = null,
                    codeOffset = 6
                )
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun buildActionPendingIntent(
            context: Context,
            appWidgetId: Int,
            providerClass: Class<out TravelWidgetProvider>,
            actionName: String,
            codeOffset: Int
        ): PendingIntent {
            val intent = Intent(context, providerClass).apply {
                action = actionName
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            return PendingIntent.getBroadcast(
                context,
                appWidgetId * 10 + codeOffset,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildOpenAppPendingIntent(
            context: Context,
            appWidgetId: Int,
            dayIndex: Int,
            dayDate: String
        ): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_DAY_INDEX, dayIndex)
                putExtra(MainActivity.EXTRA_DAY_DATE, dayDate)
            }
            return PendingIntent.getActivity(
                context,
                appWidgetId * 10 + 4,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildWidgetQuickActionIntent(
            context: Context,
            appWidgetId: Int,
            mode: String,
            dayIndex: Int,
            dayDate: String,
            navTarget: String?,
            codeOffset: Int
        ): PendingIntent {
            val intent = Intent(context, WidgetPlatformPickerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(WidgetPlatformPickerActivity.EXTRA_MODE, mode)
                putExtra(WidgetPlatformPickerActivity.EXTRA_DAY_INDEX, dayIndex)
                putExtra(WidgetPlatformPickerActivity.EXTRA_DAY_DATE, dayDate)
                if (!navTarget.isNullOrEmpty()) {
                    putExtra(WidgetPlatformPickerActivity.EXTRA_NAV_TARGET, navTarget)
                }
            }
            return PendingIntent.getActivity(
                context,
                appWidgetId * 10 + codeOffset,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
