package com.mytravel.widget

import android.content.Context
import android.content.Intent
import androidx.work.Worker
import androidx.work.WorkerParameters

class PlatformQueryWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val date = inputData.getString(KEY_DATE).orEmpty()
        val rawLine = inputData.getString(KEY_RAW_LINE).orEmpty()
        val serviceName = inputData.getString(KEY_SERVICE_NAME).orEmpty()
        val departTime = inputData.getString(KEY_DEPART_TIME).orEmpty()
        val arriveTime = inputData.getString(KEY_ARRIVE_TIME).orEmpty()
        val origin = inputData.getString(KEY_ORIGIN).orEmpty()
        val destination = inputData.getString(KEY_DESTINATION).orEmpty()

        if (date.isBlank() || departTime.isBlank() || origin.isBlank() || destination.isBlank()) {
            return Result.success()
        }

        val leg = TransportLeg(
            rawLine = rawLine,
            serviceName = serviceName,
            departTime = departTime,
            arriveTime = arriveTime,
            origin = origin,
            destination = destination,
            isFlight = false,
            flightCode = "",
            endMinutes = null
        )

        return when (val fetchResult = YahooTransitPlatformFetcher.fetchPlatform(date, leg)) {
            is YahooTransitPlatformFetcher.FetchResult.Found -> {
                PlatformCache.saveFound(applicationContext, date, leg, fetchResult.platform)
                notifyUiAndWidgets(applicationContext)
                Result.success()
            }
            is YahooTransitPlatformFetcher.FetchResult.NotFound -> {
                // Only write NOT_FOUND if we don't already have a cached FOUND platform
                if (PlatformCache.getPlatformLabel(applicationContext, date, leg) == null) {
                    PlatformCache.saveNotFound(applicationContext, date, leg)
                    notifyUiAndWidgets(applicationContext)
                }
                Result.success()
            }
            is YahooTransitPlatformFetcher.FetchResult.Error -> {
                if (runAttemptCount < 2) {
                    Result.retry()
                } else {
                    // Fail silently without breaking existing features
                    Result.success()
                }
            }
        }
    }

    companion object {
        const val KEY_DATE = "date"
        const val KEY_RAW_LINE = "raw_line"
        const val KEY_SERVICE_NAME = "service_name"
        const val KEY_DEPART_TIME = "depart_time"
        const val KEY_ARRIVE_TIME = "arrive_time"
        const val KEY_ORIGIN = "origin"
        const val KEY_DESTINATION = "destination"

        const val ACTION_PLATFORM_UPDATED = "com.mytravel.widget.ACTION_PLATFORM_UPDATED"

        fun notifyUiAndWidgets(context: Context) {
            TravelWidgetProvider.refreshAllWidgetsPreserveDay(context)
            val intent = Intent(ACTION_PLATFORM_UPDATED).setPackage(context.packageName)
            context.sendBroadcast(intent)
        }
    }
}
