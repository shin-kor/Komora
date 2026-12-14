package eu.kanade.tachiyomi.ui.komora

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal class KomoraOrderScreen(private val work: String) : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        var manga by remember { mutableStateOf<Manga?>(null) }
        var rows by remember { mutableStateOf(emptyList<Chapter>()) }
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        LaunchedEffect(work) {
            try {
                val entry = Injekt.get<MangaRepository>().getMangaByUrlAndSourceId(work, 0L) ?: error("작품이 없습니다.")
                manga = entry
                rows = Injekt.get<ChapterRepository>().getChapterByMangaId(entry.id).sortedWith(getChapterSort(entry))
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "회차 조회 실패" }
        }
        fun move(id: Long, delta: Int) {
            val from = rows.indexOfFirst { it.id == id }
            val to = from + delta
            if (from in rows.indices && to in rows.indices) rows = rows.toMutableList().apply { add(to, removeAt(from)) }
        }
        error?.let { KomoraErrorDialog(it) { error = null } }
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !busy, onClick = { navigator.pop() }) { Text("취소") }
                Text("회차 순서 편집", Modifier.weight(1f))
                TextButton(enabled = !busy && manga != null, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val entry = checkNotNull(manga)
                            KomoraDownloadWorker.exclusive {
                                val repo = Injekt.get<ChapterRepository>()
                                val current = repo.getChapterByMangaId(entry.id)
                                val ids = rows.map { it.id }.toSet()
                                val order = rows.filter { row -> current.any { it.id == row.id } } + current.filter { it.id !in ids }.sortedBy { it.sourceOrder }
                                repo.updateAll(order.mapIndexed { index, chapter -> ChapterUpdate(id = chapter.id, sourceOrder = index.toLong()) })
                                val fresh = Injekt.get<MangaRepository>().getMangaByUrlAndSourceId(work, 0L) ?: error("작품이 없습니다.")
                                check(Injekt.get<MangaRepository>().update(MangaUpdate(id = fresh.id, chapterFlags = (fresh.chapterFlags and Manga.CHAPTER_SORTING_MASK.inv()) or Manga.CHAPTER_SORTING_CUSTOM)))
                            }
                            navigator.pop()
                        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "정렬 저장 실패" } finally { busy = false }
                    }
                }) { Text("완료") }
            }
            Text("왼쪽 ≡를 길게 누르고 위아래로 드래그하세요.")
            LazyColumn {
                items(rows, key = { it.id }) { row ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("≡", Modifier.pointerInput(row.id, busy) {
                            if (!busy) {
                                var distance = 0f
                                val threshold = 48.dp.toPx()
                                detectDragGesturesAfterLongPress(onDragStart = { distance = 0f }, onDrag = { change, amount ->
                                    change.consume()
                                    distance += amount.y
                                    while (distance >= threshold) { move(row.id, 1); distance -= threshold }
                                    while (distance <= -threshold) { move(row.id, -1); distance += threshold }
                                })
                            }
                        }.padding(16.dp))
                        Text(row.name, Modifier.weight(1f))
                        TextButton(enabled = !busy, onClick = { move(row.id, -1) }) { Text("↑") }
                        TextButton(enabled = !busy, onClick = { move(row.id, 1) }) { Text("↓") }
                    }
                }
            }
        }
    }
}
