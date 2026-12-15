package eu.kanade.tachiyomi.ui.komora

import eu.kanade.tachiyomi.ui.komora.atoon.AtoonVendor
import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.SavedStateHandle
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

internal interface VendorAdapter {
    val source: Source? get() = null
    val key: String get() = "other"
    val label: String get() = key
    val libraryFilterOrder: Int get() = Int.MAX_VALUE
    val directLibraryIdentity: Boolean get() = false
    fun matchesWork(manga: Manga): Boolean = source?.id == manga.source
    suspend fun libraryIds(context: Context, library: List<LibraryManga>): Set<Long> = emptySet()
    val home: (() -> Screen)? get() = null
    fun libraryWork(manga: Manga): Screen? = null
    val coverTheme: Boolean get() = true
    val authorContent: (@Composable (String, (String) -> Unit) -> Unit)? get() = null
    val recordsReads: Boolean get() = false
    val readerCountKey: String get() = "vendor_counted"
    fun initialize(application: Application) {}
    @Composable
    fun detail(context: Context, manga: Manga, navigator: Navigator): VendorDetail = VendorDetail()
    suspend fun coverFile(context: Context, cover: MangaCover): File? = null
    suspend fun recordRead(context: Context, manga: Manga) {}
    suspend fun recordChapterRead(context: Context, manga: Manga, chapterUrl: String) = recordRead(context, manga)
}

private object DefaultVendor : VendorAdapter {
    override val label = "기타"
}
internal object VendorRegistry {
    private val adapters = listOf(DCtoonVendor, AtoonVendor)
    val sources: List<Source> get() = adapters.mapNotNull { it.source }
    val allKeys = adapters.map { it.key }.toSet() + DefaultVendor.key
    val filterOptions = (adapters + DefaultVendor).sortedBy { it.libraryFilterOrder }.map { it.key to it.label }
    fun isCustomSource(sourceId: Long): Boolean = adapters.any { it.source?.id == sourceId }
    fun resolve(sourceId: Long): VendorAdapter = adapters.firstOrNull { it.source?.id == sourceId } ?: DefaultVendor
    suspend fun resolveCover(cover: MangaCover): VendorAdapter {
        val direct = resolve(cover.sourceId)
        if (direct != DefaultVendor) return direct
        val manga = runCatching { Injekt.get<tachiyomi.domain.manga.repository.MangaRepository>().getMangaById(cover.mangaId) }.getOrNull()
        return manga?.let(::resolveWork) ?: direct
    }
    fun resolveWork(manga: Manga): VendorAdapter = adapters.firstOrNull { it.matchesWork(manga) } ?: DefaultVendor
    fun initialize(application: Application) { adapters.forEach { it.initialize(application) } }
    suspend fun libraryScreen(mangaId: Long): Screen {
        val manga = Injekt.get<tachiyomi.domain.manga.repository.MangaRepository>().getMangaById(mangaId)
        return resolveWork(manga).libraryWork(manga) ?: eu.kanade.tachiyomi.ui.manga.MangaScreen(mangaId)
    }
    suspend fun filterLibrary(context: Context, library: List<LibraryManga>, sourceFilter: Long?, selected: Set<String>): List<LibraryManga> {
        if (sourceFilter != null) return library.filter { row -> row.manga.source == sourceFilter || resolveWork(row.manga).source?.id == sourceFilter }
        if (selected == allKeys) return library
        val indirect = adapters.filterNot { it.directLibraryIdentity }
        val indirectIds = indirect.filter { it.key in selected || DefaultVendor.key in selected }
            .associateWith { it.libraryIds(context, library) }
        return library.filter { row ->
            val direct = resolveWork(row.manga).takeIf { it.directLibraryIdentity }
            val key = direct?.key ?: indirectIds.entries.firstOrNull { row.id in it.value }?.key ?: DefaultVendor.key
            key in selected
        }
    }
}

internal val LocalVendorLibraryBadge = staticCompositionLocalOf<(@Composable (Manga) -> Unit)?> { null }

internal class VendorReaderSession {
    private var job: Job? = null
    fun onPage(manga: Manga?, page: ReaderPage, incognito: Boolean, savedState: SavedStateHandle, scope: CoroutineScope) {
        if (manga == null || !manga.favorite || incognito) return
        val adapter = VendorRegistry.resolveWork(manga)
        if (!adapter.recordsReads) return
        val chapter = page.chapter.chapter
        val key = "${adapter.readerCountKey}_${chapter.id}"
        if (savedState.get<Boolean>(key) == true) return
        job?.cancel()
        job = scope.launch {
            page.statusFlow.first { it == Page.State.Ready }
            if (savedState.get<Boolean>(key) != true) {
                withContext(NonCancellable) {
                    adapter.recordChapterRead(Injekt.get<Application>(), manga, chapter.url)
                    savedState[key] = true
                }
            }
        }
    }
}
