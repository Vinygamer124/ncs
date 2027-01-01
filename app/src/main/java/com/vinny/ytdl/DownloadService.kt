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
        val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ytdl:download")
        wake.acquire(6 * 60 * 60 * 1000L)
        thread {
            val dir = File(cacheDir, "job").apply { deleteRecursively(); mkdirs() }
            try {
                State.init(applicationContext)
                var failed = 0
                var total = 1
                if (format == "img") {
                    gallery(url, dir)
                    saveAll(dir)
                } else if (intent.getBooleanExtra("playlist", false)) {
                    State.message = "Đang tải danh sách playlist..."
                    val list = YoutubeDLRequest(url)
                    list.addOption("--yes-playlist")
                    list.addOption("--flat-playlist")
                    list.addOption("--ignore-errors")
                    list.addOption("--print", "url")
                    val links = YoutubeDL.getInstance().execute(list, "job", null).out.lines()
                        .map { it.trim() }.filter { it.startsWith("http") }
                    if (links.isEmpty()) error("Playlist trống hoặc không đọc được")
                    total = links.size
                    var lastError: Exception? = null
                    // tải và lưu từng video, video lỗi thì bỏ qua
                    for ((i, link) in links.withIndex()) {
                        if (State.cancelled) error("cancel")
                        dir.deleteRecursively(); dir.mkdirs()
                        try {
                            download(link, format, dir, "%03d - ".format(i + 1), true, "Đang tải ${i + 1}/$total", nm, ::note)
                            saveAll(dir)
                        } catch (e: Exception) {
                            if (State.cancelled) error("cancel")
                            failed++; lastError = e
                        }
                    }
                    if (failed == total) throw lastError!!
                } else {
                    download(url, format, dir, "", false, "Đang tải", nm, ::note)
                    saveAll(dir)
                }
                State.message = if (total > 1) "Xong! Đã lưu ${total - failed}/$total video vào Download/YTDownloader"
                    else "Xong! Đã lưu vào Download/YTDownloader"
            } catch (e: Exception) {
                State.message = if (State.cancelled) "Đã hủy" else "Lỗi: ${e.message?.takeLast(300)}"
            } finally {
                dir.deleteRecursively()
                if (wake.isHeld) wake.release()
                State.busy = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun download(url: String, format: String, dir: File, prefix: String, playlist: Boolean,
                         label: String, nm: NotificationManager, note: (Int) -> Notification) {
        State.progress = 0f
        State.message = label
        val r = YoutubeDLRequest(url)
        r.addOption("--no-playlist")
        r.addOption("--downloader", "libaria2c.so")
        r.addOption("--external-downloader-args", "aria2c:\"-x 8 -s 8 -k 1M --summary-interval=1\"")
        r.addOption("--concurrent-fragments", "4")
        r.addOption("-o", "${dir.path}/$prefix%(title).80B.%(ext)s")
        when (format) {
            "mp3" -> { r.addOption("-x"); r.addOption("--audio-format", "mp3"); r.addOption("--audio-quality", "0") }
            "m4a" -> { r.addOption("-f", "ba[ext=m4a]/ba"); r.addOption("-x"); r.addOption("--audio-format", "m4a") }
            else -> {
                // playlist: video không có đúng độ phân giải thì lấy mức thấp hơn gần nhất
                val f = when {
                    format == "best" -> "bv*+ba/b"
                    playlist -> "bv*[height<=$format]+ba/b[height<=$format]/bv*+ba/b"
                    else -> "bv*[height=$format]+ba/b[height=$format]"
                }
                r.addOption("-f", f)
                r.addOption("-S", "res,vcodec:h264,acodec:m4a")
                r.addOption("--merge-output-format", "mp4")
            }
        }
        if (State.cancelled) error("cancel")
        YoutubeDL.getInstance().execute(r, "job") { p, _, _ ->
            if (p >= 0) { State.progress = p / 100f; State.message = "$label: ${p.toInt()}%"; nm.notify(1, note(p.toInt())) }
        }
    }

    private fun saveAll(dir: File) {
        val files = dir.walk().filter { it.isFile }.toList()
        if (files.isEmpty()) error("Không tạo được file")
        files.forEach(::save)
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
