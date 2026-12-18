package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.time.Instant

// KMK -->
/** Rating/preference subset of v1. Preserve the other baseline sections for subsequent stages. */
internal object AtoonSettingsJournal {
    private val j = AtoonSyncJournal
    val entities = listOf("rating", "preference", "translation")

    private fun same(entity: String, a: JsonElement?, b: JsonElement?): Boolean {
        if (a == null || b == null) return a == b
        return if (entity == "preference") a.jsonObject["color"] == b.jsonObject["color"] else a == b
    }

    fun compatible(local: JsonObject, remote: JsonObject): Boolean {
        j.ready(local)
        j.ready(remote)
        if (listOf("membership", "group").any { local[it] != remote[it] }) return false
        return entities.filterNot { it == "translation" }.all { entity ->
            val a = j.section(local, entity)
            val b = j.section(remote, entity)
            a.keys == b.keys && a.all { (key, value) -> same(entity, value, b[key]) }
        }
    }

    fun initialBaseline(local: JsonObject, remote: JsonObject): JsonObject {
        val other = j.section(remote, "translation")
        val common = j.section(local, "translation").filter { (key, value) -> value == other[key] }
        return JsonObject(local + ("translation" to JsonObject(common)))
    }

    fun scope(baseline: JsonObject, current: JsonObject): JsonObject {
        val members = j.section(baseline, "membership").keys
        val groups = j.section(baseline, "group").keys
        fun allowed(key: String) = if (key.startsWith("group:")) key.substringAfter(':') in groups else key.substringAfter(':') in members
        val ratings = j.section(baseline, "rating").filterKeys { !allowed(it) } + j.section(current, "rating").filterKeys(::allowed)
        return JsonObject(current + ("rating" to JsonObject(ratings)))
    }

    fun replaceSettings(baseline: JsonObject, current: JsonObject) =
        JsonObject(baseline + entities.associateWith { j.section(current, it) })

    fun diff(before: JsonObject, after: JsonObject): List<JsonObject> = buildList {
        for (entity in entities) {
            val a = j.section(before, entity)
            val b = j.section(after, entity)
            for (key in (a.keys + b.keys).sorted()) {
                val old = a[key]
                val fresh = b[key]
                if (same(entity, old, fresh)) continue
                val fields = mutableMapOf<String, JsonElement>("entity" to j.text(entity), "key" to j.text(key))
                if (entity != "rating" && fresh == null) {
                    fields["op"] = j.text("delete")
                } else {
                    fields["op"] = j.text("put")
                    fields["value"] = fresh ?: j.objectOf("value" to JsonNull)
                }
                add(JsonObject(fields))
            }
        }
    }

    fun clock(event: JsonObject) = j.objectOf("at" to event.getValue("at"), "eventId" to event.getValue("eventId"))

    fun newer(incoming: JsonObject, prior: JsonElement?): Boolean {
        if (prior == null) return true
        val old = prior.jsonObject
        val time = Instant.parse(j.str(incoming, "at")).compareTo(Instant.parse(j.str(old, "at")))
        if (time != 0) return time > 0
        val a = j.str(incoming, "eventId")
        val b = j.str(old, "eventId")
        val writer = a.substringBefore(':').compareTo(b.substringBefore(':'))
        return if (writer != 0) writer > 0 else a.substringAfter(':').toLong() > b.substringAfter(':').toLong()
    }

    fun causalTime(at: String, prior: JsonElement?): String {
        val time = Instant.parse(at)
        val previous = prior?.jsonObject?.let { Instant.parse(j.str(it, "at")) }
        return if (previous != null && time <= previous) previous.plusMillis(1).toString() else time.toString()
    }

    fun label(key: String, display: String): String {
        val kind = key.substringBefore(':')
        val label = if (kind == "tag") when {
            display.startsWith("female:", true) -> display.substringAfter(':') + " ♀"
            display.startsWith("male:", true) -> display.substringAfter(':') + " ♂"
            else -> display
        } else display
        require(AtoonSyncSnapshot.preferenceKey(kind, label) == key) { "선호 항목 키 불일치" }
        return label
    }
}
// KMK <--
