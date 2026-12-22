package jp.qko.konomitvviewer

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

class CaptureFileProvider : FileProvider()

private const val CAPTURE_MIME_TYPE = "image/png"

internal fun cacheCapture(context: Context, bitmap: Bitmap): Uri {
    val directory = File(context.cacheDir, "captures").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
    directory.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    val file = File(directory, captureName())
    try {
        file.outputStream().use { bitmap.writePng(it) }
        return FileProvider.getUriForFile(context, "${context.packageName}.captures", file)
    } catch (error: Exception) {
        file.delete()
        throw error
    }
}

internal fun captureChooser(uri: Uri, text: String, mimeType: String = CAPTURE_MIME_TYPE): Intent {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TEXT, text)
        clipData = ClipData.newRawUri("KonomiTV", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, null)
}

internal fun saveCapture(context: Context, bitmap: Bitmap) {
    val name = captureName()
    if (Build.VERSION.SDK_INT < 29) {
        saveLegacyCapture(context, bitmap, name)
        return
    }

    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, CAPTURE_MIME_TYPE)
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/KonomiTV")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("Could not create image")
    try {
        val output = resolver.openOutputStream(uri) ?: throw IOException("Could not open image")
        output.use { bitmap.writePng(it) }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        if (resolver.update(uri, values, null, null) == 0) throw IOException("Could not publish image")
    } catch (error: Exception) {
        resolver.delete(uri, null, null)
        throw error
    }
}

@Suppress("DEPRECATION")
private fun saveLegacyCapture(context: Context, bitmap: Bitmap, name: String) {
    val pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
    val directory = File(pictures, "KonomiTV").apply { mkdirs() }
    val file = File(directory, name)
    try {
        file.outputStream().use { bitmap.writePng(it) }
    } catch (error: Exception) {
        file.delete()
        throw error
    }
    MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(CAPTURE_MIME_TYPE), null)
}

private fun captureName() = "KonomiTV-${UUID.randomUUID()}.png"

private fun Bitmap.writePng(output: OutputStream) {
    if (!compress(Bitmap.CompressFormat.PNG, 100, output)) throw IOException("Could not encode PNG")
}
