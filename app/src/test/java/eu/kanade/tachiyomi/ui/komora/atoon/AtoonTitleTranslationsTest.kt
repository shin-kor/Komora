package eu.kanade.tachiyomi.ui.komora.atoon

// KMK -->
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class AtoonTitleTranslationsTest {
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
