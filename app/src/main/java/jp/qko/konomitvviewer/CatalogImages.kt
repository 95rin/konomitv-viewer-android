package jp.qko.konomitvviewer

import android.widget.ImageView
import coil.ImageLoader
import coil.load
import coil.request.ImageRequest
import okhttp3.HttpUrl
import okio.ByteString.Companion.encodeUtf8

internal fun ImageView.loadCatalogImage(
    url: HttpUrl,
    api: ApiClient,
    imageLoader: ImageLoader,
    configure: ImageRequest.Builder.() -> Unit = {},
) {
    val headers = api.catalogImageHeaders(url)
    val source = url.toString()
    // Keep cached images for separate credentials isolated even when the URL matches.
    val key = if (headers.size == 0) source else {
        val credentialHash = headers.joinToString("\n") { (name, value) -> "$name: $value" }
            .encodeUtf8().sha256().hex()
        "$source#$credentialHash"
    }
    load(source, imageLoader) {
        configure()
        headers(headers)
        memoryCacheKey(key)
        diskCacheKey(key)
        placeholder(android.R.drawable.ic_menu_gallery)
        error(android.R.drawable.ic_menu_gallery)
    }
}
