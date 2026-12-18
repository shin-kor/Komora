package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Local snapshot adapter for the ATKO/ATPC v1 entity model.
 * This is NOT an uploadable journal: revisions and tombstones are assigned by the sync engine.
 * No common database write, network fetch, file, reading count or progress is exported here.
 */
internal object AtoonSyncSnapshot {
    fun originalId(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "https" || parsed.pathSegments.size != 1) return null
        val number = parsed.pathSegments.single().takeIf { it.matches(Regex("[0-9]+")) }
            ?.trimStart('0')?.takeIf { it.isNotEmpty() } ?: return null
        return "atoon:$number"
    }

    fun groupId(url: String, db: AtoonDatabase): String {
        require(url.startsWith(AtoonLibraryRepository.GROUP_PREFIX))
        val key = url.removePrefix(AtoonLibraryRepository.GROUP_PREFIX)
        if (key.matches(Regex("legacy-[0-9]+"))) return db.syncLegacyGroupId(url)
        return UUID.fromString(key).also { require(it.version() == 4 && it.toString().equals(key, true)) }.toString()
    }

    fun preferenceKey(kind: String, name: String): String {
        require(kind == "artist" || kind == "tag")
        val normalized = Normalizer.normalize(name.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)
        val key = if (kind != "tag") normalized else when {
            normalized.endsWith("♂") -> "male:" + normalized.removeSuffix("♂").trim()
            normalized.endsWith("♀") -> "female:" + normalized.removeSuffix("♀").trim()
            else -> normalized
        }
        require(key.isNotBlank())
        return "$kind:$key"
    }

    suspend fun capture(context: Context, db: AtoonDatabase): JSONObject {
        val mangaRepo = Injekt.get<MangaRepository>()
        val favorites = mangaRepo.getFavorites().filter(AtoonLibraryRepository::isWork).sortedBy { it.url }
        val original = JSONObject()
        val membership = JSONObject()
        val groups = JSONObject()
        val standalone = JSONObject()
        val ratings = JSONObject()
        val preferences = JSONObject()
        val pending = JSONArray()
        val chapterUsers = db.userData()
        val mangaUsers = db.mangaUserData()
        val repo = AtoonRepository.get(context)
        val owners = mutableSetOf<String>()

        fun putRating(key: String, score: Double?) {
            if (score != null) ratings.put(key, JSONObject().put("value", AtoonRating.number(score)))
        }

        for (manga in favorites) {
            val chapters = AtoonLibraryRepository.chapters(manga)
            val group = AtoonLibraryRepository.isGroup(manga)
            val ids = chapters.map { originalId(it.url) }
            // Physical legacy merges must be converted by the existing safe migration UI.
            if (ids.isEmpty() || ids.any { it == null } || ids.distinct().size != ids.size ||
                (group && ids.size < 2) || (!group && (ids.size != 1 || originalId(manga.url) != ids.single()))) {
                pending.put("unsupported-work")
                continue
            }
            val originals = ids.filterNotNull()
            check(originals.none { it in owners }) { "동일 원본이 여러 서재 작품에 있습니다." }
            owners.addAll(originals)
            val groupKey = if (group) groupId(manga.url, db) else null
            val cached = db.comics(chapters.map { it.url }).associateBy { it.toonId }
            // KMK -->
            val aliases = db.aliases(manga.id)
            // KMK <--
            val members = JSONArray()
            chapters.forEachIndexed { index, chapter ->
                val id = originals[index]
                val comic = cached[chapter.url]
                if (comic == null || comic.title.isBlank() || comic.detailUrl.toHttpUrlOrNull()?.scheme != "https") {
                    pending.put(id)
                } else {
                    val value = JSONObject().put("title", comic.title).put("sourceUrl", comic.detailUrl)
                        .put("authors", JSONArray(comic.authors)).put("tags", JSONArray(comic.tags))
                        .put("language", comic.language).put("category", comic.category)
                    comic.coverUrl?.let { value.put("thumbnailUrl", it) }
                    repo.knownPageCount(comic.toonId)?.let { value.put("pageCount", it) }
                    original.put(id, value)
                }
                membership.put(id, JSONObject().put("state", if (group) "grouped" else "standalone")
                    .put("groupId", groupKey ?: JSONObject.NULL))
                members.put(JSONObject().put("originalId", id).put("alias", aliases[chapter.url] ?: JSONObject.NULL))
                putRating("chapter:$id", chapterUsers[chapter.url]?.rating)
                if (!group) {
                    val override = comic?.let { if (manga.title != it.title) manga.title else null }
                    standalone.put(id, JSONObject().put("titleOverride", override ?: JSONObject.NULL)
                        .put("chapterAlias", aliases[chapter.url] ?: JSONObject.NULL))
                    putRating("work:$id", mangaUsers[manga.id]?.rating)
                }
            }
            if (groupKey != null) {
                val representative = Injekt.get<DatabaseHandler>().await {
                    mergedQueries.selectByMergeId(manga.id).executeAsList()
                        .firstOrNull { it.manga_source == AtoonSource.ID && it.info_manga }
                        ?.manga_id
                }
                val index = chapters.indexOfFirst { it.mangaId == representative }
                if (index < 0) {
                    pending.put("representative:$groupKey")
                } else {
                    groups.put(groupKey, JSONObject().put("title", manga.title)
                        .put("representative", originals[index]).put("members", members))
                }
                val legacy = manga.url.removePrefix(AtoonLibraryRepository.GROUP_PREFIX).removePrefix("legacy-").toLongOrNull()
                putRating("group:$groupKey", if (manga.id in mangaUsers) mangaUsers[manga.id]?.rating else legacy?.let { mangaUsers[it]?.rating })
            }
        }
        // Keep non-null ratings for removed originals as well, without reviving membership.
        for ((url, user) in chapterUsers) originalId(url)?.let { putRating("chapter:$it", user.rating) }
        for (manga in mangaRepo.getMangaBySourceId(AtoonSource.ID)) {
            originalId(manga.url)?.let { putRating("work:$it", mangaUsers[manga.id]?.rating) }
        }
        // Group ratings remain addressable after group removal (membership is not revived).
        for (manga in mangaRepo.getAll().filter(AtoonLibraryRepository::isGroup)) {
            val id = groupId(manga.url, db)
            if (manga.id in mangaUsers) putRating("group:$id", mangaUsers[manga.id]?.rating)
        }
        db.preferences().forEach { p ->
            val key = preferenceKey(p.kind, p.name)
            check(!preferences.has(key)) { "선호 항목의 공통 키가 중복됩니다." }
            preferences.put(key, JSONObject().put("displayName", p.display)
                .put("color", String.format(Locale.ROOT, "#%06X", p.color and 0xFFFFFF)))
        }
        // KMK -->
        val translations = JSONObject()
        db.titleTranslations().forEach { (key, title) ->
            translations.put(key, JSONObject().put("original", title.original).put("translated", title.translated))
        }
        // KMK <--
        return JSONObject().put("schemaVersion", 1).put("source", "atko")
            .put("original", original).put("membership", membership).put("group", groups)
            .put("standalone", standalone).put("rating", ratings).put("preference", preferences)
            .put("translation", translations).put("pending", pending)
    }
}

