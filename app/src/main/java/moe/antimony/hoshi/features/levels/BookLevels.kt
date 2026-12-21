package moe.antimony.hoshi.features.levels

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.yield
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import moe.antimony.hoshi.epub.EpubBook
import moe.antimony.hoshi.epub.visibleReaderText

/**
 * A book's estimated JLPT or HSK level, the way the Language app scores a text: the average weight
 * of the different listed words it uses (each word once), shown as "N3.7" or "HSK 4.2", plus how
 * the book's word occurrences spread over the levels.
 *
 * Hoshi has no word split, so the words come from the reader's own dictionaries: from each place in
 * the text the longest dictionary word (deinflected to its dictionary form, as the lookup popup does),
 * then the text after it. A sample of the book is read (spread over all chapters), once per book,
 * when it is first opened; results are kept in the app's files by book folder.
 */
@Serializable
internal data class BookLevel(
    val list: String,                 // LevelList name
    val score: Double,
    /** Word occurrences per band: index 0 = not on the list, 1… = band. */
    val mix: List<Int>,
    val version: Int = BookLevels.Version,
) {
    val levelList: LevelList? get() = runCatching { LevelList.valueOf(list) }.getOrNull()
    val band: Int get() = levelList?.bandOf(score) ?: 0
    val label: String get() = levelList?.scoreLabel(score).orEmpty()
}

internal object BookLevels {
    const val Version = 1
    /** Characters of the book read for the estimate, spread over its chapters. */
    private const val SampleCharacters = 12_000
    private val json = Json { ignoreUnknownKeys = true }

    private var store: File? = null
    private val state = MutableStateFlow<Map<String, BookLevel>>(emptyMap())
    /** Book folder name -> its level. */
    val levels: StateFlow<Map<String, BookLevel>> = state.asStateFlow()

    // The estimate runs on its own, so leaving the reader before it ends doesn't throw it away.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val running = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Starts working out the book's level in the background, unless it is known or already running. */
    fun request(bookFolder: String, book: EpubBook, languageId: String, lookup: (String) -> Pair<Int, String>?) {
        val list = WordLevels.listFor(languageId) ?: return
        val had = state.value[bookFolder]
        if (had != null && had.version == Version && had.list == list.name) return
        if (!running.add(bookFolder)) return
        scope.launch {
            try { ensure(bookFolder, book, languageId, lookup) } catch (_: Exception) { } finally { running.remove(bookFolder) }
        }
    }

    fun init(context: Context) {
        val file = File(context.filesDir, "book-levels.json")
        store = file
        state.value = runCatching { json.decodeFromString<Map<String, BookLevel>>(file.readText()) }.getOrDefault(emptyMap())
    }

    private fun save() {
        val file = store ?: return
        runCatching {
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(state.value))
            tmp.renameTo(file)
        }
    }

    /**
     * Works out the book's level if it isn't known yet. [lookup] returns the longest dictionary word at
     * the start of a text: what it covered of the text and its dictionary form (null when none).
     */
    suspend fun ensure(bookFolder: String, book: EpubBook, languageId: String, lookup: (String) -> Pair<Int, String>?) {
        val list = WordLevels.listFor(languageId) ?: return
        val had = state.value[bookFolder]
        if (had != null && had.version == Version && had.list == list.name) return
        val text = sample(book)
        val level = score(text, list, lookup) ?: return
        state.update { it + (bookFolder to level) }
        save()
    }

    fun forget(bookFolder: String) {
        if (bookFolder !in state.value) return
        state.update { it - bookFolder }
        save()
    }

    /** Up to [SampleCharacters] of the book's text, taken evenly from its chapters. */
    private suspend fun sample(book: EpubBook): String {
        val chapters = book.chapters.mapNotNull { chapter ->
            yield()
            (book.readResource(chapter.href)?.toString(Charsets.UTF_8) ?: chapter.html).visibleReaderText(preserveParagraphs = true).takeIf { it.isNotBlank() }
        }
        val total = chapters.sumOf { it.length }.coerceAtLeast(1)
        if (total <= SampleCharacters) return chapters.joinToString("\n")
        return chapters.joinToString("\n") { text ->
            val share = (text.length.toLong() * SampleCharacters / total).toInt().coerceAtLeast(200).coerceAtMost(text.length)
            val start = ((text.length - share) / 2).coerceAtLeast(0)
            text.substring(start, start + share)
        }
    }

    internal suspend fun score(text: String, list: LevelList, lookup: (String) -> Pair<Int, String>?): BookLevel? {
        val mix = IntArray(list.top + 1)
        val seen = HashSet<String>()
        var sum = 0.0
        var count = 0
        var i = 0
        var steps = 0
        while (i < text.length) {
            val c = text[i]
            if (!c.isCjkOrKana()) { i++; continue }
            if (++steps % 200 == 0) yield()
            val found = lookup(text.substring(i, minOf(text.length, i + 16)))
            if (found == null || found.first <= 0) { i++; continue }
            val word = found.second
            val band = WordLevels.levelOf(list, word)
            mix[band ?: 0]++
            if (band != null && seen.add(word)) { sum += list.weights[band]; count++ }
            i += found.first
        }
        if (count == 0) return null
        return BookLevel(list = list.name, score = sum / count, mix = mix.toList())
    }
}

private fun Char.isCjkOrKana(): Boolean =
    this in '\u3040'..'\u30ff' || this in '\u3400'..'\u4dbf' || this in '\u4e00'..'\u9fff' || this in '\uf900'..'\ufaff' ||
        this == '々' || this == '〆' || Character.isSurrogate(this)
