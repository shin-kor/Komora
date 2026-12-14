package eu.kanade.tachiyomi.ui.komora

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.presentation.core.components.LabeledCheckbox
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal object KomoraDelete {
    suspend fun works(context: Context, mangas: List<Manga>, deleteFiles: Boolean) = withContext(NonCancellable + Dispatchers.IO) {
        KomoraDownloadWorker.exclusive {
            val repository = Injekt.get<MangaRepository>()
            val chapters = Injekt.get<ChapterRepository>()
            for (manga in mangas.distinctBy { it.id }) {
                require(manga.source == 0L)
                val name = KomoraStorage.safeName(manga.url)
                KomoraDownloadWorker.removeTargetJobs(context, name)
                if (deleteFiles) {
                    val root = Injekt.get<StorageManager>().getLocalSourceDirectory() ?: error("저장소를 설정하세요.")
                    val folder = root.findFile(name)
                    if (folder != null) {
                        check(folder.isDirectory && folder.delete()) { "${manga.title}: 로컬 폴더 삭제 실패" }
                        check(root.findFile(name) == null) { "${manga.title}: 폴더가 남아 있습니다." }
                    }
                    val ids = chapters.getChapterByMangaId(manga.id).map { it.id }
                    if (ids.isNotEmpty()) chapters.removeChaptersWithIds(ids)
                }
                check(repository.update(MangaUpdate(id = manga.id, favorite = false))) { "${manga.title}: 서재 삭제 실패" }
            }
        }
    }
}

@Composable
internal fun KomoraDeleteDialog(mangas: List<Manga>, onDismiss: () -> Unit, onConfirm: (Boolean) -> Unit) {
    var files by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("작품 삭제") },
        text = {
            Column {
                Text(if (mangas.size == 1) "${mangas.first().title} 작품을 삭제하시겠습니까?" else "선택한 ${mangas.size}개 작품을 삭제하시겠습니까?")
                LabeledCheckbox(label = "로컬 파일도 삭제하기", checked = files, onCheckedChange = { files = it })
                Text(if (files) "모든 회차 및 이미지 파일이 영구 삭제됩니다." else "서재와 소스 목록에서만 제거합니다. 로컬 파일은 유지됩니다.")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
        confirmButton = { TextButton(onClick = { onConfirm(files) }) { Text("삭제") } },
    )
}

@Composable
internal fun KomoraErrorDialog(message: String, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("작업 오류") }, text = { Text(message) }, confirmButton = { TextButton(onClick = onDismiss) { Text("확인") } })
}
