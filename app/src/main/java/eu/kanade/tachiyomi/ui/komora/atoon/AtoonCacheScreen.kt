package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.components.material.Scaffold

internal class AtoonCacheScreen : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val repo = remember { AtoonRepository.get(context) }
        var rows by remember { mutableStateOf(emptyList<AtoonDatabase.CacheRow>()) }
        var limit by remember { mutableStateOf(repo.limitBytes()) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { rows = repo.stats() }
        Scaffold(topBar = { AppBar(title = "Atoon 캐시 관리", navigateUp = { navigator.pop() }) }) { padding ->
            Column(Modifier.padding(padding).padding(16.dp)) {
                Text("전체: " + rows.sumOf { it.bytes } / (1024 * 1024) + " MB · " + rows.size + "장")
                Text("제한: " + limit / (1024 * 1024 * 1024) + " GB")
                listOf("cover" to "표지", "sample" to "샘플", "reader" to "온라인 읽기").forEach { (kind, label) ->
                    val group = rows.filter { it.kind == kind }
                    Text(label + ": " + group.size + "장 · " + group.sumOf { it.bytes } / (1024 * 1024) + " MB")
                    TextButton(onClick = { scope.launch { repo.clear(kind, emptySet()); rows = repo.stats() } }) { Text("$label 캐시 삭제 (비서재)") }
                }
                Text("서재 작품의 표지와 미리보기는 보호됩니다.")
                run {
                    listOf(1L, 2L, 5L, 10L).forEach { gb ->
                        TextButton(onClick = { scope.launch { repo.setLimit(gb * 1024 * 1024 * 1024, emptySet()); limit = repo.limitBytes(); rows = repo.stats() } }) { Text(gb.toString() + " GB 설정") }
                    }
                }
            }
        }
    }
}
