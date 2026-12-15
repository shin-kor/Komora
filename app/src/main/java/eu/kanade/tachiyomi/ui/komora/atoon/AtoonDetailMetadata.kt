package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun AtoonDetailAuthors(author: String, onClick: (String) -> Unit) {
    val context = LocalContext.current
        val prefs by AtoonUserData.preferences.collectAsState()
        var editAuthor by remember { mutableStateOf<String?>(null) }
        androidx.compose.runtime.LaunchedEffect(Unit) { AtoonUserData.load(context) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            author.split(",").map(String::trim).filter(String::isNotBlank).forEach { name ->
                val pref = prefs.firstOrNull { it.kind == "artist" && it.name == AtoonUserData.key(name) }
                Text(name, style = MaterialTheme.typography.titleSmall,
                    color = pref?.let { Color(it.color) } ?: MaterialTheme.colorScheme.primary,
                    modifier = Modifier.combinedClickable(onClick = { onClick(name) }, onLongClick = { editAuthor = name }).padding(vertical = 2.dp))
            }
        }
        editAuthor?.let { AtoonPreferenceDialog("artist", it) { editAuthor = null } }

}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun AtoonDetailTags(tags: List<String>, expanded: Boolean, onClick: (String) -> Unit) {
    val context = LocalContext.current
    val preferences by AtoonUserData.preferences.collectAsState()
    val preferred = remember(preferences) { preferences.filter { it.kind == "tag" }.associateBy { it.name } }
    val ordered = remember(tags, preferred) { tags.sortedByDescending { AtoonUserData.key(it) in preferred } }
    var editing by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) { AtoonUserData.load(context) }
    val chip: @Composable (String) -> Unit = { tag ->
        val pref = preferred[AtoonUserData.key(tag)]
        val color = pref?.let { Color(it.color) }
        Text(tag, modifier = Modifier.clip(RoundedCornerShape(8.dp))
            .background(color?.copy(alpha = 0.20f) ?: MaterialTheme.colorScheme.secondaryContainer)
            .combinedClickable(onClick = { onClick(tag) }, onLongClick = { editing = tag })
            .padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            color = color ?: MaterialTheme.colorScheme.onSecondaryContainer)
    }
    if (expanded) {
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ordered.forEach { chip(it) }
        }
    } else {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(ordered) { chip(it) }
        }
    }
    editing?.let { AtoonPreferenceDialog("tag", it) { editing = null } }
}
