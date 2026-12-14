package eu.kanade.tachiyomi.ui.komora

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.net.URI
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.coroutines.coroutineContext

internal data class DCtoonSearchWork(
    val id: Long,
    val folder: String,
    val title: String,
    val aliases: List<String>,
    val enabled: Boolean,
    val origins: Set<String>,
)

internal data class DCtoonRecommendation(
    val mangaId: Long,
    val folder: String,
    val workTitle: String,
    val url: String,
    val title: String,
    val name: String,
    val date: String,
    val excluded: Boolean = false,
) {
    val key: String get() = mangaId.toString() + "|" + url
}

internal object DCtoonRecommendations {
    private val lock = Mutex()
    private val scanLock = Mutex()
    private val _items = MutableStateFlow<List<DCtoonRecommendation>>(emptyList())
    val items = _items.asStateFlow()
    private val _count = MutableStateFlow(0)
    val count = _count.asStateFlow()
    private var loaded = false
    private val zone = ZoneId.of("Asia/Seoul")
    private const val LIST_URL = "https://gall.dcinside.com/board/lists/?id=comic_new6&exception_mode=recommend"
    private const val MAX_PAGES = 500
    private fun prefs(context: Context) = context.getSharedPreferences("komora_recommendation_settings", 0)
    private fun file(context: Context) = AtomicFile(File(context.filesDir, "komora-recommendations.json"))

    fun today(): LocalDate = LocalDate.now(zone)
    fun normalize(value: String): String = value.filterNot { it.isWhitespace() || Character.isSpaceChar(it) }.lowercase()
    fun enabled(context: Context, id: Long): Boolean = prefs(context).getBoolean("enabled_" + id, true)
    fun aliases(context: Context, id: Long): List<String> {
        val array = JSONArray(prefs(context).getString("aliases_" + id, "[]") ?: "[]")
        return (0 until array.length()).map { array.getString(it) }
    }

    fun saveSettings(context: Context, id: Long, enabled: Boolean, aliases: List<String>) {
        prefs(context).edit().putBoolean("enabled_" + id, enabled)
            .putString("aliases_" + id, JSONArray(aliases.map { it.trim() }.filter { it.isNotBlank() }.distinctBy(::normalize)).toString()).apply()
    }

    fun startDate(context: Context): LocalDate = runCatching {
        LocalDate.parse(prefs(context).getString("start_date", null))
    }.getOrElse { today().minusDays(6) }.coerceAtMost(today())

    fun setStartDate(context: Context, date: LocalDate) {
        prefs(context).edit().putString("start_date", date.toString()).apply()
    }

    fun lastScan(context: Context): String = prefs(context).getString("last_scan", "").orEmpty()

    suspend fun works(context: Context): List<DCtoonSearchWork> = withContext(Dispatchers.IO) {
        Injekt.get<MangaRepository>().getFavorites().filter { it.source == 0L }.mapNotNull { manga ->
            val origins = KomoraLibrary.catalogueOrigins(manga.url).mapNotNull {
                runCatching { ComicExtractors.storedOriginIdentity(it) }.getOrNull()
            }.toSet()
            if (origins.none { runCatching { DCtoonComicExtractor.supports(URI(it).host.orEmpty().lowercase()) }.getOrDefault(false) }) null
            else DCtoonSearchWork(manga.id, manga.url, manga.title, aliases(context, manga.id), enabled(context, manga.id), origins)
        }.sortedBy { it.title.lowercase() }
    }

    private fun load(context: Context) {
        if (loaded) return
        val disk = file(context)
        if (disk.baseFile.exists() || File(disk.baseFile.path + ".bak").exists()) {
            val array = JSONArray(disk.openRead().bufferedReader().use { it.readText() })
            _items.value = (0 until array.length()).map { index ->
                val row = array.getJSONObject(index)
                DCtoonRecommendation(row.getLong("id"), row.getString("folder"), row.getString("work"),
                    row.getString("url"), row.getString("title"), row.getString("name"), row.getString("date"), row.optBoolean("excluded"))
            }
        }
        loaded = true
        _count.value = _items.value.count { !it.excluded && enabled(context, it.mangaId) }
    }

    private fun save(context: Context, rows: List<DCtoonRecommendation>) {
        if (rows == _items.value) {
            _count.value = rows.count { !it.excluded && enabled(context, it.mangaId) }
            return
        }
        val array = JSONArray()
        rows.forEach { row ->
            array.put(JSONObject().put("id", row.mangaId).put("folder", row.folder).put("work", row.workTitle)
                .put("url", row.url).put("title", row.title).put("name", row.name).put("date", row.date).put("excluded", row.excluded))
        }
        val disk = file(context)
        val stream = disk.startWrite()
        try {
            stream.write(array.toString().toByteArray())
            disk.finishWrite(stream)
        } catch (e: Exception) {
            disk.failWrite(stream)
            throw e
        }
        _items.value = rows
        _count.value = rows.count { !it.excluded && enabled(context, it.mangaId) }
    }

    suspend fun loadLocal(context: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            load(context)
            _count.value = _items.value.count { !it.excluded && enabled(context, it.mangaId) }
        }
    }

    suspend fun reconcile(context: Context) = withContext(Dispatchers.IO) {
        val works = works(context).associateBy { it.id }
        lock.withLock {
            load(context)
            val rows = _items.value.mapNotNull { row ->
                val work = works[row.mangaId] ?: return@mapNotNull null
                if (row.url in work.origins) null else row.copy(folder = work.folder, workTitle = work.title)
            }
            save(context, rows)
        }
    }

    suspend fun reconcileLibrary(context: Context, library: List<tachiyomi.domain.library.model.LibraryManga>) = withContext(Dispatchers.IO) {
        val favorites = library.filter { it.manga.source == 0L }.associateBy { it.id }
        lock.withLock {
            load(context)
            save(context, _items.value.mapNotNull { row ->
                val work = favorites[row.mangaId]?.manga ?: return@mapNotNull null
                row.copy(folder = work.url, workTitle = work.title)
            })
        }
    }

    suspend fun change(context: Context, key: String, name: String? = null, excluded: Boolean? = null) = withContext(Dispatchers.IO) {
        lock.withLock {
            load(context)
            save(context, _items.value.map { row ->
                if (row.key == key) row.copy(name = name ?: row.name, excluded = excluded ?: row.excluded) else row
            })
        }
    }

    suspend fun downloaded(context: Context, work: String, url: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            load(context)
            val remaining = _items.value.filterNot { it.folder == work && it.url == url }
            if (remaining.size != _items.value.size) save(context, remaining)
        }
    }

    suspend fun addManually(context: Context, post: DCtoonHistoryPost, mangaId: Long): String = withContext(Dispatchers.IO) {
        val work = works(context).firstOrNull { it.id == mangaId } ?: error("대상 작품이 서재에 없습니다.")
        require(work.enabled) { "대상 작품의 탐색을 먼저 활성화하세요." }
        val url = ComicExtractors.canonicalUrl(post.url)
        require(Regex("""https://m\.dcinside\.com/board/comic_new6/\d+""").matches(url)) { "지원하지 않는 게시글 주소입니다." }
        require(url !in work.origins) { "이미 다운로드된 게시글입니다." }
        lock.withLock {
            load(context)
            val existing = _items.value.firstOrNull { it.mangaId == mangaId && it.url == url }
            if (existing != null) {
                if (existing.excluded) {
                    save(context, _items.value.map { if (it.key == existing.key) it.copy(excluded = false) else it })
                    "제외 목록에서 복구했습니다."
                } else "이미 추천 목록에 있습니다."
            } else {
                val recommendation = DCtoonRecommendation(work.id, work.folder, work.title, url, post.title,
                    chapterName(post.title) ?: post.title, post.date)
                save(context, _items.value + recommendation)
                "추천 목록에 추가했습니다."
            }
        }
    }

    private data class Post(val url: String, val title: String, val date: LocalDate)

    private fun date(value: String): LocalDate? {
        val full = Regex("""(\d{4})[.-](\d{1,2})[.-](\d{1,2})""").find(value)
        if (full != null) return runCatching {
            LocalDate.of(full.groupValues[1].toInt(), full.groupValues[2].toInt(), full.groupValues[3].toInt())
        }.getOrNull()
        val short = Regex("""^(\d{1,2})[.-](\d{1,2})$""").matchEntire(value.trim())
        if (short != null) return runCatching {
            val now = today()
            LocalDate.of(now.year, short.groupValues[1].toInt(), short.groupValues[2].toInt()).let { if (it > now) it.minusYears(1) else it }
        }.getOrNull()
        if (Regex("""^\d{1,2}:\d{2}(?::\d{2})?$""").matches(value.trim())) return today()
        return null
    }

    private fun posts(doc: Document): List<Post> {
        require(DCtoonComicExtractor.supports(URI(doc.location()).host.orEmpty().lowercase())) { "지원하지 않는 이동 주소입니다." }
        return doc.select("tr.ub-content, tr[data-no], .gall_list tbody tr").mapNotNull { row ->
            val number = row.selectFirst(".gall_num")?.text()?.trim()?.toLongOrNull()
                ?: return@mapNotNull null // notices and advertisements are not posts
            if (number <= 0 || row.hasClass("notice")) return@mapNotNull null
            val anchor = row.select(".gall_tit a[href]").firstOrNull { link ->
                runCatching { ComicExtractors.canonicalUrl(link.absUrl("href")) == "https://m.dcinside.com/board/comic_new6/" + number }.getOrDefault(false)
            } ?: return@mapNotNull null
            val dateCell = row.selectFirst(".gall_date") ?: error("작성일 영역을 찾을 수 없습니다.")
            val day = date(dateCell.attr("title")) ?: date(dateCell.text()) ?: error("게시글 작성일 해석 실패: " + dateCell.text())
            val title = anchor.text().trim()
            if (title.isBlank()) null else Post("https://m.dcinside.com/board/comic_new6/" + number, title, day)
        }.distinctBy { it.url }
    }

    suspend fun scan(context: Context, from: LocalDate, progress: (Int, Int) -> Unit): Int = withContext(Dispatchers.IO) {
        check(scanLock.tryLock()) { "이미 탐색 중입니다." }
        var history: DCtoonHistoryRun? = null
        try {
            require(from <= today()) { "오늘 이후 날짜는 선택할 수 없습니다." }
            history = DCtoonSearchHistory.begin(context, from)
            reconcile(context)
            val allWorks = works(context)
            val works = allWorks.filter { it.enabled }
            val terms = works.associateWith { work -> (listOf(work.title) + work.aliases).map(::normalize).filter { it.isNotBlank() }.distinct() }
            val visited = mutableSetOf<String>()
            var added = 0
            var complete = false
            for (page in 1..MAX_PAGES) {
                coroutineContext.ensureActive()
                val doc = Jsoup.connect(LIST_URL + "&page=" + page)
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36")
                    .timeout(20000).maxBodySize(4 * 1024 * 1024).get()
                val posts = posts(doc)
                check(posts.isNotEmpty()) { "개념글 목록을 읽지 못했습니다. 페이지 " + page }
                val previous = checkNotNull(history)
                val existingRecommendations = lock.withLock { load(context); _items.value.associateBy { it.key } }
                val snapshot = posts.map { post ->
                    val normalized = normalize(post.title)
                    val matched = allWorks.filter { work ->
                        (listOf(work.title) + work.aliases).map(::normalize).any { it.isNotBlank() && normalized.contains(it) }
                    }
                    val downloaded = allWorks.filter { post.url in it.origins }
                    val relevant = (matched + downloaded).distinctBy { it.id }
                    val statuses = relevant.map { work ->
                        val status = when {
                            post.url in work.origins -> "이미 다운로드됨"
                            !work.enabled -> "탐색 비활성"
                            existingRecommendations[work.id.toString() + "|" + post.url]?.excluded == true -> "추천 제외"
                            existingRecommendations.containsKey(work.id.toString() + "|" + post.url) -> "기존 추천"
                            post.date < from || post.date > today() -> "기간 외"
                            else -> "매칭 성공"
                        }
                        work.title + ": " + status
                    }.ifEmpty { listOf(if (post.date < from || post.date > today()) "기간 외" else "미매칭") }
                    DCtoonHistoryPost(post.title, post.url, post.date.toString(), relevant.map { it.title }, statuses)
                }
                history = previous.copy(pages = page, posts = previous.posts + snapshot)
                DCtoonSearchHistory.checkpoint(context, checkNotNull(history))
                check(posts.any { visited.add(it.url) }.also { posts.forEach { post -> visited.add(post.url) } }) { "동일 페이지 반복 감지: " + page }
                val matches = posts.filter { it.date >= from && it.date <= today() }.flatMap { post ->
                    val normalized = normalize(post.title)
                    terms.filter { (work, names) -> post.url !in work.origins && names.any { normalized.contains(it) } }.keys.map { work ->
                        DCtoonRecommendation(work.id, work.folder, work.title, post.url, post.title, chapterName(post.title) ?: post.title, post.date.toString())
                    }
                }
                lock.withLock {
                    load(context)
                    val old = _items.value
                    val keys = old.map { it.key }.toHashSet()
                    val novel = matches.filter { keys.add(it.key) && enabled(context, it.mangaId) }
                    if (novel.isNotEmpty()) save(context, old + novel)
                    added += novel.size
                }
                progress(page, added)
                // A full page of older posts is the stopping boundary. Never follow child posts.
                if (posts.all { it.date < from }) { complete = true; break }
                val hasNext = doc.select("a[href]").any { link ->
                    val href = link.absUrl("href")
                    runCatching {
                        val uri = URI(href)
                        uri.host == "gall.dcinside.com" && uri.path.contains("/board/lists") &&
                            uri.rawQuery.orEmpty().split('&').contains("page=" + (page + 1))
                    }.getOrDefault(false)
                }
                // A full-sized page may use a scripted next control, so continue on a full page.
                if (!hasNext && posts.size < 30) { complete = true; break }
                delay(600)
            }
            check(complete) { "500페이지 제한에 도달했습니다. 기간을 줄여 다시 탐색하세요. 수집한 결과는 저장했습니다." }
            reconcile(context)
            prefs(context).edit().putString("last_scan", java.time.ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))).apply()
            history = checkNotNull(history).copy(status = "탐색 완료")
            DCtoonSearchHistory.checkpoint(context, checkNotNull(history))
            added
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                history?.let { DCtoonSearchHistory.checkpoint(context, it.copy(status = "탐색 중지")) }
            }
            throw e
        } catch (e: Exception) {
            history?.let { DCtoonSearchHistory.checkpoint(context, it.copy(status = "탐색 실패", error = e.message.orEmpty())) }
            throw e
        } finally { scanLock.unlock() }
    }
}
