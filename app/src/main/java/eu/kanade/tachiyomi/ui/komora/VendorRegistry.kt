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
    val home: (() -> Screen)? get() = null
    val coverTheme: Boolean get() = true
    val authorContent: (@Composable (String, (String) -> Unit) -> Unit)? get() = null
    val recordsReads: Boolean get() = false
    val readerCountKey: String get() = "vendor_counted"
    fun initialize(application: Application) {}
    @Composable
    fun detail(context: Context, manga: Manga, navigator: Navigator): VendorDetail = VendorDetail()
    suspend fun coverFile(context: Context, cover: MangaCover): File? = null
    suspend fun recordRead(context: Context, manga: Manga) {}
}

private object DefaultVendor : VendorAdapter
internal object VendorRegistry {
    private val adapters = listOf(DCtoonVendor, AtoonVendor)
    val sources: List<Source> get() = adapters.mapNotNull { it.source }
    val allKeys = adapters.map { it.key }.toSet() + DefaultVendor.key
    val filterOptions = listOf(AtoonVendor.key to "Atoon", DCtoonVendor.key to "DCtoon", DefaultVendor.key to "기타")
    fun isCustomSource(sourceId: Long): Boolean = adapters.any { it.source?.id == sourceId }
    fun resolve(sourceId: Long): VendorAdapter = adapters.firstOrNull { it.source?.id == sourceId } ?: DefaultVendor
    fun initialize(application: Application) { adapters.forEach { it.initialize(application) } }
    suspend fun filterLibrary(context: Context, library: List<LibraryManga>, sourceFilter: Long?, selected: Set<String>): List<LibraryManga> {
        if (sourceFilter != null) return library.filter { it.manga.source == sourceFilter }
        if (selected == allKeys) return library
        val dcIds = if ("dctoon" in selected || "other" in selected) {
            KomoraCatalogueCache.update(context, library)
            KomoraCatalogueCache.works.value.map { it.id }.toSet()
        } else emptySet()
        return library.filter { row ->
            val key = when {
                resolve(row.manga.source).key == AtoonVendor.key -> AtoonVendor.key
                row.id in dcIds -> DCtoonVendor.key
                else -> DefaultVendor.key
            }
            key in selected
        }
    }
}

internal val LocalVendorLibraryBadge = staticCompositionLocalOf<(@Composable (Manga) -> Unit)?> { null }

internal class VendorReaderSession {
    private var job: Job? = null
    fun onPage(manga: Manga?, page: ReaderPage, incognito: Boolean, savedState: SavedStateHandle, scope: CoroutineScope) {
        if (manga == null || !manga.favorite || incognito) return
        val adapter = VendorRegistry.resolve(manga.source)
        if (savedState.get<Boolean>(adapter.readerCountKey) == true) return
        if (!adapter.recordsReads) return
        job?.cancel()
        job = scope.launch {
            page.statusFlow.first { it == Page.State.Ready }
            if (savedState.get<Boolean>(adapter.readerCountKey) != true) {
                savedState[adapter.readerCountKey] = true
                withContext(NonCancellable) {
                    adapter.recordRead(Injekt.get<Application>(), manga)
                }
            }
        }
    }
}
