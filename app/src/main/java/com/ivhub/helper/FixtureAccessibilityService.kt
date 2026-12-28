package com.ivhub.helper

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class FixtureAccessibilityService : AccessibilityService() {

    private val pairRegex = Regex("""\b([A-Z]{3})\s*(?:vs|VS|Vs)\s*([A-Z]{3})\b""")
    private val totalOddsRegex = Regex("""Total\s*Odds\s*[:\s]\s*(\d+\.\d{2})""", RegexOption.IGNORE_CASE)
    private val scoreRegex = Regex("""\b([0-5]:[0-5])\b""")
    private val oddRegex = Regex("""@?\s*(\d{1,3}\.\d{2})\b""")

    private var lastSignature = ""
    private var lastScanMs = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: ""
        if (pkg == packageName) return // never scan our own overlay

        val now = System.currentTimeMillis()
        if (now - lastScanMs < 450L) return
        lastScanMs = now

        val texts = mutableListOf<String>()
        val activeWindows = try { windows } catch (_: Exception) { null }
        if (!activeWindows.isNullOrEmpty()) {
            for (win in activeWindows) {
                val root = win.root ?: continue
                if (root.packageName?.toString() == packageName) continue
                collectTexts(root, texts, 0)
            }
        } else {
            rootInActiveWindow?.let { root ->
                if (root.packageName?.toString() != packageName) {
                    collectTexts(root, texts, 0)
                }
            }
        }

        if (texts.isEmpty()) return
        val joined = texts.joinToString("\n")

        // 1. Detect up to 10 visible England fixtures in top-to-bottom order
        val found = mutableListOf<FixturePair>()
        val seen = mutableSetOf<String>()
        for (m in pairRegex.findAll(joined)) {
            val h = m.groupValues[1]
            val a = m.groupValues[2]
            if (h == a || !HubData.PL_CODES.contains(h) || !HubData.PL_CODES.contains(a)) continue
            val key = "$h-$a"
            if (seen.add(key)) {
                found.add(FixturePair(h, a))
                if (found.size >= 10) break
            }
        }

        // 2. Also handle cases where "CRY", "vs", "NFO" sit on separate adjacent nodes
        if (found.isEmpty()) {
            for (i in 0 until texts.size - 2) {
                val mid = texts[i + 1].trim().lowercase()
                if (mid == "vs" || mid == "v") {
                    val h = texts[i].trim().uppercase()
                    val a = texts[i + 2].trim().uppercase()
                    if (h != a && HubData.PL_CODES.contains(h) && HubData.PL_CODES.contains(a)) {
                        val key = "$h-$a"
                        if (seen.add(key)) {
                            found.add(FixturePair(h, a))
                            if (found.size >= 10) break
                        }
                    }
                }
            }
        }

        // 3. Detect Flexi Total Odds if visible
        val totOdd = totalOddsRegex.find(joined)?.groupValues?.get(1)?.toDoubleOrNull()
            ?.takeIf { it in 1.01..50.0 }

        // 4. Lightweight betslip score/bomb check on lines that contain both a score and an odd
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

        if (found.isEmpty() && totOdd == null && slipCount == 0) return

        val flexInfo = FlexiInfo(
            flexOdd = totOdd,
            bombCount = bombCount,
            slipCount = slipCount.coerceAtMost(10),
            slipCore4 = slipCore4.coerceAtMost(10)
        )
        val sig = "${found.joinToString(",") { it.key }}|$totOdd|$bombCount|$slipCount|$slipCore4"
        if (sig == lastSignature) return
        lastSignature = sig

        OverlayService.onScreenData(found, flexInfo)
    }

    private fun collectTexts(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 28 || out.size > 800) return
        val t = node.text?.toString()?.trim()
        if (!t.isNullOrEmpty()) {
            out.add(t)
        } else {
            val cd = node.contentDescription?.toString()?.trim()
            if (!cd.isNullOrEmpty() && cd.length <= 40) {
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

    companion object {
        @Volatile
        var isRunning: Boolean = false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }
}
