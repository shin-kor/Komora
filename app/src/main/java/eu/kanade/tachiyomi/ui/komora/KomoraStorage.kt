package eu.kanade.tachiyomi.ui.komora

import com.hippo.unifile.UniFile
import kotlinx.coroutines.Dispatchers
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
                runCatching { ComicExtractors.canonicalUrl(it) }.isSuccess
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
            ComicExtractors.canonicalUrl(it) == ComicExtractors.canonicalUrl(chapter.origin)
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
        KomoraLibrary.register(targetName, targetName)
    }

    suspend fun backup(name: String): String = withContext(Dispatchers.IO) {
        val source = work(name)
        val base = Injekt.get<StorageManager>().getAutomaticBackupsDirectory() ?: error("백업 폴더 없음")
        val backupName = "Komora-${System.currentTimeMillis()}"
        check(base.findFile(backupName) == null)
        val dest = base.createDirectory(backupName) ?: error("백업 생성 실패")
        try {
            copyTree(source, dest)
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
        KomoraLibrary.register(name, name)
    }
}
