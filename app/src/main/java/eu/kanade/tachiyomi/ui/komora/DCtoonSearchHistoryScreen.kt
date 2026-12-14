package eu.kanade.tachiyomi.ui.komora

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.components.material.Scaffold

internal class DCtoonSearchHistoryScreen : Screen() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val app = context.applicationContext
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val uri = LocalUriHandler.current
        var runs by remember { mutableStateOf(emptyList<DCtoonHistoryRun>()) }
        var selected by remember { mutableStateOf<DCtoonHistoryRun?>(null) }
        var query by remember { mutableStateOf("") }
        var filter by remember { mutableStateOf("전체") }
        var delete by remember { mutableStateOf<DCtoonHistoryRun?>(null) }
        var post by remember { mutableStateOf<DCtoonHistoryPost?>(null) }
        var works by remember { mutableStateOf(emptyList<DCtoonSearchWork>()) }
        var workQuery by remember { mutableStateOf("") }
        var message by remember { mutableStateOf<String?>(null) }

        fun reload() {
            scope.launch {
                try { runs = DCtoonSearchHistory.list(app) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { message = e.message ?: "이력 조회 실패" }
            }
        }
        LaunchedEffect(Unit) { reload() }
        message?.let { text ->
            AlertDialog(onDismissRequest = { message = null }, title = { Text("검색 이력") }, text = { Text(text) },
                confirmButton = { TextButton(onClick = { message = null }) { Text("확인") } })
        }
        delete?.let { run ->
            AlertDialog(onDismissRequest = { delete = null }, title = { Text("검색 이력 삭제") },
                text = { Text("저장된 검색 이력만 삭제합니다. 추천 목록과 다운로드 파일은 유지됩니다.") },
                confirmButton = { TextButton(onClick = {
                    delete = null
                    scope.launch {
                        try { DCtoonSearchHistory.delete(app, run.id); selected = null; reload() }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { message = e.message ?: "삭제 실패" }
                    }
                }) { Text("삭제") } },
                dismissButton = { TextButton(onClick = { delete = null }) { Text("취소") } })
        }
        post?.let { row ->
            AlertDialog(onDismissRequest = { post = null }, title = { Text("추천 대상 작품 선택") },
                text = {
                    Column {
                        Text(row.title, style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(value = workQuery, onValueChange = { workQuery = it },
                            label = { Text("작품 검색") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        LazyColumn {
                            items(works.filter { DCtoonRecommendations.normalize(it.title).contains(DCtoonRecommendations.normalize(workQuery)) },
                                key = { it.id }) { work ->
                                val downloaded = row.url in work.origins
                                TextButton(enabled = work.enabled && !downloaded, onClick = {
                                    post = null
                                    scope.launch {
                                        try { message = DCtoonRecommendations.addManually(app, row, work.id) }
                                        catch (e: CancellationException) { throw e }
                                        catch (e: Exception) { message = e.message ?: "추천 추가 실패" }
                                    }
                                }) {
                                    Text(work.title + when {
                                        downloaded -> " · 다운로드됨"
                                        !work.enabled -> " · 비활성"
                                        else -> ""
                                    })
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { post = null }) { Text("닫기") } })
        }
        val run = selected
        Scaffold(topBar = { AppBar(title = if (run == null) "검색 이력" else "검색 이력 상세",
            navigateUp = { if (selected == null) navigator.pop() else selected = null }) }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (run == null) {
                    item { Text("최근 5회 탐색 이력 · 실제 조회한 개념글 전체") }
                    if (runs.isEmpty()) item { Text("저장된 검색 이력이 없습니다. 신규 회차 탭에서 탐색하세요.") }
                    items(runs, key = { it.id }) { item ->
                        val count = item.posts.distinctBy { it.url }.size
                        Column {
                            Text(item.started.substringBeforeLast('.'), style = MaterialTheme.typography.titleMedium)
                            Text(item.from + " ~ " + item.until)
                            Text(item.pages.toString() + "페이지 · 전체 " + count + "개 · 조회 행 " + item.posts.size + "개")
                            Text("매칭 성공 " + item.posts.distinctBy { it.url }.count { row -> row.statuses.any { it.endsWith(": 매칭 성공") } } + "개")
                            Text(if (item.status == "탐색 중") "미완료 · 수집 결과" else item.status)
                            if (item.error.isNotBlank()) Text(item.error, color = MaterialTheme.colorScheme.error)
                            Row {
                                TextButton(onClick = { selected = item; query = ""; filter = "전체" }) { Text("상세 목록") }
                                TextButton(onClick = { delete = item }) { Text("이력 삭제") }
                            }
                            HorizontalDivider()
                        }
                    }
                } else {
                    item {
                        Text(run.started.substringBeforeLast('.') + " · " + run.pages + "페이지")
                        Text("탐색 당시 판정입니다. 현재 다운로드 상태와 다를 수 있습니다.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("제목 또는 URL 검색") },
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                        listOf(listOf("전체", "매칭 성공", "미매칭"), listOf("이미 다운로드됨", "추천 제외", "기간 외"), listOf("기존 추천", "탐색 비활성")).forEach { labels ->
                            Row {
                                labels.forEach { label ->
                                    TextButton(onClick = { filter = label }) { Text(if (filter == label) "✓ " + label else label) }
                                }
                            }
                        }
                    }
                    val filtered = run.posts.filter { row ->
                        (filter == "전체" || row.statuses.any { it == filter || it.endsWith(": " + filter) }) &&
                            (DCtoonRecommendations.normalize(row.title).contains(DCtoonRecommendations.normalize(query)) ||
                                row.url.contains(query, ignoreCase = true))
                    }
                    item { Text("조회 결과 " + filtered.size + "개") }
                    items(filtered) { row ->
                        Column {
                            Text(row.title, style = MaterialTheme.typography.titleSmall)
                            Text(row.page.toString() + "페이지 · " + row.date, style = MaterialTheme.typography.bodySmall)
                            Text(row.url, style = MaterialTheme.typography.bodySmall)
                            row.statuses.forEach { status -> Text(status, style = MaterialTheme.typography.bodySmall) }
                            Row {
                                TextButton(onClick = {
                                    try { uri.openUri(row.url) } catch (_: Exception) { message = "원본 URL 열기 실패" }
                                }) { Text("원본 열기") }
                                TextButton(onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("DCtoon URL", row.url))
                                }) { Text("URL 복사") }
                                TextButton(onClick = {
                                    scope.launch {
                                        try { works = DCtoonRecommendations.works(app); workQuery = ""; post = row }
                                        catch (e: CancellationException) { throw e }
                                        catch (e: Exception) { message = e.message ?: "작품 조회 실패" }
                                    }
                                }) { Text("추천 추가") }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}
