package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.ListItem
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
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import tachiyomi.presentation.core.components.material.Scaffold

internal class AtoonDetailScreen(private val comicId: String) : Screen() {
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val repo = remember { AtoonRepository.get(context) }
        val scope = rememberCoroutineScope()
        var previewComic by remember { mutableStateOf<AtoonComic?>(null) }
        var opening by remember { mutableStateOf(false) }
        var detail by remember { mutableStateOf<AtoonWorkDetail?>(null) }
        var original by remember { mutableStateOf<AtoonComic?>(null) }
        var failure by remember { mutableStateOf<String?>(null) }
        var loading by remember { mutableStateOf(true) }
        var generation by remember { mutableStateOf(0) }
        LaunchedEffect(comicId, generation) {
            loading = true
            failure = null
            try {
                val comic = checkNotNull(repo.comic(comicId)) { "작품 정보를 찾을 수 없습니다." }
                original = comic
                detail = repo.workDetail(comic, refresh = generation > 0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e.message ?: "상세 조회 실패"
                AtoonDiagnostics.add("Detail failure: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                loading = false
            }
        }
        previewComic?.let { comic ->
            AtoonPreviewDialog(repo, comic, generation) { previewComic = null }
        }
        Scaffold(topBar = {
            AppBar(title = "작품 상세", navigateUp = { navigator.pop() }, actions = {
                TextButton(onClick = { generation++ }, enabled = !loading) { Text("새로고침") }
                TextButton(onClick = { navigator.push(AtoonLogScreen()) }) { Text("로그") }
            })
        }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val info = detail
                val comic = info?.comic ?: original
                if (comic != null) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            CachedDetailImage(
                                repo, comic, comic.coverUrl, "cover",
                                Modifier.width(112.dp).height(168.dp).clip(RoundedCornerShape(4.dp)).combinedClickable(
                                    onClick = {},
                                    onLongClick = { previewComic = comic },
                                ),
                                generation,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(comic.title, style = MaterialTheme.typography.titleLarge)
                                Text(comic.authors.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(listOf(comic.category, comic.language).filter { it.isNotBlank() }.joinToString(" · "))
                                Text(comic.date, style = MaterialTheme.typography.bodySmall)
                                if (!info?.series.isNullOrBlank()) Text("시리즈: ${info?.series}")
                                if (!info?.group.isNullOrBlank() && info?.group != "N/A") Text("그룹: ${info?.group}")
                            }
                        }
                    }
                    item {
                        Text("태그", style = MaterialTheme.typography.titleMedium)
                        if (comic.tags.isEmpty()) {
                            Text("없음", style = MaterialTheme.typography.bodyMedium)
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                comic.tags.forEach { tag ->
                                    androidx.compose.material3.Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                    ) {
                                        Text(tag, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                        if (!info?.characters.isNullOrEmpty()) Text("캐릭터: ${info?.characters?.joinToString(", ")}")
                    }
                    item {
                        OutlinedButton(onClick = {
                            navigator.push(WebViewScreen(url = comic.detailUrl, initialTitle = comic.title))
                        }) { Text("원본 상세 화면") }
                    }
                }
                if (loading) item { CircularProgressIndicator() }
                failure?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
                if (info != null && comic != null) {
                    item {
                        HorizontalDivider()
                        Text("1개 회차", style = MaterialTheme.typography.titleMedium)
                        ListItem(
                            headlineContent = { Text(if (opening) "여는 중" else "1화") },
                            supportingContent = { Text("${info.previews.size}페이지 (미리보기 기준)") },
                            modifier = Modifier.fillMaxWidth().clickable(enabled = !opening, onClick = {
                                opening = true
                                failure = null
                                scope.launch {
                                    try {
                                        val mangas = Injekt.get<MangaRepository>()
                                        val chapters = Injekt.get<ChapterRepository>()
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
                                                name = "1화",
                                                chapterNumber = 1.0,
                                                dateFetch = System.currentTimeMillis(),
                                            ))).single()
                                        context.startActivity(ReaderActivity.newIntent(context, manga.id, chapter.id))
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        failure = e.message ?: "리더 열기 실패"
                                        AtoonDiagnostics.add("Reader launch failure: ${e.message}")
                                    } finally {
                                        opening = false
                                    }
                                }
                            }),
                        )
                    }
                }
            }
        }
    }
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
    var detail by remember(comic.toonId, generation) { mutableStateOf<AtoonWorkDetail?>(null) }
    var samples by remember(comic.toonId, generation) { mutableStateOf(emptyList<AtoonImage>()) }
    var error by remember(comic.toonId, generation) { mutableStateOf<String?>(null) }
    var retry by remember { mutableStateOf(0) }
    LaunchedEffect(comic.toonId, generation, retry) {
        error = null
        detail = null
        try {
            val loaded = repo.workDetail(comic, refresh = retry > 0)
            samples = repo.previewSamples(loaded)
            detail = loaded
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
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().height(420.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item { Text(info.comic.title, style = MaterialTheme.typography.titleSmall) }
                        if (samples.isEmpty()) item { Text("미리보기 없음") }
                        items(samples, key = { it.index }) { page ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CachedDetailImage(
                                    repo, info.comic, page.url, "sample",
                                    Modifier.fillMaxWidth().height(240.dp), generation,
                                )
                                Text("${page.index + 1} 페이지")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}
