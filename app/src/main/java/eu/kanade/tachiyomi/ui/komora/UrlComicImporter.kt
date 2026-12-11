package eu.kanade.tachiyomi.ui.komora

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import tachiyomi.domain.storage.service.StorageManager
import java.net.URI
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

private interface ComicExtractor {
    fun supports(host: String): Boolean
    fun extract(document: Document): List<String>
}

private object DcComicExtractor : ComicExtractor {
    override fun supports(host: String) = host == "dcinside.com" || host.endsWith(".dcinside.com")

    override fun extract(document: Document): List<String> =
        document.select(".write_div img, .writing_view_box img, .thum-txtin img, .gallview_contents .write_div img")
            .mapNotNull { image ->
                if (image.hasClass("written_dccon")) return@mapNotNull null
                listOf("data-original", "data-src", "src").firstNotNullOfOrNull { attr ->
                    image.absUrl(attr).takeIf { it.startsWith("https://") || it.startsWith("http://") }
                }
            }.distinct()
}

internal class UrlComicImporter(private val storage: StorageManager) {
    suspend fun import(rawUrl: String): String = withContext(Dispatchers.IO) {
        val uri = URI(rawUrl.trim())
        require(uri.scheme == "https" || uri.scheme == "http") { "HTTP(S) URL을 입력하세요." }
        val host = requireNotNull(uri.host) { "올바른 URL을 입력하세요." }.lowercase()
        val extractor = listOf(DcComicExtractor).firstOrNull { it.supports(host) }
            ?: error("현재 DC인사이드 게시글만 지원합니다.")
        val document = Jsoup.connect(uri.toString()).userAgent(USER_AGENT).timeout(30000).maxBodySize(4 * 1024 * 1024).get()
        require(extractor.supports(URI(document.location()).host.orEmpty().lowercase())) { "지원하지 않는 이동 주소입니다." }
        val images = extractor.extract(document)
        require(images.isNotEmpty()) { "게시글에서 이미지를 찾지 못했습니다." }
        require(images.size <= 200) { "한 게시글당 최대 200개 이미지를 지원합니다." }
        val title = document.selectFirst(".title_subject, .tit_subject")?.text()
            ?.takeIf { it.isNotBlank() } ?: document.title()
        val key = MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray())
            .take(6).joinToString("") { "%02x".format(it.toInt() and 255) }
        val safeTitle = title.map { if (it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_') it else '_' }
            .joinToString("").trim().take(80).ifBlank { "Comic" }
        val name = "$safeTitle [$key]"
        val root = storage.getLocalSourceDirectory() ?: error("Komora 저장소를 먼저 설정하세요.")
        require(root.findFile(name) == null) { "이미 가져온 작품입니다." }
        val manga = root.createDirectory(name) ?: error("작품 폴더 생성 실패")
        try {
            val chapter = manga.createDirectory("Chapter 1") ?: error("회차 폴더 생성 실패")
            var total = 0L
            for ((index, url) in images.withIndex()) {
                coroutineContext.ensureActive()
                val response = Jsoup.connect(url).userAgent(USER_AGENT).referrer(document.location())
                    .ignoreContentType(true).timeout(30000).maxBodySize(20 * 1024 * 1024 + 1).execute()
                val bytes = response.bodyAsBytes()
                require(bytes.isNotEmpty() && bytes.size <= 20 * 1024 * 1024) { "이미지 용량 제한 초과" }
                val extension = detectImageExtension(bytes)
                    ?: error("이미지 ${index + 1} 형식 판별 실패: ${response.contentType()} (${bytes.size} bytes)")
                total += bytes.size
                require(total <= 200L * 1024 * 1024) { "작품 용량 제한 초과" }
                val file = chapter.createFile("%04d.%s".format(index + 1, extension)) ?: error("이미지 저장 실패")
                file.openOutputStream().use { it.write(bytes) }
            }
            val metadata = manga.createFile(".komora-source.txt") ?: error("원본 주소 저장 실패")
            metadata.openOutputStream().use { it.write(uri.toString().toByteArray()) }
        } catch (e: Exception) {
            manga.delete()
            throw e
        }
        name
    }

    private fun detectImageExtension(bytes: ByteArray): String? {
        fun matches(offset: Int, vararg signature: Int): Boolean =
            bytes.size >= offset + signature.size &&
                signature.indices.all { (bytes[offset + it].toInt() and 0xff) == signature[it] }

        return when {
            matches(0, 0xff, 0xd8, 0xff) -> "jpg"
            matches(0, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) -> "png"
            matches(0, 0x47, 0x49, 0x46, 0x38, 0x37, 0x61) ||
                matches(0, 0x47, 0x49, 0x46, 0x38, 0x39, 0x61) -> "gif"
            matches(0, 0x52, 0x49, 0x46, 0x46) &&
                matches(8, 0x57, 0x45, 0x42, 0x50) -> "webp"
            else -> null
        }
    }

    private companion object {
        const val USER_AGENT = "Mozilla/5.0 (Android) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"
    }
}
