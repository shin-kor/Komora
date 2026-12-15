package eu.kanade.tachiyomi.ui.komora.atoon

import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.komora.VendorAdapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

internal object AtoonVendor : VendorAdapter {
    override val source = AtoonSource
    override val key = "atoon"
    override val label = "Atoon"
    override val libraryFilterOrder = 0
    override val directLibraryIdentity = true
    override fun matchesWork(manga: Manga) = AtoonLibraryRepository.isWork(manga)
    override val home: () -> Screen = { AtoonHomeScreen() }
    override fun libraryWork(manga: Manga): Screen? = if (manga.favorite) AtoonWorkScreen(manga.id) else null
    override val coverTheme = false
    override val recordsReads = true
    override val readerCountKey = "atoon_counted"
    override val authorContent: @Composable (String, (String) -> Unit) -> Unit = { author, click -> AtoonDetailAuthors(author, click) }
    override fun initialize(application: Application) = AtoonPerformance.initialize(application)
    @Composable
    override fun detail(context: Context, manga: Manga, navigator: Navigator) = AtoonVendorDetail(context, manga, navigator)
    override suspend fun coverFile(context: Context, cover: MangaCover): File? {
        val manga = Injekt.get<MangaRepository>().getMangaById(cover.mangaId) ?: return null
        val repo = AtoonRepository.get(context)
        val comic = if (AtoonLibraryRepository.isGroup(manga)) {
            val entries = AtoonLibraryRepository.chapters(manga)
            val originals = repo.db.comics(entries.map { it.url })
            originals.firstOrNull { it.coverUrl == manga.thumbnailUrl } ?: originals.firstOrNull()
        } else repo.comic(manga.url)
        if (comic == null) return null
        val url = comic.coverUrl ?: return null
        return repo.cachedImage(comic, url, "cover", emptySet())
    }
    override suspend fun recordRead(context: Context, manga: Manga) = AtoonUserData.read(context, manga.url)
    override suspend fun recordChapterRead(context: Context, manga: Manga, chapterUrl: String) = AtoonUserData.read(context, chapterUrl)
}
