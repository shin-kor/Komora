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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private data class ChapterInspection(val comic: ExtractedComic? = null, val error: String? = null)

private fun suspectedIndex(title: String): Boolean = Regex("전편\\s*정리|링크\\s*(정리|모음)|회차\\s*정리|목차|전체\\s*모음").containsMatchIn(title)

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
        var inspections by remember { mutableStateOf<Map<String, ChapterInspection>>(emptyMap()) }
        var duplicates by remember { mutableStateOf<Set<String>>(emptySet()) }
        var inspecting by remember { mutableStateOf(false) }
        var showUrls by remember { mutableStateOf(false) }
        var scanJob by remember { mutableStateOf<Job?>(null) }
        var scanTotal by remember { mutableStateOf(0) }
        var scanDone by remember { mutableStateOf(0) }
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

        fun eligible(chapter: ComicChapter): Boolean =
            chapter.url !in duplicates && !suspectedIndex(chapter.title) &&
                inspections[chapter.url]?.comic?.images?.size?.let { it in 1..200 } == true

        fun startInspection(result: ExtractedComic, candidates: List<ComicChapter>, destination: String?) {
            scanJob?.cancel()
            inspecting = true
            chosen = emptySet()
            duplicates = emptySet()
            scanDone = 0
            scanTotal = candidates.size
            scanJob = scope.launch {
                try {
                    val stored = withContext(Dispatchers.IO) {
                        if (destination == null) emptySet() else KomoraLibrary.origins(destination)
                            .mapNotNull { runCatching { ComicExtractors.storedOriginIdentity(it) }.getOrNull() }.toSet()
                    }
                    duplicates = candidates.map { it.url }.filter { it in stored }.toSet()
                    scanDone = duplicates.size
                    // Reuse the main page and already inspected pages when switching destination.
                    inspections = inspections + (result.sourceUrl to ChapterInspection(result))
                    val pending = candidates.filter { it.url !in duplicates }
                    coroutineScope {
                        for (batch in pending.chunked(3)) {
                            val tasks = batch.map { chapter ->
                                async {
                                    val cached = inspections[chapter.url]
                                    val inspected = if (cached?.comic != null) cached else try {
                                        ChapterInspection(importer.inspect(chapter.url))
                                    } catch (e: CancellationException) { throw e }
                                    catch (e: Exception) { ChapterInspection(error = e.message ?: "페이지 조회 실패") }
                                    chapter.url to inspected
                                }
                            }
                            for (task in tasks) {
                                val (address, inspected) = task.await()
                                inspections = inspections + (address to inspected)
                                scanDone++
                                val chapter = candidates.first { it.url == address }
                                if (eligible(chapter)) chosen = chosen + address
                            }
                            delay(300)
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "기존 회차 확인 실패" }
                finally { inspecting = false }
            }
        }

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
        BackHandler(busy || inspecting) { if (busy) job?.cancel() else scanJob?.cancel() }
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
                navigateUp = { if (busy) job?.cancel() else if (inspecting) scanJob?.cancel() else navigator.pop() },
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
                            scanJob?.cancel()
                            comic = null
                            error = null
                        },
                        label = { Text(stringResource(KMR.strings.komora_import_url)) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && !inspecting,
                        singleLine = true,
                    )
                    Button(
                        enabled = !busy && !inspecting && url.isNotBlank(),
                        onClick = {
                            busy = true
                            error = null
                            comic = null
                            inspections = emptyMap()
                            duplicates = emptySet()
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
                                    chapters = if (groups.isEmpty()) listOf(ComicChapter(result.sourceUrl, result.title, chapterName(result.title) ?: result.title)) else sortedComicChapters(groups.flatMap { it.chapters }).filterNot { result.isIndex && it.url == result.sourceUrl }
                                    chosen = emptySet()
                                    works = importer.works()
                                    target = initialTarget
                                    showPages = false
                                    selected = result.images.toSet()
                                    comic = result
                                    startInspection(result, chapters, target)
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
                    if (inspecting) {
                        Text("회차 분석: $scanDone / $scanTotal")
                        LinearProgressIndicator(progress = { if (scanTotal == 0) 0f else (scanDone.toFloat() / scanTotal).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = { scanJob?.cancel() }) { Text("분석 중지") }
                    }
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
                        TextButton(enabled = !busy && !inspecting && initialTarget == null, onClick = { showWorks = !showWorks }) {
                            Text(target ?: "신규 작품으로 저장 / 기존 작품 선택")
                        }
                        if (showWorks) {
                            TextButton(enabled = !inspecting, onClick = { target = null; showWorks = false; startInspection(result, chapters, null) }) { Text("신규 작품") }
                            works.forEach { work ->
                                TextButton(enabled = !inspecting, onClick = { target = work; showWorks = false; startInspection(result, chapters, work) }) { Text(work) }
                            }
                        }
                        if (groups.isNotEmpty()) {
                            fun selectGroups(ids: Set<String>) {
                                val previous = chapters.associateBy { it.url }
                                chosenSeries = ids
                                chapters = sortedComicChapters(groups.filter { it.id in ids }.flatMap { it.chapters }).filterNot { result.isIndex && it.url == result.sourceUrl }.map { previous[it.url] ?: it }
                                startInspection(result, chapters, target)
                            }
                            Text("시리즈 선택", style = MaterialTheme.typography.titleMedium)
                            Row {
                                TextButton(enabled = !inspecting, onClick = { selectGroups(groups.map { it.id }.toSet()) }) { Text("전체 시리즈 선택") }
                                TextButton(enabled = !inspecting, onClick = { selectGroups(emptySet()) }) { Text("전체 해제") }
                            }
                            groups.forEach { group ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = group.id in chosenSeries, enabled = !inspecting, onCheckedChange = { checked ->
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
                            Text("회차: " + chosen.size + " / " + chapters.size + " · 기존 " + duplicates.size + "개")
                            Row {
                                TextButton(enabled = !busy && !inspecting, onClick = { chosen = chapters.filter(::eligible).map { it.url }.toSet() }) { Text("신규만 선택") }
                                TextButton(enabled = !busy && !inspecting, onClick = { chosen = emptySet() }) { Text("전체 해제") }
                                TextButton(onClick = { showUrls = !showUrls }) { Text(if (showUrls) "URL 숨기기" else "URL 표시") }
                            }
                        }
                        Button(
                            enabled = !busy && !inspecting && title.isNotBlank() && chosen.isNotEmpty() && (result.sourceUrl !in chosen || selected.isNotEmpty() || inspections[result.sourceUrl]?.comic == null),
                            onClick = {
                                try {
                                    val entries = chapters.filter { it.url in chosen }.map { entry ->
                                        val inspected = inspections[entry.url]?.comic
                                        val pages = if (entry.url == result.sourceUrl) selected.toList() else inspected?.images
                                        ImportEntry(entry.url, entry.name, pages, inspected?.resolvedUrl, inspected?.title, selectedPages = entry.url == result.sourceUrl && pages?.toSet() != result.images.toSet())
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
                        Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = chapter.url in chosen,
                                enabled = !busy && !inspecting && chapter.url !in duplicates,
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
                        val inspected = inspections[chapter.url]
                        val count = inspected?.comic?.images?.size
                        val message = when {
                            chapter.url in duplicates -> "이미 다운로드됨"
                            inspected?.error != null -> "페이지 조회 실패: " + inspected.error
                            count == null -> if (inspecting) "분석 대기" else "미검사"
                            count == 0 -> "이미지 0개"
                            count > 200 -> "이미지 " + count + "개 · 제한 초과"
                            else -> "이미지 " + count + "개" + if (suspectedIndex(chapter.title)) " · 목차 의심" else ""
                        }
                        Text(message, style = MaterialTheme.typography.bodySmall,
                            color = if (chapter.url in duplicates || count == 0 || inspected?.error != null || suspectedIndex(chapter.title)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        if (showUrls) Text(chapter.url, style = MaterialTheme.typography.bodySmall)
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
