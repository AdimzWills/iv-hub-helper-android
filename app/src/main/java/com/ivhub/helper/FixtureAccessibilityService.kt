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
        if (pkg == packageName) return // never scan our own overlay

        val now = System.currentTimeMillis()
        if (now - lastScanMs < 400L) return
        lastScanMs = now
        scanNow(force = false)
    }

    /**
     * If Scheduled Virtuals round headers ("Matchday 33 in 2:20") are present on screen,
     * slice strictly to the FIRST UPCOMING round (skipping Live/Finished rounds at the top
     * and stopping before the next Matchday header below).
     * If no Matchday headers exist (e.g. Instant Virtuals), return all texts unchanged.
     */
    private fun sliceToCurrentUpcomingRound(texts: List<String>): Pair<List<String>, String> {
        data class Header(val idx: Int, val label: String, val isUpcoming: Boolean)

        val headers = mutableListOf<Header>()
        for (i in texts.indices) {
            val line = texts[i]
            val m = matchdayFullRegex.find(line) ?: continue
            val mdNum = m.groupValues[1]
            var cdText = m.groupValues[2].trim()

            // Look ahead 1-2 nodes in case "in 2:20" sits on the adjacent text node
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
            headers.add(Header(i, label, isUpcoming))
        }

        if (headers.isEmpty()) {
            return texts to "Instant"
        }

        // Pick the FIRST upcoming header (skip Live/Ended at the top)
        val firstUpcomingPos = headers.indexOfFirst { it.isUpcoming }
        if (firstUpcomingPos == -1) {
            // Only live/ended headers visible — wait until next round is on screen
            return emptyList<String>() to "Live/Ended only"
        }

        val startHeader = headers[firstUpcomingPos]
        val endIdx = if (firstUpcomingPos + 1 < headers.size) {
            headers[firstUpcomingPos + 1].idx
        } else {
            texts.size
        }

        val sliced = if (startHeader.idx < endIdx) {
            texts.subList(startHeader.idx, endIdx)
        } else {
            emptyList()
        }
        return sliced to startHeader.label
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

        // Slice strictly to the current upcoming round if Matchday headers exist
        val (roundTexts, roundLabel) = sliceToCurrentUpcomingRound(allTexts)
        val joined = roundTexts.joinToString("\n")
        val fullJoined = allTexts.joinToString("\n")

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

        // Strategy 1: Explicit "HOME vs AWAY" / "HOME - AWAY"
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
            for (i in roundTexts.indices) {
                val code = HubData.resolveTeamCode(roundTexts[i])
                if (code != null) {
                    teamTokens.add(i to code)
                }
            }
            var j = 0
            while (j + 1 < teamTokens.size && found.size < 10) {
                val (idx1, c1) = teamTokens[j]
                val (idx2, c2) = teamTokens[j + 1]
                if (idx2 - idx1 <= 4 && c1 != c2) {
                    addPair(c1, c2)
                    j += 2
                } else {
                    j += 1
                }
            }
        }

        // Read Flexi Total Odds & betslip counts across the whole screen (betslip sits outside the round list)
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
        val debugInfo = "A11y ON · ${allTexts.size} nodes · $pkgShort · $roundLabel · ${found.size} pairs"

        val sig = "${found.joinToString(",") { it.key }}|$totOdd|$bombCount|$slipCount|$slipCore4|$roundLabel|${allTexts.size}"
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
