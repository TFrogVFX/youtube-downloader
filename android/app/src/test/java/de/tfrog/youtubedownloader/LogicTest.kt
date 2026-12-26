package de.tfrog.youtubedownloader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test
    fun times() {
        assertEquals(65.5, Time.parse("1:05.5")!!, 1e-9)
        assertEquals(3723.0, Time.parse("1:02:03")!!, 1e-9)
        assertEquals(90.0, Time.parse("90s")!!, 1e-9)
        assertEquals(600.0, Time.parse("10")!!, 1e-9)          // same as on the PC: minute 10
        assertEquals(1.5, Time.parse("0:01,5")!!, 1e-9)
        for (bad in listOf("", "abc", "1:2:3:4", "1:-5", "1:x")) assertNull(bad, Time.parse(bad))
        assertEquals("1:05.50", Time.full(65.5))
        assertEquals("1:02:03.00", Time.full(3723.0))
        assertEquals("1:00.00", Time.full(59.999))
        for (t in listOf(0.0, 0.1, 59.99, 61.25, 3599.99, 7325.5)) assertEquals(t, Time.parse(Time.full(t))!!, 0.006)
    }

    @Test
    fun links() {
        val id = "aqz-KE-bpKQ"
        for (l in listOf(
            "https://www.youtube.com/watch?v=$id", "https://m.youtube.com/watch?app=desktop&v=$id&t=10s", "https://youtu.be/$id?si=abc",
            "https://www.youtube.com/shorts/$id", "https://music.youtube.com/watch?v=$id&list=x", "https://www.youtube.com/live/$id?feature=share",
            "Look at this: https://youtu.be/$id cool",
        )) assertEquals(l, id, youtubeId(l))
        for (l in listOf("", "https://vimeo.com/123", "https://www.youtube.com/@tfrog", "--exec rm", "https://youtu.be/short", "https://youtu.be/${id}x"))
            assertNull(l, youtubeId(l))
    }

    @Test
    fun names() {
        assertEquals("AC_DC _ live_", safeName("AC/DC : live?"))
        assertEquals("download", defaultName("???".replace("?", " "), null, null))
        assertEquals("Song_0m12s-1m05s", defaultName("Song", 12.0, 65.0))
        assertTrue(safeName("a".repeat(119) + "😀😀").none { Character.isSurrogate(it) })
    }

    private fun f(id: String, v: String?, a: String?, h: Int, fps: Int = 30, tbr: Double = 1000.0, lang: Int? = null, note: String = "", w: Int = h * 16 / 9) =
        """{"format_id":"$id","ext":"mp4","url":"https://x/$id","protocol":"https","vcodec":${q(v)},"acodec":${q(a)},"width":$w,"height":$h,""" +
            """"fps":$fps,"tbr":$tbr,"format_note":"$note","language_preference":$lang,"filesize":null}"""

    private fun q(s: String?) = if (s == null) "\"none\"" else "\"$s\""

    private fun video(vararg f: String) = Video.parse("""{"id":"x","title":"T","channel":null,"uploader":"U","duration":100,"formats":[${f.joinToString(",")}]}""")

    @Test
    fun picksFormats() {
        val v = video(
            f("sb0", null, null, 90), f("18", "avc1.42001E", "mp4a.40.2", 360), f("136", "avc1.4d401f", null, 720), f("137", "avc1.640028", null, 1080, tbr = 3000.0),
            f("248", "vp9", null, 1080, tbr = 5000.0), f("313", "vp9", null, 2160), f("140", null, "mp4a.40.2", 0, tbr = 129.0, lang = 10),
            f("140-drc", null, "mp4a.40.2", 0, tbr = 130.0, lang = 10), f("251", null, "opus", 0, tbr = 140.0, lang = 10), f("140-1", null, "mp4a.40.2", 0, tbr = 129.0, lang = -1),
        )
        assertEquals(listOf(1080, 720, 360), v.heights)
        assertEquals("137", v.pickVideo(1080)!!.id)            // H.264 although VP9 has the higher bitrate
        assertEquals("136", v.pickVideo(720)!!.id)
        assertEquals("18", v.pickVideo(480)!!.id)
        assertEquals("140", v.pickAudio(true)!!.id)            // original language, not "stable volume"
        assertEquals("251", v.pickAudio(false)!!.id)
        assertEquals("U", v.channel)
        assertEquals(37_500_000L, v.size(v.pickVideo(1080)!!))
    }

    @Test
    fun picksFrameRateAndOddShapes() {
        val v = video(f("298", "avc1", null, 720, fps = 60), f("136", "avc1", null, 720, tbr = 9000.0), f("22", null, "mp4a", 0))
        assertEquals("298", v.pickVideo(1080)!!.id)
        val wide = video(f("137", "avc1", null, 804, w = 1920, note = "1080p"), f("a", null, "mp4a", 0))
        assertEquals(listOf(1080), wide.heights)
        val upright = video(f("137", "avc1", null, 1920, w = 1080), f("a", null, "mp4a", 0))
        assertEquals(listOf(1080), upright.heights)
        assertEquals("s", video(f("s", "avc1", "mp4a", 240)).pickVideo(1080)!!.id)
        assertEquals("t", video(f("t", "avc1", "mp4a", 720)).pickVideo(360)!!.id)     // nothing that small: the smallest there is
    }

    @Test
    fun problems() {
        fun p(s: String) = Problem.of(ToolError("yt-dlp", s))
        assertTrue(p("ERROR: [youtube] x: Sign in to confirm you’re not a bot.").text.contains("bot"))
        assertTrue(!p("ERROR: [youtube] x: Sign in to confirm you’re not a bot.").final)
        assertTrue(p("ERROR: Sign in to confirm your age. This video may be inappropriate for some users.").text.contains("age"))
        assertTrue(p("ERROR: Private video. Sign in if you've been granted access").final)
        assertEquals("That didn't work.", p("ERROR: something new").text)
        assertTrue(p("WARNING: a\nERROR: something new\n").hint.contains("something new"))
    }
}
