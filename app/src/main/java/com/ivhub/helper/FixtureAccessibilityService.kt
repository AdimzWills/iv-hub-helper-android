package com.ivhub.helper

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class FixtureAccessibilityService : AccessibilityService() {

    private val totalOddsRegex = Regex("""Total\s*Odds\s*[:\s]\s*(\d+\.\d{2})""", RegexOption.IGNORE_CASE)
    private val scoreRegex = Regex("""\b([0-5]:[0-5])\b""")
    private val oddRegex = Regex("""@?\s*(\d{1,3}\.\d{2})\b""")

    // Round header detectors for SportyBet Scheduled Virtual Football (e.g. "Matchday 33 in 2:20")
    private val matchdayFullRegex = Regex("""\b(?:Matchday|MD|Round)\s*(\d+)\b(?:.*?(\bin\s+\d{1,2}:\d{2}\b))?""", RegexOption.IGNORE_CASE)
    private val countdownRegex = Regex("""\bin\s+(\d{1,2}:\d{2})\b""", RegexOption.IGNORE_CASE)
    private val liveOrEndedRegex = Regex("""\b(?:LIVE|IN-PLAY|IN PLAY|ENDED|FINISHED|RESULTS?|FT)\b""", RegexOption.IGNORE_CASE)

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
        if (pkg == packageName) return

        val now = System.currentTimeMillis()
        if (now - lastScanMs < 400L) return
        lastScanMs = now
        scanNow(force = false)
    }

    private fun sliceToCurrentUpcomingRound(texts: List<String>): Pair<List<String>, String> {
        data class Header(val idx: Int, val mdNum: String, val label: String, val isUpcoming: Boolean)

        val headers = mutableListOf<Header>()
        for (i in texts.indices) {
            val line = texts[i]
            val m = matchdayFullRegex.find(line) ?: continue
            val mdNum = m.groupValues[1]
            var cdText = m.groupValues[2].trim()

            val nearby = buildString {
                append(line)
                if (i + 1 < texts.size) append(" ").append(texts[i + 1])
                if (i + 2 < texts.size) append(" ").append(texts[i + 2])
            }
            if (cdText.isEmpty()) {
                countdownRegex.find(nearby)?.let { cdText = "in ${it.groupValues[1]}" }
            }

            val hasLiveOrEnded = liveOrEndedRegex.containsMatchIn(nearby) && cdText.isEmpty()
            val isUpcoming = cdText.isNotEmpty() || !hasLiveOrEnded
            val label = if (cdText.isNotEmpty()) "MD $mdNum ($cdText)" else "MD $mdNum"
            headers.add(Header(i, mdNum, label, isUpcoming))
        }

        if (headers.isEmpty()) {
            return texts to "Instant"
        }

        val firstUpcomingPos = headers.indexOfFirst { it.isUpcoming }
        if (firstUpcomingPos == -1) {
            return emptyList<String>() to "Live/Ended only"
        }

        val startHeader = headers[firstUpcomingPos]
        // IMPORTANT: skip duplicate headers with the SAME matchday number (e.g. sticky/repeated MD label)
        val nextDiffHeader = headers.drop(firstUpcomingPos + 1).firstOrNull { it.mdNum != startHeader.mdNum }
        val endIdx = nextDiffHeader?.idx ?: texts.size

        val sliced = if (startHeader.idx < endIdx) {
            texts.subList(startHeader.idx, endIdx)
        } else {
            emptyList()
        }
        return sliced to startHeader.label
    }

    private fun extractPairs(lines: List<String>): List<FixturePair> {
        val found = mutableListOf<FixturePair>()
        val seenPairs = mutableSetOf<String>()

        fun addPair(h: String, a: String) {
            if (found.size >= 10 || h == a) return
            val key = "$h-$a"
            if (seenPairs.add(key)) {
                found.add(FixturePair(h, a))
            }
        }

        // Collect all recognized team tokens in order, keeping their source line index
        val tokens = mutableListOf<Pair<Int, String>>()
        for (i in lines.indices) {
            val codes = HubData.findTeamCodesInLine(lines[i])
            if (codes.size == 2 && codes[0] != codes[1]) {
                // Direct same-line pair (e.g. "CRY vs NFO", "Arsenal - Chelsea", "CRYvsNFO")
                addPair(codes[0], codes[1])
            } else {
                for (c in codes) {
                    tokens.add(i to c)
                }
            }
        }

        if (found.isNotEmpty()) return found

        // Adjacent-node pairing: allow up to 12 nodes gap between home & away
        // (handles odds, badges, stars, or time labels sitting between team nodes)
        var j = 0
        while (j + 1 < tokens.size && found.size < 10) {
            val (i1, c1) = tokens[j]
            val (i2, c2) = tokens[j + 1]
            if (c1 != c2 && (i2 - i1) <= 12) {
                addPair(c1, c2)
                j += 2
            } else {
                j += 1
            }
        }
        return found
    }

    fun scanNow(force: Boolean = false) {
        val allTexts = mutableListOf<String>()
        var lastPkg = ""

        val activeWindows = try { windows } catch (_: Exception) { null }
        if (!activeWindows.isNullOrEmpty()) {
            for (win in activeWindows) {
                val root = try { win.root } catch (_: Exception) { null } ?: continue
                val wPkg = root.packageName?.toString() ?: ""
                if (wPkg == packageName) continue
                if (lastPkg.isEmpty() && wPkg.isNotEmpty()) lastPkg = wPkg
                collectTexts(root, allTexts, 0)
            }
        } else {
            val root = try { rootInActiveWindow } catch (_: Exception) { null }
            if (root != null) {
                val wPkg = root.packageName?.toString() ?: ""
                if (wPkg != packageName) {
                    lastPkg = wPkg
                    collectTexts(root, allTexts, 0)
                }
            }
        }

        val (roundTexts, roundLabel) = sliceToCurrentUpcomingRound(allTexts)
        var found = extractPairs(roundTexts)
        var usedFallback = false
        if (found.isEmpty() && roundTexts.size < allTexts.size) {
            // Fallback: scan full screen if header slice yielded 0 pairs (prevents empty sticky-header traps)
            found = extractPairs(allTexts)
            if (found.isNotEmpty()) usedFallback = true
        }

        val fullJoined = allTexts.joinToString("\n")
        val totOdd = totalOddsRegex.find(fullJoined)?.groupValues?.get(1)?.toDoubleOrNull()
            ?.takeIf { it in 1.01..50.0 }

        var slipCount = 0
        var slipCore4 = 0
        var bombCount = 0
        for (line in allTexts) {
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
        val sample = if (found.isEmpty()) {
            val preview = roundTexts.filter { it.length in 2..20 }.take(6).joinToString("|")
            " · txt:[$preview]"
        } else {
            ""
        }
        val fbTag = if (usedFallback) " [fb]" else ""
        val debugInfo = "A11y ON · ${allTexts.size}n · $pkgShort · $roundLabel$fbTag · ${found.size}p$sample"

        val sig = "${found.joinToString(",") { it.key }}|$totOdd|$bombCount|$slipCount|$slipCore4|$roundLabel|${found.size}|${allTexts.size}"
        if (!force && sig == lastSignature) return
        lastSignature = sig

        OverlayService.onScreenData(found, flexInfo, debugInfo, roundLabel)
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
