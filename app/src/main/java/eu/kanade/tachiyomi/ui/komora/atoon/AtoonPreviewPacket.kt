package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.util.UUID

// KMK -->
internal object AtoonPreviewPacket {
    const val MAX_BYTES = 12 * 1024 * 1024

    data class Binding(val namespace: String, val folder: String) {
        override fun toString() = "$namespace:$folder"
    }

    data class Identity(val source: String, val writer: String, val previewId: String) {
        fun name(namespace: String) = "atoon-preview-v1-$namespace-$source-$writer-$previewId.json"
    }

    data class Packet(val identity: Identity, val snapshot: JsonObject, val payload: JsonObject)

    fun binding(text: String): Binding {
        val parts = text.trim().split(':')
        require(parts.size == 2 && AtoonSyncFixture.writer(parts[0]) && parts[1].matches(Regex("[A-Za-z0-9_-]{1,200}"))) {
            "Invalid sync connection code"
        }
        return Binding(parts[0], parts[1])
    }

    fun identity(namespace: String, name: String): Identity {
        val prefix = "atoon-preview-v1-$namespace-"
        require(name.startsWith(prefix))
        val rest = name.removePrefix(prefix)
        require(rest.length == 83 && rest.endsWith(".json") && rest[4] == '-' && rest[41] == '-')
        val source = rest.substring(0, 4)
        val writer = rest.substring(5, 41)
        val preview = rest.substring(42, 78)
        require(source in setOf("atpc", "atko") && AtoonSyncFixture.writer(writer) && AtoonSyncFixture.writer(preview))
        return Identity(source, writer, preview)
    }

    fun create(namespace: String, source: String, writer: String, snapshot: JsonObject): Packet {
        val id = Identity(source, writer, UUID.randomUUID().toString())
        val j = AtoonSyncJournal
        val payload = j.objectOf(
            "schemaVersion" to JsonPrimitive(1), "kind" to j.text("initial-preview"), "namespaceId" to j.text(namespace),
            "source" to j.text(source), "writerId" to j.text(writer), "previewId" to j.text(id.previewId), "snapshot" to snapshot,
        )
        return parse(namespace, id.name(namespace), payload)
    }

    fun parse(namespace: String, filename: String, payload: JsonObject): Packet {
        require(AtoonSyncFixture.writer(namespace) && payload.toString().toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        val id = identity(namespace, filename)
        require(payload.keys == setOf("schemaVersion", "kind", "namespaceId", "source", "writerId", "previewId", "snapshot"))
        require(payload["schemaVersion"] == JsonPrimitive(1) && payload["kind"] == JsonPrimitive("initial-preview") &&
            payload["namespaceId"] == JsonPrimitive(namespace) && payload["source"] == JsonPrimitive(id.source) &&
            payload["writerId"] == JsonPrimitive(id.writer) && payload["previewId"] == JsonPrimitive(id.previewId))
        val snapshot = payload.getValue("snapshot").jsonObject
        AtoonSyncWire.validatePreview(snapshot, id.source)
        return Packet(id, snapshot, payload)
    }
}
// KMK <--
