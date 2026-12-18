package eu.kanade.tachiyomi.ui.komora.atoon

// KMK -->
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
// KMK <--

internal class AtoonWorkScreen(private val mangaId: Long) : Screen() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val repo = remember { AtoonRepository.get(context) }
        val scope = rememberCoroutineScope()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        // KMK -->
        val translations by AtoonTitleTranslations.titles.collectAsState()
        LaunchedEffect(Unit) { AtoonTitleTranslations.load(context) }
        // KMK <--
        val preferences by AtoonUserData.preferences.collectAsState()
        val users by AtoonUserData.works.collectAsState()
        var work by remember { mutableStateOf<AtoonLibraryWork?>(null) }
        var loading by remember { mutableStateOf(true) }
        var editing by remember { mutableStateOf(false) }
        // KMK -->
        var editingNames by remember { mutableStateOf(false) }
        var workName by remember { mutableStateOf("") }
        var chapterName by remember { mutableStateOf("") }
        // KMK <--
        var migrating by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var aliases by remember { mutableStateOf(emptyMap<String, String>()) }
        var revision by remember { mutableStateOf(0) }
        var error by remember { mutableStateOf<String?>(null) }
        var preview by remember { mutableStateOf<AtoonComic?>(null) }
        var rating by remember { mutableStateOf<AtoonComic?>(null) }
        var preference by remember { mutableStateOf<Pair<String, String>?>(null) }
        LaunchedEffect(mangaId, lifecycle, revision) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    AtoonUserData.load(context)
                    work = AtoonLibraryRepository.work(context, mangaId)
                    work?.let { AtoonUserData.seedWork(context, it.manga) }
                    aliases = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repo.db.aliases(mangaId) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "작품 조회 실패" }
                finally { loading = false }
            }
        }
        if (editing) work?.let { current ->
            AtoonGroupEditor(current, aliases, busy, onDismiss = { if (!busy) editing = false }) { title, cover, order, detached, names ->
                busy = true
                scope.launch {
                    try {
                        val retained = AtoonUserData.editGroup(context, mangaId, title, cover, order, detached, names)
                        editing = false
                        if (retained) revision++ else navigator.pop()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "편집 실패" }
                    finally { busy = false }
                }
            }
        }
        // KMK -->
        if (editingNames) AlertDialog(
            onDismissRequest = { if (!busy) editingNames = false },
            title = { Text(context.stringResource(KMR.strings.komora_sync_custom_names)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = workName, onValueChange = { workName = it }, enabled = !busy,
                        label = { Text(context.stringResource(KMR.strings.komora_sync_custom_title)) }, singleLine = true)
                    OutlinedTextField(value = chapterName, onValueChange = { chapterName = it }, enabled = !busy,
                        label = { Text(context.stringResource(KMR.strings.komora_sync_custom_chapter)) }, singleLine = true)
                    Text(context.stringResource(KMR.strings.komora_sync_custom_reset))
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            AtoonUserData.editStandaloneNames(context, mangaId, workName, chapterName)
                            editingNames = false
                            revision++
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: context.stringResource(KMR.strings.komora_sync_custom_names) }
                        finally { busy = false }
                    }
                }) { Text(context.stringResource(KMR.strings.komora_sync_custom_save)) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { editingNames = false }) { Text(context.stringResource(KMR.strings.komora_sync_initial_cancel)) } },
        )
        // KMK <--
        if (migrating) AlertDialog(
            onDismissRequest = { if (!busy) migrating = false },
            title = { Text("기존 병합 전환") },
            text = { Text("기존 회차 ID와 읽기 기록을 유지하고 원본 소속으로 복원합니다. 원본 누락, 중복 또는 다운로드 폴더가 있으면 전환하지 않습니다.") },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        val groupId = AtoonUserData.migrateLegacy(context, mangaId)
                        migrating = false
                        navigator.replace(AtoonWorkScreen(groupId))
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "전환 실패" }
                    finally { busy = false }
                }
            }) { Text("전환") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { migrating = false }) { Text("취소") } },
        )
        preview?.let { AtoonPreviewDialog(repo, it) { preview = null } }
        preference?.let { (kind, display) -> AtoonPreferenceDialog(kind, display) { preference = null } }
        rating?.let { comic ->
            AlertDialog(onDismissRequest = { rating = null }, title = { Text("회차 별점") }, text = {
                // KMK -->
                AtoonRatingPicker(users[comic.toonId]?.rating) { score ->
                    scope.launch { AtoonUserData.chapterRating(context, comic.toonId, score); rating = null }
                }
                // KMK <--
            }, confirmButton = { TextButton(onClick = { scope.launch { AtoonUserData.chapterRating(context, comic.toonId, null); rating = null } }) { Text("미평가") } },
                dismissButton = { TextButton(onClick = { rating = null }) { Text("취소") } })
        }
        error?.let { message -> AlertDialog(onDismissRequest = { error = null }, title = { Text("Atoon") }, text = { Text(message) }, confirmButton = { TextButton(onClick = { error = null }) { Text("확인") } }) }
        Scaffold(topBar = { AppBar(title = "작품 상세", navigateUp = { navigator.pop() }, actions = {
            val current = work
            if (current != null && AtoonLibraryRepository.isGroup(current.manga)) {
                TextButton(enabled = !busy, onClick = { editing = true }) { Text("작품 관리") }
            } else if (current != null && current.chapters.size > 1) {
                TextButton(enabled = !busy, onClick = { migrating = true }) { Text("구조 전환") }
            } else {
                // KMK -->
                val entry = current?.chapters?.singleOrNull()
                val original = entry?.original
                if (current != null && entry != null && original != null) {
                    TextButton(enabled = !busy, onClick = {
                        workName = current.manga.title.takeIf { it != original.title }.orEmpty()
                        chapterName = aliases[entry.chapter.url].orEmpty()
                        editingNames = true
                    }) { Text(context.stringResource(KMR.strings.komora_sync_custom_names)) }
                }
                // KMK <--
                TextButton(onClick = { navigator.push(MangaScreen(mangaId)) }) { Text("작품 관리") }
            }
        }) }) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val width = (maxWidth * 0.36f).coerceIn(110.dp, 160.dp)
                val current = work
                if (loading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else if (current == null) Text("서재 작품이 없습니다.", Modifier.padding(16.dp))
                else LazyColumn {
                    item {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            // KMK -->
                            val original = current.chapters.singleOrNull()?.original
                            val grouped = AtoonLibraryRepository.isGroup(current.manga) || current.chapters.size > 1
                            if (grouped || original == null || original.title != current.manga.title) {
                                val title = translations.displayTitle(current.manga.url, current.manga.title)
                                Text(title, style = MaterialTheme.typography.headlineSmall)
                            }
                            if (grouped || original == null) {
                                AtoonTitleTranslationButton(current.manga.url, current.manga.title)
                            } else {
                                AtoonTitleTranslationButton(original.toonId, original.title)
                            }
                            // KMK <--
                            FilledTonalButton(
                                onClick = {
                                    val next = current.chapters.firstOrNull { !it.chapter.read } ?: current.chapters.firstOrNull()
                                    next?.let { context.startActivity(ReaderActivity.newIntent(context, current.manga.id, it.chapter.id)) }
                                },
                                enabled = current.chapters.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (current.chapters.any { it.chapter.lastPageRead > 0 || it.chapter.read }) "이어 읽기" else "읽기 시작") }
                        }
                        AtoonRatingControl(current.manga, true)
                        Text("회차 ${current.chapters.size}개 · 읽음 ${current.chapters.count { it.chapter.read }}개",
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall)
                        HorizontalDivider()
                    }
                    items(current.chapters, key = { it.chapter.id }) { entry ->
                        val chapter = entry.chapter
                        val comic = entry.original
                        val open = { context.startActivity(ReaderActivity.newIntent(context, current.manga.id, chapter.id)) }
                        if (comic == null) {
                            TextButton(onClick = open) { Text(aliases[chapter.url]?.takeIf { it.isNotBlank() } ?: chapter.name.takeIf { it.isNotBlank() && it != "1화" } ?: current.manga.title) }
                        } else {
                            val value = users[comic.toonId] ?: entry.user
                            AtoonComicItem(
                                repo = repo, comic = comic, coverWidth = width, preferences = preferences,
                                fullTitle = true,
                                title = aliases[chapter.url]?.takeIf { it.isNotBlank() } ?: comic.chapterName,
                                onOpen = open, onPreview = { preview = comic },
                                onArtist = { navigator.push(AtoonMainScreen("artist", it)) },
                                onTag = { navigator.push(AtoonMainScreen("tag", it)) },
                                onPreference = { kind, display -> preference = kind to display },
                                trailing = { IconButton(onClick = { navigator.push(AtoonOriginalScreen(comic.toonId)) }) { Icon(Icons.Outlined.ErrorOutline, contentDescription = "정보") } },
                                footer = {
                                    TextButton(onClick = { rating = comic }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 2.dp)) {
                                        Text("${AtoonRating.stars(value.rating)} · ${value.reads}회", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text(if (chapter.read) "읽음" else if (chapter.lastPageRead > 0) "읽는 중 · ${chapter.lastPageRead + 1}페이지" else "안 읽음",
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                },
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
