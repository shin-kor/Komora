package eu.kanade.tachiyomi.ui.komora

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate

/**
 * Built-in URL acquisition entry. Saved works retain LocalSource.ID so no migration is needed.
 * The Sources tab opens the import screen, not an online catalogue.
 */
internal object DCtoonSource : Source {
    const val ID = 0x4B4F4D4F52414443L
    const val NAME = "DCtoon"

    override val id = ID
    override val name = NAME
    override val lang = "ko"
    override val supportsLatest = false
    override val disableRelatedMangas = true

    override suspend fun getPopularManga(page: Int) = MangasPage(emptyList(), false)

    override suspend fun getLatestUpdates(page: Int) = MangasPage(emptyList(), false)

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) = MangasPage(emptyList(), false)

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ) = SMangaUpdate(manga, chapters)

    override suspend fun getPageList(chapter: SChapter): List<Page> = emptyList()
}
