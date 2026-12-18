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
    fun setupRepairOnlyAllowsAdditiveStandaloneDifferences() {
        val emptyPc = JsonObject(before + ("source" to j.text("atpc")))
        fun standalone(snapshot: JsonObject, id: String): JsonObject {
            var result = j.setSection(snapshot, "membership", id, j.parse("""{"state":"standalone","groupId":null}"""))
            result = j.setSection(result, "original", id, j.parse("""{"title":"Original","sourceUrl":"https://example.com/reader/123.html"}"""))
            return j.setSection(result, "standalone", id, j.parse("""{"titleOverride":null,"chapterAlias":null}"""))
        }
        val pc = standalone(emptyPc, "atoon:123")
        val mobile = standalone(before, "atoon:124")
        val diff = AtoonInitialPreview.validateEnrollmentRepair(pc, mobile)
        assertEquals(listOf("atoon:123"), diff.pcOnly)
        assertEquals(listOf("atoon:124"), diff.androidOnly)
        val bothPc = standalone(pc, "atoon:124")
        val bothMobile = standalone(mobile, "atoon:123")
        val aligned = AtoonInitialPreview.validateEnrollmentRepair(bothPc, bothMobile)
        assertTrue(aligned.pcOnly.isEmpty() && aligned.androidOnly.isEmpty())
        val grouped = j.setSection(mobile, "membership", "atoon:124",
            j.parse("""{"state":"grouped","groupId":"00000000-0000-4000-8000-000000000004"}"""))
        assertTrue(runCatching { AtoonInitialPreview.validateEnrollmentRepair(pc, grouped) }.isFailure)
        val pending = JsonObject(mobile + ("pending" to j.parse("""{"items":["atoon:124"]}""").getValue("items")))
        assertTrue(runCatching { AtoonInitialPreview.validateEnrollmentRepair(pc, pending) }.isFailure)
    }

    @Test
    fun initialPreferenceMismatchAndCausalConflictChoice() {
        val green = j.parse("""{"displayName":"sample","color":"#00FF00"}""")
        val red = j.parse("""{"displayName":"sample","color":"#FF0000"}""")
        val key = "tag:sample"
        val local = j.setSection(before, "preference", key, green)
        val remote = j.setSection(before, "preference", key, red)
        assertEquals(null, AtoonSettingsJournal.compatibilityIssue(local, remote, includeSettings = false))
        val baseline = AtoonSettingsJournal.initialBaseline(local, remote)
        assertTrue(j.section(baseline, "preference").isEmpty())
        val own = AtoonSettingsJournal.diff(baseline, local).single()
        val their = AtoonSettingsJournal.diff(baseline, remote).single()
        val peer = "00000000-0000-4000-8000-000000000003"
        val ownEvent = AtoonSettingsJournal.causalEvent(j.event(writer, 1, "2026-12-19T00:00:00Z", false, listOf(own), JsonObject(emptyMap())), 0)
        val theirEvent = AtoonSettingsJournal.causalEvent(j.event(peer, 1, "2026-12-19T00:00:00Z", false, listOf(their), JsonObject(emptyMap())), 0)
        assertEquals(ownEvent, AtoonSyncWire.create(namespace, "atko", writer, listOf(ownEvent)).events.single())
        assertEquals(1L, AtoonSettingsJournal.concurrentLocalSequence(theirEvent, AtoonSettingsJournal.clock(ownEvent), writer))
        assertFalse(AtoonSettingsJournal.sameChange(AtoonSettingsJournal.localChange(local, their), their))
        val resolution = AtoonSettingsJournal.causalEvent(j.event(peer, 2, "2026-12-19T00:00:01Z", false, listOf(own), JsonObject(emptyMap())), 1)
        assertEquals(0L, AtoonSettingsJournal.concurrentLocalSequence(resolution, AtoonSettingsJournal.clock(ownEvent), writer))
        assertTrue(AtoonSettingsJournal.supersedes(resolution, theirEvent, "preference/$key", 1))
        assertFalse(AtoonSettingsJournal.supersedes(resolution, theirEvent, "rating/$key", 1))
        assertTrue(AtoonSettingsJournal.sameChange(own, AtoonSettingsJournal.localChange(local, their)))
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
