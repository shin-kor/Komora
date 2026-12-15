package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.domain.chapter.interactor.GetMergedChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.LogicalCollection
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal data class AtoonLibraryChapter(val chapter: Chapter, val original: AtoonComic?, val user: AtoonWorkUser)
internal data class AtoonLibraryWork(val manga: Manga, val chapters: List<AtoonLibraryChapter>, val user: AtoonWorkUser)

internal object AtoonLibraryRepository {
    const val GROUP_PREFIX = LogicalCollection.URL_PREFIX + "atoon:"
    fun isGroup(manga: Manga) = LogicalCollection.belongsTo(manga, "atoon")
    fun isWork(manga: Manga) = manga.source == AtoonSource.ID || isGroup(manga)

    suspend fun chapters(manga: Manga): List<Chapter> = if (isGroup(manga)) {
        Injekt.get<GetMergedChaptersByMangaId>().await(manga.id, dedupe = false, applyFilter = false)
    } else {
        Injekt.get<ChapterRepository>().getChapterByMangaId(manga.id).sortedBy { it.sourceOrder }
    }

    suspend fun owner(toonId: String): Manga? = withContext(Dispatchers.IO) {
        memberships(Injekt.get<MangaRepository>().getFavorites())[toonId]
    }

    suspend fun memberships(favorites: List<Manga>): Map<String, Manga> = withContext(Dispatchers.IO) {
        buildMap {
            favorites.filter { it.favorite && isWork(it) }.forEach { manga ->
                chapters(manga).forEach { chapter ->
                    val prior = put(chapter.url, manga)
                    check(prior == null || prior.id == manga.id) { "원본 회차 소속이 중복되어 있습니다." }
                }
            }
        }
    }

    suspend fun protectedOriginals(favoritesOnly: Boolean): Set<String> = withContext(Dispatchers.IO) {
        val mangas = Injekt.get<MangaRepository>().getAll().filter { isWork(it) && (!favoritesOnly || it.favorite) }
        buildSet {
            mangas.forEach { manga ->
                if (!isGroup(manga)) add(manga.url)
                addAll(chapters(manga).map { it.url })
            }
        }
    }

    suspend fun workStats(db: AtoonDatabase): Map<Long, AtoonWorkUser> {
        val result = db.mangaUserData().toMutableMap()
        val originals = db.userData()
        val favorites = Injekt.get<MangaRepository>().getFavorites()
        favorites.filter(::isGroup).forEach { manga ->
            val legacyId = manga.url.removePrefix(GROUP_PREFIX).takeIf { it.startsWith("legacy-") }?.removePrefix("legacy-")?.toLongOrNull()
            if (legacyId != null && manga.id !in result) db.seedGroupRating(manga.id, legacyId)
            val rating = if (manga.id in result) result[manga.id]?.rating else legacyId?.let { result[it]?.rating }
            result[manga.id] = AtoonWorkUser(chapters(manga).sumOf { originals[it.url]?.reads ?: 0L }, rating)
        }
        favorites.filter { it.source == AtoonSource.ID }.forEach { manga ->
            val entries = chapters(manga)
            if (entries.size == 1 && entries.single().url == manga.url) {
                result[manga.id] = AtoonWorkUser(originals[manga.url]?.reads ?: 0L, result[manga.id]?.rating)
            }
        }
        return result
    }

    suspend fun work(context: Context, mangaId: Long): AtoonLibraryWork? = withContext(Dispatchers.IO) {
        val manga = Injekt.get<MangaRepository>().getMangaById(mangaId)
        if (!isWork(manga) || !manga.favorite) return@withContext null
        val chapters = chapters(manga)
        val db = AtoonRepository.get(context).db
        val originals = db.comics(chapters.map { it.url }).associateBy { it.toonId }
        val users = db.userData()
        val repository = Injekt.get<ChapterRepository>()
        val normalized = chapters.map { chapter ->
            val original = originals[chapter.url]
            if (original != null) normalizeAtoonChapter(repository, chapter, original.chapterName) else chapter
        }
        AtoonLibraryWork(manga, normalized.map { AtoonLibraryChapter(it, originals[it.url], users[it.url] ?: AtoonWorkUser()) },
            workStats(db)[mangaId] ?: AtoonWorkUser())
    }
}
