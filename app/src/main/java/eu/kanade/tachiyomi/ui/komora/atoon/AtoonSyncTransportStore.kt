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
) : SQLiteOpenHelper(context, "komora-atoon-sync-transport.db", null, 1) {
    init {
        require(AtoonSyncFixture.writer(namespace) && AtoonSyncFixture.writer(writer) && folder.isNotBlank())
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE binding(id INTEGER PRIMARY KEY CHECK(id=1),ns TEXT NOT NULL,folder TEXT NOT NULL,writer TEXT NOT NULL)")
        db.execSQL("CREATE TABLE outgoing(name TEXT PRIMARY KEY,first_seq INTEGER NOT NULL UNIQUE,last_seq INTEGER NOT NULL,payload TEXT NOT NULL,acked INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE incoming(writer TEXT NOT NULL,source TEXT NOT NULL,seq INTEGER NOT NULL,payload TEXT NOT NULL,PRIMARY KEY(writer,seq))")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = error("Unsupported sync transport migration")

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
