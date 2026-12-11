package eu.kanade.tachiyomi.ui.komora

import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ComicExtractorTest {
    private val url = "https://m.dcinside.com/board/comic_new6/7195099"

    @Test
    fun `registry matches only DC domains`() {
        ComicExtractors.resolve("m.dcinside.com") shouldBe DcComicExtractor
        ComicExtractors.resolve("gall.dcinside.com") shouldBe DcComicExtractor
        ComicExtractors.resolve("DCINSIDE.COM") shouldBe DcComicExtractor
        ComicExtractors.resolve("dcinside.com.example.org") shouldBe null
        ComicExtractors.resolve("example.org") shouldBe null
    }

    @Test
    fun `extract preserves order and excludes duplicate and decorative images`() {
        val document = Jsoup.parse(
            """
            <span class="title_subject">Example comic</span>
            <div class="write_div">
              <img data-original="/first.jpg" src="/preview.jpg">
              <img src="/second.png">
              <img src="/first.jpg">
              <img class="written_dccon" src="/emoji.png">
              <img src="data:image/png;base64,AA">
            </div>
            <img src="/outside.jpg">
            """.trimIndent(),
            url,
        )
        val comic = ComicExtractors.extract(DcComicExtractor, url, document)
        comic.source shouldBe "dcinside"
        comic.sourceUrl shouldBe url
        comic.resolvedUrl shouldBe url
        comic.title shouldBe "Example comic"
        comic.images shouldBe listOf("https://m.dcinside.com/first.jpg", "https://m.dcinside.com/second.png")
        comic.cover shouldBe comic.images.first()
    }

    @Test
    fun `redirect outside supported site is rejected`() {
        val document = Jsoup.parse("<html></html>", "https://example.org/")
        assertThrows<IllegalArgumentException> {
            ComicExtractors.extract(DcComicExtractor, url, document)
        }
    }
}
