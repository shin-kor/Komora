package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

/** Pure v1 change planning. It deliberately does not access Drive or local manga IDs. */
internal object AtoonSyncJournal {
    val entities = listOf("original", "standalone", "rating", "preference", "membership", "group")
    private val originalKey = Regex("atoon:[1-9][0-9]*")
    fun objectOf(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))
    fun text(value: String) = JsonPrimitive(value)
    fun section(snapshot: JsonObject, key: String) = snapshot[key]?.jsonObject ?: JsonObject(emptyMap())
    fun str(o: JsonObject, key: String) = o.getValue(key).jsonPrimitive.content
    fun uuid(s: String): String = UUID.fromString(s).also { require(it.version() == 4 && it.toString() == s) }.toString()
    fun parse(raw: String) = Json.parseToJsonElement(raw).jsonObject
    fun ready(snapshot: JsonObject) {
        require(snapshot["schemaVersion"] == JsonPrimitive(1))
        require(snapshot["pending"]?.jsonArray?.isEmpty() == true) { "동기화에 필요한 원본 정보가 부족합니다." }
        validateStructure(snapshot)
    }

    private fun change(entity: String, key: String, op: String, value: JsonObject? = null) =
        JsonObject(buildMap {
            put("entity", text(entity)); put("key", text(key)); put("op", text(op))
            if (value != null) put("value", value)
        })
    fun path(change: JsonObject) = str(change, "entity") + "/" + str(change, "key")
    fun removed() = objectOf("state" to text("removed"), "groupId" to JsonNull)

    data class Changes(val data: List<JsonObject>, val structure: List<JsonObject>)
    fun diff(before: JsonObject, after: JsonObject): Changes {
        ready(before); ready(after)
        val data = mutableListOf<JsonObject>(); val structure = mutableListOf<JsonObject>()
        for (entity in entities) {
            val old = section(before, entity); val fresh = section(after, entity)
            for (key in (old.keys + fresh.keys).sorted()) {
                val a = old[key]?.jsonObject; val b = fresh[key]?.jsonObject
                if (a == b) continue
                when (entity) {
                    "original", "standalone" -> if (b != null) {
                        val fields = JsonObject(b.filter { (field, value) -> a?.get(field) != value })
                        // Absent metadata is unknown, not an instruction to erase it.
                        if (fields.isNotEmpty() && !(entity == "standalone" && a == null && fields.values.all { it == JsonNull }))
                            data += change(entity, key, if (entity == "original" && a == null) "put" else "patch", fields)
                    }
                    "rating" -> data += change(entity, key, "put", b ?: objectOf("value" to JsonNull))
                    "preference" -> data += change(entity, key, if (b == null) "delete" else "put", b)
                    "membership" -> if (b != null || a != removed()) structure += change(entity, key, "put", b ?: removed())
                    "group" -> structure += change(entity, key, if (b == null) "delete" else "put", b)
                }
            }
        }
        return Changes(data, structure)
    }

    // KMK -->
    // Register new originals before publishing group structure.
    fun memberState(snapshot: JsonObject, key: String): String? =
        section(snapshot, "membership")[key]?.jsonObject?.get("state")?.jsonPrimitive?.content

    fun standaloneChanges(before: JsonObject, after: JsonObject): List<JsonObject> {
        if (after["pending"]?.jsonArray?.isEmpty() != true) return emptyList()
        return (section(before, "membership").keys + section(after, "membership").keys).sorted().mapNotNull { key ->
            val old = memberState(before, key)
            val fresh = memberState(after, key)
            when {
                old == null && fresh in listOf("standalone", "grouped") && key in section(after, "original") ->
                    change("membership", key, "put", objectOf("state" to text("standalone"), "groupId" to JsonNull))
                old == "standalone" && fresh == null -> change("membership", key, "put", removed())
                else -> null
            }
        }
    }

    fun groupChanges(before: JsonObject, after: JsonObject): List<JsonObject> {
        if (after["pending"]?.jsonArray?.isEmpty() != true) return emptyList()
        ready(before)
        ready(after)
        return buildList {
            for (entity in listOf("group", "membership")) {
                val old = section(before, entity)
                val fresh = section(after, entity)
                for (key in (old.keys + fresh.keys).sorted()) {
                    val a = old[key]
                    val b = fresh[key]
                    if (a == b) continue
                    if (entity == "group") {
                        add(change(entity, key, if (b == null) "delete" else "put", b?.jsonObject))
                    } else if (memberState(before, key) == "grouped" || memberState(after, key) == "grouped") {
                        add(change(entity, key, "put", b?.jsonObject ?: removed()))
                    }
                }
            }
        }
    }

    fun planGroupStructure(before: JsonObject, event: JsonObject, revisions: JsonObject): JsonObject {
        var target = planStructure(before, event, revisions)
        for (entry in event.getValue("changes").jsonArray) {
            val change = entry.jsonObject
            if (str(change, "entity") != "membership") continue
            val key = str(change, "key")
            require(memberState(before, key) != null && key in section(before, "original")) { "공유 원본 등록이 필요합니다: $key" }
            target = setSection(target, "standalone", key, if (memberState(target, key) == "standalone") {
                objectOf("titleOverride" to JsonNull, "chapterAlias" to JsonNull)
            } else {
                null
            })
        }
        return target
    }

    fun setSection(snapshot: JsonObject, entity: String, key: String, value: JsonElement?): JsonObject {
        val section = section(snapshot, entity).toMutableMap()
        if (value == null) section.remove(key) else section[key] = value
        return JsonObject(snapshot + (entity to JsonObject(section)))
    }

    fun setStandalone(snapshot: JsonObject, key: String, value: JsonObject): JsonObject {
        val isRemoved = value == removed()
        val next = setSection(snapshot, "membership", key, if (isRemoved) null else value)
        return setSection(next, "standalone", key, if (isRemoved) null else objectOf("titleOverride" to JsonNull, "chapterAlias" to JsonNull))
    }
    // KMK <--

    // KMK -->
    val originalFields = listOf("title", "sourceUrl", "authors", "tags", "thumbnailUrl", "pageCount")
    val customFields = listOf("titleOverride", "chapterAlias")

    fun metadataChanges(before: JsonObject, after: JsonObject): List<JsonObject> = buildList {
        if (after["pending"]?.jsonArray?.isEmpty() != true) return@buildList
        for (key in section(before, "membership").keys.sorted()) {
            val member = memberState(before, key)
            if (member == null || member != memberState(after, key)) continue
            for (entity in if (member == "grouped") listOf("original") else listOf("original", "standalone")) {
                val a = section(before, entity)[key]?.jsonObject ?: continue
                val b = section(after, entity)[key]?.jsonObject ?: continue
                for (field in if (entity == "original") originalFields else customFields) {
                    val fresh = b[field] ?: continue
                    if (entity == "original" && (fresh == JsonNull || ((field == "authors" || field == "tags") && fresh.jsonArray.isEmpty()))) continue
                    if (entity == "original" && field == "pageCount" && fresh.jsonPrimitive.content.toIntOrNull()?.let { it !in 1..5000 } != false) continue
                    if (fresh != a[field]) add(change(entity, key, "patch", objectOf(field to fresh)))
                }
            }
        }
    }

    fun metadataPath(change: JsonObject): String = path(change) + "/" + change.getValue("value").jsonObject.keys.single()

    fun applyMetadata(snapshot: JsonObject, change: JsonObject): JsonObject {
        val entity = str(change, "entity")
        val key = str(change, "key")
        val old = section(snapshot, entity).getValue(key).jsonObject
        return setSection(snapshot, entity, key, JsonObject(old + change.getValue("value").jsonObject))
    }
    // KMK <--

    fun validateStructure(snapshot: JsonObject) {
        val groups = section(snapshot, "group"); val memberships = section(snapshot, "membership")
        val owners = mutableMapOf<String, String>()
        groups.forEach { (id, value) ->
            uuid(id)
            val group = value.jsonObject
            require(group.keys == setOf("title", "representative", "members") && str(group, "title").isNotBlank())
            val members = group.getValue("members").jsonArray.map {
                val m = it.jsonObject
                require(m.keys == setOf("originalId", "alias"))
                require(m["alias"] == JsonNull || (m["alias"] as? JsonPrimitive)?.isString == true)
                str(m, "originalId").also { oid -> require(originalKey.matches(oid)) }
            }
            require(members.size >= 2 && members.distinct().size == members.size && str(group, "representative") in members)
            members.forEach { require(owners.put(it, id) == null) { "동일 원본의 그룹이 중복됩니다." } }
        }
        memberships.forEach { (id, value) ->
            require(originalKey.matches(id))
            val member = value.jsonObject
            require(member.keys == setOf("state", "groupId"))
            when (str(member, "state")) {
                "grouped" -> require(owners[id] != null && member["groupId"] == text(owners.getValue(id)))
                "standalone", "removed" -> require(owners[id] == null && member["groupId"] == JsonNull)
                else -> error("Invalid membership state")
            }
        }
        require(owners.keys.all { it in memberships })
    }

    fun planStructure(current: JsonObject, event: JsonObject, revisions: JsonObject): JsonObject {
        ready(current)
        require(str(event, "kind") == "structure")
        val changes = event.getValue("changes").jsonArray.map { it.jsonObject }
        val expected = event.getValue("expected").jsonObject
        val paths = changes.map(::path)
        require(paths.isNotEmpty() && paths.distinct().size == paths.size && paths.toSet() == expected.keys)
        require(expected.all { (key, revision) -> revision == (revisions[key] ?: JsonNull) }) { "동시 구조 변경 충돌" }
        val groups = section(current, "group").toMutableMap()
        val membership = section(current, "membership").toMutableMap()
        for (c in changes) {
            val entity = str(c, "entity"); val key = str(c, "key"); val op = str(c, "op")
            when (entity) {
                "group" -> { uuid(key); if (op == "delete") groups.remove(key) else {
                    require(op == "put"); groups[key] = c.getValue("value").jsonObject
                } }
                "membership" -> {
                    require(originalKey.matches(key) && op == "put")
                    membership[key] = c.getValue("value").jsonObject
                }
                else -> error("Non-structural change")
            }
        }
        val trial = JsonObject(current + mapOf("group" to JsonObject(groups), "membership" to JsonObject(membership)))
        validateStructure(trial)
        // Physical removal is represented as absence in a local snapshot; revision retains the tombstone.
        return JsonObject(trial + ("membership" to JsonObject(membership.filterValues { it != removed() })))
    }

    fun updateRevisions(revisions: JsonObject, event: JsonObject): JsonObject =
        JsonObject(revisions + event.getValue("changes").jsonArray.associate { path(it.jsonObject) to event.getValue("eventId") })

    fun event(writer: String, seq: Long, at: String, structure: Boolean, changes: List<JsonObject>, revisions: JsonObject): JsonObject {
        uuid(writer); require(seq > 0 && changes.isNotEmpty())
        return objectOf("seq" to JsonPrimitive(seq), "eventId" to text("$writer:$seq"), "at" to text(at),
            "kind" to text(if (structure) "structure" else "data"),
            "expected" to JsonObject(if (structure) changes.associate { path(it) to (revisions[path(it)] ?: JsonNull) } else emptyMap()),
            "changes" to JsonArray(changes))
    }
}

