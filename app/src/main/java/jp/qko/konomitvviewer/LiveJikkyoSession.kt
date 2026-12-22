package jp.qko.konomitvviewer

import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

/** All session state is confined to the caller's main-thread scope. */
internal class LiveJikkyoSession(
    private val scope: CoroutineScope,
    private val api: ApiClient,
    private val info: JikkyoResponse,
    private val programStart: Instant,
    private val authenticated: Boolean,
    private val onComment: (JikkyoComment) -> Unit,
    private val onPostingAvailable: (Boolean) -> Unit,
    private val onPostResult: (String?) -> Unit,
) {
    private var watch: WebSocket? = null
    private var comments: WebSocket? = null
    private var keepSeat: Job? = null
    private var postTimeout: Job? = null
    private var vposBase: Instant? = null
    private val niconico = info.nicolive_watch_session_url?.takeIf { authenticated }
    private var canPost = false
    private var session: Job? = null

    fun start() {
        val url = niconico ?: info.watch_session_url ?: return
        session = scope.launch {
            while (isActive) {
                val disconnected = CompletableDeferred<Unit>()
                watch = open(url, disconnected, { socket ->
                    send(socket, "startWatching", JSONObject().put("reconnect", false))
                }) { socket, message ->
                    handleWatch(socket, message, disconnected)
                }
                try {
                    disconnected.await()
                } finally {
                    disconnect()
                }
                delay(3_000)
            }
        }
    }

    fun close() {
        session?.cancel()
        disconnect()
    }

    private fun disconnect() {
        watch?.cancel()
        comments?.cancel()
        watch = null
        comments = null
        vposBase = null
        keepSeat?.cancel()
        keepSeat = null
        canPost = false
        onPostingAvailable(false)
        if (postTimeout != null) finishPost("コメント接続が切断されました。")
    }

    fun post(text: String) {
        val socket = watch ?: return
        if (!canPost || postTimeout != null || text.isBlank()) return
        val vpos = vposBase?.let { (Instant.now().toEpochMilli() - it.toEpochMilli()) / 10 } ?: 0
        if (!send(socket, "postComment", JSONObject().put("text", text)
                .put("color", "white").put("position", "naka").put("size", "medium")
                .put("vpos", vpos.coerceAtLeast(0)).put("isAnonymous", true))) {
            onPostResult("コメントを送信できませんでした。")
            return
        }
        postTimeout = scope.launch {
            delay(10_000)
            finishPost("コメント送信の結果を確認できませんでした。")
        }
    }

    private fun finishPost(error: String?) {
        postTimeout?.cancel()
        postTimeout = null
        onPostResult(error)
    }

    private fun open(
        url: String,
        disconnected: CompletableDeferred<Unit>,
        onOpen: (WebSocket) -> Unit,
        onMessage: (WebSocket, String) -> Unit,
    ): WebSocket? = try {
        api.jikkyoWebSocket(url, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                scope.launch { if (isCurrent(webSocket)) onOpen(webSocket) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                scope.launch { if (isCurrent(webSocket)) onMessage(webSocket, text) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                scope.launch { if (isCurrent(webSocket)) disconnected.complete(Unit) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                scope.launch { if (isCurrent(webSocket)) disconnected.complete(Unit) }
            }
        })
    } catch (_: IllegalArgumentException) {
        disconnected.complete(Unit)
        null
    }

    private fun isCurrent(socket: WebSocket) = socket === watch || socket === comments

    private fun handleWatch(socket: WebSocket, text: String, disconnected: CompletableDeferred<Unit>) {
        val message = runCatching { JSONObject(text) }.getOrNull() ?: return
        val data = message.optJSONObject("data") ?: JSONObject()
        when (message.optString("type")) {
            "ping" -> send(socket, "pong")
            "seat" -> {
                val seconds = data.optLong("keepIntervalSec").takeIf { it in 1..3600 } ?: return
                keepSeat?.cancel()
                keepSeat = scope.launch {
                    while (isActive) {
                        delay(seconds * 1000)
                        send(socket, "keepSeat")
                    }
                }
            }
            "room", "messageServer" -> {
                vposBase = parseInstant(data.optString("vposBaseTime"))
                canPost = niconico != null
                onPostingAvailable(canPost)
                val url = data.optJSONObject("messageServer")?.optString("uri")
                    ?.takeIf { it.isNotBlank() } ?: info.comment_session_url
                if (comments == null && url != null) {
                    val thread = data.optString("threadId")
                    val key = data.optString("yourPostKey").takeIf { it.isNotBlank() }
                        ?: data.optString("hashedUserId").takeIf { it.isNotBlank() }?.let { "nicolive:$it" }
                    comments = open(url, disconnected, { it.send(subscription(thread, key)) }) { _, body ->
                        receiveComments(body)
                    }
                }
            }
            "postCommentResult" -> if (postTimeout != null) finishPost(null)
            "error" -> {
                val code = data.optString("code")
                if (code in listOf("COMMENT_POST_NOT_ALLOWED", "INVALID_MESSAGE") && postTimeout != null) {
                    finishPost("コメントが拒否されました。")
                } else disconnected.complete(Unit)
            }
            "disconnect", "reconnect" -> disconnected.complete(Unit)
        }
    }

    private fun subscription(thread: String, key: String?): String {
        fun ping(content: String) = JSONObject().put("ping", JSONObject().put("content", content))
        val request = JSONObject().put("version", "20061206").put("thread", thread)
            .put("threadkey", key ?: JSONObject.NULL).put("user_id", "").put("res_from", -100)
        return JSONArray().put(ping("rs:0")).put(ping("ps:0"))
            .put(JSONObject().put("thread", request)).put(ping("pf:0")).put(ping("rf:0")).toString()
    }

    private fun receiveComments(body: String) {
        val messages = runCatching {
            if (body.trimStart().startsWith("[")) JSONArray(body) else JSONArray().put(JSONObject(body))
        }.getOrNull() ?: return
        for (index in 0 until messages.length()) {
            val chat = messages.optJSONObject(index)?.optJSONObject("chat") ?: continue
            val text = chat.optString("content").takeIf { it.isNotBlank() } ?: continue
            val date = chat.optDouble("date", System.currentTimeMillis() / 1000.0) +
                chat.optInt("date_usec") / 1_000_000.0
            val time = date - programStart.toEpochMilli() / 1000.0
            val commands = chat.optString("mail").split(' ')
            val type = when {
                "ue" in commands -> "top"
                "shita" in commands -> "bottom"
                else -> "right"
            }
            val size = commands.firstOrNull { it == "big" || it == "small" } ?: "medium"
            val color = commands.firstNotNullOfOrNull { colors[it] ?: it.takeIf(hexColor::matches) } ?: "#FFFFFF"
            onComment(JikkyoComment(time, type, size, color, chat.optString("user_id"), text))
        }
    }

    private fun send(socket: WebSocket, type: String, data: JSONObject? = null): Boolean =
        socket.send(JSONObject().put("type", type).apply { if (data != null) put("data", data) }.toString())

    private companion object {
        val hexColor = Regex("#[0-9a-fA-F]{6}")
        val colors = mapOf("white" to "#FFFFFF", "red" to "#FF0000", "pink" to "#FF8080",
            "orange" to "#FFC000", "yellow" to "#FFFF00", "green" to "#00FF00",
            "cyan" to "#00FFFF", "blue" to "#0000FF", "purple" to "#C000FF", "black" to "#000000")
    }
}
