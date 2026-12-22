package jp.qko.konomitvviewer

import android.content.Context
import android.widget.ImageView
import coil.dispose

internal const val TIMETABLE_LOGO_WIDTH = 96
internal const val TIMETABLE_LOGO_HEIGHT = 42

internal fun ChannelInfo.channelNumberLabel() = channelNumberLabel(channel_number)

internal fun channelNumberLabel(number: String?) =
    number?.takeIf { it.isNotBlank() }?.let { "Ch $it" }

internal fun timetableLogo(context: Context) = ImageView(context).apply {
    scaleType = ImageView.ScaleType.FIT_START
    importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO
    setImageResource(android.R.drawable.ic_menu_gallery)
}

internal fun ImageView.loadTimetableLogo(viewer: ViewerApplication, channel: ChannelInfo,
    widthPx: Int = context.dp(TIMETABLE_LOGO_WIDTH),
) {
    if (viewer.settings.baseURL == null || channel.display_channel_id.isBlank()) return
    val api = viewer.api
    loadCatalogImage(api.channelLogoUrl(channel.display_channel_id), api, viewer.catalogImages) {
        size(widthPx, context.dp(TIMETABLE_LOGO_HEIGHT))
    }
}

internal fun ImageView.clearTimetableLogo() {
    dispose()
    setImageDrawable(null)
}
