package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun AtoonGroupEditor(
    work: AtoonLibraryWork,
    aliases: Map<String, String>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, Long?, List<Long>, Map<Long, Boolean>, Map<String, String>) -> Unit,
) {
    var title by remember(work) { mutableStateOf(work.manga.title) }
    var entries by remember(work) { mutableStateOf(work.chapters) }
    var detached by remember(work) { mutableStateOf(emptyMap<Long, Boolean>()) }
    var names by remember(work, aliases) { mutableStateOf(aliases) }
    var cover by remember(work) { mutableStateOf(work.chapters.firstOrNull { it.original?.coverUrl == work.manga.thumbnailUrl }?.chapter?.mangaId ?: work.chapters.firstOrNull()?.chapter?.mangaId) }
    var confirm by remember { mutableStateOf(false) }
    fun detach(id: Long, favorite: Boolean) {
        detached = detached + (id to favorite)
        entries = entries.filterNot { it.chapter.mangaId == id }
        if (cover == id) cover = entries.firstOrNull()?.chapter?.mangaId
    }
    fun save() = onSave(title, cover, entries.map { it.chapter.mangaId }, detached, names.filterKeys { url -> entries.any { it.chapter.url == url } })
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("작품 관리") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("작품 제목") }, enabled = !busy, singleLine = true)
                Text("회차명은 그룹 표시용입니다. 원본과 다운로드 파일명은 변경하지 않습니다.")
                entries.forEachIndexed { index, entry ->
                    val id = entry.chapter.mangaId
                    val url = entry.chapter.url
                    HorizontalDivider()
                    Text("${index + 1}. ${entry.original?.title ?: entry.chapter.name}")
                    OutlinedTextField(
                        value = names[url].orEmpty(),
                        onValueChange = { names = names + (url to it) },
                        label = { Text("표시 회차명") },
                        placeholder = { Text(entry.original?.chapterName ?: entry.chapter.name.ifBlank { work.manga.title }) },
                        singleLine = true, enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row {
                        TextButton(enabled = !busy && index > 0, onClick = { entries = entries.toMutableList().apply { add(index - 1, removeAt(index)) } }) { Text("↑") }
                        TextButton(enabled = !busy && index < entries.lastIndex, onClick = { entries = entries.toMutableList().apply { add(index + 1, removeAt(index)) } }) { Text("↓") }
                        TextButton(enabled = !busy, onClick = { cover = id }) { Text(if (cover == id) "✓ 대표" else "대표") }
                    }
                    Row {
                        TextButton(enabled = !busy, onClick = { detach(id, true) }) { Text("분리") }
                        TextButton(enabled = !busy, onClick = { detach(id, false) }) { Text("제거") }
                    }
                }
                if (detached.isNotEmpty()) {
                    Text("분리/제거 예정 ${detached.size}건")
                    TextButton(enabled = !busy, onClick = { entries = work.chapters; detached = emptyMap(); cover = entries.firstOrNull()?.chapter?.mangaId }) { Text("구성 변경 취소") }
                }
                TextButton(enabled = !busy, onClick = {
                    detached = work.chapters.associate { it.chapter.mangaId to true }
                    entries = emptyList(); cover = null; confirm = true
                }) { Text("전체 병합 해제") }
                if (entries.size < 2) Text("그룹을 해제하고 남은 원본을 서재로 복원합니다.")
            }
        },
        confirmButton = { TextButton(enabled = !busy && title.isNotBlank(), onClick = { if (detached.isNotEmpty()) confirm = true else save() }) { Text(if (busy) "저장 중" else "저장") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("취소") } },
    )
    if (confirm) AlertDialog(
        onDismissRequest = { if (!busy) confirm = false },
        title = { Text("구성 변경 확인") },
        text = { Text("분리는 독립 서재 작품으로 복원하고, 제거는 서재에서 제외합니다. 원본 회차 및 다운로드 파일은 삭제하지 않습니다.") },
        confirmButton = { TextButton(enabled = !busy, onClick = { confirm = false; save() }) { Text("적용") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { confirm = false }) { Text("취소") } },
    )
}
