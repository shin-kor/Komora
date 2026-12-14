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
        return manga.id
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
        (origins(work) + listOfNotNull(identity, rootWeb)).distinct()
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
