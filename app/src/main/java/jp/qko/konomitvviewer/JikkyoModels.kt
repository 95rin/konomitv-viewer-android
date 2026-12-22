package jp.qko.konomitvviewer

import kotlinx.serialization.Serializable

@Serializable
internal data class JikkyoComment(
    val time: Double,
    val type: String = "right",
    val size: String = "medium",
    val color: String = "#FFFFFF",
    val author: String = "",
    val text: String,
)

@Serializable
internal data class JikkyoResponse(
    val is_success: Boolean = true,
    val comments: List<JikkyoComment> = emptyList(),
    val detail: String = "",
    val watch_session_url: String? = null,
    val nicolive_watch_session_url: String? = null,
    val comment_session_url: String? = null,
)

@Serializable
internal data class NiconicoAuth(
    val authenticated: Boolean? = null,
    val authorization_url: String? = null,
)
