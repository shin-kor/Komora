package eu.kanade.tachiyomi.ui.komora.atoon

import android.app.Application
import eu.kanade.tachiyomi.network.GET
import okhttp3.Request
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal object AtoonSource : HttpSource() {
    const val ID = 0x4B4F4D4F52414154L
    override val id = ID
    override val name = "Atoon"
    override val lang = "all"
    override val baseUrl: String get() = AtoonRepository.provider?.baseUrl.orEmpty()
    override val supportsLatest = false
    override val disableRelatedMangas = true
    private fun repository() = AtoonRepository.get(Injekt.get<Application>())

    override suspend fun getPopularManga(page: Int): MangasPage = MangasPage(emptyList(), false)
    override suspend fun getLatestUpdates(page: Int): MangasPage = MangasPage(emptyList(), false)
    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage = MangasPage(emptyList(), false)

    override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate {
        val comic = checkNotNull(repository().comic(manga.url)) { "Atoon 작품 정보 없음" }
        val updated = if (fetchDetails) comic.toManga() else manga
        val list = if (fetchChapters) listOf(SChapter.create().apply {
            url = comic.toonId
            name = comic.title
            chapter_number = 1f
        }) else chapters
        return SMangaUpdate(updated, list)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val comic = checkNotNull(repository().comic(chapter.url)) { "Atoon 작품 정보 없음" }
        return repository().images(comic).mapIndexed { index, image -> Page(index, comic.detailUrl, image.url) }
    }

    override fun imageRequest(page: Page): Request =
        GET(checkNotNull(page.imageUrl), headers.newBuilder().set("Referer", page.url).build())

    override fun getMangaUrl(manga: SManga): String = baseUrl
    override fun getChapterUrl(chapter: SChapter): String = baseUrl
}

internal fun AtoonComic.toManga(): SManga = SManga.create().also {
    it.url = toonId
    it.title = title
    it.author = authors.joinToString(", ")
    it.genre = tags.joinToString(", ")
    it.thumbnail_url = coverUrl
    it.description = listOf(language, category, date).filter(String::isNotBlank).joinToString(" · ")
    it.status = SManga.COMPLETED
    it.initialized = true
}
