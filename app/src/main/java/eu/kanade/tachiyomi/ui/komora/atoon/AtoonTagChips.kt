package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun AtoonTagChips(tags: List<String>, preferences: List<AtoonPreference> = emptyList(), onLongClick: (String) -> Unit = {}, onClick: (String) -> Unit) {
    if (tags.isEmpty()) return
    var expanded by remember(tags) { mutableStateOf(false) }
    val shape = RoundedCornerShape(6.dp)
    val preferredNames = remember(preferences) { preferences.filter { it.kind == "tag" }.map { it.name }.toSet() }
    val ordered = remember(tags, preferredNames) { tags.sortedByDescending { AtoonUserData.key(it) in preferredNames } }
    Layout(content = {
        ordered.forEach { tag ->
            val preferred = preferences.firstOrNull { it.kind == "tag" && it.name == AtoonUserData.key(tag) }
            Text(tag, Modifier.clip(shape).background(preferred?.let { Color(it.color).copy(alpha = 0.20f) } ?: MaterialTheme.colorScheme.secondaryContainer)
                .combinedClickable(onClick = { onClick(tag) }, onLongClick = { onLongClick(tag) }).padding(horizontal = 6.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall, color = preferred?.let { Color(it.color) } ?: MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(if (expanded) "접기" else "더보기", Modifier.clip(shape)
            .clickable { expanded = !expanded }.padding(horizontal = 6.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
    }) { measurables, constraints ->
        val gap = 4.dp.roundToPx()
        val maxWidth = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val places = measurables.map { it.measure(loose) }
        val control = places.last()
        val content = places.dropLast(1)
        val rowHeight = places.maxOf { it.height }
        val positions = mutableListOf<Triple<Int, Int, Int>>()
        var row = 0
        var x = 0
        for ((i, item) in content.withIndex()) {
            if (x > 0 && x + item.width > maxWidth) { row++; x = 0 }
            positions.add(Triple(i, x, row))
            x += item.width + gap
        }
        val overflow = row >= 2
        val visible = if (expanded || !overflow) positions.toMutableList() else positions.filter { it.third < 2 }.toMutableList()
        if (overflow) {
            if (!expanded) {
                while (visible.isNotEmpty() && visible.last().third == 1 &&
                    visible.last().second + content[visible.last().first].width + gap + control.width > maxWidth) visible.removeAt(visible.lastIndex)
                val last = visible.lastOrNull()
                val controlX = if (last?.third == 1) last.second + content[last.first].width + gap else 0
                visible.add(Triple(content.size, controlX, 1))
            } else {
                val last = visible.last()
                val nextX = last.second + content[last.first].width + gap
                visible.add(if (nextX + control.width <= maxWidth) Triple(content.size, nextX, last.third) else Triple(content.size, 0, last.third + 1))
            }
        }
        val height = ((visible.maxOfOrNull { it.third } ?: 0) + 1) * (rowHeight + gap) - gap
        layout(maxWidth, height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            visible.forEach { (index, px, line) -> places[index].placeRelative(px, line * (rowHeight + gap)) }
        }
    }
}
