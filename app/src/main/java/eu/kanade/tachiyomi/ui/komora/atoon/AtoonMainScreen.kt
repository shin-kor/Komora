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

internal class AtoonMainScreen(private val searchKind: String? = null, private val searchValue: String? = null) : Screen() {
    // Voyager serializes Screen instances when the Activity stops. Keep Compose
    // state out of that serialized object graph, and recreate it after restore.
    @Transient
    private var runtimeState: RuntimeState? = null

    private class RuntimeState {
        var rows by mutableStateOf(emptyList<AtoonComic>())
        var cursor by mutableStateOf<String?>(null)
        var coverGeneration by mutableStateOf(0)
        var loadedBase: String? = null
    }
    private var savedIndex = 0
    private var savedOffset = 0

    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    @Composable
    override fun Content() = LatestContent()

    @Composable
    fun LatestContent(topTabs: (@Composable () -> Unit)? = null) {
        val runtime = remember { runtimeState ?: RuntimeState().also { runtimeState = it } }
        val context = LocalContext.current
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val navigator = LocalNavigator.currentOrThrow
        val repo = remember { AtoonRepository.get(context) }
        val scope = rememberCoroutineScope()
        val mangas = remember { Injekt.get<MangaRepository>() }
        val favorites by remember { mangas.getFavoritesBySourceId(AtoonSource.ID) }.collectAsState(initial = emptyList())
        val favoriteIds = remember(favorites) { favorites.map { it.url }.toSet() }
        val preferences by AtoonUserData.preferences.collectAsState()
        var editPreference by remember { mutableStateOf<Pair<String, String>?>(null) }
        var removeComic by remember { mutableStateOf<AtoonComic?>(null) }
        var chooseCategory by remember { mutableStateOf<Pair<AtoonComic, List<tachiyomi.domain.category.model.Category>>?>(null) }
        var favoriteBusy by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { AtoonUserData.load(context) }
        val state = rememberLazyListState(if (runtime.rows.isEmpty()) 0 else savedIndex, if (runtime.rows.isEmpty()) 0 else savedOffset)
        var previewComic by remember { mutableStateOf<AtoonComic?>(null) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var opening by remember { mutableStateOf(false) }
        fun openComic(comic: AtoonComic) {
            if (opening) return
            opening = true
            savedIndex = state.firstVisibleItemIndex
            savedOffset = state.firstVisibleItemScrollOffset
            scope.launch {
                try {
                    val (manga, _) = ensureAtoonChapter(comic)
                    navigator.push(MangaScreen(manga.id, fromSource = true))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: "작품 열기 실패"
                } finally {
                    opening = false
                }
            }
        }
        fun changeFavorite(comic: AtoonComic, add: Boolean, category: Long? = null) {
            if (favoriteBusy) return
            favoriteBusy = true
            scope.launch {
                try {
                    if (add) {
                        val categories = Injekt.get<GetCategories>().await()
                        val defaultId = Injekt.get<LibraryPreferences>().defaultCategory().get().toLong()
                        val default = categories.firstOrNull { it.id == defaultId }
                        if (category == null && default == null && defaultId != 0L && categories.isNotEmpty()) {
                            chooseCategory = comic to categories
                            return@launch
                        }
                        val (manga, _) = ensureAtoonChapter(comic)
                        val selected = category ?: default?.id
                        mangas.setMangaCategories(manga.id, listOfNotNull(selected?.takeIf { it != 0L }))
                        check(Injekt.get<UpdateManga>().awaitUpdateFavorite(manga.id, true))
                    } else {
                        val manga = mangas.getMangaByUrlAndSourceId(comic.toonId, AtoonSource.ID) ?: return@launch
                        check(Injekt.get<UpdateManga>().awaitUpdateFavorite(manga.id, false))
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "서재 변경 실패" }
                finally { favoriteBusy = false }
            }
        }
        fun fetch(reset: Boolean) {
            if (busy || (!reset && runtime.cursor == null)) return
            AtoonDiagnostics.add("UI refresh=$reset; current rows=${runtime.rows.size}; cursor=${runtime.cursor}")
            if (reset) runtime.coverGeneration++
            busy = true
            scope.launch {
                try {
                    val page = repo.main(AtoonQuery(text = searchValue.orEmpty(), kind = searchKind), if (reset) null else runtime.cursor)
                    runtime.rows = ((if (reset) emptyList() else runtime.rows) + page.comics).distinctBy { it.toonId }
                    AtoonDiagnostics.add("UI displayed rows: ${runtime.rows.size}; received: ${page.comics.size}")
                    runtime.cursor = page.next.takeUnless { !reset && it == runtime.cursor }
                    runtime.loadedBase = AtoonSettings.baseUrl(context)
                    if (reset) state.scrollToItem(0)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    AtoonDiagnostics.add("Failure: ${e.javaClass.name}: ${e.message}; cause: ${e.cause}")
                    runtime.cursor = null; error = e.message ?: "목록 조회 실패"
                }
                finally { busy = false }
            }
        }

        LaunchedEffect(Unit) {
            if (runtime.rows.isEmpty() || runtime.loadedBase != AtoonSettings.baseUrl(context)) fetch(true)
        }
        val latestRows by rememberUpdatedState(runtime.rows)
        val selectedPreview by rememberUpdatedState(previewComic)
        val latestBusy by rememberUpdatedState(busy)
        LaunchedEffect(runtime.coverGeneration, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val completed = mutableSetOf<String>()
                val attempts = mutableMapOf<String, Long>()
                while (currentCoroutineContext().isActive) {
                    if (AtoonPerformance.underPressure()) { delay(1000); continue }
                    val rows = latestRows
                    if (AtoonPerformance.enabled.value) AtoonPerformance.queue((rows.size - completed.size).coerceAtLeast(0))
                    val first = state.firstVisibleItemIndex
                    val last = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: first
                    val selected = selectedPreview?.let { c -> rows.indexOfFirst { it.toonId == c.toonId } } ?: -1
                    val anchor = if (selected >= 0) selected else first
                    val near = (listOf(anchor + 1, anchor, anchor - 1) + (first..last).toList() + listOf(last + 1))
                        .distinct().mapNotNull { rows.getOrNull(it) }
                    val candidates = near.filter { it.toonId != selectedPreview?.toonId }
                    var didWork = false
                    // Round-robin: prepare the first image of every nearby work before later pages.
                    for (pageIndex in 0 until 5) {
                        for (comic in candidates) {
                            if (AtoonPerformance.underPressure()) break
                            if (state.firstVisibleItemIndex != first || latestRows !== rows || selectedPreview?.toonId != (if (selected >= 0) rows.getOrNull(selected)?.toonId else null)) break
                            if (latestBusy && pageIndex > 0) break
                            try {
                                val detail = repo.workDetail(comic)
                                val sample = repo.previewSamples(detail).getOrNull(pageIndex) ?: continue
                                if (repo.readyBitmap(detail.comic, sample.url) == null) {
                                    repo.decodePreview(detail.comic, sample.url)
                                    didWork = true
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { AtoonDiagnostics.add("Nearby preview failed: ${e.message}") }
                        }
                    }
                    if (selectedPreview == null && !latestBusy && !AtoonPerformance.underPressure()) {
                        val now = android.os.SystemClock.elapsedRealtime()
                        val next = (near + rows).firstOrNull { it.toonId !in completed && now - (attempts[it.toonId] ?: -60_000L) >= 30_000L }
                        if (next != null) {
                            attempts[next.toonId] = now
                            try {
                                next.coverUrl?.let { repo.cachedImage(next, it, "cover", emptySet()) }
                                if (repo.prefetchPreviews(next)) completed.add(next.toonId)
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { AtoonDiagnostics.add("Background preview failed: ${e.message}") }
                            didWork = true
                        }
                    }
                    delay(if (didWork) 300L else 1000L)
                }
            }
        }
        androidx.compose.runtime.DisposableEffect(state) {
            onDispose {
                savedIndex = state.firstVisibleItemIndex
                savedOffset = state.firstVisibleItemScrollOffset
            }
        }
        LaunchedEffect(state) {
            snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }.collect { (index, offset) ->
                savedIndex = index
                savedOffset = offset
            }
        }
        LaunchedEffect(state, runtime.cursor, busy) {
            if (runtime.cursor != null && !busy) snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.collect { last ->
                if (last >= 0 && last >= runtime.rows.size - 3) fetch(false)
            }
        }

        error?.let { message ->
            AlertDialog(onDismissRequest = { error = null }, title = { Text("Atoon") }, text = { Text(message) },
                confirmButton = { TextButton(onClick = { error = null }) { Text("확인") } })
        }

        previewComic?.let { comic ->
            AtoonPreviewDialog(repo, comic, runtime.coverGeneration) { previewComic = null }
        }
        editPreference?.let { (kind, display) -> AtoonPreferenceDialog(kind, display) { editPreference = null } }
        removeComic?.let { comic -> AlertDialog(onDismissRequest = { removeComic = null }, title = { Text("서재에서 제거") }, text = { Text(comic.title) }, confirmButton = { TextButton(onClick = { removeComic = null; changeFavorite(comic, false) }) { Text("제거") } }, dismissButton = { TextButton(onClick = { removeComic = null }) { Text("취소") } }) }
        chooseCategory?.let { (comic, categories) -> AlertDialog(onDismissRequest = { chooseCategory = null }, title = { Text("카테고리 선택") }, text = { Column { TextButton(onClick = { chooseCategory = null; changeFavorite(comic, true, 0L) }) { Text("기본") }; categories.filter { it.id != 0L }.forEach { category -> TextButton(onClick = { chooseCategory = null; changeFavorite(comic, true, category.id) }) { Text(category.name) } } } }, confirmButton = { TextButton(onClick = { chooseCategory = null }) { Text("취소") } }) }
        Scaffold(topBar = {
            Column {
            AppBar(title = when (searchKind) { "artist" -> "작가: $searchValue"; "tag" -> "태그: $searchValue"; else -> "최신목록" }, navigateUp = { navigator.pop() }, actions = {
                IconButton(enabled = !busy, onClick = { fetch(true) }) { Icon(Icons.Outlined.Refresh, "새로고침") }
                TextButton(onClick = {
                    val url = AtoonSearch.url(AtoonSettings.baseUrl(context), searchKind, searchValue).toString()
                    AtoonDiagnostics.add("WebView open: $url")
                    navigator.push(WebViewScreen(url = url, initialTitle = "Atoon"))
                }) { Text("WebView") }
                TextButton(onClick = { navigator.push(AtoonLogScreen()) }) { Text("로그") }
                IconButton(onClick = { navigator.push(AtoonSettingsScreen()) }) { Icon(Icons.Outlined.Settings, "설정") }
            })
            topTabs?.invoke()
            }
        }) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val coverWidth = (maxWidth * 0.36f).coerceIn(110.dp, 160.dp)
                Column(Modifier.fillMaxSize()) {
                    LazyColumn(state = state, modifier = Modifier.weight(1f)) {
                        items(runtime.rows, key = { it.toonId }) { comic ->
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                val cover by produceState<File?>(null, comic.toonId, comic.coverUrl, runtime.coverGeneration) {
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
                                            onClick = { openComic(comic) },
                                            onLongClick = { previewComic = comic },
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
                                Column(Modifier.weight(1f).combinedClickable(onClick = { openComic(comic) })) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(comic.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        IconButton(enabled = !favoriteBusy, onClick = { if (comic.toonId in favoriteIds) removeComic = comic else changeFavorite(comic, true) }) {
                                            val added = comic.toonId in favoriteIds
                                            Icon(if (added) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, contentDescription = if (added) "서재에서 제거" else "서재에 추가", tint = if (added) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    comic.authors.forEach { author ->
                                        Text(author, modifier = Modifier.combinedClickable(onClick = { navigator.push(AtoonMainScreen("artist", author)) }, onLongClick = { editPreference = "artist" to author }), style = MaterialTheme.typography.bodyMedium, color = preferences.firstOrNull { it.kind == "artist" && it.name == AtoonUserData.key(author) }?.let { Color(it.color) } ?: MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(listOf(comic.language, comic.category, comic.date).joinToString(" · "), modifier = Modifier.padding(top = 6.dp, bottom = 6.dp), style = MaterialTheme.typography.bodySmall)
                                    AtoonTagChips(comic.tags, preferences, onLongClick = { editPreference = "tag" to it }) { tag -> navigator.push(AtoonMainScreen("tag", tag)) }
                                }
                            }
                            HorizontalDivider(modifier = Modifier.padding(start = coverWidth + 28.dp))
                        }
                        if (!busy && runtime.rows.isEmpty()) item { Text("표시할 작품이 없습니다.", modifier = Modifier.padding(16.dp)) }
                        if (busy) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                    }
                }
            }
        }
    }
}
