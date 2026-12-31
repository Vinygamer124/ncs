package com.vinny.ytdl

import android.app.*
import android.content.*
import android.os.*
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.compose.runtime.*
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import kotlin.concurrent.thread

object State {
    var busy by mutableStateOf(false)
    var progress by mutableStateOf(0f)
    var message by mutableStateOf("")
    @Volatile var cancelled = false

    @Synchronized fun init(c: Context) {
        YoutubeDL.getInstance().init(c)
        FFmpeg.getInstance().init(c)
        Aria2c.getInstance().init(c)
    }
}

class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val url = intent?.getStringExtra("url") ?: return START_NOT_STICKY
        val format = intent.getStringExtra("format") ?: "720"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("dl", "Tải xuống", NotificationManager.IMPORTANCE_LOW))
        fun note(p: Int) = Notification.Builder(this, "dl")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Đang tải").setProgress(100, p, false).setOnlyAlertOnce(true).build()
        startForeground(1, note(0))
        thread {
            val dir = File(cacheDir, "job").apply { deleteRecursively(); mkdirs() }
            try {
                State.init(applicationContext)
                val r = YoutubeDLRequest(url)
                r.addOption("--no-playlist")
                r.addOption("--downloader", "libaria2c.so")
                r.addOption("--external-downloader-args", "aria2c:\"-x 8 -s 8 -k 1M --summary-interval=1\"")
                r.addOption("--concurrent-fragments", "4")
                r.addOption("-o", "${dir.path}/%(title).80B.%(ext)s")
                when (format) {
                    "mp3" -> { r.addOption("-x"); r.addOption("--audio-format", "mp3"); r.addOption("--audio-quality", "0") }
                    "m4a" -> { r.addOption("-f", "ba[ext=m4a]/ba"); r.addOption("-x"); r.addOption("--audio-format", "m4a") }
                    else -> {
                        val h = if (format == "best") "" else "[height=$format]"
                        r.addOption("-f", "bv*$h+ba/b$h")
                        r.addOption("-S", "res,vcodec:h264,acodec:m4a")
                        r.addOption("--merge-output-format", "mp4")
                    }
                }
                if (State.cancelled) error("cancel")
                YoutubeDL.getInstance().execute(r, "job") { p, _, _ ->
                    if (p >= 0) { State.progress = p / 100f; State.message = "Đang tải ${p.toInt()}%"; nm.notify(1, note(p.toInt())) }
                }
                val files = dir.listFiles().orEmpty()
                if (files.isEmpty()) error("Không tạo được file")
                files.forEach(::save)
                State.message = "Xong! Đã lưu vào Download/YTDownloader"
            } catch (e: Exception) {
                State.message = if (State.cancelled) "Đã hủy" else "Lỗi: ${e.message?.takeLast(300)}"
            } finally {
                dir.deleteRecursively()
                State.busy = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun save(f: File) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, f.name)
            put(MediaStore.Downloads.MIME_TYPE, MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension) ?: "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/YTDownloader")
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Không lưu được")
        contentResolver.openOutputStream(uri)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
    }
}
