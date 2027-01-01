package com.mytravel.widget

import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import kotlin.math.abs
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import com.google.android.material.datepicker.MaterialDatePicker
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tabModeQuick: TextView
    private lateinit var tabModeMarkdown: TextView
    private lateinit var quickModeContainer: View
    private lateinit var markdownModeContainer: View
    private lateinit var tvSourceStatus: TextView
    private lateinit var tvDayBadge: TextView
    private lateinit var tvCurrentDayTitle: TextView
    private lateinit var btnEditCity: TextView
    private lateinit var quickDayCard: View
    private lateinit var btnDayPrev: TextView
    private lateinit var btnDayNext: TextView
    private lateinit var navPlacesContainer: LinearLayout
    private lateinit var tvNavEmpty: TextView
    private lateinit var etMarkdown: EditText
    private lateinit var tvUnsavedBadge: TextView
    private lateinit var daySwipeGestureDetector: GestureDetector
    private var swipeStartedInQuickCard: Boolean = false
    private var swipeConsumedThisGesture: Boolean = false

    private var loadedTrips: MutableList<DayTrip> = mutableListOf()
    private var selectedDayIndex: Int = 0
    private var lastSavedMarkdown: String = ""
    private var isMarkdownMode: Boolean = false
    private var isUpdatingEditorText: Boolean = false
    private val expandedCategories: MutableSet<ItemCategory> = mutableSetOf()
    private val refreshingPlatformKeys: MutableSet<String> = mutableSetOf()
    private var isPlatformReceiverRegistered: Boolean = false

    private val platformUpdatedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == PlatformQueryWorker.ACTION_PLATFORM_UPDATED) {
                renderCurrentDayCards()
            }
        }
    }

    private enum class ItemCategory { TRANSPORT, SPOT, HOTEL, NOTE }

    private data class EditableCard(
        val category: ItemCategory,
        val indexInCategory: Int,
        val tagLabel: String,
        val title: String,
        val subtitle: String,
        val navQuery: String = "",
        val destination: String = "",
        val departTime: String = "",
        val isFlight: Boolean = false,
        val flightCode: String = "",
        val endMinutes: Int? = null,
        val rawLine: String = "",
        val transportLeg: TransportLeg? = null
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tabModeQuick = findViewById(R.id.tab_mode_quick)
        tabModeMarkdown = findViewById(R.id.tab_mode_markdown)
        quickModeContainer = findViewById(R.id.quick_mode_container)
        markdownModeContainer = findViewById(R.id.markdown_mode_container)
        tvSourceStatus = findViewById(R.id.tv_source_status)
        tvDayBadge = findViewById(R.id.tv_day_badge)
        tvCurrentDayTitle = findViewById(R.id.tv_current_day_title)
        btnEditCity = findViewById(R.id.btn_edit_city)
        quickDayCard = findViewById(R.id.quick_day_card)
        btnDayPrev = findViewById(R.id.btn_day_prev)
        btnDayNext = findViewById(R.id.btn_day_next)
        navPlacesContainer = findViewById(R.id.nav_places_container)
        tvNavEmpty = findViewById(R.id.tv_nav_empty)
        etMarkdown = findViewById(R.id.et_markdown)
        tvUnsavedBadge = findViewById(R.id.tv_unsaved_badge)

        // Dual-mode segmented tabs
        tabModeQuick.setOnClickListener {
            if (isMarkdownMode) requestSwitchToQuickMode()
        }
        tabModeMarkdown.setOnClickListener {
            if (!isMarkdownMode) switchToMarkdownMode()
        }

        findViewById<Button>(R.id.btn_manage_menu).setOnClickListener { anchor ->
            showManageMenu(anchor)
        }

        // WakeUp-style Quick Add buttons
        findViewById<View>(R.id.btn_add_transport).setOnClickListener {
            showItemEditorDialog(ItemCategory.TRANSPORT, editIndex = null)
        }
        findViewById<View>(R.id.btn_add_spot).setOnClickListener {
            showItemEditorDialog(ItemCategory.SPOT, editIndex = null)
        }
        findViewById<View>(R.id.btn_add_hotel).setOnClickListener {
            showItemEditorDialog(ItemCategory.HOTEL, editIndex = null)
        }
        findViewById<View>(R.id.btn_add_note).setOnClickListener {
            showItemEditorDialog(ItemCategory.NOTE, editIndex = null)
        }

        // Markdown mode actions
        findViewById<Button>(R.id.btn_pick_dates).setOnClickListener { showDateRangePicker() }
        findViewById<Button>(R.id.btn_import).setOnClickListener { openMarkdownPicker() }
        findViewById<Button>(R.id.btn_save).setOnClickListener { saveEditedMarkdown(switchToQuick = false) }

        // Day navigation + tap header for day picker + city edit + swipe gesture
        btnDayPrev.setOnClickListener { switchDayByDelta(-1) }
        btnDayNext.setOnClickListener { switchDayByDelta(1) }
        val headerDayArea = findViewById<View>(R.id.btn_jump_today)
        headerDayArea.setOnClickListener { showDayPickerDialog() }
        headerDayArea.setOnLongClickListener {
            showEditCityDialog()
            true
        }
        btnEditCity.setOnClickListener { showEditCityDialog() }

        val swipeThresholdPx = 72f * resources.displayMetrics.density
        daySwipeGestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    if (isMarkdownMode || !swipeStartedInQuickCard || loadedTrips.size <= 1) return false
                    val start = e1 ?: return false
                    val dx = e2.x - start.x
                    val dy = e2.y - start.y
                    if (abs(dx) > swipeThresholdPx && abs(dx) > abs(dy) * 1.5f && abs(velocityX) > 250f) {
                        swipeConsumedThisGesture = true
                        if (dx < 0) {
                            switchDayByDelta(1, showBoundaryToast = true)
                        } else {
                            switchDayByDelta(-1, showBoundaryToast = true)
                        }
                        return true
                    }
                    return false
                }
            }
        )

        // 1-Tap Thumb-Zone Quick Toolkit Bar
        findViewById<View>(R.id.btn_tool_convenience).setOnClickListener {
            openNearbySearchInGoogleMaps("便利店")
        }
        findViewById<View>(R.id.btn_tool_restroom).setOnClickListener {
            openNearbySearchInGoogleMaps("公共厕所")
        }
        findViewById<View>(R.id.btn_tool_drugstore).setOnClickListener {
            openNearbySearchInGoogleMaps("药妆店")
        }
        findViewById<View>(R.id.btn_tool_exchange).setOnClickListener {
            showExchangeRateDialog()
        }

        // Track unsaved edits in Markdown Mode
        etMarkdown.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!isUpdatingEditorText) {
                    updateUnsavedIndicator()
                }
            }
        })

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isMarkdownMode) {
                    requestSwitchToQuickMode()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        loadAndRenderAll(intent)
        applyModeVisuals()
    }

    override fun onStart() {
        super.onStart()
        if (!isPlatformReceiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                platformUpdatedReceiver,
                IntentFilter(PlatformQueryWorker.ACTION_PLATFORM_UPDATED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isPlatformReceiverRegistered = true
        }
    }

    override fun onStop() {
        super.onStop()
        if (isPlatformReceiverRegistered) {
            unregisterReceiver(platformUpdatedReceiver)
            isPlatformReceiverRegistered = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isMarkdownMode && !hasUnsavedChanges()) {
            isMarkdownMode = false
            applyModeVisuals()
        }
        loadAndRenderAll(intent)
    }

    private fun hasUnsavedChanges(): Boolean = etMarkdown.text.toString() != lastSavedMarkdown

    private fun updateUnsavedIndicator() {
        tvUnsavedBadge.visibility = if (hasUnsavedChanges()) View.VISIBLE else View.INVISIBLE
    }

    private fun switchToMarkdownMode() {
        isMarkdownMode = true
        applyModeVisuals()
        updateUnsavedIndicator()
    }

    private fun requestSwitchToQuickMode() {
        if (!hasUnsavedChanges()) {
            isMarkdownMode = false
            hideKeyboard()
            applyModeVisuals()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("有尚未保存的 Markdown 修改")
            .setMessage("切回「快捷添加」前是否保存当前修改并刷新桌面小组件？")
            .setPositiveButton("保存并切换") { _, _ ->
                saveEditedMarkdown(switchToQuick = true)
            }
            .setNeutralButton("继续编辑", null)
            .setNegativeButton("放弃修改") { _, _ ->
                isUpdatingEditorText = true
                etMarkdown.setText(lastSavedMarkdown)
                isUpdatingEditorText = false
                updateUnsavedIndicator()
                isMarkdownMode = false
                hideKeyboard()
                applyModeVisuals()
            }
            .show()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!isMarkdownMode && loadedTrips.size > 1 && ::daySwipeGestureDetector.isInitialized) {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                swipeConsumedThisGesture = false
                val rect = Rect()
                quickDayCard.getGlobalVisibleRect(rect)
                swipeStartedInQuickCard = rect.contains(ev.rawX.toInt(), ev.rawY.toInt())
            }
            if (swipeStartedInQuickCard) {
                daySwipeGestureDetector.onTouchEvent(ev)
                if (swipeConsumedThisGesture && ev.actionMasked == MotionEvent.ACTION_UP) {
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    swipeConsumedThisGesture = false
                    swipeStartedInQuickCard = false
                    return true
                }
            }
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                swipeStartedInQuickCard = false
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun switchDayByDelta(delta: Int, showBoundaryToast: Boolean = false) {
        if (loadedTrips.isEmpty()) return
        val target = selectedDayIndex + delta
        if (target in loadedTrips.indices) {
            selectedDayIndex = target
            resetCollapseState()
            renderCurrentDayCards()
        } else if (showBoundaryToast) {
            val tip = if (delta < 0) "已经是第一天了" else "已经是最后一天了"
            Toast.makeText(this, tip, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showDayPickerDialog() {
        if (loadedTrips.isEmpty()) return
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val todayIdx = loadedTrips.indexOfFirst { it.date == today }

        val labels = mutableListOf<String>()
        val targetIndices = mutableListOf<Int>()

        if (todayIdx >= 0) {
            val todayTrip = loadedTrips[todayIdx]
            val todayCity = if (todayTrip.city.isNotEmpty()) " ${todayTrip.city}" else ""
            labels.add("📍 回到今天（${todayTrip.date}$todayCity）")
            targetIndices.add(todayIdx)
        }

        loadedTrips.forEachIndexed { idx, day ->
            val citySuffix = if (day.city.isNotEmpty()) " ${day.city}" else ""
            val currentMark = if (idx == selectedDayIndex) "  ✓" else ""
            labels.add("Day ${idx + 1} · ${day.date}$citySuffix$currentMark")
            targetIndices.add(idx)
        }

        AlertDialog.Builder(this)
            .setTitle("选择行程日期（共 ${loadedTrips.size} 天）")
            .setItems(labels.toTypedArray()) { _, which ->
                val targetIdx = targetIndices.getOrNull(which) ?: return@setItems
                selectedDayIndex = targetIdx
                resetCollapseState()
                renderCurrentDayCards()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showEditCityDialog() {
        if (loadedTrips.isEmpty()) {
            Toast.makeText(this, "请先生成或添加行程日期", Toast.LENGTH_SHORT).show()
            return
        }
        val day = loadedTrips[selectedDayIndex]
        val density = resources.displayMetrics.density
        val padH = (20 * density).toInt()
        val padV = (12 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV / 2)
        }
        val etCity = EditText(this).apply {
            hint = "例如：东京、河口湖、京都"
            setText(day.city)
            setSelection(text.length)
            isSingleLine = true
        }
        container.addView(etCity)

        AlertDialog.Builder(this)
            .setTitle("修改当天城市（${day.date}）")
            .setView(container)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val newCity = etCity.text.toString().trim()
                loadedTrips[selectedDayIndex] = day.copy(city = newCity)
                commitTripsAndSync("已更新城市名并同步小组件")
            }
            .show()
    }

    private fun showAddDayDialog() {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val defaultDate = if (loadedTrips.isNotEmpty()) {
            val lastDate = loadedTrips.last().date
            try {
                val parsed = sdf.parse(lastDate)
                val cal = Calendar.getInstance()
                if (parsed != null) {
                    cal.time = parsed
                    cal.add(Calendar.DAY_OF_MONTH, 1)
                }
                sdf.format(cal.time)
            } catch (_: Exception) {
                sdf.format(Date())
            }
        } else {
            sdf.format(Date())
        }

        val density = resources.displayMetrics.density
        val padH = (20 * density).toInt()
        val padV = (12 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV / 2)
        }
        val etDate = EditText(this).apply {
            hint = "日期，格式 YYYY-MM-DD"
            setText(defaultDate)
            setSelection(text.length)
            isSingleLine = true
        }
        val etCity = EditText(this).apply {
            hint = "城市名（选填，如 东京、箱根）"
            isSingleLine = true
        }
        container.addView(etDate)
        container.addView(etCity)

        AlertDialog.Builder(this)
            .setTitle("添加一天行程")
            .setView(container)
            .setNegativeButton("取消", null)
            .setPositiveButton("添加") { _, _ ->
                val dateStr = etDate.text.toString().trim()
                if (!Regex("""^\d{4}-\d{2}-\d{2}$""").matches(dateStr)) {
                    Toast.makeText(this, "日期格式需为 YYYY-MM-DD", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val cityStr = etCity.text.toString().trim()
                val newDay = DayTrip(
                    date = dateStr,
                    city = cityStr,
                    transport = "",
                    hotel = "",
                    spots = emptyList(),
                    note = ""
                )
                val insertIdx = loadedTrips.indexOfFirst { it.date > dateStr }
                if (insertIdx >= 0) {
                    loadedTrips.add(insertIdx, newDay)
                    selectedDayIndex = insertIdx
                } else {
                    loadedTrips.add(newDay)
                    selectedDayIndex = loadedTrips.lastIndex
                }
                resetCollapseState()
                commitTripsAndSync("已添加 $dateStr 行程并同步小组件")
            }
            .show()
    }

    private fun confirmDeleteCurrentDay() {
        if (loadedTrips.size <= 1) {
            Toast.makeText(this, "至少保留 1 天行程，无法删除", Toast.LENGTH_SHORT).show()
            return
        }
        val day = loadedTrips[selectedDayIndex]
        val title = if (day.city.isNotEmpty()) "${day.date} ${day.city}" else day.date
        AlertDialog.Builder(this)
            .setTitle("删除当天行程？")
            .setMessage("$title\n该天下的所有交通、酒店、景点与备注将被一并删除。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认删除") { _, _ ->
                loadedTrips.removeAt(selectedDayIndex)
                selectedDayIndex = selectedDayIndex.coerceIn(0, loadedTrips.lastIndex)
                resetCollapseState()
                commitTripsAndSync("已删除 $title 并同步小组件")
            }
            .show()
    }

    private fun applyModeVisuals() {
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)
        if (isMarkdownMode) {
            quickModeContainer.visibility = View.GONE
            markdownModeContainer.visibility = View.VISIBLE
            tabModeMarkdown.setBackgroundResource(R.drawable.btn_primary_bg)
            tabModeMarkdown.setTextColor(Color.WHITE)
            tabModeQuick.setBackgroundResource(R.drawable.app_tab_inactive_bg)
            tabModeQuick.setTextColor(textSecondary)
        } else {
            markdownModeContainer.visibility = View.GONE
            quickModeContainer.visibility = View.VISIBLE
            tabModeQuick.setBackgroundResource(R.drawable.btn_primary_bg)
            tabModeQuick.setTextColor(Color.WHITE)
            tabModeMarkdown.setBackgroundResource(R.drawable.app_tab_inactive_bg)
            tabModeMarkdown.setTextColor(textSecondary)
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        currentFocus?.let { view -> imm?.hideSoftInputFromWindow(view.windowToken, 0) }
    }

    private fun showManageMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, MENU_ID_ADD_DAY, 0, "➕ 添加一天行程")
        popup.menu.add(0, MENU_ID_DELETE_DAY, 1, "🗑️ 删除当前天")
        popup.menu.add(0, MENU_ID_PICK_DATES, 2, "📅 选择日期生成行程模板")
        popup.menu.add(0, MENU_ID_IMPORT_MD, 3, "📂 导入本地 .md 文件")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_ID_ADD_DAY -> {
                    showAddDayDialog()
                    true
                }
                MENU_ID_DELETE_DAY -> {
                    confirmDeleteCurrentDay()
                    true
                }
                MENU_ID_PICK_DATES -> {
                    showDateRangePicker()
                    true
                }
                MENU_ID_IMPORT_MD -> {
                    openMarkdownPicker()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun loadAndRenderAll(sourceIntent: Intent?) {
        val loaded = TripRepository.load(this)
        loadedTrips = loaded.trips.toMutableList()
        lastSavedMarkdown = loaded.rawMarkdown

        val sourceLabel = if (loaded.isCustomized) "我的行程" else "空白引导模板"
        tvSourceStatus.text = "$sourceLabel · 共 ${loadedTrips.size} 天"

        isUpdatingEditorText = true
        etMarkdown.setText(loaded.rawMarkdown)
        isUpdatingEditorText = false
        updateUnsavedIndicator()

        selectedDayIndex = resolveInitialDayIndex(sourceIntent, loadedTrips)
        resetCollapseState()
        PlatformQueryScheduler.scheduleTodayPlatformQueries(this, loadedTrips)
        renderCurrentDayCards()
    }

    private fun resetCollapseState() {
        expandedCategories.clear()
    }

    private fun commitTripsAndSync(toastMessage: String) {
        val newMarkdown = TripParser.serializeToMarkdown(loadedTrips)
        TripRepository.saveImportedMarkdown(this, newMarkdown)
        TravelWidgetProvider.refreshAllWidgets(this)

        lastSavedMarkdown = newMarkdown
        isUpdatingEditorText = true
        etMarkdown.setText(newMarkdown)
        isUpdatingEditorText = false
        updateUnsavedIndicator()

        tvSourceStatus.text = "我的行程 · 共 ${loadedTrips.size} 天"
        PlatformQueryScheduler.scheduleTodayPlatformQueries(this, loadedTrips)
        renderCurrentDayCards()
        Toast.makeText(this, toastMessage, Toast.LENGTH_SHORT).show()
    }

    private fun resolveInitialDayIndex(sourceIntent: Intent?, trips: List<DayTrip>): Int {
        if (trips.isEmpty()) return 0

        val requestedDate = sourceIntent?.getStringExtra(EXTRA_DAY_DATE)
        if (!requestedDate.isNullOrEmpty()) {
            val byDate = trips.indexOfFirst { it.date == requestedDate }
            if (byDate >= 0) return byDate
        }

        val requestedIndex = sourceIntent?.getIntExtra(EXTRA_DAY_INDEX, -1) ?: -1
        if (requestedIndex in trips.indices) return requestedIndex

        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val todayIndex = trips.indexOfFirst { it.date == today }
        return if (todayIndex >= 0) todayIndex else 0
    }

    private fun renderCurrentDayCards() {
        navPlacesContainer.removeAllViews()

        val activeColor = ContextCompat.getColor(this, R.color.text_primary)
        val disabledColor = ContextCompat.getColor(this, R.color.text_arrow_disabled)

        if (loadedTrips.isEmpty()) {
            tvDayBadge.text = "暂无行程"
            tvCurrentDayTitle.text = "点右上角「⋮」生成日期模板"
            btnEditCity.visibility = View.GONE
            tvNavEmpty.visibility = View.VISIBLE
            btnDayPrev.setTextColor(disabledColor)
            btnDayNext.setTextColor(disabledColor)
            return
        }

        selectedDayIndex = selectedDayIndex.coerceIn(0, loadedTrips.lastIndex)
        val day = loadedTrips[selectedDayIndex]
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val isToday = (day.date == today)
        val todayExists = loadedTrips.any { it.date == today }

        tvDayBadge.text = when {
            isToday -> "今日行程 · ${selectedDayIndex + 1}/${loadedTrips.size} ▾"
            todayExists -> "第 ${selectedDayIndex + 1}/${loadedTrips.size} 天 ▾"
            else -> "行程预览 · ${selectedDayIndex + 1}/${loadedTrips.size} ▾"
        }

        val title = if (day.city.isNotEmpty()) "${day.date} ${day.city}" else day.date
        tvCurrentDayTitle.text = title
        btnEditCity.visibility = View.VISIBLE

        btnDayPrev.setTextColor(if (selectedDayIndex > 0) activeColor else disabledColor)
        btnDayNext.setTextColor(if (selectedDayIndex < loadedTrips.lastIndex) activeColor else disabledColor)

        val cards = buildEditableCards(day)
        if (cards.isEmpty()) {
            tvNavEmpty.visibility = View.VISIBLE
            return
        }
        tvNavEmpty.visibility = View.GONE

        val now = Calendar.getInstance()
        val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val nextUpIndex = if (isToday) {
            cards.indexOfFirst { it.endMinutes != null && it.endMinutes >= nowMinutes }
        } else {
            -1
        }

        val inflater = LayoutInflater.from(this)
        val accentBlue = ContextCompat.getColor(this, R.color.accent_blue)
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)
        val textMuted = ContextCompat.getColor(this, R.color.text_muted)
        val platformBadgeTextColor = ContextCompat.getColor(this, R.color.platform_badge_text)
        val nextUpCard = if (nextUpIndex in cards.indices) cards[nextUpIndex] else null

        fun addCardView(card: EditableCard) {
            val itemView = inflater.inflate(R.layout.item_nav_place, navPlacesContainer, false)
            val root = itemView.findViewById<View>(R.id.item_root)
            val tvType = itemView.findViewById<TextView>(R.id.tv_place_type)
            val tvName = itemView.findViewById<TextView>(R.id.tv_place_name)
            val subtitlePlatformRow = itemView.findViewById<View>(R.id.subtitle_platform_row)
            val tvTimeStatus = itemView.findViewById<TextView>(R.id.tv_time_status)
            val tvPlatformBadge = itemView.findViewById<TextView>(R.id.tv_platform_badge)
            val btnRefreshPlatform = itemView.findViewById<TextView>(R.id.btn_refresh_platform)
            val tvActionNav = itemView.findViewById<TextView>(R.id.tv_action_nav)
            val btnEdit = itemView.findViewById<TextView>(R.id.btn_edit_item)
            val btnDelete = itemView.findViewById<TextView>(R.id.btn_delete_item)
            val transportActionsRow = itemView.findViewById<View>(R.id.transport_actions_row)
            val btnGoOrigin = itemView.findViewById<TextView>(R.id.btn_go_origin)
            val btnTransitOrFlight = itemView.findViewById<TextView>(R.id.btn_transit_or_flight)

            tvType.text = card.tagLabel
            val tagColorRes = when (card.category) {
                ItemCategory.TRANSPORT -> R.color.tag_transport
                ItemCategory.HOTEL -> R.color.tag_hotel
                ItemCategory.SPOT -> R.color.tag_spot
                ItemCategory.NOTE -> R.color.tag_note
            }
            tvType.setTextColor(ContextCompat.getColor(this, tagColorRes))
            tvName.text = card.title

            val isPassed = isToday && card.endMinutes != null && card.endMinutes < nowMinutes
            val isNextUp = isToday && card === nextUpCard

            if (isPassed) {
                root.alpha = 0.52f
                tvTimeStatus.visibility = View.VISIBLE
                tvTimeStatus.text = if (card.category == ItemCategory.TRANSPORT) {
                    if (card.subtitle.isNotEmpty()) "已到达 · ${card.subtitle}" else "已到达/已结束"
                } else {
                    if (card.subtitle.isNotEmpty()) "已过 · ${card.subtitle}" else "已过时间"
                }
                tvTimeStatus.setTextColor(textMuted)
            } else if (isNextUp) {
                root.setBackgroundResource(R.drawable.app_btn_secondary_bg)
                if (card.subtitle.isNotEmpty()) {
                    tvTimeStatus.visibility = View.VISIBLE
                    tvTimeStatus.text = card.subtitle
                    tvTimeStatus.setTextColor(accentBlue)
                } else {
                    tvTimeStatus.visibility = View.GONE
                }
            } else if (card.subtitle.isNotEmpty()) {
                tvTimeStatus.visibility = View.VISIBLE
                tvTimeStatus.text = card.subtitle
                tvTimeStatus.setTextColor(textSecondary)
            } else {
                tvTimeStatus.visibility = View.GONE
            }

            // Platform capsule badge + manual refresh button for queryable train legs
            val leg = card.transportLeg
            if (card.category == ItemCategory.TRANSPORT && leg != null && PlatformQueryScheduler.isQueryableTrainLeg(leg)) {
                val legKey = PlatformCache.buildLegKey(day.date, leg)
                val isRefreshing = legKey in refreshingPlatformKeys
                val cachedRecord = PlatformCache.get(this, day.date, leg)

                btnRefreshPlatform.visibility = View.VISIBLE
                btnRefreshPlatform.isEnabled = !isRefreshing
                btnRefreshPlatform.alpha = if (isRefreshing) 0.45f else 1.0f
                btnRefreshPlatform.setOnClickListener {
                    if (legKey in refreshingPlatformKeys) return@setOnClickListener
                    refreshingPlatformKeys.add(legKey)
                    renderCurrentDayCards()
                    PlatformQueryScheduler.fetchNowAsync(this, day.date, leg) { result ->
                        refreshingPlatformKeys.remove(legKey)
                        renderCurrentDayCards()
                        val msg = when (result) {
                            is YahooTransitPlatformFetcher.FetchResult.Found -> "已查到站台：${result.platform}"
                            is YahooTransitPlatformFetcher.FetchResult.NotFound ->
                                if (result.reason.isNotBlank()) "未查到站台：${result.reason}" else "未查到站台"
                            is YahooTransitPlatformFetcher.FetchResult.Error -> "网络异常：${result.message}"
                        }
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                }

                when {
                    isRefreshing -> {
                        tvPlatformBadge.visibility = View.VISIBLE
                        tvPlatformBadge.text = "查询中..."
                        tvPlatformBadge.setBackgroundResource(R.drawable.widget_tag_bg)
                        tvPlatformBadge.setTextColor(textMuted)
                    }
                    cachedRecord?.status == PlatformCache.Status.FOUND && cachedRecord.platform.isNotBlank() -> {
                        tvPlatformBadge.visibility = View.VISIBLE
                        tvPlatformBadge.text = cachedRecord.platform
                        tvPlatformBadge.setBackgroundResource(R.drawable.platform_capsule_bg)
                        tvPlatformBadge.setTextColor(platformBadgeTextColor)
                    }
                    cachedRecord?.status == PlatformCache.Status.NOT_FOUND -> {
                        tvPlatformBadge.visibility = View.VISIBLE
                        tvPlatformBadge.text = "未查到站台"
                        tvPlatformBadge.setBackgroundResource(R.drawable.widget_tag_bg)
                        tvPlatformBadge.setTextColor(textMuted)
                    }
                    else -> {
                        tvPlatformBadge.visibility = View.GONE
                    }
                }
            } else {
                tvPlatformBadge.visibility = View.GONE
                btnRefreshPlatform.visibility = View.GONE
            }

            val hasSubtitleRow = tvTimeStatus.visibility == View.VISIBLE ||
                tvPlatformBadge.visibility == View.VISIBLE ||
                btnRefreshPlatform.visibility == View.VISIBLE
            subtitlePlatformRow.visibility = if (hasSubtitleRow) View.VISIBLE else View.GONE

            btnEdit.setOnClickListener {
                showItemEditorDialog(card.category, editIndex = card.indexInCategory)
            }

            itemView.setOnLongClickListener {
                showItemEditorDialog(card.category, editIndex = card.indexInCategory)
                true
            }

            btnDelete.setOnClickListener {
                confirmDeleteItem(card)
            }

            if (card.category == ItemCategory.TRANSPORT && (card.isFlight || card.destination.isNotEmpty())) {
                tvActionNav.visibility = View.GONE
                transportActionsRow.visibility = View.VISIBLE

                if (card.navQuery.isNotEmpty()) {
                    btnGoOrigin.visibility = View.VISIBLE
                    btnGoOrigin.setOnClickListener { openGoogleMapsNavigation(card.navQuery) }
                    itemView.isClickable = true
                    itemView.setOnClickListener { openGoogleMapsNavigation(card.navQuery) }
                } else {
                    btnGoOrigin.visibility = View.GONE
                    if (card.isFlight) {
                        itemView.isClickable = true
                        itemView.setOnClickListener {
                            openUmetripForFlight(FlightAction(card.flightCode, card.navQuery))
                        }
                    } else {
                        itemView.isClickable = false
                        itemView.setOnClickListener(null)
                    }
                }

                if (card.isFlight) {
                    btnTransitOrFlight.text = "✈ 航旅纵横"
                    btnTransitOrFlight.setOnClickListener {
                        openUmetripForFlight(FlightAction(card.flightCode, card.navQuery))
                    }
                } else {
                    btnTransitOrFlight.text = "查站台 / 路线 →"
                    btnTransitOrFlight.setOnClickListener {
                        openGoogleMapsTransitRoute(
                            origin = card.navQuery,
                            destination = card.destination,
                            date = day.date,
                            departTime = card.departTime
                        )
                    }
                }
            } else if (card.category == ItemCategory.NOTE || card.navQuery.isEmpty()) {
                tvActionNav.visibility = View.GONE
                transportActionsRow.visibility = View.GONE
                itemView.isClickable = false
                itemView.setOnClickListener(null)
            } else {
                tvActionNav.visibility = View.VISIBLE
                transportActionsRow.visibility = View.GONE
                tvActionNav.setOnClickListener { openGoogleMapsNavigation(card.navQuery) }
                itemView.isClickable = true
                itemView.setOnClickListener { openGoogleMapsNavigation(card.navQuery) }
            }

            navPlacesContainer.addView(itemView)
        }

        fun addCollapseToggle(label: String, onClick: () -> Unit) {
            val density = resources.displayMetrics.density
            val toggle = TextView(this).apply {
                text = label
                textSize = 12f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(accentBlue)
                gravity = android.view.Gravity.CENTER
                setBackgroundResource(R.drawable.app_collapse_toggle_bg)
                isClickable = true
                isFocusable = true
                setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (10 * density).toInt()
                }
                setOnClickListener { onClick() }
            }
            navPlacesContainer.addView(toggle)
        }

        fun renderCategoryGroup(
            category: ItemCategory,
            categoryName: String,
            groupCards: List<EditableCard>
        ) {
            if (groupCards.isEmpty()) return
            val isExpanded = category in expandedCategories
            val visible = if (groupCards.size > COLLAPSE_THRESHOLD && !isExpanded) {
                groupCards.take(COLLAPSE_THRESHOLD)
            } else {
                groupCards
            }
            for (c in visible) addCardView(c)
            if (groupCards.size > COLLAPSE_THRESHOLD) {
                val remaining = groupCards.size - COLLAPSE_THRESHOLD
                val label = if (isExpanded) {
                    "收起多余$categoryName ▴"
                } else {
                    "展开其余 $remaining 条$categoryName ▾"
                }
                addCollapseToggle(label) {
                    if (isExpanded) {
                        expandedCategories.remove(category)
                    } else {
                        expandedCategories.add(category)
                    }
                    renderCurrentDayCards()
                }
            }
        }

        renderCategoryGroup(ItemCategory.TRANSPORT, "交通", cards.filter { it.category == ItemCategory.TRANSPORT })
        renderCategoryGroup(ItemCategory.HOTEL, "酒店", cards.filter { it.category == ItemCategory.HOTEL })
        renderCategoryGroup(ItemCategory.SPOT, "景点", cards.filter { it.category == ItemCategory.SPOT })
        renderCategoryGroup(ItemCategory.NOTE, "备注", cards.filter { it.category == ItemCategory.NOTE })
    }

    private fun buildEditableCards(day: DayTrip): List<EditableCard> {
        val result = mutableListOf<EditableCard>()

        // 1. Transport items
        val transportLines = day.transport.lines().map { it.trim() }.filter { it.isNotEmpty() }
        transportLines.forEachIndexed { idx, line ->
            val parsedLeg = TripParser.parseTransportLeg(line)
            val cachedPlatform = PlatformCache.getPlatformLabel(this, day.date, parsedLeg)
            val leg = parsedLeg.copy(platformInfo = cachedPlatform)
            val title = when {
                leg.origin.isNotEmpty() && leg.destination.isNotEmpty() -> "${leg.origin} → ${leg.destination}"
                leg.origin.isNotEmpty() -> leg.origin
                else -> leg.rawLine
            }
            val metaParts = mutableListOf<String>()
            if (leg.serviceName.isNotEmpty()) metaParts.add(leg.serviceName)
            if (leg.departTime.isNotEmpty()) {
                if (leg.arriveTime.isNotEmpty()) {
                    metaParts.add("${leg.departTime}-${leg.arriveTime}")
                } else {
                    metaParts.add("${leg.departTime} 出发")
                }
            }
            result.add(
                EditableCard(
                    category = ItemCategory.TRANSPORT,
                    indexInCategory = idx,
                    tagLabel = "交通",
                    title = title,
                    subtitle = metaParts.joinToString(" · "),
                    navQuery = leg.origin,
                    destination = leg.destination,
                    departTime = leg.departTime,
                    isFlight = leg.isFlight,
                    flightCode = leg.flightCode,
                    endMinutes = leg.endMinutes,
                    rawLine = line,
                    transportLeg = leg
                )
            )
        }

        // 2. Hotel items
        val hotelLines = day.hotel.lines().map { it.trim() }.filter { it.isNotEmpty() }
        hotelLines.forEachIndexed { idx, line ->
            val navName = TripParser.cleanPlaceNameForNav(line)
            result.add(
                EditableCard(
                    category = ItemCategory.HOTEL,
                    indexInCategory = idx,
                    tagLabel = "酒店",
                    title = line,
                    subtitle = "",
                    navQuery = navName,
                    rawLine = line
                )
            )
        }

        // 3. Spot items (with unified expiration rules: range end / min(start+90m, nextSpotStart) / null if untimed)
        val cleanedSpots = day.spots.map { it.trim() }.filter { it.isNotEmpty() }
        val spotEndMinutesList = TripParser.computeSpotEndMinutes(cleanedSpots)
        cleanedSpots.forEachIndexed { idx, spot ->
            val (timeStr, restName) = TripParser.extractSpotTimeAndName(spot)
            val navName = TripParser.cleanPlaceNameForNav(spot)
            result.add(
                EditableCard(
                    category = ItemCategory.SPOT,
                    indexInCategory = idx,
                    tagLabel = "景点",
                    title = restName.ifEmpty { spot },
                    subtitle = if (timeStr.isNotEmpty()) "$timeStr 游览" else "",
                    navQuery = navName,
                    departTime = timeStr,
                    endMinutes = spotEndMinutesList[idx],
                    rawLine = spot
                )
            )
        }

        // 4. Note items
        val noteLines = day.note.lines().map { it.trim() }.filter { it.isNotEmpty() }
        noteLines.forEachIndexed { idx, line ->
            result.add(
                EditableCard(
                    category = ItemCategory.NOTE,
                    indexInCategory = idx,
                    tagLabel = "备注",
                    title = line,
                    subtitle = "",
                    rawLine = line
                )
            )
        }

        return result
    }

    private fun showItemEditorDialog(initialCategory: ItemCategory, editIndex: Int?) {
        if (loadedTrips.isEmpty()) {
            Toast.makeText(this, "请先通过右上角「⋮」用日历生成行程模板", Toast.LENGTH_SHORT).show()
            return
        }
        val day = loadedTrips[selectedDayIndex]
        val isEditing = editIndex != null

        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_edit_trip_item, null)
        val formTypeRow = dialogView.findViewById<View>(R.id.form_type_row)
        val tabTransport = dialogView.findViewById<TextView>(R.id.tab_type_transport)
        val tabSpot = dialogView.findViewById<TextView>(R.id.tab_type_spot)
        val tabHotel = dialogView.findViewById<TextView>(R.id.tab_type_hotel)
        val tabNote = dialogView.findViewById<TextView>(R.id.tab_type_note)

        val fieldsTransport = dialogView.findViewById<View>(R.id.fields_transport)
        val fieldsSpot = dialogView.findViewById<View>(R.id.fields_spot)
        val fieldsHotel = dialogView.findViewById<View>(R.id.fields_hotel)
        val fieldsNote = dialogView.findViewById<View>(R.id.fields_note)

        val etService = dialogView.findViewById<EditText>(R.id.et_form_service)
        val btnDepartTime = dialogView.findViewById<TextView>(R.id.btn_pick_depart_time)
        val btnArriveTime = dialogView.findViewById<TextView>(R.id.btn_pick_arrive_time)
        val etOrigin = dialogView.findViewById<EditText>(R.id.et_form_origin)
        val etDestination = dialogView.findViewById<EditText>(R.id.et_form_destination)

        val btnSpotTime = dialogView.findViewById<TextView>(R.id.btn_pick_spot_time)
        val etSpotName = dialogView.findViewById<EditText>(R.id.et_form_spot_name)
        val etHotelName = dialogView.findViewById<EditText>(R.id.et_form_hotel_name)
        val etNoteText = dialogView.findViewById<EditText>(R.id.et_form_note_text)

        var currentCategory = initialCategory
        var selectedDepartTime = ""
        var selectedArriveTime = ""
        var selectedSpotTime = ""

        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val textHint = ContextCompat.getColor(this, R.color.text_hint)

        fun renderTimeField(view: TextView, value: String) {
            if (value.isNotEmpty()) {
                view.text = value
                view.setTextColor(textPrimary)
            } else {
                view.text = "点击选时间 (选填)"
                view.setTextColor(textHint)
            }
        }

        fun pickTime(current: String, onPicked: (String) -> Unit) {
            val parts = current.split(":")
            val initH = parts.getOrNull(0)?.toIntOrNull() ?: 9
            val initM = parts.getOrNull(1)?.toIntOrNull() ?: 0
            TimePickerDialog(this, { _, hour, minute ->
                onPicked(String.format(Locale.US, "%02d:%02d", hour, minute))
            }, initH, initM, true).show()
        }

        btnDepartTime.setOnClickListener {
            pickTime(selectedDepartTime) {
                selectedDepartTime = it
                renderTimeField(btnDepartTime, it)
            }
        }
        btnDepartTime.setOnLongClickListener {
            selectedDepartTime = ""
            renderTimeField(btnDepartTime, "")
            true
        }

        btnArriveTime.setOnClickListener {
            pickTime(selectedArriveTime.ifEmpty { selectedDepartTime }) {
                selectedArriveTime = it
                renderTimeField(btnArriveTime, it)
            }
        }
        btnArriveTime.setOnLongClickListener {
            selectedArriveTime = ""
            renderTimeField(btnArriveTime, "")
            true
        }

        btnSpotTime.setOnClickListener {
            pickTime(selectedSpotTime) {
                selectedSpotTime = it
                renderTimeField(btnSpotTime, it)
            }
        }
        btnSpotTime.setOnLongClickListener {
            selectedSpotTime = ""
            renderTimeField(btnSpotTime, "")
            true
        }

        fun updateCategoryUI() {
            val map = listOf(
                ItemCategory.TRANSPORT to tabTransport,
                ItemCategory.SPOT to tabSpot,
                ItemCategory.HOTEL to tabHotel,
                ItemCategory.NOTE to tabNote
            )
            for ((cat, btn) in map) {
                if (cat == currentCategory) {
                    btn.setBackgroundResource(R.drawable.btn_primary_bg)
                    btn.setTextColor(Color.WHITE)
                } else {
                    btn.setBackgroundResource(R.drawable.btn_subtle_bg)
                    btn.setTextColor(textPrimary)
                }
            }
            fieldsTransport.visibility = if (currentCategory == ItemCategory.TRANSPORT) View.VISIBLE else View.GONE
            fieldsSpot.visibility = if (currentCategory == ItemCategory.SPOT) View.VISIBLE else View.GONE
            fieldsHotel.visibility = if (currentCategory == ItemCategory.HOTEL) View.VISIBLE else View.GONE
            fieldsNote.visibility = if (currentCategory == ItemCategory.NOTE) View.VISIBLE else View.GONE
        }

        if (isEditing) {
            formTypeRow.visibility = View.GONE
            when (initialCategory) {
                ItemCategory.TRANSPORT -> {
                    val lines = day.transport.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    val raw = lines.getOrNull(editIndex!!) ?: ""
                    val leg = TripParser.parseTransportLeg(raw)
                    etService.setText(leg.serviceName)
                    selectedDepartTime = leg.departTime
                    selectedArriveTime = leg.arriveTime
                    renderTimeField(btnDepartTime, selectedDepartTime)
                    renderTimeField(btnArriveTime, selectedArriveTime)
                    etOrigin.setText(leg.origin.ifEmpty { raw })
                    etDestination.setText(leg.destination)
                }
                ItemCategory.SPOT -> {
                    val lines = day.spots.map { it.trim() }.filter { it.isNotEmpty() }
                    val raw = lines.getOrNull(editIndex!!) ?: ""
                    val (t, name) = TripParser.extractSpotTimeAndName(raw)
                    selectedSpotTime = t
                    renderTimeField(btnSpotTime, selectedSpotTime)
                    etSpotName.setText(name)
                }
                ItemCategory.HOTEL -> {
                    val lines = day.hotel.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    etHotelName.setText(lines.getOrNull(editIndex!!) ?: "")
                }
                ItemCategory.NOTE -> {
                    val lines = day.note.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    etNoteText.setText(lines.getOrNull(editIndex!!) ?: "")
                }
            }
        } else {
            formTypeRow.visibility = View.VISIBLE
            tabTransport.setOnClickListener { currentCategory = ItemCategory.TRANSPORT; updateCategoryUI() }
            tabSpot.setOnClickListener { currentCategory = ItemCategory.SPOT; updateCategoryUI() }
            tabHotel.setOnClickListener { currentCategory = ItemCategory.HOTEL; updateCategoryUI() }
            tabNote.setOnClickListener { currentCategory = ItemCategory.NOTE; updateCategoryUI() }
        }

        updateCategoryUI()

        val dialogTitle = if (isEditing) {
            "编辑${categoryTitle(initialCategory)}（${day.date}）"
        } else {
            "添加行程项（${day.date}）"
        }

        AlertDialog.Builder(this)
            .setTitle(dialogTitle)
            .setView(dialogView)
            .setNegativeButton("取消", null)
            .setPositiveButton(if (isEditing) "保存修改" else "添加") { _, _ ->
                when (currentCategory) {
                    ItemCategory.TRANSPORT -> {
                        val line = TripParser.formatTransportLine(
                            serviceName = etService.text.toString(),
                            departTime = selectedDepartTime,
                            arriveTime = selectedArriveTime,
                            origin = etOrigin.text.toString(),
                            destination = etDestination.text.toString()
                        )
                        if (line.isBlank()) {
                            Toast.makeText(this, "请至少填写起点或车次信息", Toast.LENGTH_SHORT).show()
                            return@setPositiveButton
                        }
                        val list = day.transport.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                        if (isEditing && editIndex!! in list.indices) {
                            list[editIndex] = line
                        } else {
                            list.add(line)
                        }
                        loadedTrips[selectedDayIndex] = day.copy(transport = list.joinToString("\n"))
                    }
                    ItemCategory.SPOT -> {
                        val name = etSpotName.text.toString().trim()
                        if (name.isEmpty()) {
                            Toast.makeText(this, "请输入景点或餐厅名称", Toast.LENGTH_SHORT).show()
                            return@setPositiveButton
                        }
                        val line = if (selectedSpotTime.isNotEmpty()) "$selectedSpotTime $name" else name
                        val list = day.spots.map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                        if (isEditing && editIndex!! in list.indices) {
                            list[editIndex] = line
                        } else {
                            list.add(line)
                        }
                        loadedTrips[selectedDayIndex] = day.copy(spots = list)
                    }
                    ItemCategory.HOTEL -> {
                        val hotel = etHotelName.text.toString().trim()
                        if (hotel.isEmpty()) {
                            Toast.makeText(this, "请输入酒店名称", Toast.LENGTH_SHORT).show()
                            return@setPositiveButton
                        }
                        val list = day.hotel.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                        if (isEditing && editIndex!! in list.indices) {
                            list[editIndex] = hotel
                        } else {
                            list.add(hotel)
                        }
                        loadedTrips[selectedDayIndex] = day.copy(hotel = list.joinToString("\n"))
                    }
                    ItemCategory.NOTE -> {
                        val note = etNoteText.text.toString().trim().replace("\n", " ")
                        if (note.isEmpty()) {
                            Toast.makeText(this, "请输入备注内容", Toast.LENGTH_SHORT).show()
                            return@setPositiveButton
                        }
                        val list = day.note.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                        if (isEditing && editIndex!! in list.indices) {
                            list[editIndex] = note
                        } else {
                            list.add(note)
                        }
                        loadedTrips[selectedDayIndex] = day.copy(note = list.joinToString("\n"))
                    }
                }
                commitTripsAndSync(if (isEditing) "已更新并同步小组件" else "已添加并同步小组件")
            }
            .show()
    }

    private fun confirmDeleteItem(card: EditableCard) {
        AlertDialog.Builder(this)
            .setTitle("删除这条${card.tagLabel}？")
            .setMessage(card.title)
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                val day = loadedTrips[selectedDayIndex]
                when (card.category) {
                    ItemCategory.TRANSPORT -> {
                        val list = day.transport.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                        if (card.indexInCategory in list.indices) list.removeAt(card.indexInCategory)
                        loadedTrips[selectedDayIndex] = day.copy(transport = list.joinToString("\n"))
                    }
                    ItemCategory.HOTEL -> {
                        val list = day.hotel.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                        if (card.indexInCategory in list.indices) list.removeAt(card.indexInCategory)
                        loadedTrips[selectedDayIndex] = day.copy(hotel = list.joinToString("\n"))
                    }
                    ItemCategory.SPOT -> {
                        val list = day.spots.map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                        if (card.indexInCategory in list.indices) list.removeAt(card.indexInCategory)
                        loadedTrips[selectedDayIndex] = day.copy(spots = list)
                    }
                    ItemCategory.NOTE -> {
                        val list = day.note.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                        if (card.indexInCategory in list.indices) list.removeAt(card.indexInCategory)
                        loadedTrips[selectedDayIndex] = day.copy(note = list.joinToString("\n"))
                    }
                }
                commitTripsAndSync("已删除并同步小组件")
            }
            .show()
    }

    private fun categoryTitle(cat: ItemCategory): String = when (cat) {
        ItemCategory.TRANSPORT -> "交通"
        ItemCategory.SPOT -> "景点"
        ItemCategory.HOTEL -> "酒店"
        ItemCategory.NOTE -> "备注"
    }

    private fun openGoogleMapsNavigation(destinationQuery: String) {
        val encodedDestination = Uri.encode(destinationQuery)
        val directionsUri = Uri.parse(
            "https://www.google.com/maps/dir/?api=1&destination=$encodedDestination"
        )
        val googleMapsIntent = Intent(Intent.ACTION_VIEW, directionsUri).apply {
            setPackage("com.google.android.apps.maps")
        }
        try {
            startActivity(googleMapsIntent)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, directionsUri))
            } catch (_: Exception) {
                Toast.makeText(this, "未找到 Google 地图或可用浏览器", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openGoogleMapsTransitRoute(
        origin: String,
        destination: String,
        date: String,
        departTime: String
    ) {
        val tip = if (departTime.isNotEmpty()) {
            "请在顶部将出发时间改为：$date $departTime"
        } else {
            "请在顶部确认出发日期：$date"
        }
        Toast.makeText(this, tip, Toast.LENGTH_LONG).show()

        val transitUri = Uri.parse(
            "https://www.google.com/maps/dir/?api=1" +
                "&origin=${Uri.encode(origin)}" +
                "&destination=${Uri.encode(destination)}" +
                "&travelmode=transit"
        )
        val googleMapsIntent = Intent(Intent.ACTION_VIEW, transitUri).apply {
            setPackage("com.google.android.apps.maps")
        }
        try {
            startActivity(googleMapsIntent)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, transitUri))
            } catch (_: Exception) {
                Toast.makeText(this, "未找到 Google 地图或可用浏览器", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openUmetripForFlight(action: FlightAction) {
        val codeToCopy = action.flightCode.ifEmpty { action.origin }
        if (codeToCopy.isNotEmpty()) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("flight_code", codeToCopy))
        }

        val launchIntent = packageManager.getLaunchIntentForPackage(PKG_UMETRIP)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (codeToCopy.isNotEmpty()) {
                Toast.makeText(
                    this,
                    "已复制 $codeToCopy，正在打开航旅纵横（粘贴或点弹窗即可查询）",
                    Toast.LENGTH_LONG
                ).show()
            }
            try {
                startActivity(launchIntent)
                return
            } catch (_: Exception) {
                // Fall through
            }
        }

        val query = if (action.flightCode.isNotEmpty()) {
            "${action.flightCode} flight status"
        } else {
            "${action.origin} flight status".trim()
        }
        val fallbackUrl = "https://www.google.com/search?q=${Uri.encode(query)}"
        Toast.makeText(this, "未检测到航旅纵横，已打开实时航班动态页", Toast.LENGTH_SHORT).show()
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)))
        } catch (_: Exception) {
            Toast.makeText(this, "无法打开航旅纵横或浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openNearbySearchInGoogleMaps(keyword: String) {
        val encodedQuery = Uri.encode(keyword)
        val searchUri = Uri.parse(
            "https://www.google.com/maps/search/?api=1&query=$encodedQuery"
        )
        val googleMapsIntent = Intent(Intent.ACTION_VIEW, searchUri).apply {
            setPackage("com.google.android.apps.maps")
        }
        try {
            startActivity(googleMapsIntent)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, searchUri))
            } catch (_: Exception) {
                Toast.makeText(this, "未找到 Google 地图或可用浏览器", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showExchangeRateDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_exchange_rate, null)
        val rates = listOf(0.0410, 0.0415, 0.0420, 0.0430, 0.0435)
        val rateLabels = listOf("0.0410", "0.0415", "0.0420", "0.0430", "0.0435")
        val rateButtons = listOf<TextView>(
            dialogView.findViewById(R.id.btn_rate_1),
            dialogView.findViewById(R.id.btn_rate_2),
            dialogView.findViewById(R.id.btn_rate_3),
            dialogView.findViewById(R.id.btn_rate_4),
            dialogView.findViewById(R.id.btn_rate_5)
        )
        val etJpy = dialogView.findViewById<EditText>(R.id.et_jpy_amount)
        val tvResult = dialogView.findViewById<TextView>(R.id.tv_cny_result)
        val tvFormula = dialogView.findViewById<TextView>(R.id.tv_rate_formula)

        val prefs = getSharedPreferences(PREFS_TRIPKIT, Context.MODE_PRIVATE)
        var selectedIndex = prefs.getInt(KEY_JPY_RATE_INDEX, 2).coerceIn(0, rates.lastIndex)

        fun updateCalculation() {
            val rate = rates[selectedIndex]
            val rateLabel = rateLabels[selectedIndex]
            tvFormula.text = "参考汇率：1 日元 = $rateLabel 人民币"
            val jpy = etJpy.text.toString().trim().toDoubleOrNull() ?: 0.0
            val cny = jpy * rate
            tvResult.text = String.format(Locale.CHINA, "≈ ¥ %.2f 人民币", cny)
        }

        fun updateRateButtons() {
            val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
            for (i in rateButtons.indices) {
                val btn = rateButtons[i]
                if (i == selectedIndex) {
                    btn.setBackgroundResource(R.drawable.btn_primary_bg)
                    btn.setTextColor(Color.WHITE)
                } else {
                    btn.setBackgroundResource(R.drawable.btn_subtle_bg)
                    btn.setTextColor(textPrimary)
                }
            }
            updateCalculation()
        }

        for (i in rateButtons.indices) {
            rateButtons[i].setOnClickListener {
                selectedIndex = i
                prefs.edit().putInt(KEY_JPY_RATE_INDEX, selectedIndex).apply()
                updateRateButtons()
            }
        }

        dialogView.findViewById<TextView>(R.id.btn_quick_500).setOnClickListener {
            etJpy.setText("500")
            etJpy.setSelection(etJpy.text.length)
        }
        dialogView.findViewById<TextView>(R.id.btn_quick_1000).setOnClickListener {
            etJpy.setText("1000")
            etJpy.setSelection(etJpy.text.length)
        }
        dialogView.findViewById<TextView>(R.id.btn_quick_5000).setOnClickListener {
            etJpy.setText("5000")
            etJpy.setSelection(etJpy.text.length)
        }
        dialogView.findViewById<TextView>(R.id.btn_quick_clear).setOnClickListener {
            etJpy.setText("")
        }

        etJpy.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { updateCalculation() }
        })

        updateRateButtons()

        AlertDialog.Builder(this)
            .setTitle("💴 日元 → 人民币换算")
            .setView(dialogView)
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun showDateRangePicker() {
        val picker = MaterialDatePicker.Builder.dateRangePicker()
            .setTitleText("选择出发日期与返程日期")
            .build()

        picker.addOnPositiveButtonClickListener { selection ->
            val startUtc = selection.first ?: return@addOnPositiveButtonClickListener
            val endUtc = selection.second ?: return@addOnPositiveButtonClickListener

            val totalDays = TripRepository.countDaysInclusive(startUtc, endUtc)
            if (totalDays > 60) {
                Toast.makeText(this, "单次最多支持生成 60 天行程模板", Toast.LENGTH_LONG).show()
                return@addOnPositiveButtonClickListener
            }

            val startStr = TripRepository.formatUtcDate(startUtc)
            val endStr = TripRepository.formatUtcDate(endUtc)

            if (etMarkdown.text.toString().isNotBlank()) {
                AlertDialog.Builder(this)
                    .setTitle("是否用新日期的模板覆盖当前行程？")
                    .setMessage("将生成 $startStr 至 $endStr（共 $totalDays 天）的新行程模板，当前行程内容将被覆盖。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认覆盖") { _, _ ->
                        applyDateRangeTemplate(startUtc, endUtc, startStr, endStr, totalDays)
                    }
                    .show()
            } else {
                applyDateRangeTemplate(startUtc, endUtc, startStr, endStr, totalDays)
            }
        }

        picker.show(supportFragmentManager, "travel_date_range_picker")
    }

    private fun applyDateRangeTemplate(
        startUtc: Long,
        endUtc: Long,
        startStr: String,
        endStr: String,
        totalDays: Int
    ) {
        val resetData = TripRepository.resetToDateRangeTemplate(this, startUtc, endUtc)
        TravelWidgetProvider.refreshAllWidgets(this)
        loadedTrips = resetData.trips.toMutableList()
        lastSavedMarkdown = resetData.rawMarkdown
        tvSourceStatus.text = "空白引导模板 · 共 ${loadedTrips.size} 天"

        isUpdatingEditorText = true
        etMarkdown.setText(resetData.rawMarkdown)
        isUpdatingEditorText = false
        updateUnsavedIndicator()

        selectedDayIndex = 0
        PlatformQueryScheduler.scheduleTodayPlatformQueries(this, loadedTrips)
        renderCurrentDayCards()
        isMarkdownMode = false
        applyModeVisuals()

        Toast.makeText(
            this,
            "已生成 $startStr 至 $endStr（共 $totalDays 天）模板，可直接添加行程",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun saveEditedMarkdown(switchToQuick: Boolean) {
        val content = etMarkdown.text.toString()
        val parsedDays = TripParser.parse(content)
        if (parsedDays.isEmpty()) {
            Toast.makeText(
                this,
                "保存失败：未解析到有效行程（请确保包含 ## YYYY-MM-DD 标题）",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        TripRepository.saveImportedMarkdown(this, content)
        TravelWidgetProvider.refreshAllWidgets(this)
        loadedTrips = parsedDays.toMutableList()
        lastSavedMarkdown = content
        tvSourceStatus.text = "我的行程 · 共 ${loadedTrips.size} 天"
        selectedDayIndex = selectedDayIndex.coerceIn(0, loadedTrips.lastIndex)
        updateUnsavedIndicator()
        PlatformQueryScheduler.scheduleTodayPlatformQueries(this, loadedTrips)
        renderCurrentDayCards()

        if (switchToQuick) {
            isMarkdownMode = false
            hideKeyboard()
            applyModeVisuals()
        }

        Toast.makeText(
            this,
            "已保存 ${parsedDays.size} 天行程，并同步刷新小组件",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun openMarkdownPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQUEST_CODE_OPEN_TRIP_MD)
    }

    @Deprecated("Using standard Activity result API for minimal dependency footprint")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CODE_OPEN_TRIP_MD && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            importTripFromUri(uri)
        }
    }

    private fun importTripFromUri(uri: Uri) {
        try {
            val content = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            } ?: ""

            val parsedDays = TripParser.parse(content)
            if (parsedDays.isEmpty()) {
                Toast.makeText(
                    this,
                    "未解析到有效行程（请检查是否包含 ## YYYY-MM-DD 标题）",
                    Toast.LENGTH_LONG
                ).show()
                return
            }

            TripRepository.saveImportedMarkdown(this, content)
            TravelWidgetProvider.refreshAllWidgets(this)
            loadAndRenderAll(null)
            isMarkdownMode = false
            hideKeyboard()
            applyModeVisuals()

            Toast.makeText(
                this,
                "导入成功：共 ${parsedDays.size} 天行程，已刷新桌面小组件",
                Toast.LENGTH_SHORT
            ).show()
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "读取文件失败：${e.localizedMessage ?: "未知错误"}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    companion object {
        private const val REQUEST_CODE_OPEN_TRIP_MD = 1001
        private const val MENU_ID_PICK_DATES = 3001
        private const val MENU_ID_IMPORT_MD = 3002
        private const val MENU_ID_ADD_DAY = 3003
        private const val MENU_ID_DELETE_DAY = 3004
        private const val COLLAPSE_THRESHOLD = 1
        private const val PREFS_TRIPKIT = "tripkit_prefs"
        private const val KEY_JPY_RATE_INDEX = "jpy_rate_index"
        private const val PKG_UMETRIP = "com.umetrip.android.msky.app"
        const val EXTRA_DAY_INDEX = "extra_day_index"
        const val EXTRA_DAY_DATE = "extra_day_date"
    }
}
