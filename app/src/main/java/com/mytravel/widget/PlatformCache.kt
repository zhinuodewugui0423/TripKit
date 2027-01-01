package com.mytravel.widget

import android.content.Context
import org.json.JSONObject

object PlatformCache {

    private const val PREFS_NAME = "tripkit_platform_cache"

    enum class Status {
        FOUND,
        NOT_FOUND
    }

    data class PlatformRecord(
        val platform: String,
        val status: Status,
        val updatedAtMillis: Long
    )

    fun buildLegKey(date: String, leg: TransportLeg): String {
        return buildLegKey(date, leg.departTime, leg.origin, leg.destination)
    }

    fun buildLegKey(date: String, departTime: String, origin: String, destination: String): String {
        return listOf(
            date.trim(),
            departTime.trim(),
            origin.trim().lowercase(),
            destination.trim().lowercase()
        ).joinToString("|")
    }

    fun get(context: Context, date: String, leg: TransportLeg): PlatformRecord? {
        if (date.isBlank() || leg.origin.isBlank() || leg.destination.isBlank()) return null
        return getByKey(context, buildLegKey(date, leg))
    }

    fun getByKey(context: Context, key: String): PlatformRecord? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key, null) ?: return null
        return try {
            val obj = JSONObject(raw)
            val statusStr = obj.optString("status", "")
            val status = when (statusStr) {
                Status.FOUND.name -> Status.FOUND
                Status.NOT_FOUND.name -> Status.NOT_FOUND
                else -> return null
            }
            PlatformRecord(
                platform = obj.optString("platform", ""),
                status = status,
                updatedAtMillis = obj.optLong("updatedAt", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }

    fun getPlatformLabel(context: Context, date: String, leg: TransportLeg): String? {
        val record = get(context, date, leg) ?: return null
        return if (record.status == Status.FOUND && record.platform.isNotBlank()) {
            record.platform
        } else {
            null
        }
    }

    fun saveFound(context: Context, date: String, leg: TransportLeg, platform: String) {
        val clean = platform.trim()
        if (clean.isEmpty()) {
            saveNotFound(context, date, leg)
            return
        }
        saveByKey(context, buildLegKey(date, leg), clean, Status.FOUND)
    }

    fun saveNotFound(context: Context, date: String, leg: TransportLeg) {
        saveByKey(context, buildLegKey(date, leg), "", Status.NOT_FOUND)
    }

    fun saveByKey(context: Context, key: String, platform: String, status: Status) {
        val obj = JSONObject().apply {
            put("platform", platform)
            put("status", status.name)
            put("updatedAt", System.currentTimeMillis())
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(key, obj.toString())
            .apply()
    }
}
