package eu.kanade.tachiyomi.ui.komora

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.tachiyomi.ui.komora.atoon.AtoonComic
import eu.kanade.tachiyomi.ui.komora.atoon.AtoonMainScreen
import eu.kanade.tachiyomi.ui.komora.atoon.AtoonPreviewDialog
import eu.kanade.tachiyomi.ui.komora.atoon.AtoonRepository
import tachiyomi.domain.manga.model.Manga

internal data class VendorDetail(
    val onTagSearch: ((String) -> Unit)? = null,
    val onAuthorClick: ((String) -> Unit)? = null,
    val onCoverLongClick: (() -> Unit)? = null,
    val tagContent: (@Composable (List<String>, Boolean, (String) -> Unit) -> Unit)? = null,
    val ratingContent: (@Composable (Manga, Boolean) -> Unit)? = null,
)

@Composable
internal fun rememberVendorDetail(
    context: Context,
    manga: Manga,
    origins: List<String>,
    navigator: Navigator,
): VendorDetail = VendorRegistry.resolve(manga.source).detail(context, manga, navigator)

internal val LocalVendorDetail = androidx.compose.runtime.staticCompositionLocalOf { VendorDetail() }

@Composable
internal fun AtoonVendorDetail(context: Context, manga: Manga, navigator: Navigator): VendorDetail {
    val repo = remember(context) { AtoonRepository.get(context) }
    var comic by remember(manga.id) { mutableStateOf<AtoonComic?>(null) }
    var showPreview by remember(manga.id) { mutableStateOf(false) }
    LaunchedEffect(manga.id, manga.url) {
        comic = repo.comic(manga.url)
        comic?.let { repo.prefetchPreviews(it) }
    }
    if (showPreview) {
        comic?.let { AtoonPreviewDialog(repo, it) { showPreview = false } }
    }
    return VendorDetail(
        tagContent = { tags, expanded, click -> eu.kanade.tachiyomi.ui.komora.atoon.AtoonDetailTags(tags, expanded, click) },
        ratingContent = { work, detailed -> eu.kanade.tachiyomi.ui.komora.atoon.AtoonRatingControl(work, detailed) },
        onTagSearch = { navigator.push(AtoonMainScreen("tag", it)) },
        onAuthorClick = { navigator.push(AtoonMainScreen("artist", it)) },
        onCoverLongClick = if (comic != null) ({ showPreview = true }) else null,
    )
}
