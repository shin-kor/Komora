package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

internal class AtoonRepository private constructor(private val context: Context) {
    private val db = AtoonDatabase(context)
    private val detailLock = Mutex()
    private val imageLock = Mutex()
    private val downloads = Semaphore(3)
    private val previewDownloads = Semaphore(1)
    private val workDetails = object : LinkedHashMap<String, AtoonWorkDetail>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AtoonWorkDetail>?): Boolean = size > 32
    }
    private val detailStripes = Array(64) { Mutex() }
    private val imageStripes = Array(128) { Mutex() }
    private val decodeLock = Mutex()
    private val bitmaps = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val touched = mutableMapOf<String, Long>()
    private val maintenanceLock = Mutex()

    private fun stripe(key: String, locks: Array<Mutex>): Mutex =
        locks[(key.hashCode() and Int.MAX_VALUE) % locks.size]

    private fun imageKey(comic: AtoonComic, url: String, kind: String): String =
        MessageDigest.getInstance("SHA-256").digest((comic.toonId + "|" + kind + "|" + url).toByteArray()).joinToString("") { "%02x".format(it) }

    fun readyDetail(comic: AtoonComic): AtoonWorkDetail? = synchronized(workDetails) { workDetails[comic.detailUrl] }
    fun readyBitmap(comic: AtoonComic, url: String): Bitmap? = bitmaps.get(imageKey(comic, url, "sample"))
    fun releaseDecoded() = bitmaps.evictAll()

    suspend fun decodePreview(comic: AtoonComic, url: String): Bitmap? = withContext(Dispatchers.IO) {
        val key = imageKey(comic, url, "sample")
        bitmaps.get(key)?.let { return@withContext it }
        val file = cachedImage(comic, url, "sample", emptySet())
        decodeLock.withLock {
            bitmaps.get(key)?.let { return@withLock it }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            var sample = 1
            while (options.outWidth / sample > 720 || options.outHeight / sample > 960) sample *= 2
            val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            if (bitmap != null) bitmaps.put(key, bitmap)
            bitmap
        }
    }

    private suspend fun protectedWorks(): Set<String> =
        Injekt.get<MangaRepository>().getFavorites().filter { it.source == AtoonSource.ID }.map { it.url }.toSet()

    private val directory = File(context.filesDir, "atoon-images")
    private val prefs = context.getSharedPreferences("atoon-cache", 0)

    companion object {
        @Volatile private var instance: AtoonRepository? = null
        @Volatile var provider: AtoonProvider? = null
            private set

        fun installProvider(value: AtoonProvider) { provider = value }
        fun get(context: Context): AtoonRepository = instance ?: synchronized(this) {
            instance ?: AtoonRepository(context.applicationContext).also { instance = it }
        }
    }

    suspend fun main(query: AtoonQuery, cursor: String?): AtoonMainPage = withContext(Dispatchers.IO) {
        val configured = AtoonSettings.baseUrl(context)
        AtoonDiagnostics.add("Configured base URL: $configured")
        if (provider?.baseUrl != configured) installProvider(AtoonCatalogueProvider(configured))
        val page = checkNotNull(provider) { "Atoon 사이트 연동 준비 중" }.main(query, cursor)
        db.putComics(page.comics)
        maintenanceLock.withLock {
            val now = System.currentTimeMillis()
            if (now - prefs.getLong("last_maintenance", 0L) >= 24 * 60 * 60 * 1000L) {
                val registered = Injekt.get<MangaRepository>().getMangaBySourceId(AtoonSource.ID).map { it.url }.toSet()
                db.pruneOldComics(registered, now - 90L * 24 * 60 * 60 * 1000)
                prefs.edit().putLong("last_maintenance", now).apply()
            }
        }
        val stored = db.comics(page.comics.map { it.toonId })
        AtoonDiagnostics.add("Database returned: ${stored.size}")
        page.copy(comics = stored)
    }

    suspend fun comic(id: String): AtoonComic? = withContext(Dispatchers.IO) { db.comics(listOf(id)).firstOrNull() }

    suspend fun workDetail(comic: AtoonComic, refresh: Boolean = false): AtoonWorkDetail = withContext(Dispatchers.IO) {
        val key = comic.detailUrl
        if (!refresh) readyDetail(comic)?.let { return@withContext it }
        stripe(key, detailStripes).withLock {
            if (!refresh) {
                readyDetail(comic)?.let { return@withLock it }
                db.getWorkDetail(comic)?.let {
                    synchronized(workDetails) { workDetails[key] = it }
                    return@withLock it
                }
            }
            AtoonDetailLoader.load(comic).also {
                db.putWorkDetail(it)
                synchronized(workDetails) { workDetails[key] = it }
            }
        }
    }

    suspend fun images(comic: AtoonComic): List<AtoonImage> = withContext(Dispatchers.IO) {
        detailLock.withLock {
            db.images(comic.toonId)?.let { return@withLock it }
            val adapter = checkNotNull(provider) { "Atoon 사이트 연동 준비 중" }
            val pages = mutableListOf<AtoonImage>()
            val visited = mutableSetOf<String?>()
            var next: String? = null
            do {
                check(visited.add(next) && visited.size <= 500) { "상세 페이지 반복 또는 제한 초과" }
                val result = adapter.detail(comic, next)
                pages += result.images
                next = result.next
            } while (next != null)
            val ordered = pages.distinctBy { it.index }.sortedBy { it.index }
            check(ordered.isNotEmpty()) { "이미지가 없습니다." }
            db.putImages(comic.toonId, ordered)
            ordered
        }
    }

    suspend fun samples(comic: AtoonComic): List<AtoonImage> = withContext(Dispatchers.IO) {
        val all = images(comic)
        val selected = db.sampleIndices(comic.toonId).toSet()
        all.filter { it.index in selected }
    }

    fun previewSamples(detail: AtoonWorkDetail): List<AtoonImage> {
        val available = detail.previews.filter { it.index > 0 }.distinctBy { it.index }
        return available.shuffled(kotlin.random.Random(detail.comic.toonId.hashCode()))
            .take(5).sortedBy { it.index }
    }

    suspend fun prefetchPreviews(comic: AtoonComic) {
        previewDownloads.withPermit {
            try {
                val detail = workDetail(comic)
                for (sample in previewSamples(detail)) {
                    try {
                        cachedImage(detail.comic, sample.url, "sample", emptySet())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AtoonDiagnostics.add("Preview prefetch image failed: ${sample.index + 1}; ${e.message}")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AtoonDiagnostics.add("Preview prefetch failed: ${comic.toonId}; ${e.message}")
            }
        }
    }

    fun limitBytes(): Long = prefs.getLong("limit", 2L * 1024 * 1024 * 1024)

    suspend fun cachedImage(comic: AtoonComic, url: String, kind: String, protectedIds: Set<String>): File = withContext(Dispatchers.IO) {
        require(kind in setOf("cover", "sample", "reader"))
        val key = imageKey(comic, url, kind)
        val target = File(directory, key)
        fun existing(): File? {
            if (!target.isFile || target.length() <= 0) return null
            val now = System.currentTimeMillis()
            if (now - (touched[key] ?: 0L) >= 60_000L) {
                db.touch(key)
                if (touched.size >= 4096) touched.clear()
                touched[key] = now
            }
            AtoonDiagnostics.add("Image cache hit: $kind; ${comic.toonId}; bytes: ${target.length()}")
            return target
        }
        imageLock.withLock { existing() }?.let { return@withContext it }
        stripe(key, imageStripes).withLock {
        downloads.withPermit {
            imageLock.withLock { existing() }?.let { return@withPermit it }
            AtoonDiagnostics.add("Image cache miss: $kind; ${comic.toonId}")
            val adapter = AtoonCatalogueProvider(comic.detailUrl.toHttpUrl().newBuilder().encodedPath("/").query(null).fragment(null).build().toString())
            val bytes = adapter.image(url, comic.detailUrl)
            require(bytes.isNotEmpty())
            imageLock.withLock {
                existing()?.let { return@withLock it }
                directory.mkdirs()
                val temp = File(directory, key + ".tmp")
                try {
                    temp.writeBytes(bytes)
                    check(temp.renameTo(target)) { "이미지 캐시 저장 실패" }
                    db.putCache(AtoonDatabase.CacheRow(key, comic.toonId, kind, target.length()))
                } finally { temp.delete() }
                trim(protectedIds + protectedWorks(), key)
                AtoonDiagnostics.add("Image cache stored: $kind; ${comic.toonId}; bytes: ${target.length()}")
                target
            }
        }
    }

    }

    private fun trim(protectedIds: Set<String>, keep: String? = null) {
        val rows = db.cacheRows()
        var size = rows.sumOf { it.bytes }
        for (row in rows) {
            if (size <= limitBytes()) break
            if (row.key == keep || (row.kind != "reader" && row.toonId in protectedIds)) continue
            val file = File(directory, row.key)
            if (!file.exists() || file.delete()) { db.removeCache(row.key); bitmaps.remove(row.key); touched.remove(row.key); size -= row.bytes }
        }
    }

    suspend fun stats(): List<AtoonDatabase.CacheRow> = withContext(Dispatchers.IO) { imageLock.withLock {
        db.cacheRows().filter { row ->
            val exists = File(directory, row.key).let { it.isFile && it.length() > 0 }
            if (!exists) db.removeCache(row.key)
            exists
        }
    } }

    suspend fun setLimit(bytes: Long, protectedIds: Set<String>) = withContext(Dispatchers.IO) {
        imageLock.withLock { require(bytes > 0); prefs.edit().putLong("limit", bytes).apply(); trim(protectedIds + protectedWorks()) }
    }

    suspend fun clear(kind: String, protectedIds: Set<String>) = withContext(Dispatchers.IO) {
        val protected = protectedIds + protectedWorks()
        imageLock.withLock {
            db.cacheRows().filter { it.kind == kind && (kind == "reader" || it.toonId !in protected) }.forEach { row ->
                val file = File(directory, row.key)
                if (!file.exists() || file.delete()) { db.removeCache(row.key); bitmaps.remove(row.key); touched.remove(row.key) }
            }
        }
    }
}
