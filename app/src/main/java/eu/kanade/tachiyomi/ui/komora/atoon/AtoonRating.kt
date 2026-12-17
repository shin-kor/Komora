package eu.kanade.tachiyomi.ui.komora.atoon

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

// KMK -->
internal object AtoonRating {
    fun valid(value: Double?): Boolean = value == null || (value in 0.5..5.0 && value % 0.5 == 0.0)

    // Preserve the previous integer JSON representation for whole scores.
    fun number(value: Double): Number = if (value % 1.0 == 0.0) value.toInt() else value

    fun json(value: Double): JsonPrimitive = JsonPrimitive(number(value))

    fun parse(value: JsonElement?): Double? {
        require(value != null)
        if (value == JsonNull) return null
        require(value is JsonPrimitive && !value.isString)
        val score = requireNotNull(value.content.toDoubleOrNull())
        require(valid(score))
        return score
    }

    fun label(value: Double): String = number(value).toString()

    fun stars(value: Double?): String {
        val score = value ?: 0.0
        val full = score.toInt()
        val half = if (score % 1.0 == 0.0) 0 else 1
        return "★".repeat(full) + (if (half == 1) "½" else "") + "☆".repeat(5 - full - half)
    }
}
// KMK <--
