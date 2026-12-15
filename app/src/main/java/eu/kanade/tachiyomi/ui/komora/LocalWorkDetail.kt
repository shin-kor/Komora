package eu.kanade.tachiyomi.ui.komora

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import cafe.adriel.voyager.navigator.Navigator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.domain.manga.model.Manga

@Composable
internal fun rememberLocalWorkDetail(context: Context, manga: Manga, navigator: Navigator, onMove: (Long, Int) -> Unit): VendorDetail {
    val scope = rememberCoroutineScope()
    var deleteWork by remember { mutableStateOf(false) }
    var operationError by remember { mutableStateOf<String?>(null) }
    operationError?.let { KomoraErrorDialog(it) { operationError = null } }
    if (deleteWork) {
        KomoraDeleteDialog(listOf(manga), { deleteWork = false }) { files ->
            deleteWork = false
            scope.launch {
                try {
                    KomoraDelete.works(context, listOf(manga), files)
                    navigator.pop()
                } catch (e: CancellationException) { throw e } catch (e: Exception) { operationError = e.message ?: "삭제 실패" }
            }
        }
    }
    var komoraOrigins by remember(manga.url) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(manga.url, manga.source) {
        komoraOrigins = if (manga.source == 0L) KomoraLibrary.catalogueOrigins(manga.url) else emptyList()
    }


    return VendorDetail(
        onOpenOrigin = if (komoraOrigins.isNotEmpty()) ({ navigator.push(KomoraOriginScreen(manga.url)) }) else null,
        onChapterOrigin = { chapterUrl -> navigator.push(KomoraOriginScreen(manga.url, chapterUrl.substringAfter('/'))) },
        onDelete = { deleteWork = true },
        onMove = onMove,
        onManage = { navigator.push(KomoraManageScreen(manga.url)) },
        onImport = { navigator.push(ComicImportScreen(manga.url, manga.title)) },
    )
}
