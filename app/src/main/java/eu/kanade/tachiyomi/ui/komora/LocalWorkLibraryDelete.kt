package eu.kanade.tachiyomi.ui.komora

import android.content.Context
import androidx.compose.runtime.Composable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tachiyomi.domain.manga.model.Manga

@Composable
internal fun LocalWorkLibraryDelete(
    context: Context,
    mangas: List<Manga>,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
    onClearSelection: () -> Unit,
    onRemoveRemote: (List<Manga>, Boolean) -> Unit,
    onError: (String) -> Unit,
) {
    KomoraDeleteDialog(mangas, onDismiss) { files ->
        onDismiss()
        onClearSelection()
        scope.launch {
            try {
                KomoraDelete.works(context, mangas.filter(LocalWorkOperations::supports), files)
                val remote = mangas.filterNot(LocalWorkOperations::supports)
                if (remote.isNotEmpty()) onRemoveRemote(remote, files)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e.message ?: "삭제 실패")
            }
        }
    }
}

@Composable
internal fun rememberLocalWorkDeleteError(): (String) -> Unit {
    val error = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    error.value?.let { KomoraErrorDialog(it) { error.value = null } }
    return { error.value = it }
}
