package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.components.material.Scaffold

internal class AtoonMainScreen : Screen() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val repo = remember { AtoonRepository.get(context) }
        val scope = rememberCoroutineScope()
        val state = rememberLazyListState()
        var rows by remember { mutableStateOf(emptyList<AtoonComic>()) }
        var cursor by remember { mutableStateOf<String?>(null) }
        var query by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var preview by remember { mutableStateOf<AtoonComic?>(null) }
        var samples by remember { mutableStateOf(emptyList<AtoonImage>()) }
        var zoom by remember { mutableStateOf<AtoonImage?>(null) }
        var opening by remember { mutableStateOf(false) }
        fun openComic(comic: AtoonComic) {
            if (opening) return
            opening = true
            scope.launch {
                try {
                    val repository = Injekt.get<MangaRepository>()
                    val manga = repository.getMangaByUrlAndSourceId(comic.toonId, AtoonSource.ID)
                        ?: repository.insertNetworkManga(listOf(Manga.create().copy(
                            source = AtoonSource.ID,
                            url = comic.toonId,
                            ogTitle = comic.title,
                            ogAuthor = comic.authors.joinToString(", "),
                            ogGenre = comic.tags,
                            ogThumbnailUrl = comic.coverUrl,
                        ))).single()
                    navigator.push(MangaScreen(manga.id))
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "작품 열기 실패" }
                finally { opening = false }
            }
        }
        val connected = AtoonRepository.provider != null

        fun fetch(reset: Boolean) {
            if (!connected || busy || (!reset && cursor == null)) return
            busy = true
            scope.launch {
                try {
                    val page = repo.main(AtoonQuery(query), if (reset) null else cursor)
                    rows = ((if (reset) emptyList() else rows) + page.comics).distinctBy { it.toonId }
                    cursor = page.next
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "목록 조회 실패" }
                finally { busy = false }
            }
        }

        LaunchedEffect(Unit) { fetch(true) }
        LaunchedEffect(state, cursor, busy) {
            if (cursor != null && !busy) snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.collect { last ->
                if (last >= rows.size - 3) fetch(false)
            }
        }

        preview?.let { comic ->
            LaunchedEffect(comic.toonId) {
                samples = emptyList()
                try { samples = repo.samples(comic) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "샘플 조회 실패" }
            }
            AlertDialog(onDismissRequest = { preview = null; zoom = null }, title = { Text(comic.title) },
                text = {
                    val image = zoom
                    if (image != null) {
                        AsyncImage(model = image.url, contentDescription = "샘플 확대", modifier = Modifier.fillMaxWidth().height(360.dp), contentScale = ContentScale.Fit)
                    } else Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        samples.forEach { sample ->
                            AsyncImage(model = sample.url, contentDescription = "샘플", modifier = Modifier.weight(1f).height(140.dp).combinedClickable(onClick = { zoom = sample }), contentScale = ContentScale.Fit)
                        }
                        if (samples.isEmpty()) Text("샘플 이미지 준비 중")
                    }
                },
                confirmButton = { TextButton(onClick = { if (zoom != null) zoom = null else preview = null }) { Text(if (zoom == null) "닫기" else "샘플 목록") } })
        }
        error?.let { message ->
            AlertDialog(onDismissRequest = { error = null }, title = { Text("Atoon") }, text = { Text(message) },
                confirmButton = { TextButton(onClick = { error = null }) { Text("확인") } })
        }

        Scaffold(topBar = {
            AppBar(title = "Atoon", navigateUp = { navigator.pop() }, actions = {
                IconButton(enabled = connected && !busy, onClick = { fetch(true) }) { Icon(Icons.Outlined.Refresh, "새로고침") }
                IconButton(onClick = { navigator.push(AtoonSettingsScreen()) }) { Icon(Icons.Outlined.Settings, "설정") }
            })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (!connected) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Atoon 사이트 연동 준비 중", style = MaterialTheme.typography.titleMedium)
                            Text("사이트 연동은 아직 활성화되지 않았습니다.", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { navigator.push(AtoonSettingsScreen()) }) { Text("Atoon 설정") }
                        }
                    }
                } else {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.weight(1f), label = { Text("검색") })
                        TextButton(onClick = { fetch(true) }) { Text("조회") }
                    }
                    LazyColumn(state = state, modifier = Modifier.weight(1f)) {
                        items(rows, key = { it.toonId }) { comic ->
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                AsyncImage(model = comic.coverUrl, contentDescription = "표지", modifier = Modifier.width(112.dp).height(168.dp)
                                    .combinedClickable(onClick = { openComic(comic) }, onLongClick = { zoom = null; preview = comic }), contentScale = ContentScale.Fit)
                                Column(Modifier.weight(1f).combinedClickable(onClick = { openComic(comic) })) {
                                    Text(comic.title, style = MaterialTheme.typography.titleMedium)
                                    Text(comic.authors.joinToString(", "))
                                    Text(listOf(comic.language, comic.category, comic.date).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                    Text(comic.tags.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            HorizontalDivider()
                        }
                        if (busy) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                    }
                }
            }
        }
    }
}
