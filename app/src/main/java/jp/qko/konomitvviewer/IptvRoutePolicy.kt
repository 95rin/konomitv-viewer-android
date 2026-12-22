package jp.qko.konomitvviewer

internal enum class IptvRoute(val key: String) { DIRECT("direct"), RELAY("relay") }

internal object IptvRoutePolicy {
    enum class Playback { DIRECT, RELAY, UNCONFIGURED }

    fun configured(url: String, token: String) = url.isNotBlank() && token.isNotBlank()

    fun resolve(stored: String?, configured: Boolean) =
        IptvRoute.entries.firstOrNull { it.key == stored }
            ?: if (configured) IptvRoute.RELAY else IptvRoute.DIRECT

    fun playback(route: IptvRoute, configured: Boolean) = when {
        route == IptvRoute.DIRECT -> Playback.DIRECT
        configured -> Playback.RELAY
        else -> Playback.UNCONFIGURED
    }
}
