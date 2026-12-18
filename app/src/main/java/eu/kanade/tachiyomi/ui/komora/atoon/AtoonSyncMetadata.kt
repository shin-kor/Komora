package eu.kanade.tachiyomi.ui.komora.atoon

import android.app.Application
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/** Recoverable standalone metadata updates. Never alter membership, chapter identity or downloaded files. */
internal object AtoonSyncMetadata {
    private val j = AtoonSyncJournal
    private fun JsonObject.optional(key: String) = get(key)?.jsonPrimitive?.contentOrNull

    suspend fun apply(
        db: AtoonDatabase,
        state: AtoonDatabase.SyncState,
        event: JsonObject,
        current: JsonObject,
        updated: JsonObject,
        comic: AtoonComic,
        clocks: JsonObject,
        resolution: JsonObject? = null,
    ) = withContext(NonCancellable) {
        val change = event.getValue("changes").jsonArray.single().jsonObject
        val key = j.str(change, "key")
        val entity = j.str(change, "entity")
        val field = change.getValue("value").jsonObject.entries.single()
        require(field.key in (if (entity == "original") j.originalFields else j.customFields))
        if (entity == "original") {
            require(field.value != JsonNull && (field.key !in listOf("authors", "tags") || field.value.jsonArray.isNotEmpty()))
            if (field.key == "pageCount") require(comic.pageCount?.let { it in 1..5000 } == true)
        }
        val manga = Injekt.get<MangaRepository>().getMangaBySourceId(AtoonSource.ID)
            .single { AtoonSyncSnapshot.originalId(it.url) == key }
        val grouped = j.memberState(current, key) == "grouped"
        require(manga.favorite != grouped && AtoonLibraryRepository.chapters(manga).single().url == manga.url)
        val original = j.section(updated, "original").getValue(key).jsonObject
        val custom = j.section(updated, "standalone")[key]?.jsonObject ?: j.objectOf()
        val titleOverride = if (grouped) manga.title.takeIf { it != db.comics(listOf(manga.url)).single().title } else custom.optional("titleOverride")
        val alias = custom.optional("chapterAlias")?.trim()
        require(titleOverride?.isNotBlank() != false && alias?.isNotBlank() != false)
        val targetTitle = titleOverride ?: comic.title
        val targetCover = if (entity == "original" && field.key == "thumbnailUrl") comic.coverUrl else manga.thumbnailUrl
        // The baseline records only local canonical fields (never the other side's unsupported metadata).
        val baseline = j.parse(state.snapshot)
        val canonicalCustom = j.objectOf("titleOverride" to (titleOverride?.takeIf { it != comic.title }?.let(j::text) ?: JsonNull),
            "chapterAlias" to (alias?.let(j::text) ?: JsonNull))
        val originalTarget = j.setSection(baseline, "original", key, original)
        val target = if (grouped) originalTarget else j.setSection(originalTarget, "standalone", key, canonicalCustom)
        val plan = j.objectOf(
            "kind" to j.text("sync-metadata"), "event" to event, "target" to target, "clocks" to clocks,
            "url" to j.text(manga.url), "oldTitle" to j.text(manga.title), "newTitle" to j.text(targetTitle),
            "oldCover" to (manga.thumbnailUrl?.let(j::text) ?: JsonNull), "newCover" to (targetCover?.let(j::text) ?: JsonNull),
            "original" to original, "alias" to (alias?.let(j::text) ?: JsonNull),
            "grouped" to kotlinx.serialization.json.JsonPrimitive(grouped),
            "resolution" to (resolution ?: JsonNull),
        )
        check(j.memberState(current, key) in listOf("standalone", "grouped"))
        db.prepareMerge(plan.toString())
        recover(db, plan)
    }

    suspend fun editNames(db: AtoonDatabase, mangaId: Long, title: String, alias: String) = withContext(NonCancellable) {
        val manga = Injekt.get<MangaRepository>().getMangaById(mangaId)
        require(manga.favorite && manga.source == AtoonSource.ID && AtoonLibraryRepository.chapters(manga).single().url == manga.url)
        val comic = db.comics(listOf(manga.url)).single()
        val newTitle = title.trim().ifBlank { comic.title }
        val plan = j.objectOf(
            "kind" to j.text("local-metadata"), "url" to j.text(manga.url),
            "oldTitle" to j.text(manga.title), "newTitle" to j.text(newTitle),
            "oldCover" to (manga.thumbnailUrl?.let(j::text) ?: JsonNull),
            "newCover" to (manga.thumbnailUrl?.let(j::text) ?: JsonNull),
            "alias" to j.text(alias.trim()),
        )
        db.prepareMerge(plan.toString())
        recover(db, plan)
    }

    suspend fun recover(db: AtoonDatabase, plan: JsonObject) {
        val repo = Injekt.get<MangaRepository>()
        val url = j.str(plan, "url")
        val manga = checkNotNull(repo.getMangaByUrlAndSourceId(url, AtoonSource.ID))
        val grouped = plan["grouped"] == kotlinx.serialization.json.JsonPrimitive(true)
        require(manga.favorite != grouped && AtoonLibraryRepository.chapters(manga).single().url == url)
        val oldTitle = j.str(plan, "oldTitle")
        val newTitle = j.str(plan, "newTitle")
        val oldCover = plan.optional("oldCover")
        val newCover = plan.optional("newCover")
        require((manga.title == oldTitle && manga.thumbnailUrl == oldCover) ||
            (manga.title == newTitle && manga.thumbnailUrl == newCover)) { "메타데이터 복구 충돌" }
        if (manga.title != newTitle || manga.thumbnailUrl != newCover) {
            Injekt.get<DatabaseHandler>().await(inTransaction = true) {
                val actual = mangasQueries.getMangaById(manga.id).executeAsOne()
                check(actual.favorite != grouped && actual.title == oldTitle && actual.thumbnail_url == oldCover)
                mangasQueries.updateLogicalCollection(newTitle, newCover, manga.id)
            }
        }
        if (j.str(plan, "kind") == "local-metadata") {
            val key = checkNotNull(AtoonSyncSnapshot.originalId(url))
            db.recordManualEdit(listOf("standalone/$key/titleOverride", "standalone/$key/chapterAlias")) {
                db.setAlias(manga.id, url, plan.optional("alias").orEmpty())
                db.clearMerge()
            }
            return
        }
        val original = plan.getValue("original").jsonObject
        val oldComic = db.comics(listOf(url)).single()
        fun strings(key: String) = original[key]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        val comic = oldComic.copy(
            detailUrl = j.str(original, "sourceUrl"), title = j.str(original, "title"),
            coverUrl = original.optional("thumbnailUrl"), authors = strings("authors"), tags = strings("tags"),
        )
        val event = plan.getValue("event").jsonObject
        val id = j.str(event, "eventId")
        val state = checkNotNull(db.syncState())
        val pageCount = original["pageCount"]?.jsonPrimitive?.intOrNull
        val change = event.getValue("changes").jsonArray.single().jsonObject
        if (j.str(change, "entity") == "original" && "pageCount" in change.getValue("value").jsonObject) {
            require(pageCount != null && pageCount in 1..5000)
            AtoonRepository.get(Injekt.get<Application>()).rememberPageCount(url, pageCount, durable = true)
        }
        db.finishManualEvent(state, id, event.toString(), plan.getValue("target").toString(), plan.getValue("clocks").toString(), plan["resolution"]?.takeUnless { it == JsonNull }?.toString()) {
            db.putComics(listOf(comic))
            if (!grouped) db.setAlias(manga.id, url, plan.optional("alias").orEmpty())
            db.clearMerge()
        }
    }
}
// KMK <--
