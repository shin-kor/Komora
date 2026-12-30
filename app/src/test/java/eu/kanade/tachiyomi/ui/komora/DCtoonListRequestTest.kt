package eu.kanade.tachiyomi.ui.komora

import io.kotest.matchers.shouldBe
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.FileNotFoundException
import java.io.IOException

// KMK -->
class DCtoonListRequestTest {
    private fun client(status: Int, html: String = "") = OkHttpClient.Builder()
        .addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message(if (status == 200) "OK" else "Error")
                .body(html.toResponseBody())
                .build()
        }
        .build()

    @Test
    fun `request retains recommendation query and page location`() {
        val doc = DCtoonListRequest.fetch(
            1,
            client(200, """<html><body><a href="/board/view/?id=comic_new6&no=123">Example</a></body></html>"""),
        )
        doc.location() shouldBe "https://gall.dcinside.com/board/lists/?id=comic_new6&exception_mode=recommend&page=1"
        doc.selectFirst("a")?.absUrl("href") shouldBe "https://gall.dcinside.com/board/view/?id=comic_new6&no=123"
    }

    @Test
    fun `HTTP failures include status and page`() {
        for (status in listOf(403, 404, 429, 503)) {
            val error = assertThrows<IOException> { DCtoonListRequest.fetch(1, client(status)) }
            error.message.orEmpty().contains("HTTP $status") shouldBe true
            error.message.orEmpty().contains("page=1") shouldBe true
        }
    }

    @Test
    fun `post fetch returns parsed HTML with original URL`() {
        val url = "https://m.dcinside.com/board/comic_new6/123"
        val doc = DCtoonListRequest.fetchPost(
            url,
            "Komora test agent",
            client(200, """<html><body><span class="title_subject">Example</span><div class="write_div"><img src="/sample.png"></div></body></html>"""),
        )
        doc.location() shouldBe url
        doc.selectFirst("img")?.absUrl("src") shouldBe "https://m.dcinside.com/sample.png"
    }

    @Test
    fun `post HTTP denial reports status without another request`() {
        val url = "https://m.dcinside.com/board/comic_new6/123"
        var count = 0
        val denied = OkHttpClient.Builder().addInterceptor { chain ->
            count++
            chain.request().header("User-Agent") shouldBe "Komora test agent"
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(403)
                .message("Forbidden")
                .body("".toResponseBody())
                .build()
        }.build()
        val error = assertThrows<IOException> {
            DCtoonListRequest.fetchPost(url, "Komora test agent", denied)
        }
        error.message.orEmpty().contains("HTTP 403") shouldBe true
        error.message.orEmpty().contains(url) shouldBe true
        count shouldBe 1
    }

    @Test
    fun `URL-only exceptions preserve their type`() {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain -> throw FileNotFoundException(chain.request().url.toString()) }
            .build()
        val error = assertThrows<IOException> { DCtoonListRequest.fetch(1, client) }
        error.message.orEmpty().contains("FileNotFoundException") shouldBe true
        (error.cause is FileNotFoundException) shouldBe true
    }
}
// KMK <--
