package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AtoonSyncJournalTest {
    private val j = AtoonSyncJournal
    private val writer = "00000000-0000-4000-8000-000000000001"
    private val groupId = "00000000-0000-4000-8000-000000000002"
    private val at = "2026-12-16T00:00:00Z"
    private val empty = JsonObject(emptyMap())
    private val standalone = j.parse("""{"state":"standalone","groupId":null}""")
    private val grouped = j.parse("""{"state":"grouped","groupId":"$groupId"}""")
    private val group = j.parse("""{"title":"Collection","representative":"atoon:2","members":[{"originalId":"atoon:2","alias":"Second"},{"originalId":"atoon:1","alias":null}]}""")
    private fun state(members: JsonObject, groups: JsonObject = empty, extra: Map<String, JsonElement> = emptyMap()) =
        JsonObject(mapOf("schemaVersion" to JsonPrimitive(1), "source" to j.text("atko"), "pending" to JsonArray(emptyList()),
            "membership" to members, "group" to groups) + extra)
    private val before = state(j.objectOf("atoon:1" to standalone, "atoon:2" to standalone))
    private val after = state(j.objectOf("atoon:1" to grouped, "atoon:2" to grouped), j.objectOf(groupId to group))

    @Test fun mergeAndSplitAreAtomic() {
        val diff = j.diff(before, after)
        assertTrue(diff.data.isEmpty())
        assertEquals(3, diff.structure.size)
        val event = j.event(writer, 1, at, true, diff.structure, empty)
        assertEquals(after, j.planStructure(before, event, empty))
        val revisions = j.updateRevisions(empty, event)
        val split = j.event(writer, 2, at, true, j.diff(after, before).structure, revisions)
        assertEquals(before, j.planStructure(after, split, revisions))
        assertEquals(3, split.getValue("expected").jsonObject.size)
        assertThrows(IllegalArgumentException::class.java) { j.planStructure(before, event, revisions) }
    }

    @Test fun invalidOrIncompleteGroupChangesAreRejected() {
        val changes = j.diff(before, after).structure
        val incomplete = j.event(writer, 1, at, true, changes.filter { j.str(it, "entity") == "group" }, empty)
        assertThrows(IllegalArgumentException::class.java) { j.planStructure(before, incomplete, empty) }
        val malformed = JsonObject(after + ("group" to j.objectOf(groupId to JsonObject(group + ("representative" to j.text("atoon:99"))))))
        assertThrows(IllegalArgumentException::class.java) { j.ready(malformed) }
        val pending = JsonObject(before + ("pending" to JsonArray(listOf(j.text("atoon:1")))))
        assertThrows(IllegalArgumentException::class.java) { j.diff(before, pending) }
    }

    @Test fun removalUsesTombstoneAndClearedRatingUsesNull() {
        val rated = state(j.section(before, "membership"), extra = mapOf("rating" to j.objectOf("work:atoon:1" to j.parse("""{"value":4}""")),
            "preference" to j.objectOf("artist:test" to j.parse("""{"displayName":"Test","color":"#123456"}"""))))
        val removed = state(j.objectOf("atoon:2" to standalone))
        val changes = j.diff(rated, removed)
        assertEquals(j.removed(), changes.structure.single().getValue("value"))
        assertEquals(JsonNull, changes.data.single { j.str(it, "entity") == "rating" }.getValue("value").jsonObject["value"])
        assertEquals("delete", j.str(changes.data.single { j.str(it, "entity") == "preference" }, "op"))
        val applied = j.planStructure(rated, j.event(writer, 1, at, true, changes.structure, empty), empty)
        assertFalse(j.section(applied, "membership").containsKey("atoon:1"))
        assertNotNull(j.section(applied, "rating")["work:atoon:1"])
        assertTrue(j.diff(after, after).structure.isEmpty())
    }
}
