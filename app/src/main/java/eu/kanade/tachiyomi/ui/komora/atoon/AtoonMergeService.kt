package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.Context
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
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

    suspend fun merge(context: Context, db: AtoonDatabase, ids: Set<Long>, targetId: Long): Long = withContext(NonCancellable) {
        recover(db)
        require(ids.size >= 2 && targetId in ids) { "병합할 작품을 두 개 이상 선택하세요." }
        val mangas = Injekt.get<MangaRepository>()
        val chapters = Injekt.get<ChapterRepository>()
        val selected = ids.map { mangas.getMangaById(it) }
        require(selected.all { it.favorite && it.source == AtoonSource.ID }) { "이번 단계에서는 개별 원본 작품만 병합할 수 있습니다." }
        val target = selected.single { it.id == targetId }
        val ordered = listOf(target) + selected.filterNot { it.id == targetId }.sortedBy { it.id }
        val rows = ordered.map { work ->
            val members = chapters.getChapterByMangaId(work.id)
            require(members.size == 1 && members.single().url == work.url) { "기존 물리적 병합 작품은 아직 전환할 수 없습니다." }
            val chapter = members.single()
            require(AtoonLibraryRepository.owner(chapter.url)?.id == work.id) { "회차 소속이 변경되었습니다." }
            work to chapter
        }
        require(rows.map { it.second.url }.distinct().size == rows.size) { "동일 원본 회차가 중복되어 있습니다." }
        val url = AtoonLibraryRepository.GROUP_PREFIX + java.util.UUID.randomUUID().toString()
        val flags = (target.chapterFlags and Manga.CHAPTER_SORTING_MASK.inv()) or Manga.CHAPTER_SORTING_CUSTOM
        Injekt.get<DatabaseHandler>().await(inTransaction = true) {
            for ((work, chapter) in rows) {
                val current = mangasQueries.getMangaById(work.id).executeAsOne()
                check(current.favorite && current.source == AtoonSource.ID)
                val currentChapter = chaptersQueries.getChapterById(chapter.id).executeAsOne()
                check(currentChapter.manga_id == work.id && currentChapter.url == chapter.url)
            }
            mangasQueries.insertLogicalCollection(exh.source.MERGED_SOURCE_ID, url, flags, System.currentTimeMillis(), targetId)
            val group = mangasQueries.selectLastInsertedRowId().executeAsOne()
            mangas_categoriesQueries.copyCollectionCategories(group, targetId)
            rows.forEachIndexed { index, (work, _) ->
                mergedQueries.insert(
                    infoManga = index == 0, getChapterUpdates = false, chapterSortMode = 0,
                    chapterPriority = index.toLong(), downloadChapters = false,
                    mergeId = group, mergeUrl = url, mangaId = work.id, mangaUrl = work.url, mangaSource = work.source,
                )
                mangasQueries.setMergedWorkFavorite(false, work.id)
            }
            mergedQueries.insert(
                infoManga = false, getChapterUpdates = false, chapterSortMode = 0, chapterPriority = -1,
                downloadChapters = false, mergeId = group, mergeUrl = url, mangaId = group,
                mangaUrl = url, mangaSource = exh.source.MERGED_SOURCE_ID,
            )
            group
        }
    }
}
