package eu.kanade.tachiyomi.ui.komora

import android.app.DatePickerDialog
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.asFlow
import androidx.work.WorkInfo
import androidx.work.WorkManager
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.components.material.Scaffold
import java.io.File
import java.time.LocalDate
import org.json.JSONObject

internal data object DCtoonRecommendationTab : Tab {
    @Suppress("unused")
    private fun readResolve(): Any = DCtoonRecommendationTab

    override val options: TabOptions
        @Composable get() {
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_updates_enter)
            return TabOptions(index = 1u, title = "신규 회차",
                icon = rememberAnimatedVectorPainter(image, LocalTabNavigator.current.current.key == key))
        }

    override suspend fun onReselect(navigator: Navigator) {
        navigator.push(KomoraDownloadScreen())
    }

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val app = context.applicationContext
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val uriHandler = LocalUriHandler.current
        val rows by DCtoonRecommendations.items.collectAsState()
        val manager = remember { WorkManager.getInstance(app) }
        val flow = remember { manager.getWorkInfosByTagLiveData(KomoraDownloadWorker.TAG).asFlow() }
        val jobs by flow.collectAsState(initial = emptyList())
        var works by remember { mutableStateOf(emptyList<DCtoonSearchWork>()) }
        var from by remember { mutableStateOf(DCtoonRecommendations.startDate(app)) }
        var last by remember { mutableStateOf(DCtoonRecommendations.lastScan(app)) }
        var scan by remember { mutableStateOf<Job?>(null) }
        var busy by remember { mutableStateOf(false) }
        var progress by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        var excluded by remember { mutableStateOf(false) }
        var selected by remember { mutableStateOf(emptySet<String>()) }
        var collapsed by remember { mutableStateOf(emptySet<Long>()) }
        var edit by remember { mutableStateOf<DCtoonRecommendation?>(null) }
        var name by remember { mutableStateOf("") }
        var pending by remember { mutableStateOf(emptySet<String>()) }
        val active = remember(jobs) {
            jobs.filter { !it.state.isFinished }.flatMap { info ->
                val tag = info.tags.firstOrNull { it.startsWith(KomoraDownloadWorker.TAG + ":") } ?: return@flatMap emptyList()
                val data = runCatching { JSONObject(File(KomoraDownloadWorker.folder(app), tag.substringAfter(':') + ".json").readText()) }.getOrNull()
                    ?: return@flatMap emptyList()
                val entries = data.optJSONArray("entries") ?: return@flatMap emptyList()
                (0 until entries.length()).map { data.optString("target") + "|" + entries.getJSONObject(it).getString("url") }
            }.toSet()
        }
        LaunchedEffect(jobs) {
            try {
                DCtoonRecommendations.reconcile(app)
                works = DCtoonRecommendations.works(app)
                pending = pending.intersect(active)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "추천 목록 조회 실패" }
            (context as? MainActivity)?.ready = true
        }
        fun isPending(row: DCtoonRecommendation) = row.key in pending || row.folder + "|" + row.url in active
        val available = rows.filter { row -> works.any { it.id == row.mangaId && (excluded || it.enabled) } && row.excluded == excluded }
        fun download(entries: List<DCtoonRecommendation>) {
            val eligible = entries.filterNot { it.excluded || isPending(it) }
            if (eligible.isEmpty()) return
            try {
                for ((_, group) in eligible.groupBy { it.mangaId }) {
                    val first = group.first()
                    KomoraDownloadWorker.enqueue(app, group.map { ImportEntry(it.url, it.name) }, first.workTitle, first.folder,
                        group = true, parallelism = app.getSharedPreferences("komora_download_settings", 0).getInt("parallelism", 3))
                    pending = pending + group.map { it.key }
                }
                selected = selected - eligible.map { it.key }.toSet()
                progress = "다운로드 대기열에 " + eligible.size + "개 회차 추가"
            } catch (e: Exception) { error = e.message ?: "다운로드 등록 실패" }
        }
        fun search() {
            if (busy) return
            busy = true
            progress = "개념글 탐색 준비 중"
            scan = scope.launch {
                try {
                    val count = DCtoonRecommendations.scan(app, from) { page, found ->
                        progress = page.toString() + "페이지 탐색 · 신규 " + found + "개"
                    }
                    last = DCtoonRecommendations.lastScan(app)
                    progress = "탐색 완료 · 신규 " + count + "개"
                    works = DCtoonRecommendations.works(app)
                } catch (e: CancellationException) { progress = "탐색 중지 · 수집 결과 유지"; throw e }
                catch (e: Exception) { error = e.message ?: "탐색 실패"; progress = "탐색 중단 · 수집 결과 유지" }
                finally { busy = false }
            }
        }
        error?.let { KomoraErrorDialog(it) { error = null } }
        edit?.let { row ->
            AlertDialog(onDismissRequest = { edit = null }, title = { Text("회차명 수정") },
                text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
                confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
                    scope.launch { DCtoonRecommendations.change(app, row.key, name = name.trim()); edit = null }
                }) { Text("저장") } },
                dismissButton = { TextButton(onClick = { edit = null }) { Text("취소") } })
        }
        Scaffold(topBar = {
            AppBar(title = "신규 회차", actions = {
                IconButton(enabled = !busy, onClick = { navigator.push(DCtoonSearchHistoryScreen()) }) { Icon(Icons.Outlined.History, "검색 이력") }
                IconButton(enabled = !busy, onClick = {
                    DatePickerDialog(context, { _, year, month, day ->
                        from = LocalDate.of(year, month + 1, day)
                        DCtoonRecommendations.setStartDate(app, from)
                    }, from.year, from.monthValue - 1, from.dayOfMonth).apply {
                        datePicker.maxDate = System.currentTimeMillis()
                    }.show()
                }) { Icon(Icons.Outlined.DateRange, "탐색 시작일") }
                IconButton(enabled = !busy, onClick = { navigator.push(DCtoonRecommendationSettingsScreen()) }) { Icon(Icons.Outlined.Settings, "작품별 탐색 설정") }
                IconButton(enabled = !busy, onClick = { search() }) { Icon(Icons.Outlined.Refresh, "개념글 탐색") }
            })
        }, bottomBar = {
            if (!excluded && selected.isNotEmpty()) Button(modifier = Modifier.fillMaxWidth().padding(12.dp),
                onClick = { download(available.filter { it.key in selected }) }) { Text("선택한 회차 다운로드 (" + selected.size + ")") }
        }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text("comic_new6 · 개념글", style = MaterialTheme.typography.titleMedium)
                    Text("탐색 기간: " + from + " ~ " + DCtoonRecommendations.today())
                    Text("마지막 탐색: " + last.ifBlank { "없음" }, style = MaterialTheme.typography.bodySmall)
                    if (progress.isNotBlank()) Text(progress)
                    if (busy) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = { scan?.cancel() }) { Text("탐색 중지") }
                    }
                    Row {
                        TextButton(onClick = { excluded = false; selected = emptySet() }) { Text(if (!excluded) "✓ 추천 목록" else "추천 목록") }
                        TextButton(onClick = { excluded = true; selected = emptySet() }) { Text(if (excluded) "✓ 제외 목록" else "제외 목록") }
                    }
                    if (!excluded) Row {
                        TextButton(onClick = { selected = available.filterNot(::isPending).map { it.key }.toSet() }) { Text("전체 선택") }
                        TextButton(onClick = { selected = emptySet() }) { Text("선택 해제") }
                    }
                    if (available.isEmpty()) Text(if (excluded) "제외한 게시글이 없습니다." else "추천 회차가 없습니다. 새로고침으로 탐색하세요.")
                }
                available.groupBy { it.mangaId }.values.sortedBy { it.first().workTitle }.forEach { group ->
                    val first = group.first()
                    item(key = "work-" + first.mangaId) {
                        HorizontalDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { navigator.push(MangaScreen(first.mangaId)) }, modifier = Modifier.weight(1f)) { Text(first.workTitle) }
                            TextButton(onClick = {
                                collapsed = if (first.mangaId in collapsed) collapsed - first.mangaId else collapsed + first.mangaId
                            }) { Text(group.size.toString() + "개 " + if (first.mangaId in collapsed) "펼치기" else "접기") }
                        }
                    }
                    if (first.mangaId !in collapsed) items(group.sortedByDescending { it.date }, key = { it.key }) { row ->
                        val running = isPending(row)
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (!excluded) Checkbox(checked = row.key in selected, enabled = !running, onCheckedChange = {
                                    selected = if (it) selected + row.key else selected - row.key
                                })
                                Column(Modifier.weight(1f)) {
                                    Text(row.name, style = MaterialTheme.typography.titleSmall)
                                    if (row.title != row.name) Text(row.title, style = MaterialTheme.typography.bodySmall)
                                    Text(row.date + if (running) " · 다운로드 대기/진행 중" else "", style = MaterialTheme.typography.bodySmall)
                                }
                                if (!excluded) {
                                    IconButton(enabled = !running, onClick = { edit = row; name = row.name }) { Icon(Icons.Outlined.Edit, "회차명 수정") }
                                    IconButton(enabled = !running, onClick = { download(listOf(row)) }) { Icon(Icons.Outlined.Download, "다운로드") }
                                }
                            }
                            Row {
                                TextButton(onClick = {
                                    try { uriHandler.openUri(row.url) } catch (_: Exception) { error = "원본 URL 열기 실패" }
                                }) { Text("원본 열기") }
                                TextButton(enabled = !running, onClick = {
                                    scope.launch {
                                        DCtoonRecommendations.change(app, row.key, excluded = !row.excluded)
                                        selected = selected - row.key
                                    }
                                }) { Text(if (excluded) "추천 복구" else "추천 제외") }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}
