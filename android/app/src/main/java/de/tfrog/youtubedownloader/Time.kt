package de.tfrog.youtubedownloader

import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToLong

/** Time helpers and file names – same rules as the desktop app. */
object Time {
    private val UNIT = Regex("""(\d+(?:\.\d+)?)\s*(h|hr|m|min|s|sec)?""")

    /** '10' = minute 10 · '10:30' · '1:02:30' · '90s' · '1.5h' -> seconds, null if it can't be read */
    fun parse(text: String): Double? {
        val s = text.trim().lowercase(Locale.ROOT).replace(',', '.')
        if (s.isEmpty()) return null
        if (':' in s) {
            val parts = s.split(':')
            if (parts.size > 3) return null
            var sec = 0.0
            for (p in parts) {
                val v = if (p.isEmpty()) 0.0 else p.toDoubleOrNull() ?: return null
                if (v < 0) return null
                sec = sec * 60 + v
            }
            return sec
        }
        val m = UNIT.matchEntire(s) ?: return null
        val mult = when (m.groupValues[2]) {
            "h", "hr" -> 3600.0
            "s", "sec" -> 1.0
            else -> 60.0
        }
        return m.groupValues[1].toDouble() * mult
    }

    /** 1:05.52 · 1:02:03.50 */
    fun full(sec: Double): String {
        val cs = (max(0.0, sec) * 100).roundToLong()
        return hms(cs / 100) + String.format(Locale.ROOT, ".%02d", cs % 100)
    }

    /** 1:05 · 1:02:03 */
    fun short(sec: Double): String = hms(max(0.0, sec).toLong())

    /** For file names: 1m05s */
    fun file(sec: Double): String {
        val t = max(0.0, sec).roundToLong()
        val h = t / 3600
        val m = t % 3600 / 60
        val s = t % 60
        return if (h > 0) String.format(Locale.ROOT, "%dh%02dm%02ds", h, m, s)
        else String.format(Locale.ROOT, "%dm%02ds", m, s)
    }

    private fun hms(t: Long): String {
        val h = t / 3600
        val m = t % 3600 / 60
        val s = t % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.ROOT, "%d:%02d", m, s)
    }
}

private val BAD_CHARS = Regex("""[<>:"/\\|?*\x00-\x1f]""")

fun safeName(name: String): String {
    val n = BAD_CHARS.replace(name, "_").trim(' ', '.')
    var end = minOf(n.length, 120)
    if (end in 1 until n.length && Character.isHighSurrogate(n[end - 1])) end--   // don't cut an emoji in half
    return n.substring(0, end).trim(' ', '.')
}

/** What the file is called if the user types nothing: the title, for clips with the range. */
fun defaultName(title: String, start: Double?, end: Double?): String {
    val base = safeName(title).ifEmpty { "download" }
    return if (start == null || end == null) base else "${base}_${Time.file(start)}-${Time.file(end)}"
}

private val YT_ID = Regex(
    """(?:youtube\.com/(?:watch\?(?:[^\s#]*&)?v=|shorts/|live/|embed/|v/)|youtu\.be/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])"""
)

/** The video id in a link or in shared text ("Look at this: https://youtu.be/…"), null if there is none.
 *  Only this id is ever handed to yt-dlp, never the shared text itself. */
fun youtubeId(text: String): String? = YT_ID.find(text)?.groupValues?.get(1)
