package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Surface
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.presentation.core.components.material.Scaffold

internal data class AtoonPreference(val kind: String, val name: String, val display: String, val color: Int)
internal data class AtoonWorkUser(val reads: Long = 0, val rating: Int? = null)

internal object AtoonUserData {
    val preferences = MutableStateFlow(emptyList<AtoonPreference>())
    val works = MutableStateFlow(emptyMap<String, AtoonWorkUser>())
    val mangaWorks = MutableStateFlow(emptyMap<Long, AtoonWorkUser>())
    private val lock = Mutex()
    private var loaded = false
    fun key(value: String) = value.trim().lowercase(java.util.Locale.ROOT)
    suspend fun load(context: Context) = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        if (!loaded) {
            val registered = Injekt.get<MangaRepository>().getMangaBySourceId(AtoonSource.ID).filter { it.favorite }
            db.seedMangaUsers(registered.map { it.id to it.url })
            preferences.value = db.preferences()
            works.value = db.userData()
            mangaWorks.value = AtoonLibraryRepository.workStats(db)
            loaded = true
        }
    } }
    suspend fun merge(context: Context, ids: Set<Long>, targetId: Long) = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        // Group aliases use original URLs, so they can be inherited without changing files.
        val inherited = ids.sorted().flatMap { db.aliases(it).entries }.associate { it.key to it.value }
        val groupId = AtoonMergeService.merge(context, db, ids, targetId)
        val members = AtoonLibraryRepository.chapters(Injekt.get<MangaRepository>().getMangaById(groupId)).map { it.url }.toSet()
        db.replaceAliases(groupId, inherited.filterKeys { it in members })
        works.value = db.userData()
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
        groupId
    } }
    suspend fun migrateLegacy(context: Context, id: Long): Long = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        val group = AtoonMergeService.migrateLegacy(context, db, id)
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
        group
    } }
    suspend fun editGroup(context: Context, groupId: Long, title: String, cover: Long?, order: List<Long>, detached: Map<Long, Boolean>, aliases: Map<String, String>): Boolean = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        val retained = AtoonMergeService.edit(groupId, title, cover, order, detached)
        db.replaceAliases(groupId, if (retained) aliases else emptyMap())
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
        retained
    } }
    suspend fun seedWork(context: Context, manga: Manga) = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        if (!AtoonLibraryRepository.isGroup(manga)) db.seedMangaUsers(listOf(manga.id to manga.url))
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
    } }
    suspend fun preference(context: Context, kind: String, display: String, color: Int?) = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        db.setPreference(kind, display, color)
        preferences.value = db.preferences()
    } }
    suspend fun rating(context: Context, id: String, value: Int?) = withContext(Dispatchers.IO) { lock.withLock {
        val manga = Injekt.get<MangaRepository>().getMangaByUrlAndSourceId(id, AtoonSource.ID)
        if (manga?.favorite != true) return@withLock
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        db.setSingleWorkRating(manga.id, id, value)
        works.value = db.userData()
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
    } }
    suspend fun workRating(context: Context, manga: Manga, value: Int?) = withContext(Dispatchers.IO) { lock.withLock {
        val current = Injekt.get<MangaRepository>().getMangaById(manga.id)
        if (!AtoonLibraryRepository.isWork(current) || !current.favorite) return@withLock
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        db.setMangaRating(current.id, current.url, value)
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
    } }
    suspend fun chapterRating(context: Context, id: String, value: Int?) = withContext(Dispatchers.IO) { lock.withLock {
        val owner = AtoonLibraryRepository.owner(id) ?: return@withLock
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        if (!AtoonLibraryRepository.isGroup(owner)) db.seedMangaUsers(listOf(owner.id to owner.url))
        db.setRating(id, value)
        works.value = db.userData()
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
    } }
    suspend fun read(context: Context, id: String) = withContext(Dispatchers.IO) { lock.withLock {
        val manga = AtoonLibraryRepository.owner(id) ?: return@withLock
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        if (!AtoonLibraryRepository.isGroup(manga)) db.seedMangaUsers(listOf(manga.id to manga.url))
        if (AtoonLibraryRepository.isGroup(manga)) db.incrementReads(id) else db.recordRead(manga.id, id)
        works.value = db.userData()
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
    } }
}

@Composable
internal fun AtoonPreferenceDialog(kind: String, display: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by AtoonUserData.preferences.collectAsState()
    val existing = prefs.firstOrNull { it.kind == kind && it.name == AtoonUserData.key(display) }
    val default = if (kind == "artist") 0xFFFFC45DL.toInt() else 0xFF79D7A4L.toInt()
    var hex by remember(kind, display) { mutableStateOf(String.format("%06X", (existing?.color ?: default) and 0xFFFFFF)) }
    val color = hex.removePrefix("#").takeIf { it.length == 6 }?.toLongOrNull(16)?.let { (it or 0xFF000000L).toInt() }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(display) }, text = {
        Column {
            Text(if (kind == "artist") "선호 작가 색상" else "선호 태그 색상")
            OutlinedTextField(value = hex, onValueChange = { hex = it }, label = { Text("색상 HEX (RRGGBB)") }, singleLine = true)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(default, 0xFF82B1FFL.toInt(), 0xFFFF8A80L.toInt(), 0xFFCE93D8L.toInt(), 0xFF80CBC4L.toInt()).distinct().forEach { c ->
                    Box(Modifier.size(32.dp).background(Color(c)).clickable { hex = String.format("%06X", c and 0xFFFFFF) })
                }
            }
        }
    }, confirmButton = {
        TextButton(enabled = color != null, onClick = { scope.launch { AtoonUserData.preference(context, kind, display, color); onDismiss() } }) { Text("저장") }
    }, dismissButton = {
        Row {
            if (existing != null) TextButton(onClick = { scope.launch { AtoonUserData.preference(context, kind, display, null); onDismiss() } }) { Text("선호 해제") }
            TextButton(onClick = onDismiss) { Text("취소") }
        }
    })
}

@Composable
internal fun AtoonRatingControl(manga: Manga, detailed: Boolean = false) {
    if (!AtoonLibraryRepository.isWork(manga) || !manga.favorite) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val values by AtoonUserData.mangaWorks.collectAsState()
    LaunchedEffect(Unit) { AtoonUserData.load(context) }
    val value = values[manga.id] ?: AtoonWorkUser()
    var show by remember(manga.id) { mutableStateOf(false) }
    if (detailed) {
        Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("열람 횟수", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${value.reads}회", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("내 별점", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text((1..5).joinToString("") { if (it <= (value.rating ?: 0)) "★" else "☆" }, modifier = Modifier.clickable { show = true }, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    } else {
        Surface(modifier = Modifier.clickable { show = true }, shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text("${value.reads}회 · ${value.rating?.let { "★$it" } ?: "☆"}", modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (show) AlertDialog(onDismissRequest = { show = false }, title = { Text("별점") }, text = {
        Row { (1..5).forEach { n -> TextButton(onClick = { scope.launch { AtoonUserData.workRating(context, manga, n); show = false } }, contentPadding = PaddingValues(2.dp)) { Text(if (n <= (value.rating ?: 0)) "★" else "☆") } } }
    }, confirmButton = { TextButton(onClick = { scope.launch { AtoonUserData.workRating(context, manga, null); show = false } }) { Text("미평가") } },
        dismissButton = { TextButton(onClick = { show = false }) { Text("취소") } })
}

internal class AtoonPreferencesScreen(private val kind: String) : Screen() {
    @Composable override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val prefs by AtoonUserData.preferences.collectAsState()
        var editing by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) { AtoonUserData.load(context) }
        Scaffold(topBar = { AppBar(title = if (kind == "artist") "선호 작가" else "선호 태그", navigateUp = { navigator.pop() }) }) { padding ->
            LazyColumn(Modifier.padding(padding)) {
                items(prefs.filter { it.kind == kind }, key = { it.name }) { p ->
                    ListItem(headlineContent = { Text(p.display, color = Color(p.color)) }, trailingContent = { TextButton(onClick = { editing = p.display }) { Text("수정") } },
                        modifier = Modifier.clickable { navigator.push(AtoonMainScreen(kind, p.display)) })
                }
                if (prefs.none { it.kind == kind }) item { Text("등록된 항목이 없습니다. 목록에서 길게 눌러 등록하세요.", Modifier.padding(16.dp)) }
            }
        }
        editing?.let { AtoonPreferenceDialog(kind, it) { editing = null } }
    }
}
