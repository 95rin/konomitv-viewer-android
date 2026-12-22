package jp.qko.konomitvviewer

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class IptvChannel(val id: String, val logo: String?, val name: String, val stream: String)

internal object IptvPlaylist {
    const val USER_AGENT = "Mozilla/5.0"
    val client = OkHttpClient()
    private val attribute = Regex("""\s(tvg-id|tvg-logo|group-title)="([^"]*)"""")

    class Result(val groups: Map<String, List<IptvChannel>>, val guide: String?)

    private val guideAttribute = Regex("""\s(?:url-tvg|x-tvg-url)\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)

    fun fetch(url: String): Result {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        return client.newCall(request).execute().use { response ->
            check(response.isSuccessful)
            var guide: String? = null
            val groups = requireNotNull(response.body).charStream().useLines { lines ->
                parse(lines.onEach { raw ->
                    val line = raw.trim().removePrefix("\uFEFF")
                    if (line.startsWith("#EXTM3U")) {
                        guideAttribute.find(line)?.let { guide = response.request.url.resolve(it.groupValues[1])?.toString() }
                    }
                })
            }
            Result(groups, guide)
        }
    }

    fun parse(lines: Sequence<String>): Map<String, List<IptvChannel>> {
        val groups = linkedMapOf<String, MutableList<IptvChannel>>()
        var pending: String? = null
        for (raw in lines) {
            val line = raw.trim().removePrefix("\uFEFF")
            if (line.startsWith("#EXTINF:")) {
                pending = line
                continue
            }
            if (line.isEmpty() || line.startsWith('#')) continue
            val info = pending ?: continue
            pending = null
            val name = info.substringAfterLast(',', "").trim()
            if (name.isEmpty() || line.toHttpUrlOrNull() == null) continue
            val attrs = attribute.findAll(info.substringBeforeLast(',')).associate {
                it.groupValues[1] to it.groupValues[2]
            }
            val group = attrs["group-title"]?.takeIf { it.isNotBlank() } ?: continue
            if (group.contains("NSFW", ignoreCase = true)) continue
            val logo = attrs["tvg-logo"]?.takeIf { it.toHttpUrlOrNull() != null }
            groups.getOrPut(group) { mutableListOf() }.add(IptvChannel(attrs["tvg-id"].orEmpty(), logo, name, line))
        }
        return groups.entries.sortedByDescending { it.key == "Kansai | EU 01" }.associate { it.key to it.value }
    }
}
