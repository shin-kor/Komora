package eu.kanade.tachiyomi.ui.komora

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import tachiyomi.presentation.core.components.material.Scaffold

internal class KomoraOriginScreen(private val work: String, private val chapterFolder: String? = null) : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val uriHandler = LocalUriHandler.current
        var main by remember { mutableStateOf<String?>(null) }
        var chapters by remember { mutableStateOf<List<StoredChapter>>(emptyList()) }
        var status by remember { mutableStateOf("조회 중") }
        LaunchedEffect(work, chapterFolder) {
            try {
                main = if (chapterFolder == null) KomoraLibrary.mainOrigin(work) else null
                chapters = KomoraStorage.chapters(work).filter { chapterFolder == null || it.folder == chapterFolder }
                status = if (main == null && chapters.none { it.origin != null }) "저장된 원본 URL 없음" else ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = e.message ?: "조회 실패" }
        }
        @Composable
        fun Origin(label: String, address: String?) {
            Column {
                Text(label, style = MaterialTheme.typography.titleMedium)
                if (address == null) Text("원본 URL 없음", style = MaterialTheme.typography.bodySmall)
                else {
                    SelectionContainer { Text(address, style = MaterialTheme.typography.bodySmall) }
                    Row {
                        TextButton(onClick = {
                            try { uriHandler.openUri(address) }
                            catch (_: Exception) { Toast.makeText(context, "주소를 열 수 없습니다.", Toast.LENGTH_SHORT).show() }
                        }) { Text("원본 열기") }
                        TextButton(onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Komora URL", address))
                            Toast.makeText(context, "URL 복사 완료", Toast.LENGTH_SHORT).show()
                        }) { Text("URL 복사") }
                    }
                }
                HorizontalDivider()
            }
        }
        Scaffold(topBar = { AppBar(title = if (chapterFolder == null) "작품 원본 URL" else "회차 원본 URL", navigateUp = { navigator.pop() }) }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (status.isNotBlank()) item { Text(status) }
                if (chapterFolder == null) item { Origin("대표 원본 게시글", main) }
                items(chapters, key = { it.folder }) { chapter -> Origin(chapter.title, chapter.origin) }
            }
        }
    }
}
