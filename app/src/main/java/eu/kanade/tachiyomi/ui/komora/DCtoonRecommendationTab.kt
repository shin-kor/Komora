package eu.kanade.tachiyomi.ui.komora

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.text.style.TextOverflow
import eu.kanade.presentation.manga.components.MangaCover
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import androidx.compose.foundation.lazy.LazyListState
import kotlinx.coroutines.flow.collectLatest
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
    private val scroll = LazyListState()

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
        val covers by KomoraCatalogueCache.covers.collectAsState()
        var loaded by remember { mutableStateOf(rows.isNotEmpty()) }
        var overflow by remember { mutableStateOf(false) }
        val snackbar = remember { SnackbarHostState() }
        val selectionMode = selected.isNotEmpty()
        BackHandler(selectionMode) { selected = emptySet() }
        LaunchedEffect(Unit) {
            try {
                DCtoonRecommendations.loadLocal(app)
                loaded = true
                Injekt.get<MangaRepository>().getLibraryMangaAsFlow().collectLatest { library ->
                    DCtoonRecommendations.reconcileLibrary(app, library)
                    KomoraCatalogueCache.update(app, library)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "추천 목록 조회 실패"; loaded = true }
        }
        var active by remember { mutableStateOf(emptySet<String>()) }
        LaunchedEffect(jobs) {
            active = withContext(Dispatchers.IO) { jobs.filter { !it.state.isFinished }.flatMap { info ->
                val tag = info.tags.firstOrNull { it.startsWith(KomoraDownloadWorker.TAG + ":") } ?: return@flatMap emptyList()
                val data = runCatching { JSONObject(File(KomoraDownloadWorker.folder(app), tag.substringAfter(':') + ".json").readText()) }.getOrNull()
                    ?: return@flatMap emptyList()
                val entries = data.optJSONArray("entries") ?: return@flatMap emptyList()
                (0 until entries.length()).map { data.optString("target") + "|" + entries.getJSONObject(it).getString("url") }
            }.toSet() }
            pending = pending.filter { key -> rows.any { it.key == key && it.folder + "|" + it.url in active } }.toSet()
            (context as? MainActivity)?.ready = true
        }
        fun isPending(row: DCtoonRecommendation) = row.key in pending || row.folder + "|" + row.url in active
        val available = rows.filter { row -> (excluded || DCtoonRecommendations.enabled(app, row.mangaId)) && row.excluded == excluded }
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
                scope.launch { snackbar.showSnackbar("다운로드 대기열에 " + eligible.size + "개 회차 추가") }
            } catch (e: Exception) { error = e.message ?: "다운로드 등록 실패" }
        }
        fun search() {
            if (busy) return
            busy = true
            progress = "개념글 탐색 준비 중"
            selected = emptySet()
            scan = scope.launch {
                try {
                    val count = DCtoonRecommendations.scan(app, from) { page, found ->
                        progress = page.toString() + "페이지 탐색 · 신규 " + found + "개"
                    }
                    last = DCtoonRecommendations.lastScan(app)
                    progress = "탐색 완료 · 신규 " + count + "개"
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
        fun toggle(row: DCtoonRecommendation) {
            if (!excluded && !isPending(row)) selected = if (row.key in selected) selected - row.key else selected + row.key
        }
        fun open(row: DCtoonRecommendation) {
            try { uriHandler.openUri(row.url) } catch (_: Exception) { error = "원본 URL 열기 실패" }
        }
        fun exclude(row: DCtoonRecommendation) {
            scope.launch {
                try {
                    DCtoonRecommendations.change(app, row.key, excluded = !row.excluded)
                    selected = selected - row.key
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "추천 상태 변경 실패" }
            }
        }
        fun pickDate() {
            DatePickerDialog(context, { _, year, month, day ->
                from = LocalDate.of(year, month + 1, day)
                DCtoonRecommendations.setStartDate(app, from)
            }, from.year, from.monthValue - 1, from.dayOfMonth).apply {
                datePicker.maxDate = System.currentTimeMillis()
            }.show()
        }
        Scaffold(
            topBar = {
                if (selectionMode) {
                    AppBar(title = "신규 회차", actionModeCounter = selected.size, onCancelActionMode = { selected = emptySet() },
                        actionModeActions = {
                            IconButton(onClick = { selected = available.filterNot(::isPending).map { it.key }.toSet() }) {
                                Icon(Icons.Outlined.SelectAll, "전체 선택")
                            }
                            IconButton(onClick = { download(available.filter { it.key in selected }) }) {
                                Icon(Icons.Outlined.Download, "선택 회차 다운로드")
                            }
                        })
                } else {
                    AppBar(title = "신규 회차", actions = {
                        IconButton(enabled = !busy, onClick = { navigator.push(DCtoonSearchHistoryScreen()) }) { Icon(Icons.Outlined.History, "검색 이력") }
                        IconButton(enabled = !busy, onClick = { pickDate() }) { Icon(Icons.Outlined.DateRange, "탐색 시작일") }
                        IconButton(enabled = !busy, onClick = { search() }) { Icon(Icons.Outlined.Refresh, "개념글 탐색") }
                        Box {
                            IconButton(onClick = { overflow = true }) { Icon(Icons.Outlined.MoreVert, "더보기") }
                            DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                                DropdownMenuItem(text = { Text("작품별 탐색 설정") }, enabled = !busy, onClick = { overflow = false; navigator.push(DCtoonRecommendationSettingsScreen()) })
                                DropdownMenuItem(text = { Text(if (excluded) "추천 목록" else "제외 목록") }, onClick = { overflow = false; excluded = !excluded; selected = emptySet() })
                                DropdownMenuItem(text = { Text("다운로드 관리") }, onClick = { overflow = false; navigator.push(KomoraDownloadScreen()) })
                                DropdownMenuItem(text = { Text("전체 선택") }, enabled = !excluded && available.any { !isPending(it) },
                                    onClick = { overflow = false; selected = available.filterNot(::isPending).map { it.key }.toSet() })
                            }
                        }
                    })
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (selectionMode) Surface(tonalElevation = 3.dp) {
                    Button(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        onClick = { download(available.filter { it.key in selected }) }) {
                        Text("선택한 " + selected.size + "개 회차 다운로드")
                    }
                }
            },
        ) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding), state = scroll) {
                item(key = "summary") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (excluded) "제외 목록" else "추천 회차 " + available.size + "개", style = MaterialTheme.typography.titleMedium)
                                Text("개념글 · " + from + " ~ " + DCtoonRecommendations.today(),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("마지막 탐색: " + last.ifBlank { "없음" },
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (excluded) TextButton(onClick = { excluded = false }) { Text("추천 목록") }
                        }
                        if (busy) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(progress, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { scan?.cancel() }) { Text("중지") }
                            }
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else if (progress.isNotBlank()) {
                            Text(progress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    HorizontalDivider()
                }
                if (!loaded && available.isEmpty()) item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                if (loaded && available.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (excluded) "제외한 게시글이 없습니다" else "추천 회차가 없습니다", style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 12.dp))
                        if (!excluded) TextButton(enabled = !busy, onClick = { search() }) { Text("개념글 탐색") }
                    }
                }
                available.groupBy { it.mangaId }.values.sortedBy { it.first().workTitle }.forEach { group ->
                    val first = group.first()
                    val expanded = first.mangaId !in collapsed
                    item(key = "work-" + first.mangaId) {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                            Row(Modifier.fillMaxWidth().clickable {
                                collapsed = if (expanded) collapsed + first.mangaId else collapsed - first.mangaId
                            }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                covers[first.mangaId]?.let { manga ->
                                    MangaCover.Book(modifier = Modifier.width(42.dp), data = manga,
                                        onClick = { navigator.push(MangaScreen(first.mangaId)) })
                                }
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(first.workTitle, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(group.size.toString() + "개 회차", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (selectionMode && !excluded) {
                                    val keys = group.filterNot(::isPending).map { it.key }.toSet()
                                    Checkbox(checked = keys.isNotEmpty() && keys.all { it in selected }, enabled = keys.isNotEmpty(),
                                        onCheckedChange = { checked -> selected = if (checked) selected + keys else selected - keys })
                                }
                                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                    if (expanded) "접기" else "펼치기")
                            }
                        }
                    }
                    if (expanded) items(group.sortedByDescending { it.date }, key = { it.key }) { row ->
                        val running = isPending(row)
                        var menu by remember(row.key) { mutableStateOf(false) }
                        val chosen = row.key in selected
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                                .combinedClickable(onClick = {
                                    if (selectionMode) toggle(row) else open(row)
                                }, onLongClick = { if (!excluded) toggle(row) else menu = true })
                                .heightIn(min = 64.dp)
                                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (selectionMode && !excluded) Checkbox(checked = chosen, enabled = !running, onCheckedChange = { toggle(row) })
                            Column(Modifier.weight(1f).padding(start = if (selectionMode) 0.dp else 8.dp)) {
                                Text(row.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (row.title != row.name) Text(row.title, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(row.date + if (running) " · 다운로드 진행 중" else "", style = MaterialTheme.typography.labelSmall,
                                    color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (!selectionMode && !excluded) {
                                IconButton(enabled = !running, onClick = { edit = row; name = row.name }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Outlined.Edit, "회차명 수정", Modifier.size(20.dp))
                                }
                                IconButton(enabled = !running, onClick = { download(listOf(row)) }, modifier = Modifier.size(40.dp)) {
                                    if (running) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    else Icon(Icons.Outlined.Download, "다운로드", Modifier.size(20.dp))
                                }
                            }
                            if (!selectionMode) Box {
                                IconButton(onClick = { menu = true }, modifier = Modifier.size(40.dp)) {
                                    Icon(Icons.Outlined.MoreVert, "회차 메뉴", Modifier.size(20.dp))
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("원본 열기") }, onClick = { menu = false; open(row) })
                                    DropdownMenuItem(text = { Text(if (excluded) "추천 복구" else "추천 제외") }, enabled = !running,
                                        onClick = { menu = false; exclude(row) })
                                }
                            }
                        }
                        HorizontalDivider(Modifier.padding(start = 24.dp))
                    }
                }
            }
        }
    }
}
