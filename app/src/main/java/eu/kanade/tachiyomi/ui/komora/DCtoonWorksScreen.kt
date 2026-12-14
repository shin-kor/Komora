package eu.kanade.tachiyomi.ui.komora

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.paging.PagingData
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.compose.collectAsLazyPagingItems
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.browse.BrowseSourceContent
import eu.kanade.presentation.browse.components.BrowseSourceToolbar
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import exh.metadata.metadata.RaisedSearchMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.net.URI

internal class DCtoonWorksScreen : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val prefs = remember { context.getSharedPreferences("komora_catalogue", 0) }
        val sourcePrefs = remember { Injekt.get<SourcePreferences>() }
        val libraryPrefs = remember { Injekt.get<LibraryPreferences>() }
        val snackbar = remember { SnackbarHostState() }
        var display by remember { mutableStateOf(sourcePrefs.sourceDisplayMode().get()) }
        var query by remember { mutableStateOf<String?>(null) }
        var sort by remember { mutableStateOf(prefs.getInt("sort", 0).coerceIn(0, 6)) }
        var descending by remember { mutableStateOf(prefs.getBoolean("descending", false)) }
        var selected by remember { mutableStateOf(emptySet<Long>()) }
        var delete by remember { mutableStateOf(false) }
        var sortDialog by remember { mutableStateOf(false) }
        var orderDialog by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var customIds by remember { mutableStateOf(prefs.getString("order", "").orEmpty().split(",").mapNotNull { it.toLongOrNull() }) }
        var works by remember { mutableStateOf(emptyList<LibraryManga>()) }
        var loading by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) {
            try {
                Injekt.get<MangaRepository>().getLibraryMangaAsFlow().collectLatest { library ->
                    works = withContext(Dispatchers.IO) {
                        library.distinctBy { it.id }.filter { entry ->
                            entry.manga.source == 0L && KomoraLibrary.catalogueOrigins(entry.manga.url).any { url ->
                                runCatching { DCtoonComicExtractor.supports(URI(url).host.orEmpty().lowercase()) }.getOrDefault(false)
                            }
                        }.sortedBy { it.manga.title.lowercase() }
                    }
                    loading = false
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                loading = false
                error = e.message ?: "작품 목록 조회 실패"
            }
        }
        val ordered = remember(works, query, sort, descending, customIds) {
            val filtered = works.filter { it.manga.title.contains(query.orEmpty(), ignoreCase = true) }
            when (sort) {
                1 -> filtered.sortedBy { it.manga.dateAdded }
                2 -> filtered.sortedBy { it.lastRead }
                3 -> filtered.sortedBy { it.chapterFetchedAt }
                4 -> filtered.sortedBy { it.totalChapters }
                5 -> filtered.sortedBy { it.unreadCount }
                6 -> filtered.sortedBy { customIds.indexOf(it.id).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }
                else -> filtered.sortedBy { it.manga.title.lowercase() }
            }.let { if (descending && sort != 6) it.reversed() else it }
        }
        val paging = remember(ordered) {
            val complete = LoadStates(
                refresh = LoadState.NotLoading(false),
                prepend = LoadState.NotLoading(true),
                append = LoadState.NotLoading(true),
            )
            flowOf(PagingData.from(
                data = ordered.map { MutableStateFlow<Pair<Manga, RaisedSearchMetadata?>>(it.manga to null) as StateFlow<Pair<Manga, RaisedSearchMetadata?>> },
                sourceLoadStates = complete,
            ))
        }.collectAsLazyPagingItems()
        val columns = if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) libraryPrefs.landscapeColumns().get() else libraryPrefs.portraitColumns().get()
        fun navigateUp() {
            when {
                selected.isNotEmpty() -> selected = emptySet()
                query != null -> query = null
                else -> navigator.pop()
            }
        }
        BackHandler(selected.isNotEmpty() || query != null) { navigateUp() }
        fun toggle(manga: Manga) { selected = if (manga.id in selected) selected - manga.id else selected + manga.id }
        if (delete) {
            KomoraDeleteDialog(works.filter { it.id in selected }.map { it.manga }, { delete = false }) { files ->
                delete = false
                busy = true
                scope.launch {
                    try {
                        KomoraDelete.works(context, works.filter { it.id in selected }.map { it.manga }, files)
                        selected = emptySet()
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "삭제 실패" } finally { busy = false }
                }
            }
        }
        error?.let { KomoraErrorDialog(it) { error = null } }
        if (sortDialog) {
            AlertDialog(
                onDismissRequest = { sortDialog = false },
                title = { Text("정렬") },
                text = {
                    Column {
                        listOf("제목", "추가일", "최근 읽음", "최근 회차", "회차 수", "안 읽음", "사용자 지정").forEachIndexed { index, label ->
                            TextButton(onClick = {
                                sort = index
                                prefs.edit().putInt("sort", index).apply()
                                sortDialog = false
                                if (index == 6) orderDialog = true
                            }) { Text(if (sort == index) "✓ $label" else label) }
                        }
                        TextButton(onClick = { descending = !descending; prefs.edit().putBoolean("descending", descending).apply() }) { Text(if (descending) "내림차순" else "오름차순") }
                    }
                },
                confirmButton = { TextButton(onClick = { sortDialog = false }) { Text("확인") } },
            )
        }
        if (orderDialog) {
            val all = works.sortedBy { customIds.indexOf(it.id).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }
            AlertDialog(
                onDismissRequest = { orderDialog = false },
                title = { Text("작품 순서") },
                text = {
                    androidx.compose.foundation.lazy.LazyColumn {
                        items(all.size) { index ->
                            val entry = all[index]
                            androidx.compose.foundation.layout.Row {
                                Text(entry.manga.title, Modifier.weight(1f))
                                fun move(delta: Int) {
                                    val ids = all.map { it.id }.toMutableList()
                                    if (index + delta in ids.indices) {
                                        ids.add(index + delta, ids.removeAt(index))
                                        customIds = ids
                                        prefs.edit().putString("order", ids.joinToString(",")).apply()
                                    }
                                }
                                TextButton(onClick = { move(-1) }) { Text("↑") }
                                TextButton(onClick = { move(1) }) { Text("↓") }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { orderDialog = false }) { Text("완료") } },
            )
        }
        Scaffold(
            topBar = {
                if (selected.isNotEmpty()) {
                    AppBar(title = DCtoonSource.NAME, actionModeCounter = selected.size, onCancelActionMode = { selected = emptySet() }, actionModeActions = {
                        IconButton(onClick = { selected = ordered.map { it.id }.toSet() }) { Icon(Icons.Outlined.SelectAll, "전체 선택") }
                        IconButton(enabled = !busy, onClick = { delete = true }) { Icon(Icons.Outlined.Delete, "작품 삭제") }
                    })
                } else {
                    BrowseSourceToolbar(
                        searchQuery = query, onSearchQueryChange = { query = it }, source = DCtoonSource,
                        displayMode = display, onDisplayModeChange = { display = it; sourcePrefs.sourceDisplayMode().set(it) },
                        navigateUp = ::navigateUp, onWebViewClick = {}, onHelpClick = {}, onToggleIncognito = {},
                        onSettingsClick = null, onSearch = { query = it }, toggleSelectionMode = { selected = ordered.firstOrNull()?.let { setOf(it.id) }.orEmpty() }, isRunning = busy,
                        onKomoraAdd = { navigator.push(ComicImportScreen()) }, onKomoraSort = { sortDialog = true },
                        onKomoraDownloads = { navigator.push(KomoraDownloadScreen()) },
                    )
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            if (loading) LoadingScreen(Modifier.padding(padding)) else BrowseSourceContent(
                source = DCtoonSource, mangaList = paging, columns = if (columns == 0) GridCells.Adaptive(128.dp) else GridCells.Fixed(columns),
                ehentaiBrowseDisplayMode = false, displayMode = display, snackbarHostState = snackbar, contentPadding = padding,
                onWebViewClick = null, onHelpClick = null, onLocalSourceHelpClick = null,
                onMangaClick = { if (selected.isEmpty()) navigator.push(MangaScreen(it.id)) else toggle(it) },
                onMangaLongClick = { toggle(it) }, selection = works.filter { it.id in selected }.map { it.manga },
            )
        }
    }
}
