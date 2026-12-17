package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// KMK -->
/** Read-only reconciliation preview. Differences never select a winner or edit membership. */
internal object AtoonInitialPreview {
    data class Overview(
        val pcOnly: List<String>,
        val androidOnly: List<String>,
        val shared: List<String>,
        val structureConflicts: List<String>,
        val metadataDifferences: List<String>,
        val pcPending: Int,
        val androidPending: Int,
    )

    data class Exchange(val local: JsonObject, val remote: JsonObject, val overview: Overview, val peerWriter: String? = null)

    private fun section(snapshot: JsonObject, name: String) = snapshot.getValue(name).jsonObject

    private fun validate(snapshot: JsonObject, source: String) {
        require(snapshot["schemaVersion"] == JsonPrimitive(1) && snapshot["source"] == JsonPrimitive(source))
        listOf("original", "membership", "group", "standalone", "rating", "preference").forEach { section(snapshot, it) }
        snapshot.getValue("pending").jsonArray
    }

    fun compare(pc: JsonObject, android: JsonObject): Overview {
        validate(pc, "atpc")
        validate(android, "atko")
        val pm = section(pc, "membership")
        val am = section(android, "membership")
        val pg = section(pc, "group")
        val ag = section(android, "group")
        val po = section(pc, "original")
        val ao = section(android, "original")
        val shared = pm.keys.intersect(am.keys).sorted()
        val conflicts = shared.filter { id ->
            val p = pm.getValue(id).jsonObject
            val a = am.getValue(id).jsonObject
            if (p != a) {
                true
            } else {
                val group = p.getValue("groupId")
                group != JsonNull && group.jsonPrimitive.content.let { pg[it] == null || ag[it] == null || pg[it] != ag[it] }
            }
        }
        return Overview(
            (pm.keys - am.keys).sorted(),
            (am.keys - pm.keys).sorted(),
            shared,
            conflicts,
            shared.filter { po[it] == null || ao[it] == null || po[it] != ao[it] },
            pc.getValue("pending").jsonArray.size,
            android.getValue("pending").jsonArray.size,
        )
    }
}
// KMK <--


