package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.Context
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.presentation.core.components.material.Scaffold

internal data class AtoonPreference(val kind: String, val name: String, val display: String, val color: Int)
internal data class AtoonWorkUser(val reads: Long = 0, val rating: Double? = null)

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
        withContext(Dispatchers.IO) { lock.withLock { setStandaloneMembership(context, comic, favorite) } }

    private suspend fun setStandaloneMembership(context: Context, comic: AtoonComic, favorite: Boolean, titleOverride: String? = null): Boolean {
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
                val manga = prepareInitialOriginal(context, comic)
                if (titleOverride != null) {
                    require(titleOverride.isNotBlank())
                    Injekt.get<DatabaseHandler>().await(inTransaction = true) {
                        mangasQueries.updateLogicalCollection(titleOverride, manga.thumbnailUrl, manga.id)
                    }
                }
                check(Injekt.get<eu.kanade.domain.manga.interactor.UpdateManga>().awaitUpdateFavorite(manga.id, true))
                db.seedMangaUsers(listOf(manga.id to manga.url))
            }
            works.value = db.userData()
            mangaWorks.value = AtoonLibraryRepository.workStats(db)
            return true
    }

    // Prepare the real native original without favoriting it or downloading pages.
    private suspend fun prepareInitialOriginal(context: Context, comic: AtoonComic): Manga {
        val id = requireNotNull(AtoonSyncSnapshot.originalId(comic.toonId))
        val db = AtoonRepository.get(context).db
        val matches = Injekt.get<MangaRepository>().getMangaBySourceId(AtoonSource.ID)
            .filter { AtoonSyncSnapshot.originalId(it.url) == id }
        require(matches.size <= 1) { "동일 원본의 로컬 레코드를 확인하세요." }
        val existing = matches.singleOrNull()
        if (existing != null) require(AtoonLibraryRepository.chapters(existing).let { chapters ->
            chapters.isEmpty() || (chapters.size == 1 && AtoonSyncSnapshot.originalId(chapters.single().url) == id)
        }) { "기존 병합 작품을 확인하세요." }
        val local = if (existing != null) comic.copy(toonId = existing.url) else comic
        if (db.comics(listOf(local.toonId)).isEmpty()) db.putComics(listOf(local))
        val (manga, _) = ensureAtoonChapter(local)
        require(AtoonLibraryRepository.chapters(manga).size == 1) { "기존 병합 작품을 확인하세요." }
        return manga
    }

    // Independent work/chapter ratings; return false when the required local identity is not yet available.
    suspend fun syncSetRating(context: Context, key: String, value: Double?): Boolean = withContext(Dispatchers.IO) { lock.withLock {
        setSyncRating(context, key, value)
    } }

    private suspend fun setSyncRating(context: Context, key: String, value: Double?): Boolean {
        require(AtoonRating.valid(value))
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
        val manga = candidates.singleOrNull() ?: return false
        if (key.startsWith("chapter:")) db.setRating(manga.url, value)
        else db.setMangaRating(manga.id, manga.url, value)
        works.value = db.userData()
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
        return true
    }

    suspend fun syncSetPreference(context: Context, key: String, display: String, color: String?): Boolean =
        withContext(Dispatchers.IO) { lock.withLock { setSyncPreference(context, key, display, color) } }

    private suspend fun setSyncPreference(context: Context, key: String, display: String, color: String?): Boolean {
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
            return true
    }

    // KMK -->
    suspend fun manualSyncBinding(context: Context): AtoonDatabase.ManualBinding? = withContext(Dispatchers.IO) { lock.withLock {
        AtoonRepository.get(context).db.manualBinding()
    } }

    suspend fun manualSyncReady(context: Context): Boolean = manualSyncBinding(context) != null

    suspend fun enrollManualSync(context: Context, binding: AtoonPreviewPacket.Binding, writer: String, exchange: AtoonInitialPreview.Exchange) =
        withContext(Dispatchers.IO) { lock.withLock {
            val db = AtoonRepository.get(context).db
            AtoonMergeService.recover(db)
            val prefs = context.getSharedPreferences("atoon-sync-initial-import-v1", Context.MODE_PRIVATE)
            check(prefs.getBoolean(binding.namespace, false)) { "최초 통합 적용을 먼저 실행하세요." }
            val current = AtoonSyncJournal.parse(AtoonSyncSnapshot.capture(context, db).toString())
            check(current == exchange.local) { "서재 정보가 변경되었습니다. 다시 비교하세요." }
            val issue = AtoonSettingsJournal.compatibilityIssue(current, exchange.remote, includeSettings = false)
            check(issue == null) { "동기화 기준점 불일치:\n$issue\n양쪽 값을 일치시킨 후 다시 실행하세요." }
            val peer = requireNotNull(exchange.peerWriter)
            require(AtoonSyncFixture.writer(peer) && peer != writer)
            db.initManualSync(AtoonDatabase.ManualBinding(binding.namespace, binding.folder, writer, peer), AtoonSettingsJournal.initialBaseline(current, exchange.remote).toString())
        } }

    private suspend fun manualCheckpoint(context: Context, db: AtoonDatabase, binding: AtoonDatabase.ManualBinding): List<AtoonSyncWire.Batch> {
        val j = AtoonSyncJournal
        val state = checkNotNull(db.syncState())
        check(state.writer == binding.writer)
        // KMK -->
        var baseline = j.parse(state.snapshot)
        val captured = j.parse(AtoonSyncSnapshot.capture(context, db).toString())
        val clocks = j.parse(state.revisions).toMutableMap()
        val events = mutableListOf<String>()
        val seen = db.appliedThrough(binding.peerWriter)
        fun queue(event: JsonObject) {
            AtoonSyncWire.create(binding.namespace, "atko", state.writer, listOf(event))
            events.add(event.toString())
        }
        for (change in j.standaloneChanges(baseline, captured)) {
            val key = j.str(change, "key")
            if (j.str(change.getValue("value").jsonObject, "state") == "standalone") {
                val info = j.section(captured, "original").getValue(key)
                val data = j.objectOf("entity" to j.text("original"), "key" to j.text(key),
                    "op" to j.text("put"), "value" to info)
                queue(j.event(state.writer, state.next + events.size, java.time.Instant.now().toString(), false, listOf(data), JsonObject(emptyMap())))
                baseline = j.setSection(baseline, "original", key, info)
            }
            val event = j.event(state.writer, state.next + events.size, java.time.Instant.now().toString(), true, listOf(change), JsonObject(clocks))
            queue(event)
            j.advanceStructure(clocks, j.path(change), event.getValue("eventId"))
            baseline = j.setStandalone(baseline, key, change.getValue("value").jsonObject)
        }
        val structuralChanges = j.groupChanges(baseline, captured)
        for (structure in j.structureComponents(baseline, captured, structuralChanges)) {
            val planned = j.event(state.writer, state.next + events.size, java.time.Instant.now().toString(), true, structure, JsonObject(clocks))
            val event = if (structure.size == 1 && j.str(structure.single(), "entity") == "group" && j.str(structure.single(), "op") == "put") AtoonSettingsJournal.causalEvent(planned, seen) else planned
            baseline = j.planGroupStructure(baseline, event, JsonObject(clocks))
            queue(event)
            structure.forEach { j.advanceStructure(clocks, j.path(it), event.getValue("eventId")) }
        }
        for (change in j.metadataChanges(baseline, captured)) {
            val path = j.metadataPath(change)
            val at = db.manualEditTime(path) ?: java.time.Instant.now().toString()
            val event = AtoonSettingsJournal.causalEvent(j.event(state.writer, state.next + events.size, AtoonSettingsJournal.causalTime(at, clocks[path]), false, listOf(change), JsonObject(emptyMap())), seen)
            queue(event)
            clocks[path] = AtoonSettingsJournal.clock(event)
            baseline = j.applyMetadata(baseline, change)
        }
        val current = AtoonSettingsJournal.scope(baseline, captured)
        for (change in AtoonSettingsJournal.diff(baseline, current)) {
            val path = j.path(change)
            val at = db.manualEditTime(path) ?: java.time.Instant.ofEpochMilli(System.currentTimeMillis()).toString()
            val event = AtoonSettingsJournal.causalEvent(j.event(state.writer, state.next + events.size, AtoonSettingsJournal.causalTime(at, clocks[path]), false, listOf(change), JsonObject(emptyMap())), seen)
            queue(event)
            clocks[path] = AtoonSettingsJournal.clock(event)
        }
        db.commitSyncCheckpoint(state, AtoonSettingsJournal.replaceSettings(baseline, current).toString(), JsonObject(clocks).toString(), events)
        // KMK <--
        return db.pendingSyncEvents().map {
            AtoonSyncWire.create(binding.namespace, "atko", state.writer, listOf(j.parse(it)))
        }
    }

    // KMK -->
    private fun manualComic(context: Context, id: String, info: JsonObject): AtoonComic {
        fun str(key: String) = info[key]?.jsonPrimitive?.contentOrNull
        fun strings(key: String) = info[key]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        val origin = AtoonSettings.baseUrl(context).toHttpUrl()
        val url = requireNotNull(str("sourceUrl")?.toHttpUrlOrNull())
        val number = id.substringAfter(':')
        require(url.isHttps && url.host == origin.host && url.port == origin.port &&
            Regex("(?<![0-9])" + number + "(?:[.]html)?$").containsMatchIn(url.encodedPath)) {
            "원본 ID 또는 현재 Atoon 도메인 불일치: $id"
        }
        return AtoonComic("${origin.scheme}://${origin.host}:${origin.port}/$number", url.toString(),
            requireNotNull(str("title")), str("thumbnailUrl"), strings("authors"), strings("tags"),
            str("language").orEmpty(), str("category").orEmpty(), "", info["pageCount"]?.jsonPrimitive?.intOrNull)
    }
    // KMK <--

    private suspend fun applyManualEvent(context: Context, db: AtoonDatabase, event: JsonObject, binding: AtoonDatabase.ManualBinding, approvedConflictToken: String?): Boolean {
        val j = AtoonSyncJournal
        val id = j.str(event, "eventId")
        db.syncInbox(id)?.let {
            require(j.parse(it) == event) { "이벤트 ID 충돌" }
            return false
        }
        require(id.substringBefore(':') == binding.peerWriter)
        val state = checkNotNull(db.syncState())
        val baseline = j.parse(state.snapshot)
        // KMK -->
        val captured = j.parse(AtoonSyncSnapshot.capture(context, db).toString())
        val current = AtoonSettingsJournal.scope(baseline, captured)
        check(j.standaloneChanges(baseline, captured).isEmpty() && j.groupChanges(baseline, captured).isEmpty() && j.metadataChanges(baseline, captured).isEmpty() && AtoonSettingsJournal.diff(baseline, current).isEmpty()) {
            "동기화 도중 정보가 변경되었습니다. 다시 실행하세요."
        }
        val clocks = j.parse(state.revisions).toMutableMap()
        val changes = event.getValue("changes").jsonArray.map { it.jsonObject }
        require((event["seen"]?.jsonPrimitive?.content?.toLongOrNull() ?: -1) < state.next) { "상대 변경 이력의 기준 번호가 올바르지 않습니다." }
        var resolution: JsonObject? = null
        fun chooseData(change: JsonObject, path: String): Boolean {
            val prior = clocks[path]
            val localSeq = AtoonSettingsJournal.concurrentLocalSequence(event, prior, state.writer)
            if (localSeq > 0) {
                val local = AtoonSettingsJournal.localChange(baseline, change)
                if (!AtoonSettingsJournal.sameChange(local, change)) {
                    val token = "$id|$path|$prior|$local"
                    if (approvedConflictToken == "$token:defer") return false
                    val keep = approvedConflictToken == "$token:local"
                    if (!keep && approvedConflictToken != "$token:remote") {
                        throw AtoonStructureConflict(id, "data", token, "$path\n모바일: ${AtoonSettingsJournal.describeDataChange(local)}\nPC: ${AtoonSettingsJournal.describeDataChange(change)}", path, localSeq)
                    }
                    var at = AtoonSettingsJournal.causalTime(j.str(event, "at"), prior)
                    at = AtoonSettingsJournal.causalTime(at, AtoonSettingsJournal.clock(event))
                    val chosen = AtoonSettingsJournal.causalEvent(j.event(state.writer, state.next, at, false,
                        listOf(if (keep) local else change), JsonObject(emptyMap())), journalSequence(event))
                    AtoonSyncWire.create(binding.namespace, "atko", state.writer, listOf(chosen))
                    resolution = chosen
                    clocks[path] = AtoonSettingsJournal.clock(chosen)
                    return !keep
                }
            }
            if ("seen" !in event && !AtoonSettingsJournal.newer(event, prior)) return false
            clocks[path] = AtoonSettingsJournal.clock(event)
            return true
        }
        var planningRevisions = JsonObject(clocks)
        if (j.str(event, "kind") == "structure") {
            val expected = event.getValue("expected").jsonObject
            require(changes.none { j.str(it, "entity") == "group" && "retired-merge/${j.str(it, "key")}" in clocks }) { "이미 교체된 그룹의 후속 구조 변경입니다. 수동 정리가 필요합니다." }
            if (expected.any { (path, rev) -> !j.revisionMatches(clocks, path, rev) }) {
                val same = j.equivalent(baseline, changes) && j.equivalent(captured, changes)
                if ("seen" in event && j.canPreferPc(baseline, captured, changes, clocks, state.writer)) {
                    val change = changes.single()
                    val path = j.path(change)
                    val revision = clocks.getValue(path)
                    val seq = revision.jsonPrimitive.content.substringAfter(':').toLong()
                    if (same) {
                        j.addEquivalent(clocks, path, event.getValue("eventId"))
                    } else {
                        val local = AtoonSettingsJournal.localChange(baseline, change)
                        val token = "$id|$path|$revision|$local"
                        if (approvedConflictToken != "$token:defer") {
                            val keep = approvedConflictToken == "$token:local"
                            if (!keep && approvedConflictToken != "$token:remote") {
                                throw AtoonStructureConflict(id, "data", token, "$path\n모바일: ${AtoonSettingsJournal.describeDataChange(local)}\nPC: ${AtoonSettingsJournal.describeDataChange(change)}", path, seq)
                            }
                            val selected = if (keep) local else change
                            val chosen = AtoonSettingsJournal.causalEvent(j.event(state.writer, state.next, java.time.Instant.now().toString(), true,
                                listOf(selected), j.objectOf(path to event.getValue("eventId"))), journalSequence(event))
                            AtoonSyncWire.create(binding.namespace, "atko", state.writer, listOf(chosen))
                            if (keep) {
                                j.advanceStructure(clocks, path, chosen.getValue("eventId"))
                                db.finishManualEvent(state, id, event.toString(), baseline.toString(), JsonObject(clocks).toString(), chosen.toString()) {}
                            } else {
                                val target = j.planGroupStructure(baseline, event, JsonObject(clocks + expected))
                                j.advanceStructure(clocks, path, chosen.getValue("eventId"))
                                AtoonSyncStructure.apply(db, baseline, target, event, JsonObject(clocks), resolution = chosen)
                            }
                            return true
                        }
                    }
                    db.finishManualEvent(state, id, event.toString(), baseline.toString(), JsonObject(clocks).toString()) {}
                    return true
                }
                val localRevision = changes.firstOrNull {
                    !j.revisionMatches(clocks, j.path(it), expected.getValue(j.path(it))) &&
                        clocks[j.path(it)]?.jsonPrimitive?.content?.startsWith("${state.writer}:") == true
                }?.let { clocks[j.path(it)] }?.jsonPrimitive?.content
                val localEvent = localRevision?.takeIf { it.startsWith("${state.writer}:") }?.substringAfter(':')?.toLongOrNull()
                    ?.let(db::syncOutboxEvent)?.let(j::parse)?.takeIf { j.str(it, "eventId") == localRevision }
                val eligible = !same && captured["pending"]?.jsonArray?.isEmpty() == true &&
                    captured["membership"] == baseline["membership"] && captured["group"] == baseline["group"]
                val concurrent = if (eligible && localEvent != null) j.concurrentMergeGroup(baseline, event, localEvent, clocks) else null
                val existing = eligible && localEvent != null && concurrent == null && j.concurrentExistingGroup(baseline, event, localEvent, clocks)
                val claimed = changes.filter { j.str(it, "entity") == "membership" }.map { j.str(it, "key") }.toSet()
                val ownMembers = concurrent?.let { j.section(baseline, "group").getValue(it).jsonObject.getValue("members").jsonArray
                    .map { m -> j.str(m.jsonObject, "originalId") }.toSet() }.orEmpty()
                val released = if (concurrent == null) emptySet() else ownMembers - claimed
                val overlap = concurrent != null && ownMembers != claimed
                val mode = if (same) "equivalent" else if (concurrent != null) (if (overlap) "pc-overlap" else "pc-merge") else if (existing) "pc-existing" else if (j.canPreferPc(baseline, captured, changes, clocks, state.writer)) "pc" else "blocked"
                val token = java.security.MessageDigest.getInstance("SHA-256")
                    .digest("$id|$mode|${state.snapshot}|${state.revisions}".toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                if (approvedConflictToken != token || mode == "blocked") {
                    val details = j.describeConflict(baseline, changes) + (if (concurrent == null) "" else
                        "\n모바일 교체 그룹: $concurrent / " + j.str(j.section(baseline, "group").getValue(concurrent).jsonObject, "title")) +
                        (if (released.isEmpty()) "" else "\n단편으로 복원: " + released.sorted().joinToString(", "))
                    db.syncConflict(id, event.toString(), details)
                    throw AtoonStructureConflict(id, mode, token, details)
                }
                if (same) {
                    changes.forEach { j.addEquivalent(clocks, j.path(it), event.getValue("eventId")) }
                    db.finishManualEvent(state, id, event.toString(), baseline.toString(), JsonObject(clocks).toString()) {}
                    return true
                }
                if (concurrent != null) {
                    val target = j.planConcurrentMerge(baseline, event, concurrent, clocks)
                    clocks["retired-merge/$concurrent"] = clocks.getValue("group/$concurrent")
                    AtoonSyncStructure.apply(db, baseline, target, event, j.updateRevisions(JsonObject(clocks), event))
                    return true
                }
                if (existing) {
                    val target = j.planExistingGroupConflict(baseline, event, checkNotNull(localEvent), clocks)
                    AtoonSyncStructure.apply(db, baseline, target, event, j.updateRevisions(JsonObject(clocks), event))
                    return true
                }
                // Explicit PC preference for exactly one existing group with identical membership.
                // Override only the precondition for planning; commit the incoming PC revision.
                planningRevisions = JsonObject(clocks + expected)
            }
        }
        if (j.str(event, "kind") == "structure" || changes.any { j.str(it, "entity") in listOf("original", "standalone") }) {
            if (j.str(event, "kind") == "structure" && changes.any { j.str(it, "entity") == "group" }) {
                require(captured["pending"]?.jsonArray?.isEmpty() == true &&
                    captured["membership"] == baseline["membership"] && captured["group"] == baseline["group"]) {
                    "로컬 서재 구조 충돌"
                }
                val target = j.planGroupStructure(baseline, event, planningRevisions)
                AtoonSyncStructure.apply(db, baseline, target, event, j.updateRevisions(JsonObject(clocks), event))
                return true
            }
            val change = changes.single()
            val key = j.str(change, "key")
            val entity = j.str(change, "entity")
            if (entity == "original" && j.str(event, "kind") == "data" && j.str(change, "op") == "put") {
                val info = change.getValue("value").jsonObject
                manualComic(context, key, info) // Validate identity before staging.
                val oldMember = j.memberState(baseline, key)
                val currentMember = j.memberState(captured, key)
                val target = if (oldMember == null && currentMember == null) {
                    j.setSection(baseline, "original", key, info)
                } else {
                    val revision = clocks["membership/$key"]?.jsonPrimitive?.contentOrNull
                    val localEvent = revision?.takeIf { it.startsWith("${state.writer}:") }
                        ?.substringAfter(':')?.toLongOrNull()?.let(db::syncOutboxEvent)?.let(j::parse)
                    require(oldMember == "standalone" && currentMember == "standalone" &&
                        j.isLocalStandaloneRegistration(key, state.writer, revision, localEvent)) {
                        "기존 작품 등록 충돌"
                    }
                    // The following membership event still requires equivalent-revision approval.
                    // Preserve the actual local metadata instead of overwriting it.
                    baseline
                }
                db.finishManualEvent(state, id, event.toString(), target.toString(), JsonObject(clocks).toString()) {}
                return true
            }
            if (entity in listOf("original", "standalone") && j.str(event, "kind") == "data" && j.str(change, "op") == "patch") {
                val member = j.memberState(baseline, key)
                require(captured["pending"]?.jsonArray?.isEmpty() == true &&
                    member != null && member == j.memberState(captured, key) &&
                    (entity == "original" || member == "standalone")) { "원본 메타데이터 대상 충돌" }
                val path = j.metadataPath(change)
                if (!chooseData(change, path)) {
                    db.finishManualEvent(state, id, event.toString(), baseline.toString(), JsonObject(clocks).toString(), resolution?.toString()) {}
                    return true
                }
                val updated = j.applyMetadata(captured, change)
                val info = j.section(updated, "original").getValue(key).jsonObject
                val comic = manualComic(context, key, info)
                AtoonSyncMetadata.apply(db, state, event, captured, updated, comic, JsonObject(clocks), resolution)
                return true
            }
            require(entity == "membership" && j.str(event, "kind") == "structure")
            val value = change.getValue("value").jsonObject
            val desired = j.str(value, "state")
            val old = j.memberState(baseline, key)
            require(captured["pending"]?.jsonArray?.isEmpty() == true && j.memberState(captured, key) == old) { "로컬 서재 구조 충돌" }
            val planned = j.planStructure(baseline, event, JsonObject(clocks))
            var target = j.setStandalone(planned, key, value)
            if (desired == "standalone" && old == null) {
                val comic = manualComic(context, key, j.section(baseline, "original").getValue(key).jsonObject)
                val manga = prepareInitialOriginal(context, comic)
                check(!manga.favorite)
                comic.pageCount?.let { AtoonRepository.get(context).rememberPageCount(manga.url, it) }
                // A retained local cache can differ from the wire catalogue. Record its real projection
                // now so the next peer event is not blocked by an immediate metadata echo.
                val cached = db.comics(listOf(manga.url)).single()
                val info = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(
                    "title" to j.text(cached.title), "sourceUrl" to j.text(cached.detailUrl),
                    "authors" to kotlinx.serialization.json.JsonArray(cached.authors.map(j::text)),
                    "tags" to kotlinx.serialization.json.JsonArray(cached.tags.map(j::text)),
                    "language" to j.text(cached.language), "category" to j.text(cached.category),
                )
                cached.coverUrl?.let { info["thumbnailUrl"] = j.text(it) }
                AtoonRepository.get(context).knownPageCount(manga.url)?.let { info["pageCount"] = JsonPrimitive(it) }
                val custom = j.objectOf(
                    "titleOverride" to (manga.title.takeIf { it != cached.title }?.let(j::text) ?: kotlinx.serialization.json.JsonNull),
                    "chapterAlias" to (db.aliases(manga.id)[manga.url]?.let(j::text) ?: kotlinx.serialization.json.JsonNull),
                )
                target = j.setSection(j.setSection(target, "original", key, JsonObject(info)), "standalone", key, custom)
            } else require(desired == "removed" && old == "standalone") { "병합 또는 동시 서재 변경 충돌" }
            AtoonSyncStructure.apply(db, baseline, target, event, j.updateRevisions(JsonObject(clocks), event))
            return true
        }
        // KMK <--
        val settings = AtoonSettingsJournal.entities.associateWith { j.section(current, it).toMutableMap() }
        val actions = mutableListOf<() -> Unit>()
        val repo = Injekt.get<MangaRepository>()
        for (entry in event.getValue("changes").jsonArray) {
            val change = entry.jsonObject
            val entity = j.str(change, "entity")
            val key = j.str(change, "key")
            val path = j.path(change)
            require(entity in AtoonSettingsJournal.entities) { "이 버전에서 지원하지 않는 변경 이벤트입니다." }
            if (!chooseData(change, path)) continue
            val op = j.str(change, "op")
            val value = change["value"]?.jsonObject
            val section = settings.getValue(entity)
            if (entity == "translation") {
                val translated = if (op == "delete") null else AtoonTranslatedTitle(
                    j.str(requireNotNull(value), "original"),
                    j.str(value, "translated"),
                )
                actions.add { db.setTitleTranslation(key, translated) }
                if (translated == null) section.remove(key) else section[key] = requireNotNull(value)
            } else if (entity == "rating") {
                val rating = AtoonRating.parse(value?.get("value"))
                val owner = key.substringAfter(':')
                require(owner in j.section(baseline, if (key.startsWith("group:")) "group" else "membership")) {
                    "최초 통합에 포함되지 않은 별점 대상입니다."
                }
                val candidates = if (key.startsWith("group:")) {
                    repo.getAll().filter(AtoonLibraryRepository::isGroup).filter { AtoonSyncSnapshot.groupId(it.url, db) == owner }
                } else {
                    repo.getMangaBySourceId(AtoonSource.ID).filter { AtoonSyncSnapshot.originalId(it.url) == owner }
                }
                val manga = requireNotNull(candidates.singleOrNull()) { "별점 대상 작품이 없거나 중복됩니다. 서재 구조 동기화가 필요합니다." }
                if (key.startsWith("chapter:")) actions.add { db.setRating(manga.url, rating) }
                else actions.add { db.setMangaRating(manga.id, manga.url, rating) }
                if (rating == null) section.remove(key) else section[key] = j.objectOf("value" to AtoonRating.json(rating))
            } else {
                val kind = key.substringBefore(':')
                val existing = db.preferences().filter { AtoonSyncSnapshot.preferenceKey(it.kind, it.name) == key }
                require(existing.size <= 1) { "선호 항목 키 중복" }
                if (op == "delete") {
                    existing.singleOrNull()?.let { item -> actions.add { db.setPreference(kind, item.display, null) } }
                    section.remove(key)
                } else {
                    val label = AtoonSettingsJournal.label(key, j.str(requireNotNull(value), "displayName"))
                    val display = existing.singleOrNull()?.display ?: label
                    val colorText = j.str(value, "color")
                    val color = (colorText.substring(1).toLong(16) or 0xFF000000L).toInt()
                    actions.add { db.setPreference(kind, display, color) }
                    section[key] = j.objectOf("displayName" to j.text(display), "color" to j.text(colorText.uppercase(java.util.Locale.ROOT)))
                }
            }
        }
        val next = JsonObject(baseline + settings.mapValues { JsonObject(it.value) })
        db.finishManualEvent(state, id, event.toString(), next.toString(), JsonObject(clocks).toString(), resolution?.toString()) {
            actions.forEach { it() }
        }
        return true
    }

    suspend fun manualSync(context: Context, binding: AtoonPreviewPacket.Binding, writer: String, probe: AtoonDriveProbe, approvedConflictToken: String? = null): Triple<Int, Int, Long?> =
        withContext(Dispatchers.IO) { lock.withLock {
            val db = AtoonRepository.get(context).db
            AtoonMergeService.recover(db)
            val registered = checkNotNull(db.manualBinding())
            require(registered.namespace == binding.namespace && registered.folder == binding.folder && registered.writer == writer) {
                "기존 동기화 연결 정보와 일치하지 않습니다."
            }
            AtoonSyncTransportStore(context, binding.namespace, binding.folder, writer).use { transport ->
                val state = checkNotNull(db.syncState())
                db.validateManualHistory(state)
                val appliedBefore = db.appliedThrough(registered.peerWriter)
                transport.validateLocalHistory(db.uploadedThrough(), state.next - 1, registered.peerWriter, appliedBefore)
                val outgoing = manualCheckpoint(context, db, registered)
                transport.queueEvents(outgoing)
                probe.exchangeSync(transport, registered.peerWriter)
                outgoing.forEach { batch ->
                    batch.events.forEach { event -> db.ackSyncEvent(journalSequence(event), event.toString()) }
                }
                var received = 0
                try {
                    var after = db.appliedThrough(registered.peerWriter)
                    while (true) {
                        val page = transport.stagedPage(registered.peerWriter, after)
                        if (page.isEmpty()) break
                        for (event in page) {
                            try {
                                if (applyManualEvent(context, db, event, registered, approvedConflictToken)) received++
                            } catch (conflict: AtoonStructureConflict) {
                                val path = conflict.dataPath
                                if (path == null || !transport.staged().any { AtoonSettingsJournal.supersedes(it, event, path, conflict.localSeq) }) throw conflict
                                if (applyManualEvent(context, db, event, registered, conflict.approvalToken + ":defer")) received++
                            }
                            after = journalSequence(event)
                        }
                    }
                } finally {
                    AtoonTitleTranslations.refresh(db)
                    preferences.value = db.preferences()
                    works.value = db.userData()
                    mangaWorks.value = AtoonLibraryRepository.workStats(db)
                }
                val resolutions = manualCheckpoint(context, db, registered)
                if (resolutions.isNotEmpty()) {
                    transport.queueEvents(resolutions)
                    probe.exchangeSync(transport, registered.peerWriter)
                    resolutions.forEach { batch ->
                        batch.events.forEach { event -> db.ackSyncEvent(journalSequence(event), event.toString()) }
                    }
                }
                val uploaded = db.uploadedThrough()
                val peerApplied = try {
                    probe.exchangeReceipt(transport, registered.peerWriter, db.appliedThrough(registered.peerWriter), uploaded)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: AtoonDriveUnauthorized) {
                    throw e
                } catch (e: Exception) {
                    val detail = if (e is IllegalStateException || e is IllegalArgumentException) e.message.orEmpty() else "연결 또는 응답 오류"
                    throw IllegalStateException("변경 데이터 처리 완료 후 상대 적용 확인 실패. 다시 동기화하세요. $detail", e)
                }
                Triple((outgoing + resolutions).sumOf { it.events.size }, received, peerApplied?.let { uploaded - it })
            }
        } }

    private fun journalSequence(event: JsonObject) = AtoonSyncJournal.str(event, "seq").toLong()
    // KMK <--

    // KMK -->
    // Only a user-approved additive first import; never replay snapshots for continuing sync.
    suspend fun applyInitialPreview(context: Context, namespace: String, approved: AtoonInitialPreview.Exchange, repairBeforeEnrollment: Boolean = false): Int =
        withContext(Dispatchers.IO) { lock.withLock {
            require(AtoonSyncFixture.writer(namespace))
            val prefs = context.getSharedPreferences("atoon-sync-initial-import-v1", Context.MODE_PRIVATE)
            val imported = prefs.getBoolean(namespace, false)
            check(imported == repairBeforeEnrollment) {
                if (imported) "이 운영 폴더의 최초 통합은 이미 완료되었습니다." else "최초 통합 적용을 먼저 실행하세요."
            }
            val repository = AtoonRepository.get(context)
            val db = repository.db
            AtoonMergeService.recover(db)
            check(db.manualBinding() == null && db.syncState() == null) { "기준점 설정 이후에는 일반 동기화를 사용하세요." }
            val current = AtoonSyncJournal.parse(AtoonSyncSnapshot.capture(context, db).toString())
            check(current == approved.local) { "서재가 변경되었습니다. 다시 비교하세요." }
            val remote = approved.remote
            AtoonSyncWire.validatePreview(remote, "atpc")
            val overview = if (repairBeforeEnrollment) AtoonInitialPreview.validateEnrollmentRepair(remote, current) else AtoonInitialPreview.compare(remote, current)
            require(overview.structureConflicts.isEmpty() && overview.pcPending == 0 && overview.androidPending == 0) {
                "구조 충돌 또는 정보 보완 항목을 먼저 해결하세요."
            }
            val j = AtoonSyncJournal
            j.ready(current)
            j.ready(remote)
            val originals = remote.getValue("original").jsonObject
            val memberships = remote.getValue("membership").jsonObject
            val standalone = remote.getValue("standalone").jsonObject
            val groups = remote.getValue("group").jsonObject
            val missing = overview.pcOnly.toSet()
            val newGroups = groups.filterValues { group ->
                group.jsonObject.getValue("members").jsonArray.any { j.str(it.jsonObject, "originalId") in missing }
            }
            newGroups.forEach { (key, group) ->
                require(key !in j.section(current, "group") && group.jsonObject.getValue("members").jsonArray.all {
                    j.str(it.jsonObject, "originalId") in missing
                }) { "기존 작품과 병합 충돌" }
            }
            val origin = AtoonSettings.baseUrl(context).toHttpUrl()
            fun JsonObject.str(key: String) = get(key)?.jsonPrimitive?.contentOrNull
            fun JsonObject.strings(key: String) = get(key)?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            val comics = overview.pcOnly.map { id ->
                val member = memberships.getValue(id).jsonObject
                val custom = standalone[id]?.jsonObject
                require(
                    (member.str("state") == "standalone" && custom != null && (repairBeforeEnrollment || custom.str("chapterAlias") == null)) ||
                        (member.str("state") == "grouped" && member.str("groupId")?.let { it in newGroups } == true),
                ) { "단편 회차 별칭 또는 병합 충돌은 후속 구조 동기화에서 적용합니다." }
                require(custom?.str("titleOverride")?.isNotBlank() != false && custom?.str("chapterAlias")?.isNotBlank() != false)
                val info = originals.getValue(id).jsonObject
                val url = requireNotNull(info.str("sourceUrl")?.toHttpUrlOrNull())
                val number = id.substringAfter(':')
                require(url.isHttps && url.host == origin.host && url.port == origin.port &&
                    Regex("(?<![0-9])" + number + "(?:[.]html)?$").containsMatchIn(url.encodedPath)) {
                    "원본 ID 또는 현재 Atoon 도메인 불일치: $id"
                }
                val toonId = "${origin.scheme}://${origin.host}:${origin.port}/$number"
                AtoonComic(toonId, url.toString(), requireNotNull(info.str("title")), info.str("thumbnailUrl"),
                    info.strings("authors"), info.strings("tags"), info.str("language").orEmpty(), info.str("category").orEmpty(),
                    "", info["pageCount"]?.jsonPrimitive?.intOrNull)
            }
            val localPreferences = current.getValue("preference").jsonObject
            val newPreferences = remote.getValue("preference").jsonObject.filterKeys { !repairBeforeEnrollment && it !in localPreferences }
            // Validate the same key normalization before any favorite is changed.
            newPreferences.forEach { (key, entry) ->
                val display = requireNotNull(entry.jsonObject.str("displayName"))
                val label = if (key.startsWith("tag:")) when {
                    display.startsWith("female:", true) -> display.substringAfter(':') + " ♀"
                    display.startsWith("male:", true) -> display.substringAfter(':') + " ♂"
                    else -> display
                } else display
                require(AtoonSyncSnapshot.preferenceKey(key.substringBefore(':'), label) == key)
            }
            // Each record is retryable; normal local DB APIs preserve existing reading and files.
            // After an interruption, run a new preview to import only still-missing records.
            for (comic in comics) {
                val id = requireNotNull(AtoonSyncSnapshot.originalId(comic.toonId))
                if (memberships.getValue(id).jsonObject.str("state") == "standalone") {
                    check(setStandaloneMembership(context, comic, true, standalone[id]?.jsonObject?.str("titleOverride")))
                } else {
                    val native = prepareInitialOriginal(context, comic)
                    check(!native.favorite) { "로컬 서재가 변경되었습니다." }
                }
                val cached = Injekt.get<MangaRepository>().getMangaBySourceId(AtoonSource.ID)
                    .single { AtoonSyncSnapshot.originalId(it.url) == id }
                if (repairBeforeEnrollment && memberships.getValue(id).jsonObject.str("state") == "standalone") {
                    standalone[id]?.jsonObject?.str("chapterAlias")?.let { alias ->
                        if (db.aliases(cached.id)[cached.url].isNullOrBlank()) db.setAlias(cached.id, cached.url, alias)
                    }
                }
                comic.pageCount?.let { repository.rememberPageCount(cached.url, it) }
            }
            if (newGroups.isNotEmpty()) {
                val before = j.parse(AtoonSyncSnapshot.capture(context, db).toString())
                val groupedIds = missing.filter { memberships.getValue(it).jsonObject.str("state") == "grouped" }
                val target = JsonObject(before + mapOf(
                    "group" to JsonObject(j.section(before, "group") + newGroups),
                    "membership" to JsonObject(j.section(before, "membership") + groupedIds.associateWith { memberships.getValue(it) }),
                ))
                j.validateStructure(target)
                AtoonSyncStructure.apply(db, before, target, JsonObject(emptyMap()), JsonObject(emptyMap()), initial = true)
            }
            val localRatings = current.getValue("rating").jsonObject
            val eligible = current.getValue("membership").jsonObject.keys + overview.pcOnly + current.getValue("group").jsonObject.keys + newGroups.keys
            remote.getValue("rating").jsonObject.forEach { (key, entry) ->
                if (key !in localRatings && key.substringAfter(':') in eligible && (!repairBeforeEnrollment || key.substringAfter(':') in missing)) {
                    check(setSyncRating(context, key, AtoonRating.parse(entry.jsonObject["value"])))
                }
            }
            // KMK -->
            val localTranslations = j.section(current, "translation")
            j.section(remote, "translation").forEach { (key, entry) ->
                if (key !in localTranslations && (!repairBeforeEnrollment || key in missing)) {
                    val value = entry.jsonObject
                    db.setTitleTranslation(key, AtoonTranslatedTitle(j.str(value, "original"), j.str(value, "translated")))
                }
            }
            AtoonTitleTranslations.refresh(db)
            // KMK <--
            newPreferences.forEach { (key, entry) ->
                check(setSyncPreference(context, key, requireNotNull(entry.jsonObject.str("displayName")), entry.jsonObject.str("color")))
            }
            works.value = db.userData()
            mangaWorks.value = AtoonLibraryRepository.workStats(db)
            if (!repairBeforeEnrollment) check(prefs.edit().putBoolean(namespace, true).commit())
            comics.size
        } }
    // KMK <--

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
    // KMK -->
    suspend fun editStandaloneNames(context: Context, mangaId: Long, title: String, alias: String) = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        AtoonSyncMetadata.editNames(db, mangaId, title, alias)
    } }
    // KMK <--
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
    // KMK -->
    suspend fun titleTranslation(context: Context, id: String, value: AtoonTranslatedTitle?) = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        val key = if (id.startsWith(AtoonLibraryRepository.GROUP_PREFIX)) {
            "group:" + AtoonSyncSnapshot.groupId(id, db)
        } else requireNotNull(AtoonSyncSnapshot.originalId(id))
        require(value == null || (value.original.isNotBlank() && value.translated.isNotBlank()))
        db.recordManualEdit(listOf("translation/$key")) { db.setTitleTranslation(key, value) }
        AtoonTitleTranslations.refresh(db)
    } }
    // KMK <--

    suspend fun preference(context: Context, kind: String, display: String, color: Int?) = withContext(Dispatchers.IO) { lock.withLock {
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        val path = "preference/" + AtoonSyncSnapshot.preferenceKey(kind, display)
        db.recordManualEdit(listOf(path)) { db.setPreference(kind, display, color) }
        preferences.value = db.preferences()
    } }
    suspend fun rating(context: Context, id: String, value: Double?) = withContext(Dispatchers.IO) { lock.withLock {
        val manga = Injekt.get<MangaRepository>().getMangaByUrlAndSourceId(id, AtoonSource.ID)
        if (manga?.favorite != true) return@withLock
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        val paths = AtoonSyncSnapshot.originalId(id)?.let { listOf("rating/work:$it", "rating/chapter:$it") }.orEmpty()
        db.recordManualEdit(paths) { db.setSingleWorkRating(manga.id, id, value) }
        works.value = db.userData()
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
    } }
    suspend fun workRating(context: Context, manga: Manga, value: Double?) = withContext(Dispatchers.IO) { lock.withLock {
        val current = Injekt.get<MangaRepository>().getMangaById(manga.id)
        if (!AtoonLibraryRepository.isWork(current) || !current.favorite) return@withLock
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        val key = if (AtoonLibraryRepository.isGroup(current)) "group:" + AtoonSyncSnapshot.groupId(current.url, db)
            else AtoonSyncSnapshot.originalId(current.url)?.let { "work:$it" }
        db.recordManualEdit(listOfNotNull(key?.let { "rating/$it" })) { db.setMangaRating(current.id, current.url, value) }
        mangaWorks.value = AtoonLibraryRepository.workStats(db)
    } }
    suspend fun chapterRating(context: Context, id: String, value: Double?) = withContext(Dispatchers.IO) { lock.withLock {
        val owner = AtoonLibraryRepository.owner(id) ?: return@withLock
        val db = AtoonRepository.get(context).db
        AtoonMergeService.recover(db)
        if (!AtoonLibraryRepository.isGroup(owner)) db.seedMangaUsers(listOf(owner.id to owner.url))
        val path = AtoonSyncSnapshot.originalId(id)?.let { "rating/chapter:$it" }
        db.recordManualEdit(listOfNotNull(path)) { db.setRating(id, value) }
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
                    Text(AtoonRating.stars(value.rating), modifier = Modifier.clickable { show = true }, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    } else {
        Surface(modifier = Modifier.clickable { show = true }, shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text("${value.reads}회 · ${value.rating?.let { "★${AtoonRating.label(it)}" } ?: "☆"}", modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (show) AlertDialog(onDismissRequest = { show = false }, title = { Text("별점") }, text = {
        AtoonRatingPicker(value.rating) { score ->
            scope.launch { AtoonUserData.workRating(context, manga, score); show = false }
        }
    }, confirmButton = { TextButton(onClick = { scope.launch { AtoonUserData.workRating(context, manga, null); show = false } }) { Text("미평가") } },
        dismissButton = { TextButton(onClick = { show = false }) { Text("취소") } })
}

// KMK -->
@Composable
internal fun AtoonRatingPicker(value: Double?, onSelect: (Double) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(AtoonRating.stars(value), style = MaterialTheme.typography.titleLarge)
        for (half in listOf(true, false)) {
            Row(Modifier.fillMaxWidth()) {
                for (n in 1..5) {
                    val score = n - if (half) 0.5 else 0.0
                    TextButton(
                        onClick = { onSelect(score) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(2.dp),
                    ) {
                        Text(
                            AtoonRating.label(score),
                            color = if (score == value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (score == value) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}
// KMK <--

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





