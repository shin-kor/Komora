package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

// KMK -->
class AtoonSyncWireTest {
    private val namespace = "00000000-0000-4000-8000-000000000001"
    private val writer = "00000000-0000-4000-8000-000000000002"

    @Test
    fun halfStarRatingsRoundTripAndRejectOtherFractions() {
        val j = AtoonSyncJournal
        fun event(value: String) = j.parse(
            """{"seq":1,"eventId":"$writer:1","at":"2026-12-18T00:00:00Z","kind":"data","expected":{},"changes":[{"entity":"rating","key":"work:atoon:1001","op":"put","value":{"value":$value}}]}""",
        )
        for (value in listOf("0.5", "3", "3.5", "5", "null")) {
            val parsed = AtoonSyncWire.create(namespace, "atko", writer, listOf(event(value)))
            assertEquals(event(value), parsed.events.single())
        }
        for (value in listOf("0", "2.25", "5.5", "\"3.5\"")) {
            assertThrows(IllegalArgumentException::class.java) { AtoonSyncWire.create(namespace, "atko", writer, listOf(event(value))) }
        }
        assertEquals(JsonPrimitive(3), AtoonRating.json(3.0))
        assertEquals(JsonPrimitive(3.5), AtoonRating.json(3.5))
        assertEquals(3.5, requireNotNull(AtoonRating.parse(JsonPrimitive(3.5))), 0.0)
    }

    @Test
    fun verifiesBatchAndRejectsWrongIdentityOrFields() {
        val payload = AtoonSyncFixture.batch(namespace, "atko", writer)
        val parsed = AtoonSyncWire.parse(payload.toString(), namespace)
        assertEquals(parsed.payload, AtoonSyncWire.create(namespace, "atko", writer, parsed.events).payload)
        assertEquals(2, parsed.events.size)
        assertThrows(IllegalArgumentException::class.java) {
            AtoonSyncWire.parse(payload.toString(), writer)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AtoonSyncWire.parse(payload.toString(), namespace, "wrong.json")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AtoonSyncWire.parse(JsonObject(payload + ("unknown" to JsonPrimitive(true))).toString(), namespace)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AtoonSyncWire.parse(JsonObject(payload + ("lastSeq" to JsonPrimitive(3))).toString(), namespace)
        }
    }

    @Test
    fun validatesSharedReferenceExamples() {
        val pc = AtoonSyncWire.parse("{\n  \"schemaVersion\": 1,\n  \"namespaceId\": \"00000000-0000-4000-8000-000000000001\",\n  \"source\": \"atpc\",\n  \"writerId\": \"00000000-0000-4000-8000-000000000003\",\n  \"firstSeq\": 1,\n  \"lastSeq\": 2,\n  \"events\": [\n    {\n      \"seq\": 1,\n      \"eventId\": \"00000000-0000-4000-8000-000000000003:1\",\n      \"at\": \"2026-12-16T12:00:01Z\",\n      \"kind\": \"data\",\n      \"expected\": {},\n      \"changes\": [\n        {\n          \"entity\": \"rating\",\n          \"key\": \"chapter:atoon:1001\",\n          \"op\": \"put\",\n          \"value\": {\n            \"value\": 4\n          }\n        }\n      ]\n    },\n    {\n      \"seq\": 2,\n      \"eventId\": \"00000000-0000-4000-8000-000000000003:2\",\n      \"at\": \"2026-12-16T12:00:02Z\",\n      \"kind\": \"structure\",\n      \"expected\": {\n        \"membership/atoon:1001\": \"00000000-0000-4000-8000-000000000002:2\"\n      },\n      \"changes\": [\n        {\n          \"entity\": \"membership\",\n          \"key\": \"atoon:1001\",\n          \"op\": \"put\",\n          \"value\": {\n            \"state\": \"removed\",\n            \"groupId\": null\n          }\n        }\n      ]\n    }\n  ]\n}\n", namespace)
        val android = AtoonSyncWire.parse("{\n  \"schemaVersion\": 1,\n  \"namespaceId\": \"00000000-0000-4000-8000-000000000001\",\n  \"source\": \"atko\",\n  \"writerId\": \"00000000-0000-4000-8000-000000000002\",\n  \"firstSeq\": 1,\n  \"lastSeq\": 3,\n  \"events\": [\n    {\n      \"seq\": 1,\n      \"eventId\": \"00000000-0000-4000-8000-000000000002:1\",\n      \"at\": \"2026-12-16T12:00:01Z\",\n      \"kind\": \"data\",\n      \"expected\": {},\n      \"changes\": [\n        {\n          \"entity\": \"original\",\n          \"key\": \"atoon:1001\",\n          \"op\": \"put\",\n          \"value\": {\n            \"title\": \"Fixture A\",\n            \"sourceUrl\": \"https://example.com/work/1001.html\",\n            \"tags\": [\n              \"fixture\"\n            ]\n          }\n        },\n        {\n          \"entity\": \"original\",\n          \"key\": \"atoon:1002\",\n          \"op\": \"put\",\n          \"value\": {\n            \"title\": \"Fixture B\",\n            \"sourceUrl\": \"https://example.com/work/1002.html\"\n          }\n        }\n      ]\n    },\n    {\n      \"seq\": 2,\n      \"eventId\": \"00000000-0000-4000-8000-000000000002:2\",\n      \"at\": \"2026-12-16T12:00:02Z\",\n      \"kind\": \"structure\",\n      \"expected\": {\n        \"membership/atoon:1001\": null,\n        \"membership/atoon:1002\": null\n      },\n      \"changes\": [\n        {\n          \"entity\": \"membership\",\n          \"key\": \"atoon:1001\",\n          \"op\": \"put\",\n          \"value\": {\n            \"state\": \"standalone\",\n            \"groupId\": null\n          }\n        },\n        {\n          \"entity\": \"membership\",\n          \"key\": \"atoon:1002\",\n          \"op\": \"put\",\n          \"value\": {\n            \"state\": \"standalone\",\n            \"groupId\": null\n          }\n        }\n      ]\n    },\n    {\n      \"seq\": 3,\n      \"eventId\": \"00000000-0000-4000-8000-000000000002:3\",\n      \"at\": \"2026-12-16T12:00:03Z\",\n      \"kind\": \"structure\",\n      \"expected\": {\n        \"membership/atoon:1001\": \"00000000-0000-4000-8000-000000000002:2\",\n        \"membership/atoon:1002\": \"00000000-0000-4000-8000-000000000002:2\",\n        \"group/00000000-0000-4000-8000-000000000004\": null\n      },\n      \"changes\": [\n        {\n          \"entity\": \"membership\",\n          \"key\": \"atoon:1001\",\n          \"op\": \"put\",\n          \"value\": {\n            \"state\": \"grouped\",\n            \"groupId\": \"00000000-0000-4000-8000-000000000004\"\n          }\n        },\n        {\n          \"entity\": \"membership\",\n          \"key\": \"atoon:1002\",\n          \"op\": \"put\",\n          \"value\": {\n            \"state\": \"grouped\",\n            \"groupId\": \"00000000-0000-4000-8000-000000000004\"\n          }\n        },\n        {\n          \"entity\": \"group\",\n          \"key\": \"00000000-0000-4000-8000-000000000004\",\n          \"op\": \"put\",\n          \"value\": {\n            \"title\": \"Fixture collection\",\n            \"representative\": \"atoon:1001\",\n            \"members\": [\n              {\n                \"originalId\": \"atoon:1001\",\n                \"alias\": \"Episode 1\"\n              },\n              {\n                \"originalId\": \"atoon:1002\",\n                \"alias\": \"Episode 2\"\n              }\n            ]\n          }\n        }\n      ]\n    }\n  ]\n}\n", namespace)
        assertEquals("atpc", pc.source)
        assertEquals("atko", android.source)
        assertEquals(2, pc.events.size)
        assertEquals(3, android.events.size)
    }

    @Test
    fun previewsWithoutMergingOrChangingSource() {
        fun snapshot(source: String, ids: List<String>): JsonObject {
            val j = AtoonSyncJournal
            val membership = JsonObject(ids.associateWith { j.objectOf("state" to j.text("standalone"), "groupId" to JsonNull) })
            val original = JsonObject(ids.associateWith { j.objectOf("title" to j.text(it)) })
            val empty = JsonObject(emptyMap())
            return j.objectOf(
                "schemaVersion" to JsonPrimitive(1), "source" to j.text(source), "membership" to membership, "original" to original,
                "group" to empty, "standalone" to empty, "rating" to empty, "preference" to empty, "pending" to JsonArray(emptyList()),
            )
        }
        val pc = snapshot("atpc", listOf("atoon:1001", "atoon:1002"))
        val android = snapshot("atko", listOf("atoon:1002", "atoon:1003"))
        val before = pc.toString()
        val overview = AtoonInitialPreview.compare(pc, android)
        assertEquals(listOf("atoon:1001"), overview.pcOnly)
        assertEquals(listOf("atoon:1003"), overview.androidOnly)
        assertEquals(listOf("atoon:1002"), overview.shared)
        assertEquals(emptyList<String>(), overview.structureConflicts)
        assertEquals(before, pc.toString())
    }
}
// KMK <--
