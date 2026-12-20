package moe.antimony.hoshi.features.levels

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import moe.antimony.hoshi.content.ContentLanguageProfile

/**
 * Estimated levels of words: JLPT N5–N1 for Japanese and HSK 1–7-9 for Chinese, from the word
 * lists in `assets/levels/` (the same lists as the Language app):
 * - `jlpt.json`: open-anki-jlpt-decks (MIT), from Jonathan Waller's tanos.co.uk lists (CC BY);
 *   word -> 1 (N5) … 5 (N1). The JLPT has no official lists, so these are estimates.
 * - `hsk.json`: HSK 3.0 word levels; word -> 1 … 7 (7 = HSK 7–9).
 */
internal object WordLevels {
    @Volatile private var appContext: Context? = null
    @Volatile private var jlptMap: Map<String, Int>? = null
    @Volatile private var hskMap: Map<String, Int>? = null
    private val jlpt: Map<String, Int> get() = jlptMap ?: load("levels/jlpt.json").also { if (appContext != null) jlptMap = it }
    private val hsk: Map<String, Int> get() = hskMap ?: load("levels/hsk.json").also { if (appContext != null) hskMap = it }
    private val loaded: Boolean get() = appContext != null || jlptMap != null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Lists given directly, for tests (no assets in JVM tests). */
    internal fun useLists(jlpt: Map<String, Int>?, hsk: Map<String, Int>?) {
        jlptMap = jlpt
        hskMap = hsk
    }

    private fun load(path: String): Map<String, Int> {
        val context = appContext ?: return emptyMap()
        return runCatching {
            val text = context.assets.open(path).bufferedReader().use { it.readText() }
            Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonPrimitive.int }
        }.getOrDefault(emptyMap())
    }

    /** The list a content language uses, or null for languages without one. */
    fun listFor(languageId: String): LevelList? = when (languageId) {
        ContentLanguageProfile.JapaneseLanguageId -> LevelList.Jlpt
        ContentLanguageProfile.ChineseLanguageId -> LevelList.Hsk
        else -> null
    }

    fun levelOf(list: LevelList, word: String): Int? = when (list) {
        LevelList.Jlpt -> jlpt[word] ?: jlpt[word.katakanaToHiragana()]
        LevelList.Hsk -> hsk[word]
    }

    /** {"ja": 3, "zh": 2} for the lists that have the word; null when none has it (or the lists aren't loaded). */
    fun levelsJson(word: String): JsonObject? {
        if (!loaded) return null
        val ja = levelOf(LevelList.Jlpt, word)
        val zh = levelOf(LevelList.Hsk, word)
        if (ja == null && zh == null) return null
        return buildJsonObject {
            ja?.let { put(ContentLanguageProfile.JapaneseLanguageId, it) }
            zh?.let { put(ContentLanguageProfile.ChineseLanguageId, it) }
        }
    }
}

internal enum class LevelList(
    /** Bands, from the easiest: name and colour. */
    val bands: List<Pair<String, Long>>,
    /** Weight of each band in a text's score (index 0 unused). */
    val weights: IntArray,
) {
    Jlpt(
        listOf("N5" to 0xFFF4846F, "N4" to 0xFF5FBFAD, "N3" to 0xFFF3C768, "N2" to 0xFF4A86C5, "N1" to 0xFFA98CC0),
        intArrayOf(0, 1, 2, 3, 4, 5),
    ),
    Hsk(
        listOf(
            "HSK 1" to 0xFFF4846F, "HSK 2" to 0xFF5FBFAD, "HSK 3" to 0xFFF3C768, "HSK 4" to 0xFF4A86C5,
            "HSK 5" to 0xFFA98CC0, "HSK 6" to 0xFFD8C09A, "HSK 7–9" to 0xFFB0B0B0,
        ),
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 8),
    );

    val top: Int get() = bands.size

    /** The band (1 = easiest) a score is closest to. */
    fun bandOf(score: Double): Int = when (this) {
        Jlpt -> Math.round(score).toInt().coerceIn(1, top)
        Hsk -> if (score >= 7) 7 else Math.round(score).toInt().coerceIn(1, 6)
    }

    /** A score as people say it: "N3.7" (between N4 and N3) or "HSK 4.2". */
    fun scoreLabel(score: Double): String = when (this) {
        Jlpt -> "N" + String.format(java.util.Locale.US, "%.1f", 6 - score)
        Hsk -> "HSK " + String.format(java.util.Locale.US, "%.1f", score)
    }
}

/** Katakana to hiragana (ー and other characters stay), for kana-written words. */
internal fun String.katakanaToHiragana(): String = buildString(length) {
    for (c in this@katakanaToHiragana) append(if (c in 'ァ'..'ヶ') c - 0x60 else c)
}
