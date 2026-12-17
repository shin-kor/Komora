package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.Context
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.SystemClock
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import java.util.concurrent.atomic.AtomicLong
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
    internal val db = AtoonDatabase(context)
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
    private var cachedBytes: Long? = null
    private fun cacheSize(): Long = cachedBytes ?: db.cacheBytes().also { cachedBytes = it }
    private val networkDetailSlots = Semaphore(2)
    private val memoryHits = AtomicLong()
    private val memoryMisses = AtomicLong()
    private val fileHits = AtomicLong()
    private val fileMisses = AtomicLong()
    private val protectionLock = Mutex()
    private var protectionTime = -60_000L
    private var protectionSnapshot = emptySet<String>()

    fun performance(): String =
        "미리보기 RAM: ${bitmaps.size() / 1048576.0} / 32 MB · ${bitmaps.snapshot().size}장\n" +
        "메모리 조회 적중/미적중: ${memoryHits.get()} / ${memoryMisses.get()}\n" +
        "파일 조회 적중/미적중: ${fileHits.get()} / ${fileMisses.get()}"

    init {
        context.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() { releaseDecoded(); AtoonPerformance.pressure() }
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) releaseDecoded()
                if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) AtoonPerformance.pressure()
            }
        })
    }


    private fun stripe(key: String, locks: Array<Mutex>): Mutex =
        locks[(key.hashCode() and Int.MAX_VALUE) % locks.size]

    private fun imageKey(comic: AtoonComic, url: String, kind: String): String =
        MessageDigest.getInstance("SHA-256").digest((comic.toonId + "|" + kind + "|" + url).toByteArray()).joinToString("") { "%02x".format(it) }

    fun readyDetail(comic: AtoonComic): AtoonWorkDetail? = synchronized(workDetails) { workDetails[comic.detailUrl] }
    fun readyBitmap(comic: AtoonComic, url: String): Bitmap? = bitmaps.get(imageKey(comic, url, "sample"))
    fun releaseDecoded() = bitmaps.evictAll()

    suspend fun decodePreview(comic: AtoonComic, url: String): Bitmap? = decodePreviewInternal(comic, url, true)

    private suspend fun decodePreviewInternal(comic: AtoonComic, url: String, retry: Boolean): Bitmap? = withContext(Dispatchers.IO) {
        val key = imageKey(comic, url, "sample")
        bitmaps.get(key)?.let { memoryHits.incrementAndGet(); return@withContext it }
        memoryMisses.incrementAndGet()
        val file = try {
            cachedImage(comic, url, "sample", emptySet())
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (!retry || !e.message.orEmpty().contains(Regex("HTTP (403|404|410)"))) throw e
            val previous = workDetail(comic)
            val index = previous.previews.firstOrNull { it.url == url }?.index ?: throw e
            val refreshed = refreshPreviewDetail(comic)
            val replacement = refreshed.previews.firstOrNull { it.index == index }?.url ?: throw e
            if (replacement == url) throw e
            return@withContext decodePreviewInternal(refreshed.comic, replacement, false)
        }
        val bitmap = decodeLock.withLock {
            bitmaps.get(key)?.let { return@withLock it }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            var sample = 1
            while (options.outWidth / sample > 720 || options.outHeight / sample > 960) sample *= 2
            val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            currentCoroutineContext().ensureActive()
            if (bitmap != null) bitmaps.put(key, bitmap)
            bitmap
        }
        if (bitmap == null && retry) {
            imageLock.withLock {
                if (!file.exists() || file.delete()) {
                    db.removeCache(key); touched.remove(key); cachedBytes = null
                }
            }
            return@withContext decodePreviewInternal(comic, url, false)
        }
        bitmap
    }

    private val refreshLock = Mutex()
    private val refreshAttempts = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 128
    }
    private suspend fun refreshPreviewDetail(comic: AtoonComic): AtoonWorkDetail = refreshLock.withLock {
        val now = SystemClock.elapsedRealtime()
        if (now - (refreshAttempts[comic.toonId] ?: -60_000L) < 60_000L) return@withLock workDetail(comic)
        refreshAttempts[comic.toonId] = now
        workDetail(comic, refresh = true)
    }

    private suspend fun protectedWorks(force: Boolean = false): Set<String> = protectionLock.withLock {
        val now = SystemClock.elapsedRealtime()
        if (force || now - protectionTime >= 30_000L) {
            protectionSnapshot = AtoonLibraryRepository.protectedOriginals(true)
            protectionTime = now
        }
        protectionSnapshot
    }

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
        page.comics.forEach { comic -> comic.pageCount?.let { rememberPageCount(comic.toonId, it) } }
        maintenanceLock.withLock {
            val now = System.currentTimeMillis()
            if (now - prefs.getLong("last_maintenance", 0L) >= 24 * 60 * 60 * 1000L) {
                val registered = AtoonLibraryRepository.protectedOriginals(false)
                db.pruneOldComics(registered, now - 90L * 24 * 60 * 60 * 1000)
                prefs.edit().putLong("last_maintenance", now).apply()
            }
        }
        val stored = db.comics(page.comics.map { it.toonId })
        AtoonDiagnostics.add("Database returned: ${stored.size}")
        page.copy(comics = stored)
    }

    private val pageCountPrefs = context.getSharedPreferences("atoon-page-counts", 0)
    private val pageCounts = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Int>>(emptyMap())

    fun pageCountUpdates() = pageCounts

    fun knownPageCount(id: String): Int? = pageCountPrefs.getInt(id, 0).takeIf { it > 0 }

    // KMK -->
    @Synchronized
    fun rememberPageCount(id: String, count: Int, durable: Boolean = false) {
        if (count !in 1..5000 || (!durable && knownPageCount(id) == count)) return
        val editor = pageCountPrefs.edit()
        if (!durable && pageCountPrefs.all.size >= 2000 && !pageCountPrefs.contains(id)) editor.clear()
        editor.putInt(id, count)
        if (durable) check(editor.commit()) else editor.apply()
        pageCounts.value = (pageCounts.value + (id to count)).entries.toList().takeLast(500).associate { it.key to it.value }
    }

    // KMK <--
    private val countLookupLock = Mutex()
    private val countAttempts = object : LinkedHashMap<String, Long>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 128
    }

    suspend fun resolvePageCount(comic: AtoonComic, detail: AtoonWorkDetail? = null) {
        detail?.comic?.pageCount?.let { rememberPageCount(comic.toonId, it) }
        if (knownPageCount(comic.toonId) != null || AtoonPerformance.underPressure()) return
        if (!countLookupLock.tryLock()) return
        try {
            if (knownPageCount(comic.toonId) != null) return
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - (countAttempts[comic.toonId] ?: -300_000L) < 300_000L) return
            countAttempts[comic.toonId] = now
            try {
                AtoonReaderPages.queryPageCount(comic.toonId)
            } catch (e: CancellationException) {
                countAttempts.remove(comic.toonId)
                throw e
            } catch (e: Exception) {
                AtoonDiagnostics.add("Page count lookup failed: ${comic.toonId}; ${e.message}")
            }
        } finally {
            countLookupLock.unlock()
        }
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
            networkDetailSlots.withPermit { AtoonDetailLoader.load(comic) }.also {
                db.putWorkDetail(it)
                it.comic.pageCount?.let { count -> rememberPageCount(comic.toonId, count) }
                synchronized(workDetails) { workDetails[key] = it }
            }
        }
    }

    fun previewSamples(detail: AtoonWorkDetail): List<AtoonImage> {
        val available = detail.previews.filter { it.index > 0 }.distinctBy { it.index }
        return available.shuffled(kotlin.random.Random(detail.comic.toonId.hashCode()))
            .take(5).sortedBy { it.index }
    }

    suspend fun prefetchPreviews(comic: AtoonComic): Boolean = previewDownloads.withPermit {
        try {
            val detail = workDetail(comic)
            var success = true
            for (sample in previewSamples(detail)) {
                try {
                    cachedImage(detail.comic, sample.url, "sample", emptySet())
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { success = false }
            }
            success
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            AtoonDiagnostics.add("Preview prefetch failed: ${e.message}")
            false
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
        imageLock.withLock { existing() }?.let { fileHits.incrementAndGet(); return@withContext it }
        stripe(key, imageStripes).withLock {
        downloads.withPermit {
            imageLock.withLock { existing() }?.let { return@withPermit it }
            fileMisses.incrementAndGet()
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
                    val oldSize = db.cacheEntryBytes(key)
                    val totalBefore = cacheSize()
                    db.putCache(AtoonDatabase.CacheRow(key, comic.toonId, kind, target.length()))
                    cachedBytes = totalBefore - oldSize + target.length()
                } finally { temp.delete() }
                if (cacheSize() > limitBytes()) trim(protectedIds + protectedWorks(force = true), key)
                AtoonDiagnostics.add("Image cache stored: $kind; ${comic.toonId}; bytes: ${target.length()}")
                target
            }
        }
    }

    }

    private fun trim(protectedIds: Set<String>, keep: String? = null) {
        val rows = db.cacheRows()
        var size = rows.sumOf { it.bytes }
        for (row in rows.sortedBy { it.kind != "reader" && it.toonId in protectedIds }) {
            if (size <= limitBytes()) break
            if (row.key == keep) continue
            val file = File(directory, row.key)
            if (!file.exists() || file.delete()) { db.removeCache(row.key); bitmaps.remove(row.key); touched.remove(row.key); size -= row.bytes; cachedBytes = size }
        }
    }

    suspend fun stats(): List<AtoonDatabase.CacheRow> = withContext(Dispatchers.IO) { imageLock.withLock {
        db.cacheRows().filter { row ->
            val exists = File(directory, row.key).let { it.isFile && it.length() > 0 }
            if (!exists) { db.removeCache(row.key); cachedBytes = null }
            exists
        }
    } }

    suspend fun setLimit(bytes: Long, protectedIds: Set<String>) = withContext(Dispatchers.IO) {
        imageLock.withLock { require(bytes > 0); prefs.edit().putLong("limit", bytes).apply(); trim(protectedIds + protectedWorks(force = true)) }
    }

    suspend fun clear(kind: String, protectedIds: Set<String>) = withContext(Dispatchers.IO) {
        val protected = protectedIds + protectedWorks(force = true)
        imageLock.withLock {
            db.cacheRows().filter { it.kind == kind && (kind == "reader" || it.toonId !in protected) }.forEach { row ->
                val file = File(directory, row.key)
                if (!file.exists() || file.delete()) { db.removeCache(row.key); bitmaps.remove(row.key); touched.remove(row.key); cachedBytes = null }
            }
        }
    }
}

