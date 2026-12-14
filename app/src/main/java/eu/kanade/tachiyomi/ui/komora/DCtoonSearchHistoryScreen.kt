package eu.kanade.tachiyomi.ui.komora

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.Color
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
        var detail by remember { mutableStateOf<DCtoonHistoryPost?>(null) }
        var searching by remember { mutableStateOf(false) }
        var filtering by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf(true) }
        val filters = listOf("전체", "매칭 성공", "미매칭", "이미 다운로드됨", "기존 추천", "추천 제외", "기간 외", "탐색 비활성")
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        fun goBack() {
            when {
                searching -> { searching = false; query = ""; keyboard?.hide() }
                selected != null -> { selected = null; query = ""; filter = "전체" }
                else -> navigator.pop()
            }
        }
        BackHandler(selected != null || searching) { goBack() }
        fun open(row: DCtoonHistoryPost) {
            try { uri.openUri(row.url) } catch (_: Exception) { message = "원본 URL 열기 실패" }
        }
        fun copy(row: DCtoonHistoryPost) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("DCtoon URL", row.url))
        }
        fun recommend(row: DCtoonHistoryPost) {
            detail = null
            scope.launch {
                try { works = DCtoonRecommendations.works(app); workQuery = ""; post = row }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { message = e.message ?: "작품 조회 실패" }
            }
        }

        fun reload() {
            scope.launch {
                try { runs = DCtoonSearchHistory.list(app) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { message = e.message ?: "이력 조회 실패" }
                finally { loading = false }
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
                        LazyColumn(Modifier.heightIn(max = 320.dp)) {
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
        detail?.let { row ->
            AlertDialog(
                onDismissRequest = { detail = null },
                title = { Text("게시글 상세 정보") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(row.title, style = MaterialTheme.typography.titleMedium)
                        HorizontalDivider()
                        Text("작성일", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(row.date)
                        Text("탐색 당시 판정", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        row.statuses.forEach { status -> Text(status, color = historyStatusColor(status.substringAfterLast(": "))) }
                        if (row.matched.isNotEmpty()) {
                            Text("관련 작품", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            row.matched.forEach { Text(it) }
                        }
                        Text("원본 URL", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(row.url, style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = { copy(row) }) { Text("URL 복사") }
                            TextButton(onClick = { open(row) }) { Text("원본 열기") }
                        }
                        TextButton(onClick = { recommend(row) }) { Text("추천 목록에 추가") }
                    }
                },
                confirmButton = { TextButton(onClick = { detail = null }) { Text("닫기") } },
            )
        }
        val run = selected
        val filtered = remember(run, query, filter) {
            run?.posts.orEmpty().distinctBy { it.url }.filter { row ->
                (filter == "전체" || row.statuses.any { it == filter || it.endsWith(": " + filter) }) &&
                    (DCtoonRecommendations.normalize(row.title).contains(DCtoonRecommendations.normalize(query)) ||
                        row.url.contains(query, ignoreCase = true))
            }
        }
        Scaffold(topBar = {
            AppBar(
                title = if (run == null) "검색 이력" else "검색 이력 상세",
                navigateUp = { goBack() },
                actions = {
                    if (run != null) {
                        IconButton(onClick = {
                            searching = !searching
                            if (!searching) { query = ""; keyboard?.hide() }
                        }) { Icon(if (searching) Icons.Outlined.Close else Icons.Outlined.Search, if (searching) "검색 닫기" else "검색") }
                        Box {
                            IconButton(onClick = { filtering = true }) {
                                Icon(Icons.Outlined.FilterList, "상태 필터",
                                    tint = if (filter == "전체") MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary)
                            }
                            DropdownMenu(expanded = filtering, onDismissRequest = { filtering = false }) {
                                filters.forEach { option ->
                                    DropdownMenuItem(text = { Text(option) },
                                        leadingIcon = { RadioButton(selected = filter == option, onClick = null) },
                                        onClick = { filter = option; filtering = false })
                                }
                            }
                        }
                    }
                },
            )
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (run != null && searching) {
                    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
                    OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text("게시글 제목 또는 URL 검색") },
                        singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).focusRequester(focus),
                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                        trailingIcon = { IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "검색어 지우기") } })
                }
                if (run != null) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(run.started.substringBeforeLast('.'), style = MaterialTheme.typography.titleSmall)
                        Text(run.from + " ~ " + run.until, style = MaterialTheme.typography.bodySmall)
                        Text(run.pages.toString() + "페이지 · 전체 " + run.posts.distinctBy { it.url }.size + "개 · " +
                            (if (run.status == "탐색 중") "미완료" else run.status), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (run.error.isNotBlank()) Text(run.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        Text("탐색 당시 판정 · 현재 상태와 다를 수 있음", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("조회 결과 " + filtered.size + "개", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            TextButton(onClick = { filtering = true }) { Text(filter) }
                        }
                    }
                    HorizontalDivider()
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if (run == null) {
                        item {
                            Text("최근 5회 탐색 이력", Modifier.padding(16.dp), style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (loading) item {
                            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        }
                        if (!loading && runs.isEmpty()) item {
                            Text("저장된 검색 이력이 없습니다. 신규 회차 탭에서 탐색하세요.", Modifier.padding(16.dp))
                        }
                        items(runs, key = { it.id }) { item ->
                            val unique = item.posts.distinctBy { it.url }
                            var menu by remember(item.id) { mutableStateOf(false) }
                            Row(Modifier.fillMaxWidth().clickable {
                                selected = item; query = ""; filter = "전체"; searching = false
                            }.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(item.started.substringBeforeLast('.'), style = MaterialTheme.typography.titleMedium)
                                    Text(item.from + " ~ " + item.until, style = MaterialTheme.typography.bodySmall)
                                    Text(item.pages.toString() + "페이지 · 전체 " + unique.size + "개 · 매칭 성공 " +
                                        unique.count { row -> row.statuses.any { it.endsWith(": 매칭 성공") } } + "개",
                                        style = MaterialTheme.typography.bodySmall)
                                    Text(if (item.status == "탐색 중") "미완료 · 수집 결과" else item.status,
                                        color = if (item.status == "탐색 실패") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall)
                                    if (item.error.isNotBlank()) Text(item.error, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.error)
                                }
                                Box {
                                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "이력 메뉴") }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        DropdownMenuItem(text = { Text("이력 삭제") }, onClick = { menu = false; delete = item })
                                    }
                                }
                                Icon(Icons.Outlined.ChevronRight, "상세 목록")
                            }
                            HorizontalDivider()
                        }
                    } else {
                        if (filtered.isEmpty()) item {
                            Text("조건에 맞는 게시글이 없습니다.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(filtered, key = { it.url }) { row ->
                            var menu by remember(row.url) { mutableStateOf(false) }
                            val statuses = row.statuses.map { it.substringAfterLast(": ") }.distinct()
                            Row(Modifier.fillMaxWidth().clickable { open(row) }
                                .padding(start = 16.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    Text(row.date, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    statuses.forEach { status ->
                                        Text("● " + status, style = MaterialTheme.typography.labelSmall, color = historyStatusColor(status))
                                    }
                                }
                                if ("미매칭" in statuses) {
                                    IconButton(onClick = { recommend(row) }, modifier = Modifier.size(40.dp)) {
                                        Icon(Icons.Outlined.AddCircleOutline, "추천 추가")
                                    }
                                }
                                Box {
                                    IconButton(onClick = { menu = true }, modifier = Modifier.size(40.dp)) {
                                        Icon(Icons.Outlined.MoreVert, "게시글 메뉴")
                                    }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        DropdownMenuItem(text = { Text("게시글 상세 정보") }, onClick = { menu = false; detail = row })
                                        DropdownMenuItem(text = { Text("원본 열기") }, onClick = { menu = false; open(row) })
                                        DropdownMenuItem(text = { Text("URL 복사") }, onClick = { menu = false; copy(row) })
                                        DropdownMenuItem(text = { Text("추천 목록에 추가") }, onClick = { menu = false; recommend(row) })
                                    }
                                }
                            }
                            HorizontalDivider(Modifier.padding(start = 16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun historyStatusColor(status: String): Color = when (status) {
    "매칭 성공" -> MaterialTheme.colorScheme.primary
    "이미 다운로드됨", "기존 추천" -> MaterialTheme.colorScheme.tertiary
    "추천 제외" -> MaterialTheme.colorScheme.error
    "탐색 비활성" -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
