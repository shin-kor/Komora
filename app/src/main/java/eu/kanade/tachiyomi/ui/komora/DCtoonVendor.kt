package eu.kanade.tachiyomi.ui.komora

import eu.kanade.presentation.util.Screen

internal object DCtoonVendor : VendorAdapter {
    override val source = DCtoonSource
    override val key = "dctoon"
    override val label = "DCtoon"
    override val libraryFilterOrder = 1
    override suspend fun libraryIds(context: android.content.Context, library: List<tachiyomi.domain.library.model.LibraryManga>): Set<Long> {
        KomoraCatalogueCache.update(context, library)
        return KomoraCatalogueCache.works.value.map { it.id }.toSet()
    }
    override val home: () -> Screen = { DCtoonWorksScreen() }
}
