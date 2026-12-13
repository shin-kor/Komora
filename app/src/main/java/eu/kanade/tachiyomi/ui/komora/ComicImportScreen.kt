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
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.compose.AsyncImage
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal class ComicImportScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val importer = remember { UrlComicImporter(Injekt.get<StorageManager>()) }
        var url by remember { mutableStateOf("") }
        var comic by remember { mutableStateOf<ExtractedComic?>(null) }
        var title by remember { mutableStateOf("") }
        var chapters by remember { mutableStateOf<List<ComicChapter>>(emptyList()) }
        var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
        var works by remember { mutableStateOf<List<String>>(emptyList()) }
        var target by remember { mutableStateOf<String?>(null) }
        var showWorks by remember { mutableStateOf(false) }
        var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var saving by remember { mutableStateOf(false) }
        var completed by remember { mutableStateOf(0) }
        var total by remember { mutableStateOf(0) }
        var job by remember { mutableStateOf<Job?>(null) }
        var queueText by remember { mutableStateOf("") }
        var failedUrls by remember { mutableStateOf(emptyList<String>()) }
        var history by remember { mutableStateOf(emptyList<String>()) }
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
        BackHandler(busy) { job?.cancel() }
        Scaffold { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            if (busy) job?.cancel() else navigator.pop()
                        }) { Text(stringResource(KMR.strings.komora_cancel)) }
                        Text(
                            DCtoonSource.NAME,
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                    Text(stringResource(KMR.strings.komora_import_title))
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
                            saving = false
                            error = null
                            comic = null
                            job = scope.launch {
                                try {
                                    total = 0
                                    completed = 0
                                    val result = importer.analyze(url)
                                    title = if (result.chapters.isEmpty()) result.title else seriesTitle(result.title)
                                    chapters = if (result.chapters.isEmpty()) emptyList() else (result.chapters + ComicChapter(result.sourceUrl, result.title, chapterName(result.title) ?: result.title)).distinctBy { it.url }
                                    chosen = chapters.map { it.url }.toSet()
                                    works = importer.works()
                                    target = null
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
                        busy = true
                        saving = false
                        completed = 0
                        total = queue.size
                        failedUrls = queue
                        job = scope.launch {
                            try {
                                for (address in queue) {
                                    try {
                                        val item = importer.analyze(address)
                                        val work = importer.save(item, item.title, item.images, chapterName(item.title) ?: "Chapter 1") { _, _ -> }
                                        KomoraLibrary.register(work, item.title)
                                        history = (listOf("완료: ${item.title}") + history).take(100)
                                        failedUrls = failedUrls - address
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        history = (listOf("실패: $address - ${e.message}") + history).take(100)
                                    }
                                    completed++
                                }
                            } finally {
                                busy = false
                            }
                        }
                    }) { Text("일괄 가져오기 실행") }
                    if (busy && !saving && total > 0) Text("처리 $completed / $total")
                    if (failedUrls.isNotEmpty()) {
                        TextButton(enabled = !busy, onClick = { queueText = failedUrls.joinToString("\n") }) { Text("실패·미완료 URL 다시 선택") }
                    }
                    if (history.isNotEmpty()) Text("DCtoon 이번 실행 가져오기 이력")
                    history.take(10).forEach { Text(it, maxLines = 2) }
                    if (busy && !saving) LinearProgressIndicator(Modifier.fillMaxWidth())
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
                        Text(stringResource(KMR.strings.komora_images) + ": " + selected.size + " / " + result.images.size)
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            label = { Text(stringResource(KMR.strings.komora_work_title)) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                            singleLine = true,
                        )
                        Row {
                            TextButton(enabled = !busy, onClick = { selected = result.images.toSet() }) {
                                Text(stringResource(KMR.strings.komora_select_all))
                            }
                            TextButton(enabled = !busy, onClick = { selected = emptySet() }) {
                                Text(stringResource(KMR.strings.komora_clear_all))
                            }
                        }
                        TextButton(enabled = !busy, onClick = { showWorks = !showWorks }) {
                            Text(target ?: "신규 작품으로 저장 / 기존 작품 선택")
                        }
                        if (showWorks) {
                            TextButton(onClick = { target = null; showWorks = false }) { Text("신규 작품") }
                            works.forEach { work ->
                                TextButton(onClick = { target = work; showWorks = false }) { Text(work) }
                            }
                        }
                        if (chapters.isNotEmpty()) {
                            Text("시리즈: ${chosen.size} / ${chapters.size}")
                            Row {
                                TextButton(enabled = !busy, onClick = { chosen = chapters.map { it.url }.toSet() }) { Text("전체 회차 선택") }
                                TextButton(enabled = !busy, onClick = { chosen = emptySet() }) { Text("전체 해제") }
                            }
                        }
                        Button(
                            enabled = !busy && title.isNotBlank() && (if (chapters.isEmpty()) selected.isNotEmpty() else chosen.isNotEmpty()),
                            onClick = {
                                busy = true
                                saving = true
                                error = null
                                completed = 0
                                total = selected.size
                                job = scope.launch {
                                    try {
                                        var savedWork: String? = null
                                        if (chapters.isEmpty()) {
                                            savedWork = importer.save(result, title, selected.toList(), chapterName(result.title) ?: "Chapter 1", target) { done, count ->
                                                completed = done
                                                total = count
                                            }
                                        } else {
                                            var work = target
                                            val queue = chapters.filter { it.url in chosen }
                                            for ((index, entry) in queue.withIndex()) {
                                                val item = if (entry.url == result.sourceUrl) result else importer.analyze(entry.url)
                                                val pages = if (entry.url == result.sourceUrl) selected.toList() else item.images
                                                work = importer.save(item, title, pages, entry.name, work) { _, _ ->
                                                    completed = index
                                                    total = queue.size
                                                }
                                                savedWork = work
                                                completed = index + 1
                                            }
                                        }
                                        val mangaId = KomoraLibrary.register(checkNotNull(savedWork), title)
                                        navigator.replace(MangaScreen(mangaId))
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = e.message ?: failure
                                    } finally {
                                        busy = false
                                        saving = false
                                    }
                                }
                            },
                        ) { Text(stringResource(KMR.strings.komora_save)) }
                        if (saving) {
                            LinearProgressIndicator(
                                progress = { if (total == 0) 0f else completed.toFloat() / total },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text("$completed / $total")
                            TextButton(onClick = { job?.cancel() }) {
                                Text(stringResource(KMR.strings.komora_cancel_download))
                            }
                        }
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
                    itemsIndexed(result.images, key = { _, image -> image }) { index, image ->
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
                                Text(image.substringBefore('?').substringAfterLast('/'), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}
