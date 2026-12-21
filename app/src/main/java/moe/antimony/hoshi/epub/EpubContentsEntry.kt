package moe.antimony.hoshi.epub

internal data class EpubContentsEntry(
    val label: String,
    val spineIndex: Int,
    val fragment: String?,
    val characterStart: Int?,
    val depth: Int,
)

internal fun EpubBook.buildContentsEntries(): List<EpubContentsEntry> = buildList {
    fun visit(item: EpubTocItem, depth: Int) {
        item.href?.let { href ->
            val spineIndex = tocHrefIndex.chapterIndex(href) ?: return@let
            val fragment = href.substringAfter('#', "").ifBlank { null }
            add(EpubContentsEntry(item.label, spineIndex, fragment, tocCharacterStart(spineIndex, fragment), depth))
        }
        item.children.forEach { visit(it, depth + 1) }
    }
    toc.forEach { visit(it, 0) }
    if (isEmpty()) {
        chapters.forEachIndexed { index, chapter ->
            add(
                EpubContentsEntry(
                    label = chapter.heading ?: chapter.href.substringAfterLast('/').substringBeforeLast('.').ifBlank { title },
                    spineIndex = index,
                    fragment = null,
                    characterStart = bookInfo.chapterInfo[chapter.href]?.currentTotal,
                    depth = 0,
                ),
            )
        }
    }
}.let { withUnlistedChapters(it) }

// Chapters that the TOC skips get their own entry when they have a heading.
// Each one goes before the first TOC entry that comes after it in the spine.
// It takes the shallower depth of its two neighbors.
private fun EpubBook.withUnlistedChapters(entries: List<EpubContentsEntry>): List<EpubContentsEntry> {
    val listed = entries.mapTo(HashSet()) { it.spineIndex }
    if (listed.size == chapters.size) return entries
    val unlisted = chapters.withIndex().mapNotNull { (index, chapter) ->
        val heading = chapter.heading?.takeIf { index !in listed } ?: return@mapNotNull null
        EpubContentsEntry(heading, index, null, bookInfo.chapterInfo[chapter.href]?.currentTotal, 0)
    }
    if (unlisted.isEmpty()) return entries
    val merged = ArrayList<EpubContentsEntry>(entries.size + unlisted.size)
    var next = 0
    for (entry in entries) {
        while (next < unlisted.size && unlisted[next].spineIndex < entry.spineIndex) {
            merged += unlisted[next++].copy(depth = minOf(merged.lastOrNull()?.depth ?: 0, entry.depth))
        }
        merged += entry
    }
    while (next < unlisted.size) merged += unlisted[next++]
    return merged
}
