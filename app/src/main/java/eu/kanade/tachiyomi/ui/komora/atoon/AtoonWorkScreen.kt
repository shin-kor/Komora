package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import tachiyomi.presentation.core.components.material.Scaffold

internal class AtoonWorkScreen(private val mangaId: Long) : Screen() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val repo = remember { AtoonRepository.get(context) }
        val scope = rememberCoroutineScope()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val preferences by AtoonUserData.preferences.collectAsState()
        val users by AtoonUserData.works.collectAsState()
        var work by remember { mutableStateOf<AtoonLibraryWork?>(null) }
        var loading by remember { mutableStateOf(true) }
        var editing by remember { mutableStateOf(false) }
        var migrating by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var aliases by remember { mutableStateOf(emptyMap<String, String>()) }
        var revision by remember { mutableStateOf(0) }
        var error by remember { mutableStateOf<String?>(null) }
        var preview by remember { mutableStateOf<AtoonComic?>(null) }
        var info by remember { mutableStateOf<AtoonComic?>(null) }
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
        info?.let { comic ->
            AlertDialog(onDismissRequest = { info = null }, title = { Text(comic.title) }, text = {
                Column {
                    Text(comic.authors.joinToString(", "))
                    Text(listOf(comic.language, comic.category, comic.date).joinToString(" · "))
                    Text(comic.tags.joinToString(", "))
                    Text(comic.detailUrl)
                }
            }, confirmButton = { TextButton(onClick = { info = null }) { Text("닫기") } })
        }
        rating?.let { comic ->
            AlertDialog(onDismissRequest = { rating = null }, title = { Text("회차 별점") }, text = {
                Row { (1..5).forEach { n -> TextButton(onClick = { scope.launch { AtoonUserData.chapterRating(context, comic.toonId, n); rating = null } }) { Text(if (n <= (users[comic.toonId]?.rating ?: 0)) "★" else "☆") } } }
            }, confirmButton = { TextButton(onClick = { scope.launch { AtoonUserData.chapterRating(context, comic.toonId, null); rating = null } }) { Text("미평가") } },
                dismissButton = { TextButton(onClick = { rating = null }) { Text("취소") } })
        }
        error?.let { message -> AlertDialog(onDismissRequest = { error = null }, title = { Text("Atoon") }, text = { Text(message) }, confirmButton = { TextButton(onClick = { error = null }) { Text("확인") } }) }
        Scaffold(topBar = { AppBar(title = work?.manga?.title ?: "작품", navigateUp = { navigator.pop() }, actions = {
            val current = work
            if (current != null && AtoonLibraryRepository.isGroup(current.manga)) {
                TextButton(enabled = !busy, onClick = { editing = true }) { Text("작품 관리") }
            } else if (current != null && current.chapters.size > 1) {
                TextButton(enabled = !busy, onClick = { migrating = true }) { Text("구조 전환") }
            } else {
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
                        Column(Modifier.padding(16.dp)) {
                            Text(current.manga.title, style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
                            Text(current.chapters.flatMap { it.original?.authors.orEmpty() }.distinct().joinToString(", "))
                            AtoonTagChips(current.chapters.flatMap { it.original?.tags.orEmpty() }.distinct(), preferences, onLongClick = { preference = "tag" to it }) { navigator.push(AtoonMainScreen("tag", it)) }
                        }
                        AtoonRatingControl(current.manga, true)
                        Text("전체 ${current.chapters.size}회차", Modifier.padding(16.dp))
                    }
                    items(current.chapters, key = { it.chapter.id }) { entry ->
                        val chapter = entry.chapter
                        val comic = entry.original
                        val open = { context.startActivity(ReaderActivity.newIntent(context, current.manga.id, chapter.id)) }
                        if (comic == null) {
                            TextButton(onClick = open) { Text(chapter.name) }
                        } else {
                            val value = users[comic.toonId] ?: entry.user
                            AtoonComicItem(
                                repo = repo, comic = comic, coverWidth = width, preferences = preferences,
                                title = aliases[chapter.url] ?: chapter.name.takeUnless { it == "1화" } ?: comic.title,
                                onOpen = open, onPreview = { preview = comic },
                                onArtist = { navigator.push(AtoonMainScreen("artist", it)) },
                                onTag = { navigator.push(AtoonMainScreen("tag", it)) },
                                onPreference = { kind, display -> preference = kind to display },
                                trailing = { TextButton(onClick = { navigator.push(AtoonOriginalScreen(comic.toonId)) }) { Text("정보") } },
                                footer = {
                                    TextButton(onClick = { rating = comic }) {
                                        Text("${(1..5).joinToString("") { if (it <= (value.rating ?: 0)) "★" else "☆" }} · 열람 ${value.reads}회")
                                    }
                                    Text(if (chapter.read) "읽음" else if (chapter.lastPageRead > 0) "읽는 중 · ${chapter.lastPageRead + 1}페이지" else "안 읽음")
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
