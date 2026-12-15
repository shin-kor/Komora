package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import cafe.adriel.voyager.navigator.Navigator
import tachiyomi.domain.manga.model.Manga

import eu.kanade.tachiyomi.ui.komora.VendorDetail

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
        tagContent = { tags, expanded, click -> AtoonDetailTags(tags, expanded, click) },
        ratingContent = { work, detailed -> AtoonRatingControl(work, detailed) },
        onTagSearch = { navigator.push(AtoonMainScreen("tag", it)) },
        onAuthorClick = { navigator.push(AtoonMainScreen("artist", it)) },
        onCoverLongClick = if (comic != null) ({ showPreview = true }) else null,
    )
}
