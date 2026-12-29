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

    // Maps common aliases & full/short names (used in Instant Virtuals, Scheduled vFootball, and real PL)
    // to our canonical 3-letter Hub codes.
    private val NAME_TO_CODE = mapOf(
        "ars" to "ARS", "arsenal" to "ARS",
        "ast" to "AST", "avl" to "AST", "aston villa" to "AST", "villa" to "AST",
        "bou" to "BOU", "bournemouth" to "BOU", "afc bournemouth" to "BOU",
        "bre" to "BRE", "brentford" to "BRE",
        "bha" to "BHA", "brighton" to "BHA", "brighton & hove albion" to "BHA",
        "che" to "CHE", "chelsea" to "CHE",
        "cov" to "COV", "coventry" to "COV", "coventry city" to "COV",
        "cry" to "CRY", "crystal palace" to "CRY", "palace" to "CRY",
        "eve" to "EVE", "everton" to "EVE",
        "ful" to "FUL", "fulham" to "FUL",
        "hul" to "HUL", "hull" to "HUL", "hull city" to "HUL",
        "ips" to "IPS", "ipswich" to "IPS", "ipswich town" to "IPS",
        "lee" to "LEE", "leeds" to "LEE", "leeds united" to "LEE",
        "liv" to "LIV", "liverpool" to "LIV",
        "mci" to "MCI", "man city" to "MCI", "manchester city" to "MCI",
        "mun" to "MUN", "man utd" to "MUN", "man united" to "MUN", "manchester united" to "MUN",
        "new" to "NEW", "newcastle" to "NEW", "newcastle united" to "NEW",
        "nfo" to "NFO", "not" to "NFO", "nott'm forest" to "NFO", "nottm forest" to "NFO", "nottingham forest" to "NFO",
        "tot" to "TOT", "spurs" to "TOT", "tottenham" to "TOT", "tottenham hotspur" to "TOT",
        "sun" to "SUN", "sunderland" to "SUN"
    )

    val CORE4 = setOf("1:0", "0:1", "1:1", "0:0")
    val HOT_TEAMS = setOf("BHA", "NEW", "CHE", "CRY")

    val ROTATIONS = mapOf(
        "A" to listOf("0:1", "1:0", "1:1", "1:0", "0:1", "0:1", "1:1", "0:0", "1:1", "1:0"),
        "B" to listOf("1:1", "0:0", "1:0", "1:1", "1:1", "1:0", "0:0", "0:1", "0:0", "0:1"),
        "C" to listOf("0:1", "1:0", "0:1", "0:0", "1:0", "0:1", "1:1", "0:0", "1:1", "1:0")
    )

    fun resolveTeamCode(raw: String): String? {
        val cleaned = raw.trim().lowercase().replace(Regex("""[^a-z0-9&' ]+"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (cleaned.isEmpty()) return null
        NAME_TO_CODE[cleaned]?.let { return it }
        val upper = cleaned.uppercase()
        if (PL_CODES.contains(upper)) return upper
        return null
    }

    // Extra 3-letter aliases commonly used in SportyBet virtuals (e.g. MNC, MNU, NTF, BRI, etc.)
    private val EXTRA_CODES = mapOf(
        "MNC" to "MCI", "MANC" to "MCI", "MCF" to "MCI",
        "MNU" to "MUN", "MANU" to "MUN", "MUFC" to "MUN",
        "NTF" to "NFO", "NOT" to "NFO", "NOTT" to "NFO",
        "AVL" to "AST", "ASV" to "AST",
        "BHA" to "BHA", "BRI" to "BHA", "BRH" to "BHA",
        "BRF" to "BRE", "BRD" to "BRE",
        "BRM" to "BOU", "BOR" to "BOU", "BMO" to "BOU",
        "CRY" to "CRY", "CPFC" to "CRY", "PAL" to "CRY",
        "HUL" to "HUL", "HC" to "HUL",
        "NEW" to "NEW", "NCL" to "NEW", "NUFC" to "NEW",
        "SUN" to "SUN", "SND" to "SUN",
        "TOT" to "TOT", "THS" to "TOT", "SPU" to "TOT",
        "ARS" to "ARS", "CHE" to "CHE", "COV" to "COV", "EVE" to "EVE",
        "FUL" to "FUL", "IPS" to "IPS", "LEE" to "LEE", "LIV" to "LIV"
    )

    private val FULL_NAMES_SORTED: List<Pair<String, String>> by lazy {
        NAME_TO_CODE.entries
            .filter { it.key.length >= 4 }
            .sortedByDescending { it.key.length }
            .map { it.key to it.value }
    }

    /**
     * Extracts all recognizable PL team codes appearing inside a single line of text,
     * even when prefixed/suffixed by timestamps, odds, scores, or ratings.
     */
    fun findTeamCodesInLine(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()

        // Fast exact match
        resolveTeamCode(trimmed)?.let { return listOf(it) }

        val out = mutableListOf<String>()
        val low = trimmed.lowercase()

        // 1. Check multi-word / full team names (longest first)
        var masked = low
        for ((name, code) in FULL_NAMES_SORTED) {
            val idx = masked.indexOf(name)
            if (idx >= 0) {
                val beforeOk = (idx == 0 || !masked[idx - 1].isLetterOrDigit())
                val endIdx = idx + name.length
                val afterOk = (endIdx == masked.length || !masked[endIdx].isLetterOrDigit())
                if (beforeOk && afterOk) {
                    out.add(code)
                    masked = masked.substring(0, idx) + " ".repeat(name.length) + masked.substring(endIdx)
                }
            }
        }

        // 2. Check standalone uppercase 3-4 letter codes (e.g. "ARS", "MNC", "CRYvsNFO")
        if (out.isEmpty()) {
            val codeSplit = trimmed.replace(Regex("""(?i)vs\.?"""), " ")
            for (tok in Regex("""\b[A-Z]{2,4}\b""").findAll(codeSplit)) {
                val u = tok.value
                val mapped = EXTRA_CODES[u] ?: if (PL_CODES.contains(u)) u else null
                if (mapped != null) out.add(mapped)
            }
        }
        return out
    }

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
