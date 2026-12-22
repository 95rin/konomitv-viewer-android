package jp.qko.konomitvviewer

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Serializable
internal data class EpgProgram(
    val id: String,
    val title: String,
    val start_time: String,
    val end_time: String,
    val channel_id: String? = null,
    val description: String? = null,
    val detail: Map<String, String>? = null,
    val genres: List<ProgramGenre>? = null,
    val network_id: Int? = null,
    val service_id: Int? = null,
    val reservation: EpgReservation? = null,
)

@Serializable
internal data class EpgReservation(val id: Int, val status: String, val recording_availability: String)

@Serializable
internal data class EpgChannel(
    val channel: ChannelInfo,
    val programs: List<EpgProgram>,
    val subchannels: List<EpgChannel>? = null,
)

@Serializable
internal data class EpgRange(val earliest: String, val latest: String)

@Serializable
internal data class EpgResponse(val channels: List<EpgChannel>, val date_range: EpgRange)

@Serializable
internal data class SearchResponse(val programs: List<EpgProgram>)

@Serializable
internal data class ServiceRange(val network_id: Int, val transport_stream_id: Int, val service_id: Int)

@Serializable
internal data class ProgramSearch(
    val keyword: String,
    val service_ranges: List<ServiceRange>? = null,
    val is_enabled: Boolean = true,
    val exclude_keyword: String = "",
    val note: String = "",
    val is_title_only: Boolean = true,
    val is_case_sensitive: Boolean = false,
    val is_fuzzy_search_enabled: Boolean = false,
    val is_regex_search_enabled: Boolean = false,
    val is_exclude_genre_ranges: Boolean = false,
    val is_exclude_date_ranges: Boolean = false,
    val broadcast_type: String = "All",
    val duplicate_title_check_scope: String = "None",
    val duplicate_title_check_period_days: Int = 6,
)

@Serializable
internal data class RecordingFolder(
    val recording_folder_path: String,
    val recording_file_name_template: String? = null,
    val is_oneseg_separate_recording_folder: Boolean,
)

@Serializable
internal data class RecordSettings(
    val is_enabled: Boolean = true,
    val priority: Int = 2,
    val recording_folders: List<RecordingFolder> = emptyList(),
    val recording_start_margin: Int? = null,
    val recording_end_margin: Int? = null,
    val recording_mode: String = "SpecifiedService",
    val caption_recording_mode: String = "Default",
    val data_broadcasting_recording_mode: String = "Default",
    val post_recording_mode: String = "Default",
    val post_recording_bat_file_path: String? = null,
    val is_event_relay_follow_enabled: Boolean = true,
    val is_exact_recording_enabled: Boolean = false,
    val is_oneseg_separate_output_enabled: Boolean = false,
    val is_sequential_recording_in_single_file_enabled: Boolean = false,
    val forced_tuner_id: Int? = null,
) {
    fun summary(): String {
        val folders = recording_folders.joinToString { it.recording_folder_path }.ifEmpty { "サーバー既定" }
        return "優先度 $priority / $recording_mode\n保存先 $folders"
    }
}

@Serializable
internal data class Reservation(
    val id: Int,
    val channel: ChannelInfo,
    val program: EpgProgram,
    val is_recording_in_progress: Boolean,
    val recording_availability: String,
    val comment: String,
    val scheduled_recording_file_name: String,
    val estimated_recording_file_size: Long,
    val record_settings: RecordSettings,
) {
    val status: String get() = when {
        is_recording_in_progress -> "録画中"
        !record_settings.is_enabled -> "無効"
        recording_availability == "Partial" -> "一部のみ録画可能"
        recording_availability == "Unavailable" -> "競合により録画不可"
        else -> "予約済み"
    }
}

@Serializable internal data class ReservationsResponse(val reservations: List<Reservation>)
@Serializable internal data class Preset(val id: Int, val name: String, val record_settings: RecordSettings)
@Serializable internal data class PresetsResponse(val presets: List<Preset>)
@Serializable
internal data class ReservationAdd(
    val program_id: String,
    val record_settings: RecordSettings,
    val program: ReservationAddProgram? = null,
)

@Serializable
internal data class ReservationAddProgram(
    val id: String,
    val channel_id: String,
    val network_id: Int,
    val service_id: Int,
    val event_id: Int,
    val title: String,
    val start_time: String,
    val duration: Double,
) {
    companion object {
        fun from(program: LiveProgram): ReservationAddProgram? {
            return ReservationAddProgram(
                program.id ?: return null,
                program.channel_id ?: return null,
                program.network_id ?: return null,
                program.service_id ?: return null,
                program.event_id ?: return null,
                program.title,
                program.start_time,
                program.duration ?: return null,
            )
        }
    }
}
@Serializable internal data class ReservationUpdate(val record_settings: RecordSettings)
@Serializable internal data class ExistingSearch(val keyword: String, val is_enabled: Boolean, val service_ranges: List<ServiceRange>? = null)
@Serializable internal data class ReservationCondition(
    val id: Int,
    val reservation_count: Int,
    val program_search_condition: ExistingSearch,
    val record_settings: RecordSettings,
)
@Serializable internal data class ConditionsResponse(val reservation_conditions: List<ReservationCondition>)
@Serializable internal data class ConditionAdd(val program_search_condition: ProgramSearch, val record_settings: RecordSettings)

@Serializable internal data class ServerSettings(val general: General) {
    @Serializable data class General(val backend: String)
}

@Serializable internal data class TrashResponse(val retention_days: Int, val items: List<TrashItem>)
@Serializable internal data class TrashItem(val program: RecordedProgram, val trashed_at: String, val purge_at: String)
@Serializable internal data class DeletePreview(val enabled: Boolean, val confirmation_token: String, val plan: Plan? = null) {
    @Serializable data class Plan(val video_id: Int, val epgstation_id: Int, val title: String)
}
@Serializable internal data class Protection(
    val enabled: Boolean? = null,
    val epgstation_id: Int? = null,
    val is_protected: Boolean? = null,
)

internal val broadcastZone: ZoneId = ZoneId.of("Asia/Tokyo")
internal fun parseInstant(value: String): Instant? =
    runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()

internal fun broadcastDay(at: Instant = Instant.now()): ZonedDateTime =
    at.atZone(broadcastZone).minusHours(4).toLocalDate().atStartOfDay(broadcastZone).plusHours(4)

internal fun broadcastTime(value: String, extended: Boolean = false, date: Boolean = false): String {
    return broadcastTime(parseInstant(value) ?: return value, extended, date)
}

internal fun broadcastTime(at: Instant, extended: Boolean, date: Boolean = false): String {
    val time = at.atZone(broadcastZone)
    val displayDate = if (extended && time.hour < 4) time.toLocalDate().minusDays(1) else time.toLocalDate()
    val hour = if (extended && time.hour < 4) time.hour + 24 else time.hour
    val prefix = if (date) displayDate.format(DateTimeFormatter.ofPattern("M/d (E) ", Locale.JAPAN)) else ""
    return prefix + String.format(Locale.JAPAN, "%02d:%02d", hour, time.minute)
}

internal val timetableGenreDefaults = linkedMapOf(
    "ニュース・報道" to "White", "情報・ワイドショー" to "White",
    "ドキュメンタリー・教養" to "Blue", "スポーツ" to "Cyan", "ドラマ" to "Pink",
    "アニメ・特撮" to "Yellow", "バラエティ" to "Lime", "音楽" to "Orange", "映画" to "Brown",
    "劇場・公演" to "Ochre", "趣味・教育" to "Teal", "福祉" to "White", "その他" to "White",
)

internal data class GenreColor(val label: String, val tint: Int)

internal val timetableGenreColors = linkedMapOf(
    "White" to GenreColor("白", 0xffffffff.toInt()),
    "Pink" to GenreColor("ピンク", 0xfff50094.toInt()),
    "Red" to GenreColor("赤", 0xffe1512d.toInt()),
    "Orange" to GenreColor("オレンジ", 0xffff9800.toInt()),
    "Yellow" to GenreColor("黄色", 0xffffeb3b.toInt()),
    "Lime" to GenreColor("黄緑", 0xff8bc34a.toInt()),
    "Teal" to GenreColor("青緑", 0xff009688.toInt()),
    "Cyan" to GenreColor("水色", 0xff03a9f4.toInt()),
    "Blue" to GenreColor("青", 0xff4e7ac1.toInt()),
    "Ochre" to GenreColor("黄土色", 0xffc59a2f.toInt()),
    "Brown" to GenreColor("茶色", 0xffa3421f.toInt()),
)

internal fun timetableGenreColor(genre: String, settings: kotlinx.serialization.json.JsonObject): String {
    val normalized = genre.replace('/', '・')
    val colors = settings["timetable_genre_colors"] as? kotlinx.serialization.json.JsonObject
    return sequenceOf(genre, normalized, normalized.replace('・', '/'))
        .mapNotNull { colors?.string(it) }.firstOrNull { it in timetableGenreColors }
        ?: timetableGenreDefaults[normalized] ?: "White"
}
