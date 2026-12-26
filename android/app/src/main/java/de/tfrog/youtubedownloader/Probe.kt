package de.tfrog.youtubedownloader

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

/** A video that is ready to download: what YouTube offers + yt-dlp's own data (so it isn't asked twice). */
class Probed(val video: Video, val json: File)

object Probe {
    fun link(id: String) = "https://www.youtube.com/watch?v=$id"

    /** Title and channel within a moment, before yt-dlp is done. */
    suspend fun quick(id: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://www.youtube.com/oembed?format=json&url=" + URLEncoder.encode(link(id), "UTF-8")
            val o = JSONObject(String(Engine.fetch(url)))
            o.optString("title") to o.optString("author_name")
        }.getOrNull()
    }

    suspend fun thumbnail(id: String): ByteArray? = withContext(Dispatchers.IO) {
        listOf("maxresdefault", "hqdefault").firstNotNullOfOrNull {
            runCatching { Engine.fetch("https://i.ytimg.com/vi/$id/$it.jpg") }.getOrNull()
        }
    }

    /** Everything about the video. First the quick way (one YouTube client that needs no JavaScript, about 4 s),
     *  if that isn't enough the full one with the JavaScript engine. If YouTube changed something, yt-dlp is updated. */
    suspend fun video(context: Context, id: String, full: Boolean = false): Probed {
        if (!full) {
            try {
                val p = ask(context, id, fast = true)
                if (p.video.live || p.video.formats.any { it.h264 && it.direct && it.height >= 360 }
                    && p.video.formats.any { it.audio && it.direct }) return p
                Log.add("Quick look: not enough formats, asking again with the JavaScript engine")
            } catch (e: ToolError) {
                if (isFinal(e)) throw e
            }
        }
        return try {
            ask(context, id, fast = false)
        } catch (e: ToolError) {
            if (isFinal(e)) throw e
            val newer = try {
                Engine.update(force = true)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                false
            }
            if (!newer) throw e
            ask(context, id, fast = false)
        }
    }

    private fun isFinal(e: ToolError) = Problem.of(e).final

    private suspend fun ask(context: Context, id: String, fast: Boolean): Probed {
        val args = mutableListOf("-J", "--no-playlist")
        if (fast) args += listOf("--extractor-args", "youtube:player_client=visionos")
        var json = ""
        Engine.ytdlp(args + listOf("--", link(id)), js = !fast) { if (it.startsWith("{")) json = it }
        if (json.isEmpty()) throw ToolError("yt-dlp", "no answer")
        return withContext(Dispatchers.IO) {
            val video = Video.parse(json)
            if (!video.live && video.formats.isEmpty()) throw ToolError("yt-dlp", "No video formats found")
            val dir = File(context.cacheDir, "info").apply { mkdirs() }
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach { it.delete() }
            Probed(video, File(dir, "$id.json").apply { writeText(json) })
        }
    }
}

/** Error messages people can do something with. */
data class Problem(val text: String, val hint: String = "", val final: Boolean = false) {
    companion object {
        fun of(e: Throwable): Problem {
            val s = (if (e is ToolError) e.output else e.message ?: e.toString())
            fun has(vararg w: String) = w.any { it.lowercase() in s.lowercase() }
            return when {
                has("not a bot") -> Problem("YouTube wants to check that you're not a bot.",
                    "Switch between Wi-Fi and mobile data (or turn off the VPN) and try again.")
                has("private video") -> Problem("This video is private.", final = true)
                has("members-only", "join this channel") -> Problem("This video is for channel members only.", final = true)
                has("confirm your age", "age-restricted", "inappropriate for some users") ->
                    Problem("This video is age-restricted.", "It needs a YouTube login, which only the PC version has so far.", true)
                has("not available in your country", "blocked it in your country") ->
                    Problem("This video is blocked in your country.", final = true)
                has("video unavailable", "has been removed", "no longer available", "account associated with this video") ->
                    Problem("This video isn't available any more.", final = true)
                has("unable to resolve host", "failed to resolve", "network is unreachable", "no address associated",
                    "failed to connect") -> Problem("No internet connection.", "Check Wi-Fi or mobile data and try again.", true)
                has("no space left", "enospc", "not enough space") -> Problem("Not enough free space on the phone.", final = true)
                has("16 KB memory pages") -> Problem("FFmpeg doesn't run on this phone yet.",
                    "Your phone uses a newer memory layout that the video tool doesn't support.", true)
                has("403") -> Problem("YouTube refused the download.", "Try again in a moment.")
                else -> Problem("That didn't work.", (e as? ToolError)?.message?.take(200) ?: s.take(200))
            }
        }
    }
}
