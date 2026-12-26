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

/** Runs the real tools on the device: yt-dlp loads from a small local server, FFmpeg cuts, the result is saved and measured. */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var dir: File
    private lateinit var server: TestServer

    @Before
    fun setUp() = runBlocking {
        dir = TestVideo.make(context)
        server = TestServer(dir)
    }

    @After
    fun tearDown() = server.close()

    private fun probed(big: Boolean = false) = TestVideo.probed(dir, server.port, big)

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
}
