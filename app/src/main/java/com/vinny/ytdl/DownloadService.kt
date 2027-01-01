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
    @Volatile var gallery: java.lang.Process? = null

    fun galleryProcess(c: Context, vararg args: String): java.lang.Process {
        val zip = File(c.filesDir, "gallery.zip")
        c.assets.open("gallery.zip").use { i -> zip.outputStream().use { i.copyTo(it) } }
        // dùng lại Python đi kèm youtubedl-android
        val usr = File(c.noBackupFilesDir, "youtubedl-android/packages/python/usr")
        val pb = ProcessBuilder(listOf(File(c.applicationInfo.nativeLibraryDir, "libpython.so").path, "-m", "gallery_dl") + args)
            .redirectErrorStream(true)
        pb.environment().apply {
            put("LD_LIBRARY_PATH", "${usr.path}/lib")
            put("PYTHONHOME", usr.path)
            put("PYTHONPATH", zip.path)
            put("SSL_CERT_FILE", "${usr.path}/etc/tls/cert.pem")
            put("HOME", c.cacheDir.path)
            put("TMPDIR", File(c.cacheDir, "tmp").apply { mkdirs() }.path)
        }
        return pb.start()
    }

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
                if (format == "img") gallery(url, dir) else {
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
                }
                if (State.cancelled) error("cancel")
                val files = dir.walk().filter { it.isFile }.toList()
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

    private fun gallery(url: String, dir: File) {
        State.message = "Đang tải ảnh..."
        val p = State.galleryProcess(this, "-D", dir.path, url)
        State.gallery = p
        val log = StringBuilder()
        p.inputStream.bufferedReader().forEachLine { log.appendLine(it) }
        val code = p.waitFor()
        State.gallery = null
        if (code != 0 && dir.walk().none { it.isFile }) error(log.toString())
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
