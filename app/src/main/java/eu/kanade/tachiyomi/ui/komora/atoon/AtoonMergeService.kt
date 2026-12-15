package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.Context
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal object AtoonMergeService {
    // Caller serializes all Atoon user-data writes.
    suspend fun recover(db: AtoonDatabase) {
        val raw = db.pendingMerge() ?: return
        val plan = JSONObject(raw)
        val target = plan.getLong("target")
        val sources = plan.getJSONArray("sources").let { a -> List(a.length()) { a.getLong(it) } }
        val ids = plan.getJSONArray("chapters").let { a -> List(a.length()) { a.getLong(it) } }
        val mangas = Injekt.get<MangaRepository>()
        val chapters = Injekt.get<ChapterRepository>()
        val targetWork = mangas.getMangaById(target)
        val states = sources.map { mangas.getMangaById(it) }
        val actual = ids.map { checkNotNull(chapters.getChapterById(it)) }
        if (targetWork.favorite && states.all { !it.favorite } && actual.all { it.mangaId == target }) {
            db.finishMerge(target, sources, plan.getLong("reads"))
        } else if (targetWork.favorite && states.all { it.favorite } && actual.any { it.mangaId != target }) {
            // Common DB changes were never committed. No Atoon user stats were changed.
            db.clearMerge()
        } else {
            error("병합 복구 상태가 일치하지 않습니다. 추가 변경을 중단했습니다.")
        }
    }

    suspend fun merge(context: Context, db: AtoonDatabase, ids: Set<Long>, targetId: Long) = withContext(NonCancellable) {
        recover(db)
        require(ids.size >= 2 && targetId in ids) { "병합할 작품을 두 개 이상 선택하세요." }
        val mangas = Injekt.get<MangaRepository>()
        val chapters = Injekt.get<ChapterRepository>()
        val works = ids.map { mangas.getMangaById(it) }
        require(works.all { it.favorite && it.source == AtoonSource.ID }) { "Atoon 서재 작품만 병합할 수 있습니다." }
        val target = works.single { it.id == targetId }
        val ordered = listOf(target) + works.filterNot { it.id == targetId }
        val groups = ordered.associateWith { chapters.getChapterByMangaId(it.id).sortedBy { chapter -> chapter.sourceOrder } }
        require(groups.values.all { it.isNotEmpty() }) { "회차가 없는 작품은 병합할 수 없습니다." }
        val all = groups.values.flatten()
        require(all.map { it.url }.distinct().size == all.size) { "동일 원본 회차가 중복되어 있습니다." }
        for (chapter in all) {
            val owner = AtoonLibraryRepository.owner(chapter.url)
            require(owner?.id == chapter.mangaId) { "회차 소속이 중복되었거나 변경되었습니다." }
        }
        // File migration is deliberately not enabled until storage-provider recovery is implemented.
        val root = Injekt.get<StorageManager>().getDownloadsDirectory()
        require(root != null && root.isDirectory) { "다운로드 저장소를 확인할 수 없습니다." }
        val provider = Injekt.get<DownloadProvider>()
        val downloader = Injekt.get<DownloadManager>()
        require(all.none { downloader.getQueuedDownloadOrNull(it.id) != null }) { "다운로드 대기열에 있는 작품은 병합할 수 없습니다." }
        require(works.none { provider.findMangaDir(it.ogTitle, AtoonSource) != null }) {
            "다운로드 폴더가 있는 작품은 아직 병합할 수 없습니다. 기존 파일은 변경하지 않았습니다."
        }
        db.seedMangaUsers(works.map { it.id to it.url })
        val users = db.mangaUserData()
        val reads = works.fold(0L) { sum, work -> Math.addExact(sum, users[work.id]?.reads ?: 0L) }
        val removed = ordered.drop(1).map { it.id }
        val payload = JSONObject().put("target", targetId).put("sources", JSONArray(removed))
            .put("chapters", JSONArray(all.map { it.id })).put("reads", reads).toString()
        db.prepareMerge(payload)
        try {
            Injekt.get<DatabaseHandler>().await(inTransaction = true) {
                // Revalidate the common rows inside the transaction.
                for (work in ordered) {
                    val current = mangasQueries.getMangaById(work.id).executeAsOne()
                    check(current.favorite && current.source == AtoonSource.ID)
                }
                for ((index, chapter) in all.withIndex()) {
                    val current = chaptersQueries.getChapterById(chapter.id).executeAsOne()
                    check(current.manga_id == chapter.mangaId && current.url == chapter.url)
                    chaptersQueries.moveExistingChapter(targetId, index.toLong(), (index + 1).toDouble(), chapter.id)
                }
                removed.forEach { mangasQueries.setMergedWorkFavorite(false, it) }
            }
            db.finishMerge(targetId, removed, reads)
        } catch (e: Exception) {
            recover(db)
            throw e
        }
    }
}
