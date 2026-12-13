package eu.kanade.tachiyomi.ui.komora

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                TextButton(enabled = !busy, onClick = { navigator.pop() }) { Text("뒤로") }
                Text("Komora 작품 관리", style = MaterialTheme.typography.titleLarge)
                Text(work)
                Text(message)
                Text("원본 게시글")
            }
            items(origins) { url ->
                TextButton(enabled = !busy, onClick = { uriHandler.openUri(url) }) { Text(url) }
            }
            item { Text("회차 선택") }
            items(chapters) { chapter ->
                Column {
                    TextButton(enabled = !busy, onClick = { selected = chapter; title = chapter.title }) {
                        Text(if (selected == chapter) "✓ ${chapter.title}" else chapter.title)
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
                Text("안전을 위해 원본 회차는 삭제하지 않습니다. 복사본의 읽기 기록은 이전되지 않습니다.")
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
                Text("읽기 기록·설정은 기존 앱 백업 기능을 별도로 이용하세요.")
            }
        }
    }
}
