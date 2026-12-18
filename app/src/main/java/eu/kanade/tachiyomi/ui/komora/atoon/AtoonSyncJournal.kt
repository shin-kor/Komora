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

// KMK -->
internal class AtoonStructureConflict(
    val eventId: String,
    val mode: String,
    val approvalToken: String,
    details: String,
    val dataPath: String? = null,
    val localSeq: Long = 0,
) : IllegalStateException(details)
// KMK <--

/** Pure v1 change planning. It deliberately does not access Drive or local manga IDs. */
internal object AtoonSyncJournal {
    val entities = listOf("original", "standalone", "rating", "preference", "translation", "membership", "group")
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
                    "preference", "translation" -> data += change(entity, key, if (b == null) "delete" else "put", b)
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

    // The immutable local registration must prove that an existing standalone was locally added.
    fun isLocalStandaloneRegistration(key: String, writer: String, revision: String?, event: JsonObject?): Boolean {
        if (revision == null || !revision.startsWith("$writer:") || event == null ||
            str(event, "eventId") != revision || str(event, "kind") != "structure") return false
        val change = event.getValue("changes").jsonArray.singleOrNull()?.jsonObject ?: return false
        return str(change, "entity") == "membership" && str(change, "key") == key &&
            str(change, "op") == "put" && str(change.getValue("value").jsonObject, "state") == "standalone"
    }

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

    // Changes that share an original in either snapshot must be applied atomically.
    // Stable input order keeps independent events deterministic.
    fun structureComponents(before: JsonObject, after: JsonObject, changes: List<JsonObject>): List<List<JsonObject>> {
        val oldGroups = section(before, "group")
        val newGroups = section(after, "group")
        val parents = IntArray(changes.size) { it }
        val owners = mutableMapOf<String, Int>()
        fun root(start: Int): Int {
            var index = start
            while (parents[index] != index) {
                parents[index] = parents[parents[index]]
                index = parents[index]
            }
            return index
        }
        fun connect(original: String, index: Int) {
            val prior = owners[original]
            if (prior == null) {
                owners[original] = index
            } else {
                val a = root(index)
                val b = root(prior)
                if (a != b) parents[maxOf(a, b)] = minOf(a, b)
            }
        }
        changes.forEachIndexed { index, change ->
            val key = str(change, "key")
            when (str(change, "entity")) {
                "membership" -> connect(key, index)
                "group" -> {
                    for (groups in listOf(oldGroups, newGroups)) {
                        val group = groups[key]?.jsonObject ?: continue
                        for (member in group.getValue("members").jsonArray) {
                            connect(str(member.jsonObject, "originalId"), index)
                        }
                    }
                }
                else -> error("Unsupported structure change")
            }
        }
        return changes.indices.groupBy { root(it) }.values.map { component -> component.map { changes[it] } }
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

    // KMK -->
    private fun aliasPath(path: String) = "structure-alias/$path"

    fun revisionMatches(revisions: Map<String, JsonElement>, path: String, expected: JsonElement): Boolean =
        expected == (revisions[path] ?: JsonNull) ||
            (expected != JsonNull && revisions[aliasPath(path)]?.jsonArray?.contains(expected) == true)

    fun advanceStructure(revisions: MutableMap<String, JsonElement>, path: String, revision: JsonElement) {
        revisions[path] = revision
        revisions.remove(aliasPath(path))
    }

    fun addEquivalent(revisions: MutableMap<String, JsonElement>, path: String, revision: JsonElement) {
        val key = aliasPath(path)
        revisions[key] = JsonArray((revisions[key]?.jsonArray.orEmpty() + revision).distinct())
    }

    fun equivalent(snapshot: JsonObject, changes: List<JsonObject>): Boolean =
        snapshot["pending"]?.jsonArray?.isEmpty() == true && changes.all { change ->
            val entity = str(change, "entity")
            val current = section(snapshot, entity)[str(change, "key")]
            if (str(change, "op") == "delete") current == null
            else if (entity == "membership" && change["value"] == removed()) current == null
            else current == change["value"]
        }

    fun canPreferPc(baseline: JsonObject, current: JsonObject, changes: List<JsonObject>, revisions: Map<String, JsonElement>, writer: String): Boolean {
        if (changes.size != 1 || current["pending"]?.jsonArray?.isEmpty() != true) return false
        val change = changes.single()
        if (str(change, "entity") != "group" || str(change, "op") != "put") return false
        if (revisions[path(change)]?.jsonPrimitive?.content?.startsWith("$writer:") != true) return false
        val key = str(change, "key")
        val old = section(baseline, "group")[key]?.jsonObject ?: return false
        if (old != section(current, "group")[key]) return false
        fun members(group: JsonObject) = group.getValue("members").jsonArray.map { str(it.jsonObject, "originalId") }.sorted()
        return members(old) == members(change.getValue("value").jsonObject)
    }

    // Verify the exact immutable local creation event and all original membership preconditions.
    fun concurrentMergeGroup(baseline: JsonObject, incoming: JsonObject, local: JsonObject, clocks: Map<String, JsonElement>): String? {
        if (baseline["pending"]?.jsonArray?.isNotEmpty() != false) return null
        fun mergeId(event: JsonObject): String? {
            if (str(event, "kind") != "structure") return null
            val edits = event.getValue("changes").jsonArray.map { it.jsonObject }
            val group = edits.singleOrNull { str(it, "entity") == "group" && str(it, "op") == "put" } ?: return null
            val key = str(group, "key")
            val ids = group.getValue("value").jsonObject.getValue("members").jsonArray.map { str(it.jsonObject, "originalId") }.toSet()
            if (ids.size < 2 || edits.size != ids.size + 1 || event.getValue("expected").jsonObject["group/$key"] != JsonNull) return null
            val members = edits.filter {
                str(it, "entity") == "membership" && str(it, "op") == "put" &&
                    str(it.getValue("value").jsonObject, "state") == "grouped" && str(it.getValue("value").jsonObject, "groupId") == key
            }.map { str(it, "key") }.toSet()
            return key.takeIf { ids == members }
        }
        val peer = mergeId(incoming) ?: return null
        val own = mergeId(local) ?: return null
        val groups = section(baseline, "group")
        if (peer == own || peer in groups || own !in groups || "group/$peer" in clocks) return null
        val changes = local.getValue("changes").jsonArray.map { it.jsonObject }
        if (!equivalent(baseline, changes) || changes.any { clocks[path(it)] != local["eventId"] }) return null
        val paths = changes.filter { str(it, "entity") == "membership" }.map(::path).toSet()
        val peerPaths = incoming.getValue("changes").jsonArray.map { it.jsonObject }.filter { str(it, "entity") == "membership" }.map(::path).toSet()
        val localExpected = local.getValue("expected").jsonObject
        val peerExpected = incoming.getValue("expected").jsonObject
        val shared = paths.intersect(peerPaths)
        if (shared.isEmpty() || shared.any { localExpected[it] == null || localExpected[it] != peerExpected[it] }) return null
        for (path in peerPaths - paths) {
            val key = path.removePrefix("membership/")
            if (memberState(baseline, key) != "standalone" || key !in section(baseline, "original") ||
                key !in section(baseline, "standalone") || (clocks[path] ?: JsonNull) != peerExpected[path]) return null
        }
        return own
    }

    fun planConcurrentMerge(baseline: JsonObject, incoming: JsonObject, localGroup: String, clocks: Map<String, JsonElement>): JsonObject {
        val changes = incoming.getValue("changes").jsonArray.map { it.jsonObject }
        val delete = change("group", localGroup, "delete")
        val claimed = changes.filter { str(it, "entity") == "membership" }.map { str(it, "key") }.toSet()
        val released = section(baseline, "group").getValue(localGroup).jsonObject.getValue("members").jsonArray
            .map { str(it.jsonObject, "originalId") }.filter { it !in claimed }
        val restore = released.map { key ->
            change("membership", key, "put", objectOf("state" to text("standalone"), "groupId" to JsonNull))
        }
        val edits = changes + delete + restore
        val expected = edits.associate { path(it) to (clocks[path(it)] ?: JsonNull) }
        // Synthetic plan only. The durable inbox must retain the original incoming event.
        // Released membership paths retain their local creation revision on both devices.
        val plan = JsonObject(incoming + mapOf("changes" to JsonArray(edits), "expected" to JsonObject(expected)))
        return planGroupStructure(baseline, plan, JsonObject(clocks))
    }

    private data class GroupDelta(val id: String, val before: Set<String>, val after: Set<String>, val members: List<JsonObject>)

    private fun groupDelta(event: JsonObject): GroupDelta? {
        if (str(event, "kind") != "structure") return null
        val edits = event.getValue("changes").jsonArray.map { it.jsonObject }
        val group = edits.singleOrNull { str(it, "entity") == "group" } ?: return null
        val key = str(group, "key")
        val after = if (str(group, "op") == "delete") emptySet() else
            group.getValue("value").jsonObject.getValue("members").jsonArray.map { str(it.jsonObject, "originalId") }.toSet()
        val before = after.toMutableSet()
        val members = edits.filter { str(it, "entity") == "membership" }
        if (edits.size != members.size + 1) return null
        for (member in members) {
            val oid = str(member, "key")
            val value = member.getValue("value").jsonObject
            when (str(value, "state")) {
                "grouped" -> if (str(value, "groupId") != key || oid !in after || !before.remove(oid)) return null
                "standalone" -> if (oid in after || !before.add(oid)) return null
                else -> return null
            }
        }
        return if (before.size >= 2) GroupDelta(key, before, after, members) else null
    }

    // Same existing UUID, same reconstructed base roster; only non-destructive membership changes.
    fun concurrentExistingGroup(baseline: JsonObject, incoming: JsonObject, local: JsonObject, clocks: Map<String, JsonElement>): Boolean {
        if (baseline["pending"]?.jsonArray?.isNotEmpty() != false) return false
        val own = groupDelta(local) ?: return false
        val peer = groupDelta(incoming) ?: return false
        if (own.id != peer.id || own.before != peer.before || (own.members.isEmpty() && peer.members.isEmpty())) return false
        val oldExpected = local.getValue("expected").jsonObject
        val newExpected = incoming.getValue("expected").jsonObject
        if (oldExpected["group/${own.id}"] != newExpected["group/${own.id}"]) return false
        val edits = local.getValue("changes").jsonArray.map { it.jsonObject }
        if (!equivalent(baseline, edits) || edits.any { clocks[path(it)] != local["eventId"] }) return false
        val localPaths = own.members.map(::path).toSet()
        for (member in peer.members) {
            val path = path(member)
            val key = str(member, "key")
            if (path in localPaths) {
                if (oldExpected[path] != newExpected[path]) return false
            } else {
                if ((clocks[path] ?: JsonNull) != newExpected[path] || key !in section(baseline, "original")) return false
                val current = section(baseline, "membership")[key]?.jsonObject ?: return false
                if (key in peer.before) {
                    if (str(current, "state") != "grouped" || str(current, "groupId") != own.id) return false
                } else if (str(current, "state") != "standalone") return false
            }
        }
        return true
    }

    fun planExistingGroupConflict(baseline: JsonObject, incoming: JsonObject, local: JsonObject, clocks: Map<String, JsonElement>): JsonObject {
        require(concurrentExistingGroup(baseline, incoming, local, clocks))
        val own = checkNotNull(groupDelta(local))
        val peer = checkNotNull(groupDelta(incoming))
        val changes = incoming.getValue("changes").jsonArray.map { it.jsonObject }
        val claimed = peer.members.map { str(it, "key") }.toSet()
        val undo = own.members.filter { str(it, "key") !in claimed }.map { member ->
            val key = str(member, "key")
            val grouped = key in peer.after
            change("membership", key, "put", objectOf("state" to text(if (grouped) "grouped" else "standalone"),
                "groupId" to if (grouped) text(peer.id) else JsonNull))
        }
        // Avoid resetting custom names when the same membership has already been applied locally.
        val edits = (changes + undo).filter {
            str(it, "entity") != "membership" || section(baseline, "membership")[str(it, "key")] != it["value"]
        }
        val expected = edits.associate { path(it) to (clocks[path(it)] ?: JsonNull) }
        val plan = JsonObject(incoming + mapOf("changes" to JsonArray(edits), "expected" to JsonObject(expected)))
        return planGroupStructure(baseline, plan, JsonObject(clocks))
    }

    fun describeConflict(baseline: JsonObject, changes: List<JsonObject>): String {
        fun describe(value: JsonObject, entity: String): String {
            if (entity != "group") return str(value, "state")
            val items = value.getValue("members").jsonArray.take(12).joinToString(", ") {
                val member = it.jsonObject
                str(member, "originalId") + (member["alias"]?.takeUnless { alias -> alias == JsonNull }?.let { alias -> " (${alias.jsonPrimitive.content})" }.orEmpty())
            }
            return "${str(value, "title")} / 대표 ${str(value, "representative")} / $items"
        }
        return changes.take(8).joinToString("\n") { c ->
            val entity = str(c, "entity")
            val key = str(c, "key")
            val local = section(baseline, entity)[key]?.jsonObject?.let { describe(it, entity) } ?: "없음"
            val remote = c["value"]?.jsonObject?.let { describe(it, entity) } ?: "삭제"
            "$key\n모바일: $local\nPC: $remote"
        }
    }
    // KMK <--

    fun planStructure(current: JsonObject, event: JsonObject, revisions: JsonObject): JsonObject {
        ready(current)
        require(str(event, "kind") == "structure")
        val changes = event.getValue("changes").jsonArray.map { it.jsonObject }
        val expected = event.getValue("expected").jsonObject
        val paths = changes.map(::path)
        require(paths.isNotEmpty() && paths.distinct().size == paths.size && paths.toSet() == expected.keys)
        require(expected.all { (key, revision) -> revisionMatches(revisions, key, revision) }) { "동시 구조 변경 충돌" }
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

    // KMK -->
    fun requireNext(after: Long, seq: Long) {
        check(after >= 0 && after != Long.MAX_VALUE && seq == after + 1) {
            "수신 이벤트 순서가 연속적이지 않습니다. 동기화를 중단합니다."
        }
    }
    // KMK <--

    fun updateRevisions(revisions: JsonObject, event: JsonObject): JsonObject {
        // KMK -->
        val next = revisions.toMutableMap()
        event.getValue("changes").jsonArray.forEach {
            val path = path(it.jsonObject)
            if (str(event, "kind") == "structure") advanceStructure(next, path, event.getValue("eventId"))
            else next[path] = event.getValue("eventId")
        }
        return JsonObject(next)
        // KMK <--
    }

    fun event(writer: String, seq: Long, at: String, structure: Boolean, changes: List<JsonObject>, revisions: JsonObject): JsonObject {
        uuid(writer); require(seq > 0 && changes.isNotEmpty())
        return objectOf("seq" to JsonPrimitive(seq), "eventId" to text("$writer:$seq"), "at" to text(at),
            "kind" to text(if (structure) "structure" else "data"),
            "expected" to JsonObject(if (structure) changes.associate { path(it) to (revisions[path(it)] ?: JsonNull) } else emptyMap()),
            "changes" to JsonArray(changes))
    }
}



