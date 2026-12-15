package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import tachiyomi.domain.manga.model.Manga

@Composable
internal fun AtoonMergeDialog(works: List<Manga>, busy: Boolean, onDismiss: () -> Unit, onConfirm: (Long) -> Unit) {
    var target by remember(works) { mutableStateOf(works.first().id) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("대표 작품 선택") },
        text = {
            Column {
                Text("선택 작품을 하나의 그룹으로 묶습니다. 원본 회차 및 다운로드 파일은 유지합니다. 그룹 별점은 미평가이며 열람 횟수는 합산 표시합니다. 기존 병합 작품의 재병합은 다음 단계에서 지원합니다.")
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                    works.forEach { work ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = target == work.id, onClick = { target = work.id }, enabled = !busy)
                            Text(work.title)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = { onConfirm(target) }) { Text(if (busy) "병합 중" else "병합") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("취소") } },
    )
}
