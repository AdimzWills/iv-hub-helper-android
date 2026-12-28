package com.ivhub.helper

import android.content.Context
import org.json.JSONObject
import kotlin.math.abs

data class HubEntry(
    val cal: String,
    val e: String,
    val o: String,
    val c: String,
    val t8: String,
    val c4: String,
    val cons: String
)

data class FixturePair(
    val home: String,
    val away: String
) {
    val key: String get() = "$home-$away"
    val label: String get() = "$home vs $away"
}

data class DoublePick(
    val slot: Int,
    val pair: FixturePair,
    val side: String, // "H" or "A"
    val agree: Int,
    val cal: String,
    val score: Double
)

data class FlexiInfo(
    val flexOdd: Double? = null,
    val bombCount: Int = 0,
    val slipCount: Int = 0,
    val slipCore4: Int = 0
)

object HubData {
    val PL_CODES = setOf(
        "ARS", "AST", "BOU", "BRE", "BHA", "CHE", "COV", "CRY", "EVE", "FUL",
        "HUL", "IPS", "LEE", "LIV", "MCI", "MUN", "NEW", "NFO", "TOT", "SUN"
    )
    val CORE4 = setOf("1:0", "0:1", "1:1", "0:0")
    val HOT_TEAMS = setOf("BHA", "NEW", "CHE", "CRY")

    val ROTATIONS = mapOf(
        "A" to listOf("0:1", "1:0", "1:1", "1:0", "0:1", "0:1", "1:1", "0:0", "1:1", "1:0"),
        "B" to listOf("1:1", "0:0", "1:0", "1:1", "1:1", "1:0", "0:0", "0:1", "0:0", "0:1"),
        "C" to listOf("0:1", "1:0", "0:1", "0:0", "1:0", "0:1", "1:1", "0:0", "1:1", "1:0")
    )

    @Volatile
    private var cache: Map<String, HubEntry>? = null

    fun load(context: Context): Map<String, HubEntry> {
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            val raw = context.assets.open("pl_hub_data.json").bufferedReader().use { it.readText() }
            val obj = JSONObject(raw)
            val map = HashMap<String, HubEntry>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val item = obj.getJSONObject(k)
                map[k] = HubEntry(
                    cal = item.optString("cal", "1:1"),
                    e = item.optString("e", "1:1"),
                    o = item.optString("o", "1:1"),
                    c = item.optString("c", "1:1"),
                    t8 = item.optString("t8", "1:1"),
                    c4 = item.optString("c4", "1:1"),
                    cons = item.optString("cons", "")
                )
            }
            cache = map
            return map
        }
    }

    fun pickFor(entry: HubEntry?, mode: String, rotIdx: Int, slotIdx: Int): String {
        if (mode == "rot") {
            val rKey = listOf("A", "B", "C")[rotIdx % 3]
            return ROTATIONS[rKey]?.getOrNull(slotIdx) ?: "1:1"
        }
        if (entry == null) return "—"
        return when (mode) {
            "t8" -> entry.t8
            "c4" -> entry.c4
            else -> entry.cal
        }
    }

    private fun resultOf(score: String): String {
        val parts = score.split(":")
        if (parts.size != 2) return "D"
        val h = parts[0].toIntOrNull() ?: return "D"
        val a = parts[1].toIntOrNull() ?: return "D"
        return when {
            h > a -> "H"
            a > h -> "A"
            else -> "D"
        }
    }

    private fun marginFor(score: String, side: String): Int {
        val parts = score.split(":")
        if (parts.size != 2) return 0
        val h = parts[0].toIntOrNull() ?: return 0
        val a = parts[1].toIntOrNull() ?: return 0
        return if (side == "H") h - a else a - h
    }

    fun pickTopDouble(data: Map<String, HubEntry>, fixtures: List<FixturePair>): List<DoublePick> {
        val candidates = mutableListOf<DoublePick>()
        fixtures.forEachIndexed { idx, fx ->
            val entry = data[fx.key] ?: return@forEachIndexed
            val side = resultOf(entry.cal)
            if (side == "D") return@forEachIndexed
            val agree = listOf(resultOf(entry.e), resultOf(entry.o), resultOf(entry.c)).count { it == side }
            if (agree < 2) return@forEachIndexed
            val calDiff = abs(marginFor(entry.cal, side))
            var pts = if (agree == 3) 4.0 else 2.0
            if (calDiff >= 2) pts += 2.0
            if (side == "A") pts += 0.5
            val avgMargin = listOf(entry.e, entry.o, entry.c).sumOf { marginFor(it, side) } / 3.0
            pts += (avgMargin * 0.4).coerceIn(0.0, 2.0)
            candidates.add(DoublePick(idx + 1, fx, side, agree, entry.cal, pts))
        }
        return candidates.sortedByDescending { it.score }.take(2)
    }
}
