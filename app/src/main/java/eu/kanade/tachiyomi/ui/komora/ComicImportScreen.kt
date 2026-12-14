package eu.kanade.tachiyomi.ui.komora

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import tachiyomi.presentation.core.components.material.Scaffold
import eu.kanade.presentation.components.AppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.compose.AsyncImage
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal class ComicImportScreen(private val initialTarget: String? = null, private val initialTitle: String? = null) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val context = LocalContext.current.applicationContext
        val importer = remember { UrlComicImporter(Injekt.get<StorageManager>()) }
        var url by remember { mutableStateOf("") }
        var comic by remember { mutableStateOf<ExtractedComic?>(null) }
        var title by remember { mutableStateOf(initialTitle.orEmpty()) }
        var chapters by remember { mutableStateOf<List<ComicChapter>>(emptyList()) }
        var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
        var chosenSeries by remember { mutableStateOf<Set<String>>(emptySet()) }
        var groups by remember { mutableStateOf<List<ComicSeries>>(emptyList()) }
        var works by remember { mutableStateOf<List<String>>(emptyList()) }
        var target by remember { mutableStateOf(initialTarget) }
        var showWorks by remember { mutableStateOf(false) }
        var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var showPages by remember { mutableStateOf(false) }
        val prefs = remember { context.getSharedPreferences("komora_download_settings", 0) }
        var parallelism by remember { mutableStateOf(prefs.getInt("parallelism", 3).coerceIn(1, 5)) }
        var queued by remember { mutableStateOf<String?>(null) }
        var settings by remember { mutableStateOf(false) }
        var job by remember { mutableStateOf<Job?>(null) }
        var queueText by remember { mutableStateOf("") }
        var cover by remember { mutableStateOf<ByteArray?>(null) }
        val failure = stringResource(KMR.strings.komora_import_failed)

        LaunchedEffect(comic) {
            cover = null
            comic?.let {
                try {
                    cover = importer.preview(it)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The optional preview must not prevent importing.
                }
            }
        }
        error?.let { message ->
            AlertDialog(
                onDismissRequest = { error = null },
                title = { Text("가져오기 오류") },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = { error = null }) { Text("확인") } },
            )
        }
        BackHandler(busy) { job?.cancel() }
        queued?.let { message ->
            AlertDialog(
                onDismissRequest = { queued = null; navigator.pop() },
                title = { Text("다운로드 시작") },
                text = { Text(message + "\n백그라운드에서 다운로드가 진행됩니다.") },
                confirmButton = { TextButton(onClick = { queued = null; navigator.pop() }) { Text("확인") } },
                dismissButton = { TextButton(onClick = { queued = null; navigator.replace(KomoraDownloadScreen()) }) { Text("다운로드 관리") } },
            )
        }
        if (settings) {
            AlertDialog(
                onDismissRequest = { settings = false },
                title = { Text("다운로드 설정") },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("동시 이미지: $parallelism", Modifier.weight(1f))
                        TextButton(onClick = { parallelism = (parallelism - 1).coerceAtLeast(1); prefs.edit().putInt("parallelism", parallelism).apply() }) { Text("-") }
                        TextButton(onClick = { parallelism = (parallelism + 1).coerceAtMost(5); prefs.edit().putInt("parallelism", parallelism).apply() }) { Text("+") }
                    }
                },
                confirmButton = { TextButton(onClick = { settings = false }) { Text("확인") } },
            )
        }
        Scaffold(topBar = {
            AppBar(title = if (initialTarget == null) "작품 추가" else "회차 추가", subtitle = DCtoonSource.NAME,
                navigateUp = { if (busy) job?.cancel() else navigator.pop() },
                actions = {
                    IconButton(onClick = { navigator.push(KomoraDownloadScreen()) }) { Icon(Icons.Outlined.Download, "다운로드 관리") }
                    IconButton(onClick = { settings = true }) { Icon(Icons.Outlined.Settings, "다운로드 설정") }
                },
            )
        }) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    initialTitle?.let { Text("추가 대상: $it", style = MaterialTheme.typography.titleMedium) }
                    OutlinedTextField(
                        value = url,
                        onValueChange = {
                            url = it
                            comic = null
                            error = null
                        },
                        label = { Text(stringResource(KMR.strings.komora_import_url)) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                        singleLine = true,
                    )
                    Button(
                        enabled = !busy && url.isNotBlank(),
                        onClick = {
                            busy = true
                            error = null
                            comic = null
                            job = scope.launch {
                                try {
                                    val result = importer.analyze(url, if (initialTarget == null) DCtoonComicExtractor else null)
                                    title = initialTitle ?: if (result.chapters.isEmpty()) result.title else result.series?.takeUnless { it.startsWith("시리즈 ") || it == "본문 회차 링크" } ?: seriesWorkTitle(result.title)
                                    groups = result.seriesGroups
                                    if (groups.isNotEmpty() && !result.isIndex && groups.none { group -> group.chapters.any { it.url == result.sourceUrl } }) {
                                        groups = groups.mapIndexed { index, group ->
                                            if (index == 0) group.copy(chapters = sortedComicChapters(group.chapters + ComicChapter(result.sourceUrl, result.title, chapterName(result.title) ?: result.title))) else group
                                        }
                                    }
                                    chosenSeries = groups.map { it.id }.toSet()
                                    chapters = sortedComicChapters(groups.flatMap { it.chapters })
                                    chosen = chapters.map { it.url }.toSet()
                                    works = importer.works()
                                    target = initialTarget
                                    showPages = false
                                    selected = result.images.toSet()
                                    comic = result
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    error = e.message ?: failure
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) { Text(stringResource(KMR.strings.komora_analyze)) }
                    OutlinedTextField(
                        value = queueText,
                        onValueChange = { queueText = it },
                        label = { Text("DCtoon 일괄 가져오기 URL (한 줄에 하나)") },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                    )
                    Button(enabled = !busy && queueText.isNotBlank(), onClick = {
                        val queue = queueText.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(100)
                        try {
                            queue.forEach { ComicExtractors.requireExtractor(it, if (initialTarget == null) DCtoonComicExtractor else null) }
                            KomoraDownloadWorker.enqueue(context, queue.map { ImportEntry(it) }, initialTitle.orEmpty(), initialTarget, parallelism = parallelism)
                            queued = "${initialTitle ?: DCtoonSource.NAME} · ${queue.size}개 URL을 대기열에 추가했습니다."
                            queueText = ""
                            error = null
                        } catch (e: Exception) {
                            error = e.message ?: failure
                        }
                    }) { Text("일괄 가져오기 실행") }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                comic?.let { result ->
                    item {
                        cover?.let {
                            AsyncImage(
                                model = it,
                                contentDescription = stringResource(KMR.strings.komora_cover),
                                modifier = Modifier.fillMaxWidth().height(160.dp),
                                contentScale = ContentScale.Fit,
                            )
                        }
                        Text(stringResource(KMR.strings.komora_source) + ": " + DCtoonSource.NAME)
                        if (result.isIndex) Text("목차 게시글 · 회차 제외 / 대표 표지 사용")
                        else Text(stringResource(KMR.strings.komora_images) + ": " + selected.size + " / " + result.images.size)
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            label = { Text(stringResource(KMR.strings.komora_work_title)) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy && initialTarget == null,
                            singleLine = true,
                        )
                        if (!result.isIndex) Row {
                            TextButton(enabled = !busy, onClick = { selected = result.images.toSet() }) {
                                Text(stringResource(KMR.strings.komora_select_all))
                            }
                            TextButton(enabled = !busy, onClick = { selected = emptySet() }) {
                                Text(stringResource(KMR.strings.komora_clear_all))
                            }
                        }
                        TextButton(enabled = !busy && initialTarget == null, onClick = { showWorks = !showWorks }) {
                            Text(target ?: "신규 작품으로 저장 / 기존 작품 선택")
                        }
                        if (showWorks) {
                            TextButton(onClick = { target = null; showWorks = false }) { Text("신규 작품") }
                            works.forEach { work ->
                                TextButton(onClick = { target = work; showWorks = false }) { Text(work) }
                            }
                        }
                        if (groups.isNotEmpty()) {
                            fun selectGroups(ids: Set<String>) {
                                val previous = chapters.associateBy { it.url }
                                chosenSeries = ids
                                chapters = sortedComicChapters(groups.filter { it.id in ids }.flatMap { it.chapters }).map { previous[it.url] ?: it }
                                chosen = chapters.map { it.url }.toSet()
                            }
                            Text("시리즈 선택", style = MaterialTheme.typography.titleMedium)
                            Row {
                                TextButton(onClick = { selectGroups(groups.map { it.id }.toSet()) }) { Text("전체 시리즈 선택") }
                                TextButton(onClick = { selectGroups(emptySet()) }) { Text("전체 해제") }
                            }
                            groups.forEach { group ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = group.id in chosenSeries, onCheckedChange = { checked ->
                                        selectGroups(if (checked) chosenSeries + group.id else chosenSeries - group.id)
                                    })
                                    Text(group.title + " (" + group.chapters.size + "개)", Modifier.weight(1f))
                                }
                            }
                            chapterWarnings(chapters.filter { it.url in chosen }).forEach { warning ->
                                Text(warning, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (chapters.isNotEmpty()) {
                            Text("회차: " + chosen.size + " / " + chapters.size)
                            Row {
                                TextButton(enabled = !busy, onClick = { chosen = chapters.map { it.url }.toSet() }) { Text("전체 회차 선택") }
                                TextButton(enabled = !busy, onClick = { chosen = emptySet() }) { Text("전체 해제") }
                            }
                        }
                        Button(
                            enabled = !busy && title.isNotBlank() && (if (groups.isEmpty()) !result.isIndex && selected.isNotEmpty() else chosen.isNotEmpty()),
                            onClick = {
                                try {
                                    val entries = if (groups.isEmpty()) {
                                        listOf(ImportEntry(result.sourceUrl, chapterName(result.title) ?: "Chapter 1", selected.toList()))
                                    } else {
                                        chapters.filter { it.url in chosen }.map { entry ->
                                            ImportEntry(entry.url, entry.name, selected.toList().takeIf { ComicExtractors.canonicalUrl(entry.url) == result.sourceUrl })
                                        }
                                    }
                                    KomoraDownloadWorker.enqueue(context, entries, title, target, group = true, parallelism = parallelism,
                                        coverUrl = result.cover.takeIf { result.isIndex }, coverReferrer = result.resolvedUrl.takeIf { result.isIndex })
                                    queued = "$title · ${entries.size}개 회차를 대기열에 추가했습니다."
                                    comic = null
                                } catch (e: Exception) {
                                    error = e.message ?: failure
                                }
                            },
                        ) { Text("다운로드") }
                    }
                    itemsIndexed(chapters, key = { _, chapter -> chapter.url }) { index, chapter ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = chapter.url in chosen,
                                enabled = !busy,
                                onCheckedChange = { checked -> chosen = if (checked) chosen + chapter.url else chosen - chapter.url },
                            )
                            OutlinedTextField(
                                value = chapter.name,
                                onValueChange = { value -> chapters = chapters.mapIndexed { i, item -> if (i == index) item.copy(name = value) else item } },
                                label = { Text(chapter.title) },
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                            )
                        }
                    }
                    if (!result.isIndex) item { TextButton(onClick = { showPages = !showPages }) { Text(if (showPages) "이미지 목록 접기" else "현재 게시글 이미지 펼치기 (${result.images.size})") } }
                    if (!result.isIndex && showPages) itemsIndexed(result.images, key = { _, image -> image }) { index, image ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = image in selected,
                                enabled = !busy,
                                onCheckedChange = { checked ->
                                    selected = if (checked) selected + image else selected - image
                                },
                            )
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(KMR.strings.komora_page) + " " + (index + 1))
                                var preview by remember(image) { mutableStateOf<ByteArray?>(null) }
                                var requested by remember(image) { mutableStateOf(false) }
                                TextButton(onClick = { requested = !requested }) { Text(if (requested) "미리보기 닫기" else "미리보기") }
                                LaunchedEffect(requested, image) {
                                    if (requested && preview == null) {
                                        try { preview = importer.preview(result, image) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                                    }
                                }
                                if (requested) preview?.let { AsyncImage(model = it, contentDescription = "페이지 ${index + 1}", modifier = Modifier.fillMaxWidth().height(160.dp), contentScale = ContentScale.Fit) }
                            }
                        }
                    }
                }
            }
        }
    }
}
