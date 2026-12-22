package jp.qko.konomitvviewer

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

internal class AppUpdate(
    private val activity: MainActivity,
    httpClient: OkHttpClient,
    permissionPending: Boolean,
) {
    // GitHub serves release assets through HTTPS redirects.
    private val client = httpClient.newBuilder()
        .followRedirects(true)
        .followSslRedirects(false)
        .build()
    private val downloadClient = client.newBuilder()
        .callTimeout(0, TimeUnit.SECONDS)
        .build()
    private val apk = File(activity.cacheDir, "updates/$APK_NAME")
    private var operation: Job? = null
    private var manualCheck = false
    var permissionPending = permissionPending
        private set

    private val permissionSettings = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (this.permissionPending) {
            this.permissionPending = false
            if (activity.packageManager.canRequestPackageInstalls()) install()
            else showPermissionDialog()
        }
    }

    fun check(manual: Boolean) {
        if (permissionPending) return
        if (operation?.isActive == true) {
            if (manual) {
                manualCheck = true
                toast("アップデート処理中です。")
            }
            return
        }
        manualCheck = manual
        operation = activity.lifecycleScope.launch {
            try {
                val release = withContext(Dispatchers.IO) { latestRelease() }
                if (release != null) {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("新しいバージョン ${release.tag} があります")
                        .setMessage(release.notes.ifBlank { "リリースノートはありません。" })
                        .setPositiveButton("更新する") { _, _ -> download(release) }
                        .setNegativeButton("あとで", null)
                        .showWithRemoteFocus()
                } else if (manualCheck) {
                    toast("お使いのバージョンは最新です。")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (manualCheck) toast("アップデートを確認できませんでした。")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun latestRelease(): Release? {
        val current = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty()
        val request = request(RELEASE_URL.toHttpUrl())
            .header("Accept", "application/vnd.github+json")
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val json = JSONObject(response.body?.string().orEmpty())
            val tag = json.getString("tag_name")
            if (!tag.startsWith("v") || !isNewerVersion(tag.removePrefix("v"), current)) {
                return@use null
            }
            val assets = json.getJSONArray("assets")
            val asset = (0 until assets.length()).asSequence()
                .map(assets::getJSONObject)
                .firstOrNull { it.optString("name") == APK_NAME }
                ?: throw IOException("Missing release APK")
            val url = asset.getString("browser_download_url").toHttpUrl()
            if (!url.isHttps || url.host != "github.com" ||
                !url.encodedPath.startsWith("/95rin/konomitv-viewer-android/releases/download/") ||
                url.pathSegments.last() != APK_NAME
            ) throw IOException("Invalid release APK URL")
            Release(tag, if (json.isNull("body")) "" else json.optString("body"), url)
        }
    }

    private fun download(release: Release) {
        if (operation?.isActive == true || permissionPending) return
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("アップデートをダウンロード中")
            .setMessage("ダウンロードを開始しています。")
            .setView(bar)
            .setCancelable(false)
            .showWithRemoteFocus()
        operation = activity.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    apk.parentFile?.mkdirs()
                    val partial = File.createTempFile("update-", ".part", activity.cacheDir)
                    try {
                        downloadClient.newCall(request(release.url).build()).execute().use { response ->
                            val body = response.body
                            if (!response.isSuccessful || body == null) throw IOException("HTTP ${response.code}")
                            val total = body.contentLength()
                            var bytes = 0L
                            var lastUpdate = 0L
                            partial.outputStream().buffered().use { output ->
                                val input = body.byteStream()
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    ensureActive()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                    bytes += count
                                    val now = SystemClock.elapsedRealtime()
                                    if (now - lastUpdate >= 150) {
                                        lastUpdate = now
                                        val percent = if (total > 0) (bytes * 100 / total).toInt() else null
                                        withContext(Dispatchers.Main) {
                                            bar.isIndeterminate = percent == null
                                            if (percent != null) bar.progress = percent
                                            dialog.setMessage(percent?.let { "$it%" } ?: "${bytes / 1024} KiB")
                                        }
                                    }
                                }
                            }
                            if (bytes == 0L || (total >= 0 && bytes != total)) {
                                throw IOException("Incomplete release APK")
                            }
                        }
                        ensureActive()
                        if (!partial.renameTo(apk)) throw IOException("Failed to save release APK")
                    } finally {
                        partial.delete()
                    }
                }
                if (activity.packageManager.canRequestPackageInstalls()) install()
                else showPermissionDialog()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast("アップデートをダウンロードできませんでした。")
            } finally {
                dialog.dismiss()
            }
        }
    }

    private fun showPermissionDialog() {
        MaterialAlertDialogBuilder(activity)
            .setTitle("インストールの許可")
            .setMessage("設定で「この提供元のアプリを許可」を有効にしてください。アプリに戻るとインストールを再試行します。")
            .setPositiveButton("設定を開く") { _, _ ->
                try {
                    permissionPending = true
                    permissionSettings.launch(Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", activity.packageName, null),
                    ))
                } catch (_: RuntimeException) {
                    permissionPending = false
                    toast("インストール許可の設定画面を開けませんでした。")
                }
            }
            .setNegativeButton("あとで", null)
            .showWithRemoteFocus()
    }

    private fun install() {
        if (!apk.isFile) {
            toast("APK が見つかりません。もう一度アップデートを確認してください。")
            return
        }
        try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", apk)
            activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (_: RuntimeException) {
            toast("システムのインストーラを開けませんでした。")
        }
    }

    private fun request(url: HttpUrl): Request.Builder =
        Request.Builder().url(url).header("User-Agent", "KonomiTV-Viewer-Android")

    private fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()

    private data class Release(val tag: String, val notes: String, val url: HttpUrl)

    private companion object {
        const val APK_NAME = "konomitv-viewer-android.apk"
        const val RELEASE_URL = "https://api.github.com/repos/95rin/konomitv-viewer-android/releases/latest"
    }
}

private val versionPattern = Regex("[0-9]+(?:\\.[0-9]+)*")

internal fun isNewerVersion(candidate: String, current: String): Boolean {
    require(versionPattern.matches(candidate) && versionPattern.matches(current))
    val latest = candidate.split('.').map(String::toBigInteger)
    val installed = current.split('.').map(String::toBigInteger)
    for (index in 0 until maxOf(latest.size, installed.size)) {
        val comparison = latest.getOrElse(index) { java.math.BigInteger.ZERO }
            .compareTo(installed.getOrElse(index) { java.math.BigInteger.ZERO })
        if (comparison != 0) return comparison > 0
    }
    return false
}
