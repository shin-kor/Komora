package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.presentation.core.components.material.Scaffold

internal data class AtoonStoredTag(val namespace: String, val name: String, val display: String, val search: String, val lastSeen: Long)

internal class AtoonTagDatabaseScreen : Screen() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        var rows by remember { mutableStateOf(emptyList<AtoonStoredTag>()) }
        var query by remember { mutableStateOf("") }
        var editing by remember { mutableStateOf<String?>(null) }
        val prefs by AtoonUserData.preferences.collectAsState()
        val preferred = remember(prefs) { prefs.filter { it.kind == "tag" }.associateBy { it.name } }
        LaunchedEffect(Unit) {
            rows = withContext(Dispatchers.IO) { AtoonRepository.get(context).db.allTags() }
            AtoonUserData.load(context)
        }
        val filtered = remember(rows, query, preferred) {
            rows.filter { it.display.contains(query, ignoreCase = true) || it.search.contains(query, ignoreCase = true) }
                .sortedByDescending { AtoonUserData.key(it.display) in preferred }
        }
        Scaffold(topBar = { AppBar(title = "수집된 태그", navigateUp = { navigator.pop() }) }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth().padding(12.dp), label = { Text("로컬 태그 필터") }, singleLine = true)
                Text("전체 ${rows.size}개 · 표시 ${filtered.size}개", modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                LazyColumn(Modifier.weight(1f)) {
                    items(filtered, key = { it.namespace + ":" + it.name }) { tag ->
                        val pref = preferred[AtoonUserData.key(tag.display)]
                        ListItem(headlineContent = { Text(tag.display, color = pref?.let { Color(it.color) } ?: MaterialTheme.colorScheme.onSurface) }, supportingContent = { Text(tag.search) }, trailingContent = { TextButton(onClick = { editing = tag.display }) { Text(if (pref == null) "선호 등록" else "수정") } }, modifier = Modifier.clickable { navigator.push(AtoonMainScreen("tag", tag.display)) })
                    }
                }
            }
        }
        editing?.let { AtoonPreferenceDialog("tag", it) { editing = null } }
    }
}
