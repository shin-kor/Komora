package eu.kanade.tachiyomi.ui.komora.atoon

import android.content.Context
import java.net.URI

internal object AtoonSettings {
    const val DEFAULT_BASE_URL = "https://atoon.com"

    private fun preferences(context: Context) = context.getSharedPreferences("atoon-settings", Context.MODE_PRIVATE)

    fun baseUrl(context: Context): String =
        preferences(context).getString("base_url", DEFAULT_BASE_URL)?.takeUnless { it == "https://example.com" } ?: DEFAULT_BASE_URL

    fun saveBaseUrl(context: Context, input: String): String {
        val value = input.trim().trimEnd('/')
        val uri = runCatching { URI(value) }.getOrNull()
        require(
            uri != null && uri.scheme.equals("https", ignoreCase = true) &&
                !uri.host.isNullOrBlank() && uri.userInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null,
        ) { "HTTPS 주소를 입력하세요. 쿼리, 프래그먼트 및 인증 정보는 사용할 수 없습니다." }
        preferences(context).edit().putString("base_url", value).apply()
        return value
    }

    fun reset(context: Context): String = saveBaseUrl(context, DEFAULT_BASE_URL)
}
