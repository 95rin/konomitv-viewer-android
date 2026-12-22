package jp.qko.konomitvviewer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class IptvQuality(val key: String, val width: Int, val height: Int, val bitrate: Int) {
    AUTO("auto", Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE),
    ORIGINAL("original", Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE),
    FULL_HD("1080", 1920, 1080, 3_800_000),
    HD("720", 1280, 720, 1_800_000),
    SD("480", 854, 480, 1_000_000),
    LOW("360", 640, 360, 650_000);

    fun next() = entries[(ordinal + 1) % entries.size]
    fun effective(cellular: Boolean) = if (cellular && this != ORIGINAL && height > SD.height) SD else this
}

internal class IptvRelay(base: String, private val token: String) {
    private val origin = base.toHttpUrl().let {
        HttpUrl.Builder().scheme(it.scheme).host(it.host).port(8932).build()
    }

    class Failure(val displayText: String) : Exception()

    fun lookup(stream: String, original: Boolean = false): Request = Request.Builder()
        .url(origin.newBuilder().addPathSegments("api/live/master").addQueryParameter("stream", stream)
            .apply { if (original) addQueryParameter("mode", "original") }.build())
        .header("Authorization", "Bearer $token").build()

    fun playable(path: String): HttpUrl {
        require(path.matches(Regex("/hls/[^/?#\\\\]+/master\\.m3u8")))
        return origin.newBuilder().encodedPath(path).addQueryParameter("token", token).build()
    }

    suspend fun master(stream: String, original: Boolean = false): HttpUrl = withContext(Dispatchers.IO) {
        val client = IptvPlaylist.client.newBuilder().followRedirects(false)
            .readTimeout(45, TimeUnit.SECONDS).build()
        client.newCall(lookup(stream, original)).execute().use { response ->
            when (response.code) {
                200 -> playable(JSONObject(requireNotNull(response.body).string()).getString("master"))
                401 -> throw Failure("サーバーの認証に失敗しました。")
                400 -> throw Failure("チャンネル情報が正しくありません。")
                502 -> throw Failure(if (original) "映像の中継を開始できませんでした。" else "映像の変換を開始できませんでした。")
                else -> throw Failure("中継サーバーに接続できません。")
            }
        }
    }
}
