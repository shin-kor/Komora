package eu.kanade.tachiyomi.ui.komora

import android.content.Context
import androidx.compose.runtime.Composable
import cafe.adriel.voyager.navigator.Navigator
import tachiyomi.domain.manga.model.Manga

internal data class VendorDetail(
    val onTagSearch: ((String) -> Unit)? = null,
    val onAuthorClick: ((String) -> Unit)? = null,
    val onCoverLongClick: (() -> Unit)? = null,
    val tagContent: (@Composable (List<String>, Boolean, (String) -> Unit) -> Unit)? = null,
    val ratingContent: (@Composable (Manga, Boolean) -> Unit)? = null,
    val onOpenOrigin: (() -> Unit)? = null,
    val onChapterOrigin: ((String) -> Unit)? = null,
    val onDelete: (() -> Unit)? = null,
    val onMove: ((Long, Int) -> Unit)? = null,
    val onManage: (() -> Unit)? = null,
    val onImport: (() -> Unit)? = null,
)

@Composable
internal fun rememberVendorDetail(
    context: Context,
    manga: Manga,
    navigator: Navigator,
    onMove: (Long, Int) -> Unit,
): VendorDetail {
    val vendor = VendorRegistry.resolve(manga.source).detail(context, manga, navigator)
    return if (LocalWorkOperations.supports(manga)) rememberLocalWorkDetail(context, manga, navigator, onMove) else vendor
}

internal val LocalVendorDetail = androidx.compose.runtime.staticCompositionLocalOf { VendorDetail() }
