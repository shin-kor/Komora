package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

// KMK -->
class AtoonTranslationSyncTest {
    private val j = AtoonSyncJournal
    private val writer = "00000000-0000-4000-8000-000000000001"
    private val namespace = "00000000-0000-4000-8000-000000000002"
    private val before = j.parse("""{"schemaVersion":1,"source":"atko","pending":[],"membership":{},"group":{},"original":{},"standalone":{},"rating":{},"preference":{}}""")

    @Test
    fun simultaneousStandaloneRegistrationRequiresLocalJournalEvidence() {
        val change = j.parse("""{"entity":"membership","key":"atoon:123","op":"put","value":{"state":"standalone","groupId":null}}""")
        val event = j.event(writer, 1, "2026-12-18T00:00:00Z", true, listOf(change), JsonObject(emptyMap()))
        assertTrue(j.isLocalStandaloneRegistration("atoon:123", writer, "$writer:1", event))
        assertFalse(j.isLocalStandaloneRegistration("atoon:124", writer, "$writer:1", event))
        assertFalse(j.isLocalStandaloneRegistration("atoon:123", writer, "$writer:2", event))
        assertFalse(j.isLocalStandaloneRegistration("atoon:123", namespace, "$writer:1", event))
        assertFalse(j.isLocalStandaloneRegistration("atoon:123", writer, "$writer:1", null))
    }

    @Test
    fun removedOriginalRatingsDoNotBlockEnrollment() {
        val rating = j.parse("""{"value":4}""")
        val local = j.setSection(before, "rating", "work:atoon:123", rating)
        assertTrue(AtoonSettingsJournal.compatible(local, before))
        val baseline = AtoonSettingsJournal.initialBaseline(local, before)
        assertTrue(j.section(baseline, "rating").isEmpty())
        assertTrue(AtoonSettingsJournal.diff(baseline, AtoonSettingsJournal.scope(baseline, local)).isEmpty())
        val member = j.parse("""{"state":"standalone","groupId":null}""")
        val active = j.setSection(local, "membership", "atoon:123", member)
        val activeBaseline = j.setSection(baseline, "membership", "atoon:123", member)
        assertFalse(AtoonSettingsJournal.compatible(active, activeBaseline))
        assertTrue(AtoonSettingsJournal.compatibilityIssue(active, activeBaseline)!!.contains("work:atoon:123"))
        assertEquals("rating/work:atoon:123", j.path(AtoonSettingsJournal.diff(activeBaseline, AtoonSettingsJournal.scope(activeBaseline, active)).single()))
    }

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
