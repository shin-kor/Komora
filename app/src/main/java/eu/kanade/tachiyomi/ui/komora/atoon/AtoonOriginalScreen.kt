package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.layout.Box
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
import eu.kanade.tachiyomi.ui.manga.MangaScreen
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
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "원본 조회 실패" }
                finally { loading = false }
            }
        }
        fun open(read: Boolean) {
            val original = comic ?: return
            if (busy) return
            busy = true
            scope.launch {
                try {
                    val (manga, chapter) = ensureAtoonChapter(original)
                    if (read) { onDismiss?.invoke(); context.startActivity(ReaderActivity.newIntent(context, manga.id, chapter.id)) }
                    else { onDismiss?.invoke(); navigator.push(MangaScreen(manga.id, fromSource = true)) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "원본 열기 실패" }
                finally { busy = false }
            }
        }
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
                        onOpen = { open(true) }, onPreview = { preview = true },
                        onArtist = { onDismiss?.invoke(); navigator.push(AtoonMainScreen("artist", it)) },
                        onTag = { onDismiss?.invoke(); navigator.push(AtoonMainScreen("tag", it)) },
                        onPreference = { kind, display -> preference = kind to display },
                        footer = { if (owner != null) Text("열람 ${users[toonId]?.reads ?: 0}회 · 별점 ${users[toonId]?.rating?.let(AtoonRating::label) ?: "-"}") },
                    )
                    // KMK -->
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        AtoonTitleTranslationButton(original.toonId, original.title)
                    }
                    // KMK <--
                    TextButton(enabled = !busy, onClick = { open(true) }) { Text("읽기") }
                    TextButton(onClick = { preview = true }) { Text("미리보기") }
                    val parent = owner
                    if (parent != null) TextButton(onClick = { onDismiss?.invoke(); navigator.push(AtoonWorkScreen(parent.id)) }) { Text("소속 작품: ${parent.title}") }
                    else TextButton(enabled = !busy, onClick = { open(false) }) { Text("서재 등록 및 관리") }
                    TextButton(onClick = { onDismiss?.invoke(); navigator.push(WebViewScreen(url = original.detailUrl, initialTitle = original.title)) }) { Text("원본 사이트") }
                    error?.let { Text(it, Modifier.padding(16.dp)) }
                }
            }
        }
    }
