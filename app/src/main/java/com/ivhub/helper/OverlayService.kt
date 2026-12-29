package com.ivhub.helper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var rootCard: LinearLayout
    private lateinit var bodyContainer: LinearLayout
    private lateinit var headerTitle: TextView
    private lateinit var minBtn: TextView
    private lateinit var modeButtons: MutableMap<String, TextView>
    private lateinit var riskText: TextView
    private lateinit var doubleContainer: LinearLayout
    private lateinit var doubleText: TextView
    private lateinit var tableContainer: LinearLayout
    private lateinit var statsText: TextView
    private lateinit var skipsText: TextView
    private lateinit var alertText: TextView

    private lateinit var hubData: Map<String, HubEntry>
    private val prefs by lazy { getSharedPreferences("iv_hub_helper_prefs", Context.MODE_PRIVATE) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mode = "cal"
    private var rotIdx = 0
    private var wins = 0
    private var losses = 0
    private var lossStreak = 0
    private var skipHistory = mutableListOf<Int>()
    private var staked = 0.0
    private var returned = 0.0
    private var stakePerRound = 20.0
    private var winReturn = 90.0
    private var minimized = false

    private var currentFixtures: List<FixturePair> = emptyList()
    private var currentFlex = FlexiInfo()
    private var currentRoundLabel: String = ""
    private var lastDebugInfo: String = "A11y checking..."

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        hubData = HubData.load(this)
        loadState()
        startForegroundNotification()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        buildOverlay()
        render()
    }

    override fun onDestroy() {
        instance = null
        try {
            if (::rootCard.isInitialized) wm.removeView(rootCard)
        } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun startForegroundNotification() {
        val channelId = "iv_hub_overlay_ch"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(channelId, "IV Hub Helper Overlay", NotificationManager.IMPORTANCE_LOW)
            )
            val notif = Notification.Builder(this, channelId)
                .setContentTitle("IV Hub Helper active")
                .setContentText("Offline floating overlay running (0 bytes data).")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build()
            startForeground(101, notif)
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).roundToInt()

    private fun roundedBg(color: Int, radiusDp: Int = 10, strokeColor: Int? = null): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }
    }

    private fun buildOverlay() {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        params = WindowManager.LayoutParams(
            dp(260),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("pos_x", dp(12))
            y = prefs.getInt("pos_y", dp(90))
        }

        rootCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Color.parseColor("#EB0F172A"), 12, Color.parseColor("#5594A3B8"))
        }

        // Draggable header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(8), dp(7))
            background = roundedBg(Color.parseColor("#F21E293B"), 12)
        }
        headerTitle = TextView(this).apply {
            text = "IV Hub Helper"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val rescanBtn = TextView(this).apply {
            text = "↻"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = roundedBg(Color.parseColor("#334155"), 6)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(4) }
            setOnClickListener {
                FixtureAccessibilityService.requestRescan()
                render()
            }
        }
        val minBtnLocal = TextView(this).apply {
            text = if (minimized) "+" else "−"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(9), dp(2), dp(9), dp(2))
            background = roundedBg(Color.parseColor("#334155"), 6)
            setOnClickListener {
                minimized = !minimized
                bodyContainer.visibility = if (minimized) View.GONE else View.VISIBLE
                text = if (minimized) "+" else "−"
                params.width = if (minimized) WindowManager.LayoutParams.WRAP_CONTENT else dp(260)
                wm.updateViewLayout(rootCard, params)
                saveState()
            }
        }
        val closeBtn = TextView(this).apply {
            text = "×"
            setTextColor(Color.parseColor("#FCA5A5"))
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = roundedBg(Color.parseColor("#450A0A"), 6)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(4) }
            setOnClickListener { stopSelf() }
        }
        minBtn = minBtnLocal
        header.addView(headerTitle)
        header.addView(rescanBtn)
        header.addView(minBtn)
        header.addView(closeBtn)
        attachDrag(header)
        rootCard.addView(header)

        // Body
        bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(7), dp(6), dp(7), dp(7))
            visibility = if (minimized) View.GONE else View.VISIBLE
        }

        // Mode buttons row
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) }
        }
        modeButtons = mutableMapOf()
        listOf("cal" to "Cal", "t8" to "Tight-8", "c4" to "Core-4", "rot" to "Rot A").forEach { (key, lbl) ->
            val btn = TextView(this).apply {
                text = lbl
                gravity = Gravity.CENTER
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(2), dp(5), dp(2), dp(5))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = if (key == "rot") 0 else dp(3)
                }
                setOnClickListener {
                    if (key == "rot" && mode == "rot") rotIdx = (rotIdx + 1) % 3
                    mode = key
                    saveState()
                    render()
                }
            }
            modeButtons[key] = btn
            modeRow.addView(btn)
        }
        bodyContainer.addView(modeRow)

        // Risk / Tendency panel
        riskText = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(7), dp(5), dp(7), dp(5))
            background = roundedBg(Color.parseColor("#CC0F172A"), 8, Color.parseColor("#4494A3B8"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) }
        }
        bodyContainer.addView(riskText)

        // Top 2-Leg Hybrid Double panel
        doubleContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(7), dp(5), dp(7), dp(5))
            background = roundedBg(Color.parseColor("#470C4A6E"), 8, Color.parseColor("#6638BDF8"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) }
        }
        doubleText = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#E0F2FE"))
        }
        doubleContainer.addView(doubleText)
        bodyContainer.addView(doubleContainer)

        // Scrollable 1-10 Fixture Table
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(210)
            ).apply { bottomMargin = dp(5) }
        }
        tableContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(tableContainer)
        bodyContainer.addView(scroll)

        // Tracker panel
        val tracker = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(5), dp(6), dp(5))
            background = roundedBg(Color.parseColor("#D91E293B"), 8, Color.parseColor("#3394A3B8"))
        }
        statsText = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#F1F5F9"))
            setTypeface(null, Typeface.BOLD)
        }
        skipsText = TextView(this).apply {
            textSize = 9.5f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        val winBtn = Button(this).apply {
            text = "+ Won"
            textSize = 10f
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#15803D"), 6)
            layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f).apply { rightMargin = dp(3) }
            setOnClickListener {
                skipHistory.add(lossStreak)
                if (skipHistory.size > 20) skipHistory.removeAt(0)
                wins += 1
                lossStreak = 0
                staked += stakePerRound
                returned += winReturn
                if (mode == "rot") rotIdx = (rotIdx + 1) % 3
                saveState()
                render()
            }
        }
        val lossBtn = Button(this).apply {
            text = "− Lost"
            textSize = 10f
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#B91C1C"), 6)
            layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f).apply { rightMargin = dp(3) }
            setOnClickListener {
                losses += 1
                lossStreak += 1
                staked += stakePerRound
                if (mode == "rot") rotIdx = (rotIdx + 1) % 3
                saveState()
                render()
            }
        }
        val resetBtn = Button(this).apply {
            text = "↺"
            textSize = 11f
            setTextColor(Color.parseColor("#E2E8F0"))
            background = roundedBg(Color.parseColor("#334155"), 6)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(30))
            setOnClickListener {
                wins = 0; losses = 0; lossStreak = 0; staked = 0.0; returned = 0.0
                skipHistory.clear()
                saveState()
                render()
            }
        }
        alertText = TextView(this).apply {
            textSize = 10f
            setTextColor(Color.parseColor("#FECACA"))
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = roundedBg(Color.parseColor("#88991B1B"), 6, Color.parseColor("#EF4444"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        actRow.addView(winBtn)
        actRow.addView(lossBtn)
        actRow.addView(resetBtn)
        tracker.addView(statsText)
        tracker.addView(skipsText)
        tracker.addView(actRow)
        tracker.addView(alertText)
        bodyContainer.addView(tracker)

        rootCard.addView(bodyContainer)
        wm.addView(rootCard, params)
    }

    private fun attachDrag(handle: View) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (initX + (event.rawX - touchX)).roundToInt().coerceAtLeast(0)
                    params.y = (initY + (event.rawY - touchY)).roundToInt().coerceAtLeast(0)
                    wm.updateViewLayout(rootCard, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    prefs.edit().putInt("pos_x", params.x).putInt("pos_y", params.y).apply()
                    true
                }
                else -> false
            }
        }
    }

    private fun render() {
        headerTitle.text = if (currentRoundLabel.isNotEmpty() && currentRoundLabel != "Instant") {
            "IV Hub · $currentRoundLabel"
        } else {
            "IV Hub Helper"
        }
        modeButtons.forEach { (k, btn) ->
            val active = (k == mode)
            btn.background = roundedBg(
                if (active) Color.parseColor("#0284C7") else Color.parseColor("#1E293B"),
                6,
                if (active) Color.parseColor("#38BDF8") else Color.parseColor("#4494A3B8")
            )
            btn.setTextColor(if (active) Color.WHITE else Color.parseColor("#CBD5E1"))
            if (k == "rot") {
                btn.text = "Rot ${listOf("A", "B", "C")[rotIdx % 3]}"
            }
        }

        // Compute table rows & Core-4 count
        tableContainer.removeAllViews()
        var cardCore4 = 0
        var hotCount = 0
        val topDouble = HubData.pickTopDouble(hubData, currentFixtures)
        val doubleKeys = topDouble.map { it.pair.key }.toSet()

        if (currentFixtures.isEmpty()) {
            val a11yStatus = if (FixtureAccessibilityService.isRunning) {
                lastDebugInfo
            } else {
                "A11y OFF — Enable in Settings → Accessibility"
            }
            tableContainer.addView(TextView(this).apply {
                text = "Waiting for England fixtures (Instant or Scheduled)…\n$a11yStatus"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(14), dp(4), dp(14))
            })
        } else {
            currentFixtures.forEachIndexed { idx, fx ->
                val entry = hubData[fx.key]
                val pick = HubData.pickFor(entry, mode, rotIdx, idx)
                if (HubData.CORE4.contains(pick)) cardCore4 += 1
                if (HubData.HOT_TEAMS.contains(fx.home) || HubData.HOT_TEAMS.contains(fx.away)) hotCount += 1

                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(3), dp(4), dp(3))
                    if (doubleKeys.contains(fx.key)) {
                        setBackgroundColor(Color.parseColor("#220EA5E9"))
                    }
                }
                row.addView(TextView(this).apply {
                    text = "${idx + 1}."
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 10f
                    layoutParams = LinearLayout.LayoutParams(dp(20), LinearLayout.LayoutParams.WRAP_CONTENT)
                })
                row.addView(TextView(this).apply {
                    text = fx.label
                    setTextColor(Color.parseColor("#F8FAFC"))
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(TextView(this).apply {
                    text = pick
                    setTextColor(Color.parseColor("#4ADE80"))
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = roundedBg(Color.parseColor("#2916A34A"), 5)
                    layoutParams = LinearLayout.LayoutParams(dp(34), LinearLayout.LayoutParams.WRAP_CONTENT)
                })
                row.addView(TextView(this).apply {
                    text = entry?.let { "${it.e}/${it.o}/${it.c}" } ?: "—"
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 9f
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT)
                })
                tableContainer.addView(row)
            }
        }

        // Risk & Tendency badge
        val useSlip = currentFlex.slipCount >= 1
        val c4Num = if (useSlip) currentFlex.slipCore4 else cardCore4
        val c4Den = if (useSlip) currentFlex.slipCount else currentFixtures.size
        val oddLabel = currentFlex.flexOdd?.let {
            val tag = when {
                it <= 3.55 -> "Sweet"
                it < 4.0 -> "Caution"
                else -> "High Risk"
            }
            "%.2f (%s)".format(it, tag)
        } ?: "—"

        var tendPts = 0
        currentFlex.flexOdd?.let { if (it <= 3.55) tendPts += 2 else if (it < 4.0) tendPts += 1 }
        if (c4Den > 0) { if (c4Num >= 7) tendPts += 2 else if (c4Num >= 5) tendPts += 1 }
        if (useSlip && currentFlex.bombCount <= 1) tendPts += 1
        if (hotCount >= 4) tendPts += 1
        val tendLabel = if (currentFixtures.isEmpty() && currentFlex.flexOdd == null) "Waiting" else {
            when {
                tendPts >= 5 -> "HIGH ($tendPts/6)"
                tendPts >= 3 -> "MID ($tendPts/6)"
                else -> "LOW ($tendPts/6)"
            }
        }
        val bombLabel = if (useSlip) "${currentFlex.bombCount}" else "—"
        riskText.text = "Flexi Odd: $oddLabel\nCore-4: $c4Num/$c4Den  ·  15x+: $bombLabel  ·  $tendLabel"

        // Top 2-Leg Hybrid Double panel
        if (topDouble.size == 2) {
            doubleContainer.visibility = View.VISIBLE
            val d1 = topDouble[0]
            val d2 = topDouble[1]
            val p1 = if (d1.side == "H") "1 (1X2)" else "2 (1X2)"
            val p2 = if (d2.side == "H") "1X (DC)" else "X2 (DC)"
            val straight = "${if (d1.side == "H") "1" else "2"} + ${if (d2.side == "H") "1" else "2"}"
            doubleText.text =
                "HYBRID DOUBLE (~2–2.8x)\n" +
                    "#${d1.slot} ${d1.pair.label} (${d1.agree}/3) → $p1\n" +
                    "#${d2.slot} ${d2.pair.label} (${d2.agree}/3) → $p2\n" +
                    "For 3.0x+: straight 1X2 ($straight)"
        } else {
            doubleContainer.visibility = View.GONE
        }

        // Session stats & stop-loss
        val total = wins + losses
        val net = returned - staked
        val sign = if (net >= 0) "+" else ""
        statsText.text = "W/L: $wins/$total (Streak: ${lossStreak}L)   ${sign}₦${net.roundToInt()}"
        val recent = if (skipHistory.isEmpty()) "none" else skipHistory.takeLast(8).joinToString(",")
        val avg = if (skipHistory.isEmpty()) "—" else "%.1f".format(skipHistory.average())
        skipsText.text = "Skips: [$recent] · avg ${avg}L · hot $hotCount"
        if (lossStreak >= 4 || net <= -100.0) {
            alertText.visibility = View.VISIBLE
            alertText.text = "STOP-LOSS HIT (${lossStreak}L / ₦${net.roundToInt()}) — Take a break!"
        } else {
            alertText.visibility = View.GONE
        }
    }

    private fun loadState() {
        mode = prefs.getString("mode", "cal") ?: "cal"
        rotIdx = prefs.getInt("rotIdx", 0)
        wins = prefs.getInt("wins", 0)
        losses = prefs.getInt("losses", 0)
        lossStreak = prefs.getInt("lossStreak", 0)
        staked = prefs.getFloat("staked", 0f).toDouble()
        returned = prefs.getFloat("returned", 0f).toDouble()
        minimized = prefs.getBoolean("minimized", false)
        val rawSkips = prefs.getString("skips", "") ?: ""
        skipHistory = rawSkips.split(",").mapNotNull { it.toIntOrNull() }.toMutableList()
    }

    private fun saveState() {
        prefs.edit()
            .putString("mode", mode)
            .putInt("rotIdx", rotIdx)
            .putInt("wins", wins)
            .putInt("losses", losses)
            .putInt("lossStreak", lossStreak)
            .putFloat("staked", staked.toFloat())
            .putFloat("returned", returned.toFloat())
            .putBoolean("minimized", minimized)
            .putString("skips", skipHistory.joinToString(","))
            .apply()
    }

    companion object {
        @Volatile
        private var instance: OverlayService? = null

        fun onScreenData(
            fixtures: List<FixturePair>,
            flexInfo: FlexiInfo,
            debugInfo: String = "",
            roundLabel: String = ""
        ) {
            val svc = instance ?: return
            svc.mainHandler.post {
                if (debugInfo.isNotEmpty()) svc.lastDebugInfo = debugInfo
                if (roundLabel.isNotEmpty()) svc.currentRoundLabel = roundLabel
                if (fixtures.isNotEmpty()) svc.currentFixtures = fixtures
                if (flexInfo.flexOdd != null || flexInfo.slipCount > 0) svc.currentFlex = flexInfo
                svc.render()
            }
        }
    }
}
