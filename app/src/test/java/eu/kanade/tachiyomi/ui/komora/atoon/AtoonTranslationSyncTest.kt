package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// KMK -->
class AtoonTranslationSyncTest {
    private val j = AtoonSyncJournal
    private val writer = "00000000-0000-4000-8000-000000000001"
    private val namespace = "00000000-0000-4000-8000-000000000002"
    private val before = j.parse("""{"schemaVersion":1,"source":"atko","pending":[],"membership":{},"group":{},"original":{},"standalone":{},"rating":{},"preference":{}}""")

    @Test
    fun translationPutAndResetUseIndependentDataEvents() {
        val value = j.parse("""{"original":"Original","translated":"번역"}""")
        val after = j.setSection(before, "translation", "atoon:123", value)
        val change = AtoonSettingsJournal.diff(before, after).single()
        assertEquals("translation/atoon:123", j.path(change))
        assertEquals("put", j.str(change, "op"))
        val event = j.event(writer, 1, "2026-12-18T00:00:00Z", false, listOf(change), JsonObject(emptyMap()))
        assertEquals(event, AtoonSyncWire.create(namespace, "atko", writer, listOf(event)).events.single())
        val reset = AtoonSettingsJournal.diff(after, before).single()
        assertEquals("delete", j.str(reset, "op"))
        val deletion = j.event(writer, 2, "2026-12-18T00:00:01Z", false, listOf(reset), JsonObject(emptyMap()))
        assertEquals(deletion, AtoonSyncWire.create(namespace, "atko", writer, listOf(deletion)).events.single())
        assertTrue(AtoonSettingsJournal.compatible(before, after))
        assertEquals(listOf(change), AtoonSettingsJournal.diff(AtoonSettingsJournal.initialBaseline(after, before), after))
        assertTrue(AtoonSettingsJournal.diff(AtoonSettingsJournal.initialBaseline(after, after), after).isEmpty())
        AtoonSyncWire.validatePreview(before, "atko")
        AtoonSyncWire.validatePreview(after, "atko")
        val titles = mapOf("atoon:123" to AtoonTranslatedTitle("Original", "번역"))
        assertEquals("번역", titles.displayTitle("https://example.com/123", "Original"))
        assertEquals("Custom", titles.displayTitle("https://example.com/123", "Custom"))
    }
}
// KMK <--
