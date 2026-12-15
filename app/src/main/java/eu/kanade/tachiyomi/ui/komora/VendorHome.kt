package eu.kanade.tachiyomi.ui.komora

import androidx.compose.material3.Badge
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.presentation.util.Tab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest

internal object VendorHome {
    val updatesTab: Tab get() = DCtoonRecommendationTab

    @Composable
    fun UpdatesBadge() {
        val context = LocalContext.current.applicationContext
        val count by produceState(initialValue = 0) {
            try {
                DCtoonRecommendations.loadLocal(context)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            DCtoonRecommendations.count.collectLatest { value = it }
        }
        if (count > 0) Badge { Text(count.toString()) }
    }

    @Composable
    fun GlobalDialogs() {
        KomoraDownloadErrors()
    }

    @Composable
    fun DownloadAction(navigator: Navigator) {
        TextButton(onClick = { navigator.push(KomoraDownloadScreen()) }) { Text("Komora") }
    }
}
