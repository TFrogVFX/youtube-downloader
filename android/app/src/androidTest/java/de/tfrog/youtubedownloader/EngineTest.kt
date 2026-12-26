package de.tfrog.youtubedownloader

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Runs the real tools on the device: yt-dlp loads from a small local server, FFmpeg cuts, the result is saved and measured. */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var dir: File
    private lateinit var server: Server

    @Before
    fun setUp() = runBlocking {
        Engine.attach(context)
        dir = File(context.cacheDir, "test").apply { mkdirs() }
        if (!File(dir, "a.m4a").exists()) {
            Engine.ffmpeg(listOf("-f", "lavfi", "-i", "testsrc2=s=1280x720:r=30:d=20", "-c:v", "libx264", "-preset", "ultrafast",
                "-pix_fmt", "yuv420p", "-g", "150", "-movflags", "+faststart", "$dir/v.mp4"), 20.0) {}
            Engine.ffmpeg(listOf("-f", "lavfi", "-i", "sine=f=440:d=20", "-c:a", "aac", "-movflags", "+faststart", "$dir/a.m4a"), 20.0) {}
        }
        server = Server(dir)
    }

    @After
    fun tearDown() = server.close()

    private fun probed(big: Boolean = false): Probed {
        fun size(f: String) = if (big) 200_000_000 else File(dir, f).length()
        val base = "http://127.0.0.1:${server.port}"
        val json = """{"id":"aqz-KE-bpKQ","title":"Test: colours & sound?","channel":"tfrog","duration":20,"extractor":"youtube","extractor_key":"Youtube",
            "webpage_url":"https://www.youtube.com/watch?v=aqz-KE-bpKQ","formats":[
            {"format_id":"140","ext":"m4a","url":"$base/a.m4a","protocol":"http","vcodec":"none","acodec":"mp4a.40.2","tbr":129,"filesize":${size("a.m4a")},"http_headers":{"User-Agent":"test","Accept":"*/*"}},
            {"format_id":"136","ext":"mp4","url":"$base/v.mp4","protocol":"http","vcodec":"avc1.4d401f","acodec":"none","width":1280,"height":720,"fps":30,"tbr":900,"filesize":${size("v.mp4")},"http_headers":{"User-Agent":"test","Accept":"*/*"}}
            ]}""".replace("\n", "")
        val f = File(dir, "info.json").apply { writeText(json) }
        return Probed(Video.parse(json), f)
    }

    private fun make(job: Job): Pair<Saved, Double> = runBlocking {
        val steps = mutableListOf<String>()
        val s = Exporter(context) { t, p -> synchronized(steps) { steps += "$t ${p ?: ""}" } }.run(job)
        assertTrue("progress was reported: $steps", steps.size > 2)
        val sec = meta(s, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toDouble() / 1000
        println("${s.name}: $sec s, ${s.folder}")
        s to sec
    }

    private fun meta(s: Saved, key: Int): String? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, s.uri)
            return r.extractMetadata(key)
        } finally {
            r.release()
        }
    }

    private fun drop(s: Saved) = context.contentResolver.delete(s.uri, null, null)

    @Test
    fun ytdlpStarts() = runBlocking {
        val v = Engine.version()
        say("yt-dlp $v")
        assertTrue(v, v.startsWith("202"))
    }

    @Test
    fun wholeVideo() {
        val (s, sec) = make(Job(probed(), null, null, false, 1080, 320, "whole"))
        assertEquals(20.0, sec, 0.2)
        assertEquals("720", meta(s, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
        assertEquals("yes", meta(s, MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
        assertEquals("Movies/YouTube Downloader", s.folder)
        assertFalse(File(context.cacheDir, "job").exists())
        drop(s)
    }

    @Test
    fun exactClip() {
        val (s, sec) = make(Job(probed(), 5.3, 9.8, false, 720, 320, "clip"))
        assertEquals(4.5, sec, 0.1)
        assertEquals("yes", meta(s, MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
        drop(s)
    }

    @Test
    fun clipFromStartWithoutNewEncode() {
        val (s, sec) = make(Job(probed(), 0.0, 7.0, false, 720, 320, "from start"))
        assertEquals(7.0, sec, 0.15)
        drop(s)
    }

    @Test
    fun clipOfBigVideoIsCutOnline() {
        server.sent = 0
        val (s, sec) = make(Job(probed(big = true), 12.0, 14.0, false, 720, 320, "online"))
        assertEquals(2.0, sec, 0.1)
        assertFalse(Log.text(), "Direct cut failed" in Log.text())
        drop(s)
    }

    @Test
    fun mp3Clip() {
        val (s, sec) = make(Job(probed(), 3.0, 8.0, true, 720, 192, "sound"))
        assertEquals(5.0, sec, 0.1)
        assertEquals("audio/mpeg", meta(s, MediaMetadataRetriever.METADATA_KEY_MIMETYPE))
        assertEquals("Test: colours & sound?", meta(s, MediaMetadataRetriever.METADATA_KEY_TITLE))
        assertEquals("tfrog", meta(s, MediaMetadataRetriever.METADATA_KEY_ARTIST))
        assertEquals("Music/YouTube Downloader", s.folder)
        drop(s)
    }

    /** The real YouTube. It often refuses data centres ("not a bot"), so this only reports. */
    @Test
    fun youtube() = runBlocking {
        try {
            val t = System.currentTimeMillis()
            val p = Probe.video(context, "aqz-KE-bpKQ")
            say("YouTube OK in ${(System.currentTimeMillis() - t) / 1000} s: ${p.video.title}, ${p.video.heights}, video ${p.video.pickVideo(1080)?.id}, audio ${p.video.pickAudio(true)?.id}")
            val (s, sec) = make(Job(p, 60.0, 65.0, false, 480, 192, "youtube"))
            say("YouTube clip OK: $sec s")
            drop(s)
        } catch (e: Exception) {
            say("YouTube: ${Problem.of(e).text} (${e.message?.take(300)})")
        }
        Unit
    }

    private fun say(text: String) {
        println(text)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("note", text) })
        android.util.Log.i("EngineTest", text)
    }

    /** Files with byte ranges, like YouTube's servers */
    private class Server(private val dir: File) {
        private val socket = ServerSocket(0)
        val port = socket.localPort
        @Volatile var sent = 0L

        init {
            thread(isDaemon = true) {
                while (true) {
                    val s = try { socket.accept() } catch (_: Exception) { break }
                    thread(isDaemon = true) { runCatching { s.use(::serve) } }
                }
            }
        }

        fun close() = socket.close()

        private fun serve(s: Socket) {
            val lines = mutableListOf<String>()
            val r = s.getInputStream().bufferedReader()
            while (true) {
                val l = r.readLine() ?: break
                if (l.isEmpty()) break
                lines += l
            }
            val f = File(dir, lines[0].split(' ')[1].trimStart('/'))
            val total = f.length()
            val m = lines.firstNotNullOfOrNull { Regex("(?i)range: bytes=(\\d+)-(\\d*)").find(it) }
            val a = m?.groupValues?.get(1)?.toLong() ?: 0
            val b = m?.groupValues?.get(2)?.toLongOrNull()?.coerceAtMost(total - 1) ?: (total - 1)
            val o = s.getOutputStream()
            o.write(("HTTP/1.1 ${if (m != null) "206 Partial Content" else "200 OK"}\r\nAccept-Ranges: bytes\r\nContent-Type: video/mp4\r\n" +
                "Content-Length: ${b - a + 1}\r\n" + (if (m != null) "Content-Range: bytes $a-$b/$total\r\n" else "") + "Connection: close\r\n\r\n").toByteArray())
            RandomAccessFile(f, "r").use { x ->
                x.seek(a)
                val buf = ByteArray(65536)
                var left = b - a + 1
                while (left > 0) {
                    val n = x.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                    if (n < 0) break
                    o.write(buf, 0, n)
                    left -= n
                    sent += n
                }
            }
            o.flush()
        }
    }
}
