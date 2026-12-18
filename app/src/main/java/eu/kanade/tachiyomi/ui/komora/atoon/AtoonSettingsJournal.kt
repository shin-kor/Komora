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

    private fun activeRatings(snapshot: JsonObject): JsonObject {
        val members = j.section(snapshot, "membership").keys
        val groups = j.section(snapshot, "group").keys
        return JsonObject(j.section(snapshot, "rating").filterKeys { key ->
            if (key.startsWith("group:")) key.substringAfter(':') in groups else key.substringAfter(':') in members
        })
    }

    fun compatible(local: JsonObject, remote: JsonObject): Boolean = compatibilityIssue(local, remote) == null

    fun compatibilityIssue(local: JsonObject, remote: JsonObject): String? {
        j.ready(local)
        j.ready(remote)
        val problems = mutableListOf<String>()
        fun compare(entity: String, label: String, a: JsonObject, b: JsonObject) {
            val differences = (a.keys + b.keys).sorted().filter { key -> !same(entity, a[key], b[key]) }
            if (differences.isNotEmpty()) {
                problems += "$label ${differences.size}건: " + differences.take(8).joinToString(", ") +
                    if (differences.size > 8) " …" else ""
            }
        }
        compare("membership", "서재 등록", j.section(local, "membership"), j.section(remote, "membership"))
        compare("group", "병합 구성", j.section(local, "group"), j.section(remote, "group"))
        compare("rating", "현재 서재 별점", activeRatings(local), activeRatings(remote))
        compare("preference", "선호 태그/작가", j.section(local, "preference"), j.section(remote, "preference"))
        return problems.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    fun initialBaseline(local: JsonObject, remote: JsonObject): JsonObject {
        val other = j.section(remote, "translation")
        val common = j.section(local, "translation").filter { (key, value) -> value == other[key] }
        return JsonObject(local + mapOf("translation" to JsonObject(common), "rating" to activeRatings(local)))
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

