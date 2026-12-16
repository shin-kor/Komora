package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// KMK -->
class AtoonSyncFixtureTest {
    @Test
    fun fixtureValidatesIdentityAndSequence() {
        val ns = AtoonSyncFixture.namespace("fixture-folder")
        assertTrue(ns == "bb1b3e9c-d8ce-4ba7-a8a6-f4a520577b39")
        val writer = "00000000-0000-4000-8000-000000000001"
        val batch = AtoonSyncFixture.batch(ns, "atpc", writer)
        val name = AtoonSyncFixture.name(ns, "atpc", writer)
        assertTrue(AtoonSyncFixture.valid(ns, name, batch))
        assertFalse(AtoonSyncFixture.valid(AtoonSyncFixture.namespace("other"), name, batch))
        assertFalse(AtoonSyncFixture.valid(ns, AtoonSyncFixture.name(ns, "atko", writer), batch))
        assertFalse(AtoonSyncFixture.valid(ns, name, JsonObject(batch + ("lastSeq" to JsonPrimitive(3)))))
    }
}
// KMK <--
