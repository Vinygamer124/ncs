package com.vinny.ytdl

import android.content.ContentValues
import android.content.Intent
import android.provider.MediaStore
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.net.URL
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private var url by mutableStateOf("")
    private var heights by mutableStateOf(listOf<Int>())
    private var heightsUrl by mutableStateOf("")
    private var previews by mutableStateOf(listOf<Bitmap>())

    private fun loadImage(link: String): Bitmap? = try {
        val c = URL(link).openConnection().apply { connectTimeout = 10000; readTimeout = 10000 }
        val bytes = c.getInputStream().use { it.readBytes() }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / sample > 1280) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    } catch (e: Exception) { null }

    private fun isPlaylist(u: String) = listOf("list=", "/playlist", "/sets/").any { it in u }

    private fun read(i: Intent?) {
        i?.getStringExtra(Intent.EXTRA_TEXT)?.let { t -> Regex("https?://\\S+").find(t)?.let { url = it.value; previews = emptyList() } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); read(intent) }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        read(intent)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 0)
        setContent {
            val ctx = LocalContext.current
            val dark = isSystemInDarkTheme()
            val colors = if (Build.VERSION.SDK_INT >= 31) {
                if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            } else if (dark) darkColorScheme() else lightColorScheme()
            val clip = LocalClipboardManager.current
            var format by remember { mutableStateOf("best") }
            var playlist by remember(url.trim()) { mutableStateOf(isPlaylist(url)) }
            MaterialTheme(colors) {
                Scaffold(topBar = { TopAppBar(title = { Text("YT Downloader") }) }) { pad ->
                    Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(url, { url = it; previews = emptyList() }, Modifier.fillMaxWidth(), label = { Text("Dán link video hoặc ảnh") }, singleLine = true,
                            trailingIcon = { TextButton({ url = clip.getText()?.text ?: ""; previews = emptyList() }) { Text("Dán") } })
                        OutlinedButton({
                            val link = url.trim()
                            val app = applicationContext
                            format = "best"; previews = emptyList()
                            State.busy = true; State.cancelled = false; State.progress = 0f; State.message = "Đang lấy thông tin..."
                            thread {
                                try {
                                    State.init(app)
                                    try {
                                        val r = YoutubeDLRequest(link)
                                        r.addOption("--no-playlist")
                                        // link playlist: xem trước bằng video đầu tiên
                                        if (isPlaylist(link)) r.addOption("--playlist-items", "1")
                                        val info = YoutubeDL.getInstance().getInfo(r)
                                        heights = info.formats.orEmpty().map { it.height }.filter { it >= 144 }.distinct().sortedDescending()
                                        heightsUrl = link
                                        previews = listOfNotNull(info.thumbnail?.let(::loadImage))
                                    } catch (e: Exception) {
                                        // bài chỉ có ảnh: lấy link ảnh bằng gallery-dl
                                        val p = State.galleryProcess(app, "-g", "--range", "1-6", link)
                                        val links = p.inputStream.bufferedReader().readLines().filter { it.startsWith("http") }
                                        p.waitFor()
                                        previews = links.take(6).mapNotNull(::loadImage)
                                        if (previews.isEmpty()) throw e
                                        format = "img"
                                    }
                                    State.message = if (previews.isEmpty()) "Không có ảnh xem trước" else "Chọn định dạng rồi bấm Tải xuống"
                                } catch (e: Exception) { State.message = "Lỗi: ${e.message?.takeLast(300)}" }
                                State.busy = false
                            }
                        }, enabled = !State.busy && url.trim().startsWith("http")) { Text("Xem trước") }
                        previews.forEach {
                            Image(it.asImageBitmap(), "Xem trước", Modifier.fillMaxWidth().heightIn(max = 240.dp), contentScale = ContentScale.Fit)
                        }
                        if (isPlaylist(url)) Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(playlist, { playlist = it }, enabled = !State.busy)
                            Text("Tải cả playlist")
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ((if (heightsUrl == url.trim()) heights else if (playlist) listOf(1080, 720, 480, 360) else emptyList()).map { "$it" to "MP4 ${it}p" } + listOf("best" to "Cao nhất", "mp3" to "MP3", "m4a" to "M4A", "img" to "Ảnh / Live Photo")).forEach { (k, label) ->
                                FilterChip(format == k, { format = k }, { Text(label) })
                            }
                        }
                        Button({
                            State.busy = true; State.cancelled = false; State.progress = 0f; State.message = "Đang tải..."
                            startForegroundService(Intent(ctx, DownloadService::class.java).putExtra("url", url.trim()).putExtra("format", format).putExtra("playlist", playlist))
                        }, Modifier.fillMaxWidth(), enabled = !State.busy && url.trim().startsWith("http")) { Text("Tải xuống") }
                        if (State.busy && State.message.startsWith("Đang tải")) {
                            LinearProgressIndicator(progress = { State.progress }, modifier = Modifier.fillMaxWidth())
                            OutlinedButton({ State.cancelled = true; YoutubeDL.getInstance().destroyProcessById("job"); State.gallery?.destroy() }) { Text("Hủy") }
                        }
                        Text(State.message)
                        TextButton({
                            val link = url.trim()
                            val app = applicationContext
                            State.busy = true; State.message = "Đang xuất dữ liệu..."
                            thread {
                                State.message = try {
                                    State.init(app)
                                    val p = State.galleryProcess(app, "-J", link)
                                    val data = p.inputStream.use { it.readBytes() }
                                    p.waitFor()
                                    val v = ContentValues().apply {
                                        put(MediaStore.Downloads.DISPLAY_NAME, "post-${System.currentTimeMillis()}.txt")
                                        put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                                        put(MediaStore.Downloads.RELATIVE_PATH, "Download/YTDownloader")
                                    }
                                    val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                                    app.contentResolver.openOutputStream(uri)!!.use { it.write(data) }
                                    "Đã lưu file post-….txt vào Download/YTDownloader"
                                } catch (e: Exception) { "Lỗi: ${e.message}" }
                                State.busy = false
                            }
                        }, enabled = !State.busy && url.trim().startsWith("http")) { Text("Xuất dữ liệu bài") }
                        TextButton({
                            State.busy = true; State.cancelled = false; State.progress = 0f; State.message = "Đang cập nhật yt-dlp..."
                            val app = applicationContext
                            thread {
                                State.message = try {
                                    State.init(app)
                                    YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
                                    "Đã cập nhật yt-dlp"
                                } catch (e: Exception) { "Cập nhật lỗi: ${e.message}" }
                                State.busy = false
                            }
                        }, enabled = !State.busy) { Text("Cập nhật yt-dlp") }
                    }
                }
            }
        }
    }
}
