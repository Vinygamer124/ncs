package com.vinny.ytdl

import android.content.Intent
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

    private fun read(i: Intent?) {
        i?.getStringExtra(Intent.EXTRA_TEXT)?.let { t -> Regex("https?://\\S+").find(t)?.let { url = it.value } }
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
            MaterialTheme(colors) {
                Scaffold(topBar = { TopAppBar(title = { Text("YT Downloader") }) }) { pad ->
                    Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Dán link video hoặc ảnh") }, singleLine = true,
                            trailingIcon = { TextButton({ url = clip.getText()?.text ?: "" }) { Text("Dán") } })
                        OutlinedButton({
                            val link = url.trim()
                            val app = applicationContext
                            format = "best"
                            State.busy = true; State.cancelled = false; State.progress = 0f; State.message = "Đang đọc chất lượng..."
                            thread {
                                try {
                                    State.init(app)
                                    val r = YoutubeDLRequest(link)
                                    r.addOption("--no-playlist")
                                    val list = YoutubeDL.getInstance().getInfo(r).formats.orEmpty()
                                        .map { it.height }.filter { it >= 144 }.distinct().sortedDescending()
                                    heights = list; heightsUrl = link
                                    State.message = if (list.isEmpty()) "Không thấy chất lượng nào" else "Chọn chất lượng rồi bấm Tải xuống"
                                } catch (e: Exception) { State.message = "Lỗi: ${e.message?.takeLast(300)}" }
                                State.busy = false
                            }
                        }, enabled = !State.busy && url.trim().startsWith("http")) { Text("Xem chất lượng") }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ((if (heightsUrl == url.trim()) heights else emptyList()).map { "$it" to "MP4 ${it}p" } + listOf("best" to "Cao nhất", "mp3" to "MP3", "m4a" to "M4A", "img" to "Ảnh / Live Photo")).forEach { (k, label) ->
                                FilterChip(format == k, { format = k }, { Text(label) })
                            }
                        }
                        Button({
                            State.busy = true; State.cancelled = false; State.progress = 0f; State.message = "Đang tải..."
                            startForegroundService(Intent(ctx, DownloadService::class.java).putExtra("url", url.trim()).putExtra("format", format))
                        }, Modifier.fillMaxWidth(), enabled = !State.busy && url.trim().startsWith("http")) { Text("Tải xuống") }
                        if (State.busy && State.message.startsWith("Đang tải")) {
                            LinearProgressIndicator(progress = { State.progress }, modifier = Modifier.fillMaxWidth())
                            OutlinedButton({ State.cancelled = true; YoutubeDL.getInstance().destroyProcessById("job"); State.gallery?.destroy() }) { Text("Hủy") }
                        }
                        Text(State.message)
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
