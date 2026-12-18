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

    fun validateEnrollmentRepair(pc: JsonObject, android: JsonObject): Overview {
        val overview = compare(pc, android)
        require(overview.structureConflicts.isEmpty() && overview.pcPending == 0 && overview.androidPending == 0) {
            "구조 충돌 또는 정보 보완 항목을 먼저 해결하세요."
        }
        fun standalone(snapshot: JsonObject, id: String): Boolean {
            val member = section(snapshot, "membership")[id]?.jsonObject ?: return false
            return member["state"] == JsonPrimitive("standalone") && member["groupId"] == JsonNull &&
                id in section(snapshot, "original") && id in section(snapshot, "standalone")
        }
        require(overview.pcOnly.all { standalone(pc, it) } && overview.androidOnly.all { standalone(android, it) }) {
            "단편 이외의 서재 구조 불일치는 자동 등록하지 않습니다. 병합 구성 확인이 필요합니다."
        }
        return overview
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


