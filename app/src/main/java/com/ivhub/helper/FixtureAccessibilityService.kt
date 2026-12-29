package com.ivhub.helper

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class FixtureAccessibilityService : AccessibilityService() {

    private val pairRegex = Regex("""\b([A-Za-z][A-Za-z0-9&' ]{2,20})\s*(?:vs\.?|VS\.?|Vs\.?|\sv\s|-)\s*([A-Za-z][A-Za-z0-9&' ]{2,20})\b""")
    private val codePairRegex = Regex("""\b([A-Z]{3})\s*(?:vs\.?|VS\.?|Vs\.?|v|-)?\s*([A-Z]{3})\b""")
    private val totalOddsRegex = Regex("""Total\s*Odds\s*[:\s]\s*(\d+\.\d{2})""", RegexOption.IGNORE_CASE)
    private val scoreRegex = Regex("""\b([0-5]:[0-5])\b""")
    private val oddRegex = Regex("""@?\s*(\d{1,3}\.\d{2})\b""")

    private val handler = Handler(Looper.getMainLooper())
    private var lastSignature = ""
    private var lastScanMs = 0L

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (isRunning) {
                scanNow(force = false)
                handler.postDelayed(this, 1600L)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: ""
        if (pkg == packageName) return // never scan our own overlay

        val now = System.currentTimeMillis()
        if (now - lastScanMs < 400L) return
        lastScanMs = now
        scanNow(force = false)
    }

    fun scanNow(force: Boolean = false) {
        val texts = mutableListOf<String>()
        var lastPkg = ""

        val activeWindows = try { windows } catch (_: Exception) { null }
        if (!activeWindows.isNullOrEmpty()) {
            for (win in activeWindows) {
                val root = try { win.root } catch (_: Exception) { null } ?: continue
                val wPkg = root.packageName?.toString() ?: ""
                if (wPkg == packageName) continue
                if (lastPkg.isEmpty() && wPkg.isNotEmpty()) lastPkg = wPkg
                collectTexts(root, texts, 0)
            }
        } else {
            val root = try { rootInActiveWindow } catch (_: Exception) { null }
            if (root != null) {
                val wPkg = root.packageName?.toString() ?: ""
                if (wPkg != packageName) {
                    lastPkg = wPkg
                    collectTexts(root, texts, 0)
                }
            }
        }

        val joined = texts.joinToString("\n")
        val found = mutableListOf<FixturePair>()
        val seenPairs = mutableSetOf<String>()

        fun addPair(hRaw: String, aRaw: String) {
            if (found.size >= 10) return
            val h = HubData.resolveTeamCode(hRaw) ?: return
            val a = HubData.resolveTeamCode(aRaw) ?: return
            if (h == a) return
            val key = "$h-$a"
            if (seenPairs.add(key)) {
                found.add(FixturePair(h, a))
            }
        }

        // Strategy 1: Explicit "HOME vs AWAY" / "HOME - AWAY" (supports full names & 3-letter codes)
        for (m in pairRegex.findAll(joined)) {
            addPair(m.groupValues[1], m.groupValues[2])
        }

        // Strategy 2: Compact 3-letter code pairs (e.g. "CRYvsNFO", "CRY NFO", "CRY-NFO")
        if (found.isEmpty()) {
            for (m in codePairRegex.findAll(joined)) {
                addPair(m.groupValues[1], m.groupValues[2])
            }
        }

        // Strategy 3: Split adjacent text nodes (e.g. ["CRY", "vs", "NFO"] or ["Arsenal", "Chelsea"])
        if (found.isEmpty()) {
            val teamTokens = mutableListOf<Pair<Int, String>>()
            for (i in texts.indices) {
                val code = HubData.resolveTeamCode(texts[i])
                if (code != null) {
                    teamTokens.add(i to code)
                }
            }
            var j = 0
            while (j + 1 < teamTokens.size && found.size < 10) {
                val (idx1, c1) = teamTokens[j]
                val (idx2, c2) = teamTokens[j + 1]
                // Only pair tokens that appear close together in DOM order (<= 4 nodes apart)
                if (idx2 - idx1 <= 4 && c1 != c2) {
                    addPair(c1, c2)
                    j += 2
                } else {
                    j += 1
                }
            }
        }

        // Detect Flexi Total Odds if visible
        val totOdd = totalOddsRegex.find(joined)?.groupValues?.get(1)?.toDoubleOrNull()
            ?.takeIf { it in 1.01..50.0 }

        // Detect active betslip score/bomb counts
        var slipCount = 0
        var slipCore4 = 0
        var bombCount = 0
        for (line in texts) {
            val sm = scoreRegex.find(line) ?: continue
            val om = oddRegex.find(line) ?: continue
            val oddVal = om.groupValues[1].toDoubleOrNull() ?: continue
            if (oddVal in 3.0..100.0) {
                slipCount += 1
                if (oddVal >= 15.0) bombCount += 1
                if (HubData.CORE4.contains(sm.groupValues[1])) slipCore4 += 1
            }
        }

        val flexInfo = FlexiInfo(
            flexOdd = totOdd,
            bombCount = bombCount,
            slipCount = slipCount.coerceAtMost(10),
            slipCore4 = slipCore4.coerceAtMost(10)
        )

        val pkgShort = lastPkg.substringAfterLast('.').ifEmpty { "none" }
        val debugInfo = "A11y ON · ${texts.size} nodes · $pkgShort · ${found.size} pairs"

        val sig = "${found.joinToString(",") { it.key }}|$totOdd|$bombCount|$slipCount|$slipCore4|$debugInfo"
        if (!force && sig == lastSignature) return
        lastSignature = sig

        OverlayService.onScreenData(found, flexInfo, debugInfo)
    }

    private fun collectTexts(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 40 || out.size > 2500) return
        val t = node.text?.toString()?.trim()
        if (!t.isNullOrEmpty()) {
            out.add(t)
        } else {
            val cd = node.contentDescription?.toString()?.trim()
            if (!cd.isNullOrEmpty() && cd.length <= 60) {
                out.add(cd)
            }
        }
        val count = node.childCount
        for (i in 0 until count) {
            val child = try { node.getChild(i) } catch (_: Exception) { null }
            if (child != null) {
                collectTexts(child, out, depth + 1)
            }
        }
    }

    override fun onInterrupt() {}

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        instance = this
        handler.postDelayed(pollRunnable, 600L)
    }

    override fun onDestroy() {
        isRunning = false
        instance = null
        handler.removeCallbacks(pollRunnable)
        super.onDestroy()
    }

    companion object {
        @Volatile
        var isRunning: Boolean = false

        @Volatile
        private var instance: FixtureAccessibilityService? = null

        fun requestRescan() {
            instance?.let { svc ->
                svc.handler.post { svc.scanNow(force = true) }
            }
        }
    }
}
