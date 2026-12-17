package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

// KMK -->
/** Durable transport staging, distinct from the applied-library inbox and outbox. */
internal class AtoonSyncTransportStore(
    context: Context,
    val namespace: String,
    val folder: String,
    val writer: String,
) : SQLiteOpenHelper(context, "komora-atoon-sync-transport.db", null, 2) {
    init {
        require(AtoonSyncFixture.writer(namespace) && AtoonSyncFixture.writer(writer) && folder.isNotBlank())
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE binding(id INTEGER PRIMARY KEY CHECK(id=1),ns TEXT NOT NULL,folder TEXT NOT NULL,writer TEXT NOT NULL)")
        db.execSQL("CREATE TABLE outgoing(name TEXT PRIMARY KEY,first_seq INTEGER NOT NULL UNIQUE,last_seq INTEGER NOT NULL,payload TEXT NOT NULL,acked INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE incoming(writer TEXT NOT NULL,source TEXT NOT NULL,seq INTEGER NOT NULL,payload TEXT NOT NULL,PRIMARY KEY(writer,seq))")
        createVerifiedFiles(db)
    }

    private fun createVerifiedFiles(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS verified_file(id TEXT PRIMARY KEY,name TEXT NOT NULL,version TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        require(oldVersion == 1 && newVersion == 2) { "Unsupported sync transport migration" }
        createVerifiedFiles(db)
    }

    private fun <T> transaction(action: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR IGNORE INTO binding VALUES(1,?,?,?)", arrayOf(namespace, folder, writer))
            db.rawQuery("SELECT ns,folder,writer FROM binding WHERE id=1", null).use {
                check(it.moveToFirst() && it.getString(0) == namespace && it.getString(1) == folder && it.getString(2) == writer) {
                    "Sync binding mismatch"
                }
            }
            val result = action(db)
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    private fun text(db: SQLiteDatabase, sql: String, vararg args: String): String? =
        db.rawQuery(sql, args).use { if (it.moveToFirst()) it.getString(0) else null }

    private fun number(db: SQLiteDatabase, sql: String, vararg args: String): Long =
        db.rawQuery(sql, args).use { check(it.moveToFirst()); it.getLong(0) }

    @Synchronized
    fun queue(input: AtoonSyncWire.Batch) {
        val batch = AtoonSyncWire.parse(input.payload.toString(), namespace, input.name)
        require(batch.source == "atko" && batch.writer == writer)
        transaction { db ->
            val existing = text(db, "SELECT payload FROM outgoing WHERE name=?", batch.name)
            if (existing != null) {
                require(Json.parseToJsonElement(existing) == batch.payload) { "Outgoing payload conflict" }
            } else {
                val last = number(db, "SELECT COALESCE(MAX(last_seq),0) FROM outgoing")
                require(last != Long.MAX_VALUE && batch.first == last + 1) { "Outgoing sequence gap" }
                db.insertOrThrow("outgoing", null, ContentValues().apply {
                    put("name", batch.name)
                    put("first_seq", batch.first)
                    put("last_seq", batch.last)
                    put("payload", batch.payload.toString())
                })
            }
        }
    }

    // Keep immutable batch boundaries when a previous run queued only part of the outbox.
    @Synchronized
    fun queueEvents(batches: List<AtoonSyncWire.Batch>) {
        val events = batches.flatMap { it.events }
        val fresh = transaction { db ->
            val last = number(db, "SELECT COALESCE(MAX(last_seq),0) FROM outgoing")
            val result = mutableListOf<JsonObject>()
            var existing: AtoonSyncWire.Batch? = null
            for (event in events) {
                val seq = AtoonSyncJournal.str(event, "seq").toLong()
                if (seq > last) {
                    result.add(event)
                    continue
                }
                val batch = existing?.takeIf { seq in it.first..it.last } ?: db.rawQuery(
                    "SELECT name,payload FROM outgoing WHERE first_seq<=? AND last_seq>=?",
                    arrayOf(seq.toString(), seq.toString()),
                ).use {
                    check(it.moveToFirst()) { "Missing immutable queued batch" }
                    AtoonSyncWire.parse(it.getString(1), namespace, it.getString(0))
                }.also { existing = it }
                require(batch.events[(seq - batch.first).toInt()] == event) { "Queued event payload conflict" }
            }
            result
        }
        AtoonSyncWire.pack(namespace, "atko", writer, fresh).forEach(::queue)
    }

    // KMK -->
    @Synchronized
    fun validateLocalHistory(uploaded: Long, generated: Long, peer: String, applied: Long) = transaction { db ->
        val queued = number(db, "SELECT COALESCE(MAX(last_seq),0) FROM outgoing")
        val covered = number(db, "SELECT COALESCE(SUM(last_seq-first_seq+1),0) FROM outgoing")
        val staged = number(db, "SELECT COALESCE(MAX(seq),0) FROM incoming WHERE writer=?", peer)
        val stagedCount = number(db, "SELECT COUNT(*) FROM incoming WHERE writer=?", peer)
        check(uploaded >= 0 && generated >= uploaded && queued in uploaded..generated && covered == queued &&
            applied in 0L..staged && stagedCount == staged) {
            "서재 DB와 전송 DB의 변경 이력이 일치하지 않습니다. 두 DB의 백업 상태를 확인하세요."
        }
    }
    // KMK <--

    @Synchronized
    fun pending(): List<AtoonSyncWire.Batch> = transaction { db ->
        db.rawQuery("SELECT name,payload FROM outgoing WHERE acked=0 ORDER BY first_seq", null).use {
            buildList {
                while (it.moveToNext()) add(AtoonSyncWire.parse(it.getString(1), namespace, it.getString(0)))
            }
        }
    }

    @Synchronized
    fun acknowledge(input: AtoonSyncWire.Batch) {
        val batch = AtoonSyncWire.parse(input.payload.toString(), namespace, input.name)
        transaction { db ->
            val existing = text(db, "SELECT payload FROM outgoing WHERE name=?", batch.name)
            require(existing != null && Json.parseToJsonElement(existing) == batch.payload) { "Outgoing acknowledgement mismatch" }
            db.execSQL("UPDATE outgoing SET acked=1 WHERE name=?", arrayOf(batch.name))
        }
    }

    @Synchronized
    fun staged(): List<JsonObject> = transaction { db ->
        db.rawQuery("SELECT payload FROM incoming ORDER BY writer,seq", null).use {
            buildList {
                while (it.moveToNext()) add(Json.parseToJsonElement(it.getString(0)).jsonObject)
            }
        }
    }

    @Synchronized
    fun isVerifiedFile(id: String, name: String, version: String?): Boolean =
        version != null && transaction { db ->
            text(db, "SELECT version FROM verified_file WHERE id=? AND name=?", id, name) == version
        }

    @Synchronized
    fun rememberVerifiedFile(id: String, name: String, version: String?) {
        if (version == null) return
        transaction { db ->
            db.insertWithOnConflict("verified_file", null, ContentValues().apply {
                put("id", id)
                put("name", name)
                put("version", version)
            }, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    @Synchronized
    fun stagedPage(peer: String, after: Long): List<JsonObject> = transaction { db ->
        db.rawQuery(
            "SELECT payload FROM incoming WHERE writer=? AND seq>? ORDER BY seq LIMIT 128",
            arrayOf(peer, after.toString()),
        ).use {
            // KMK -->
            buildList {
                var cursor = after
                while (it.moveToNext()) {
                    val event = Json.parseToJsonElement(it.getString(0)).jsonObject
                    val seq = AtoonSyncJournal.str(event, "seq").toLong()
                    AtoonSyncJournal.requireNext(cursor, seq)
                    cursor = seq
                    add(event)
                }
            }
            // KMK <--
        }
    }

    @Synchronized
    fun stage(input: AtoonSyncWire.Batch): Int {
        val batch = AtoonSyncWire.parse(input.payload.toString(), namespace, input.name)
        require(batch.writer != writer)
        return transaction { db ->
            val source = text(db, "SELECT source FROM incoming WHERE writer=? LIMIT 1", batch.writer)
            require(source == null || source == batch.source) { "Incoming writer collision" }
            var last = number(db, "SELECT COALESCE(MAX(seq),0) FROM incoming WHERE writer=?", batch.writer)
            var count = 0
            batch.events.forEach { event ->
                val seq = AtoonSyncJournal.str(event, "seq").toLong()
                if (seq <= last) {
                    val existing = text(db, "SELECT payload FROM incoming WHERE writer=? AND seq=?", batch.writer, seq.toString())
                    require(existing != null && Json.parseToJsonElement(existing) == event) { "Incoming event conflict" }
                } else {
                    require(last != Long.MAX_VALUE && seq == last + 1) { "Incoming sequence gap" }
                    db.insertOrThrow("incoming", null, ContentValues().apply {
                        put("writer", batch.writer)
                        put("source", batch.source)
                        put("seq", seq)
                        put("payload", event.toString())
                    })
                    last = seq
                    count++
                }
            }
            count
        }
    }
}
// KMK <--

