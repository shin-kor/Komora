package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray

internal class AtoonDatabase(private val context: Context) : SQLiteOpenHelper(context, "komora-atoon.db", null, 14) {
    // KMK -->
    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) db.execSQL("CREATE INDEX IF NOT EXISTS sync_outbox_pending ON sync_outbox(seq) WHERE uploaded=0")
    }
    // KMK <--

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE comic (id TEXT PRIMARY KEY, url TEXT NOT NULL, title TEXT NOT NULL, cover TEXT, authors TEXT NOT NULL, tags TEXT NOT NULL, language TEXT NOT NULL, category TEXT NOT NULL, date TEXT NOT NULL, seen INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE cache (key TEXT PRIMARY KEY, toon_id TEXT NOT NULL, kind TEXT NOT NULL, bytes INTEGER NOT NULL, accessed INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX cache_access ON cache(accessed)")
        createDetailTable(db)
        createTagTable(db)
        createUserTables(db)
        createMangaUserTable(db)
        createMergeJournal(db)
        createGroupAliases(db)
        createSyncIds(db)
        createSyncJournal(db)
        createManualSync(db)
        // KMK -->
        createTranslations(db)
        // KMK <--
    }

    private fun createSyncIds(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_group_identity (local_url TEXT PRIMARY KEY, uuid TEXT NOT NULL UNIQUE)")
    }

    fun syncLegacyGroupId(localUrl: String): String {
        val db = writableDatabase
        db.execSQL("INSERT OR IGNORE INTO sync_group_identity(local_url,uuid) VALUES(?,?)",
            arrayOf(localUrl, java.util.UUID.randomUUID().toString()))
        return db.rawQuery("SELECT uuid FROM sync_group_identity WHERE local_url=?", arrayOf(localUrl)).use {
            check(it.moveToFirst())
            it.getString(0)
        }
    }

    private fun createSyncJournal(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_state (id INTEGER PRIMARY KEY CHECK(id=1), writer TEXT NOT NULL, next_seq INTEGER NOT NULL, snapshot TEXT NOT NULL, revisions TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_outbox (seq INTEGER PRIMARY KEY, event TEXT NOT NULL, uploaded INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_inbox (event_id TEXT PRIMARY KEY, payload TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_conflict (event_id TEXT PRIMARY KEY, payload TEXT NOT NULL, reason TEXT NOT NULL)")
    }

    // KMK -->
    private fun createManualSync(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_manual_binding (id INTEGER PRIMARY KEY CHECK(id=1), ns TEXT NOT NULL, folder TEXT NOT NULL, writer TEXT NOT NULL, peer_writer TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS sync_manual_edit (path TEXT PRIMARY KEY, at TEXT NOT NULL)")
    }

    data class ManualBinding(val namespace: String, val folder: String, val writer: String, val peerWriter: String)

    fun manualBinding(): ManualBinding? = readableDatabase.rawQuery("SELECT ns,folder,writer,peer_writer FROM sync_manual_binding WHERE id=1", null).use {
        if (it.moveToFirst()) ManualBinding(it.getString(0), it.getString(1), it.getString(2), it.getString(3)) else null
    }

    fun initManualSync(binding: ManualBinding, snapshot: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            check(manualBinding() == null && syncState() == null)
            db.execSQL("INSERT INTO sync_manual_binding VALUES(1,?,?,?,?)", arrayOf(binding.namespace, binding.folder, binding.writer, binding.peerWriter))
            initSyncState(snapshot, "{}", binding.writer)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    // Local UI changes and their edit timestamp share a transaction.
    fun recordManualEdit(paths: List<String>, change: () -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            change()
            val at = java.time.Instant.ofEpochMilli(System.currentTimeMillis()).toString()
            paths.forEach { path ->
                db.execSQL("INSERT OR REPLACE INTO sync_manual_edit VALUES(?,?)", arrayOf(path, at))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun manualEditTime(path: String): String? = readableDatabase.rawQuery("SELECT at FROM sync_manual_edit WHERE path=?", arrayOf(path)).use {
        if (it.moveToFirst()) it.getString(0) else null
    }

    // Every supported remote setting lives in this SQLite DB; commit values, inbox and revision together.
    fun finishManualEvent(previous: SyncState, id: String, payload: String, snapshot: String, revisions: String, resolution: String? = null, apply: () -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            check(syncState() == previous && syncInbox(id) == null)
            apply()
            db.insertOrThrow("sync_inbox", null, ContentValues().apply {
                put("event_id", id)
                put("payload", payload)
            })
            if (resolution != null) db.insertOrThrow("sync_outbox", null, ContentValues().apply {
                put("seq", previous.next); put("event", resolution)
            })
            writeSyncState(snapshot, revisions, previous.next + if (resolution == null) 0L else 1L)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun finishInitialStructure(groups: Map<Long, Map<String, String>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            groups.forEach { (id, names) -> replaceAliases(id, names) }
            clearMerge()
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    // KMK <--

    data class SyncState(val writer: String, val next: Long, val snapshot: String, val revisions: String)
    fun syncState(): SyncState? = readableDatabase.rawQuery("SELECT writer,next_seq,snapshot,revisions FROM sync_state WHERE id=1", null).use {
        if (it.moveToFirst()) SyncState(it.getString(0), it.getLong(1), it.getString(2), it.getString(3)) else null
    }
    // Called only after explicit initial reconciliation. Never synthesize fresh timestamps for existing data.
    fun initSyncState(snapshot: String, revisions: String, writer: String = java.util.UUID.randomUUID().toString()) {
        writableDatabase.insertOrThrow("sync_state", null, ContentValues().apply {
            put("id", 1); put("writer", writer); put("next_seq", 1L)
            put("snapshot", snapshot); put("revisions", revisions)
        })
    }
    private fun writeSyncState(snapshot: String, revisions: String, next: Long) {
        check(writableDatabase.update("sync_state", ContentValues().apply {
            put("snapshot", snapshot); put("revisions", revisions); put("next_seq", next)
        }, "id=1", null) == 1)
    }
    fun commitSyncCheckpoint(previous: SyncState, snapshot: String, revisions: String, events: List<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            check(syncState() == previous)
            events.forEachIndexed { index, event ->
                db.insertOrThrow("sync_outbox", null, ContentValues().apply {
                    put("seq", previous.next + index); put("event", event)
                })
            }
            writeSyncState(snapshot, revisions, previous.next + events.size)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    // KMK -->
    fun syncOutboxEvent(seq: Long): String? = readableDatabase.rawQuery("SELECT event FROM sync_outbox WHERE seq=?", arrayOf(seq.toString())).use {
        if (it.moveToFirst()) it.getString(0) else null
    }
    // KMK <--
    fun pendingSyncEvents(): List<String> = readableDatabase.rawQuery("SELECT event FROM sync_outbox WHERE uploaded=0 ORDER BY seq", null).use {
        buildList { while (it.moveToNext()) add(it.getString(0)) }
    }
    fun ackSyncEvent(seq: Long, exactEvent: String) {
        check(writableDatabase.update("sync_outbox", ContentValues().apply { put("uploaded", 1) },
            "seq=? AND event=?", arrayOf(seq.toString(), exactEvent)) == 1)
    }
    fun syncInbox(id: String): String? = readableDatabase.rawQuery("SELECT payload FROM sync_inbox WHERE event_id=?", arrayOf(id)).use {
        if (it.moveToFirst()) it.getString(0) else null
    }
    // KMK -->
    fun uploadedThrough(): Long = readableDatabase.rawQuery(
        "SELECT COALESCE((SELECT MIN(seq)-1 FROM sync_outbox WHERE uploaded=0),(SELECT MAX(seq) FROM sync_outbox),0)",
        null,
    ).use {
        check(it.moveToFirst())
        it.getLong(0)
    }

    fun validateManualHistory(state: SyncState) {
        readableDatabase.rawQuery("SELECT COUNT(*),COALESCE(MIN(seq),0),COALESCE(MAX(seq),0) FROM sync_outbox", null).use {
            check(it.moveToFirst())
            val count = it.getLong(0)
            val first = it.getLong(1)
            val last = it.getLong(2)
            check(state.next > 0 && last == state.next - 1 && count == last && (count == 0L || first == 1L)) {
                "로컬 송신 이력이 연속적이지 않습니다. 동기화를 중단합니다. DB 백업 상태를 확인하세요."
            }
        }
    }

    fun appliedThrough(peer: String): Long {
        val prefix = "$peer:"
        return readableDatabase.rawQuery(
            "SELECT COUNT(*),COALESCE(MIN(CAST(substr(event_id,?) AS INTEGER)),0),COALESCE(MAX(CAST(substr(event_id,?) AS INTEGER)),0) FROM sync_inbox WHERE event_id >= ? AND event_id < ?",
            arrayOf((prefix.length + 1).toString(), (prefix.length + 1).toString(), prefix, "$peer;"),
        ).use {
            check(it.moveToFirst())
            val count = it.getLong(0)
            val first = it.getLong(1)
            val last = it.getLong(2)
            check(count == last && (count == 0L || first == 1L)) {
                "로컬 적용 이력이 연속적이지 않습니다. 동기화를 중단합니다. DB 백업 상태를 확인하세요."
            }
            last
        }
    }
    // KMK <--

    fun syncConflict(id: String, event: String, reason: String) {
        writableDatabase.insertWithOnConflict("sync_conflict", null, ContentValues().apply {
            put("event_id", id); put("payload", event); put("reason", reason)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }
    fun syncLocalGroupUrl(uuid: String): String? = readableDatabase.rawQuery("SELECT local_url FROM sync_group_identity WHERE uuid=?", arrayOf(uuid)).use {
        if (it.moveToFirst()) it.getString(0) else null
    }

    // Common DB commit is replayable from merge_journal; finish aliases, revision, inbox together.
    fun finishSyncStructure(eventId: String, event: String, snapshot: String, revisions: String,
        groups: Map<Long, Map<String, String>>, retired: List<Long>, resolution: String? = null) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val state = checkNotNull(syncState())
            groups.forEach { (id, names) -> replaceAliases(id, names) }
            retired.filter { it !in groups }.forEach { db.delete("group_alias", "group_id=?", arrayOf(it.toString())) }
            db.insertOrThrow("sync_inbox", null, ContentValues().apply { put("event_id", eventId); put("payload", event) })
            if (resolution != null) db.insertOrThrow("sync_outbox", null, ContentValues().apply {
                put("seq", state.next); put("event", resolution)
            })
            writeSyncState(snapshot, revisions, state.next + if (resolution == null) 0L else 1L)
            clearMerge()
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun createDetailTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS work_detail (toon_id TEXT PRIMARY KEY, payload TEXT NOT NULL, updated INTEGER NOT NULL)")
    }

    private fun createTagTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS tag (namespace TEXT NOT NULL, name TEXT NOT NULL COLLATE NOCASE, display_name TEXT NOT NULL, search_value TEXT NOT NULL, last_seen INTEGER NOT NULL, PRIMARY KEY(namespace,name))")
        db.execSQL("CREATE INDEX IF NOT EXISTS tag_name ON tag(name COLLATE NOCASE)")
    }

    // KMK -->
    private fun createTranslations(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS title_translation (sync_key TEXT PRIMARY KEY, original TEXT NOT NULL, translated TEXT NOT NULL)")
        // Migrate the old local-only preferences once, inside SQLite's schema transaction.
        context.getSharedPreferences("atoon_title_translation", Context.MODE_PRIVATE).all.forEach { (name, raw) ->
            if (!name.startsWith("title:") || raw !is String) return@forEach
            val id = name.removePrefix("title:")
            val value = runCatching {
                val json = org.json.JSONObject(raw)
                AtoonTranslatedTitle(json.getString("original"), json.getString("translated"))
            }.getOrNull() ?: return@forEach
            if (value.original.isBlank() || value.translated.isBlank()) return@forEach
            val key = AtoonSyncSnapshot.originalId(id) ?: if (id.startsWith(AtoonLibraryRepository.GROUP_PREFIX)) {
                val suffix = id.removePrefix(AtoonLibraryRepository.GROUP_PREFIX)
                if (suffix.matches(Regex("legacy-[0-9]+"))) {
                    db.execSQL("INSERT OR IGNORE INTO sync_group_identity(local_url,uuid) VALUES(?,?)", arrayOf(id, java.util.UUID.randomUUID().toString()))
                    db.rawQuery("SELECT uuid FROM sync_group_identity WHERE local_url=?", arrayOf(id)).use {
                        check(it.moveToFirst())
                        "group:" + it.getString(0)
                    }
                } else {
                    runCatching { "group:" + AtoonSyncJournal.uuid(suffix) }.getOrNull()
                }
            } else null
            if (key != null) db.execSQL("INSERT OR IGNORE INTO title_translation VALUES(?,?,?)", arrayOf(key, value.original, value.translated))
        }
    }

    fun titleTranslations(): Map<String, AtoonTranslatedTitle> =
        readableDatabase.rawQuery("SELECT sync_key,original,translated FROM title_translation", null).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) put(cursor.getString(0), AtoonTranslatedTitle(cursor.getString(1), cursor.getString(2)))
            }
        }

    fun legacyTitleKeys(): Map<String, String> =
        readableDatabase.rawQuery("SELECT local_url,uuid FROM sync_group_identity", null).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), "group:" + cursor.getString(1)) }
        }

    fun setTitleTranslation(key: String, value: AtoonTranslatedTitle?) {
        if (value == null) writableDatabase.delete("title_translation", "sync_key=?", arrayOf(key))
        else writableDatabase.execSQL("INSERT OR REPLACE INTO title_translation VALUES(?,?,?)", arrayOf(key, value.original, value.translated))
    }
    // KMK <--

    private fun createUserTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS artist (name TEXT PRIMARY KEY, display_name TEXT NOT NULL, last_seen INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS preference (kind TEXT NOT NULL, name TEXT NOT NULL, display_name TEXT NOT NULL, color INTEGER NOT NULL, PRIMARY KEY(kind,name))")
        db.execSQL("CREATE TABLE IF NOT EXISTS comic_user (toon_id TEXT PRIMARY KEY, read_count INTEGER NOT NULL DEFAULT 0, rating REAL CHECK(rating BETWEEN 0.5 AND 5 AND rating*2=CAST(rating*2 AS INTEGER)))")
    }

    private fun createMangaUserTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS manga_user (manga_id INTEGER PRIMARY KEY, read_count INTEGER NOT NULL DEFAULT 0, rating REAL CHECK(rating BETWEEN 0.5 AND 5 AND rating*2=CAST(rating*2 AS INTEGER)))")
    }


    private fun createGroupAliases(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS group_alias (group_id INTEGER NOT NULL, toon_id TEXT NOT NULL, name TEXT NOT NULL, PRIMARY KEY(group_id,toon_id))")
    }

    fun aliases(groupId: Long): Map<String, String> = readableDatabase.rawQuery(
        "SELECT toon_id,name FROM group_alias WHERE group_id=?", arrayOf(groupId.toString()),
    ).use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) } }

    fun setAlias(groupId: Long, toonId: String, name: String) {
        val db = writableDatabase
        if (name.isBlank()) db.delete("group_alias", "group_id=? AND toon_id=?", arrayOf(groupId.toString(), toonId))
        else db.insertWithOnConflict("group_alias", null, ContentValues().apply {
            put("group_id", groupId); put("toon_id", toonId); put("name", name.trim())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // Replace the entire display-name set atomically, including removals.
    fun replaceAliases(groupId: Long, names: Map<String, String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("group_alias", "group_id=?", arrayOf(groupId.toString()))
            names.forEach { (url, name) -> setAlias(groupId, url, name) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // The common database has committed: replay aliases and cleanup in one local transaction.
    fun finishAliasOperation(groupId: Long, names: Map<String, String>, retired: List<Long>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            replaceAliases(groupId, names)
            retired.filter { it != groupId }.forEach { id ->
                db.delete("group_alias", "group_id=?", arrayOf(id.toString()))
            }
            clearMerge()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun seedGroupRating(groupId: Long, legacyId: Long) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO manga_user(manga_id,read_count,rating) SELECT ?,0,rating FROM manga_user WHERE manga_id=?", arrayOf(groupId, legacyId))
    }

    private fun createMergeJournal(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS merge_journal (id INTEGER PRIMARY KEY CHECK(id=1), payload TEXT NOT NULL)")
    }

    fun pendingMerge(): String? = readableDatabase.rawQuery("SELECT payload FROM merge_journal WHERE id=1", null).use {
        if (it.moveToFirst()) it.getString(0) else null
    }

    fun prepareMerge(payload: String) {
        check(pendingMerge() == null) { "기존 병합 복구가 필요합니다." }
        writableDatabase.insertOrThrow("merge_journal", null, ContentValues().apply {
            put("id", 1)
            put("payload", payload)
        })
    }

    fun clearMerge() {
        writableDatabase.delete("merge_journal", "id=1", null)
    }

    fun finishMerge(targetId: Long, removedIds: List<Long>, reads: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict("manga_user", null, ContentValues().apply {
                put("manga_id", targetId)
                put("read_count", reads)
                putNull("rating")
            }, SQLiteDatabase.CONFLICT_REPLACE)
            removedIds.forEach { id ->
                db.delete("manga_user", "manga_id=?", arrayOf(id.toString()))
            }
            db.delete("merge_journal", "id=1", null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // Called after the common database is available; never overwrite existing work data.
    private fun seedMangaUser(db: SQLiteDatabase, mangaId: Long, toonId: String) {
        db.execSQL(
            "INSERT OR IGNORE INTO manga_user(manga_id,read_count,rating) SELECT ?,COALESCE((SELECT read_count FROM comic_user WHERE toon_id=?),0),(SELECT rating FROM comic_user WHERE toon_id=?)",
            arrayOf<Any>(mangaId, toonId, toonId),
        )
    }

    fun seedMangaUsers(works: List<Pair<Long, String>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            works.forEach { (mangaId, toonId) -> seedMangaUser(db, mangaId, toonId) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun mangaUserData(): Map<Long, AtoonWorkUser> = readableDatabase.rawQuery("SELECT manga_id,read_count,rating FROM manga_user", null).use { cursor ->
        buildMap {
            while (cursor.moveToNext()) {
                put(cursor.getLong(0), AtoonWorkUser(cursor.getLong(1), if (cursor.isNull(2)) null else cursor.getDouble(2)))
            }
        }
    }

    // Transitional 1:1 behavior: existing rating UI writes both levels until separate controls arrive.
    fun setSingleWorkRating(mangaId: Long, toonId: String, rating: Double?) {
        require(AtoonRating.valid(rating))
        val db = writableDatabase
        db.beginTransaction()
        try {
            seedMangaUser(db, mangaId, toonId)
            setRating(toonId, rating)
            db.update("manga_user", ContentValues().apply {
                if (rating == null) putNull("rating") else put("rating", rating)
            }, "manga_id=?", arrayOf(mangaId.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun setMangaRating(mangaId: Long, toonId: String, rating: Double?) {
        require(AtoonRating.valid(rating))
        val db = writableDatabase
        db.beginTransaction()
        try {
            seedMangaUser(db, mangaId, toonId)
            db.update("manga_user", ContentValues().apply {
                if (rating == null) putNull("rating") else put("rating", rating)
            }, "manga_id=?", arrayOf(mangaId.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun recordRead(mangaId: Long, toonId: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            seedMangaUser(db, mangaId, toonId)
            incrementReads(toonId)
            db.execSQL("UPDATE manga_user SET read_count=read_count+1 WHERE manga_id=?", arrayOf(mangaId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun putArtists(db: SQLiteDatabase, authors: List<String>) {
        for (author in authors.distinct()) {
            if (author.isBlank()) continue
            db.insertWithOnConflict("artist", null, ContentValues().apply {
                put("name", author.trim().lowercase(java.util.Locale.ROOT))
                put("display_name", author.trim()); put("last_seen", System.currentTimeMillis())
            }, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    fun preferences(): List<AtoonPreference> = readableDatabase.rawQuery("SELECT kind,name,display_name,color FROM preference ORDER BY display_name COLLATE NOCASE", null).use { c ->
        buildList { while (c.moveToNext()) add(AtoonPreference(c.getString(0), c.getString(1), c.getString(2), c.getInt(3))) }
    }

    fun setPreference(kind: String, display: String, color: Int?) {
        val name = AtoonUserData.key(display)
        if (color == null) writableDatabase.delete("preference", "kind=? AND name=?", arrayOf(kind, name))
        else writableDatabase.insertWithOnConflict("preference", null, ContentValues().apply {
            put("kind", kind); put("name", name); put("display_name", display); put("color", color)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun userData(): Map<String, AtoonWorkUser> = readableDatabase.rawQuery("SELECT toon_id,read_count,rating FROM comic_user", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), AtoonWorkUser(c.getLong(1), if (c.isNull(2)) null else c.getDouble(2))) }
    }

    fun setRating(id: String, rating: Double?) {
        require(AtoonRating.valid(rating))
        val db = writableDatabase
        db.execSQL("INSERT OR IGNORE INTO comic_user(toon_id) VALUES(?)", arrayOf(id))
        db.update("comic_user", ContentValues().apply { if (rating == null) putNull("rating") else put("rating", rating) }, "toon_id=?", arrayOf(id))
    }

    fun incrementReads(id: String) {
        val db = writableDatabase
        db.execSQL("INSERT OR IGNORE INTO comic_user(toon_id) VALUES(?)", arrayOf(id))
        db.execSQL("UPDATE comic_user SET read_count=read_count+1 WHERE toon_id=?", arrayOf(id))
    }

    private fun putTags(db: SQLiteDatabase, tags: List<String>) {
        val now = System.currentTimeMillis()
        for (value in tags.distinct()) {
            val display = value.trim()
            val namespace = when {
                display.endsWith("♂") -> "male"
                display.endsWith("♀") -> "female"
                else -> "tag"
            }
            val name = display.removeSuffix("♂").removeSuffix("♀").trim().lowercase(java.util.Locale.ROOT)
            if (name.isBlank()) continue
            db.insertWithOnConflict("tag", null, ContentValues().apply {
                put("namespace", namespace); put("name", name); put("display_name", display)
                put("search_value", if (namespace == "tag") name else "$namespace:$name")
                put("last_seen", now)
            }, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createDetailTable(db)
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE comic ADD COLUMN seen INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE comic SET seen=?", arrayOf(System.currentTimeMillis()))
        }
        if (oldVersion < 4) {
            createTagTable(db)
            db.rawQuery("SELECT tags FROM comic", null).use { c ->
                while (c.moveToNext()) {
                    val a = runCatching { JSONArray(c.getString(0)) }.getOrNull() ?: continue
                    putTags(db, (0 until a.length()).map { a.optString(it) })
                }
            }
            db.rawQuery("SELECT payload FROM work_detail", null).use { c ->
                while (c.moveToNext()) {
                    val a = runCatching { org.json.JSONObject(c.getString(0)).getJSONArray("tags") }.getOrNull() ?: continue
                    putTags(db, (0 until a.length()).map { a.optString(it) })
                }
            }
        }
        if (oldVersion < 5) {
            createUserTables(db)
            db.rawQuery("SELECT authors FROM comic", null).use { c ->
                while (c.moveToNext()) {
                    val a = runCatching { JSONArray(c.getString(0)) }.getOrNull() ?: continue
                    putArtists(db, (0 until a.length()).map { a.optString(it) })
                }
            }
        }
        if (oldVersion < 6) {
            db.execSQL("DROP TABLE IF EXISTS image")
            db.execSQL("DROP TABLE IF EXISTS sample")
            db.execSQL("DROP TABLE IF EXISTS detail_complete")
        }
        if (oldVersion < 7) createMangaUserTable(db)
        if (oldVersion < 8) createMergeJournal(db)
        if (oldVersion < 9) createGroupAliases(db)
        if (oldVersion < 10) createSyncIds(db)
        if (oldVersion < 11) createSyncJournal(db)
        if (oldVersion < 12) createManualSync(db)
        // KMK -->
        if (oldVersion < 14) createTranslations(db)
        // KMK <--
        // KMK -->
        if (oldVersion < 13) {
            db.execSQL("CREATE TABLE comic_user_half (toon_id TEXT PRIMARY KEY, read_count INTEGER NOT NULL DEFAULT 0, rating REAL CHECK(rating BETWEEN 0.5 AND 5 AND rating*2=CAST(rating*2 AS INTEGER)))")
            db.execSQL("INSERT INTO comic_user_half SELECT toon_id,read_count,rating FROM comic_user")
            db.execSQL("DROP TABLE comic_user")
            db.execSQL("ALTER TABLE comic_user_half RENAME TO comic_user")
            db.execSQL("CREATE TABLE manga_user_half (manga_id INTEGER PRIMARY KEY, read_count INTEGER NOT NULL DEFAULT 0, rating REAL CHECK(rating BETWEEN 0.5 AND 5 AND rating*2=CAST(rating*2 AS INTEGER)))")
            db.execSQL("INSERT INTO manga_user_half SELECT manga_id,read_count,rating FROM manga_user")
            db.execSQL("DROP TABLE manga_user")
            db.execSQL("ALTER TABLE manga_user_half RENAME TO manga_user")
        }
        // KMK <--
    }

    fun allTags(): List<AtoonStoredTag> = readableDatabase.rawQuery("SELECT namespace,name,display_name,search_value,last_seen FROM tag ORDER BY name COLLATE NOCASE,namespace", null).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(AtoonStoredTag(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getLong(4)))
        }
    }

    fun getWorkDetail(comic: AtoonComic): AtoonWorkDetail? {
        return readableDatabase.rawQuery("SELECT payload FROM work_detail WHERE toon_id=?", arrayOf(comic.toonId)).use { c ->
            if (!c.moveToFirst()) return@use null
            runCatching {
                val obj = org.json.JSONObject(c.getString(0))
                fun strings(name: String): List<String> = obj.getJSONArray(name).let { a -> (0 until a.length()).map { a.getString(it) } }
                val previews = obj.getJSONArray("previews").let { a ->
                    (0 until a.length()).map { i -> a.getJSONObject(i).let { AtoonImage(it.getInt("index"), it.getString("url")) } }
                }
                AtoonWorkDetail(comic.copy(
                    title = obj.getString("title"),
                    coverUrl = obj.optString("cover").takeIf { it.isNotBlank() },
                    authors = strings("authors"),
                    tags = strings("tags"),
                    language = obj.getString("language"),
                    category = obj.getString("category"),
                    date = obj.getString("date"),
                    pageCount = obj.optInt("pageCount").takeIf { it in 1..5000 },
                ), obj.getString("series"), obj.getString("group"), strings("characters"), previews)
            }.getOrNull()
        }
    }

    fun putWorkDetail(detail: AtoonWorkDetail) {
        val c = detail.comic
        putTags(writableDatabase, c.tags)
        putArtists(writableDatabase, c.authors)
        val payload = org.json.JSONObject().apply {
            put("title", c.title); put("cover", c.coverUrl.orEmpty())
            put("authors", JSONArray(c.authors)); put("tags", JSONArray(c.tags))
            put("language", c.language); put("category", c.category); put("date", c.date)
            c.pageCount?.let { put("pageCount", it) }
            put("series", detail.series); put("group", detail.group); put("characters", JSONArray(detail.characters))
            put("previews", JSONArray().apply {
                detail.previews.forEach { image ->
                    put(org.json.JSONObject().put("index", image.index).put("url", image.url))
                }
            })
        }
        writableDatabase.insertWithOnConflict("work_detail", null, ContentValues().apply {
            put("toon_id", c.toonId); put("payload", payload.toString()); put("updated", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun putComics(comics: List<AtoonComic>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            comics.forEach { c ->
                require(c.toonId.isNotBlank() && c.title.isNotBlank())
                putTags(db, c.tags)
                putArtists(db, c.authors)
                db.insertWithOnConflict("comic", null, ContentValues().apply {
                    put("id", c.toonId); put("url", c.detailUrl); put("title", c.title); put("cover", c.coverUrl)
                    put("authors", JSONArray(c.authors).toString()); put("tags", JSONArray(c.tags).toString())
                    put("language", c.language); put("category", c.category); put("date", c.date); put("seen", System.currentTimeMillis())
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun comics(ids: List<String>): List<AtoonComic> {
        val found = mutableMapOf<String, AtoonComic>()
        ids.distinct().chunked(500).forEach { chunk ->
            readableDatabase.query("comic", null, "id IN (" + chunk.joinToString(",") { "?" } + ")", chunk.toTypedArray(), null, null, null).use { cursor ->
                while (cursor.moveToNext()) {
                    fun str(name: String) = cursor.getString(cursor.getColumnIndexOrThrow(name))
                    fun list(name: String): List<String> = JSONArray(str(name)).let { a -> (0 until a.length()).map { a.getString(it) } }
                    val c = AtoonComic(str("id"), str("url"), str("title"), str("cover"), list("authors"), list("tags"), str("language"), str("category"), str("date"))
                    found[c.toonId] = c
                }
            }
        }
        return ids.mapNotNull { found[it] }
    }

    fun pruneOldComics(protectedIds: Set<String>, cutoff: Long) {
        val db = writableDatabase
        val expired = db.rawQuery("SELECT id FROM comic WHERE seen < ? AND NOT EXISTS (SELECT 1 FROM cache WHERE cache.toon_id=comic.id)", arrayOf(cutoff.toString())).use { c ->
            buildList { while (c.moveToNext()) if (c.getString(0) !in protectedIds) add(c.getString(0)) }
        }
        db.beginTransaction()
        try {
            for (id in expired) {
                db.delete("work_detail", "toon_id=?", arrayOf(id))
                db.delete("comic", "id=?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    data class CacheRow(val key: String, val toonId: String, val kind: String, val bytes: Long)
    fun cacheRows(): List<CacheRow> = readableDatabase.rawQuery("SELECT key,toon_id,kind,bytes FROM cache ORDER BY accessed ASC", null).use { c ->
        buildList { while (c.moveToNext()) add(CacheRow(c.getString(0), c.getString(1), c.getString(2), c.getLong(3))) }
    }
    fun cacheEntryBytes(key: String): Long = readableDatabase.rawQuery("SELECT bytes FROM cache WHERE key=?", arrayOf(key)).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
    fun cacheBytes(): Long = readableDatabase.rawQuery("SELECT COALESCE(SUM(bytes), 0) FROM cache", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
    fun touch(key: String) {
        writableDatabase.update("cache", ContentValues().apply { put("accessed", System.currentTimeMillis()) }, "key=?", arrayOf(key))
    }
    fun putCache(row: CacheRow) {
        writableDatabase.insertWithOnConflict("cache", null, ContentValues().apply {
            put("key", row.key); put("toon_id", row.toonId); put("kind", row.kind); put("bytes", row.bytes); put("accessed", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun removeCache(key: String) { writableDatabase.delete("cache", "key=?", arrayOf(key)) }
}



