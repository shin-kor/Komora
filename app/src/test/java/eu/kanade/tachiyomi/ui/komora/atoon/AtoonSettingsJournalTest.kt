package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.jsonObject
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
    fun stagedSequenceMustNotSkipOrOverflow() {
        j.requireNext(0, 1)
        j.requireNext(8, 9)
        assertTrue(runCatching { j.requireNext(1, 3) }.isFailure)
        assertTrue(runCatching { j.requireNext(2, 2) }.isFailure)
        assertTrue(runCatching { j.requireNext(Long.MAX_VALUE, Long.MIN_VALUE) }.isFailure)
    }

    @Test
    fun appliedReceiptIsBoundToBothWriters() {
        val peer = "00000000-0000-4000-8000-000000000002"
        val namespace = "00000000-0000-4000-8000-000000000003"
        val receipt = AtoonDriveProbe.receipt(namespace, "atko", writer, peer, 7)
        assertEquals(7L, AtoonDriveProbe.readReceipt(receipt, namespace, "atko", writer, peer))
        assertTrue(runCatching { AtoonDriveProbe.readReceipt(receipt, namespace, "atko", peer, writer) }.isFailure)
        assertTrue(runCatching { AtoonDriveProbe.receipt(namespace, "atko", writer, peer, -1) }.isFailure)
    }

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
    fun standaloneRegistrationAndRemovalKeepRevision() {
        val info = j.parse("""{"title":"Sample","sourceUrl":"https://example.com/reader/2.html"}""")
        val registered = j.setSection(after, "original", "atoon:2", info)
        val change = j.standaloneChanges(before, registered).single()
        val add = j.event(writer, 1, "2026-12-17T00:00:00Z", true, listOf(change), j.objectOf())
        val catalog = j.setSection(before, "original", "atoon:2", info)
        val added = j.planStructure(catalog, add, j.objectOf())
        val revisions = j.updateRevisions(j.objectOf(), add)
        assertEquals("standalone", j.memberState(added, "atoon:2"))
        val remove = j.standaloneChanges(added, before).single()
        val deletion = j.event(writer, 2, "2026-12-17T00:00:01Z", true, listOf(remove), revisions)
        val removed = j.planStructure(added, deletion, revisions)
        assertEquals(null, j.memberState(removed, "atoon:2"))
        assertEquals(info, j.section(removed, "original")["atoon:2"])
        assertEquals(deletion["eventId"], j.updateRevisions(revisions, deletion)["membership/atoon:2"])
        assertTrue(j.standaloneChanges(removed, before).isEmpty())
    }

    @Test
    fun metadataChangesAreFieldLevelAndIgnoreUnknownCatalogueValues() {
        val base = j.setSection(j.setSection(after, "original", "atoon:2",
            j.parse("""{"title":"Old","sourceUrl":"https://example.com/2.html","authors":["A"],"pageCount":3}""")),
            "standalone", "atoon:2", j.parse("""{"titleOverride":"Custom","chapterAlias":null}"""))
        val updated = j.setSection(j.setSection(base, "original", "atoon:2",
            j.parse("""{"title":"New","sourceUrl":"https://example.com/2.html","authors":[]}""")),
            "standalone", "atoon:2", j.parse("""{"titleOverride":null,"chapterAlias":"Alias"}"""))
        val patches = j.metadataChanges(base, updated)
        assertEquals(setOf("original/atoon:2/title", "standalone/atoon:2/titleOverride", "standalone/atoon:2/chapterAlias"),
            patches.map(j::metadataPath).toSet())
        val result = patches.fold(base, j::applyMetadata)
        assertTrue(j.metadataChanges(result, updated).isEmpty())
        assertEquals(base["membership"], result["membership"])
        assertEquals(j.section(base, "original").getValue("atoon:2").jsonObject["authors"],
            j.section(result, "original").getValue("atoon:2").jsonObject["authors"])
    }

    @Test
    fun groupRevisionsAndSplitAreAtomic() {
        val id = "00000000-0000-4000-8000-000000000002"
        val standalone = j.parse("""{"schemaVersion":1,"source":"atko","pending":[],"membership":{"atoon:1":{"state":"standalone","groupId":null},"atoon:2":{"state":"standalone","groupId":null}},"group":{},"original":{"atoon:1":{"title":"One"},"atoon:2":{"title":"Two"}},"standalone":{},"rating":{},"preference":{}}""")
        val grouped = j.parse("""{"schemaVersion":1,"source":"atko","pending":[],"membership":{"atoon:1":{"state":"grouped","groupId":"$id"},"atoon:2":{"state":"grouped","groupId":"$id"}},"group":{"$id":{"title":"Group","representative":"atoon:2","members":[{"originalId":"atoon:2","alias":"Second"},{"originalId":"atoon:1","alias":null}]}},"original":{"atoon:1":{"title":"One"},"atoon:2":{"title":"Two"}},"standalone":{},"rating":{},"preference":{}}""")
        val merge = j.event(writer, 1, "2026-12-17T00:00:00Z", true, j.groupChanges(standalone, grouped), j.objectOf())
        val target = j.planGroupStructure(standalone, merge, j.objectOf())
        assertEquals(grouped["membership"], target["membership"])
        assertEquals(grouped["group"], target["group"])
        assertTrue(j.groupChanges(target, grouped).isEmpty())
        val revisions = j.updateRevisions(j.objectOf(), merge)
        assertTrue(runCatching { j.planGroupStructure(target, merge, revisions) }.isFailure)
        val split = j.event(writer, 2, "2026-12-17T00:00:01Z", true, j.groupChanges(target, standalone), revisions)
        val restored = j.planGroupStructure(target, split, revisions)
        assertEquals(standalone["membership"], restored["membership"])
        assertEquals(standalone["group"], restored["group"])
        assertEquals(standalone["original"], restored["original"])
    }

    @Test
    fun independentGroupsSplitButTransfersStayAtomic() {
        val a = "00000000-0000-4000-8000-000000000002"
        val b = "00000000-0000-4000-8000-000000000003"
        val c = "00000000-0000-4000-8000-000000000004"
        var base = j.parse("""{"schemaVersion":1,"source":"atko","pending":[],"membership":{},"group":{},"original":{},"standalone":{},"rating":{},"preference":{}}""")
        for (id in 1..7) {
            base = j.setSection(base, "original", "atoon:$id", j.parse("""{"title":"Original $id"}"""))
            base = j.setStandalone(base, "atoon:$id", j.parse("""{"state":"standalone","groupId":null}"""))
        }
        fun group(snapshot: kotlinx.serialization.json.JsonObject, key: String, vararg ids: Int): kotlinx.serialization.json.JsonObject {
            val members = ids.joinToString(",") { """{"originalId":"atoon:$it","alias":null}""" }
            var result = j.setSection(snapshot, "group", key, j.parse("""{"title":"Group","representative":"atoon:${ids.first()}","members":[$members]}"""))
            for (id in ids) {
                result = j.setSection(result, "membership", "atoon:$id", j.parse("""{"state":"grouped","groupId":"$key"}"""))
                result = j.setSection(result, "standalone", "atoon:$id", null)
            }
            return result
        }
        val grouped = group(group(group(base, a, 1, 2, 3), b, 4, 5), c, 6, 7)
        val changes = j.groupChanges(base, grouped)
        val independent = j.structureComponents(base, grouped, changes)
        assertEquals(listOf(4, 3, 3), independent.map { it.size })
        assertEquals(changes.toSet(), independent.flatten().toSet())
        assertEquals(listOf(4, 3, 3), j.structureComponents(grouped, base, j.groupChanges(grouped, base)).map { it.size })
        assertTrue(j.structureComponents(base, base, emptyList()).isEmpty())

        var snapshot = base
        var revisions = j.objectOf()
        var seq = 1L
        for (component in independent) {
            val event = j.event(writer, seq++, "2026-12-17T00:00:00Z", true, component, revisions)
            snapshot = j.planGroupStructure(snapshot, event, revisions)
            revisions = j.updateRevisions(revisions, event)
        }
        assertEquals(grouped["group"], snapshot["group"])
        assertEquals(grouped["membership"], snapshot["membership"])

        val transferred = group(group(group(snapshot, a, 1, 2), b, 3, 4, 5), c, 7, 6)
        val moved = j.structureComponents(snapshot, transferred, j.groupChanges(snapshot, transferred))
        assertEquals(listOf(3, 1), moved.map { it.size })
        assertEquals(setOf("group/$a", "group/$b", "membership/atoon:3"), moved.first().map(j::path).toSet())
        for (component in moved) {
            val event = j.event(writer, seq++, "2026-12-17T00:00:00Z", true, component, revisions)
            snapshot = j.planGroupStructure(snapshot, event, revisions)
            revisions = j.updateRevisions(revisions, event)
        }
        assertEquals(transferred["group"], snapshot["group"])
        assertEquals(transferred["membership"], snapshot["membership"])
    }

    @Test
    fun concurrentMergeSupportsIdenticalAndOverlappingMembers() {
        val pc = "00000000-0000-4000-8000-000000000002"
        val ownGroup = "00000000-0000-4000-8000-000000000003"
        val pcGroup = "00000000-0000-4000-8000-000000000004"
        val base = j.parse("""{"schemaVersion":1,"source":"atko","pending":[],"membership":{"atoon:1":{"state":"standalone","groupId":null},"atoon:2":{"state":"standalone","groupId":null},"atoon:3":{"state":"standalone","groupId":null}},"group":{},"original":{"atoon:1":{"title":"One","sourceUrl":"https://example.com/1.html"},"atoon:2":{"title":"Two","sourceUrl":"https://example.com/2.html"},"atoon:3":{"title":"Three","sourceUrl":"https://example.com/3.html"}},"standalone":{"atoon:1":{"titleOverride":null,"chapterAlias":null},"atoon:2":{"titleOverride":null,"chapterAlias":null},"atoon:3":{"titleOverride":null,"chapterAlias":null}},"rating":{},"preference":{}}""")
        fun event(author: String, key: String, title: String, vararg ids: Int): kotlinx.serialization.json.JsonObject {
            val members = ids.joinToString(",") { """{"originalId":"atoon:$it","alias":null}""" }
            val group = j.parse("""{"entity":"group","key":"$key","op":"put","value":{"title":"$title","representative":"atoon:${ids.first()}","members":[$members]}}""")
            val changes = listOf(group) + ids.map { j.parse("""{"entity":"membership","key":"atoon:$it","op":"put","value":{"state":"grouped","groupId":"$key"}}""") }
            return j.event(author, 1, "2026-12-17T00:00:00Z", true, changes, j.objectOf())
        }
        val local = event(writer, ownGroup, "Mobile", 1, 2)
        val incoming = event(pc, pcGroup, "PC", 2, 1)
        val missingOriginal = j.setSection(base, "original", "atoon:1", null)
        assertTrue(runCatching { j.planGroupStructure(missingOriginal, local, j.objectOf()) }.isFailure)
        val current = j.planGroupStructure(base, local, j.objectOf())
        val clocks = j.updateRevisions(j.objectOf(), local)
        assertEquals(ownGroup, j.concurrentMergeGroup(current, incoming, local, clocks))
        val overlap = event(pc, pcGroup, "Overlap", 3, 2)
        assertEquals(ownGroup, j.concurrentMergeGroup(current, overlap, local, clocks))
        assertEquals(null, j.concurrentMergeGroup(current, event(pc, pcGroup, "Disjoint", 3, 4), local, clocks))
        assertEquals(null, j.concurrentMergeGroup(current, overlap, local, clocks + ("membership/atoon:3" to j.text("$writer:2"))))
        val overlapTarget = j.planConcurrentMerge(current, overlap, ownGroup, clocks)
        val overlapExpected = j.planGroupStructure(base, overlap, j.objectOf())
        assertEquals(overlapExpected["group"], overlapTarget["group"])
        assertEquals(overlapExpected["membership"], overlapTarget["membership"])
        assertEquals(overlapExpected["standalone"], overlapTarget["standalone"])
        assertEquals(base["original"], overlapTarget["original"])
        val overlapClocks = j.updateRevisions(clocks, overlap)
        assertEquals(local["eventId"], overlapClocks["membership/atoon:1"])
        assertEquals(overlap["eventId"], overlapClocks["membership/atoon:2"])
        assertEquals(overlap["eventId"], overlapClocks["membership/atoon:3"])
        val target = j.planConcurrentMerge(current, incoming, ownGroup, clocks)
        val expected = j.planGroupStructure(base, incoming, j.objectOf())
        assertEquals(expected["group"], target["group"])
        assertEquals(expected["membership"], target["membership"])
        assertEquals(expected["original"], target["original"])
        val edited = clocks + ("group/$ownGroup" to j.text("$writer:2"))
        assertEquals(null, j.concurrentMergeGroup(current, incoming, local, edited))
        val large = event(pc, pcGroup, "x".repeat(300 * 1024), 1, 2)
        val batch = AtoonSyncWire.pack(ownGroup, "atpc", pc, listOf(large)).single()
        assertEquals(listOf(large), batch.events)
        assertTrue(batch.payload.toString().toByteArray().size > AtoonSyncWire.NORMAL_BYTES)
        assertTrue(runCatching {
            AtoonSyncWire.create(ownGroup, "atpc", pc, listOf(event(pc, pcGroup, "x".repeat(512 * 1024), 1, 2)))
        }.isFailure)
    }

    @Test
    fun existingGroupSplitVersusAddAndRenameConverge() {
        val peer = "00000000-0000-4000-8000-000000000002"
        val group = "00000000-0000-4000-8000-000000000003"
        var base = j.parse("""{"schemaVersion":1,"source":"atko","pending":[],"membership":{},"group":{},"original":{},"standalone":{},"rating":{},"preference":{}}""")
        for (id in 1..3) {
            base = j.setSection(base, "original", "atoon:$id", j.parse("""{"title":"Original $id","sourceUrl":"https://example.com/$id.html"}"""))
            base = j.setStandalone(base, "atoon:$id", j.parse("""{"state":"standalone","groupId":null}"""))
        }
        fun grouped(vararg ids: Int): kotlinx.serialization.json.JsonObject {
            val members = ids.joinToString(",") { """{"originalId":"atoon:$it","alias":null}""" }
            var snapshot = j.setSection(base, "group", group, j.parse("""{"title":"Group","representative":"atoon:${ids.first()}","members":[$members]}"""))
            for (id in ids) {
                snapshot = j.setSection(snapshot, "membership", "atoon:$id", j.parse("""{"state":"grouped","groupId":"$group"}"""))
                snapshot = j.setSection(snapshot, "standalone", "atoon:$id", null)
            }
            return snapshot
        }
        val start = grouped(1, 2)
        val revisions = j.objectOf()
        val split = j.event(writer, 1, "2026-12-17T00:00:00Z", true, j.groupChanges(start, base), revisions)
        val add = j.event(peer, 1, "2026-12-17T00:00:00Z", true, j.groupChanges(start, grouped(1, 2, 3)), revisions)
        val splitState = j.planGroupStructure(start, split, revisions)
        val addState = j.planGroupStructure(start, add, revisions)
        val splitClocks = j.updateRevisions(revisions, split)
        val addClocks = j.updateRevisions(revisions, add)
        assertTrue(j.concurrentExistingGroup(splitState, add, split, splitClocks))
        assertTrue(j.concurrentExistingGroup(addState, split, add, addClocks))
        val targetSplit = j.planExistingGroupConflict(addState, split, add, addClocks)
        val targetAdd = j.planExistingGroupConflict(splitState, add, split, splitClocks)
        assertEquals(splitState["group"], targetSplit["group"])
        assertEquals(splitState["membership"], targetSplit["membership"])
        assertEquals(splitState["standalone"], targetSplit["standalone"])
        assertEquals(addState["group"], targetAdd["group"])
        assertEquals(addState["membership"], targetAdd["membership"])
        assertEquals(base["original"], targetAdd["original"])
        val renamed = grouped(2, 1)
        val rename = j.event(writer, 1, "2026-12-17T00:00:00Z", true, j.groupChanges(start, renamed), revisions)
        assertTrue(j.concurrentExistingGroup(addState, rename, add, addClocks))
        val targetRename = j.planExistingGroupConflict(addState, rename, add, addClocks)
        assertEquals(renamed["group"], targetRename["group"])
        assertEquals(renamed["membership"], targetRename["membership"])
        assertFalse(j.concurrentExistingGroup(splitState, add, split, splitClocks + ("membership/atoon:3" to j.text("$writer:2"))))
        val removed = j.setSection(base, "membership", "atoon:1", null)
        val removal = j.event(writer, 1, "2026-12-17T00:00:00Z", true, j.groupChanges(start, removed), revisions)
        assertFalse(j.concurrentExistingGroup(addState, removal, add, addClocks))
    }

    @Test
    fun equivalentRevisionsAreAcceptedOnlyUntilNextChange() {
        val path = "group/00000000-0000-4000-8000-000000000002"
        val own = j.text("$writer:1")
        val peer = j.text("00000000-0000-4000-8000-000000000003:1")
        val clocks = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(path to own)
        assertFalse(j.revisionMatches(clocks, path, peer))
        j.addEquivalent(clocks, path, peer)
        assertTrue(j.revisionMatches(clocks, path, peer))
        j.advanceStructure(clocks, path, j.text("$writer:2"))
        assertFalse(j.revisionMatches(clocks, path, peer))
        assertFalse(j.revisionMatches(clocks, path, own))
    }

    @Test
    fun multipleEventsPackWithoutChangingSequence() {
        val change = AtoonSettingsJournal.diff(before, after).first()
        val events = (1L..3L).map { j.event(writer, it, "2026-12-17T00:00:00Z", false, listOf(change), j.objectOf()) }
        val batches = AtoonSyncWire.pack("00000000-0000-4000-8000-000000000004", "atko", writer, events)
        assertEquals(1, batches.size)
        assertEquals(events, batches.single().events)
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

