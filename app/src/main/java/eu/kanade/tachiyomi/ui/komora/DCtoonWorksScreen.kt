package eu.kanade.tachiyomi.ui.komora

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.width
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.manga.components.MangaCover
import tachiyomi.domain.manga.model.asMangaCover
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.net.URI

internal class DCtoonWorksScreen : Screen() {
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val prefs = remember { context.getSharedPreferences("komora_catalogue", 0) }
        var query by remember { mutableStateOf("") }
        var sort by remember { mutableStateOf(prefs.getInt("sort", 0)) }
        var descending by remember { mutableStateOf(prefs.getBoolean("descending", false)) }
        var selected by remember { mutableStateOf(emptySet<Long>()) }
        var delete by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var customIds by remember { mutableStateOf(prefs.getString("order", "").orEmpty().split(",").mapNotNull { it.toLongOrNull() }) }
        var editing by remember { mutableStateOf(false) }
        var works by remember { mutableStateOf(emptyList<LibraryManga>()) }
        var loading by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf<String?>(null) }
        var refresh by remember { mutableStateOf(0) }
        LaunchedEffect(refresh) {
            try {
                Injekt.get<MangaRepository>().getLibraryMangaAsFlow().collectLatest { library ->
                    works = withContext(Dispatchers.IO) {
                        library.distinctBy { it.id }.filter { entry ->
                            entry.manga.source == 0L && KomoraLibrary.origins(entry.manga.url).any { url ->
                                runCatching { DCtoonComicExtractor.supports(URI(url).host.orEmpty().lowercase()) }.getOrDefault(false)
                            }
                        }.sortedBy { it.manga.title.lowercase() }
                    }
                    loading = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loading = false
                error = e.message ?: "작품 목록 조회 실패"
            }
        }
        val filtered = works.filter { it.manga.title.contains(query, ignoreCase = true) }
        val ordered = when (sort) {
            1 -> filtered.sortedBy { it.manga.dateAdded }
            2 -> filtered.sortedBy { it.lastRead }
            3 -> filtered.sortedBy { it.chapterFetchedAt }
            4 -> filtered.sortedBy { it.totalChapters }
            5 -> filtered.sortedBy { it.unreadCount }
            6 -> filtered.sortedBy { customIds.indexOf(it.id).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }
            else -> filtered.sortedBy { it.manga.title.lowercase() }
        }.let { if (descending && sort != 6) it.reversed() else it }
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
        error?.let { message ->
            AlertDialog(
                onDismissRequest = { error = null },
                title = { Text("작품 목록 오류") },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = { error = null; loading = true; refresh++ }) { Text("다시 시도") } },
                dismissButton = { TextButton(onClick = { error = null }) { Text("닫기") } },
            )
        }
        LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { navigator.pop() }) { Text("뒤로") }
                    Text("DCtoon", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { navigator.push(ComicImportScreen()) }) { Text("+ 추가") }
                }
                Row {
                    TextButton(onClick = { navigator.push(KomoraDownloadScreen()) }) { Text("다운로드 관리") }
                    TextButton(onClick = { loading = true; refresh++ }) { Text("새로고침") }
                }
                OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("작품 검색") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val names = listOf("제목", "추가일", "최근 읽음", "최근 회차", "회차 수", "안 읽음", "사용자 지정")
                    TextButton(onClick = {
                        sort = (sort + 1) % names.size
                        prefs.edit().putInt("sort", sort).apply()
                    }) { Text("정렬: ${names[sort.coerceIn(0, 6)]}") }
                    TextButton(onClick = {
                        descending = !descending
                        prefs.edit().putBoolean("descending", descending).apply()
                    }) { Text(if (descending) "내림차순" else "오름차순") }
                    TextButton(onClick = {
                        if (!editing) { customIds = ordered.map { it.id }; sort = 6; query = "" }
                        editing = !editing
                        prefs.edit().putInt("sort", sort).putString("order", customIds.joinToString(",")).apply()
                    }) { Text(if (editing) "완료" else "순서 편집") }
                }
                if (selected.isNotEmpty()) {
                    Row {
                        TextButton(onClick = { selected = works.map { it.id }.toSet() }) { Text("전체 선택") }
                        TextButton(onClick = { selected = emptySet() }) { Text("해제") }
                        TextButton(enabled = !busy, onClick = { delete = true }) { Text("삭제 ${selected.size}") }
                    }
                }
                Text(if (loading) "작품 불러오는 중" else "수집한 작품 ${works.size}개")
                if (!loading && works.isEmpty()) Text("아직 수집한 작품이 없습니다. 추가 버튼으로 URL을 가져오세요.")
            }
            items(ordered, key = { it.id }) { entry ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (selected.isNotEmpty()) Checkbox(checked = entry.id in selected, onCheckedChange = { selected = if (it) selected + entry.id else selected - entry.id })
                    MangaCover.Book(entry.manga.asMangaCover(), modifier = Modifier.width(56.dp), contentDescription = entry.manga.title)
                    Column(Modifier.weight(1f).combinedClickable(
                        onClick = { if (selected.isEmpty()) navigator.push(MangaScreen(entry.id)) else selected = if (entry.id in selected) selected - entry.id else selected + entry.id },
                        onLongClick = { selected = selected + entry.id },
                    ).padding(12.dp)) {
                        Text(entry.manga.title, style = MaterialTheme.typography.titleMedium)
                        Text("전체 ${entry.totalChapters}회차 · 안 읽음 ${entry.unreadCount}회차")
                    }
                    if (editing) {
                        fun move(delta: Int) {
                            val ids = ordered.map { it.id }.toMutableList()
                            val from = ids.indexOf(entry.id)
                            val to = from + delta
                            if (to in ids.indices) {
                                ids.add(to, ids.removeAt(from))
                                customIds = ids
                                prefs.edit().putString("order", ids.joinToString(",")).apply()
                            }
                        }
                        TextButton(onClick = { move(-1) }) { Text("↑") }
                        TextButton(onClick = { move(1) }) { Text("↓") }
                    } else TextButton(onClick = { navigator.push(ComicImportScreen(entry.manga.url, entry.manga.title)) }) { Text("+ 회차") }
                }
            }
        }
    }
}
