package jp.qko.konomitvviewer

import kotlinx.serialization.Serializable

@Serializable
data class CMSection(
    val start_time: Double,
    val end_time: Double,
)

@Serializable
data class ThumbnailInfo(
    val version: Int? = null,
    val tile: ThumbnailTileInfo? = null,
)

@Serializable
data class ThumbnailTileInfo(
    val format: String? = null,
    val image_width: Int,
    val image_height: Int,
    val tile_width: Int,
    val tile_height: Int,
    val total_tiles: Int,
    val column_count: Int,
    val row_count: Int,
    val interval_sec: Double,
)

@Serializable
data class RecordedVideoInfo(
    val id: Int,
    val status: String,
    val duration: Double,
    val file_size: Long? = null,
    val cm_sections: List<CMSection>? = null,
    val recording_start_time: String? = null,
    val recording_end_time: String? = null,
    val thumbnail_info: ThumbnailInfo? = null,
)

@Serializable
data class ChannelInfo(
    val id: String,
    val display_channel_id: String,
    val name: String,
    val type: String? = null,
    val channel_number: String? = null,
    val transport_stream_id: Int? = null,
)

@Serializable
data class RecordedProgram(
    val id: Int,
    val recorded_video: RecordedVideoInfo,
    val channel: ChannelInfo? = null,
    val title: String,
    val description: String? = null,
    val genres: List<ProgramGenre>? = null,
    val detail: Map<String, String>? = null,
    val is_partially_recorded: Boolean? = null,
    val start_time: String,
    val end_time: String,
    val duration: Double,
    val is_protected: Boolean? = null,
    val watched_ratio: Double? = null,
    val recording_start_margin: Double? = null,
    val network_id: Int? = null,
    val service_id: Int? = null,
    val event_id: Int? = null,
    val series_title: String? = null,
    val previous_episode_id: Int? = null,
    val next_episode_id: Int? = null,
)

@Serializable
data class RecordedProgramsResponse(
    val total: Int,
    val recorded_programs: List<RecordedProgram>,
)

@Serializable
data class TokenResponse(
    val access_token: String,
    val token_type: String,
)

@Serializable
data class UserInfo(
    val id: Int,
    val name: String,
    val is_admin: Boolean,
    val niconico_user_id: Int? = null,
    val niconico_user_name: String? = null,
    val niconico_user_premium: Boolean? = null,
)

@Serializable
data class LiveProgram(
    val title: String,
    val description: String? = null,
    val start_time: String,
    val end_time: String,
    val duration: Double? = null,
    val id: String? = null,
    val channel_id: String? = null,
    val network_id: Int? = null,
    val service_id: Int? = null,
    val event_id: Int? = null,
    val genres: List<ProgramGenre>? = null,
)

@Serializable
data class LiveChannel(
    val id: String,
    val display_channel_id: String,
    val name: String,
    val type: String,
    val channel_number: String? = null,
    val jikkyo_force: Int? = null,
    val viewer_count: Int? = null,
    val is_display: Boolean? = null,
    val is_watchable: Boolean? = null,
    val is_tuner_viewable: Boolean? = null,
    val network_id: Int? = null,
    val service_id: Int? = null,
    val transport_stream_id: Int? = null,
    val program_present: LiveProgram? = null,
    val program_following: LiveProgram? = null,
)

@Serializable
data class LiveChannelsResponse(
    val GR: List<LiveChannel>,
    val BS: List<LiveChannel>,
    val CS: List<LiveChannel>,
    val CATV: List<LiveChannel>,
    val SKY: List<LiveChannel>,
    val BS4K: List<LiveChannel>,
) {
    val channels: List<LiveChannel>
        get() = GR + BS + CS + CATV + SKY + BS4K
}

@Serializable
data class ProgramGenre(
    val major: String,
    val middle: String,
)

