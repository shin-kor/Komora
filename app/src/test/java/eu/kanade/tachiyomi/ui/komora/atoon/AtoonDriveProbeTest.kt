package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AtoonDriveProbeTest {
    @Test
    fun validatesOnlyMatchingProbe() {
        val nonce = "00000000-0000-4000-8000-000000000001"
        val name = AtoonDriveProbe.name("atpc", nonce)
        val payload = AtoonDriveProbe.payload("atpc", nonce)
        assertTrue(AtoonDriveProbe.validProbe(name, payload, "atpc"))
        assertFalse(AtoonDriveProbe.validProbe(name, payload, "atko"))
        assertFalse(AtoonDriveProbe.validProbe("other.json", payload, "atpc"))
        assertFalse(AtoonDriveProbe.validProbe(name, JsonObject(payload + ("title" to JsonPrimitive("unexpected"))), "atpc"))
    }
}
