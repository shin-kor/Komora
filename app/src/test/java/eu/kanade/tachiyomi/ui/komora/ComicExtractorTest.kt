package eu.kanade.tachiyomi.ui.komora

import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ComicExtractorTest {
    private val url = "https://m.dcinside.com/board/comic_new6/7195099"

    @Test
    fun `registry matches explicit supported domains`() {
        ComicExtractors.resolve("m.dcinside.com") shouldBe DcComicExtractor
        ComicExtractors.resolve("gall.dcinside.com") shouldBe DcComicExtractor
        ComicExtractors.resolve("DCINSIDE.COM") shouldBe DcComicExtractor
        ComicExtractors.resolve("dcinside.com.example.org") shouldBe null
        ComicExtractors.resolve("example.org") shouldBe null
        ComicExtractors.resolve("xkcd.com") shouldBe XkcdComicExtractor
        ComicExtractors.resolve("xkcd.com.example.org") shouldBe null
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
    @Test
    fun `series links are scoped and chapter ranges preserved`() {
        val doc = Jsoup.parse(
            """<div class="dc_series"><a href="/board/comic/1">Example 1~10</a>
                <a href="/board/comic/2">Example 11~20</a></div>
                <a href="/board/comic/3">Unrelated</a>""",
            "https://m.dcinside.com/board/comic/1",
        )
        DcComicExtractor.seriesChapters(doc).map { it.name } shouldBe listOf("1~10", "11~20")
        seriesTitle("Example 11~20") shouldBe "Example"
    }
    @Test
    fun `metadata preserves title and numeric chapter range`() {
        val doc = Jsoup.parse(KomoraMetadata.chapterXml("A & B", "11~20", url), "", org.jsoup.parser.Parser.xmlParser())
        doc.selectFirst("Series")?.text() shouldBe "A & B"
        doc.selectFirst("Title")?.text() shouldBe "11~20"
        doc.selectFirst("Number")?.text() shouldBe "11"
        doc.selectFirst("Web")?.text() shouldBe url
    }
    @Test
    fun `canonical DC links deduplicate desktop and mobile`() {
        ComicExtractors.canonicalUrl("https://gall.dcinside.com/mgallery/board/view/?id=comic_new6&no=7195099") shouldBe url
        ComicExtractors.canonicalUrl("$url?foo=1#top") shouldBe url
    }

    @Test
    fun `unsafe folder names are rejected`() {
        assertThrows<IllegalArgumentException> { KomoraStorage.safeName("../escape") }
        assertThrows<IllegalArgumentException> { KomoraStorage.safeName(".hidden") }
        KomoraStorage.safeName("판타즈마 릴리") shouldBe "판타즈마 릴리"
    }
    @Test
    fun `xkcd extracts only comic image and canonical post identity`() {
        val page = "https://www.xkcd.com/123/?ref=test"
        val doc = Jsoup.parse(
            """<div id="ctitle">Example</div><img src="/logo.png">
                <div id="comic"><img src="//imgs.xkcd.com/comics/example.png" title="Note"></div>""",
            page,
        )
        val comic = ComicExtractors.extract(XkcdComicExtractor, page, doc)
        comic.sourceUrl shouldBe "https://xkcd.com/123/"
        comic.title shouldBe "Example"
        comic.images shouldBe listOf("https://imgs.xkcd.com/comics/example.png")
        comic.description shouldBe "Note"
    }

    @Test
    fun `xkcd rejects unexpected image host`() {
        val page = "https://xkcd.com/123/"
        val doc = Jsoup.parse("""<div id="ctitle">Example</div><div id="comic"><img src="https://example.org/a.png"></div>""", page)
        assertThrows<IllegalArgumentException> { ComicExtractors.extract(XkcdComicExtractor, page, doc) }
    }
}
