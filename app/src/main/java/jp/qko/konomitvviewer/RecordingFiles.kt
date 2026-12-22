package jp.qko.konomitvviewer

import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable internal data class Folder(val name: String, val file_count: Int = 0, val builtin: Boolean = false) {
    val label get() = name.ifEmpty { "未分類" }
    val editable get() = name.isNotEmpty() && !builtin
}
@Serializable internal data class RecordingFile(val file: String, val folder: String, val size: Long, val start: String?)
@Serializable private data class Folders(val folders: List<Folder>, val cm_folder: String = "CMカット済み")
@Serializable private data class FilesResponse(val recordings: List<RecordingFile>)
@Serializable internal data class MoveResult(val file: String, val ok: Boolean, val error: String? = null)
@Serializable private data class Moves(val results: List<MoveResult>)

internal class RecordingFiles(val folders: List<Folder>, files: List<RecordingFile>) {
    // The move endpoint accepts only basenames. Duplicate names cannot be addressed safely.
    private val counts = files.groupingBy { it.file }.eachCount()
    private val byMinute = files.mapNotNull { f ->
        f.start?.let(::recordingStart)?.let { it to f }
    }.groupBy { it.first.epochSecond / 60 }

    fun match(item: RecordedProgram): RecordingFile? {
        val start = recordingStart(item.start_time) ?: return null
        val minute = start.epochSecond / 60
        var candidates = (minute - 2..minute + 2).flatMap { byMinute[it].orEmpty() }
            .filter { it.first >= start.minusSeconds(120) && it.first <= start.plusSeconds(120) }
            .map { it.second }
        item.recorded_video.file_size?.takeIf { it > 0 }?.let { size ->
            candidates = candidates.filter { it.size == size }
        }
        if (candidates.size > 1) {
            val title = recordingText(item.title).trim()
            candidates = candidates.filter { title.isNotEmpty() && title in recordingText(it.file) }
        }
        return candidates.singleOrNull()?.takeIf { counts[it.file] == 1 }
    }
}

internal fun sizeSummary(items: List<RecordedProgram>): String {
    val sizes = items.mapNotNull { it.recorded_video.file_size?.takeIf { n -> n >= 0 } }
    val unknown = items.size - sizes.size
    if (sizes.isEmpty()) return "合計サイズ不明（$unknown 件）"
    var value = sizes.sumOf { it.toDouble() }
    val units = listOf("B", "KiB", "MiB", "GiB", "TiB", "PiB", "EiB")
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    val number = if (unit == 0) value.toLong().toString() else String.format(Locale.ROOT, "%.2f", value)
    return "合計 $number ${units[unit]}" + if (unknown == 0) "" else "（ほか $unknown 件はサイズ不明）"
}

internal fun Exception.recordingReason() = (this as? ApiError.BadStatus)?.detail ?: message ?: "通信エラー"

internal data class BatchResult(val total: Int, val errors: List<String>) {
    fun summary(action: String) = (listOf("$action ${total - errors.size} 件／失敗 ${errors.size} 件") + errors).joinToString("\n")
}

internal suspend fun deleteRecordings(items: List<RecordedProgram>, delete: suspend (Int) -> Unit): BatchResult {
    val errors = mutableListOf<String>()
    for (item in items) {
        try {
            delete(item.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errors += "${item.title} (#${item.id})　${e.recordingReason()}"
        }
    }
    return BatchResult(items.size, errors)
}

internal fun moveResults(names: List<String>, results: List<MoveResult>): BatchResult {
    val byName = results.groupBy { it.file }
    return BatchResult(names.size, names.mapNotNull { name ->
        val result = byName[name]?.singleOrNull()
        if (result?.ok == true) null else "$name　${result?.error ?: "移動を確認できませんでした"}"
    })
}

internal class FolderClient(private val settings: SettingsStore, private val api: ApiClient) {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun request(path: String, body: JsonObject? = null): String {
        val url = HttpUrl.Builder().scheme("http").host(settings.baseURL?.host ?: throw ApiError.NotConfigured)
            .port(settings.cmPort).addPathSegments(path).build()
        val request = Request.Builder().url(url)
        if (body != null) request.post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        return withTimeoutOrNull(6000) { api.fetchBytes(request.build()).decodeToString() }
            ?: throw ApiError.Message("ヘルパーが応答しません")
    }

    suspend fun load() = withContext(Dispatchers.Default) {
        val data = json.decodeFromString<Folders>(request("folders"))
        val files = json.decodeFromString<FilesResponse>(request("recordings"))
        val folders = (data.folders + Folder("") + Folder(data.cm_folder)).distinctBy { it.name }
            .map { if (it.name == data.cm_folder) it.copy(builtin = true) else it }
        RecordingFiles(folders, files.recordings)
    }

    suspend fun create(name: String) = request("folders/create", buildJsonObject { put("name", name) })
    suspend fun rename(from: String, to: String) = request("folders/rename", buildJsonObject {
        put("from", from)
        put("to", to)
    })
    suspend fun delete(name: String) = request("folders/delete", buildJsonObject { put("name", name) })
    suspend fun move(names: List<String>, to: String): BatchResult {
        val response = request("move", buildJsonObject {
            putJsonArray("files") { names.forEach { add(it) } }
            put("to", to)
        })
        return moveResults(names, json.decodeFromString<Moves>(response).results)
    }
}
