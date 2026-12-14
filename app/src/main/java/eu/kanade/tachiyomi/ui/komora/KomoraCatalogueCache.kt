package eu.kanade.tachiyomi.ui.komora

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.net.URI

/**
 * Display cache only. Explicit searches and manual recommendation validation still read authoritative origins.
 * Membership is cached per folder and chapter fingerprint, not per read/bookmark change.
 */
internal object KomoraCatalogueCache {
    private data class Entry(val folder: String, val chapters: Long, val fetched: Long, val dc: Boolean)
    private val mutex = Mutex()
    private val entries = mutableMapOf<Long, Entry>()
    private var initialized = false
    private var lastLibrary = emptyList<LibraryManga>()
    private val _works = MutableStateFlow<List<LibraryManga>>(emptyList())
    val works = _works.asStateFlow()
    private val _covers = MutableStateFlow<Map<Long, Manga>>(emptyMap())
    val covers = _covers.asStateFlow()
    private val _ready = MutableStateFlow(false)
    val ready = _ready.asStateFlow()
    private fun file(context: Context) = AtomicFile(File(context.filesDir, "komora-catalogue-index.json"))

    private fun load(context: Context) {
        if (initialized) return
        val disk = file(context)
        runCatching {
            val rows = JSONArray(disk.openRead().bufferedReader().use { it.readText() })
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                entries[row.getLong("id")] = Entry(row.getString("folder"), row.getLong("chapters"),
                    row.getLong("fetched"), row.getBoolean("dc"))
            }
        }.onFailure { entries.clear() }
        initialized = true
    }

    private fun save(context: Context) {
        val rows = JSONArray()
        entries.forEach { (id, entry) ->
            rows.put(JSONObject().put("id", id).put("folder", entry.folder).put("chapters", entry.chapters)
                .put("fetched", entry.fetched).put("dc", entry.dc))
        }
        val disk = file(context)
        val stream = disk.startWrite()
        try {
            stream.write(rows.toString().toByteArray())
            disk.finishWrite(stream)
        } catch (e: Exception) {
            disk.failWrite(stream)
            throw e
        }
    }

    private fun publish(library: List<LibraryManga>) {
        _works.value = library.filter { row ->
            entries[row.id]?.let { it.folder == row.manga.url && it.dc } == true
        }.sortedBy { it.manga.title.lowercase() }
        _covers.value = library.associate { it.id to it.manga }
    }

    suspend fun update(context: Context, library: List<LibraryManga>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            load(context)
            val local = library.distinctBy { it.id }.filter { it.manga.source == 0L }
            lastLibrary = local
            val old = entries.toMap()
            entries.keys.retainAll(local.map { it.id }.toSet())
            // Show the previously known membership and current database titles/covers before reading files.
            publish(local)
            _ready.value = true
            for (row in local) {
                val cached = entries[row.id]
                if (cached != null && cached.folder == row.manga.url && cached.chapters == row.totalChapters &&
                    cached.fetched == row.chapterFetchedAt) continue
                val dc = KomoraLibrary.catalogueOrigins(row.manga.url).any { url ->
                    runCatching { DCtoonComicExtractor.supports(URI(url).host.orEmpty().lowercase()) }.getOrDefault(false)
                }
                entries[row.id] = Entry(row.manga.url, row.totalChapters, row.chapterFetchedAt, dc)
                publish(local)
            }
            if (entries != old) save(context)
        }
    }

    // A storage edit can change origins without changing the chapter count or fetch timestamp.
    suspend fun invalidate(folder: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            entries.entries.removeAll { it.value.folder == folder }
        }
    }
}
