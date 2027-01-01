package com.mytravel.widget

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class WidgetPlatformPickerActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_widget_platform_picker)

        findViewById<View>(R.id.picker_scrim).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_picker_close).setOnClickListener { finish() }

        val trips = TripRepository.load(this).trips
        val day = resolveDay(trips)
        if (day == null) {
            Toast.makeText(this, "暂无行程数据", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val tvTitle = findViewById<TextView>(R.id.tv_picker_title)
        val tvDate = findViewById<TextView>(R.id.tv_picker_date)
        val container = findViewById<LinearLayout>(R.id.picker_legs_container)
        val tvEmpty = findViewById<TextView>(R.id.tv_picker_empty)

        tvDate.text = if (day.city.isNotEmpty()) "${day.date} ${day.city}" else day.date

        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_PLATFORM
        if (mode == MODE_NAV) {
            tvTitle.text = "📍 选择地点去导航"
            renderNavPicker(day, container, tvEmpty)
        } else {
            tvTitle.text = "🚆 选择车次查站台 / 路线"
            renderPlatformPicker(day, container, tvEmpty)
        }
    }

    private fun renderNavPicker(day: DayTrip, container: LinearLayout, tvEmpty: TextView) {
        val inflater = LayoutInflater.from(this)
        val hotels = day.hotel.lines()
            .map { TripParser.cleanPlaceNameForNav(it) }
            .filter { it.isNotEmpty() }
            .distinct()

        val spots = day.spots
            .flatMap { it.split(Regex("""\s+[&＆]\s+""")) }
            .map { TripParser.cleanPlaceNameForNav(it) }
            .filter { it.isNotEmpty() }
            .distinct()

        val origins = TripParser.extractTransportOrigins(day.transport).distinct()

        if (hotels.isEmpty() && spots.isEmpty() && origins.isEmpty()) {
            tvEmpty.text = "当天暂无可导航的地点"
            tvEmpty.visibility = View.VISIBLE
            return
        }

        fun addGroupHeader(title: String) {
            val header = TextView(this).apply {
                text = title
                textSize = 11f
                setTextColor(ContextCompat.getColor(this@WidgetPlatformPickerActivity, R.color.text_muted))
                setPadding(4, 6, 4, 6)
            }
            container.addView(header)
        }

        fun addNavRow(tag: String, tagColorRes: Int, placeName: String) {
            val row = inflater.inflate(R.layout.item_picker_nav_place, container, false)
            val tvTag = row.findViewById<TextView>(R.id.tv_picker_tag)
            val tvName = row.findViewById<TextView>(R.id.tv_picker_name)
            val btnGo = row.findViewById<View>(R.id.btn_picker_go)

            tvTag.text = tag
            tvTag.setTextColor(ContextCompat.getColor(this, tagColorRes))
            tvName.text = placeName

            val clickAction = View.OnClickListener {
                openGoogleMapsDestination(placeName)
                finish()
            }
            row.setOnClickListener(clickAction)
            btnGo.setOnClickListener(clickAction)
            container.addView(row)
        }

        if (hotels.isNotEmpty()) {
            addGroupHeader("酒店")
            for (h in hotels) addNavRow("酒店", R.color.tag_hotel, h)
        }
        if (spots.isNotEmpty()) {
            addGroupHeader("景点")
            for (s in spots) addNavRow("景点", R.color.tag_spot, s)
        }
        if (origins.isNotEmpty()) {
            addGroupHeader("交通起点")
            for (o in origins) addNavRow("交通", R.color.tag_transport, o)
        }
    }

    private fun renderPlatformPicker(day: DayTrip, container: LinearLayout, tvEmpty: TextView) {
        val legs = TripParser.extractTransportLegs(day).filter {
            it.origin.isNotEmpty() && it.destination.isNotEmpty()
        }
        if (legs.isEmpty()) {
            tvEmpty.text = "当天暂无可查询站台的交通车次"
            tvEmpty.visibility = View.VISIBLE
            return
        }

        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val isToday = (day.date == today)
        val now = Calendar.getInstance()
        val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val textMuted = ContextCompat.getColor(this, R.color.text_muted)

        val inflater = LayoutInflater.from(this)
        for (leg in legs) {
            val row = inflater.inflate(R.layout.item_platform_leg, container, false)
            val root = row.findViewById<View>(R.id.leg_root)
            val tvRoute = row.findViewById<TextView>(R.id.tv_leg_route)
            val tvMeta = row.findViewById<TextView>(R.id.tv_leg_meta)

            tvRoute.text = "${leg.origin} → ${leg.destination}"

            val metaParts = mutableListOf<String>()
            if (leg.serviceName.isNotEmpty()) metaParts.add(leg.serviceName)
            if (leg.departTime.isNotEmpty()) {
                val timeDesc = if (leg.arriveTime.isNotEmpty()) {
                    "${leg.departTime}-${leg.arriveTime}"
                } else {
                    "${leg.departTime} 出发"
                }
                metaParts.add(timeDesc)
            }
            val cachedPlatform = PlatformCache.getPlatformLabel(this, day.date, leg)
            if (cachedPlatform != null) {
                metaParts.add(cachedPlatform)
            }
            val isPassed = isToday && leg.endMinutes != null && leg.endMinutes < nowMinutes
            if (isPassed) {
                root.alpha = 0.52f
                metaParts.add(0, "已过")
                tvMeta.setTextColor(textMuted)
            }
            tvMeta.text = if (metaParts.isNotEmpty()) metaParts.joinToString(" · ") else leg.rawLine

            row.setOnClickListener {
                openGoogleMapsTransit(day.date, leg)
                finish()
            }
            container.addView(row)
        }
    }

    private fun openGoogleMapsDestination(placeName: String) {
        val uri = Uri.parse(
            "https://www.google.com/maps/dir/?api=1&destination=${Uri.encode(placeName)}"
        )
        launchGoogleMapsWithFallback(uri)
    }

    private fun openGoogleMapsTransit(date: String, leg: TransportLeg) {
        val tip = if (leg.departTime.isNotEmpty()) {
            "请在顶部将出发时间改为：$date ${leg.departTime}"
        } else {
            "请在顶部确认出发日期：$date"
        }
        Toast.makeText(this, tip, Toast.LENGTH_LONG).show()

        val uri = Uri.parse(
            "https://www.google.com/maps/dir/?api=1" +
                "&origin=${Uri.encode(leg.origin)}" +
                "&destination=${Uri.encode(leg.destination)}" +
                "&travelmode=transit"
        )
        launchGoogleMapsWithFallback(uri)
    }

    private fun launchGoogleMapsWithFallback(uri: Uri) {
        val mapsIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.google.android.apps.maps")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(mapsIntent)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (_: Exception) {
                Toast.makeText(this, "未找到 Google 地图或可用浏览器", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun resolveDay(trips: List<DayTrip>): DayTrip? {
        if (trips.isEmpty()) return null
        val reqDate = intent.getStringExtra(EXTRA_DAY_DATE)
        if (!reqDate.isNullOrEmpty()) {
            trips.firstOrNull { it.date == reqDate }?.let { return it }
        }
        val reqIndex = intent.getIntExtra(EXTRA_DAY_INDEX, -1)
        if (reqIndex in trips.indices) return trips[reqIndex]

        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        return trips.firstOrNull { it.date == today } ?: trips.first()
    }

    companion object {
        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_DAY_INDEX = "extra_day_index"
        const val EXTRA_DAY_DATE = "extra_day_date"
        const val EXTRA_NAV_TARGET = "extra_nav_target"

        const val MODE_NAV = "mode_nav"
        const val MODE_PLATFORM = "mode_platform"
    }
}
