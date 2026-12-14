package eu.kanade.tachiyomi.ui.komora

import eu.kanade.domain.chapter.interactor.SyncChaptersWithSource
import eu.kanade.domain.manga.model.toSManga
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal object KomoraLibrary {
    suspend fun register(work: String, title: String): Long {
        val repository = Injekt.get<MangaRepository>()
        val existing = repository.getMangaByUrlAndSourceId(work, LocalSource.ID)
        val manga = existing ?: repository.insertNetworkManga(
            listOf(Manga.create().copy(source = LocalSource.ID, url = work, ogTitle = title)),
        ).single()
        val source = Injekt.get<SourceManager>().get(LocalSource.ID) ?: error("로컬 소스 없음")
        val result = source.getMangaUpdate(manga.toSManga(), emptyList(), true, true)
        Injekt.get<SyncChaptersWithSource>().await(result.chapters, manga, source, manualFetch = true)
        check(repository.update(MangaUpdate(
            id = manga.id,
            favorite = true,
            dateAdded = if (manga.favorite) manga.dateAdded else System.currentTimeMillis(),
            title = result.manga.title,
            initialized = true,
        ))) { "라이브러리 등록 실패" }
        KomoraCatalogueCache.invalidate(work)
        return manga.id
    }

    data class Match(val folder: String, val title: String, val overlap: Int)

    suspend fun matches(works: List<String>, title: String, urls: Set<String>): List<Match> = withContext(Dispatchers.IO) {
        val repository = Injekt.get<MangaRepository>()
        val normalized = title.trim().replace(Regex("""\s+"""), " ").lowercase()
        works.mapNotNull { work ->
            val manga = repository.getMangaByUrlAndSourceId(work, LocalSource.ID) ?: return@mapNotNull null
            val name = manga.title
            val overlap = catalogueOrigins(work).mapNotNull {
                runCatching { ComicExtractors.storedOriginIdentity(it) }.getOrNull()
            }.distinct().count { it in urls }
            val sameTitle = normalized.isNotBlank() && name.trim().replace(Regex("""\s+"""), " ").lowercase() == normalized
            if (overlap > 0 || sameTitle) Match(work, name, overlap) else null
        }.sortedWith(compareByDescending<Match> { it.overlap }.thenBy { it.title })
    }

    suspend fun mainOrigin(work: String): String? = withContext(Dispatchers.IO) {
        val folder = Injekt.get<StorageManager>().getLocalSourceDirectory()?.findFile(work)
            ?.takeIf { it.isDirectory } ?: return@withContext null
        val explicit = folder.findFile(".komora-main-url.txt")?.let {
            runCatching { it.openInputStream().bufferedReader().use { reader -> reader.readText().trim() } }.getOrNull()
        }
        explicit?.takeIf { runCatching { ComicExtractors.storedOriginIdentity(it) }.isSuccess }
            ?: catalogueOrigins(work).firstOrNull()
    }

    suspend fun rememberMainOrigin(work: String, url: String) = withContext(Dispatchers.IO) {
        val canonical = ComicExtractors.canonicalUrl(url)
        val folder = Injekt.get<StorageManager>().getLocalSourceDirectory()?.findFile(work)
            ?.takeIf { it.isDirectory } ?: return@withContext
        // Preserve the first import address rather than overwrite it with later chapter additions.
        if (folder.findFile(".komora-main-url.txt") == null) {
            val file = folder.createFile(".komora-main-url.txt") ?: return@withContext
            try { file.openOutputStream().use { it.write(canonical.toByteArray()) } }
            catch (e: Exception) { file.delete(); throw e }
        }
    }

    suspend fun catalogueOrigins(work: String): List<String> = withContext(Dispatchers.IO) {
        val folder = Injekt.get<StorageManager>().getLocalSourceDirectory()?.findFile(work)
            ?.takeIf { it.isDirectory } ?: return@withContext emptyList()
        val identity = folder.findFile(".komora-catalogue.txt")?.let { file ->
            runCatching { file.openInputStream().bufferedReader().use { it.readText().trim() } }.getOrNull()
        }
        val rootWeb = folder.findFile("ComicInfo.xml")?.let { file ->
            runCatching {
                file.openInputStream().bufferedReader().use {
                    org.jsoup.Jsoup.parse(it.readText(), "", org.jsoup.parser.Parser.xmlParser()).selectFirst("Web")?.text()
                }
            }.getOrNull()
        }
        val main = folder.findFile(".komora-main-url.txt")?.let { file ->
            runCatching { file.openInputStream().bufferedReader().use { it.readText().trim() } }.getOrNull()
        }
        (listOfNotNull(main, rootWeb, identity) + origins(work)).filter { runCatching { ComicExtractors.storedOriginIdentity(it) }.isSuccess }.distinct()
    }

    suspend fun origins(work: String): List<String> = withContext(Dispatchers.IO) {
        val folder = Injekt.get<StorageManager>().getLocalSourceDirectory()?.findFile(work)
            ?.takeIf { it.isDirectory } ?: return@withContext emptyList()
        val chapterUrls = KomoraStorage.chapters(work).mapNotNull { it.origin }
        val legacy = folder.listFiles().orEmpty().filter {
            it.name.orEmpty().let { name -> name == ".komora-source.txt" || (name.startsWith(".komora-source-") && name.endsWith(".txt")) }
        }.mapNotNull { file ->
            runCatching { file.openInputStream().bufferedReader().use { it.readText().trim() } }.getOrNull()
        }.filter { url ->
            runCatching {
                ComicExtractors.storedOriginIdentity(url)
                true
            }.getOrDefault(false)
        }.distinct()
        (chapterUrls + legacy).distinct()
    }
}
