package jp.qko.konomitvviewer

import java.text.Collator
import java.text.Normalizer
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Locale

internal enum class RecordingSort(val label: String, val order: String? = null) {
    NEWEST("新しい順", "desc"),
    OLDEST("古い順", "asc"),
    TITLE("番組名順"),
    STATION("局名順"),
    DURATION("長い順"),
}

internal data class RecordingSortKey(
    val id: Int,
    val title: String,
    val station: String?,
    val started: Instant?,
    val duration: Double,
    val series: String? = null,
    val serverStation: String? = null,
)

internal fun recordingStart(value: String): Instant? = try {
    OffsetDateTime.parse(value).toInstant()
} catch (_: DateTimeParseException) {
    null
}

internal fun recordingText(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

private val titleTags = Regex("""\[(?:字|新|終|再|デ|二|多|解|手|吹|生)\]""")
private val tokens = Regex("[0-9]+|[^0-9]+")

internal fun <T> sortRecordings(rows: List<T>, sort: RecordingSort, key: (T) -> RecordingSortKey): List<T> {
    val collator = Collator.getInstance(Locale.JAPANESE)
    fun parts(value: String) = tokens.findAll(titleTags.replace(recordingText(value), "").trim())
        .map { it.value }.toList()

    fun compareParts(a: List<String>, b: List<String>): Int {
        for (index in 0 until minOf(a.size, b.size)) {
            val left = a[index]
            val right = b[index]
            val compared = if (left.first() in '0'..'9' && right.first() in '0'..'9') {
                val leftNumber = left.trimStart('0')
                val rightNumber = right.trimStart('0')
                leftNumber.length.compareTo(rightNumber.length).takeIf { it != 0 }
                    ?: leftNumber.compareTo(rightNumber)
            } else if (left.first() in '0'..'9' || right.first() in '0'..'9') {
                if (left.first() in '0'..'9') -1 else 1
            } else collator.compare(left, right)
            if (compared != 0) return compared
        }
        return a.size.compareTo(b.size)
    }

    val dated = compareByDescending<RecordingSortKey> { it.started }.thenByDescending { it.id }
    return rows.map { row ->
        val data = key(row)
        val name = when (sort) {
            RecordingSort.TITLE -> parts(data.title)
            RecordingSort.STATION -> data.station?.takeIf { it.isNotBlank() }?.let(::parts)
            else -> null
        }
        Triple(row, data, name)
    }.sortedWith { a, b ->
        val primary = when (sort) {
            RecordingSort.TITLE, RecordingSort.STATION -> when {
                a.third == null -> if (b.third == null) 0 else 1
                b.third == null -> -1
                else -> compareParts(a.third!!, b.third!!)
            }
            RecordingSort.DURATION -> b.second.duration.compareTo(a.second.duration)
            RecordingSort.OLDEST -> compareValues(a.second.started, b.second.started)
            RecordingSort.NEWEST -> 0
        }
        if (primary != 0) primary else dated.compare(a.second, b.second)
    }.map { it.first }
}
