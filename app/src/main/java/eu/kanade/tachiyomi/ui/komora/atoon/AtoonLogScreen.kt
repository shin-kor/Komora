package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.os.Debug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import tachiyomi.presentation.core.components.material.Scaffold

internal class AtoonLogScreen : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val log by AtoonDiagnostics.log.collectAsState()
        val repo = remember { AtoonRepository.get(context) }
        var monitoring by remember { mutableStateOf(false) }
        var report by remember { mutableStateOf("") }
        var peak by remember { mutableStateOf(0L) }
        var samples by remember { mutableStateOf(emptyList<String>()) }
        LaunchedEffect(monitoring) {
            while (monitoring) {
                val snapshot = withContext(Dispatchers.IO) {
                    val info = Debug.MemoryInfo()
                    Debug.getMemoryInfo(info)
                    val runtime = Runtime.getRuntime()
                    val pss = info.totalPss.toLong() / 1024
                    val java = (runtime.totalMemory() - runtime.freeMemory()) / 1048576
                    val native = Debug.getNativeHeapAllocatedSize() / 1048576
                    pss to "프로세스 PSS: $pss MB · Java: $java MB · Native: $native MB\n${repo.performance()}"
                }
                peak = maxOf(peak, snapshot.first)
                report = snapshot.second + "\n최대 PSS: $peak MB"
                samples = (samples + ("${System.currentTimeMillis()},${snapshot.first}")).takeLast(360)
                delay(5000)
            }
        }
        Scaffold(topBar = {
            AppBar(title = "Atoon 로그", navigateUp = { navigator.pop() }, actions = {
                TextButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Atoon log", report + "\nPSS samples (epoch ms, MB)\n" + samples.joinToString("\n") + "\n" + log))
                }) { Text("복사") }
                TextButton(onClick = { AtoonDiagnostics.clear() }) { Text("지우기") }
            })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp)) {
                Text("공유 전 주소 및 개인정보를 확인하세요. 로그는 앱 종료 시 사라질 수 있습니다.")
                TextButton(onClick = { monitoring = !monitoring }) { Text(if (monitoring) "성능 측정 중지" else "성능 측정 시작") }
                if (report.isNotBlank()) Text(report)
                SelectionContainer {
                    Text(log.ifBlank { "기록 없음. 목록을 새로고침하세요." })
                }
            }
        }
    }
}
