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
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal class ComicImportScreen(private val fromLocalSource: Boolean = false) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val importer = remember { UrlComicImporter(Injekt.get<StorageManager>()) }
        var url by remember { mutableStateOf("") }
        var comic by remember { mutableStateOf<ExtractedComic?>(null) }
        var title by remember { mutableStateOf("") }
        var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var saving by remember { mutableStateOf(false) }
        var completed by remember { mutableStateOf(0) }
        var total by remember { mutableStateOf(0) }
        var job by remember { mutableStateOf<Job?>(null) }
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
                            stringResource(KMR.strings.komora_import_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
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
                                    val result = importer.analyze(url)
                                    title = result.title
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
                        Text(stringResource(KMR.strings.komora_source) + ": " + result.source)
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
                        Button(
                            enabled = !busy && title.isNotBlank() && selected.isNotEmpty(),
                            onClick = {
                                busy = true
                                saving = true
                                error = null
                                completed = 0
                                total = selected.size
                                job = scope.launch {
                                    try {
                                        importer.save(result, title, selected.toList()) { done, count ->
                                            completed = done
                                            total = count
                                        }
                                        if (fromLocalSource) {
                                            navigator.pop()
                                        } else {
                                            navigator.replace(BrowseSourceScreen(LocalSource.ID, null))
                                        }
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
