package eu.kanade.tachiyomi.ui.komora

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import tachiyomi.domain.storage.service.StorageManager
import java.net.URI
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

internal class UrlComicImporter(private val storage: StorageManager) {
    suspend fun analyze(rawUrl: String, expected: ComicExtractor? = null, discoverSeries: Boolean = true): ExtractedComic = withContext(Dispatchers.IO) {
        val uri = URI(rawUrl.trim())
        require((uri.scheme == "https" || uri.scheme == "http") && uri.userInfo == null) { "HTTP(S) URL을 입력하세요." }
        val extractor = ComicExtractors.requireExtractor(uri.toString(), expected)
        // KMK -->
        val document = if (extractor == DCtoonComicExtractor) {
            DCtoonListRequest.fetchPost(uri.toString(), USER_AGENT)
        } else {
            Jsoup.connect(uri.toString()).userAgent(USER_AGENT).timeout(30000).maxBodySize(4 * 1024 * 1024).get()
        }
        // KMK <--
        val canonical = extractor.canonicalUrl(uri.toString())
        var comic = if (!discoverSeries && extractor == DCtoonComicExtractor) {
            require(extractor.supports(URI(document.location()).host.orEmpty().lowercase())) { "지원하지 않는 이동 주소입니다." }
            DCtoonComicExtractor.extractPage(canonical, document, false)
        } else ComicExtractors.extract(extractor, canonical, document)
        if (discoverSeries && extractor == DCtoonComicExtractor && (comic.isIndex || comic.images.isEmpty() ||
                Regex("링크\\s*(정리|모음)|회차\\s*정리|목차").containsMatchIn(comic.title))) {
            val match = Regex("""https://m\.dcinside\.com/board/([A-Za-z0-9_-]+)/(\d+)""").matchEntire(canonical)
            if (match != null) {
                val desktop = "https://gall.dcinside.com/board/view/?id=" + match.groupValues[1] + "&no=" + match.groupValues[2]
                val alternate = try {
                    // KMK -->
                    val doc = DCtoonListRequest.fetchPost(
                        desktop,
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36",
                    )
                    // KMK <--
                    ComicExtractors.extract(extractor, canonical, doc)
                } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                if (alternate != null && (alternate.seriesGroups.size > comic.seriesGroups.size || alternate.chapters.size > comic.chapters.size)) {
                    comic = alternate.copy(images = comic.images.ifEmpty { alternate.images }, cover = comic.cover ?: alternate.cover,
                        resolvedUrl = if (comic.images.isNotEmpty()) comic.resolvedUrl else alternate.resolvedUrl)
                }
            }
        }
        if (discoverSeries) require(comic.images.isNotEmpty() || comic.chapters.isNotEmpty()) { "게시글에서 이미지 또는 회차 목록을 찾지 못했습니다." }
        comic
    }

    suspend fun inspect(url: String): ExtractedComic = analyze(url, discoverSeries = false)

    suspend fun preview(comic: ExtractedComic, imageUrl: String? = comic.cover): ByteArray? = withContext(Dispatchers.IO) {
        val url = imageUrl ?: return@withContext null
        val response = Jsoup.connect(url).userAgent(USER_AGENT).referrer(comic.resolvedUrl)
            .ignoreContentType(true).timeout(15000).maxBodySize(4 * 1024 * 1024 + 1).execute()
        response.bodyAsBytes().takeIf { it.size <= 4 * 1024 * 1024 && detectImageExtension(it) != null }
    }

    suspend fun save(
        comic: ExtractedComic,
        title: String,
        selectedImages: List<String>,
        chapterName: String = "Chapter 1",
        existingWork: String? = null,
        parallelism: Int = 3,
        onProgress: (Int, Int) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        require(title.isNotBlank())
        val selected = selectedImages.toSet()
        val images = comic.images.filter { it in selected }
        require(images.isNotEmpty() && images.size <= 200)
        val key = MessageDigest.getInstance("SHA-256").digest(comic.sourceUrl.toByteArray())
            .take(6).joinToString("") { "%02x".format(it.toInt() and 255) }
        val safeTitle = title.map { if (it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_') it else '_' }
            .joinToString("").trim().take(80).ifBlank { "Comic" }
        val name = existingWork ?: "$safeTitle [$key]"
        val root = storage.getLocalSourceDirectory() ?: error("Komora 저장소를 먼저 설정하세요.")
        val existing = root.findFile(name)
        require(existingWork != null || existing == null) { "이미 가져온 작품입니다." }
        require(existingWork == null || existing?.isDirectory == true) { "기존 작품을 찾을 수 없습니다." }
        val manga = existing ?: root.createDirectory(name) ?: error("작품 폴더 생성 실패")
        val safeChapter = chapterName.replace(Regex("""[^\p{L}\p{N} ~_-]"""), "_").trim().take(100).ifBlank { "Chapter 1" }
        val marker = ".komora-source-$key.txt"
        val legacyUrl = manga.findFile(".komora-source.txt")?.openInputStream()?.bufferedReader()?.use { it.readText().trim() }
        val priorUrls = if (existing == null) emptyList() else KomoraLibrary.origins(name)
        require(
            legacyUrl != comic.sourceUrl &&
                priorUrls.none { runCatching { ComicExtractors.storedOriginIdentity(it) }.getOrNull() == comic.sourceUrl } &&
                manga.findFile(marker) == null,
        ) { "이미 저장된 회차입니다." }
        val folderName = if (manga.findFile(safeChapter) == null) safeChapter else "$safeChapter [$key]"
        require(manga.findFile(folderName) == null) { "이미 저장된 회차입니다." }
        val chapter = manga.createDirectory(folderName) ?: error("회차 폴더 생성 실패")
        try {
            var total = 0L
            onProgress(0, images.size)
            for (batch in images.withIndex().toList().chunked(parallelism.coerceIn(1, 5))) {
                val pages = coroutineScope {
                    batch.map { (index, url) ->
                        async {
                            val bytes = fetchImage(url, comic.resolvedUrl)
                            val extension = detectImageExtension(bytes)
                                ?: error("이미지 ${index + 1} 형식 판별 실패")
                            Triple(index, extension, bytes)
                        }
                    }.awaitAll()
                }
                for ((index, extension, bytes) in pages) {
                    coroutineContext.ensureActive()
                    total += bytes.size
                    require(total <= 200L * 1024 * 1024) { "작품 용량 제한 초과" }
                    val file = chapter.createFile("%04d.%s".format(index + 1, extension)) ?: error("이미지 저장 실패")
                    file.openOutputStream().use { it.write(bytes) }
                    onProgress(index + 1, images.size)
                }
            }
            coroutineContext.ensureActive()
            val metadata = manga.createFile(marker) ?: error("원본 주소 저장 실패")
            metadata.openOutputStream().use { it.write(comic.sourceUrl.toByteArray()) }
            val chapterInfo = chapter.createFile("ComicInfo.xml") ?: error("회차 정보 저장 실패")
            chapterInfo.openOutputStream().use {
                it.write(KomoraMetadata.chapterXml(title, chapterName, comic.sourceUrl).toByteArray())
            }
            if (existing == null) {
                val workInfo = manga.createFile("ComicInfo.xml") ?: error("작품 정보 저장 실패")
                workInfo.openOutputStream().use {
                    it.write(KomoraMetadata.workXml(title, comic.author, comic.description, comic.sourceUrl).toByteArray())
                }
            }
        } catch (e: Exception) {
            manga.findFile(marker)?.delete()
            if (!(if (existing == null) manga.delete() else chapter.delete())) {
                e.addSuppressed(IllegalStateException("Incomplete import folder cleanup failed"))
            }
            throw e
        }
        name
    }

    suspend fun saveIndexCover(work: String, imageUrl: String, referrer: String) = withContext(Dispatchers.IO) {
        require(ComicExtractors.requireExtractor(referrer) == DCtoonComicExtractor)
        require(DCtoonComicExtractor.acceptsImage(imageUrl))
        val folder = storage.getLocalSourceDirectory()?.findFile(work)?.takeIf { it.isDirectory } ?: return@withContext
        if (folder.listFiles().orEmpty().any { it.name.orEmpty().substringBeforeLast('.').equals("cover", true) }) return@withContext
        val bytes = fetchImage(imageUrl, referrer)
        val extension = detectImageExtension(bytes) ?: return@withContext
        val file = folder.createFile("cover." + extension) ?: return@withContext
        try { file.openOutputStream().use { it.write(bytes) } } catch (e: Exception) { file.delete(); throw e }
    }

    suspend fun findImportedWork(comic: ExtractedComic, title: String): String? {
        val key = MessageDigest.getInstance("SHA-256").digest(comic.sourceUrl.toByteArray())
            .take(6).joinToString("") { "%02x".format(it.toInt() and 255) }
        val safeTitle = title.map { if (it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_') it else '_' }
            .joinToString("").trim().take(80).ifBlank { "Comic" }
        val name = "$safeTitle [$key]"
        val root = storage.getLocalSourceDirectory() ?: error("Komora 저장소를 먼저 설정하세요.")
        if (root.findFile(name)?.isDirectory != true) return null
        return name.takeIf {
            KomoraLibrary.origins(it).any { origin ->
                runCatching { ComicExtractors.storedOriginIdentity(origin) == comic.sourceUrl }.getOrDefault(false)
            }
        }
    }

    suspend fun works(): List<String> = withContext(Dispatchers.IO) {
        storage.getLocalSourceDirectory()?.listFiles()?.filter { it.isDirectory }
            ?.mapNotNull { it.name }?.filterNot { it.startsWith(".") }?.sorted().orEmpty()
    }

    private suspend fun fetchImage(url: String, referrer: String): ByteArray {
        repeat(3) { attempt ->
            coroutineContext.ensureActive()
            try {
                val request = Request.Builder().url(url).header("User-Agent", USER_AGENT)
                    .header("Referer", referrer).build()
                return IMAGE_CLIENT.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "HTTP ${response.code}" }
                    val body = checkNotNull(response.body)
                    body.byteStream().use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            require(output.size() + count <= 20 * 1024 * 1024) { "이미지 용량 제한 초과" }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray().also { require(it.isNotEmpty()) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == 2 || e is IllegalArgumentException) throw e
                delay(1000L * (attempt + 1))
            }
        }
        error("이미지 다운로드 실패")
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
        val IMAGE_CLIENT = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS).build()
        const val USER_AGENT = "Mozilla/5.0 (Android) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"
    }
}
