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
import eu.kanade.tachiyomi.ui.komora.atoon.AtoonSource
import tachiyomi.domain.manga.model.Manga

internal data class VendorDetail(
    val onTagSearch: ((String) -> Unit)? = null,
    val onAuthorClick: ((String) -> Unit)? = null,
    val onCoverLongClick: (() -> Unit)? = null,
)

@Composable
internal fun rememberVendorDetail(
    context: Context,
    manga: Manga,
    origins: List<String>,
    navigator: Navigator,
): VendorDetail = when {
    manga.source == AtoonSource.ID -> AtoonVendorDetail(context, manga, navigator)
    manga.source == 0L && origins.isNotEmpty() -> DCtoonVendorDetail()
    else -> VendorDetail()
}

@Composable
private fun DCtoonVendorDetail(): VendorDetail = VendorDetail()

@Composable
private fun AtoonVendorDetail(context: Context, manga: Manga, navigator: Navigator): VendorDetail {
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
        onTagSearch = { navigator.push(AtoonMainScreen("tag", it)) },
        onAuthorClick = { navigator.push(AtoonMainScreen("artist", it)) },
        onCoverLongClick = if (comic != null) ({ showPreview = true }) else null,
    )
}
