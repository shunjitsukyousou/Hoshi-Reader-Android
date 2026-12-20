package moe.antimony.hoshi.features.levels

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class LevelsTest {
    @Before
    fun lists() {
        WordLevels.useLists(
            jlpt = mapOf("行く" to 1, "映画" to 1, "友達" to 1, "降る" to 1, "傘" to 2, "説明" to 3, "従事" to 5, "ありがとう" to 1),
            hsk = mapOf("我们" to 1, "图书馆" to 3, "天气" to 2),
        )
    }

    @After
    fun reset() = WordLevels.useLists(null, null)

    @Test
    fun wordLevelsByLanguage() {
        assertEquals(LevelList.Jlpt, WordLevels.listFor("ja"))
        assertEquals(LevelList.Hsk, WordLevels.listFor("zh"))
        assertNull(WordLevels.listFor("en"))
        assertEquals(3, WordLevels.levelOf(LevelList.Jlpt, "説明"))
        assertEquals(1, WordLevels.levelOf(LevelList.Jlpt, "アリガトウ"))     // katakana is looked up as hiragana
        assertEquals(3, WordLevels.levelOf(LevelList.Hsk, "图书馆"))
        assertEquals("""{"ja":1}""", WordLevels.levelsJson("映画").toString())
        assertNull(WordLevels.levelsJson("猫"))
    }

    @Test
    fun scoreLabels() {
        assertEquals("N3.7", LevelList.Jlpt.scoreLabel(2.3))
        assertEquals(2, LevelList.Jlpt.bandOf(2.3))
        assertEquals("HSK 4.2", LevelList.Hsk.scoreLabel(4.2))
        assertEquals(7, LevelList.Hsk.bandOf(7.4))
    }

    @Test
    fun bookScoreFromLongestWords() = runBlocking {
        // A stand-in for the dictionary: the longest known word at the start of the text.
        val words = listOf("映画", "友達", "行きました", "説明", "傘", "猫")
        val forms = mapOf("行きました" to "行く")
        val lookup: (String) -> Pair<Int, String>? = { text ->
            words.filter { text.startsWith(it) }.maxByOrNull { it.length }?.let { it.length to (forms[it] ?: it) }
        }
        val level = BookLevels.score("友達と映画を見に行きました。友達の説明、猫と傘。", LevelList.Jlpt, lookup)
        assertNotNull(level)
        // Different listed words: 友達 1, 映画 1, 行く 1, 説明 3, 傘 2 -> (1+1+1+3+2)/5 = 1.6
        assertEquals(1.6, level!!.score, 1e-9)
        assertEquals("N4.4", level.label)
        assertEquals(listOf(1, 4, 1, 1, 0, 0), level.mix)        // 猫 is not on the list; 友達 twice
    }
}
