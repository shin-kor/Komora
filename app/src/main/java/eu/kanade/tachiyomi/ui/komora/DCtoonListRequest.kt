package eu.kanade.tachiyomi.ui.komora

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException
import java.util.concurrent.TimeUnit

// KMK -->
internal object DCtoonListRequest {
    private val listUrl = "https://gall.dcinside.com/board/lists/?id=comic_new6&exception_mode=recommend".toHttpUrl()
    private const val DESKTOP_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36"
    private const val MAX_BYTES = 4L * 1024 * 1024
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()
    private val postClient = client.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    internal fun fetch(page: Int, httpClient: OkHttpClient = client): Document {
        require(page > 0)
        val url = listUrl.newBuilder().addQueryParameter("page", page.toString()).build()
        return fetchDocument(url, "page=$page", DESKTOP_USER_AGENT, httpClient)
    }

    internal fun fetchPost(
        rawUrl: String,
        userAgent: String,
        httpClient: OkHttpClient = postClient,
    ): Document {
        val url = rawUrl.toHttpUrl()
        require(DCtoonComicExtractor.supports(url.host))
        return fetchDocument(url, "post", userAgent, httpClient)
    }

    private fun fetchDocument(
        url: HttpUrl,
        label: String,
        userAgent: String,
        httpClient: OkHttpClient,
    ): Document {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        try {
            return httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code} ${response.message}")
                }
                val body = checkNotNull(response.body)
                val source = body.source()
                if (body.contentLength() > MAX_BYTES || source.request(MAX_BYTES + 1)) {
                    throw IOException("Response exceeds 4 MiB")
                }
                val bytes = source.readByteArray()
                val charset = body.contentType()?.charset()?.name()
                Jsoup.parse(bytes.inputStream(), charset, response.request.url.toString())
            }
        } catch (e: IOException) {
            // Some Android network exceptions contain only the URL as their message.
            // Keep the error type, request label and original cause in error history.
            val detail = e.message?.takeIf { it.isNotBlank() && it != url.toString() }
            val reason = listOfNotNull(e.javaClass.simpleName, detail).joinToString(": ")
            throw IOException("DCtoon GET ($label): $reason\n$url", e)
        }
    }
}
// KMK <--
