package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.chapter.repository.ChapterRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Apply one validated structure event without moving or deleting original chapters/files. */
internal object AtoonSyncStructure {
    private val j = AtoonSyncJournal
    private val mangas get() = Injekt.get<MangaRepository>()
    private val database get() = Injekt.get<DatabaseHandler>()
    private fun members(group: JsonObject?) = group?.get("members")?.jsonArray?.map { it.jsonObject }.orEmpty()
    private fun memberIds(group: JsonObject?) = members(group).map { j.str(it, "originalId") }
    private fun groupUrl(db: AtoonDatabase, key: String) = db.syncLocalGroupUrl(key) ?: AtoonLibraryRepository.GROUP_PREFIX + j.uuid(key)
    private fun get(snapshot: JsonObject, entity: String, key: String) = j.section(snapshot, entity)[key]?.jsonObject

    // Read only affected rows. Alias values live in the second DB and are finalized separately.
    private suspend fun commonImage(urls: JsonObject, groups: JsonObject): JsonObject {
        val rows = mutableMapOf<String, JsonElement>()
        urls.forEach { (key, value) ->
            val manga = mangas.getMangaByUrlAndSourceId(value.jsonPrimitive.content, AtoonSource.ID)
            rows[key] = JsonPrimitive(checkNotNull(manga).favorite)
        }
        val groupRows = mutableMapOf<String, JsonElement>()
        for ((key, value) in groups) {
            val url = value.jsonPrimitive.content
            val manga = mangas.getMangaByUrlAndSourceId(url, exh.source.MERGED_SOURCE_ID)
            if (manga == null || !manga.favorite) continue
            val refs = database.await {
                mergedQueries.selectByMergeId(manga.id).executeAsList()
                    .filter { it.manga_source == AtoonSource.ID }.sortedBy { it.chapter_priority }
            }
            val representative = refs.singleOrNull { it.info_manga } ?: error("Invalid collection representative")
            groupRows[key] = j.objectOf("title" to j.text(manga.title),
                "representative" to j.text(checkNotNull(AtoonSyncSnapshot.originalId(representative.manga_url))),
                "members" to JsonArray(refs.map { j.text(checkNotNull(AtoonSyncSnapshot.originalId(it.manga_url))) }))
        }
        return j.objectOf("favorites" to JsonObject(rows), "groups" to JsonObject(groupRows))
    }

    private fun expectedImage(snapshot: JsonObject, urls: JsonObject, groupUrls: JsonObject): JsonObject {
        val rows = urls.keys.associateWith { key ->
            JsonPrimitive(get(snapshot, "membership", key)?.get("state") == j.text("standalone"))
        }
        val groups = groupUrls.keys.mapNotNull { key ->
            val group = get(snapshot, "group", key) ?: return@mapNotNull null
            key to j.objectOf("title" to group.getValue("title"), "representative" to group.getValue("representative"),
                "members" to JsonArray(memberIds(group).map(j::text)))
        }.toMap()
        return j.objectOf("favorites" to JsonObject(rows), "groups" to JsonObject(groups))
    }

    suspend fun apply(db: AtoonDatabase, current: JsonObject, target: JsonObject, event: JsonObject, revisions: JsonObject, initial: Boolean = false, resolution: JsonObject? = null) = withContext(NonCancellable) {
        val beforeGroups = j.section(current, "group"); val afterGroups = j.section(target, "group")
        val changedGroups = (beforeGroups.keys + afterGroups.keys).filter { beforeGroups[it] != afterGroups[it] }
        val beforeMembers = j.section(current, "membership"); val afterMembers = j.section(target, "membership")
        val affected = (beforeMembers.keys + afterMembers.keys).filter { beforeMembers[it] != afterMembers[it] }.toMutableSet()
        changedGroups.forEach { key ->
            affected.addAll(memberIds(get(current, "group", key)))
            affected.addAll(memberIds(get(target, "group", key)))
        }
        val all = mangas.getMangaBySourceId(AtoonSource.ID).groupBy { AtoonSyncSnapshot.originalId(it.url) }
        val originals = affected.associateWith { key ->
            val row = all[key]?.singleOrNull() ?: error("원본 준비 또는 중복 확인 필요: $key")
            val chapters = Injekt.get<ChapterRepository>().getChapterByMangaId(row.id)
            require(chapters.size == 1 && AtoonSyncSnapshot.originalId(chapters.single().url) == key) {
                "물리적 병합 또는 미등록 원본은 먼저 정리해야 합니다: $key"
            }
            row
        }
        val urls = JsonObject(originals.mapValues { j.text(it.value.url) })
        val groupUrls = JsonObject(changedGroups.associateWith { j.text(groupUrl(db, it)) })
        val before = expectedImage(current, urls, groupUrls)
        val after = expectedImage(target, urls, groupUrls)
        require(commonImage(urls, groupUrls) == before) { "로컬 서재 구조가 변경되었습니다." }

        val oldGroups = changedGroups.associateWith { mangas.getMangaByUrlAndSourceId(groupUrl(db, it), exh.source.MERGED_SOURCE_ID) }
        // KMK -->
        val splitNames = if (initial) emptyMap() else originals.filterKeys { key ->
            get(current, "membership", key)?.get("state") == j.text("grouped") &&
                get(target, "membership", key)?.get("state") == j.text("standalone")
        }.mapValues { (_, row) ->
            // Use the locally cached original title, not another device's catalogue formatting.
            j.text(db.comics(listOf(row.url)).single().title)
        }
        val plan = j.objectOf("kind" to j.text("sync-structure"), "event" to event, "target" to target,
            "revisions" to revisions, "urls" to urls, "groupUrls" to groupUrls, "before" to before, "after" to after,
            "initial" to JsonPrimitive(initial), "splitNames" to JsonObject(splitNames), "resolution" to (resolution ?: kotlinx.serialization.json.JsonNull))
        // KMK <--
        db.prepareMerge(plan.toString())
        database.await(inTransaction = true) {
            // Recheck ownership immediately inside the common-DB write transaction.
            val activeRefs = mergedQueries.selectAll().executeAsList().filter { it.manga_source == AtoonSource.ID }
            originals.forEach { (key, row) ->
                val now = mangasQueries.getMangaById(row.id).executeAsOne()
                check(now.favorite == (beforeMembers[key]?.jsonObject?.get("state") == j.text("standalone")))
                val expectedGroup = beforeMembers[key]?.jsonObject?.get("groupId")?.jsonPrimitive?.contentOrNull
                val refs = activeRefs.filter {
                    it.manga_id == row.id &&
                        mangasQueries.getMangaById(it.merge_id).executeAsOne().favorite
                }
                if (expectedGroup == null) check(refs.isEmpty())
                else {
                    val expectedUrl = groupUrl(db, expectedGroup)
                    check(refs.size == 1 && refs.single().merge_url == expectedUrl)
                }
            }
            oldGroups.forEach { (key, row) ->
                if (row != null) {
                    val now = mangasQueries.getMangaById(row.id).executeAsOne()
                    check(now.favorite == (key in beforeGroups))
                    val previous = get(current, "group", key)
                    if (previous != null) {
                        val refs = activeRefs.filter { it.merge_id == row.id }.sortedBy { it.chapter_priority }
                        check(now.title == j.str(previous, "title"))
                        check(refs.map { AtoonSyncSnapshot.originalId(it.manga_url) } == memberIds(previous))
                        check(refs.singleOrNull { it.info_manga }?.manga_url?.let(AtoonSyncSnapshot::originalId) == j.str(previous, "representative"))
                    }
                    mergedQueries.deleteByMergeId(row.id)
                    mangasQueries.setMergedWorkFavorite(false, row.id)
                }
            }
            for (key in changedGroups) {
                val group = get(target, "group", key) ?: continue
                val representative = originals.getValue(j.str(group, "representative"))
                val url = groupUrl(db, key)
                val id = oldGroups[key]?.id ?: run {
                    val flags = (representative.chapterFlags and Manga.CHAPTER_SORTING_MASK.inv()) or Manga.CHAPTER_SORTING_CUSTOM
                    mangasQueries.insertLogicalCollection(exh.source.MERGED_SOURCE_ID, url, flags, System.currentTimeMillis(), representative.id)
                    val inserted = mangasQueries.selectLastInsertedRowId().executeAsOne()
                    mangas_categoriesQueries.copyCollectionCategories(inserted, representative.id)
                    inserted
                }
                mangasQueries.setMergedWorkFavorite(true, id)
                mangasQueries.updateLogicalCollection(j.str(group, "title"), representative.thumbnailUrl, id)
                memberIds(group).forEachIndexed { index, oid ->
                    val original = originals.getValue(oid)
                    mergedQueries.insert(oid == j.str(group, "representative"), false, 0, index.toLong(), false,
                        id, url, original.id, original.url, original.source)
                }
                mergedQueries.insert(false, false, 0, -1, false, id, url, id, url, exh.source.MERGED_SOURCE_ID)
            }
            originals.forEach { (key, row) ->
                mangasQueries.setMergedWorkFavorite(afterMembers[key]?.jsonObject?.get("state") == j.text("standalone"), row.id)
                // KMK -->
                splitNames[key]?.let { mangasQueries.updateLogicalCollection(it.jsonPrimitive.content, row.thumbnailUrl, row.id) }
                // KMK <--
            }
        }
        recover(db, plan)
        if (initial) check(commonImage(urls, groupUrls) == after) { "최초 병합 적용 미완료" }
        else check(db.syncInbox(j.str(event, "eventId")) != null) { "동기화 병합 적용 미완료" }
    }

    suspend fun recover(db: AtoonDatabase, plan: JsonObject) {
        val urls = plan.getValue("urls").jsonObject
        val groupUrls = plan.getValue("groupUrls").jsonObject
        val actual = commonImage(urls, groupUrls)
        if (actual != plan.getValue("after")) {
            check(actual == plan.getValue("before")) { "동기화 병합 복구 상태 불일치" }
            db.clearMerge() // Common transaction did not commit; event remains retryable.
            return
        }
        val target = plan.getValue("target").jsonObject
        val groups = mutableMapOf<Long, Map<String, String>>()
        val retired = mutableListOf<Long>()
        for ((key, url) in groupUrls) {
            val manga = mangas.getMangaByUrlAndSourceId(url.jsonPrimitive.content, exh.source.MERGED_SOURCE_ID)
            val group = get(target, "group", key)
            if (group == null) { manga?.let { retired.add(it.id) }; continue }
            val aliases = members(group).mapNotNull { member ->
                val alias = member.getValue("alias").jsonPrimitive.contentOrNull ?: return@mapNotNull null
                urls.getValue(j.str(member, "originalId")).jsonPrimitive.content to alias
            }.toMap()
            groups[checkNotNull(manga).id] = aliases
        }
        if (plan["initial"] == JsonPrimitive(true)) {
            check(retired.isEmpty())
            db.finishInitialStructure(groups)
            return
        }
        // KMK -->
        for (key in plan["splitNames"]?.jsonObject?.keys.orEmpty()) {
            val manga = checkNotNull(mangas.getMangaByUrlAndSourceId(urls.getValue(key).jsonPrimitive.content, AtoonSource.ID))
            groups[manga.id] = emptyMap()
        }
        // KMK <--
        val event = plan.getValue("event").jsonObject
        db.finishSyncStructure(j.str(event, "eventId"), event.toString(), target.toString(),
            plan.getValue("revisions").toString(), groups, retired, plan["resolution"]?.takeUnless { it == kotlinx.serialization.json.JsonNull }?.toString())
    }
}

