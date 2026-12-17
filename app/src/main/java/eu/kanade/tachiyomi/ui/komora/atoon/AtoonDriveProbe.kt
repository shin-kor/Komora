package eu.kanade.tachiyomi.ui.komora.atoon

// KMK -->
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
// KMK <--

internal class AtoonDriveUnauthorized : IllegalStateException("Google 인증 갱신 필요")

/** Explicit connection test and production preview/transport; no library mutation. */
internal class AtoonDriveProbe(private val token: String) {
    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/drive.file"
        const val FOLDER_NAME = "AToon-Sync-Test-v1"
        const val MARKER = "AToon connection test v1"
        private const val MAX_RESPONSE = 256 * 1024
        private val jsonType = "application/json".toMediaType()
        private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(45, TimeUnit.SECONDS).build()

        private fun str(value: String) = JsonPrimitive(value)
        private fun id(value: String): String {
            require(value.matches(Regex("[A-Za-z0-9_-]{1,200}"))) { "잘못된 Drive ID" }
            return value
        }
        fun receipt(namespace: String, source: String, writer: String, peer: String, applied: Long): JsonObject {
            require(AtoonSyncFixture.writer(namespace) && AtoonSyncFixture.writer(writer) && AtoonSyncFixture.writer(peer) &&
                writer != peer && applied >= 0 && source in listOf("atpc", "atko"))
            return JsonObject(mapOf(
                "schemaVersion" to JsonPrimitive(1),
                "kind" to str("applied-receipt"),
                "namespaceId" to str(namespace),
                "source" to str(source),
                "writerId" to str(writer),
                "peerWriterId" to str(peer),
                "appliedThrough" to JsonPrimitive(applied),
            ))
        }

        fun readReceipt(value: JsonObject, namespace: String, source: String, writer: String, peer: String): Long {
            val through = value.getValue("appliedThrough").jsonPrimitive.content.toLong()
            require(value == receipt(namespace, source, writer, peer, through)) { "Invalid sync receipt" }
            return through
        }

        fun name(source: String, nonce: String) = "atoon-probe-$source-$nonce.json"
        fun payload(source: String, nonce: String) = JsonObject(mapOf(
            "schemaVersion" to JsonPrimitive(1), "kind" to str("connection-probe"), "source" to str(source), "nonce" to str(nonce),
        ))
        fun validProbe(fileName: String, value: JsonObject, source: String): Boolean = runCatching {
            val nonce = value.getValue("nonce").jsonPrimitive.content
            val uuid = UUID.fromString(nonce)
            value.keys == setOf("schemaVersion", "kind", "source", "nonce") &&
                value == payload(source, nonce) && uuid.toString() == nonce &&
                fileName == name(source, nonce)
        }.getOrDefault(false)
    }

    private fun json(value: JsonObject): RequestBody = value.toString().toRequestBody(jsonType)
    private fun api(path: String, query: Map<String, String> = emptyMap(), body: RequestBody? = null, limit: Int = MAX_RESPONSE, patch: Boolean = false): JsonObject {
        val url = ("https://www.googleapis.com" + path).toHttpUrl().newBuilder()
        query.forEach { (key, value) -> url.addQueryParameter(key, value) }
        val request = Request.Builder().url(url.build()).header("Authorization", "Bearer $token")
        if (body != null) {
            if (patch) request.patch(body) else request.post(body)
        }
        http.newCall(request.build()).execute().use { response ->
            if (response.code == 401) throw AtoonDriveUnauthorized()
            check(response.isSuccessful) { "Google API HTTP ${response.code}. 계정, 권한 및 폴더 ID를 확인하세요." }
            val data = checkNotNull(response.body)
            require(data.contentLength() <= limit) { "응답 제한 초과" }
            val output = ByteArrayOutputStream()
            data.byteStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(output.size() + n <= limit) { "응답 제한 초과" }
                    output.write(buffer, 0, n)
                }
            }
            return Json.parseToJsonElement(output.toString(Charsets.UTF_8.name())).jsonObject
        }
    }

    private fun checkFolder(folder: String) {
        // KMK -->
        val value = api("/drive/v3/files/${id(folder)}", mapOf("fields" to "id,name,description,mimeType,trashed,ownedByMe"))
        require(value["name"] == JsonPrimitive(FOLDER_NAME) && value["description"] == JsonPrimitive(MARKER) &&
            value["mimeType"] == JsonPrimitive("application/vnd.google-apps.folder") && value["trashed"] == JsonPrimitive(false) && value["ownedByMe"] == JsonPrimitive(true)) {
            "AToon 전용 연결 테스트 폴더가 아닙니다."
        }
        // KMK <--
    }

    // KMK -->
    suspend fun test(folder: String, fixtureWriter: String): String = withContext(Dispatchers.IO) {
        checkFolder(folder)
        val nonce = UUID.randomUUID().toString()
        val name = name("atko", nonce)
        val meta = JsonObject(mapOf("name" to JsonPrimitive(name),
            "parents" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(id(folder)))),
            "mimeType" to JsonPrimitive("application/json")))
        val multipart = MultipartBody.Builder().setType("multipart/related".toMediaType())
            .addPart(json(meta)).addPart(json(payload("atko", nonce))).build()
        val uploaded = api("/upload/drive/v3/files", mapOf("uploadType" to "multipart", "fields" to "id"), multipart)
        val own = api("/drive/v3/files/${id(uploaded.getValue("id").jsonPrimitive.content)}", mapOf("alt" to "media"))
        check(validProbe(name, own, "atko")) { "자체 JSON 검증 실패" }
        var page: String? = null
        var pages = 0
        var peers = 0
        do {
            require(++pages <= 20) { "테스트 폴더 파일 수 제한 초과" }
            val query = mutableMapOf("q" to "'${id(folder)}' in parents and trashed = false and name contains 'atoon-probe-atpc-'",
                "pageSize" to "100", "fields" to "nextPageToken,files(id,name,size,mimeType)")
            page?.let { query["pageToken"] = it }
            val result = api("/drive/v3/files", query)
            for (entry in result.getValue("files").jsonArray) {
                val file = entry.jsonObject
                val otherName = file.getValue("name").jsonPrimitive.content
                val size = file["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: continue
                if (!otherName.matches(Regex("atoon-probe-atpc-[0-9a-f-]{36}\\.json")) ||
                    file["mimeType"] != JsonPrimitive("application/json") || size > 4096) continue
                val other = api("/drive/v3/files/${id(file.getValue("id").jsonPrimitive.content)}", mapOf("alt" to "media"))
                if (validProbe(otherName, other, "atpc")) peers++
            }
            page = result["nextPageToken"]?.jsonPrimitive?.content
        } while (!page.isNullOrEmpty())
        "ATKO 업로드 및 자체 읽기 성공. ATPC 검증 파일 ${peers}개 확인." +
            (if (peers == 0) " PC에서 먼저 테스트 후 다시 실행하세요." else " PC → 모바일 읽기 확인.") + "\n" + testJournalFixture(folder, fixtureWriter)
    }
    // KMK <--

    // KMK -->
    private fun testJournalFixture(folder: String, writer: String): String {
        val fixture = AtoonSyncFixture
        require(fixture.writer(writer))
        val namespace = fixture.namespace(folder)
        val ownName = fixture.name(namespace, "atko", writer)
        val prefix = "atoon-fixture-v1-$namespace-"
        val seen = mutableMapOf<String, String>()
        var page: String? = null
        var pages = 0
        var duplicates = 0
        do {
            require(++pages <= 20) { "Fixture listing limit exceeded" }
            val query = mutableMapOf(
                "q" to "'${id(folder)}' in parents and trashed = false and name contains '$prefix'",
                "pageSize" to "100",
                "fields" to "nextPageToken,incompleteSearch,files(id,name,size,mimeType)",
            )
            page?.let { query["pageToken"] = it }
            val result = api("/drive/v3/files", query)
            require(result["incompleteSearch"] != JsonPrimitive(true)) { "Fixture listing incomplete" }
            for (entry in result.getValue("files").jsonArray) {
                val file = entry.jsonObject
                val name = file.getValue("name").jsonPrimitive.content
                if (!name.startsWith(prefix)) continue
                val size = file["size"]?.jsonPrimitive?.content?.toLongOrNull()
                require(file["mimeType"] == JsonPrimitive("application/json") && size != null && size in 1L..4096L) {
                    "Fixture size or type invalid"
                }
                val value = api("/drive/v3/files/${id(file.getValue("id").jsonPrimitive.content)}", mapOf("alt" to "media"))
                require(fixture.valid(namespace, name, value)) { "Fixture payload conflict or invalid sequence" }
                val remoteWriter = value.getValue("writerId").jsonPrimitive.content
                val previous = seen.put(remoteWriter, name)
                if (previous != null) {
                    require(previous == name) { "Fixture writer collision" }
                    duplicates++
                }
            }
            page = result["nextPageToken"]?.jsonPrimitive?.content
        } while (!page.isNullOrEmpty())
        require(seen[writer] == null || seen[writer] == ownName) { "Fixture writer collision" }
        val reused = writer in seen
        if (!reused) {
            val meta = JsonObject(mapOf(
                "name" to JsonPrimitive(ownName),
                "parents" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(id(folder)))),
                "mimeType" to JsonPrimitive("application/json"),
            ))
            val multipart = MultipartBody.Builder().setType("multipart/related".toMediaType())
                .addPart(json(meta)).addPart(json(fixture.batch(namespace, "atko", writer))).build()
            val uploaded = api("/upload/drive/v3/files", mapOf("uploadType" to "multipart", "fields" to "id"), multipart)
            val own = api("/drive/v3/files/${id(uploaded.getValue("id").jsonPrimitive.content)}", mapOf("alt" to "media"))
            check(fixture.valid(namespace, ownName, own)) { "Fixture upload verification failed" }
        }
        val peers = seen.values.count { it.startsWith(prefix + "atpc-") }
        return "F-1 fixture: ${if (reused) "reused" else "uploaded"}, ATPC=$peers, duplicate=$duplicates"
    }
    // KMK <--

    // KMK -->
    /** Explicit production API, not connected to the test button or automatic sync. */
    suspend fun exchangeSync(journal: AtoonSyncTransportStore, peerWriter: String? = null): Int = withContext(Dispatchers.IO) {
        val namespace = journal.namespace
        val folder = id(journal.folder)
        val metadata = api("/drive/v3/files/$folder", mapOf("fields" to "id,name,description,mimeType,trashed,ownedByMe"))
        require(metadata["id"] == JsonPrimitive(folder) && metadata["name"] == JsonPrimitive("AToon-Sync-v1") &&
            metadata["description"] == JsonPrimitive("AToon sync v1 namespace $namespace") &&
            metadata["mimeType"] == JsonPrimitive("application/vnd.google-apps.folder") &&
            metadata["trashed"] == JsonPrimitive(false) && metadata["ownedByMe"] == JsonPrimitive(true)) { "Production sync folder binding mismatch" }
        val prefix = "atoon-sync-v1-$namespace-"
        var page: String? = null
        var pages = 0
        var received = 0
        var listed = 0
        val pageTokens = mutableSetOf<String>()
        data class RemoteFile(val name: String, val id: String, val writer: String, val first: Long, val version: String?)
        val remote = mutableListOf<RemoteFile>()
        do {
            require(++pages <= 100) { "Sync listing limit exceeded" }
            val query = mutableMapOf(
                "q" to "'$folder' in parents and trashed = false and name contains '$prefix'",
                "pageSize" to "1000",
                "fields" to "nextPageToken,incompleteSearch,files(id,name,size,mimeType,ownedByMe,version)",
            )
            page?.let { query["pageToken"] = it }
            val result = api("/drive/v3/files", query, limit = 2 * 1024 * 1024)
            require(result["incompleteSearch"] != JsonPrimitive(true)) { "Incomplete sync listing" }
            for (entry in result.getValue("files").jsonArray) {
                require(++listed <= 50_000) { "Sync listing limit exceeded; history maintenance required" }
                val file = entry.jsonObject
                val name = file.getValue("name").jsonPrimitive.content
                if (!name.startsWith(prefix)) continue
                val size = file["size"]?.jsonPrimitive?.content?.toLongOrNull()
                require(file["ownedByMe"] == JsonPrimitive(true) && file["mimeType"] == JsonPrimitive("application/json") && size != null && size in 1L..AtoonSyncWire.MAX_BYTES.toLong())
                val match = requireNotNull(Regex("(atpc|atko)-([0-9a-f-]{36})-([1-9][0-9]*)-([1-9][0-9]*)[.]json").matchEntire(name.removePrefix(prefix)))
                val (source, writer, firstText, lastText) = match.destructured
                val first = firstText.toLong()
                require(AtoonSyncFixture.writer(writer) && lastText.toLong() >= first) { "Invalid sync filename" }
                if (peerWriter != null) require(
                    if (writer == journal.writer) source == "atko" else writer == peerWriter && source == "atpc",
                ) { "Unexpected sync writer" }
                remote.add(RemoteFile(name, id(file.getValue("id").jsonPrimitive.content), writer, first, file["version"]?.jsonPrimitive?.takeIf { it.isString && it.content.all(Char::isDigit) && it.content.isNotEmpty() }?.content))
            }
            page = result["nextPageToken"]?.jsonPrimitive?.content
            page?.takeIf { it.isNotEmpty() }?.let { require(pageTokens.add(it)) { "Repeated sync listing page" } }
        } while (!page.isNullOrEmpty())
        for (file in remote.sortedWith(compareBy({ it.writer }, { it.first }))) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (journal.isVerifiedFile(file.id, file.name, file.version)) continue
            val data = api("/drive/v3/files/${file.id}", mapOf("alt" to "media"), limit = AtoonSyncWire.MAX_BYTES)
            val batch = AtoonSyncWire.parse(data.toString(), namespace, file.name)
            if (batch.writer == journal.writer) journal.acknowledge(batch) else received += journal.stage(batch)
            if (file.version != null) {
                val confirmedVersion = api("/drive/v3/files/${file.id}", mapOf("fields" to "version"))
                if (confirmedVersion["version"]?.jsonPrimitive?.content == file.version) journal.rememberVerifiedFile(file.id, file.name, file.version)
            }
        }
        for (batch in journal.pending()) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val meta = JsonObject(mapOf(
                "name" to JsonPrimitive(batch.name),
                "parents" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(folder))),
                "mimeType" to JsonPrimitive("application/json"),
            ))
            val multipart = MultipartBody.Builder().setType("multipart/related".toMediaType())
                .addPart(json(meta)).addPart(json(batch.payload)).build()
            val uploaded = api("/upload/drive/v3/files", mapOf("uploadType" to "multipart", "fields" to "id"), multipart)
            val data = api("/drive/v3/files/${id(uploaded.getValue("id").jsonPrimitive.content)}", mapOf("alt" to "media"), limit = AtoonSyncWire.MAX_BYTES)
            val confirmed = AtoonSyncWire.parse(data.toString(), namespace, batch.name)
            require(confirmed.payload == batch.payload) { "Upload verification failed" }
            journal.acknowledge(batch)
        }
        received
    }
    // KMK <--

    // KMK -->
    // Compact applied cursor per writer; does not authorize skipping or deleting events.
    suspend fun exchangeReceipt(journal: AtoonSyncTransportStore, peer: String, applied: Long, uploaded: Long): Long? =
        withContext(Dispatchers.IO) {
            val namespace = journal.namespace
            val writer = journal.writer
            val folder = id(journal.folder)
            val metadata = api("/drive/v3/files/$folder", mapOf("fields" to "id,name,description,mimeType,trashed,ownedByMe"))
            require(metadata["id"] == str(folder) && metadata["name"] == str("AToon-Sync-v1") &&
                metadata["description"] == str("AToon sync v1 namespace $namespace") &&
                metadata["mimeType"] == str("application/vnd.google-apps.folder") &&
                metadata["trashed"] == JsonPrimitive(false) && metadata["ownedByMe"] == JsonPrimitive(true))
            val prefix = "atoon-receipt-v1-$namespace-"
            val ownName = prefix + "atko-$writer.json"
            val peerName = prefix + "atpc-$peer.json"
            val list = api("/drive/v3/files", mapOf(
                "q" to "'$folder' in parents and trashed = false and (name = '$ownName' or name = '$peerName')",
                "pageSize" to "100",
                "fields" to "nextPageToken,incompleteSearch,files(id,name,size,mimeType,ownedByMe)",
            ))
            require(list["incompleteSearch"] != JsonPrimitive(true) && list["nextPageToken"]?.jsonPrimitive?.content.isNullOrEmpty()) { "Incomplete receipt listing" }
            var ownThrough: Long? = null
            var peerThrough: Long? = null
            var ownId: String? = null
            for (item in list.getValue("files").jsonArray) {
                val file = item.jsonObject
                val name = file.getValue("name").jsonPrimitive.content
                val size = file["size"]?.jsonPrimitive?.content?.toLongOrNull()
                require(name in listOf(ownName, peerName) && file["ownedByMe"] == JsonPrimitive(true) &&
                    file["mimeType"] == str("application/json") && size != null && size in 1L..4096L)
                val fileId = id(file.getValue("id").jsonPrimitive.content)
                val payload = api("/drive/v3/files/$fileId", mapOf("alt" to "media"), limit = 4096)
                if (name == ownName) {
                    val through = readReceipt(payload, namespace, "atko", writer, peer)
                    if (ownThrough == null || through > ownThrough) {
                        ownThrough = through
                        ownId = fileId
                    }
                } else {
                    val through = readReceipt(payload, namespace, "atpc", peer, writer)
                    if (peerThrough == null || through > peerThrough) peerThrough = through
                }
            }
            require(!((ownThrough ?: 0L) > applied || (peerThrough ?: 0L) > uploaded)) {
                "동기화 확인 이력이 현재 DB보다 앞섭니다. 백업 복원 여부를 확인하세요."
            }
            if (ownThrough != applied) {
                val payload = receipt(namespace, "atko", writer, peer, applied)
                val targetId = if (ownId == null) {
                    val meta = JsonObject(mapOf(
                        "name" to str(ownName),
                        "parents" to kotlinx.serialization.json.JsonArray(listOf(str(folder))),
                        "mimeType" to str("application/json"),
                    ))
                    val multipart = MultipartBody.Builder().setType("multipart/related".toMediaType())
                        .addPart(json(meta)).addPart(json(payload)).build()
                    val result = api("/upload/drive/v3/files", mapOf("uploadType" to "multipart", "fields" to "id"), multipart)
                    id(result.getValue("id").jsonPrimitive.content)
                } else {
                    api("/upload/drive/v3/files/$ownId", mapOf("uploadType" to "media", "fields" to "id"), json(payload), patch = true)
                    ownId
                }
                val confirmed = api("/drive/v3/files/$targetId", mapOf("alt" to "media"), limit = 4096)
                require(readReceipt(confirmed, namespace, "atko", writer, peer) == applied) { "Receipt verification failed" }
            }
            peerThrough
        }

    private data class PreviewFile(val name: String, val id: String, val created: Instant, val identity: AtoonPreviewPacket.Identity)

    suspend fun exchangeInitialPreview(binding: AtoonPreviewPacket.Binding, writer: String, snapshot: JsonObject): AtoonInitialPreview.Exchange? =
        withContext(Dispatchers.IO) {
            val namespace = binding.namespace
            val folder = id(binding.folder)
            val metadata = api("/drive/v3/files/$folder", mapOf("fields" to "id,name,description,mimeType,trashed,ownedByMe"))
            require(metadata["id"] == JsonPrimitive(folder) && metadata["name"] == JsonPrimitive("AToon-Sync-v1") &&
                metadata["description"] == JsonPrimitive("AToon sync v1 namespace $namespace") &&
                metadata["mimeType"] == JsonPrimitive("application/vnd.google-apps.folder") &&
                metadata["trashed"] == JsonPrimitive(false) && metadata["ownedByMe"] == JsonPrimitive(true)) { "Production sync folder binding mismatch" }
            val local = AtoonPreviewPacket.create(namespace, "atko", writer, snapshot)
            val prefix = "atoon-preview-v1-$namespace-"
            val files = mutableListOf<PreviewFile>()
            val names = mutableSetOf<String>()
            var page: String? = null
            var pages = 0
            do {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                require(++pages <= 10) { "Preview history limit exceeded" }
                val query = mutableMapOf(
                    "q" to "'$folder' in parents and trashed = false and name contains '$prefix'",
                    "pageSize" to "100",
                    "fields" to "nextPageToken,incompleteSearch,files(id,name,size,mimeType,createdTime,ownedByMe)",
                )
                page?.let { query["pageToken"] = it }
                val result = api("/drive/v3/files", query)
                require(result["incompleteSearch"] != JsonPrimitive(true)) { "Preview listing incomplete" }
                for (entry in result.getValue("files").jsonArray) {
                    val f = entry.jsonObject
                    val name = f.getValue("name").jsonPrimitive.content
                    if (!name.startsWith(prefix)) continue
                    val size = f["size"]?.jsonPrimitive?.content?.toLongOrNull()
                    require(names.add(name) && files.size < 300 && f["mimeType"] == JsonPrimitive("application/json") &&
                        f["ownedByMe"] == JsonPrimitive(true) && size != null && size in 1L..AtoonPreviewPacket.MAX_BYTES.toLong()) {
                        "Preview file conflict or invalid size"
                    }
                    files += PreviewFile(name, id(f.getValue("id").jsonPrimitive.content),
                        Instant.parse(f.getValue("createdTime").jsonPrimitive.content), AtoonPreviewPacket.identity(namespace, name))
                }
                page = result["nextPageToken"]?.jsonPrimitive?.content
            } while (!page.isNullOrEmpty())
            require(files.none { it.identity.source == "atko" && it.identity.writer != writer } &&
                files.filter { it.identity.source == "atpc" }.map { it.identity.writer }.distinct().size <= 1) { "Multiple preview devices in folder" }
            fun latest(source: String) = files.filter { it.identity.source == source }.maxWithOrNull(compareBy({ it.created }, { it.name }))
            fun read(file: PreviewFile): AtoonPreviewPacket.Packet {
                val data = api("/drive/v3/files/${file.id}", mapOf("alt" to "media"), limit = AtoonPreviewPacket.MAX_BYTES)
                return AtoonPreviewPacket.parse(namespace, file.name, data)
            }
            val peer = latest("atpc")?.let(::read)
            val previous = latest("atko")?.let(::read)
            if (previous == null || previous.snapshot != local.snapshot) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val name = local.identity.name(namespace)
                val meta = JsonObject(mapOf(
                    "name" to JsonPrimitive(name),
                    "parents" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(folder))),
                    "mimeType" to JsonPrimitive("application/json"),
                ))
                val multipart = MultipartBody.Builder().setType("multipart/related".toMediaType())
                    .addPart(json(meta)).addPart(json(local.payload)).build()
                val uploaded = api("/upload/drive/v3/files", mapOf("uploadType" to "multipart", "fields" to "id"), multipart)
                val data = api("/drive/v3/files/${id(uploaded.getValue("id").jsonPrimitive.content)}", mapOf("alt" to "media"), limit = AtoonPreviewPacket.MAX_BYTES)
                require(AtoonPreviewPacket.parse(namespace, name, data).payload == local.payload) { "Preview upload verification failed" }
            }
            peer?.let { AtoonInitialPreview.Exchange(local.snapshot, it.snapshot, AtoonInitialPreview.compare(it.snapshot, local.snapshot), it.identity.writer) }
        }
    // KMK <--
}



