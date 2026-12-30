package com.raceiq.pro.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VerdictType
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * প্রোগ্রাম্যাটিক ডার্ক-টেলিমেট্রি ফ্লোটিং বাবল ও এক্সপ্যান্ডেবল HUD (Theme.MaterialComponents নির্ভরতা ছাড়াই)
 */
@SuppressLint("UseSwitchCompatOrMaterialCode")
internal class OverlayHudViewHolder(
    private val context: Context,
    private val onDragMove: (dx: Int, dy: Int) -> Unit,
    private val onDragEnd: () -> Unit,
    private val onCycleTrack: () -> Unit,
    private val onCycleSlot: () -> Unit,
    private val onCycleVehicle: (slotIndex: Int) -> Unit,
    private val onQuickWinner: (Vehicle) -> Unit,
    private val onScanNow: () -> Unit,
    private val onToggleAutoCapture: (Boolean) -> Unit,
    private val onOpenApp: () -> Unit,
    private val onStopOverlay: () -> Unit,
    initialScale: Float = 1.0f,
    private val onScalePreview: (Float) -> Unit = {},
    private val onScaleCommit: (Float) -> Unit = {}
) {
    val rootView: FrameLayout = FrameLayout(context)

    private val bubbleContainer: LinearLayout
    private val bubblePickText: TextView
    private val bubbleSubText: TextView

    private val hudContainer: LinearLayout
    private val headerBar: LinearLayout
    private val titleText: TextView
    private val minusBtn: TextView
    private val scaleBadge: TextView
    private val plusBtn: TextView
    private val accuracyBadge: TextView
    private val minimizeBtn: TextView
    private val closeBtn: TextView
    private val statusText: TextView

    private val chipTrack: TextView
    private val chipSlot: TextView
    private val chipCarViews = mutableListOf<TextView>()

    private val bodyScroll: ScrollView
    private val roadCard: LinearLayout
    private val roadTitleText: TextView
    private val roadDetailText: TextView
    private val roadNextText: TextView

    private val verdictBanner: LinearLayout
    private val verdictTitle: TextView
    private val verdictReason: TextView
    private val valueBetText: TextView
    private val psychText: TextView
    private val betFlowText: TextView
    private val judgeText: TextView

    private data class CarRowViews(
        val container: LinearLayout,
        val titleText: TextView,
        val oddsText: TextView,
        val winPctText: TextView,
        val progressBar: ProgressBar,
        val winButton: TextView
    )

    private val carRows = mutableListOf<CarRowViews>()
    private val scanButton: TextView
    private val autoLabel: TextView
    private val autoSwitch: Switch
    private val openAppButton: TextView
    private val resizeHandle: TextView

    private var isExpanded: Boolean = true
    private var suppressSwitchCallback: Boolean = false
    private var hudScale: Float = initialScale.coerceIn(MIN_HUD_SCALE, MAX_HUD_SCALE)
    private var isResizingByDrag: Boolean = false

    init {
        // ১. মিনিমাইজড ফ্লোটিং বাবল
        bubbleContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val size = sdp(56)
            layoutParams = FrameLayout.LayoutParams(size, size)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_BG_DARK)
                setStroke(dp(2), COLOR_CYAN)
            }
            elevation = dp(8).toFloat()
            padding(dp(4))
        }
        bubblePickText = TextView(context).apply {
            text = "IQ"
            setTextColor(COLOR_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(13f))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
        }
        bubbleSubText = TextView(context).apply {
            text = "LIVE"
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(9f))
            gravity = Gravity.CENTER
            maxLines = 1
        }
        bubbleContainer.addView(bubblePickText)
        bubbleContainer.addView(bubbleSubText)
        attachDragTouchListener(bubbleContainer) { toggleExpanded(true) }

        // ২. এক্সপ্যান্ডেবল HUD কার্ড
        hudContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val maxHudWidth = computeHudWidthPx(hudScale)
            layoutParams = FrameLayout.LayoutParams(maxHudWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            background = roundedDrawable(COLOR_BG_DARK, dp(16), strokeWidthPx = dp(1), strokeColor = COLOR_BORDER_CYAN)
            elevation = dp(10).toFloat()
            setPadding(sdp(10), sdp(8), sdp(10), sdp(10))
        }

        // হেডার (ড্র্যাগ হ্যান্ডেল + সাইজ −/+ + অ্যাকিউরেসি + মিনিমাইজ/ক্লোজ)
        headerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(dp(2), dp(2), dp(2), sdp(6))
        }
        titleText = TextView(context).apply {
            text = "RaceIQ Live"
            setTextColor(COLOR_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(12.5f))
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        minusBtn = createSizeButton("−") {
            stepHudScale(-0.08f)
        }
        scaleBadge = TextView(context).apply {
            text = "${(hudScale * 100).toInt()}%"
            setTextColor(COLOR_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(9.5f))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(3), dp(2), dp(3), dp(2))
            setOnClickListener { cyclePresetScale() }
        }
        plusBtn = createSizeButton("+") {
            stepHudScale(+0.08f)
        }
        accuracyBadge = TextView(context).apply {
            text = "0R"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(9.5f))
            typeface = Typeface.DEFAULT_BOLD
            background = roundedDrawable(COLOR_SURFACE, dp(7), strokeWidthPx = dp(1), strokeColor = 0xFF263653.toInt())
            setPadding(dp(5), dp(2), dp(5), dp(2))
        }
        minimizeBtn = createHeaderIconButton("—") { toggleExpanded(false) }
        closeBtn = createHeaderIconButton("✕", COLOR_RED) { onStopOverlay() }
        headerBar.addView(titleText)
        headerBar.addView(minusBtn)
        headerBar.addView(scaleBadge)
        headerBar.addView(plusBtn)
        headerBar.addView(space(dp(4)))
        headerBar.addView(accuracyBadge)
        headerBar.addView(space(dp(4)))
        headerBar.addView(minimizeBtn)
        headerBar.addView(space(dp(3)))
        headerBar.addView(closeBtn)
        attachDragTouchListener(headerBar, null)
        hudContainer.addView(headerBar)

        // স্ট্যাটাস টেক্সট
        statusText = TextView(context).apply {
            text = "স্ক্যান অপেক্ষায়..."
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(11f))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), 0, dp(2), sdp(5))
        }
        hudContainer.addView(statusText)

        // ম্যানুয়াল চিপ রো ১: Track + Slot
        val trackRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        chipTrack = createChip("TRK: ?", weight = 1.2f) { onCycleTrack() }
        chipSlot = createChip("SLOT: মাঝ", weight = 0.8f) { onCycleSlot() }
        trackRow.addView(chipTrack)
        trackRow.addView(space(dp(5)))
        trackRow.addView(chipSlot)
        hudContainer.addView(trackRow)
        hudContainer.addView(spaceVertical(dp(5)))

        // ম্যানুয়াল চিপ রো ২: C1 | C2 | C3
        val carsChipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        for (i in 0..2) {
            val chip = createChip("C${i + 1}: ?", weight = 1f) { onCycleVehicle(i) }
            chipCarViews += chip
            carsChipRow.addView(chip)
            if (i < 2) carsChipRow.addView(space(dp(5)))
        }
        hudContainer.addView(carsChipRow)
        hudContainer.addView(spaceVertical(dp(6)))

        // স্ক্রলযোগ্য ভার্ডিক্ট + র‍্যাংকড কার সেকশন
        bodyScroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            post { clampBodyScrollHeight() }
        }
        val bodyContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // লাইভ রোড % ও আসন্ন রোড পূর্বাভাস বক্স
        roadCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(COLOR_SURFACE, dp(9), strokeWidthPx = dp(1), strokeColor = 0xFF284266.toInt())
            setPadding(sdp(8), sdp(5), sdp(8), sdp(5))
        }
        roadTitleText = TextView(context).apply {
            text = "রোড বিশ্লেষণ ও পূর্বাভাস:"
            setTextColor(COLOR_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10f))
            typeface = Typeface.DEFAULT_BOLD
        }
        roadDetailText = TextView(context).apply {
            text = "গেম স্ক্রিন স্ক্যানের অপেক্ষায়"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(11f))
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        roadNextText = TextView(context).apply {
            visibility = View.GONE
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(9.5f))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        roadCard.addView(roadTitleText)
        roadCard.addView(roadDetailText)
        roadCard.addView(roadNextText)
        bodyContent.addView(roadCard)
        bodyContent.addView(spaceVertical(dp(5)))

        // ভার্ডিক্ট + সর্বোচ্চ বিচারক ব্যানার
        verdictBanner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(COLOR_SURFACE, dp(10), strokeWidthPx = dp(1), strokeColor = COLOR_BORDER_MUTED)
            setPadding(sdp(8), sdp(6), sdp(8), sdp(6))
        }
        verdictTitle = TextView(context).apply {
            text = "গেম ওপেন করে স্ক্যান দিন"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(12.5f))
            typeface = Typeface.DEFAULT_BOLD
        }
        verdictReason = TextView(context).apply {
            text = "ট্র্যাক ও ৩ গাড়ি দেখা গেলেই লাইভ প্রেডিকশন দেখাবে"
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        valueBetText = TextView(context).apply {
            visibility = View.GONE
            setTextColor(COLOR_AMBER)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))
            typeface = Typeface.DEFAULT_BOLD
        }
        psychText = TextView(context).apply {
            visibility = View.GONE
            setTextColor(COLOR_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10f))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        betFlowText = TextView(context).apply {
            visibility = View.GONE
            setTextColor(COLOR_AMBER)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(9.8f))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        judgeText = TextView(context).apply {
            visibility = View.GONE
            setTextColor(COLOR_GREEN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        verdictBanner.addView(verdictTitle)
        verdictBanner.addView(verdictReason)
        verdictBanner.addView(valueBetText)
        verdictBanner.addView(psychText)
        verdictBanner.addView(betFlowText)
        verdictBanner.addView(judgeText)
        bodyContent.addView(verdictBanner)
        bodyContent.addView(spaceVertical(dp(6)))

        // ৩ গাড়ির র‍্যাংক + ১-ট্যাপ WIN বাটন
        for (i in 0..2) {
            val row = createCarRow()
            carRows += row
            bodyContent.addView(row.container)
            if (i < 2) bodyContent.addView(spaceVertical(dp(5)))
        }
        bodyScroll.addView(bodyContent)
        hudContainer.addView(bodyScroll)
        hudContainer.addView(spaceVertical(dp(7)))

        // ফুটার কন্ট্রোল (Scan, Auto, App, Corner Resize Grip ◢)
        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        scanButton = TextView(context).apply {
            text = "স্ক্যান"
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(11f))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedDrawable(COLOR_CYAN, dp(9))
            setPadding(sdp(8), sdp(6), sdp(8), sdp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onScanNow() }
        }
        val autoWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedDrawable(COLOR_SURFACE, dp(9))
            setPadding(dp(6), dp(2), dp(4), dp(2))
        }
        autoLabel = TextView(context).apply {
            text = "অটো"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10f))
        }
        autoSwitch = Switch(context).apply {
            isChecked = true
            setOnCheckedChangeListener { _, isChecked ->
                if (!suppressSwitchCallback) {
                    onToggleAutoCapture(isChecked)
                }
            }
        }
        autoWrap.addView(autoLabel)
        autoWrap.addView(autoSwitch)

        openAppButton = TextView(context).apply {
            text = "অ্যাপ"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedDrawable(COLOR_SURFACE, dp(9), strokeWidthPx = dp(1), strokeColor = COLOR_BORDER_MUTED)
            setPadding(sdp(8), sdp(6), sdp(8), sdp(6))
            setOnClickListener { onOpenApp() }
        }

        resizeHandle = TextView(context).apply {
            text = "◢"
            setTextColor(COLOR_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedDrawable(COLOR_SURFACE, dp(8), strokeWidthPx = dp(1), strokeColor = COLOR_BORDER_CYAN)
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        attachResizeTouchListener(resizeHandle)

        footerRow.addView(scanButton)
        footerRow.addView(space(dp(5)))
        footerRow.addView(autoWrap)
        footerRow.addView(space(dp(5)))
        footerRow.addView(openAppButton)
        footerRow.addView(space(dp(5)))
        footerRow.addView(resizeHandle)
        hudContainer.addView(footerRow)

        rootView.addView(bubbleContainer)
        rootView.addView(hudContainer)
        applyHudScale(hudScale)
        toggleExpanded(true)
    }

    fun toggleExpanded(expanded: Boolean) {
        isExpanded = expanded
        bubbleContainer.visibility = if (expanded) View.GONE else View.VISIBLE
        hudContainer.visibility = if (expanded) View.VISIBLE else View.GONE
        if (expanded) {
            bodyScroll.post { clampBodyScrollHeight() }
        }
    }

    fun isHudExpanded(): Boolean = isExpanded

    fun currentHudScale(): Float = hudScale

    fun applyHudScale(newScale: Float) {
        val clamped = newScale.coerceIn(MIN_HUD_SCALE, MAX_HUD_SCALE)
        hudScale = clamped
        scaleBadge.text = "${(clamped * 100).toInt()}%"

        val bubbleSize = dp((56 * clamped).roundToInt().coerceIn(40, 84))
        bubbleContainer.layoutParams = bubbleContainer.layoutParams.apply {
            width = bubbleSize
            height = bubbleSize
        }
        bubblePickText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(13f))
        bubbleSubText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(9f))

        hudContainer.layoutParams = hudContainer.layoutParams.apply {
            width = computeHudWidthPx(clamped)
        }
        hudContainer.setPadding(sdp(10), sdp(8), sdp(10), sdp(10))

        titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(12.5f))
        scaleBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(9.5f))
        accuracyBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(9.5f))
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(11f))

        chipTrack.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))
        chipSlot.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))
        chipTrack.setPadding(sdp(6), sdp(5), sdp(6), sdp(5))
        chipSlot.setPadding(sdp(6), sdp(5), sdp(6), sdp(5))
        chipCarViews.forEach { chip ->
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))
            chip.setPadding(sdp(5), sdp(5), sdp(5), sdp(5))
        }

        roadCard.setPadding(sdp(8), sdp(5), sdp(8), sdp(5))
        roadTitleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10f))
        roadDetailText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(11f))
        roadNextText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(9.5f))

        verdictBanner.setPadding(sdp(8), sdp(6), sdp(8), sdp(6))
        verdictTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(12.5f))
        verdictReason.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))
        valueBetText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))
        psychText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10f))
        betFlowText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(9.8f))
        judgeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))

        carRows.forEach { row ->
            row.container.setPadding(sdp(8), sdp(6), sdp(8), sdp(6))
            row.titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(11.5f))
            row.oddsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))
            row.winPctText.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(11.5f))
            row.winButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10f))
            row.winButton.setPadding(sdp(7), sdp(3), sdp(7), sdp(3))
        }

        scanButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(11f))
        scanButton.setPadding(sdp(8), sdp(6), sdp(8), sdp(6))
        autoLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10f))
        openAppButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, ssp(10.5f))
        openAppButton.setPadding(sdp(8), sdp(6), sdp(8), sdp(6))

        bodyScroll.layoutParams = bodyScroll.layoutParams.apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        bodyScroll.post { clampBodyScrollHeight() }
        rootView.requestLayout()
    }

    fun render(state: LiveOverlayState) {
        if (!isResizingByDrag && abs(state.hudScale - hudScale) > 0.015f) {
            applyHudScale(state.hudScale)
        }
        val topPick = state.prediction?.supremeJudge?.finalPick
            ?: state.prediction?.primaryPick
            ?: state.prediction?.mathLeader
        bubblePickText.text = topPick?.let { shortVehicleName(it) } ?: "IQ"
        bubbleSubText.text = when {
            state.detectedWinner != null -> "WIN"
            state.isScanning -> "SCAN"
            state.hasProjection && state.isAutoCaptureEnabled -> "AUTO"
            state.hasProjection -> "LIVE"
            else -> "OFF"
        }

        val accStr = state.accuracyPct?.let { "$it% (${state.roundsTrained}R)" } ?: "${state.roundsTrained}R"
        accuracyBadge.text = accStr
        statusText.text = state.statusMessage

        chipTrack.text = "TRK: ${state.knownTrack?.label ?: "?"}"
        val slotShort = when (state.knownSlot) {
            TrackSlot.LEFT -> "বাম"
            TrackSlot.MIDDLE -> "মাঝ"
            TrackSlot.RIGHT -> "ডান"
            null -> "মাঝ"
        }
        chipSlot.text = "স্লট: $slotShort"

        for (i in 0..2) {
            val car = state.cards.getOrNull(i)?.vehicle
            chipCarViews[i].text = "C${i + 1}: ${car?.let { shortVehicleName(it) } ?: "?"}"
        }

        val ongoing = state.ongoingSegments
        val forecast = state.upcomingRoadPrediction
        if (ongoing.isNotEmpty()) {
            roadTitleText.text = "লাইভ চলমান রোড (১০০% মাপা):"
            roadTitleText.setTextColor(COLOR_CYAN)
            roadDetailText.text = ongoing.joinToString("  |  ") { seg ->
                "${seg.trackType.label} ${String.format(Locale.US, "%.0f", seg.percentage)}%"
            }
            if (forecast != null) {
                roadNextText.visibility = View.VISIBLE
                roadNextText.text = "পরবর্তী অনুমান: ${forecast.summary}"
            } else {
                roadNextText.visibility = View.GONE
            }
        } else if (forecast != null) {
            roadTitleText.text = "আসন্ন রোড ও % পূর্বাভাস (${forecast.confidencePct.toInt()}%):"
            roadTitleText.setTextColor(COLOR_AMBER)
            roadDetailText.text = forecast.summary
            roadNextText.visibility = View.GONE
        } else {
            roadTitleText.text = "রোড বিশ্লেষণ অপেক্ষায়..."
            roadTitleText.setTextColor(COLOR_TEXT_SECONDARY)
            roadDetailText.text = "গেমে স্ক্রিন আনলেই ৬টি রোডের ধরন ও % দেখাবে"
            roadNextText.visibility = View.GONE
        }

        val pred = state.prediction
        if (pred == null) {
            verdictBanner.background = roundedDrawable(COLOR_SURFACE, dp(10), dp(1), COLOR_BORDER_MUTED)
            verdictTitle.text = if (state.hasProjection) "গেম স্ক্রিন স্ক্যান হচ্ছে..." else "ক্যাপচার অনুমতি দিন"
            verdictTitle.setTextColor(COLOR_TEXT_PRIMARY)
            verdictReason.text = state.statusMessage
            valueBetText.visibility = View.GONE
            psychText.visibility = View.GONE
            betFlowText.visibility = View.GONE
            judgeText.visibility = View.GONE
        } else {
            val (bg, stroke, titleColor, badge) = when (pred.verdict) {
                VerdictType.HIGH_CONFIDENCE -> Quad(0xFF0B2E26.toInt(), COLOR_GREEN, COLOR_GREEN, "HIGH")
                VerdictType.UPSET_ALERT -> Quad(0xFF2D210B.toInt(), COLOR_AMBER, COLOR_AMBER, "UPSET")
                VerdictType.SKIP -> Quad(COLOR_SURFACE, COLOR_BORDER_MUTED, COLOR_TEXT_SECONDARY, "SKIP")
            }
            verdictBanner.background = roundedDrawable(bg, dp(10), dp(1), stroke)
            val headlinePick = pred.primaryPick?.label ?: "${pred.mathLeader.label} (Skip)"
            verdictTitle.text = "$badge • $headlinePick (${String.format(Locale.US, "%.1f", pred.confidenceMarginPct)}%)"
            verdictTitle.setTextColor(titleColor)
            verdictReason.text = pred.reason

            if (pred.valueBetVehicle != null && pred.valueBetEv != null) {
                valueBetText.visibility = View.VISIBLE
                valueBetText.text = "ভ্যালু: ${pred.valueBetVehicle.label} (EV ${String.format(Locale.US, "%.2f", pred.valueBetEv)}x)"
            } else {
                valueBetText.visibility = View.GONE
            }

            val psych = pred.psychologyReport
            val activeRule = pred.activeTechniques.firstOrNull {
                it.status == com.raceiq.pro.engine.TechniqueStatus.ACTIVE && it.appliesToCurrentRace
            }
            val topSignal = psych?.signals?.firstOrNull()
            if (topSignal != null || activeRule != null) {
                psychText.visibility = View.VISIBLE
                val sigLabel = topSignal?.title ?: psych?.regimeLabel.orEmpty()
                val ruleTag = activeRule?.let { " • রুল: ${it.title}" }.orEmpty()
                val biasScore = psych?.crowdIrrationalityScore?.let { " (বায়াস $it%)" }.orEmpty()
                psychText.text = "সাইকো: $sigLabel$biasScore$ruleTag"
            } else {
                psychText.visibility = View.GONE
            }

            val flow = pred.bettingTimeline ?: state.bettingTimeline
            if (flow != null) {
                betFlowText.visibility = View.VISIBLE
                val prevDeltaTag = flow.previousComparison?.poolVsLastRoundPctDelta?.let { d ->
                    val sign = if (d >= 0.0) "+" else ""
                    " • আগের চেয়ে $sign${String.format(Locale.US, "%.0f", d)}%"
                }.orEmpty()
                val prevWinTag = flow.previousComparison?.lastRoundWinner?.let { w ->
                    if (prevDeltaTag.isEmpty()) " • আগে: ${w.label}" else ""
                }.orEmpty()
                betFlowText.text = if (flow.hasMultiSecondSamples) {
                    "ফ্লো: 0-10s ${String.format(Locale.US, "%.1f", flow.first10sTotalM)}M → 10-20s +${String.format(Locale.US, "%.1f", flow.second10sTotalM)}M | মোট ${String.format(Locale.US, "%.1f", flow.endTotalPoolM)}M (${String.format(Locale.US, "%.2f", flow.overallSpeedMPerSec)} M/s)$prevDeltaTag"
                } else if (flow.endTotalPoolM > 0.0) {
                    "ডায়মন্ড পুল: মোট ${String.format(Locale.US, "%.1f", flow.endTotalPoolM)}M$prevDeltaTag$prevWinTag"
                } else {
                    "তুলনা: ${flow.previousComparison?.comparisonSummary ?: flow.velocityTrendLabel}"
                }
            } else {
                betFlowText.visibility = View.GONE
            }

            val judge = pred.supremeJudge
            if (judge != null) {
                judgeText.visibility = View.VISIBLE
                val jColor = when (judge.finalVerdict) {
                    VerdictType.HIGH_CONFIDENCE -> COLOR_GREEN
                    VerdictType.UPSET_ALERT -> COLOR_AMBER
                    VerdictType.SKIP -> COLOR_TEXT_SECONDARY
                }
                judgeText.setTextColor(jColor)
                val pickLabel = judge.finalPick?.label ?: "SKIP"
                val aiTag = judge.llmAudit?.let { " • 🤖${it.modelDisplayName}" }
                    ?: state.activeAiJudgeLabel?.let { " • $it" }.orEmpty()
                judgeText.text = "বিচারক: $pickLabel (${judge.alignment.label} • ${String.format(Locale.US, "%.0f", judge.finalConfidencePct)}%)$aiTag"
            } else {
                judgeText.visibility = View.GONE
            }
        }

        val ranked = pred?.rankedCars.orEmpty()
        for (i in 0..2) {
            val row = carRows[i]
            val carPred = ranked.getOrNull(i)
            val fallbackCard = state.cards.getOrNull(i)
            val vehicle = carPred?.vehicle ?: fallbackCard?.vehicle

            if (vehicle == null) {
                row.container.visibility = View.GONE
                continue
            }
            row.container.visibility = View.VISIBLE
            val isWinner = state.detectedWinner == vehicle
            val isTopPick = pred?.primaryPick == vehicle
            row.container.background = when {
                isWinner -> roundedDrawable(0xFF0D3327.toInt(), dp(8), dp(1), COLOR_GREEN)
                isTopPick -> roundedDrawable(0xFF0F263B.toInt(), dp(8), dp(1), COLOR_CYAN)
                else -> roundedDrawable(COLOR_SURFACE, dp(8))
            }

            row.titleText.text = if (isWinner) "★ ${vehicle.label}" else "${i + 1}. ${vehicle.label}"
            val oddsValue = carPred?.odds ?: fallbackCard?.liveOdds
            row.oddsText.text = oddsValue?.let { "${String.format(Locale.US, "%.1f", it)}x" } ?: "-"
            val pct = carPred?.winProbabilityPct ?: 0.0
            row.winPctText.text = if (carPred != null) "${String.format(Locale.US, "%.1f", pct)}%" else "--"
            row.progressBar.progress = pct.toInt().coerceIn(0, 100)

            row.winButton.text = if (isWinner) "জয়ী ✓" else "WIN"
            row.winButton.isEnabled = !state.isOutcomeLogged
            row.winButton.alpha = if (state.isOutcomeLogged && !isWinner) 0.45f else 1f
            row.winButton.background = roundedDrawable(
                color = if (isWinner) COLOR_GREEN else 0xFF1F314D.toInt(),
                radiusPx = dp(6)
            )
            row.winButton.setTextColor(if (isWinner) Color.BLACK else COLOR_CYAN)
            row.winButton.setOnClickListener {
                if (!state.isOutcomeLogged) {
                    onQuickWinner(vehicle)
                }
            }
        }

        scanButton.text = when {
            !state.hasProjection -> "স্ক্রিন দিন"
            state.isScanning -> "স্ক্যান..."
            else -> "স্ক্যান"
        }
        scanButton.isEnabled = !state.isScanning

        suppressSwitchCallback = true
        autoSwitch.isChecked = state.isAutoCaptureEnabled
        suppressSwitchCallback = false
    }

    private fun createCarRow(): CarRowViews {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(COLOR_SURFACE, dp(8))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val topLine = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val titleText = TextView(context).apply {
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val oddsText = TextView(context).apply {
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(dp(4), 0, dp(6), 0)
        }
        val winPctText = TextView(context).apply {
            setTextColor(COLOR_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(6), 0)
        }
        val winBtn = TextView(context).apply {
            text = "WIN"
            setTextColor(COLOR_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedDrawable(0xFF1F314D.toInt(), dp(6))
            setPadding(dp(7), dp(3), dp(7), dp(3))
        }
        topLine.addView(titleText)
        topLine.addView(oddsText)
        topLine.addView(winPctText)
        topLine.addView(winBtn)

        val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply {
                topMargin = dp(4)
            }
        }
        container.addView(topLine)
        container.addView(progress)
        return CarRowViews(container, titleText, oddsText, winPctText, progress, winBtn)
    }

    private fun createChip(label: String, weight: Float, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = roundedDrawable(COLOR_SURFACE, dp(8), strokeWidthPx = dp(1), strokeColor = 0xFF283A5A.toInt())
            setPadding(dp(6), dp(5), dp(6), dp(5))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
            setOnClickListener { onClick() }
        }
    }

    private fun createHeaderIconButton(label: String, color: Int = COLOR_TEXT_PRIMARY, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedDrawable(COLOR_SURFACE, dp(8))
            setPadding(dp(8), dp(3), dp(8), dp(3))
            setOnClickListener { onClick() }
        }
    }

    private fun createSizeButton(label: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(COLOR_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedDrawable(COLOR_SURFACE, dp(6), strokeWidthPx = dp(1), strokeColor = 0xFF283A5A.toInt())
            setPadding(dp(7), dp(1), dp(7), dp(1))
            setOnClickListener { onClick() }
        }
    }

    private fun stepHudScale(delta: Float) {
        val next = (hudScale + delta).coerceIn(MIN_HUD_SCALE, MAX_HUD_SCALE)
        applyHudScale(next)
        onScalePreview(next)
        onScaleCommit(next)
    }

    private fun cyclePresetScale() {
        val presets = listOf(0.80f, 1.00f, 1.22f, 1.42f)
        val next = presets.firstOrNull { it > hudScale + 0.04f } ?: presets.first()
        applyHudScale(next)
        onScalePreview(next)
        onScaleCommit(next)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachResizeTouchListener(view: View) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        var startRawX = 0f
        var startRawY = 0f
        var startScale = 1.0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startScale = hudScale
                    moved = false
                    isResizingByDrag = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val dy = event.rawY - startRawY
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        moved = true
                    }
                    if (moved) {
                        val deltaScale = ((dx / density) + (dy / density)) / 360f
                        val next = (startScale + deltaScale).coerceIn(MIN_HUD_SCALE, MAX_HUD_SCALE)
                        applyHudScale(next)
                        onScalePreview(next)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    isResizingByDrag = false
                    if (!moved) {
                        cyclePresetScale()
                    } else {
                        onScaleCommit(hudScale)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isResizingByDrag = false
                    if (moved) onScaleCommit(hudScale)
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragTouchListener(view: View, onClick: (() -> Unit)?) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var startRawX = 0f
        var startRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - lastRawX).toInt()
                    val dy = (event.rawY - lastRawY).toInt()
                    if (!moved && (abs(event.rawX - startRawX) > touchSlop || abs(event.rawY - startRawY) > touchSlop)) {
                        moved = true
                    }
                    if (moved && (dx != 0 || dy != 0)) {
                        onDragMove(dx, dy)
                    }
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onClick?.invoke()
                    } else {
                        onDragEnd()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (moved) onDragEnd()
                    true
                }
                else -> false
            }
        }
    }

    private fun shortVehicleName(vehicle: Vehicle): String = when (vehicle) {
        Vehicle.SUPERCAR -> "Super"
        Vehicle.SPORTS_CAR -> "Sports"
        Vehicle.CAR -> "Car"
        Vehicle.SUV -> "SUV"
        Vehicle.ORV -> "ORV"
        Vehicle.STOCK_CAR -> "Stock"
        Vehicle.MONSTER_TRUCK -> "Monster"
        Vehicle.MOTORCYCLE -> "Moto"
        Vehicle.ATV -> "ATV"
    }

    private fun roundedDrawable(
        color: Int,
        radiusPx: Int,
        strokeWidthPx: Int = 0,
        strokeColor: Int = Color.TRANSPARENT
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(color)
            if (strokeWidthPx > 0) {
                setStroke(strokeWidthPx, strokeColor)
            }
        }
    }

    private fun View.padding(px: Int) = setPadding(px, px, px, px)

    private fun space(widthPx: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(widthPx, 1)
    }

    private fun spaceVertical(heightPx: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, heightPx)
    }

    private fun computeHudWidthPx(scale: Float): Int {
        val screenW = context.resources.displayMetrics.widthPixels
        val desired = dp((BASE_HUD_WIDTH_DP * scale).roundToInt())
        return desired.coerceIn(dp(198), (screenW - dp(12)).coerceAtLeast(dp(200)))
    }

    private fun clampBodyScrollHeight() {
        val screenH = context.resources.displayMetrics.heightPixels
        val maxBodyH = dp((BASE_BODY_MAX_DP * hudScale).roundToInt())
            .coerceIn(dp(135), (screenH * 0.56f).toInt().coerceAtLeast(dp(140)))
        if (bodyScroll.measuredHeight > maxBodyH) {
            bodyScroll.layoutParams = bodyScroll.layoutParams.apply { height = maxBodyH }
        }
    }

    private fun sdp(value: Int): Int {
        return dp((value * hudScale).roundToInt().coerceAtLeast(1))
    }

    private fun ssp(valueSp: Float): Float {
        val scaled = valueSp * (0.72f + 0.28f * hudScale)
        return scaled.coerceIn(8.0f, 20.0f)
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt().coerceAtLeast(1)
    }

    private data class Quad(val bg: Int, val stroke: Int, val text: Int, val tag: String)

    companion object {
        const val MIN_HUD_SCALE = 0.70f
        const val MAX_HUD_SCALE = 1.50f
        private const val BASE_HUD_WIDTH_DP = 304
        private const val BASE_BODY_MAX_DP = 250

        private const val COLOR_BG_DARK = 0xEE0B1220.toInt()
        private const val COLOR_SURFACE = 0xFF131E33.toInt()
        private const val COLOR_CYAN = 0xFF22D3EE.toInt()
        private const val COLOR_GREEN = 0xFF10B981.toInt()
        private const val COLOR_AMBER = 0xFFF59E0B.toInt()
        private const val COLOR_RED = 0xFFEF4444.toInt()
        private const val COLOR_TEXT_PRIMARY = 0xFFF1F5F9.toInt()
        private const val COLOR_TEXT_SECONDARY = 0xFF94A3B8.toInt()
        private const val COLOR_BORDER_CYAN = 0x7722D3EE
        private const val COLOR_BORDER_MUTED = 0xFF253552.toInt()
    }
}
