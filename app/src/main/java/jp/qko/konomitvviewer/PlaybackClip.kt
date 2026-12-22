package jp.qko.konomitvviewer

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMuxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl

internal const val CLIP_MIME_TYPE = "video/mp4"

/** An MP4 written to the app cache. The recording on the server is only read. */
internal class ExportedClip(
    val range: ClipRange,
    val quality: String,
    val file: File,
    val reencoded: Boolean,
)

/**
 * Cuts [range] out of a recording into an MP4 file with Media3 Transformer.
 *
 * The first attempt copies the server's H.264/AAC samples into MP4 without re-encoding. Without
 * re-encoding a clip must begin on a key frame, so it can start slightly before [ClipRange.startMs].
 * If that attempt fails for a reason other than the network, or the key-frame start makes the clip
 * longer than [CLIP_MAX_MS] for any reader, the clip is exported again at the exact range with both tracks re-encoded.
 * A dedicated streaming session is kept alive while exporting so playback is not affected.
 */
@OptIn(UnstableApi::class)
internal suspend fun exportRecordingClip(
    context: Context,
    api: ApiClient,
    programId: Int,
    quality: String,
    range: ClipRange,
    onReencode: () -> Unit,
    onProgress: (Int) -> Unit,
): ExportedClip = withContext(Dispatchers.Main) {
    val file = File(clipDirectory(context), clipName())
    val session = UUID.randomUUID().toString()
    val url = api.recordingPlaylist(programId, quality, session)
    val calls = api.playbackCalls(url, live = false)
    coroutineScope {
        val keepAlive = launch {
            while (isActive) {
                try {
                    api.keepRecordingAlive(programId, quality, session)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // The export reports stream failures itself. Try again on the next tick.
                }
                delay(10_000)
            }
        }
        try {
            val copied = try {
                transform(context, url, calls, range, file, reencode = false, onProgress)
                    // The key-frame lead-in is hidden by an edit list, but some readers count it.
                    .takeIf { it.durationMs in 1..CLIP_MAX_MS && storedDurationMs(file) in 1..CLIP_MAX_MS }
            } catch (error: ExportException) {
                if (error.isNetworkFailure()) throw error
                Log.w(TAG, "Copying samples failed; re-encoding", error)
                null
            }
            val reencoded = copied == null || copied.videoConversionProcess != ExportResult.CONVERSION_PROCESS_TRANSMUXED
            if (copied == null) {
                file.delete()
                onReencode()
                transform(context, url, calls, range, file, reencode = true, onProgress)
            }
            if (!file.isFile || file.length() == 0L) throw IOException("Empty clip")
            ExportedClip(range, quality, file, reencoded)
        } catch (error: Throwable) {
            file.delete()
            throw error
        } finally {
            keepAlive.cancel()
            calls.close()
        }
    }
}

/** The duration Android reports for [file], or 0 when it cannot be read. */
private suspend fun storedDurationMs(file: File): Long = withContext(Dispatchers.IO) {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.absolutePath)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (_: Exception) {
        0L
    } finally {
        retriever.release()
    }
}

@OptIn(UnstableApi::class)
private fun ExportException.isNetworkFailure() = errorCode in 2000..2999

@OptIn(UnstableApi::class)
private suspend fun transform(
    context: Context,
    url: HttpUrl,
    calls: PlaybackCalls,
    range: ClipRange,
    output: File,
    reencode: Boolean,
    onProgress: (Int) -> Unit,
): ExportResult = coroutineScope {
    val item = MediaItem.Builder()
        .setUri(url.toString())
        .setMimeType(MimeTypes.APPLICATION_M3U8)
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(range.startMs)
                .setEndPositionMs(range.endMs)
                // Transformer only copies samples when the clip may begin on the preceding key frame.
                .setStartsAtKeyFrame(!reencode)
                .build()
        )
        .build()
    val assets = DefaultAssetLoaderFactory(
        context,
        DefaultDecoderFactory.Builder(context).setEnableDecoderFallback(true).build(),
        Clock.DEFAULT,
        // DefaultMediaSourceFactory applies the clipping configuration and picks HLS from the MIME type.
        DefaultMediaSourceFactory(calls.dataSourceFactory()),
        DataSourceBitmapLoader(context),
    )
    val encoders = DefaultEncoderFactory.Builder(context).setEnableFallback(true).build()
    val transformer = Transformer.Builder(context)
        .setLooper(Looper.getMainLooper())
        .setAssetLoaderFactory(assets)
        // The framework MediaMuxer aborts the process on some H.264 samples copied from MPEG-TS
        // (MPEG4Writer FORTIFY abort on a Black Shark / Android 15), so use Media3's own MP4 writer.
        .setMuxerFactory(InAppMuxer.Factory.Builder().build())
        .setEnsureFileStartsOnVideoFrameEnabled(true)
        .apply {
            if (reencode) {
                setEncoderFactory(ForcedEncoderFactory(encoders))
                setVideoMimeType(MimeTypes.VIDEO_H264)
                setAudioMimeType(MimeTypes.AUDIO_AAC)
            } else {
                setEncoderFactory(encoders)
            }
        }
        .build()
    val progress = launch {
        val holder = ProgressHolder()
        while (isActive) {
            if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
            delay(250)
        }
    }
    val result = try {
        suspendCancellableCoroutine { continuation ->
            transformer.addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (continuation.isActive) continuation.resume(exportResult)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    if (continuation.isActive) continuation.resumeWithException(exportException)
                }
            })
            continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { transformer.cancel() } }
            transformer.start(EditedMediaItem.Builder(item).build(), output.absolutePath)
        }
    } finally {
        progress.cancel()
    }
    Log.i(TAG, "Clip ${range.startMs}-${range.endMs} ms reencode=$reencode: ${result.durationMs} ms, " +
        "${result.fileSizeBytes} bytes, video=${result.videoConversionProcess} ${result.videoEncoderName}, " +
        "audio=${result.audioConversionProcess} ${result.audioEncoderName}")
    result
}

private const val TAG = "KonomiClip"

/** Makes Transformer decode and encode both tracks instead of copying samples. */
@OptIn(UnstableApi::class)
private class ForcedEncoderFactory(private val base: Codec.EncoderFactory) : Codec.EncoderFactory by base {
    override fun audioNeedsEncoding() = true
    override fun videoNeedsEncoding() = true
}

private fun clipDirectory(context: Context): File {
    val directory = File(context.cacheDir, "clips").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
    directory.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    return directory
}

private fun clipName() = "KonomiTV-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) +
    "-" + UUID.randomUUID().toString().take(8) + ".mp4"

internal fun clipUri(context: Context, clip: ExportedClip): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.captures", clip.file)

/** Copies the clip to Movies/KonomiTV so it appears in the gallery. */
internal fun saveClip(context: Context, clip: ExportedClip) {
    val name = clip.file.name
    if (Build.VERSION.SDK_INT < 29) {
        saveLegacyClip(context, clip.file, name)
        return
    }
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, name)
        put(MediaStore.Video.Media.MIME_TYPE, CLIP_MIME_TYPE)
        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/KonomiTV")
        put(MediaStore.Video.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("Could not create video")
    try {
        val output = resolver.openOutputStream(uri) ?: throw IOException("Could not open video")
        output.use { stream -> clip.file.inputStream().use { it.copyTo(stream) } }
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        if (resolver.update(uri, values, null, null) == 0) throw IOException("Could not publish video")
    } catch (error: Exception) {
        resolver.delete(uri, null, null)
        throw error
    }
}

@Suppress("DEPRECATION")
private fun saveLegacyClip(context: Context, source: File, name: String) {
    val movies = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
    val directory = File(movies, "KonomiTV").apply { mkdirs() }
    val file = File(directory, name)
    try {
        source.copyTo(file, overwrite = true)
    } catch (error: Exception) {
        file.delete()
        throw error
    }
    MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(CLIP_MIME_TYPE), null)
}
