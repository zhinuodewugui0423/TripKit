package com.mytravel.widget

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object PlatformQueryScheduler {

    private const val TAG_PLATFORM_QUERY = "tripkit_platform_query"
    private const val ONE_HOUR_MILLIS = 60L * 60L * 1000L
    private const val GRACE_AFTER_DEPART_MILLIS = 15L * 60L * 1000L

    private val executor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Schedule a WorkManager task (1 hour before departure) for every eligible
     * non-flight transport leg on today's itinerary.
     */
    fun scheduleTodayPlatformQueries(context: Context, trips: List<DayTrip>) {
        if (trips.isEmpty()) return

        val todayStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val todayDay = trips.firstOrNull { it.date == todayStr } ?: return

        val legs = TripParser.extractTransportLegs(todayDay)
        if (legs.isEmpty()) return

        val nowMillis = System.currentTimeMillis()
        val workManager = WorkManager.getInstance(context.applicationContext)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        for (leg in legs) {
            if (!isQueryableTrainLeg(leg)) continue

            // Skip if we already have a cached platform number
            if (PlatformCache.getPlatformLabel(context, todayDay.date, leg) != null) continue

            val departMillis = parseLocalDateTimeMillis(todayDay.date, leg.departTime) ?: continue
            // Skip trains that already departed more than 15 minutes ago
            if (nowMillis > departMillis + GRACE_AFTER_DEPART_MILLIS) continue

            val triggerMillis = departMillis - ONE_HOUR_MILLIS
            val delayMillis = maxOf(0L, triggerMillis - nowMillis)

            val inputData = Data.Builder()
                .putString(PlatformQueryWorker.KEY_DATE, todayDay.date)
                .putString(PlatformQueryWorker.KEY_RAW_LINE, leg.rawLine)
                .putString(PlatformQueryWorker.KEY_SERVICE_NAME, leg.serviceName)
                .putString(PlatformQueryWorker.KEY_DEPART_TIME, leg.departTime)
                .putString(PlatformQueryWorker.KEY_ARRIVE_TIME, leg.arriveTime)
                .putString(PlatformQueryWorker.KEY_ORIGIN, leg.origin)
                .putString(PlatformQueryWorker.KEY_DESTINATION, leg.destination)
                .build()

            val request = OneTimeWorkRequestBuilder<PlatformQueryWorker>()
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                .setInputData(inputData)
                .addTag(TAG_PLATFORM_QUERY)
                .build()

            val legKey = PlatformCache.buildLegKey(todayDay.date, leg)
            val uniqueWorkName = "platform_query_${legKey.hashCode()}"
            workManager.enqueueUniqueWork(uniqueWorkName, ExistingWorkPolicy.REPLACE, request)
        }
    }

    fun isQueryableTrainLeg(leg: TransportLeg): Boolean {
        return !leg.isFlight &&
            leg.departTime.isNotBlank() &&
            leg.origin.isNotBlank() &&
            leg.destination.isNotBlank()
    }

    /**
     * Trigger an immediate background query for a single transport leg (manual refresh button).
     */
    fun fetchNowAsync(
        context: Context,
        date: String,
        leg: TransportLeg,
        onComplete: (YahooTransitPlatformFetcher.FetchResult) -> Unit
    ) {
        val appContext = context.applicationContext
        executor.execute {
            val result = YahooTransitPlatformFetcher.fetchPlatform(date, leg)
            when (result) {
                is YahooTransitPlatformFetcher.FetchResult.Found -> {
                    PlatformCache.saveFound(appContext, date, leg, result.platform)
                    PlatformQueryWorker.notifyUiAndWidgets(appContext)
                }
                is YahooTransitPlatformFetcher.FetchResult.NotFound -> {
                    PlatformCache.saveNotFound(appContext, date, leg)
                    PlatformQueryWorker.notifyUiAndWidgets(appContext)
                }
                is YahooTransitPlatformFetcher.FetchResult.Error -> {
                    // Keep any previously found platform; if none, mark NOT_FOUND for manual feedback
                    if (PlatformCache.getPlatformLabel(appContext, date, leg) == null) {
                        PlatformCache.saveNotFound(appContext, date, leg)
                    }
                }
            }
            mainHandler.post { onComplete(result) }
        }
    }

    private fun parseLocalDateTimeMillis(dateStr: String, timeStr: String): Long? {
        val dParts = dateStr.trim().split("-")
        val tParts = timeStr.trim().split(":")
        if (dParts.size != 3 || tParts.size != 2) return null
        val y = dParts[0].toIntOrNull() ?: return null
        val m = dParts[1].toIntOrNull() ?: return null
        val d = dParts[2].toIntOrNull() ?: return null
        val hh = tParts[0].toIntOrNull() ?: return null
        val mm = tParts[1].toIntOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31 || hh !in 0..23 || mm !in 0..59) return null

        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, y)
            set(Calendar.MONTH, m - 1)
            set(Calendar.DAY_OF_MONTH, d)
            set(Calendar.HOUR_OF_DAY, hh)
            set(Calendar.MINUTE, mm)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }
}
