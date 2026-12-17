package eu.kanade.tachiyomi.ui.komora.atoon

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// KMK -->
class AtoonSettingsJournalTest {
    private val j = AtoonSyncJournal
    private val writer = "00000000-0000-4000-8000-000000000001"
    private val before = j.parse("""{"schemaVersion":1,"source":"atko","pending":[],"membership":{},"group":{},"original":{},"standalone":{},"rating":{"work:atoon:1":{"value":3}},"preference":{"tag:male:x":{"displayName":"x ♂","color":"#123456"}}}""")
    private val after = j.parse("""{"schemaVersion":1,"source":"atko","pending":[],"membership":{"atoon:2":{"state":"standalone","groupId":null}},"group":{},"original":{},"standalone":{},"rating":{},"preference":{"tag:male:x":{"displayName":"male:x","color":"#123456"},"artist:y":{"displayName":"Y","color":"#AAAAAA"}}}""")

    @Test
    fun onlySettingsAreCheckpointed() {
        val changes = AtoonSettingsJournal.diff(before, after)
        assertEquals(setOf("rating/work:atoon:1", "preference/artist:y"), changes.map(j::path).toSet())
        val updated = AtoonSettingsJournal.replaceSettings(before, after)
        assertEquals(before["membership"], updated["membership"])
        assertTrue(AtoonSettingsJournal.diff(updated, after).isEmpty())
        assertEquals("x ♂", AtoonSettingsJournal.label("tag:male:x", "male:x"))
        assertFalse(AtoonSettingsJournal.compatible(before, after))
    }

    @Test
    fun latestTimestampThenWriterAndNumericSequence() {
        val change = AtoonSettingsJournal.diff(before, after).first()
        val revisions = j.objectOf()
        val a = j.event(writer, 9, "2026-12-17T00:00:00Z", false, listOf(change), revisions)
        val b = j.event(writer, 10, "2026-12-17T00:00:00Z", false, listOf(change), revisions)
        assertTrue(AtoonSettingsJournal.newer(b, AtoonSettingsJournal.clock(a)))
        assertFalse(AtoonSettingsJournal.newer(a, AtoonSettingsJournal.clock(b)))
        assertFalse(AtoonSettingsJournal.newer(a, AtoonSettingsJournal.clock(a)))
        assertEquals("2026-12-17T00:00:00.001Z", AtoonSettingsJournal.causalTime("2026-12-16T00:00:00Z", AtoonSettingsJournal.clock(a)))
    }
}
// KMK <--
