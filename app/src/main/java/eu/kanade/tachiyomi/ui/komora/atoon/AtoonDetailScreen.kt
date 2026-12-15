package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.ListItem
import androidx.compose.material3.Button
import androidx.compose.runtime.collectAsState
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.domain.manga.interactor.UpdateManga
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.interactor.SetMangaCategories
import tachiyomi.domain.library.service.LibraryPreferences
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.compose.AsyncImage
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import tachiyomi.presentation.core.components.material.Scaffold

private val chapterCreationLock = kotlinx.coroutines.sync.Mutex()

internal suspend fun ensureAtoonChapter(comic: AtoonComic): Pair<Manga, Chapter> = withContext(Dispatchers.IO) {
    chapterCreationLock.withLock {
    val mangas = Injekt.get<MangaRepository>()
    val chapters = Injekt.get<ChapterRepository>()
    val owner = AtoonLibraryRepository.owner(comic.toonId)
    if (owner != null) {
        val existing = AtoonLibraryRepository.chapters(owner).single { it.url == comic.toonId }
        return@withLock owner to normalizeAtoonChapter(chapters, existing, comic.chapterName)
    }
    val manga = mangas.getMangaByUrlAndSourceId(comic.toonId, AtoonSource.ID)
        ?: mangas.insertNetworkManga(listOf(Manga.create().copy(
            source = AtoonSource.ID,
            url = comic.toonId,
            ogTitle = comic.title,
            ogAuthor = comic.authors.joinToString(", "),
            ogGenre = comic.tags,
            ogThumbnailUrl = comic.coverUrl,
        ))).single()
    val chapter = chapters.getChapterByUrlAndMangaId(comic.toonId, manga.id)
        ?: chapters.addAll(listOf(Chapter.create().copy(
            mangaId = manga.id,
            url = comic.toonId,
            name = comic.chapterName,
            chapterNumber = 1.0,
            dateFetch = System.currentTimeMillis(),
        ))).single()
    manga to normalizeAtoonChapter(chapters, chapter, comic.chapterName)
    }
}

internal suspend fun normalizeAtoonChapter(repository: ChapterRepository, chapter: Chapter, name: String): Chapter {
    if (chapter.name == name) return chapter
    repository.update(ChapterUpdate(id = chapter.id, name = name))
    return chapter.copy(name = name)
}

@Composable
private fun CachedDetailImage(
    repo: AtoonRepository,
    comic: AtoonComic,
    url: String?,
    kind: String,
    modifier: Modifier,
    generation: Int,
) {
    val file by produceState<File?>(null, comic.toonId, url, generation) {
        value = null
        if (url != null) {
            try {
                value = repo.cachedImage(comic, url, kind, emptySet())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AtoonDiagnostics.add("Detail image failure: $kind; ${e.message}")
            }
        }
    }
    if (kind == "cover") {
        LaunchedEffect(comic.toonId, generation) {
            repo.prefetchPreviews(comic)
        }
    }
    AsyncImage(model = file, contentDescription = if (kind == "cover") "표지" else "미리보기", modifier = modifier, contentScale = ContentScale.Fit)
}


@Composable
internal fun AtoonPreviewDialog(
    repo: AtoonRepository,
    comic: AtoonComic,
    generation: Int = 0,
    onDismiss: () -> Unit,
) {
    val started = remember(comic.toonId) { SystemClock.elapsedRealtime() }
    val ready = remember(comic.toonId, generation) { repo.readyDetail(comic) }
    var detail by remember(comic.toonId, generation) { mutableStateOf(ready) }
    var samples by remember(comic.toonId, generation) { mutableStateOf(ready?.let { repo.previewSamples(it) }.orEmpty()) }
    var error by remember(comic.toonId, generation) { mutableStateOf<String?>(null) }
    var retry by remember { mutableStateOf(0) }
    var measured by remember(comic.toonId, retry) { mutableStateOf(false) }
    LaunchedEffect(comic.toonId, generation, retry) {
        error = null
        if (retry > 0) detail = null
        try {
            val loaded = repo.workDetail(comic, refresh = retry > 0)
            samples = repo.previewSamples(loaded)
            detail = loaded
            AtoonDiagnostics.add("Preview metadata ready: ${SystemClock.elapsedRealtime() - started} ms")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "미리보기 조회 실패"
            AtoonDiagnostics.add("Preview failure: ${e.message}")
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("미리보기") },
        text = {
            val info = detail
            val failure = error
            when {
                failure != null -> Column {
                    Text(failure, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { retry++ }) { Text("다시 시도") }
                }
                info == null -> CircularProgressIndicator()
                else -> {
                    Column(Modifier.fillMaxWidth().height(420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(info.comic.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        if (samples.isEmpty()) Text("미리보기 없음")
                        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                            val imageWidth = maxWidth
                            val availableHeight = maxHeight
                            val labelHeight = 26.dp
                            val imageHeight = (availableHeight - labelHeight).coerceAtLeast(1.dp)
                            val imageSpacing = with(LocalDensity.current) { 1.toDp() }
                            LazyRow(
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.spacedBy(imageSpacing),
                            ) {
                        items(samples, key = { it.index }) { page ->
                                val bitmap by produceState<Bitmap?>(repo.readyBitmap(info.comic, page.url), page.url, retry) {
                                    try {
                                        if (value == null) value = repo.decodePreview(info.comic, page.url)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        AtoonDiagnostics.add("Preview display failed: ${e.message}")
                                    }
                                }
                                val image = bitmap
                                val fittedWidth = image?.let { (imageHeight * (it.width.toFloat() / it.height.coerceAtLeast(1))).coerceAtMost(imageWidth) } ?: (imageWidth * 0.65f)
                                val fittedHeight = image?.let { (fittedWidth * (it.height.toFloat() / it.width.coerceAtLeast(1))).coerceAtMost(imageHeight) } ?: imageHeight
                                Column(Modifier.width(fittedWidth).height(availableHeight), horizontalAlignment = Alignment.CenterHorizontally) {
                                LaunchedEffect(image) {
                                    if (image != null && page.index == samples.firstOrNull()?.index && !measured) {
                                        measured = true
                                        AtoonPerformance.preview(SystemClock.elapsedRealtime() - started)
                                        AtoonDiagnostics.add("Preview first bitmap: ${SystemClock.elapsedRealtime() - started} ms")
                                    }
                                }
                                if (image != null) {
                                    Image(image.asImageBitmap(), contentDescription = "미리보기",
                                        modifier = Modifier.size(fittedWidth, fittedHeight), contentScale = ContentScale.Fit)
                                } else {
                                    CachedDetailImage(repo, info.comic, page.url, "sample",
                                        Modifier.size(fittedWidth, fittedHeight), generation)
                                }
                                Text("${page.index + 1} 페이지", modifier = Modifier.padding(top = 2.dp), maxLines = 1)
                            }
                        }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}
