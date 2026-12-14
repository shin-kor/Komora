package eu.kanade.tachiyomi.ui.komora

import com.hippo.unifile.UniFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal data class StoredChapter(val folder: String, val title: String, val origin: String?)

internal object KomoraStorage {
    private val mutation = Mutex()
    private const val STATE = ".komora-reading-state.json"

    private fun root() = Injekt.get<StorageManager>().getLocalSourceDirectory() ?: error("저장소를 설정하세요.")

    fun safeName(value: String): String {
        require(value.isNotBlank() && value.length <= 120 && value == value.trim()) { "올바른 이름을 입력하세요." }
        require(!value.startsWith(".") && value.none { it in "/\\:*?\"<>|" || it.code < 32 }) { "사용할 수 없는 이름입니다." }
        return value
    }

    private fun work(name: String) = root().findFile(safeName(name))?.takeIf { it.isDirectory }
        ?: error("작품 폴더가 없습니다.")

    private fun children(file: UniFile): List<UniFile> = file.listFiles()?.toList() ?: error("폴더를 읽을 수 없습니다.")

    private fun info(file: UniFile): org.jsoup.nodes.Document? =
        file.findFile("ComicInfo.xml")?.openInputStream()?.bufferedReader()?.use {
            Jsoup.parse(it.readText(), "", Parser.xmlParser())
        }

    suspend fun chapters(name: String): List<StoredChapter> = withContext(Dispatchers.IO) {
        children(work(name)).filter { it.isDirectory && !it.name.orEmpty().startsWith(".") }.map { folder ->
            val metadata = runCatching { info(folder) }.getOrNull()
            val origin = metadata?.selectFirst("Web")?.text()?.takeIf {
                runCatching { ComicExtractors.storedOriginIdentity(it) }.isSuccess
            }
            StoredChapter(folder.name.orEmpty(), metadata?.selectFirst("Title")?.text() ?: folder.name.orEmpty(), origin)
        }.sortedBy { it.folder }
    }

    suspend fun rename(name: String, chapter: StoredChapter, title: String) = withContext(Dispatchers.IO) {
        require(title.isNotBlank() && title.length <= 120) { "회차명을 입력하세요." }
        val folder = work(name).findFile(safeName(chapter.folder)) ?: error("회차가 없습니다.")
        val metadata = info(folder) ?: error("이전 버전 회차는 아직 수정할 수 없습니다.")
        val file = folder.findFile("ComicInfo.xml") ?: error("회차 정보가 없습니다.")
        val previous = file.openInputStream().use { it.readBytes() }
        val repository = Injekt.get<MangaRepository>()
        val manga = repository.getMangaByUrlAndSourceId(name, LocalSource.ID)
        val chapters = Injekt.get<ChapterRepository>()
        val entry = manga?.let { chapters.getChapterByUrlAndMangaId("$name/${chapter.folder}", it.id) }
        try {
            val parent = metadata.selectFirst("ComicInfo") ?: error("회차 정보 형식 오류")
            parent.selectFirst("Title")?.text(title) ?: parent.appendElement("Title").text(title)
            parent.select("Number").remove()
            Regex("""^\d+""").find(title)?.value?.let { parent.appendElement("Number").text(it) }
            file.openOutputStream().use { it.write(metadata.outerHtml().toByteArray()) }
            if (entry != null) {
                chapters.update(ChapterUpdate(id = entry.id, name = title, chapterNumber = Regex("""^\d+""").find(title)?.value?.toDoubleOrNull() ?: -1.0))
            }
        } catch (e: Exception) {
            file.openOutputStream().use { it.write(previous) }
            throw e
        }
    }

    // Copy first, verify every byte, keep the source intact. No overwrite.
    private fun copyTree(source: UniFile, target: UniFile) {
        for (child in children(source)) {
            val name = child.name ?: error("파일명이 없습니다.")
            require(name != "." && name != ".." && '/' !in name && '\\' !in name)
            require(target.findFile(name) == null) { "이름 충돌: $name" }
            if (child.isDirectory) {
                copyTree(child, target.createDirectory(name) ?: error("폴더 생성 실패"))
            } else {
                val dest = target.createFile(name) ?: error("파일 생성 실패")
                child.openInputStream().use { input -> dest.openOutputStream().use { input.copyTo(it) } }
                check(hash(child).contentEquals(hash(dest))) { "복사 검증 실패: $name" }
            }
        }
    }

    private fun hash(file: UniFile): ByteArray {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.openInputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest()
    }

    suspend fun copyChapter(source: String, chapter: StoredChapter, target: String): Long = withContext(Dispatchers.IO) {
        require(source != target) { "다른 작품을 선택하세요." }
        val sourceFolder = work(source).findFile(safeName(chapter.folder))?.takeIf { it.isDirectory } ?: error("회차가 없습니다.")
        val root = root()
        val targetName = safeName(target)
        val existing = root.findFile(targetName)
        require(existing == null || existing.isDirectory)
        val dest = existing ?: root.createDirectory(targetName) ?: error("작품 생성 실패")
        require(dest.findFile(chapter.folder) == null) { "동일 회차 폴더가 있습니다." }
        require(chapter.origin == null || existing == null || KomoraLibrary.origins(targetName).none {
            ComicExtractors.storedOriginIdentity(it) == ComicExtractors.storedOriginIdentity(chapter.origin)
        }) { "이미 저장된 원본입니다." }
        val copy = dest.createDirectory(chapter.folder) ?: error("회차 폴더 생성 실패")
        try {
            copyTree(sourceFolder, copy)
            if (existing == null) {
                val metadata = dest.createFile("ComicInfo.xml") ?: error("작품 정보 생성 실패")
                metadata.openOutputStream().use { it.write(KomoraMetadata.workXml(targetName, null, null, chapter.origin.orEmpty()).toByteArray()) }
            }
        } catch (e: Exception) {
            if (existing == null) dest.delete() else copy.delete()
            throw e
        }
        val id = KomoraLibrary.register(targetName, targetName)
        val repository = Injekt.get<ChapterRepository>()
        val sourceManga = Injekt.get<MangaRepository>().getMangaByUrlAndSourceId(source, LocalSource.ID)
        val original = sourceManga?.let { repository.getChapterByUrlAndMangaId("$source/${chapter.folder}", it.id) }
        val copied = repository.getChapterByUrlAndMangaId("$targetName/${chapter.folder}", id)
        if (original != null && copied != null) {
            repository.update(ChapterUpdate(id = copied.id, read = original.read, bookmark = original.bookmark, lastPageRead = original.lastPageRead, memo = original.memo))
        }
        id
    }

    suspend fun backup(name: String): String = withContext(Dispatchers.IO) {
        val source = work(name)
        val base = Injekt.get<StorageManager>().getAutomaticBackupsDirectory() ?: error("백업 폴더 없음")
        val backupName = "Komora-${System.currentTimeMillis()}"
        check(base.findFile(backupName) == null)
        val dest = base.createDirectory(backupName) ?: error("백업 생성 실패")
        try {
            copyTree(source, dest)
            val manga = Injekt.get<MangaRepository>().getMangaByUrlAndSourceId(name, LocalSource.ID)
            val entries = manga?.let { Injekt.get<ChapterRepository>().getChapterByMangaId(it.id) }.orEmpty()
            val state = JsonArray(entries.map { chapter ->
                JsonObject(mapOf(
                    "folder" to JsonPrimitive(chapter.url.substringAfter('/')),
                    "read" to JsonPrimitive(chapter.read),
                    "bookmark" to JsonPrimitive(chapter.bookmark),
                    "page" to JsonPrimitive(chapter.lastPageRead),
                    "memo" to chapter.memo,
                ))
            })
            val file = dest.findFile(STATE) ?: dest.createFile(STATE) ?: error("읽기 기록 백업 실패")
            file.openOutputStream().use { it.write(state.toString().toByteArray()) }
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
        backupName
    }

    suspend fun backups(): List<String> = withContext(Dispatchers.IO) {
        Injekt.get<StorageManager>().getAutomaticBackupsDirectory()?.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.orEmpty().startsWith("Komora-") }.mapNotNull { it.name }.sortedDescending()
    }

    suspend fun restore(backupName: String, target: String): Long = withContext(Dispatchers.IO) {
        val base = Injekt.get<StorageManager>().getAutomaticBackupsDirectory() ?: error("백업 폴더 없음")
        require(backupName.startsWith("Komora-"))
        val source = base.findFile(safeName(backupName))?.takeIf { it.isDirectory } ?: error("백업을 찾을 수 없습니다.")
        val name = safeName(target)
        val root = root()
        require(root.findFile(name) == null) { "기존 작품을 덮어쓸 수 없습니다." }
        val dest = root.createDirectory(name) ?: error("복원 폴더 생성 실패")
        try {
            copyTree(source, dest)
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
        val id = KomoraLibrary.register(name, name)
        val repository = Injekt.get<ChapterRepository>()
        val state = source.findFile(STATE)?.openInputStream()?.bufferedReader()?.use { it.readText() }
        if (state != null) {
            val entries = Json.parseToJsonElement(state) as JsonArray
            val byFolder = repository.getChapterByMangaId(id).associateBy { it.url.substringAfter('/') }
            val updates = entries.mapNotNull { item ->
                val obj = item as JsonObject
                val chapter = byFolder[(obj["folder"] as JsonPrimitive).content] ?: return@mapNotNull null
                ChapterUpdate(
                    id = chapter.id,
                    read = (obj["read"] as? JsonPrimitive)?.booleanOrNull,
                    bookmark = (obj["bookmark"] as? JsonPrimitive)?.booleanOrNull,
                    lastPageRead = (obj["page"] as? JsonPrimitive)?.longOrNull,
                    memo = obj["memo"] as? JsonObject,
                )
            }
            repository.updateAll(updates)
        }
        id
    }

    suspend fun consistency(name: String): String = withContext(Dispatchers.IO) {
        val files = chapters(name).map { "$name/${it.folder}" }.toSet()
        val manga = Injekt.get<MangaRepository>().getMangaByUrlAndSourceId(name, LocalSource.ID)
        val db = manga?.let { Injekt.get<ChapterRepository>().getChapterByMangaId(it.id) }.orEmpty()
            .map { it.url }.toSet()
        "폴더 ${files.size}개 / DB ${db.size}개 / 미등록 폴더 ${(files - db).size}개 / 폴더 없는 DB ${(db - files).size}개 (압축 회차 제외 대상 확인 필요)"
    }

    suspend fun transfer(source: String, selected: List<StoredChapter>, target: String, move: Boolean): String =
        mutation.withLock {
            require(selected.isNotEmpty())
            require(source != target)
            safeName(target)
            val existing = chapters(source).associateBy { it.folder }
            require(selected.all { existing[it.folder] == it }) { "회차 목록이 변경되었습니다." }
            // Complete a verified recovery backup before modifying any original.
            val recovery = if (move) backup(source) else null
            var count = 0
            for (chapter in selected) {
                copyChapter(source, chapter, target)
                if (move) withContext(NonCancellable + Dispatchers.IO) {
                    removeOriginal(source, chapter)
                }
                count++
            }
            "$count 개 회차 ${if (move) "이동" else "복사"} 완료" + (recovery?.let { " / 복구 백업: $it" } ?: "")
        }

    suspend fun deleteSelected(source: String, selected: List<StoredChapter>): String = mutation.withLock {
        require(selected.isNotEmpty())
        val existing = chapters(source).associateBy { it.folder }
        require(selected.all { existing[it.folder] == it }) { "회차 목록이 변경되었습니다." }
        val recovery = backup(source)
        for (chapter in selected) withContext(NonCancellable + Dispatchers.IO) {
            removeOriginal(source, chapter)
        }
        "${selected.size}개 회차 삭제 / 복구 백업: $recovery"
    }

    suspend fun deleteFromDetail(source: String, selected: List<tachiyomi.domain.chapter.model.Chapter>) = mutation.withLock {
        withContext(NonCancellable + Dispatchers.IO) {
            require(selected.isNotEmpty())
            val folder = work(source)
            val manga = Injekt.get<MangaRepository>().getMangaByUrlAndSourceId(source, LocalSource.ID) ?: error("작품이 없습니다.")
            val repository = Injekt.get<ChapterRepository>()
            val current = repository.getChapterByMangaId(manga.id).associateBy { it.id }
            val entries = selected.distinctBy { it.id }.map { chapter ->
                val actual = current[chapter.id] ?: error("회차 목록이 변경되었습니다.")
                require(actual.url == chapter.url && actual.url.startsWith("$source/")) { "회차 경로가 올바르지 않습니다." }
                val name = safeName(actual.url.substringAfter('/'))
                val file = folder.findFile(name) ?: error("회차 파일이 없습니다: $name")
                val metadata = if (file.isDirectory) runCatching { info(file) }.getOrNull() else null
                Triple(actual, file, metadata?.selectFirst("Web")?.text()?.takeIf { it.isNotBlank() })
            }
            // Preserve source classification independently from the chapter duplicate markers.
            val identity = KomoraLibrary.catalogueOrigins(source).firstOrNull()
            if (identity != null && folder.findFile(".komora-catalogue.txt") == null) {
                val file = folder.createFile(".komora-catalogue.txt") ?: error("작품 출처 저장 실패")
                file.openOutputStream().use { it.write(identity.toByteArray()) }
            }
            for ((chapter, file, origin) in entries) {
                check(file.delete()) { "${chapter.name}: 파일 삭제 실패" }
                check(folder.findFile(chapter.url.substringAfter('/')) == null) { "${chapter.name}: 파일이 남아 있습니다." }
                val identityUrl = origin?.let { runCatching { ComicExtractors.storedOriginIdentity(it) }.getOrNull() }
                val remaining = repository.getChapterByMangaId(manga.id).filter { it.id != chapter.id }
                children(folder).filter {
                    it.name.orEmpty().let { name -> name == ".komora-source.txt" || (name.startsWith(".komora-source-") && name.endsWith(".txt")) }
                }.forEach { marker ->
                    val markerUrl = runCatching {
                        ComicExtractors.storedOriginIdentity(marker.openInputStream().bufferedReader().use { it.readText().trim() })
                    }.getOrNull()
                    if ((identityUrl != null && markerUrl == identityUrl) || remaining.isEmpty()) {
                        check(marker.delete()) { "회차 원본 주소 정리 실패" }
                    }
                }
                repository.removeChaptersWithIds(listOf(chapter.id))
                check(repository.getChapterById(chapter.id) == null) { "회차 DB 정리 실패" }
            }
        }
    }

    private suspend fun removeOriginal(source: String, chapter: StoredChapter) {
        val folder = work(source)
        val entry = folder.findFile(safeName(chapter.folder)) ?: error("회차가 없습니다.")
        val manga = Injekt.get<MangaRepository>().getMangaByUrlAndSourceId(source, LocalSource.ID)
        val repository = Injekt.get<ChapterRepository>()
        val db = manga?.let { repository.getChapterByUrlAndMangaId("$source/${chapter.folder}", it.id) }
        check(entry.delete()) { "회차 삭제 실패 (백업에서 복구 가능)" }
        if (db != null) {
            repository.removeChaptersWithIds(listOf(db.id))
            check(repository.getChapterById(db.id) == null) { "DB 정리 실패 (백업에서 복구 가능)" }
        }
        chapter.origin?.let { origin ->
            children(folder).filter { it.name.orEmpty().startsWith(".komora-source") && it.name.orEmpty().endsWith(".txt") }
                .filter { marker ->
                    runCatching {
                        ComicExtractors.storedOriginIdentity(marker.openInputStream().bufferedReader().use { it.readText().trim() }) ==
                            ComicExtractors.storedOriginIdentity(origin)
                    }.getOrDefault(false)
                }.forEach { check(it.delete()) { "원본 주소 정리 실패" } }
        }
    }
}
