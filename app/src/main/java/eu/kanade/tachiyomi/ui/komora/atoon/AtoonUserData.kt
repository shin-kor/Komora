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
    // Explicit entry point for the future sync engine. Capture under the same lock as local edits.
    suspend fun syncSnapshot(context: Context): org.json.JSONObject = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        AtoonSyncSnapshot.capture(context, db)
    } }
    // These entry points remain dormant until the user explicitly connects and reconciles a namespace.
    suspend fun syncInitializeJournal(context: Context, reconciledSnapshot: String, revisions: String) =
        withContext(Dispatchers.IO) { lock.withLock {
            val db = AtoonRepository.get(context).db
            AtoonMergeService.recover(db)
            val current = AtoonSyncJournal.parse(AtoonSyncSnapshot.capture(context, db).toString())
            AtoonSyncJournal.ready(current)
            require(current == AtoonSyncJournal.parse(reconciledSnapshot)) { "최초 통합 이후 서재가 변경되었습니다." }
            db.initSyncState(current.toString(), AtoonSyncJournal.parse(revisions).toString())
        } }

    private suspend fun checkpoint(context: Context, db: AtoonDatabase): AtoonDatabase.SyncState {
        val state = checkNotNull(db.syncState()) { "최초 동기화 통합이 필요합니다." }
        val j = AtoonSyncJournal
        val current = j.parse(AtoonSyncSnapshot.capture(context, db).toString())
        val diff = j.diff(j.parse(state.snapshot), current)
        var revisions = j.parse(state.revisions)
        val outgoing = mutableListOf<String>()
        val at = java.time.Instant.now().toString()
        for ((structure, changes) in listOf(false to diff.data, true to diff.structure)) {
            if (changes.isEmpty()) continue
            val event = j.event(state.writer, state.next + outgoing.size, at, structure, changes, revisions)
            revisions = j.updateRevisions(revisions, event)
            outgoing.add(event.toString())
        }
        db.commitSyncCheckpoint(state, current.toString(), revisions.toString(), outgoing)
        return checkNotNull(db.syncState())
    }

    suspend fun syncCheckpoint(context: Context): List<String> = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        checkpoint(context, db)
        db.pendingSyncEvents()
    } }

    suspend fun syncAcknowledge(context: Context, seq: Long, exactEvent: String) = withContext(Dispatchers.IO) { lock.withLock {
        AtoonRepository.get(context).db.ackSyncEvent(seq, exactEvent)
    } }

    // Transport must validate batch namespace, schema and writer stream ordering before invoking this.
    suspend fun syncApplyStructure(context: Context, payload: String): String = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        val j = AtoonSyncJournal
        val event = j.parse(payload)
        val id = j.str(event, "eventId")
        val writer = j.uuid(id.substringBefore(':'))
        val seq = j.str(event, "seq").toLong()
        require(seq > 0 && id == "$writer:$seq")
        java.time.Instant.parse(j.str(event, "at"))
        db.syncInbox(id)?.let {
            require(j.parse(it) == event) { "동일 이벤트 ID의 내용이 다릅니다." }
            return@withLock "duplicate"
        }
        val state = checkpoint(context, db)
        require(writer != state.writer) { "자체 이벤트는 수신 적용 대상이 아닙니다." }
        val current = j.parse(state.snapshot)
        val revisions = j.parse(state.revisions)
        val target = try { j.planStructure(current, event, revisions) }
        catch (e: IllegalArgumentException) {
            db.syncConflict(id, event.toString(), e.message ?: "invalid or conflicting structure")
            return@withLock "conflict"
        }
        AtoonSyncStructure.apply(db, current, target, event, j.updateRevisions(revisions, event))
        works.value = db.userData()
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
        "applied"
    } }

    // These primitive adapters are called only after the sync engine validates an event.
    // Structural editing of groups and inbox/revision commit is deliberately separate.
    suspend fun syncSetStandaloneMembership(context: Context, comic: AtoonComic, favorite: Boolean): Boolean =
        withContext(Dispatchers.IO) { lock.withLock {
            val id = requireNotNull(AtoonSyncSnapshot.originalId(comic.toonId))
            val db = AtoonRepository.get(context).db
            AtoonMergeService.recover(db)
            val mangas = Injekt.get<MangaRepository>()
            val owners = AtoonLibraryRepository.memberships(mangas.getFavorites())
                .filterKeys { AtoonSyncSnapshot.originalId(it) == id }.values.distinctBy { it.id }
            require(owners.size <= 1) { "동일 원본의 중복 소속을 확인하세요." }
            val owner = owners.singleOrNull()
            if (owner != null) {
                require(!AtoonLibraryRepository.isGroup(owner) &&
                    AtoonLibraryRepository.chapters(owner).size == 1 &&
                    AtoonSyncSnapshot.originalId(owner.url) == id) { "병합 작품은 구조 변경으로 처리해야 합니다." }
            }
            if (!favorite) {
                if (owner != null) check(Injekt.get<eu.kanade.domain.manga.interactor.UpdateManga>().awaitUpdateFavorite(owner.id, false))
            } else if (owner == null) {
                val matches = mangas.getMangaBySourceId(AtoonSource.ID).filter { AtoonSyncSnapshot.originalId(it.url) == id }
                require(matches.size <= 1) { "동일 원본의 로컬 레코드를 확인하세요." }
                val existing = matches.singleOrNull()
                if (existing != null) require(AtoonLibraryRepository.chapters(existing).let { chapters ->
                    chapters.isEmpty() || (chapters.size == 1 && AtoonSyncSnapshot.originalId(chapters.single().url) == id)
                }) { "기존 병합 작품을 확인하세요." }
                val local = if (existing != null) comic.copy(toonId = existing.url) else comic
                if (db.comics(listOf(local.toonId)).isEmpty()) db.putComics(listOf(local))
                val (manga, _) = ensureAtoonChapter(local)
                require(AtoonLibraryRepository.chapters(manga).size == 1) { "기존 병합 작품을 확인하세요." }
                check(Injekt.get<eu.kanade.domain.manga.interactor.UpdateManga>().awaitUpdateFavorite(manga.id, true))
                db.seedMangaUsers(listOf(manga.id to manga.url))
            }
            works.value = db.userData()
            mangaWorks.value = AtoonLibraryRepository.workStats(db)
            true
        } }

    // Independent work/chapter ratings; return false when the required local identity is not yet available.
    suspend fun syncSetRating(context: Context, key: String, value: Int?): Boolean = withContext(Dispatchers.IO) { lock.withLock {
        require(value == null || value in 1..5)
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        val repo = Injekt.get<MangaRepository>()
        val candidates = if (key.startsWith("group:")) {
            repo.getAll().filter(AtoonLibraryRepository::isGroup)
                .filter { "group:" + AtoonSyncSnapshot.groupId(it.url, db) == key }
        } else {
            require(key.matches(Regex("(work|chapter):atoon:[1-9][0-9]*")))
            val id = key.substringAfter(':')
            repo.getMangaBySourceId(AtoonSource.ID).filter { AtoonSyncSnapshot.originalId(it.url) == id }
        }
        require(candidates.size <= 1) { "별점 원본이 중복됩니다." }
        val manga = candidates.singleOrNull() ?: return@withLock false
        if (key.startsWith("chapter:")) db.setRating(manga.url, value)
        else db.setMangaRating(manga.id, manga.url, value)
        works.value = db.userData()
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
        true
    } }

    suspend fun syncSetPreference(context: Context, key: String, display: String, color: String?): Boolean =
        withContext(Dispatchers.IO) { lock.withLock {
            val kind = key.substringBefore(':')
            val label = if (kind == "tag") when {
                display.startsWith("female:", true) -> display.substringAfter(':') + " ♀"
                display.startsWith("male:", true) -> display.substringAfter(':') + " ♂"
                else -> display
            } else display
            require(AtoonSyncSnapshot.preferenceKey(kind, label) == key)
            require(color == null || color.matches(Regex("#[0-9a-fA-F]{6}")))
            val db = AtoonRepository.get(context).db
            AtoonMergeService.recover(db)
            val existing = db.preferences().filter { AtoonSyncSnapshot.preferenceKey(it.kind, it.name) == key }
            require(existing.size <= 1) { "중복 선호 항목을 확인하세요." }
            db.setPreference(kind, existing.singleOrNull()?.display ?: label,
                color?.substring(1)?.toLong(16)?.let { (it or 0xFF000000L).toInt() })
            preferences.value = db.preferences()
            true
        } }

    suspend fun merge(context: Context, ids: Set<Long>, targetId: Long) = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        val groupId = AtoonMergeService.merge(context, db, ids, targetId)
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
        val retained = AtoonMergeService.edit(db, groupId, title, cover, order, detached, aliases)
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

