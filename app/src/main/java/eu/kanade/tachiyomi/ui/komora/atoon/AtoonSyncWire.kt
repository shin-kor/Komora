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
import java.net.URI
import java.time.Instant

// KMK -->
/** Shared v1 schema projection; no DB or network access. */
internal object AtoonSyncWire {
    const val NORMAL_BYTES = 256 * 1024
    // One indivisible structural event may use a larger bounded batch.
    const val MAX_BYTES = 512 * 1024
    const val MAX_EVENTS = 128
    private val schema = Json.parseToJsonElement("{\"\$schema\":\"https://json-schema.org/draft/2020-12/schema\",\"title\":\"ATKO-ATPC v1 journal batch\",\"type\":\"object\",\"properties\":{\"schemaVersion\":{\"const\":1},\"namespaceId\":{\"type\":\"string\",\"pattern\":\"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\$\"},\"source\":{\"enum\":[\"atko\",\"atpc\"]},\"writerId\":{\"type\":\"string\",\"pattern\":\"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\$\"},\"firstSeq\":{\"type\":\"integer\",\"minimum\":1},\"lastSeq\":{\"type\":\"integer\",\"minimum\":1},\"events\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{\"seq\":{\"type\":\"integer\",\"minimum\":1},\"seen\":{\"type\":\"integer\",\"minimum\":0},\"eventId\":{\"type\":\"string\",\"pattern\":\"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}:[1-9][0-9]*\$\"},\"at\":{\"type\":\"string\",\"format\":\"date-time\",\"pattern\":\"Z\$\"},\"kind\":{\"enum\":[\"data\",\"structure\"]},\"expected\":{\"type\":\"object\",\"propertyNames\":{\"pattern\":\"^(group/|membership/).+\"},\"additionalProperties\":{\"anyOf\":[{\"type\":\"string\",\"pattern\":\"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}:[1-9][0-9]*\$\"},{\"type\":\"null\"}]}},\"changes\":{\"type\":\"array\",\"minItems\":1}},\"required\":[\"seq\",\"eventId\",\"at\",\"kind\",\"expected\",\"changes\"],\"additionalProperties\":false,\"allOf\":[{\"if\":{\"properties\":{\"kind\":{\"const\":\"data\"}}},\"then\":{\"properties\":{\"expected\":{\"maxProperties\":0},\"changes\":{\"type\":\"array\",\"items\":{\"oneOf\":[{\"type\":\"object\",\"properties\":{\"entity\":{\"const\":\"translation\"},\"key\":{\"type\":\"string\",\"pattern\":\"^(atoon:[1-9][0-9]*|group:[0-9a-f-]{36})\$\"},\"op\":{\"const\":\"put\"},\"value\":{\"type\":\"object\",\"properties\":{\"original\":{\"type\":\"string\",\"minLength\":1},\"translated\":{\"type\":\"string\",\"minLength\":1}},\"required\":[\"original\",\"translated\"],\"additionalProperties\":false}},\"required\":[\"entity\",\"key\",\"op\",\"value\"],\"additionalProperties\":false},{\"type\":\"object\",\"properties\":{\"entity\":{\"const\":\"translation\"},\"key\":{\"type\":\"string\",\"pattern\":\"^(atoon:[1-9][0-9]*|group:[0-9a-f-]{36})\$\"},\"op\":{\"const\":\"delete\"}},\"required\":[\"entity\",\"key\",\"op\"],\"additionalProperties\":false},{\"type\":\"object\",\"properties\":{\"entity\":{\"const\":\"original\"},\"key\":{\"type\":\"string\",\"pattern\":\"^atoon:[1-9][0-9]*\$\"},\"op\":{\"const\":\"put\"},\"value\":{\"type\":\"object\",\"properties\":{\"title\":{\"type\":\"string\",\"minLength\":1},\"sourceUrl\":{\"type\":\"string\",\"format\":\"uri\",\"pattern\":\"^https://\"},\"thumbnailUrl\":{\"anyOf\":[{\"type\":\"string\",\"format\":\"uri\",\"pattern\":\"^https://\"},{\"type\":\"null\"}]},\"authors\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"minLength\":1}},\"tags\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"minLength\":1}},\"language\":{\"type\":[\"string\",\"null\"]},\"category\":{\"type\":[\"string\",\"null\"]},\"pageCount\":{\"type\":[\"integer\",\"null\"],\"minimum\":1}},\"required\":[\"title\",\"sourceUrl\"],\"additionalProperties\":false}},\"required\":[\"entity\",\"key\",\"op\",\"value\"],\"additionalProperties\":false},{\"type\":\"object\",\"properties\":{\"entity\":{\"const\":\"original\"},\"key\":{\"type\":\"string\",\"pattern\":\"^atoon:[1-9][0-9]*\$\"},\"op\":{\"const\":\"patch\"},\"value\":{\"type\":\"object\",\"properties\":{\"title\":{\"type\":\"string\",\"minLength\":1},\"sourceUrl\":{\"type\":\"string\",\"format\":\"uri\",\"pattern\":\"^https://\"},\"thumbnailUrl\":{\"anyOf\":[{\"type\":\"string\",\"format\":\"uri\",\"pattern\":\"^https://\"},{\"type\":\"null\"}]},\"authors\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"minLength\":1}},\"tags\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"minLength\":1}},\"language\":{\"type\":[\"string\",\"null\"]},\"category\":{\"type\":[\"string\",\"null\"]},\"pageCount\":{\"type\":[\"integer\",\"null\"],\"minimum\":1}},\"required\":[],\"additionalProperties\":false,\"minProperties\":1}},\"required\":[\"entity\",\"key\",\"op\",\"value\"],\"additionalProperties\":false},{\"type\":\"object\",\"properties\":{\"entity\":{\"const\":\"standalone\"},\"key\":{\"type\":\"string\",\"pattern\":\"^atoon:[1-9][0-9]*\$\"},\"op\":{\"const\":\"patch\"},\"value\":{\"type\":\"object\",\"properties\":{\"titleOverride\":{\"type\":[\"string\",\"null\"]},\"chapterAlias\":{\"type\":[\"string\",\"null\"]}},\"required\":[],\"additionalProperties\":false,\"minProperties\":1}},\"required\":[\"entity\",\"key\",\"op\",\"value\"],\"additionalProperties\":false},{\"type\":\"object\",\"properties\":{\"entity\":{\"const\":\"rating\"},\"key\":{\"type\":\"string\",\"pattern\":\"^((work|chapter):atoon:[1-9][0-9]*|group:[0-9a-fA-F-]{36})\$\"},\"op\":{\"const\":\"put\"},\"value\":{\"type\":\"object\",\"properties\":{\"value\":{\"type\":[\"number\",\"null\"],\"minimum\":0.5,\"maximum\":5,\"multipleOf\":0.5}},\"required\":[\"value\"],\"additionalProperties\":false}},\"required\":[\"entity\",\"key\",\"op\",\"value\"],\"additionalProperties\":false},{\"type\":\"object\",\"properties\":{\"entity\":{\"const\":\"preference\"},\"key\":{\"type\":\"string\",\"pattern\":\"^(artist|tag):.+\$\"},\"op\":{\"const\":\"put\"},\"value\":{\"type\":\"object\",\"properties\":{\"displayName\":{\"type\":\"string\",\"minLength\":1},\"color\":{\"type\":\"string\",\"pattern\":\"^#[0-9a-fA-F]{6}\$\"}},\"required\":[\"displayName\",\"color\"],\"additionalProperties\":false}},\"required\":[\"entity\",\"key\",\"op\",\"value\"],\"additionalProperties\":false},{\"type\":\"object\",\"properties\":{\"entity\":{\"const\":\"preference\"},\"key\":{\"type\":\"string\",\"pattern\":\"^(artist|tag):.+\$\"},\"op\":{\"const\":\"delete\"}},\"required\":[\"entity\",\"key\",\"op\"],\"additionalProperties\":false}]},\"minItems\":1}}},\"else\":{\"properties\":{\"expected\":{\"minProperties\":1},\"changes\":{\"type\":\"array\",\"items\":{\"oneOf\":[{\"type\":\"object\",\"properties\":{\"entity\":{\"const\":\"membership\"},\"key\":{\"type\":\"string\",\"pattern\":\"^atoon:[1-9][0-9]*\$\"},\"op\":{\"const\":\"put\"},\"value\":{\"type\":\"object\",\"properties\":{\"state\":{\"enum\":[\"standalone\",\"grouped\",\"removed\"]},\"groupId\":{\"anyOf\":[{\"type\":\"string\",\"pattern\":\"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\$\"},{\"type\":\"null\"}]}},\"required\":[\"state\",\"groupId\"],\"additionalProperties\":false,\"allOf\":[{\"if\":{\"properties\":{\"state\":{\"const\":\"grouped\"}}},\"then\":{\"properties\":{\"groupId\":{\"type\":\"string\",\"pattern\":\"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\$\"}}},\"else\":{\"properties\":{\"groupId\":{\"type\":\"null\"}}}}]}},\"required\":[\"entity\",\"key\",\"op\",\"value\"],\"additionalProperties\":false},{\"type\":\"object\",\"properties\":{\"entity\":{\"const\":\"group\"},\"key\":{\"type\":\"string\",\"pattern\":\"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\$\"},\"op\":{\"const\":\"put\"},\"value\":{\"type\":\"object\",\"properties\":{\"title\":{\"type\":\"string\",\"minLength\":1},\"representative\":{\"type\":\"string\",\"pattern\":\"^atoon:[1-9][0-9]*\$\"},\"members\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{\"originalId\":{\"type\":\"string\",\"pattern\":\"^atoon:[1-9][0-9]*\$\"},\"alias\":{\"type\":[\"string\",\"null\"]}},\"required\":[\"originalId\",\"alias\"],\"additionalProperties\":false},\"minItems\":2}},\"required\":[\"title\",\"representative\",\"members\"],\"additionalProperties\":false}},\"required\":[\"entity\",\"key\",\"op\",\"value\"],\"additionalProperties\":false},{\"type\":\"object\",\"properties\":{\"entity\":{\"const\":\"group\"},\"key\":{\"type\":\"string\",\"pattern\":\"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\$\"},\"op\":{\"const\":\"delete\"}},\"required\":[\"entity\",\"key\",\"op\"],\"additionalProperties\":false}]},\"minItems\":1}}}}]},\"minItems\":1}},\"required\":[\"schemaVersion\",\"namespaceId\",\"source\",\"writerId\",\"firstSeq\",\"lastSeq\",\"events\"],\"additionalProperties\":false}").jsonObject

    data class Batch(val namespace: String, val source: String, val writer: String, val first: Long, val last: Long, val payload: JsonObject) {
        val name get() = "atoon-sync-v1-$namespace-$source-$writer-$first-$last.json"
        val events get() = payload.getValue("events").jsonArray.map { it.jsonObject }
    }

    private fun type(value: JsonElement, type: String): Boolean = when (type) {
        "object" -> value is JsonObject
        "array" -> value is JsonArray
        "string" -> value is JsonPrimitive && value.isString
        "null" -> value == JsonNull
        "number" -> value is JsonPrimitive && !value.isString && value.content.toBigDecimalOrNull() != null
        "integer" -> value is JsonPrimitive && !value.isString && value.content.toLongOrNull() != null
        else -> false
    }

    private fun match(schema: JsonObject, value: JsonElement): Boolean {
        schema["type"]?.let { t ->
            val types = if (t is JsonArray) t else listOf(t)
            if (types.none { type(value, it.jsonPrimitive.content) }) return false
        }
        schema["const"]?.let { if (it != value) return false }
        schema["enum"]?.let { if (value !in it.jsonArray) return false }
        schema["anyOf"]?.let { if (it.jsonArray.none { s -> match(s.jsonObject, value) }) return false }
        schema["oneOf"]?.let { if (it.jsonArray.count { s -> match(s.jsonObject, value) } != 1) return false }
        schema["allOf"]?.let { if (it.jsonArray.any { s -> !match(s.jsonObject, value) }) return false }
        schema["if"]?.let { condition ->
            schema[if (match(condition.jsonObject, value)) "then" else "else"]?.let { if (!match(it.jsonObject, value)) return false }
        }
        if (value is JsonObject) {
            schema["required"]?.let { if (it.jsonArray.any { key -> key.jsonPrimitive.content !in value }) return false }
            schema["minProperties"]?.let { if (value.size < it.jsonPrimitive.content.toInt()) return false }
            schema["maxProperties"]?.let { if (value.size > it.jsonPrimitive.content.toInt()) return false }
            for ((key, field) in value) {
                schema["propertyNames"]?.let { if (!match(it.jsonObject, JsonPrimitive(key))) return false }
                val property = schema["properties"]?.jsonObject?.get(key)
                if (property != null) {
                    if (!match(property.jsonObject, field)) return false
                } else {
                    val extra = schema["additionalProperties"]
                    if (extra == JsonPrimitive(false) || (extra is JsonObject && !match(extra, field))) return false
                }
            }
        }
        if (value is JsonArray) {
            schema["minItems"]?.let { if (value.size < it.jsonPrimitive.content.toInt()) return false }
            schema["items"]?.let { item -> if (value.any { !match(item.jsonObject, it) }) return false }
        }
        if (value is JsonPrimitive && value.isString) {
            val str = value.content
            schema["pattern"]?.let { if (!Regex(it.jsonPrimitive.content).containsMatchIn(str)) return false }
            schema["minLength"]?.let { if (str.length < it.jsonPrimitive.content.toInt()) return false }
            when (schema["format"]?.jsonPrimitive?.content) {
                "uri" -> if (!runCatching { URI(str).let { it.scheme == "https" && !it.host.isNullOrEmpty() } }.getOrDefault(false)) return false
                "date-time" -> if (!Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,9})?Z").matches(str) || runCatching { Instant.parse(str) }.isFailure) return false
            }
        }
        if (value is JsonPrimitive && !value.isString && value != JsonNull) {
            val step = schema["multipleOf"]
            if (step != null) {
                val number = value.content.toBigDecimalOrNull() ?: return false
                schema["minimum"]?.let { if (number < it.jsonPrimitive.content.toBigDecimal()) return false }
                schema["maximum"]?.let { if (number > it.jsonPrimitive.content.toBigDecimal()) return false }
                if (number.remainder(step.jsonPrimitive.content.toBigDecimal()).signum() != 0) return false
            } else {
                schema["minimum"]?.let { if ((value.content.toLongOrNull() ?: return false) < it.jsonPrimitive.content.toLong()) return false }
                schema["maximum"]?.let { if ((value.content.toLongOrNull() ?: return false) > it.jsonPrimitive.content.toLong()) return false }
            }
        }
        return true
    }

    fun parse(raw: String, namespace: String, filename: String? = null): Batch {
        require(AtoonSyncFixture.writer(namespace) && raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        val p = Json.parseToJsonElement(raw).jsonObject
        require(match(schema, p) && p["namespaceId"] == JsonPrimitive(namespace))
        val j = AtoonSyncJournal
        val writer = j.str(p, "writerId")
        require(AtoonSyncFixture.writer(writer))
        val first = j.str(p, "firstSeq").toLong()
        val last = j.str(p, "lastSeq").toLong()
        val events = p.getValue("events").jsonArray
        require(events.size <= MAX_EVENTS && last >= first && last - first == events.size.toLong() - 1)
        require(raw.toByteArray(Charsets.UTF_8).size <= NORMAL_BYTES ||
            (events.size == 1 && j.str(events.single().jsonObject, "kind") == "structure")) {
            "Only one structural event may exceed the normal batch limit"
        }
        events.forEachIndexed { index, element ->
            val e = element.jsonObject
            val seq = first + index
            require(j.str(e, "seq").toLong() == seq && j.str(e, "eventId") == "$writer:$seq")
            val changes = e.getValue("changes").jsonArray.map { it.jsonObject }
            require("seen" !in e || (changes.size == 1 && (j.str(e, "kind") == "data" || (j.str(changes.single(), "entity") == "group" && j.str(changes.single(), "op") == "put"))))
            val paths = changes.map(j::path).toSet()
            require(paths.size == changes.size)
            if (j.str(e, "kind") == "structure") require(paths == e.getValue("expected").jsonObject.keys)
            changes.forEach { c ->
                val entity = j.str(c, "entity")
                val key = j.str(c, "key")
                if (entity == "group") require(AtoonSyncFixture.writer(key))
                if (entity in setOf("rating", "translation") && key.startsWith("group:")) require(AtoonSyncFixture.writer(key.substring(6)))
                val v = c["value"]?.jsonObject ?: return@forEach
                if (entity == "membership" && j.str(v, "state") == "grouped") require(AtoonSyncFixture.writer(j.str(v, "groupId")))
                if (entity == "group") {
                    val members = v.getValue("members").jsonArray.map { j.str(it.jsonObject, "originalId") }
                    require(members.distinct().size == members.size && j.str(v, "representative") in members)
                }
            }
        }
        val batch = Batch(namespace, j.str(p, "source"), writer, first, last, p)
        require(filename == null || filename == batch.name)
        return batch
    }

    fun create(namespace: String, source: String, writer: String, events: List<JsonObject>): Batch {
        require(events.isNotEmpty())
        val j = AtoonSyncJournal
        val payload = j.objectOf(
            "schemaVersion" to JsonPrimitive(1), "namespaceId" to j.text(namespace), "source" to j.text(source),
            "writerId" to j.text(writer), "firstSeq" to events.first().getValue("seq"), "lastSeq" to events.last().getValue("seq"),
            "events" to JsonArray(events),
        )
        return parse(payload.toString(), namespace)
    }
    // KMK -->
    fun pack(namespace: String, source: String, writer: String, events: List<JsonObject>): List<Batch> = buildList {
        val chunk = mutableListOf<JsonObject>()
        var bytes = 0
        for (event in events) {
            val size = event.toString().toByteArray(Charsets.UTF_8).size + 1
            if (chunk.isNotEmpty() && (chunk.size >= MAX_EVENTS || bytes + size > NORMAL_BYTES - 1024)) {
                add(create(namespace, source, writer, chunk.toList()))
                chunk.clear()
                bytes = 0
            }
            chunk.add(event)
            bytes += size
        }
        if (chunk.isNotEmpty()) add(create(namespace, source, writer, chunk.toList()))
    }
    // KMK <--

    fun validatePreview(snapshot: JsonObject, source: String) {
        val sections = setOf("original", "membership", "group", "standalone", "rating", "preference") +
            if ("translation" in snapshot) setOf("translation") else emptySet()
        require(snapshot.keys == sections + setOf("schemaVersion", "source", "pending") &&
            snapshot["schemaVersion"] == JsonPrimitive(1) && snapshot["source"] == JsonPrimitive(source))
        val conditions = schema.getValue("properties").jsonObject.getValue("events").jsonObject
            .getValue("items").jsonObject.getValue("allOf").jsonArray[0].jsonObject
        for (section in sections) {
            val structure = section in setOf("membership", "group")
            val rules = conditions.getValue(if (structure) "else" else "then").jsonObject.getValue("properties").jsonObject
                .getValue("changes").jsonObject.getValue("items").jsonObject
            val values = snapshot.getValue(section).jsonObject
            require(values.size <= 100000)
            for ((key, value) in values) {
                val j = AtoonSyncJournal
                if (section == "translation" && key.startsWith("group:")) require(AtoonSyncFixture.writer(key.substring(6)))
                val change = j.objectOf("entity" to j.text(section), "key" to j.text(key),
                    "op" to j.text(if (section == "standalone") "patch" else "put"), "value" to value)
                require(match(rules, change)) { "Invalid preview entity: $section" }
            }
        }
        val pending = snapshot.getValue("pending").jsonArray
        val pattern = Regex("(?:invalid-original|invalid-group|unsupported-work|representative:[0-9a-f-]{36}|atoon:[1-9][0-9]*)")
        require(pending.size <= 100000 && pending.all { it is JsonPrimitive && it.isString && pattern.matches(it.content) })
    }
}
// KMK <--

