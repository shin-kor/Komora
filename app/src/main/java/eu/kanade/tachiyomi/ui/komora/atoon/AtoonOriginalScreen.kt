package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.clickable
import tachiyomi.domain.manga.repository.MangaRepository
import eu.kanade.domain.manga.interactor.UpdateManga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.domain.manga.model.Manga
import tachiyomi.presentation.core.components.material.Scaffold

internal class AtoonOriginalScreen(private val toonId: String) : Screen() {
    @Composable
    override fun Content() = OriginalContent(toonId)
}

@Composable
internal fun AtoonOriginalDialog(comic: AtoonComic, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.88f), shape = MaterialTheme.shapes.large) {
            OriginalContent(comic.toonId, comic, onDismiss)
        }
    }
}

@Composable
private fun OriginalContent(toonId: String, initial: AtoonComic? = null, onDismiss: (() -> Unit)? = null) {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val repo = remember { AtoonRepository.get(context) }
        val scope = rememberCoroutineScope()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val preferences by AtoonUserData.preferences.collectAsState()
        val users by AtoonUserData.works.collectAsState()
        var comic by remember(toonId) { mutableStateOf(initial) }
        var owner by remember { mutableStateOf<Manga?>(null) }
        var membershipReady by remember(toonId) { mutableStateOf(false) }
        var confirmRemove by remember(toonId) { mutableStateOf(false) }
        var loading by remember(toonId) { mutableStateOf(initial == null) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var preview by remember { mutableStateOf(false) }
        var preference by remember { mutableStateOf<Pair<String, String>?>(null) }
        LaunchedEffect(toonId, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    AtoonUserData.load(context)
                    comic = repo.comic(toonId) ?: initial
                    owner = AtoonLibraryRepository.owner(toonId)
                    membershipReady = true
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "원본 조회 실패" }
                finally { loading = false }
            }
        }
        fun open() {
            val original = comic ?: return
            if (busy) return
            busy = true
            scope.launch {
                try {
                    val (manga, chapter) = ensureAtoonChapter(original)
                    onDismiss?.invoke(); context.startActivity(ReaderActivity.newIntent(context, manga.id, chapter.id))
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "원본 열기 실패" }
                finally { busy = false }
            }
        }
        fun changeFavorite(add: Boolean) {
            val original = comic ?: return
            if (busy || !membershipReady) return
            busy = true
            scope.launch {
                try {
                    val current = AtoonLibraryRepository.owner(toonId)
                    if (add && current == null) {
                        val (manga, _) = ensureAtoonChapter(original)
                        Injekt.get<MangaRepository>().setMangaCategories(manga.id, emptyList())
                        check(Injekt.get<UpdateManga>().awaitUpdateFavorite(manga.id, true))
                        AtoonUserData.seedWork(context, manga)
                    } else if (!add && current != null) {
                        val members = AtoonLibraryRepository.chapters(current)
                        if (members.size != 1 || current.url != toonId) {
                            onDismiss?.invoke()
                            navigator.push(AtoonWorkScreen(current.id))
                            return@launch
                        }
                        check(Injekt.get<UpdateManga>().awaitUpdateFavorite(current.id, false))
                    }
                    owner = AtoonLibraryRepository.owner(toonId)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    error = e.message ?: "서재 변경 실패"
                } finally { busy = false }
            }
        }
        if (confirmRemove) AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("서재에서 제거") },
            text = { Text("기존 별점 및 열람 기록은 유지됩니다. 병합된 작품은 작품 관리 화면에서 관리할 수 있습니다.") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; changeFavorite(false) }) { Text("제거") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("취소") } },
        )
        if (preview) comic?.let { AtoonPreviewDialog(repo, it) { preview = false } }
        preference?.let { (kind, display) -> AtoonPreferenceDialog(kind, display) { preference = null } }
        Scaffold(topBar = { AppBar(title = "원본 상세", navigateUp = { if (onDismiss != null) onDismiss() else navigator.pop() }) }) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val width = (maxWidth * 0.36f).coerceIn(110.dp, 160.dp)
                val original = comic
                if (loading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else if (original == null) Text(error ?: "원본 정보가 없습니다.", Modifier.padding(16.dp))
                else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    AtoonComicItem(
                        repo = repo, comic = original, coverWidth = width, preferences = preferences,
                        fullTitle = true,
                        onOpen = { open() }, onPreview = { preview = true },
                        onArtist = { onDismiss?.invoke(); navigator.push(AtoonMainScreen("artist", it)) },
                        onTag = { onDismiss?.invoke(); navigator.push(AtoonMainScreen("tag", it)) },
                        onPreference = { kind, display -> preference = kind to display },
                        trailing = {
                            val added = owner != null
                            IconButton(enabled = membershipReady && !busy, onClick = {
                                if (added) confirmRemove = true else changeFavorite(true)
                            }) {
                                Icon(if (added) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                    contentDescription = if (added) "서재에서 제거" else "서재에 추가",
                                    tint = if (added) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        footer = { if (owner != null) Text("열람 ${users[toonId]?.reads ?: 0}회 · 별점 ${users[toonId]?.rating?.let(AtoonRating::label) ?: "-"}") },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                            Column(Modifier.weight(1f)) {
                                AtoonTitleTranslationButton(original.toonId, original.title, styled = true)
                            }
                            FilledTonalButton(
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                onClick = { onDismiss?.invoke(); navigator.push(WebViewScreen(url = original.detailUrl, initialTitle = original.title)) },
                            ) {
                                Icon(Icons.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("원본 사이트", Modifier.padding(start = 6.dp))
                            }
                        }
                        owner?.let { parent ->
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable { onDismiss?.invoke(); navigator.push(AtoonWorkScreen(parent.id)) },
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                            ) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("소속 작품", style = MaterialTheme.typography.labelSmall)
                                        Text(parent.title, style = MaterialTheme.typography.titleSmall)
                                    }
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                                }
                            }
                        }
                    }
                    error?.let { Text(it, Modifier.padding(16.dp)) }
                }
            }
        }
    }
