package jp.qko.konomitvviewer

import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger

private val requests = AtomicInteger()
internal fun startup(event: String) {
    val count = if (event == "channels_request") requests.incrementAndGet() else requests.get()
    Log.i("KonomiStartup", "$event elapsed_ms=${SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()} requests=$count")
}
internal fun epgLog(event: String) {
    Log.i("KonomiEpg", "$event uptime_ms=${SystemClock.uptimeMillis()}")
}
