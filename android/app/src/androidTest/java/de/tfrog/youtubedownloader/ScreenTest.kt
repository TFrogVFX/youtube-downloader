package de.tfrog.youtubedownloader

import android.Manifest
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Opens the app with a prepared video, takes pictures and runs a download through the background service. */
@RunWith(AndroidJUnit4::class)
class ScreenTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext

    private fun shot(name: String) {
        Thread.sleep(1500)
        val dir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        val b = inst.uiAutomation.takeScreenshot() ?: return
        File(dir, "$name.png").apply { parentFile?.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun appWithAVideo() {
        if (Build.VERSION.SDK_INT >= 33) inst.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val dir = runBlocking { TestVideo.make(context) }
        val server = TestServer(dir)
        ExportService.show(Export.Idle)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            lateinit var model: Model
            s.onActivity { model = ViewModelProvider(it)[Model::class.java] }
            shot("a-start")
            val p = TestVideo.probed(dir, server.port)
            val ui = Ui(link = "https://youtu.be/aqz-KE-bpKQ", id = "aqz-KE-bpKQ", title = "A longer title of a video, as people really write them on YouTube (4K)",
                channel = "Some channel", duration = 20.0, start = 4.2, end = 11.5, probed = p, height = 720, ytdlp = "2026.12.12")
            s.onActivity { model.show(ui) }
            Thread.sleep(6000)
            shot("b-video")
            s.onActivity { ExportService.show(Export.Running("x", "Downloading · 23.4 MB of 61 MB · 5.2 MB/s", 0.38f)) }
            shot("c-running")
            s.onActivity { ExportService.show(Export.Done(Saved(Uri.EMPTY, "A longer title_0m04s-0m12s.mp4", "Movies/YouTube Downloader", "video/mp4"))) }
            shot("d-done")
            s.onActivity {
                ExportService.show(Export.Failed(Problem.of(ToolError("yt-dlp", "Sign in to confirm you're not a bot"))))
                model.show(ui.copy(audio = true, start = 0.0, end = 20.0))
            }
            shot("e-problem")

            // the real thing: the button's action, the service, the saved file
            s.onActivity {
                ExportService.show(Export.Idle)
                model.show(ui)
                model.download()
            }
            val until = System.currentTimeMillis() + 90_000
            while (ExportService.state.value.let { it is Export.Running } && System.currentTimeMillis() < until) Thread.sleep(200)
            val end = ExportService.state.value
            assertTrue("$end\n${Log.text()}", end is Export.Done)
            assertEquals("A longer title of a video, as people really write them on YouTube (4K)_0m04s-0m12s.mp4", (end as Export.Done).saved.name)
            shot("f-saved")

            // cancel leaves nothing behind
            for (wait in listOf(0L, 150L, 900L)) {     // at once, while downloading, while cutting
                s.onActivity { ExportService.dismiss(); model.download() }
                Thread.sleep(wait)
                s.onActivity { ExportService.cancel(context) }
                Thread.sleep(2500)
                assertEquals("cancelled after $wait ms", Export.Idle, ExportService.state.value)
                assertTrue("files are gone after $wait ms", !File(context.cacheDir, "job").exists())
            }
            context.contentResolver.delete(end.saved.uri, null, null)
        }
        server.close()
    }
}
