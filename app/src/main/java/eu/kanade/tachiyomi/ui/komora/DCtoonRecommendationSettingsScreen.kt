package eu.kanade.tachiyomi.ui.komora

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.components.material.Scaffold

internal class DCtoonRecommendationSettingsScreen(private val onlyId: Long? = null) : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current.applicationContext
        val scope = rememberCoroutineScope()
        var works by remember { mutableStateOf(emptyList<DCtoonSearchWork>()) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(onlyId) {
            try { works = DCtoonRecommendations.works(context).filter { onlyId == null || it.id == onlyId } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "작품 조회 실패" }
        }
        fun update(work: DCtoonSearchWork) {
            DCtoonRecommendations.saveSettings(context, work.id, work.enabled, work.aliases)
            works = works.map { if (it.id == work.id) work else it }
            scope.launch {
                try { DCtoonRecommendations.reconcile(context) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "설정 저장 실패" }
            }
        }
        error?.let { KomoraErrorDialog(it) { error = null } }
        Scaffold(topBar = { AppBar(title = "작품별 탐색 설정", navigateUp = { navigator.pop() }) }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { Text("작품 제목은 기본 검색어입니다. 공백과 정해진 번역 표시를 정리해 비교합니다. 추가 별칭은 직접 등록하세요.") }
                items(works, key = { it.id }) { work ->
                    var input by remember(work.id) { mutableStateOf("") }
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(work.title)
                                Text("기본 검색어: " + DCtoonRecommendations.searchTitle(work.title))
                            }
                            Switch(checked = work.enabled, onCheckedChange = { update(work.copy(enabled = it)) })
                        }
                        if (work.aliases.isEmpty()) Text("등록된 별칭 없음")
                        work.aliases.forEach { alias ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(alias, Modifier.weight(1f))
                                TextButton(onClick = { update(work.copy(aliases = work.aliases - alias)) }) { Text("삭제") }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = input, onValueChange = { input = it }, label = { Text("별칭 직접 입력") },
                                modifier = Modifier.weight(1f), singleLine = true)
                            TextButton(enabled = input.isNotBlank() && (work.aliases + work.title).none {
                                DCtoonRecommendations.normalize(it) == DCtoonRecommendations.normalize(input)
                            }, onClick = { update(work.copy(aliases = work.aliases + input.trim())); input = "" }) { Text("추가") }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
