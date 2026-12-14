package eu.kanade.tachiyomi.ui.komora

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.notificationBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.UUID

internal data class ImportEntry(val url: String, val name: String? = null, val images: List<String>? = null, val referrer: String? = null, val pageTitle: String? = null, val selectedPages: Boolean = false)

class KomoraDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val jobId = inputData.getString("job").orEmpty()
    private var current = 0
    private var total = 0
    private var status = "다운로드 준비"
    private var pageDone = 0
    private var pageTotal = 0

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground()

    private fun foreground(): ForegroundInfo {
        val notification = applicationContext.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_PROGRESS) {
            setContentTitle("Komora 다운로드")
            setContentText(status)
            setSmallIcon(android.R.drawable.stat_sys_download)
            setOngoing(true)
            setProgress(if (pageTotal > 0) pageTotal else total, if (pageTotal > 0) pageDone else current, total == 0)
            addAction(android.R.drawable.ic_menu_close_clear_cancel, "취소", WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
        }.build()
        return ForegroundInfo(
            0x4b4f0000 + (jobId.hashCode() and 0xffff),
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = File(folder(applicationContext), "$jobId.json")
            if (!file.isFile) return@withLock Result.failure()
            try {
                val data = JSONObject(file.readText())
                if (data.optBoolean("removed")) return@withLock Result.failure(workDataOf("error" to "삭제된 작품의 다운로드입니다."))
                val entries = data.getJSONArray("entries")
                val title = data.optString("title")
                val group = data.optBoolean("group")
                var target = data.optString("target").ifBlank { null }
                val importer = UrlComicImporter(Injekt.get<StorageManager>())
                total = entries.length()
                current = data.optInt("next")
                setForeground(getForegroundInfo())
                val failures = data.optJSONArray("failures") ?: JSONArray()
                while (current < total) {
                    val entry = entries.getJSONObject(current)
                    val url = entry.getString("url")
                    val name = entry.optString("name").ifBlank { url }
                    try {
                        val canonical = ComicExtractors.canonicalUrl(url)
                        val existing = target
                        val already = existing != null && KomoraLibrary.origins(existing).any {
                            runCatching { ComicExtractors.storedOriginIdentity(it) == canonical }.getOrDefault(false)
                        }
                        if (!already) {
                            val cached = entry.optJSONArray("images")
                            val referrer = entry.optString("referrer")
                            val cachedComic = if (cached != null && referrer.isNotBlank() &&
                                ComicExtractors.requireExtractor(referrer) == ComicExtractors.requireExtractor(url)) {
                                ExtractedComic(DCtoonSource.NAME, canonical, referrer, entry.optString("pageTitle").ifBlank { name },
                                    List(cached.length()) { cached.getString(it) })
                            } else null
                            val comic = cachedComic ?: importer.inspect(url)
                            val chapterName = entry.optString("name").ifBlank { chapterName(comic.title) ?: comic.title }
                            val workTitle = title.ifBlank { comic.title }
                            val pages = if (cachedComic != null) comic.images else cached?.let { array ->
                                List(array.length()) { array.getString(it) }
                            } ?: comic.images
                            require(pages.isNotEmpty()) { "이미지 0개" }
                            require(pages.size <= 200) { "이미지 200개 제한 초과" }
                            val found = if (existing == null) importer.findImportedWork(comic, workTitle) else null
                            val progress: (Int, Int) -> Unit = { done, count ->
                                status = workTitle + " · " + chapterName + " (" + done + "/" + count + ")"
                                pageDone = done
                                pageTotal = count
                                setProgressAsync(workDataOf("done" to current, "total" to total, "status" to status, "pageDone" to done, "pageTotal" to count))
                                setForegroundAsync(foreground())
                            }
                            val saved = found ?: try {
                                importer.save(comic, workTitle, pages, chapterName, existing, data.optInt("parallelism", 3), progress)
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                if (cachedComic == null) throw e
                                val fresh = importer.inspect(url)
                                val refreshed = if (entry.optBoolean("selectedPages")) fresh.images.filter { it in pages } else fresh.images
                                require(refreshed.isNotEmpty()) { "이미지 주소 갱신 후 선택한 이미지 없음" }
                                importer.save(fresh, workTitle, refreshed, chapterName, existing, data.optInt("parallelism", 3), progress)
                            }
                            if (existing == null) {
                                val coverUrl = data.optString("coverUrl")
                                val coverReferrer = data.optString("coverReferrer")
                                if (coverUrl.isNotBlank() && coverReferrer.isNotBlank()) {
                                    try { importer.saveIndexCover(saved, coverUrl, coverReferrer) }
                                    catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { }
                                }
                            }
                            // Save group target before registration so a registration failure can be retried safely.
                            if (group) {
                                target = saved
                                data.put("target", target)
                                write(file, data)
                            }
                            val mainUrl = data.optString("mainUrl")
                            if (mainUrl.isNotBlank()) {
                                try { KomoraLibrary.rememberMainOrigin(saved, mainUrl) }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { }
                            }
                            KomoraLibrary.register(saved, workTitle)
                        } else {
                            KomoraLibrary.register(checkNotNull(existing), title.ifBlank { name })
                        }
                        val completedTarget = target
                        if (completedTarget != null) {
                            try { DCtoonRecommendations.downloaded(applicationContext, completedTarget, canonical) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { /* Reconciliation will remove it on next tab open. */ }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        failures.put(JSONObject().put("index", current).put("url", url).put("name", name)
                            .put("error", (e.message ?: "다운로드 실패").take(500)))
                    }
                    current++
                    pageDone = 0
                    pageTotal = 0
                    data.put("next", current).put("target", target.orEmpty()).put("failures", failures)
                    write(file, data)
                    status = current.toString() + "/" + total + " · 실패 " + failures.length()
                    setProgress(workDataOf("done" to current, "total" to total, "status" to status))
                    setForeground(getForegroundInfo())
                }
                if (failures.length() > 0) Result.failure(workDataOf("error" to ("실패 회차 " + failures.length() + "개 · 다운로드 관리에서 재시도 가능"), "done" to current, "total" to total))
                else Result.success(workDataOf("done" to current, "total" to total))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(workDataOf("error" to (e.message ?: "다운로드 실패").take(500)))
            }
        }
    }

    companion object {
        const val TAG = "KomoraImport"
        private val mutex = Mutex()

        internal fun folder(context: Context) = File(context.filesDir, "komora-downloads").apply { mkdirs() }

        private fun write(file: File, data: JSONObject) {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(data.toString())
            check(tmp.renameTo(file)) { "다운로드 대기열 저장 실패" }
        }

        internal fun enqueue(
            context: Context,
            entries: List<ImportEntry>,
            title: String = "",
            target: String? = null,
            group: Boolean = target != null,
            parallelism: Int = 3,
            coverUrl: String? = null,
            coverReferrer: String? = null,
            mainUrl: String? = null,
        ) {
            require(entries.isNotEmpty())
            val job = UUID.randomUUID().toString()
            val array = JSONArray()
            entries.forEach { entry ->
                val item = JSONObject().put("url", entry.url).put("name", entry.name.orEmpty())
                entry.images?.let { item.put("images", JSONArray(it)) }
                entry.referrer?.let { item.put("referrer", it) }
                entry.pageTitle?.let { item.put("pageTitle", it) }
                item.put("selectedPages", entry.selectedPages)
                array.put(item)
            }
            write(File(folder(context), "$job.json"), JSONObject().put("entries", array).put("title", title)
                .put("target", target.orEmpty()).put("group", group).put("parallelism", parallelism.coerceIn(1, 5)).put("next", 0).put("coverUrl", coverUrl.orEmpty()).put("coverReferrer", coverReferrer.orEmpty()).put("mainUrl", mainUrl.orEmpty()))
            resume(context, job)
        }

        internal suspend fun <T> exclusive(action: suspend () -> T): T = mutex.withLock { action() }

        internal fun removeTargetJobs(context: Context, target: String) {
            val manager = WorkManager.getInstance(context)
            folder(context).listFiles().orEmpty().filter { it.extension == "json" }.forEach { file ->
                val data = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return@forEach
                if (data.optString("target") == target) {
                    data.put("removed", true)
                    write(file, data)
                    manager.cancelUniqueWork("$TAG:${file.nameWithoutExtension}")
                }
            }
        }

        internal fun retryFailures(context: Context, job: String, onlyIndex: Int? = null) {
            val data = runCatching { JSONObject(File(folder(context), "$job.json").readText()) }.getOrNull() ?: return
            if (data.optBoolean("removed")) return
            val failed = data.optJSONArray("failures") ?: return
            val entries = data.getJSONArray("entries")
            val retry = (0 until failed.length()).mapNotNull { pos ->
                val index = failed.getJSONObject(pos).optInt("index", -1)
                if (index !in 0 until entries.length() || (onlyIndex != null && onlyIndex != index)) return@mapNotNull null
                val item = entries.getJSONObject(index)
                val pages = if (item.optBoolean("selectedPages")) item.optJSONArray("images")?.let { arr ->
                    List(arr.length()) { arr.getString(it) }
                } else null
                ImportEntry(item.getString("url"), item.optString("name").ifBlank { null }, pages, selectedPages = item.optBoolean("selectedPages"))
            }
            if (retry.isNotEmpty()) enqueue(context, retry, data.optString("title"), data.optString("target").ifBlank { null },
                data.optBoolean("group"), data.optInt("parallelism", 3), data.optString("coverUrl").ifBlank { null }, data.optString("coverReferrer").ifBlank { null }, data.optString("mainUrl").ifBlank { null })
        }

        internal fun resume(context: Context, job: String) {
            val data = runCatching { JSONObject(File(folder(context), "$job.json").readText()) }.getOrNull() ?: return
            if (data.optBoolean("removed")) return
            if (data.optInt("next") >= (data.optJSONArray("entries")?.length() ?: 0) && (data.optJSONArray("failures")?.length() ?: 0) > 0) {
                retryFailures(context, job)
                return
            }
            val request = OneTimeWorkRequestBuilder<KomoraDownloadWorker>()
                .setInputData(workDataOf("job" to job))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(TAG)
                .addTag("$TAG:$job")
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$TAG:$job", ExistingWorkPolicy.KEEP, request)
        }
    }
}
