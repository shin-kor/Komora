package eu.kanade.tachiyomi.ui.komora

import androidx.compose.foundation.clickable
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
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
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
                Text(if (loading) "작품 불러오는 중" else "수집한 작품 ${works.size}개")
                if (!loading && works.isEmpty()) Text("아직 수집한 작품이 없습니다. 추가 버튼으로 URL을 가져오세요.")
            }
            items(works, key = { it.id }) { entry ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { navigator.push(MangaScreen(entry.id)) }.padding(vertical = 12.dp)) {
                        Text(entry.manga.title, style = MaterialTheme.typography.titleMedium)
                        Text("전체 ${entry.totalChapters}회차 · 안 읽음 ${entry.unreadCount}회차")
                    }
                    TextButton(onClick = { navigator.push(ComicImportScreen(entry.manga.url, entry.manga.title)) }) { Text("+ 회차") }
                }
            }
        }
    }
}
