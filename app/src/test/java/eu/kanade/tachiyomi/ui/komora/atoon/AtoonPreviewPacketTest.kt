package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

// KMK -->
class AtoonPreviewPacketTest {
    @Test
    fun validatesInitialPreviewEnvelopeAndNamespace() {
        val ns = "00000000-0000-4000-8000-000000000001"
        val writer = "00000000-0000-4000-8000-000000000002"
        val j = AtoonSyncJournal
        val empty = JsonObject(emptyMap())
        val snapshot = j.objectOf(
            "schemaVersion" to JsonPrimitive(1), "source" to j.text("atko"),
            "original" to j.objectOf("atoon:1001" to j.objectOf("title" to j.text("Fixture"), "sourceUrl" to j.text("https://example.com/read/1001"))),
            "membership" to j.objectOf("atoon:1001" to j.objectOf("state" to j.text("standalone"), "groupId" to JsonNull)),
            "group" to empty, "standalone" to empty, "rating" to empty, "preference" to empty, "pending" to JsonArray(emptyList()),
        )
        val packet = AtoonPreviewPacket.create(ns, "atko", writer, snapshot)
        assertEquals(snapshot, AtoonPreviewPacket.parse(ns, packet.identity.name(ns), packet.payload).snapshot)
        assertEquals("fixture", AtoonPreviewPacket.binding("$ns:fixture").folder)
        assertThrows(IllegalArgumentException::class.java) {
            AtoonPreviewPacket.parse(writer, packet.identity.name(ns), packet.payload)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AtoonPreviewPacket.create(ns, "atko", writer, JsonObject(snapshot + ("localPath" to j.text("forbidden"))))
        }
    }
}
// KMK <--
