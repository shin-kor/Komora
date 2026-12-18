package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.library.service.LibraryPreferences
import eu.kanade.domain.manga.interactor.UpdateManga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.compose.AsyncImage
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import java.io.File
import tachiyomi.presentation.core.components.material.Scaffold

@Composable
internal fun AtoonComicItem(
    repo: AtoonRepository,
    comic: AtoonComic,
    coverWidth: androidx.compose.ui.unit.Dp,
    preferences: List<AtoonPreference>,
    onOpen: () -> Unit,
    onPreview: () -> Unit,
    onArtist: (String) -> Unit,
    onTag: (String) -> Unit,
    onPreference: (String, String) -> Unit,
    title: String = comic.title,
    generation: Int = 0,
    trailing: @Composable () -> Unit = {},
    footer: @Composable () -> Unit = {},
    onDetail: (() -> Unit)? = null,
    fullTitle: Boolean = false,
) {
    // KMK -->
    val context = LocalContext.current
    val translations by AtoonTitleTranslations.titles.collectAsState()
    LaunchedEffect(Unit) { AtoonTitleTranslations.load(context) }
    val shownTitle = if (title == comic.title || title == comic.chapterName) {
        translations.displayTitle(comic.toonId, comic.title).takeIf { it != comic.title } ?: title
    } else {
        title
    }
    // KMK <--
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        val cover by produceState<File?>(null, comic.toonId, comic.coverUrl, generation) {
            value = null
            val url = comic.coverUrl
            if (url != null) {
                try {
                    value = repo.cachedImage(comic, url, "cover", emptySet())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AtoonDiagnostics.add("Cover failure: ${comic.toonId}; ${e.javaClass.simpleName}: ${e.message}; cause: ${e.cause}")
                }
            } else {
                AtoonDiagnostics.add("Cover URL missing: ${comic.toonId}")
            }
        }
        AsyncImage(
            model = cover,
            contentDescription = "표지",
            modifier = Modifier.width(coverWidth).height(coverWidth * 1.5f).clip(RoundedCornerShape(4.dp))
                .combinedClickable(
                    onClick = { onOpen() },
                    onLongClick = { onPreview() },
                ),
            contentScale = ContentScale.Fit,
            onSuccess = { AtoonDiagnostics.add("Cover displayed: ${comic.toonId}") },
            onError = { state ->
                if (cover != null) {
                    val failure = state.result.throwable
                    AtoonDiagnostics.add("Cover decode failed: ${comic.toonId}; ${failure.javaClass.simpleName}: ${failure.message}")
                }
            },
        )
        Column(Modifier.weight(1f).heightIn(min = coverWidth * 1.5f).combinedClickable(onClick = { onOpen() }, onLongClick = onDetail)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // KMK -->
                Text(shownTitle, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = if (fullTitle) Int.MAX_VALUE else 2, overflow = if (fullTitle) TextOverflow.Clip else TextOverflow.Ellipsis)
                // KMK <--
                trailing()

            }
            comic.authors.forEach { author ->
                Text(author, modifier = Modifier.combinedClickable(onClick = { onArtist(author) }, onLongClick = { onPreference("artist", author) }), style = MaterialTheme.typography.bodyMedium, color = preferences.firstOrNull { it.kind == "artist" && it.name == AtoonUserData.key(author) }?.let { Color(it.color) } ?: MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(listOf(comic.language, comic.category, comic.date).joinToString(" · "), modifier = Modifier.padding(top = 6.dp, bottom = 6.dp), style = MaterialTheme.typography.bodySmall)
            AtoonTagChips(comic.tags, preferences, onLongClick = { onPreference("tag", it) }) { tag -> onTag(tag) }
            val countUpdates by repo.pageCountUpdates().collectAsState()
            val pageCount = countUpdates[comic.toonId] ?: remember(comic.toonId, countUpdates) { repo.knownPageCount(comic.toonId) }
            if (pageCount != null) Text("총 ${pageCount}페이지",
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            footer()
        }
    }

}
