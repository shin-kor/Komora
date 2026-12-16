package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.util.UUID

// KMK -->
/** F-1 fixture only. No local library data can enter this batch. */
internal object AtoonSyncFixture {
    fun namespace(folder: String): String {
        val hex = MessageDigest.getInstance("SHA-256").digest(("atoon-fixture-v1:" + folder).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-4${hex.substring(13, 16)}-a${hex.substring(17, 20)}-${hex.substring(20, 32)}"
    }

    fun writer(value: String): Boolean = runCatching {
        val id = UUID.fromString(value)
        id.toString() == value && id.version() == 4 && id.variant() == 2
    }.getOrDefault(false)

    fun name(namespace: String, source: String, writer: String) =
        "atoon-fixture-v1-$namespace-$source-$writer-1-2.json"

    fun batch(namespace: String, source: String, writer: String): JsonObject {
        require(this.writer(namespace) && this.writer(writer) && source in setOf("atpc", "atko"))
        val j = AtoonSyncJournal
        return j.objectOf(
            "schemaVersion" to JsonPrimitive(1),
            "namespaceId" to j.text(namespace),
            "source" to j.text(source),
            "writerId" to j.text(writer),
            "firstSeq" to JsonPrimitive(1),
            "lastSeq" to JsonPrimitive(2),
            "events" to JsonArray((1..2).map { seq ->
                val change = j.objectOf(
                    "entity" to j.text("rating"),
                    "key" to j.text("chapter:atoon:999999999"),
                    "op" to j.text("put"),
                    "value" to j.objectOf("value" to JsonPrimitive(seq)),
                )
                j.event(writer, seq.toLong(), "2000-01-01T00:00:0${seq}Z", false, listOf(change), JsonObject(emptyMap()))
            }),
        )
    }

    fun valid(namespace: String, filename: String, value: JsonObject): Boolean = runCatching {
        val source = value.getValue("source").jsonPrimitive.content
        val writer = value.getValue("writerId").jsonPrimitive.content
        filename == name(namespace, source, writer) && value == batch(namespace, source, writer)
    }.getOrDefault(false)
}
// KMK <--
