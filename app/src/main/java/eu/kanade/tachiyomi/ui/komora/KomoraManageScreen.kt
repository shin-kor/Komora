package eu.kanade.tachiyomi.ui.komora

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.util.Screen
import eu.kanade.presentation.components.AppBar
import tachiyomi.presentation.core.components.material.Scaffold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class KomoraManageScreen(private val work: String) : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val uriHandler = LocalUriHandler.current
        var chapters by remember { mutableStateOf(emptyList<StoredChapter>()) }
        var origins by remember { mutableStateOf(emptyList<String>()) }
        var backups by remember { mutableStateOf(emptyList<String>()) }
        var selected by remember { mutableStateOf<StoredChapter?>(null) }
        var batch by remember { mutableStateOf(emptySet<String>()) }
        var confirm by remember { mutableStateOf<String?>(null) }
        var title by remember { mutableStateOf("") }
        var target by remember { mutableStateOf("") }
        var backup by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }
        suspend fun refresh() {
            chapters = KomoraStorage.chapters(work)
            origins = KomoraLibrary.origins(work)
            backups = KomoraStorage.backups()
        }
        fun run(action: suspend () -> String) {
            busy = true
            scope.launch {
                try {
                    message = action()
                    refresh()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    message = e.message ?: "작업 실패"
                } finally {
                    busy = false
                }
            }
        }
        LaunchedEffect(work) {
            try {
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "작품 조회 실패"
            }
        }
        confirm?.let { action ->
            AlertDialog(
                onDismissRequest = { confirm = null },
                title = { Text(if (action == "delete") "회차 삭제" else "회차 이동") },
                text = { Text("선택 회차 ${batch.size}개를 처리합니다. 먼저 작품 백업을 생성합니다. 이동은 대상 작품에서 읽기 기록을 복사한 후 원본을 삭제합니다.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirm = null
                        val items = chapters.filter { it.folder in batch }
                        run {
                            val result = if (action == "delete") KomoraStorage.deleteSelected(work, items)
                            else KomoraStorage.transfer(work, items, target, true)
                            batch = emptySet()
                            selected = null
                            result
                        }
                    }) { Text("확인") }
                },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("취소") } },
            )
        }
        Scaffold(topBar = { AppBar(title = "작품 관리", navigateUp = { if (!busy) navigator.pop() }) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(work)
                TextButton(enabled = !busy, onClick = { navigator.push(DCtoonRecommendationSettingsScreen()) }) { Text("검색 별칭 및 탐색 설정") }
                Text(message)
                Text("원본 게시글")
            }
            items(origins) { url ->
                TextButton(enabled = !busy, onClick = { uriHandler.openUri(url) }) { Text(url) }
            }
            item {
                Text("회차 선택 (${batch.size}개)")
                TextButton(enabled = !busy, onClick = { batch = chapters.map { it.folder }.toSet() }) { Text("전체 선택") }
                TextButton(enabled = !busy, onClick = { batch = emptySet() }) { Text("선택 해제") }
            }
            items(chapters) { chapter ->
                Column {
                    TextButton(enabled = !busy, onClick = { selected = chapter; title = chapter.title; batch = if (chapter.folder in batch) batch - chapter.folder else batch + chapter.folder }) {
                        Text(if (chapter.folder in batch) "✓ ${chapter.title}" else chapter.title)
                    }
                    chapter.origin?.let { origin ->
                        TextButton(enabled = !busy, onClick = { uriHandler.openUri(origin) }) { Text("이 회차 원본 열기") }
                    }
                }
            }
            item {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("회차명") }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                Button(enabled = !busy && selected != null && title.isNotBlank(), onClick = {
                    val chapter = selected ?: return@Button
                    run { KomoraStorage.rename(work, chapter, title); selected = null; "회차명 수정 완료" }
                }) { Text("회차명 수정") }
                OutlinedTextField(value = target, onValueChange = { target = it }, label = { Text("대상 작품 폴더명 (신규 또는 기존)") }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                Button(enabled = !busy && selected != null && target.isNotBlank(), onClick = {
                    val chapter = selected ?: return@Button
                    run { KomoraStorage.copyChapter(work, chapter, target); "회차 복사 완료 (원본 유지)" }
                }) { Text("선택 회차를 다른 작품으로 복사") }
                Button(enabled = !busy && batch.isNotEmpty() && target.isNotBlank(), onClick = { confirm = "move" }) { Text("선택 회차 이동 / 작품 병합·분리") }
                Button(enabled = !busy && batch.isNotEmpty(), onClick = { confirm = "delete" }) { Text("선택 회차 삭제") }
                Button(enabled = !busy, onClick = { run { KomoraStorage.consistency(work) } }) { Text("데이터 정합성 검사") }
                Text("이동·삭제 전에 복구 백업을 생성합니다.")
                Button(enabled = !busy, onClick = {
                    run { "이미지 및 메타데이터 백업: " + KomoraStorage.backup(work) }
                }) { Text("작품 파일 백업") }
                Text("파일 백업 복원 (기존 작품 덮어쓰기 금지)")
            }
            items(backups) { name ->
                TextButton(enabled = !busy, onClick = { backup = name }) { Text(if (backup == name) "✓ $name" else name) }
            }
            item {
                Button(enabled = !busy && backup != null && target.isNotBlank(), onClick = {
                    val name = backup ?: return@Button
                    run { KomoraStorage.restore(name, target); "신규 작품으로 파일 복원 완료" }
                }) { Text("선택 백업 복원") }
                Text("신규 백업은 회차 읽기 기록·북마크를 포함합니다. 전체 앱 설정은 기존 백업 기능을 이용하세요.")
            }
        }
        }
    }
}
