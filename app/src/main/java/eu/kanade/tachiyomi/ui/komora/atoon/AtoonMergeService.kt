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
        // KMK -->
        if (plan.optString("kind") in listOf("sync-metadata", "local-metadata")) {
            AtoonSyncMetadata.recover(db, AtoonSyncJournal.parse(raw))
            return
        }
        // KMK <--
        if (plan.optString("kind") == "sync-structure") {
            AtoonSyncStructure.recover(db, AtoonSyncJournal.parse(raw))
            return
        }
        if (plan.optString("kind") == "aliases") {
            recoverAliases(db, plan)
            return
        }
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

    private fun aliasPlan(url: String, names: Map<String, String>, retired: List<Long>, groupId: Long? = null, order: List<Long> = emptyList(), title: String = "", cover: String? = null): String =
        JSONObject().put("kind", "aliases").put("url", url).put("names", JSONObject(names))
            .put("retired", org.json.JSONArray(retired)).put("groupId", groupId ?: -1L)
            .put("order", org.json.JSONArray(order)).put("title", title).put("cover", cover ?: JSONObject.NULL).toString()

    private suspend fun recoverAliases(db: AtoonDatabase, plan: JSONObject) {
        val mangas = Injekt.get<MangaRepository>()
        val id = plan.getLong("groupId")
        val group = if (id >= 0L) mangas.getMangaById(id)
            else mangas.getMangaByUrlAndSourceId(plan.getString("url"), exh.source.MERGED_SOURCE_ID)
        if (group == null) {
            db.clearMerge()
            return
        }
        val expected = plan.getJSONArray("order").let { a -> List(a.length()) { a.getLong(it) } }
        val committed = if (id < 0L) group.favorite else if (expected.size < 2) !group.favorite else {
            group.favorite && group.title == plan.getString("title") &&
                group.thumbnailUrl == (if (plan.isNull("cover")) null else plan.getString("cover")) &&
                AtoonLibraryRepository.chapters(group).map { it.mangaId } == expected
        }
        if (!committed) {
            // Common DB transaction did not apply the requested structure.
            db.clearMerge()
            return
        }
        val names = plan.getJSONObject("names")
        val members = if (group.favorite) AtoonLibraryRepository.chapters(group).map { it.url }.toSet() else emptySet()
        val aliases = names.keys().asSequence().filter { it in members }.associateWith { names.getString(it) }
        val retired = plan.getJSONArray("retired").let { a -> List(a.length()) { a.getLong(it) } }
        db.finishAliasOperation(group.id, aliases, retired)
    }

    private suspend fun originals(work: Manga): List<Manga> {
        val mangas = Injekt.get<MangaRepository>()
        val chapters = Injekt.get<ChapterRepository>()
        val entries = AtoonLibraryRepository.chapters(work)
        require(entries.isNotEmpty()) { "회차가 없는 작품입니다." }
        val result = entries.map { chapter ->
            val original = mangas.getMangaById(chapter.mangaId)
            require(original.source == AtoonSource.ID && original.url == chapter.url &&
                chapters.getChapterByMangaId(original.id).size == 1) { "먼저 기존 물리적 병합 작품을 전환하세요." }
            original
        }
        require(result.map { it.id }.distinct().size == result.size)
        return result
    }

    suspend fun merge(context: Context, db: AtoonDatabase, ids: Set<Long>, targetId: Long): Long = withContext(NonCancellable) {
        recover(db)
        require(ids.size >= 2 && targetId in ids) { "병합할 작품을 두 개 이상 선택하세요." }
        val mangas = Injekt.get<MangaRepository>()
        val selected = ids.map { mangas.getMangaById(it) }
        require(selected.all { it.favorite && AtoonLibraryRepository.isWork(it) })
        val target = selected.single { it.id == targetId }
        val ordered = listOf(target) + selected.filterNot { it.id == targetId }.sortedBy { it.id }
        val rows = ordered.flatMap { originals(it) }
        require(rows.map { it.id }.distinct().size == rows.size && rows.map { it.url }.distinct().size == rows.size) { "중복 원본이 있습니다." }
        val membership = AtoonLibraryRepository.memberships(mangas.getFavorites())
        require(rows.all { membership[it.url]?.id in ids }) { "회차 소속이 변경되었습니다." }
        val url = AtoonLibraryRepository.GROUP_PREFIX + java.util.UUID.randomUUID().toString()
        val flags = (target.chapterFlags and Manga.CHAPTER_SORTING_MASK.inv()) or Manga.CHAPTER_SORTING_CUSTOM
        val inherited = ordered.filter(AtoonLibraryRepository::isGroup).flatMap { db.aliases(it.id).entries }.associate { it.key to it.value }
        db.prepareMerge(aliasPlan(url, inherited, ordered.filter(AtoonLibraryRepository::isGroup).map { it.id }))
        val groupId = Injekt.get<DatabaseHandler>().await(inTransaction = true) {
            selected.forEach { work ->
                check(mangasQueries.getMangaById(work.id).executeAsOne().favorite)
                if (AtoonLibraryRepository.isGroup(work)) {
                    val expected = rows.filter { membership[it.url]?.id == work.id }.map { it.id }.toSet()
                    val actual = mergedQueries.selectByMergeId(work.id).executeAsList()
                        .filter { it.manga_source == AtoonSource.ID }.mapNotNull { it.manga_id }.toSet()
                    check(actual == expected) { "그룹 구성이 변경되었습니다." }
                }
            }
            mangasQueries.insertLogicalCollection(exh.source.MERGED_SOURCE_ID, url, flags, System.currentTimeMillis(), targetId)
            val group = mangasQueries.selectLastInsertedRowId().executeAsOne()
            mangas_categoriesQueries.copyCollectionCategories(group, targetId)
            rows.forEachIndexed { index, work ->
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
            selected.forEach { work ->
                if (AtoonLibraryRepository.isGroup(work)) mergedQueries.deleteByMergeId(work.id)
                mangasQueries.setMergedWorkFavorite(false, work.id)
            }
            group
        }
        recover(db)
        groupId
    }

    // Explicit conversion only: all originals must still exist and no potentially relocated files may exist.
    suspend fun migrateLegacy(context: Context, db: AtoonDatabase, id: Long): Long = withContext(NonCancellable) {
        recover(db)
        val mangas = Injekt.get<MangaRepository>()
        val chapters = Injekt.get<ChapterRepository>()
        val work = mangas.getMangaById(id)
        require(work.favorite && work.source == AtoonSource.ID)
        val members = chapters.getChapterByMangaId(id).sortedBy { it.sourceOrder }
        require(members.size > 1 && members.map { it.url }.distinct().size == members.size)
        val all = mangas.getMangaBySourceId(AtoonSource.ID).groupBy { it.url }
        val rows = members.map { chapter ->
            val original = all[chapter.url]?.singleOrNull() ?: error("원본 작품을 정확히 복원할 수 없습니다.")
            require(original.id == id || (!original.favorite && chapters.getChapterByMangaId(original.id).isEmpty())) {
                "원본에 별도 회차가 존재합니다. 전환을 중단했습니다."
            }
            require(chapters.getChapterByUrl(chapter.url).map { it.id } == listOf(chapter.id)) { "중복 회차가 존재합니다." }
            original to chapter
        }
        require(rows.any { it.first.id == id })
        val provider = Injekt.get<eu.kanade.tachiyomi.data.download.DownloadProvider>()
        val downloads = Injekt.get<eu.kanade.tachiyomi.data.download.DownloadManager>()
        val root = Injekt.get<tachiyomi.domain.storage.service.StorageManager>().getDownloadsDirectory()
        require(root != null && root.isDirectory) { "다운로드 저장소를 확인할 수 없습니다." }
        require(rows.none { (original, chapter) ->
            provider.findMangaDir(original.ogTitle, AtoonSource) != null || downloads.getQueuedDownloadOrNull(chapter.id) != null
        }) { "다운로드 폴더 또는 대기열이 있어 안전을 위해 전환하지 않았습니다." }
        val url = AtoonLibraryRepository.GROUP_PREFIX + "legacy-" + id
        val flags = (work.chapterFlags and Manga.CHAPTER_SORTING_MASK.inv()) or Manga.CHAPTER_SORTING_CUSTOM
        // The old work-rating row is retained; the new group reads its rating as a fallback.
        Injekt.get<DatabaseHandler>().await(inTransaction = true) {
            check(mangasQueries.getMangaById(id).executeAsOne().favorite)
            mangasQueries.insertLogicalCollection(exh.source.MERGED_SOURCE_ID, url, flags, System.currentTimeMillis(), id)
            val group = mangasQueries.selectLastInsertedRowId().executeAsOne()
            mangas_categoriesQueries.copyCollectionCategories(group, id)
            rows.forEachIndexed { index, (original, chapter) ->
                val current = chaptersQueries.getChapterById(chapter.id).executeAsOne()
                check(current.manga_id == id && current.url == chapter.url)
                chaptersQueries.moveExistingChapter(original.id, 0, 1.0, chapter.id)
                mangasQueries.setMergedWorkFavorite(false, original.id)
                mergedQueries.insert(
                    infoManga = original.id == id, getChapterUpdates = false, chapterSortMode = 0,
                    chapterPriority = index.toLong(), downloadChapters = false,
                    mergeId = group, mergeUrl = url, mangaId = original.id, mangaUrl = original.url, mangaSource = original.source,
                )
            }
            mergedQueries.insert(false, false, 0, -1, false, group, url, group, url, exh.source.MERGED_SOURCE_ID)
            group
        }
    }

    // Edit only the collection itself and its mapping. Detached members remain intact.
    suspend fun edit(db: AtoonDatabase, groupId: Long, title: String, coverId: Long?, orderedIds: List<Long>, detached: Map<Long, Boolean>, aliases: Map<String, String>): Boolean = withContext(NonCancellable) {
        recover(db)
        val mangas = Injekt.get<MangaRepository>()
        val group = mangas.getMangaById(groupId)
        require(group.favorite && AtoonLibraryRepository.isGroup(group))
        val current = originals(group)
        val currentIds = current.map { it.id }.toSet()
        require(orderedIds.distinct().size == orderedIds.size && orderedIds.toSet().intersect(detached.keys).isEmpty())
        require(orderedIds.toSet() + detached.keys == currentIds) { "구성 작품이 변경되었습니다." }
        require(title.isNotBlank())
        require(coverId == null || coverId in orderedIds)
        // A one-member collection is dissolved; its remaining member returns to the library.
        val dissolve = orderedIds.size < 2
        val restore = detached.filterValues { it }.keys + if (dissolve) orderedIds else emptyList()
        val cover = coverId?.let { mangas.getMangaById(it) }
        val thumbnail = cover?.thumbnailUrl ?: group.thumbnailUrl
        val remainingUrls = current.filter { it.id in orderedIds }.map { it.url }.toSet()
        db.prepareMerge(aliasPlan(group.url, if (dissolve) emptyMap() else aliases.filterKeys { it in remainingUrls },
            emptyList(), groupId, orderedIds, title.trim(), thumbnail))
        Injekt.get<DatabaseHandler>().await(inTransaction = true) {
            check(mangasQueries.getMangaById(groupId).executeAsOne().favorite)
            val refs = mergedQueries.selectByMergeId(groupId).executeAsList()
            check(refs.filter { it.manga_source == AtoonSource.ID }.mapNotNull { it.manga_id }.toSet() == currentIds)
            if (dissolve) {
                mergedQueries.deleteByMergeId(groupId)
                mangasQueries.setMergedWorkFavorite(false, groupId)
            } else {
                refs.filter { it.manga_source == AtoonSource.ID }.forEach { ref ->
                    val index = orderedIds.indexOf(ref.manga_id)
                    if (index < 0) mergedQueries.deleteById(ref._id)
                    else mergedQueries.updateSettingsById(
                        id = ref._id, getChapterUpdates = false, downloadChapters = false,
                        infoManga = ref.manga_id == coverId, chapterPriority = index.toLong(), chapterSortMode = 0,
                    )
                }
                mangasQueries.updateLogicalCollection(title.trim(), cover?.thumbnailUrl ?: group.thumbnailUrl, groupId)
            }
            restore.forEach { mangasQueries.setMergedWorkFavorite(true, it) }
        }
        recover(db)
        !dissolve
    }
}


