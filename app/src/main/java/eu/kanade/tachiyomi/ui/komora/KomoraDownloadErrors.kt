package eu.kanade.tachiyomi.ui.komora

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.asFlow
import androidx.work.WorkInfo
import androidx.work.WorkManager

@Composable
internal fun KomoraDownloadErrors() {
    val context = LocalContext.current.applicationContext
    val manager = remember { WorkManager.getInstance(context) }
    val flow = remember { manager.getWorkInfosByTagLiveData(KomoraDownloadWorker.TAG).asFlow() }
    val jobs by flow.collectAsState(initial = emptyList())
    val prefs = remember { context.getSharedPreferences("komora_download_errors", 0) }
    var dismissed by remember { mutableStateOf(emptySet<String>()) }
    val latest = jobs.groupBy { info -> info.tags.firstOrNull { it.startsWith("${KomoraDownloadWorker.TAG}:") } }
    val failed = latest.entries.firstNotNullOfOrNull { (tag, attempts) ->
        if (tag == null || attempts.any { !it.state.isFinished } || attempts.any { it.state == WorkInfo.State.SUCCEEDED }) {
            null
        } else {
            attempts.firstOrNull { it.state == WorkInfo.State.FAILED && it.id.toString() !in dismissed && !prefs.getBoolean(it.id.toString(), false) }
        }
    }
    failed?.let { info ->
        val job = info.tags.first { it.startsWith("${KomoraDownloadWorker.TAG}:") }.substringAfter(':')
        fun dismiss() {
            val ids = latest.values.firstOrNull { info in it }.orEmpty().map { it.id.toString() }
            dismissed = dismissed + ids
            prefs.edit().apply { ids.forEach { putBoolean(it, true) } }.apply()
        }
        AlertDialog(
            onDismissRequest = { dismiss() },
            title = { Text("다운로드 오류") },
            text = { Text(info.outputData.getString("error") ?: "다운로드에 실패했습니다.") },
            confirmButton = {
                TextButton(onClick = { dismiss(); KomoraDownloadWorker.resume(context, job) }) { Text("재시도") }
            },
            dismissButton = { TextButton(onClick = { dismiss() }) { Text("닫기") } },
        )
    }
}
