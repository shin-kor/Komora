package eu.kanade.tachiyomi.ui.komora.atoon

// KMK -->
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AtoonTitleTranslationsTest {
    @Test
    fun acceptsDottedKeysAndModelsWithoutAllowingUnsafeHeaderOrPathCharacters() {
        assertTrue(isAtoonTranslationApiKey("AIzaTest-123456789_abc"))
        assertTrue(isAtoonTranslationApiKey("AQ.example.signature"))
        assertFalse(isAtoonTranslationApiKey("AQ.example\r\nforged"))
        assertFalse(isAtoonTranslationApiKey("AQ.example signature"))
        assertFalse(isAtoonTranslationApiKey("short"))
        assertTrue(isAtoonTranslationModel("gemini-3.5-flash-lite"))
        assertTrue(isAtoonTranslationModel("gemini-2.5-flash"))
        assertFalse(isAtoonTranslationModel("gemini-../other"))
        assertFalse(isAtoonTranslationModel("gemini-3.5-flash?key=test"))
        assertFalse(isAtoonTranslationModel("gemini-"))
    }

    @Test
    fun displayDoesNotOverrideManualOrChangedTitles() {
        val values = mapOf("123" to AtoonTranslatedTitle("Original", "번역"))
        assertEquals("번역", values.displayTitle("123", "Original"))
        assertEquals("Manual", values.displayTitle("123", "Manual"))
        assertEquals("Original", values.displayTitle("456", "Original"))
    }

    @Test
    fun extractsOnlyFinalTextAndRejectsBlockedOrIncompleteResults() {
        val result = """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"thought":true,"text":"analysis"},{"text":"한국어 제목"}]}}]}"""
        assertEquals("한국어 제목", parseAtoonTranslationResult(result))
        for (payload in listOf("""{"candidates":[]}""", result.replace("STOP", "MAX_TOKENS"), result.replace("한국어 제목", ""))) {
            assertThrows(AtoonTitleTranslations.TranslationFailure::class.java) { parseAtoonTranslationResult(payload) }
        }
    }
}
// KMK <--
