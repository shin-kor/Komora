package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// Only existing, registered local works are eligible. Never fetch remote pages here.
internal class AtoonLocalReaderScreen(private val requestedTitle: String) : Screen() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        var works by remember { mutableStateOf(emptyList<Manga>()) }
        var loading by remember { mutableStateOf(true) }
        var opening by remember { mutableStateOf(false) }
        var failure by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) {
            try {
                works = withContext(Dispatchers.IO) {
                    val storage = Injekt.get<StorageManager>().getLocalSourceDirectory()
                    val repository = Injekt.get<MangaRepository>()
                    storage?.listFiles().orEmpty().filter { it.isDirectory && !it.name.orEmpty().startsWith(".") }
                        .mapNotNull { file ->
                            file.name?.let { repository.getMangaByUrlAndSourceId(it, LocalSource.ID) }
                        }.sortedWith(compareByDescending<Manga> { it.title.equals(requestedTitle, ignoreCase = true) }.thenBy { it.title })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e.message ?: "로컬 작품 조회 실패"
            } finally {
                loading = false
            }
        }
        Scaffold(topBar = {
            AppBar(title = "보유 파일 선택", navigateUp = { navigator.pop() })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(requestedTitle)
                Text("읽을 권한이 있는 로컬 작품을 선택하세요. 원격 이미지는 수집하지 않습니다.")
                if (loading || opening) CircularProgressIndicator()
                failure?.let { Text(it) }
                if (!loading && works.isEmpty()) Text("등록된 로컬 작품이 없습니다. 먼저 로컬 소스에 작품을 등록하세요.")
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(works, key = { it.id }) { manga ->
                        OutlinedButton(enabled = !opening, modifier = Modifier.fillMaxWidth(), onClick = {
                            opening = true
                            failure = null
                            scope.launch {
                                try {
                                    val chapters = withContext(Dispatchers.IO) {
                                        Injekt.get<ChapterRepository>().getChapterByMangaId(manga.id)
                                    }
                                    if (chapters.size == 1) {
                                        context.startActivity(ReaderActivity.newIntent(context, manga.id, chapters.single().id))
                                    } else {
                                        navigator.push(MangaScreen(manga.id))
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    failure = e.message ?: "뷰어 열기 실패"
                                } finally {
                                    opening = false
                                }
                            }
                        }) { Text(manga.title) }
                    }
                }
            }
        }
    }
}
