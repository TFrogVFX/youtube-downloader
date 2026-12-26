package de.tfrog.youtubedownloader

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.min

/** One file YouTube offers for a video (picture only, sound only or both). */
data class Format(
    val id: String,
    val ext: String,
    val vcodec: String?,
    val acodec: String?,
    val height: Int,           // the usual label: 1080 for 1080p, also for upright and very wide videos
    val fps: Double,
    val tbr: Double,           // kbit/s
    val size: Long,            // bytes, 0 = unknown
    val protocol: String,
    val langPref: Int,         // yt-dlp: 10 = original sound track
    val drc: Boolean,          // "stable volume" version
    val url: String,
    val headers: Map<String, String>,
) {
    val video get() = vcodec != null
    val audio get() = acodec != null
    val h264 get() = vcodec?.startsWith("avc1") == true || vcodec?.startsWith("h264") == true
    val aac get() = acodec?.startsWith("mp4a") == true
    val direct get() = protocol == "https" || protocol == "http"
}

data class Video(
    val id: String,
    val title: String,
    val channel: String,
    val duration: Double,
    val live: Boolean,
    val formats: List<Format>,
) {
    /** Resolutions for the buttons, best first. YouTube has H.264 up to 1080p, that's the limit here. */
    val heights: List<Int> = formats.filter { it.video && it.height in 144..MAX_HEIGHT }
        .map { it.height }.distinct().sortedDescending().filter { it >= 360 }
        .ifEmpty { formats.filter { it.video && it.height > 0 }.map { it.height }.distinct().sorted().take(1) }

    fun size(f: Format): Long = if (f.size > 0) f.size else (f.tbr * 1000 / 8 * duration).toLong()

    /** Best picture up to this height: resolution first, then frame rate, then H.264, then bitrate. */
    fun pickVideo(height: Int): Format? {
        val all = formats.filter { it.video && it.height > 0 }
        val fits = all.filter { it.height <= height }.ifEmpty {
            val low = all.minOfOrNull { it.height } ?: return null
            all.filter { it.height == low }
        }
        val best = fits.maxOf { it.height }
        val top = fits.filter { it.height == best }
        // H.264 plays and edits everywhere, so it wins as long as it isn't at a lower frame rate
        val fps = top.maxOf { it.fps }
        return top.filter { abs(it.fps - fps) < 2 || it.h264 && it.fps >= fps * 0.9 }
            .maxWithOrNull(compareBy({ it.direct }, { it.h264 }, { !it.audio }, { it.tbr }))
    }

    /** Best sound: the original language, not the "stable volume" version. For MP4 files AAC first. */
    fun pickAudio(preferAac: Boolean): Format? = formats.filter { it.audio }
        .maxWithOrNull(compareBy({ !it.video }, { it.langPref }, { !it.drc }, { it.direct },
            { if (preferAac) it.aac else true }, { it.tbr }))

    companion object {
        const val MAX_HEIGHT = 1080

        fun parse(json: String): Video {
            val o = JSONObject(json)
            val list = o.optJSONArray("formats")
            val formats = (0 until (list?.length() ?: 0)).mapNotNull { i -> format(list!!.getJSONObject(i)) }
            val live = o.optString("live_status") in setOf("is_live", "is_upcoming") || o.optBoolean("is_live")
            return Video(
                id = o.optString("id"),
                title = text(o, "title") ?: "",
                channel = text(o, "channel") ?: text(o, "uploader") ?: "",
                duration = num(o, "duration"),
                live = live,
                formats = formats,
            )
        }

        private fun format(f: JSONObject): Format? {
            val v = codec(f, "vcodec")
            val a = codec(f, "acodec")
            val url = text(f, "url") ?: return null
            if (v == null && a == null) return null            // storyboards
            val note = f.optString("format_note")
            val w = num(f, "width").toInt()
            val h = num(f, "height").toInt()
            val label = NOTE_P.find(note)?.groupValues?.get(1)?.toInt()
            val headers = f.optJSONObject("http_headers")
            return Format(
                id = f.optString("format_id"),
                ext = f.optString("ext"),
                vcodec = v,
                acodec = a,
                height = if (v == null) 0 else label ?: if (w > 0 && h > 0) min(w, h) else h,
                fps = num(f, "fps"),
                tbr = num(f, "tbr").takeIf { it > 0 } ?: (num(f, "vbr") + num(f, "abr")),
                size = (num(f, "filesize").takeIf { it > 0 } ?: num(f, "filesize_approx")).toLong(),
                protocol = f.optString("protocol"),
                langPref = if (f.isNull("language_preference")) -1 else f.optInt("language_preference", -1),
                drc = "drc" in f.optString("format_id").lowercase() || "drc" in note.lowercase(),
                url = url,
                headers = headers?.keys()?.asSequence()?.associateWith { headers.optString(it) } ?: emptyMap(),
            )
        }

        private val NOTE_P = Regex("""\b(\d{3,4})p""")
        private fun num(o: JSONObject, k: String): Double =
            if (o.isNull(k)) 0.0 else o.optDouble(k, 0.0).let { if (it.isNaN()) 0.0 else it }
        private fun text(o: JSONObject, k: String): String? = if (o.isNull(k)) null else o.optString(k).ifEmpty { null }
        private fun codec(o: JSONObject, k: String): String? = text(o, k)?.takeIf { it != "none" }
    }
}
