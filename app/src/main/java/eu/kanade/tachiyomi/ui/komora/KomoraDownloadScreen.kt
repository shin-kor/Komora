package eu.kanade.tachiyomi.ui.komora

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.asFlow
import androidx.work.WorkInfo
import androidx.work.WorkManager
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.util.Screen
import eu.kanade.presentation.components.AppBar
import tachiyomi.presentation.core.components.material.Scaffold
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import org.json.JSONObject

internal class KomoraDownloadScreen : Screen() {
    @Composable
    override fun Content() {
        val context = LocalContext.current.applicationContext
        val navigator = LocalNavigator.currentOrThrow
        val manager = remember { WorkManager.getInstance(context) }
        val flow = remember { manager.getWorkInfosByTagLiveData(KomoraDownloadWorker.TAG).asFlow() }
        val jobs by flow.collectAsState(initial = emptyList())
        val latest = jobs.groupBy { it.tags.firstOrNull { tag -> tag.startsWith("${KomoraDownloadWorker.TAG}:") } }
            .mapNotNull { (_, group) -> group.firstOrNull { !it.state.isFinished } ?: group.lastOrNull() }
        Scaffold(topBar = { AppBar(title = "다운로드 관리", navigateUp = { navigator.pop() }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                if (latest.isEmpty()) Text("다운로드 없음")
            }
            items(latest, key = { it.id }) { info ->
                val tag = info.tags.firstOrNull { it.startsWith("${KomoraDownloadWorker.TAG}:") }.orEmpty()
                val job = tag.substringAfter(':')
                val data = remember(info) { runCatching { JSONObject(java.io.File(KomoraDownloadWorker.folder(context), "$job.json").readText()) }.getOrNull() }
                Column {
                    Text(data?.optString("title")?.ifBlank { null } ?: data?.optJSONArray("entries")?.optJSONObject(0)?.optString("url") ?: "URL 가져오기")
                    Text(when (info.state) {
                        WorkInfo.State.RUNNING -> "다운로드 중"
                        WorkInfo.State.SUCCEEDED -> "완료"
                        WorkInfo.State.FAILED -> "실패"
                        WorkInfo.State.CANCELLED -> "중지"
                        else -> "대기"
                    })
                    Text(info.progress.getString("status") ?: "${data?.optInt("next") ?: 0}/${data?.optJSONArray("entries")?.length() ?: 0}")
                    val pageTotal = info.progress.getInt("pageTotal", 0)
                    if (pageTotal > 0) LinearProgressIndicator(progress = { (info.progress.getInt("pageDone", 0).toFloat() / pageTotal).coerceIn(0f, 1f) })
                    info.outputData.getString("error")?.let { Text(it) }
                    val failures = data?.optJSONArray("failures")
                    if (failures != null && failures.length() > 0) {
                        Text("실패 회차 " + failures.length() + "개", color = MaterialTheme.colorScheme.error)
                        for (pos in 0 until failures.length()) {
                            val entry = failures.getJSONObject(pos)
                            Row {
                                Column(Modifier.weight(1f)) {
                                    Text(entry.optString("name"))
                                    Text(entry.optString("error"), style = MaterialTheme.typography.bodySmall)
                                }
                                if (info.state.isFinished && data.optBoolean("removed") != true) {
                                    TextButton(onClick = { KomoraDownloadWorker.retryFailures(context, job, entry.optInt("index")) }) { Text("재시도") }
                                }
                            }
                        }
                    }
                    Row {
                        if (!info.state.isFinished) TextButton(onClick = { manager.cancelWorkById(info.id) }) { Text("중지") }
                        if (data?.optBoolean("removed") != true && (info.state == WorkInfo.State.FAILED || info.state == WorkInfo.State.CANCELLED)) {
                            TextButton(onClick = { KomoraDownloadWorker.resume(context, job) }) { Text("재개") }
                        }
                    }
                }
            }
        }
        }
    }
}
