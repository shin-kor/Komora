package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal data class AtoonLibraryChapter(
    val chapter: Chapter,
    val original: AtoonComic?,
    val user: AtoonWorkUser,
)

internal data class AtoonLibraryWork(
    val manga: Manga,
    val chapters: List<AtoonLibraryChapter>,
    val user: AtoonWorkUser,
)

internal object AtoonLibraryRepository {
    // The common chapter parent is the canonical membership. The source URL identifies the original.
    suspend fun owner(toonId: String): Manga? = withContext(Dispatchers.IO) {
        val mangas = Injekt.get<MangaRepository>()
        val chapters = Injekt.get<ChapterRepository>()
        val favorites = mangas.getFavorites().filter { it.source == AtoonSource.ID }.associateBy { it.id }
        chapters.getChapterByUrl(toonId).mapNotNull { favorites[it.mangaId] }.distinctBy { it.id }.singleOrNull()
    }

    suspend fun memberships(favorites: List<Manga>): Map<String, Manga> = withContext(Dispatchers.IO) {
        val chapters = Injekt.get<ChapterRepository>()
        buildMap {
            favorites.filter { it.favorite && it.source == AtoonSource.ID }.forEach { manga ->
                chapters.getChapterByMangaId(manga.id).forEach { chapter -> put(chapter.url, manga) }
            }
        }
    }

    suspend fun protectedOriginals(favoritesOnly: Boolean): Set<String> = withContext(Dispatchers.IO) {
        val mangas = Injekt.get<MangaRepository>().getMangaBySourceId(AtoonSource.ID).filter { !favoritesOnly || it.favorite }
        val chapters = Injekt.get<ChapterRepository>()
        buildSet {
            mangas.forEach { manga ->
                add(manga.url)
                addAll(chapters.getChapterByMangaId(manga.id).map { it.url })
            }
        }
    }

    suspend fun work(context: Context, mangaId: Long): AtoonLibraryWork? = withContext(Dispatchers.IO) {
        val manga = Injekt.get<MangaRepository>().getMangaById(mangaId)
        if (manga.source != AtoonSource.ID || !manga.favorite) return@withContext null
        val chapters = Injekt.get<ChapterRepository>().getChapterByMangaId(mangaId)
        val db = AtoonRepository.get(context).db
        val originals = db.comics(chapters.map { it.url }).associateBy { it.toonId }
        val users = db.userData()
        AtoonLibraryWork(
            manga,
            chapters.sortedBy { it.sourceOrder }.map { AtoonLibraryChapter(it, originals[it.url], users[it.url] ?: AtoonWorkUser()) },
            db.mangaUserData()[mangaId] ?: AtoonWorkUser(),
        )
    }
}
