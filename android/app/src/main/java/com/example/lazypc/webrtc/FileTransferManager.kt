package com.example.lazypc.webrtc

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.io.RandomAccessFile

/** File protocol counterpart to windows/core/webrtc/file_transfer.py. */
class FileTransferManager(
    private val context: Context,
    private val sendBytes: (ByteArray) -> Boolean,
    private val onEvent: (Map<String, Any>) -> Unit = {}
) {
    companion object {
        private val MAGIC = byteArrayOf(0x4c, 0x50, 0x46, 0x31) // LPF1
        private const val CHUNK = 60 * 1024
        private const val MAX_SIZE = 20L * 1024L * 1024L * 1024L
    }

    private data class Incoming(
        val name: String,
        val size: Long,
        val remotePath: String,
        val expectedSha256: String,
        val sourceMtimeNs: Long,
        val tempFile: File,
        val metaFile: File,
        val output: RandomAccessFile,
        var done: Long = 0,
        var index: Int = 0
    )

    private val partialDir = File(context.filesDir, "file_transfers").apply { mkdirs() }
    private val incoming = ConcurrentHashMap<String, Incoming>()
    private val acks = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    // Native callbacks can arrive rapidly; serialize file frames so chunks are
    // committed in wire order even though each handler performs disk I/O.
    private val incomingFrameMutex = Mutex()
    private val activeDownloadsByPath = ConcurrentHashMap<String, String>()
    private val activeDownloadPathsById = ConcurrentHashMap<String, String>()
    private val activeSendIds = ConcurrentHashMap.newKeySet<String>()
    private val cancelledSendIds = ConcurrentHashMap.newKeySet<String>()

    private fun frame(type: String, fields: JSONObject = JSONObject(), payload: ByteArray = byteArrayOf()): ByteArray {
        val header = JSONObject(fields.toString()).put("type", type).toString().toByteArray(Charsets.UTF_8)
        val prefix = ByteBuffer.allocate(8 + header.size).order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC).putInt(header.size).put(header).array()
        return prefix + payload
    }

    private suspend fun sendFrame(data: ByteArray) {
        repeat(100) {
            if (sendBytes(data)) return
            delay(25)
        }
        throw IllegalStateException("Файловый канал занят или закрыт")
    }

    private fun hashFile(file: File, limit: Long = Long.MAX_VALUE): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            var remaining = limit
            while (remaining > 0) {
                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (count < 0) break
                digest.update(buffer, 0, count)
                remaining -= count
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun saveMeta(state: Incoming) {
        val meta = JSONObject()
            .put("id", state.metaFile.name.removeSuffix(".json"))
            .put("path", state.remotePath)
            .put("name", state.name)
            .put("size", state.size)
            .put("done", state.done)
            .put("index", state.index)
            .put("sha256", state.expectedSha256)
            .put("mtime_ns", state.sourceMtimeNs)
        state.metaFile.writeText(meta.toString(), Charsets.UTF_8)
    }

    private fun findResume(path: String): JSONObject? {
        val candidates = partialDir.listFiles { file -> file.extension == "json" }
            ?.sortedByDescending { it.lastModified() } ?: return null
        for (metaFile in candidates) {
            try {
                val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
                if (meta.optString("path") != path) continue
                val id = meta.optString("id")
                val temp = File(partialDir, "$id.part")
                val done = meta.optLong("done", -1L)
                val index = meta.optInt("index", -1)
                if (id.isBlank() || !temp.isFile || done < 0 || temp.length() != done || index < 0) continue
                if (done != meta.optLong("size") && done % CHUNK != 0L) continue
                val prefixHash = hashFile(temp, done)
                return JSONObject()
                    .put("id", id)
                    .put("offset", done)
                    .put("index", index)
                    .put("size", meta.optLong("size"))
                    .put("mtime_ns", meta.optLong("mtime_ns", -1L))
                    .put("sha256", meta.optString("sha256"))
                    .put("prefix_sha256", prefixHash)
            } catch (_: Throwable) {
                // Ignore an incomplete/corrupt resume record; a fresh transfer will replace it.
            }
        }
        return null
    }

    /** Ask the authenticated Windows peer for the contents of a drive/folder. */
    suspend fun requestDirectory(path: String? = null, offset: Int = 0) {
        val fields = JSONObject().put("offset", offset.coerceAtLeast(0))
        if (!path.isNullOrBlank()) fields.put("path", path)
        sendFrame(frame("list", fields))
        onEvent(mapOf("type" to "directory_loading", "path" to (path ?: ""), "offset" to offset.coerceAtLeast(0)))
    }

    /** Request a file; if a matching partial exists, resume from its last committed chunk. */
    suspend fun requestDownload(path: String) = withContext(Dispatchers.IO) {
        require(path.isNotBlank()) { "Не выбран файл" }
        val existing = activeDownloadsByPath[path]
        require(existing == null) { "Этот файл уже скачивается" }
        val resume = findResume(path)
        val id = resume?.optString("id")?.takeIf { !it.isNullOrBlank() }
            ?: UUID.randomUUID().toString().replace("-", "")
        val fields = JSONObject().put("id", id).put("path", path)
        if (resume != null) fields.put("resume", resume)
        activeDownloadsByPath[path] = id
        activeDownloadPathsById[id] = path
        try {
            sendFrame(frame("download", fields))
        } catch (error: Throwable) {
            activeDownloadsByPath.remove(path, id)
            activeDownloadPathsById.remove(id, path)
            throw error
        }
        onEvent(mapOf(
            "type" to "download_requested", "id" to id, "path" to path,
            "resuming" to (resume != null), "done" to (resume?.optLong("offset") ?: 0L)
        ))
    }

    /** Cancel an active download and discard its partial file. */
    suspend fun cancelDownload(id: String) = withContext(Dispatchers.IO) {
        if (id.isBlank()) return@withContext
        sendFrame(frame("cancel", JSONObject().put("id", id)))
        incoming.remove(id)?.let { state ->
            try { state.output.close() } catch (_: Throwable) { }
            state.tempFile.delete()
            state.metaFile.delete()
        }
        File(partialDir, "$id.part").delete()
        File(partialDir, "$id.json").delete()
        activeDownloadPathsById.remove(id)?.let { activeDownloadsByPath.remove(it, id) }
        onEvent(mapOf("type" to "cancelled", "id" to id, "user_cancelled" to true))
    }

    suspend fun sendUri(uri: Uri): String = withContext(Dispatchers.IO) {
        val name = queryName(uri) ?: "file"
        val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        require(size >= 0 && size <= MAX_SIZE) { "Не удалось определить размер файла или файл слишком большой" }
        val id = UUID.randomUUID().toString().replace("-", "")
        activeSendIds.add(id)
        try {
            val start = JSONObject().put("id", id).put("name", name).put("size", size).put("chunk_size", CHUNK)
            sendFrame(frame("start", start))
            onEvent(mapOf("type" to "send_started", "id" to id, "name" to name, "size" to size, "done" to 0L))
            val digest = MessageDigest.getInstance("SHA-256")
            var index = 0
            var sent = 0L
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Не удалось открыть выбранный файл" }
                val buffer = ByteArray(CHUNK)
                while (true) {
                    if (id in cancelledSendIds) throw CancellationException("Передача отменена")
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    val part = buffer.copyOf(count)
                    digest.update(part)
                    val key = "$id:$index"
                    val ack = CompletableDeferred<Unit>()
                    acks[key] = ack
                    val packet = frame("chunk", JSONObject().put("id", id).put("index", index), part)
                    var confirmed = false
                    try {
                        repeat(5) {
                            if (!confirmed) {
                                if (id in cancelledSendIds) throw CancellationException("Передача отменена")
                                sendFrame(packet)
                                try {
                                    kotlinx.coroutines.withTimeout(3000) { ack.await() }
                                    confirmed = true
                                } catch (_: kotlinx.coroutines.TimeoutCancellationException) { }
                            }
                        }
                    } finally {
                        acks.remove(key)
                    }
                    if (id in cancelledSendIds) throw CancellationException("Передача отменена")
                    check(confirmed) { "Не получено подтверждение блока $index" }
                    sent += count
                    index++
                    onEvent(mapOf("type" to "send_progress", "id" to id, "name" to name, "size" to size, "done" to sent))
                }
            }
            if (id in cancelledSendIds) throw CancellationException("Передача отменена")
            val finish = JSONObject().put("id", id).put("sha256", digest.digest().joinToString("") { "%02x".format(it) }).put("chunks", index)
            sendFrame(frame("finish", finish))
            onEvent(mapOf("type" to "send_complete", "id" to id, "name" to name, "size" to size, "done" to size))
            id
        } catch (cancelled: CancellationException) {
            if (id in cancelledSendIds) {
                onEvent(mapOf("type" to "cancelled", "id" to id, "name" to name, "user_cancelled" to true))
                id
            } else throw cancelled
        } finally {
            activeSendIds.remove(id)
            cancelledSendIds.remove(id)
            acks.keys.filter { it.startsWith("$id:") }.forEach { key -> acks.remove(key)?.cancel() }
        }
    }

    /** Cancel either an Android-to-PC send or a PC-to-Android download. */
    suspend fun cancelTransfer(id: String) = withContext(Dispatchers.IO) {
        if (id.isBlank()) return@withContext
        if (id in activeSendIds) {
            cancelledSendIds.add(id)
            acks.entries.filter { it.key.startsWith("$id:") }.forEach { it.value.cancel() }
            sendFrame(frame("cancel", JSONObject().put("id", id)))
            return@withContext
        }
        cancelDownload(id)
    }

    suspend fun handleFrame(packet: ByteArray) = incomingFrameMutex.withLock {
        try {
            withContext(Dispatchers.IO) {
        require(packet.size >= 8 && packet.copyOfRange(0, 4).contentEquals(MAGIC)) { "Некорректный пакет files" }
        val headerSize = ByteBuffer.wrap(packet, 4, 4).order(ByteOrder.BIG_ENDIAN).int
        require(headerSize in 1..(56 * 1024) && packet.size >= 8 + headerSize) { "Некорректный заголовок files" }
        val header = JSONObject(String(packet, 8, headerSize, Charsets.UTF_8))
        val payload = packet.copyOfRange(8 + headerSize, packet.size)
        val type = header.getString("type")
        val id = header.optString("id")
        when (type) {
            "list_result" -> {
                val array = header.optJSONArray("entries") ?: org.json.JSONArray()
                val entries = ArrayList<Map<String, Any>>(array.length())
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    entries += mapOf(
                        "name" to item.optString("name"),
                        "path" to item.optString("path"),
                        "is_dir" to item.optBoolean("is_dir"),
                        "size" to item.optLong("size", 0L)
                    )
                }
                onEvent(mapOf(
                    "type" to "directory_listing",
                    "path" to header.optString("path"),
                    "parent" to header.optString("parent").takeIf { it.isNotBlank() && it != "null" }.orEmpty(),
                    "entries" to entries,
                    "offset" to header.optInt("offset", 0),
                    "next_offset" to header.optInt("next_offset", -1),
                    "truncated" to header.optBoolean("truncated")
                ))
            }
            "file_error" -> {
                val message = header.optString("message", "Не удалось передать файл")
                acks.filterKeys { it.startsWith("$id:") }.values.forEach {
                    it.completeExceptionally(IllegalStateException(message))
                }
                activeDownloadPathsById.remove(id)?.let { activeDownloadsByPath.remove(it, id) }
                onEvent(mapOf("type" to "error", "id" to id, "message" to message))
            }
            "cancelled" -> {
                activeDownloadPathsById.remove(id)?.let { activeDownloadsByPath.remove(it, id) }
                onEvent(mapOf("type" to "cancelled", "id" to id))
            }
            "list_error" -> onEvent(mapOf(
                "type" to "directory_error",
                "path" to header.optString("path"),
                "message" to header.optString("message", "Не удалось открыть папку")
            ))
            "ack" -> acks["$id:${header.optInt("index", -1)}"]?.complete(Unit)
            "start" -> {
                val name = header.getString("name").substringAfterLast('/').substringAfterLast('\\').take(240).ifBlank { "file" }
                val size = header.getLong("size")
                val offset = header.optLong("offset", 0L)
                val index = header.optInt("index", 0)
                val remotePath = header.optString("path")
                val sha256 = header.optString("sha256")
                val mtimeNs = header.optLong("mtime_ns", -1L)
                require(id.isNotBlank() && size in 0..MAX_SIZE && offset in 0..size) { "Некорректные параметры файла" }
                require(offset == size || offset % CHUNK == 0L) { "Неверная позиция возобновления" }
                require(index == ((offset + CHUNK - 1) / CHUNK).toInt()) { "Неверный номер блока возобновления" }
                val temp = File(partialDir, "$id.part")
                val meta = File(partialDir, "$id.json")
                incoming.remove(id)?.let { old ->
                    try { old.output.fd.sync() } catch (_: Throwable) { }
                    try { old.output.close() } catch (_: Throwable) { }
                }
                if (offset > 0) {
                    require(temp.isFile && temp.length() == offset && meta.isFile) { "Частичный файл не найден; повторите скачивание" }
                    val saved = JSONObject(meta.readText(Charsets.UTF_8))
                    require(
                        saved.optString("path") == remotePath &&
                        saved.optLong("size") == size &&
                        saved.optString("sha256") == sha256 &&
                        saved.optLong("mtime_ns", -1L) == mtimeNs &&
                        saved.optLong("done", -1L) == offset &&
                        saved.optInt("index", -1) == index
                    ) { "Исходный файл изменился или метаданные загрузки повреждены" }
                } else {
                    temp.delete()
                    meta.delete()
                }
                val output = RandomAccessFile(temp, "rw")
                output.setLength(offset)
                output.seek(offset)
                val state = Incoming(name, size, remotePath, sha256, mtimeNs, temp, meta, output, offset, index)
                incoming[id] = state
                saveMeta(state)
                onEvent(mapOf("type" to "receive_started", "id" to id, "name" to name, "size" to size, "done" to offset, "resuming" to (offset > 0)))
            }
            "chunk" -> {
                val state = requireNotNull(incoming[id]) { "Блок для неизвестной передачи $id" }
                val index = header.getInt("index")
                require(payload.isNotEmpty() && payload.size <= CHUNK) { "Неверный размер блока" }
                if (index < state.index) {
                    val position = index.toLong() * CHUNK
                    val expectedLength = minOf(CHUNK.toLong(), (state.size - position).coerceAtLeast(0L)).toInt()
                    require(index >= 0 && payload.size == expectedLength && position + payload.size <= state.done) {
                        "Повторный блок выходит за подтверждённый диапазон"
                    }
                    val previous = ByteArray(payload.size)
                    state.output.seek(position)
                    state.output.readFully(previous)
                    state.output.seek(state.done)
                    require(previous.contentEquals(payload)) { "Повторный блок отличается от уже принятого" }
                    sendFrame(frame("ack", JSONObject().put("id", id).put("index", index)))
                    return@withContext
                }
                require(index == state.index) { "Неверный номер блока $index; ожидался ${state.index}" }
                val expectedLength = minOf(CHUNK.toLong(), (state.size - state.done).coerceAtLeast(0L)).toInt()
                require(payload.size == expectedLength) { "Неверный размер блока: ${payload.size}, ожидался $expectedLength" }
                state.output.seek(state.done)
                state.output.write(payload)
                state.output.fd.sync()
                state.done += payload.size
                state.index++
                saveMeta(state)
                sendFrame(frame("ack", JSONObject().put("id", id).put("index", index)))
                onEvent(mapOf("type" to "receive_progress", "id" to id, "name" to state.name, "size" to state.size, "done" to state.done))
            }
            "finish" -> {
                val state = requireNotNull(incoming[id]) { "Завершение неизвестной передачи" }
                state.output.fd.sync()
                state.output.close()
                if (state.done != state.size || state.index != header.optInt("chunks", state.index) || hashFile(state.tempFile) != header.optString("sha256")) {
                    incoming.remove(id)
                    state.tempFile.delete()
                    state.metaFile.delete()
                    error("Размер или SHA-256 файла не совпадает")
                }
                publishDownloadedFile(state)
                incoming.remove(id)
                state.tempFile.delete()
                state.metaFile.delete()
                activeDownloadPathsById.remove(id)?.let { activeDownloadsByPath.remove(it, id) }
            }
            "cancel" -> {
                incoming.remove(id)?.let { state ->
                    try { state.output.close() } catch (_: Throwable) { }
                    state.tempFile.delete()
                    state.metaFile.delete()
                }
                File(partialDir, "$id.part").delete()
                File(partialDir, "$id.json").delete()
                activeDownloadPathsById.remove(id)?.let { activeDownloadsByPath.remove(it, id) }
                onEvent(mapOf("type" to "cancelled", "id" to id))
            }
            else -> error("Неизвестное сообщение файлового протокола: $type")
        }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val id = try {
                if (packet.size >= 8 && packet.copyOfRange(0, 4).contentEquals(MAGIC)) {
                    val length = ByteBuffer.wrap(packet, 4, 4).order(ByteOrder.BIG_ENDIAN).int
                    if (length in 1..(56 * 1024) && packet.size >= 8 + length)
                        JSONObject(String(packet, 8, length, Charsets.UTF_8)).optString("id")
                    else ""
                } else ""
            } catch (_: Throwable) { "" }
            if (id.isNotBlank()) {
                incoming.remove(id)?.let { state ->
                    try { state.output.fd.sync() } catch (_: Throwable) { }
                    try { saveMeta(state) } catch (_: Throwable) { }
                    try { state.output.close() } catch (_: Throwable) { }
                }
                activeDownloadPathsById.remove(id)?.let { activeDownloadsByPath.remove(it, id) }
                try { sendFrame(frame("cancel", JSONObject().put("id", id))) } catch (_: Throwable) { }
            }
            onEvent(mapOf("type" to "error", "id" to id, "message" to (error.message ?: "Ошибка файлового протокола")))
        }
    }

    private fun publishDownloadedFile(state: Incoming) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, state.name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/LazyPC")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= 29) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Files.getContentUri("external")
        val uri = requireNotNull(context.contentResolver.insert(collection, values)) { "Не удалось создать файл в Загрузках" }
        try {
            val output = requireNotNull(context.contentResolver.openOutputStream(uri, "w")) { "Не удалось открыть файл для записи" }
            state.tempFile.inputStream().use { input -> output.use { input.copyTo(it) } }
            if (Build.VERSION.SDK_INT >= 29) {
                val pending = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                context.contentResolver.update(uri, pending, null, null)
            }
            onEvent(mapOf("type" to "receive_complete", "id" to state.metaFile.name.removeSuffix(".json"), "name" to state.name, "uri" to uri.toString(), "size" to state.size, "done" to state.size))
        } catch (error: Throwable) {
            context.contentResolver.delete(uri, null, null)
            throw error
        }
    }

    /** Keep partial downloads on session close so the next request can resume them. */
    fun close() {
        incoming.values.forEach { state ->
            try {
                state.output.fd.sync()
                state.output.close()
                saveMeta(state)
            } catch (_: Throwable) { }
        }
        incoming.clear()
        acks.values.forEach { it.cancel() }
        acks.clear()
        activeDownloadsByPath.clear()
        activeDownloadPathsById.clear()
        activeSendIds.clear()
        cancelledSendIds.clear()
    }

    private fun queryName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
