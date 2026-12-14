package eu.kanade.tachiyomi.ui.komora

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

internal data class DCtoonHistoryPost(
    val page: Int,
    val title: String,
    val url: String,
    val date: String,
    val matched: List<String>,
    val statuses: List<String>,
)

internal data class DCtoonHistoryRun(
    val id: String,
    val started: String,
    val from: String,
    val until: String,
    val pages: Int = 0,
    val status: String = "탐색 중",
    val error: String = "",
    val posts: List<DCtoonHistoryPost> = emptyList(),
)

internal object DCtoonSearchHistory {
    private val lock = Mutex()
    private fun directory(context: Context) = File(context.filesDir, "komora-search-history").apply { mkdirs() }
    private fun file(context: Context, id: String): AtomicFile {
        require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false))
        return AtomicFile(File(directory(context), id + ".json"))
    }

    private fun decode(json: JSONObject, includePosts: Boolean = true): DCtoonHistoryRun {
        val list = json.optJSONArray("posts") ?: JSONArray()
        fun strings(array: JSONArray?): List<String> =
            if (array == null) emptyList() else (0 until array.length()).map { array.getString(it) }
        return DCtoonHistoryRun(json.getString("id"), json.getString("started"), json.getString("from"),
            json.getString("until"), json.optInt("pages"), json.optString("status"), json.optString("error"),
            if (!includePosts) emptyList() else (0 until list.length()).map { index ->
                val row = list.getJSONObject(index)
                DCtoonHistoryPost(row.getInt("page"), row.getString("title"), row.getString("url"),
                    row.getString("date"), strings(row.optJSONArray("matched")), strings(row.optJSONArray("statuses")))
            })
    }

    private fun read(context: Context, id: String): DCtoonHistoryRun =
        decode(JSONObject(file(context, id).openRead().bufferedReader().use { it.readText() }))

    private fun write(context: Context, run: DCtoonHistoryRun) {
        val list = JSONArray()
        run.posts.forEach { row ->
            list.put(JSONObject().put("page", row.page).put("title", row.title).put("url", row.url)
                .put("date", row.date).put("matched", JSONArray(row.matched)).put("statuses", JSONArray(row.statuses)))
        }
        val json = JSONObject().put("id", run.id).put("started", run.started).put("from", run.from)
            .put("until", run.until).put("pages", run.pages).put("status", run.status)
            .put("error", run.error).put("posts", list)
        val disk = file(context, run.id)
        val stream = disk.startWrite()
        try {
            stream.write(json.toString().toByteArray())
            disk.finishWrite(stream)
        } catch (e: Exception) {
            disk.failWrite(stream)
            throw e
        }
    }

    private fun ids(context: Context): List<String> = directory(context).listFiles().orEmpty()
        .map { it.name.removeSuffix(".bak").removeSuffix(".json") }
        .distinct().filter { runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) }

    suspend fun list(context: Context): List<DCtoonHistoryRun> = withContext(Dispatchers.IO) {
        lock.withLock { ids(context).map { read(context, it) }.sortedByDescending { it.started } }
    }

    suspend fun begin(context: Context, from: LocalDate): DCtoonHistoryRun = withContext(Dispatchers.IO) {
        lock.withLock {
            val now = ZonedDateTime.now(ZoneId.of("Asia/Seoul"))
            val run = DCtoonHistoryRun(UUID.randomUUID().toString(),
                now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")), from.toString(), now.toLocalDate().toString())
            write(context, run)
            ids(context).map { read(context, it) }.sortedByDescending { it.started }.drop(5)
                .forEach { file(context, it.id).delete() }
            run
        }
    }

    suspend fun checkpoint(context: Context, run: DCtoonHistoryRun) = withContext(Dispatchers.IO) {
        lock.withLock { write(context, run) }
    }

    suspend fun delete(context: Context, id: String) = withContext(Dispatchers.IO) {
        lock.withLock { file(context, id).delete() }
    }
}
