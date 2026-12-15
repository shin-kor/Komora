package eu.kanade.tachiyomi.ui.komora

import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal object LocalWorkOperations {
    data class OrderState(val manga: Manga, val visible: List<Chapter>, val chapters: List<Chapter>)
    fun supports(manga: Manga) = manga.source == 0L
    suspend fun delete(manga: Manga, chapters: List<Chapter>): Boolean {
        if (!supports(manga)) return false
        KomoraDownloadWorker.exclusive { KomoraStorage.deleteFromDetail(manga.url, chapters) }
        return true
    }

    suspend fun move(id: Long, delta: Int, mangaRepository: MangaRepository, currentState: () -> OrderState?) {
        KomoraDownloadWorker.exclusive {
            val current = currentState() ?: return@exclusive
            val visible = current.visible
            val from = visible.indexOfFirst { it.id == id }
            if (from < 0) return@exclusive
            val to = (from + delta).coerceIn(0, visible.lastIndex)
            if (from == to) return@exclusive
            val all = current.chapters.distinctBy { it.id }.sortedWith(getChapterSort(current.manga)).toMutableList()
            val source = all.indexOfFirst { it.id == id }
            val destination = all.indexOfFirst { it.id == visible[to].id }
            if (source < 0 || destination < 0) return@exclusive
            all.add(destination, all.removeAt(source))
            Injekt.get<ChapterRepository>().updateAll(all.mapIndexed { index, chapter -> ChapterUpdate(id = chapter.id, sourceOrder = index.toLong()) })
            val fresh = mangaRepository.getMangaByUrlAndSourceId(current.manga.url, current.manga.source) ?: return@exclusive
            check(mangaRepository.update(MangaUpdate(id = fresh.id, chapterFlags = (fresh.chapterFlags and Manga.CHAPTER_SORTING_MASK.inv()) or Manga.CHAPTER_SORTING_CUSTOM)))
        }
    }
}
