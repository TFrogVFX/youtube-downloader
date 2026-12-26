package de.tfrog.youtubedownloader

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale

/** What to make. start/end = null: the whole video. */
data class Job(
    val probed: Probed,
    val start: Double?,
    val end: Double?,
    val audio: Boolean,
    val height: Int,
    val kbps: Int,
    val name: String,
) {
    val length get() = if (start != null && end != null) end - start else probed.video.duration
    val title get() = probed.video.title
}

data class Saved(val uri: Uri, val name: String, val folder: String, val mime: String)

/** Downloads, cuts and saves – one job at a time (see ExportService). */
class Exporter(private val context: Context, private val report: (String, Float?) -> Unit) {
    private val dir = File(context.cacheDir, "job")

    suspend fun run(job: Job): Saved {
        dir.deleteRecursively()
        dir.mkdirs()
        try {
            val out = File(dir, if (job.audio) "out.mp3" else "out.mp4")
            if (job.audio) audio(job, out) else video(job, out)
            if (!out.exists() || out.length() < 1000) throw IOException("The file is empty")
            report("Saving", null)
            return save(out, job)
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
        }
    }

    // ---------------------------------------------------------------- MP4

    private suspend fun video(job: Job, out: File) {
        val v = job.probed.video
        val pic = v.pickVideo(job.height) ?: throw IOException("This video has no picture")
        val snd = if (pic.audio) null else v.pickAudio(preferAac = true)
        val total = v.size(pic) + (snd?.let { v.size(it) } ?: 0)
        val clip = job.start != null

        // a short piece of a big video: read only that piece from YouTube
        if (clip && total > DIRECT_FROM && job.length < v.duration * 0.5) {
            try {
                report("Downloading and cutting", 0f)
                Engine.ffmpeg(online(pic, job.start) + (snd?.let { online(it, job.start) } ?: emptyList())
                        + outArgs(job, pic, snd, reencode = true) + out.path, job.length) {
                    report("Downloading and cutting", it)
                }
                return
            } catch (e: ToolError) {
                Log.add("Direct cut failed, loading the whole video")
                out.delete()
            }
        }
        checkSpace(total * 2)
        val (files, p, s) = download(job, pic, snd)
        // Exact cuts need a new encode – unless the clip starts at 0:00, then the YouTube file can stay as it is
        val reencode = clip && job.start!! > 0.02
        val label = if (reencode) "Cutting" else "Putting video and sound together"
        report(label, 0f)
        val inputs = files.flatMap { (if (reencode) listOf("-ss", sec(job.start!!)) else emptyList()) + listOf("-i", it.path) }
        Engine.ffmpeg(inputs + outArgs(job, p, s, reencode) + out.path, job.length) { report(label, it) }
    }

    private fun online(f: Format, start: Double?): List<String> = buildList {
        if (f.protocol.startsWith("http")) {
            addAll(listOf("-reconnect", "1", "-reconnect_streamed", "1", "-reconnect_delay_max", "5",
                "-rw_timeout", "20000000"))
            f.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { addAll(listOf("-user_agent", it.value)) }
            val h = f.headers.filterKeys { !it.equals("User-Agent", true) && !it.equals("Accept-Encoding", true) }
            if (h.isNotEmpty()) addAll(listOf("-headers", h.entries.joinToString("") { "${it.key}: ${it.value}\r\n" }))
        }
        if (start != null) addAll(listOf("-ss", sec(start)))
        addAll(listOf("-i", f.url))
    }

    private fun outArgs(job: Job, pic: Format, snd: Format?, reencode: Boolean): List<String> = buildList {
        addAll(listOf("-map", "0:v:0", "-map", if (snd != null) "1:a:0" else "0:a:0?"))
        if (job.start != null) addAll(listOf("-t", sec(job.length)))
        if (reencode) addAll(listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "18", "-pix_fmt", "yuv420p"))
        else addAll(listOf("-c:v", "copy"))
        if (reencode || !(snd ?: pic).aac) addAll(listOf("-c:a", "aac", "-b:a", "192k"))
        else addAll(listOf("-c:a", "copy"))
        addAll(listOf("-map_metadata", "-1", "-metadata", "title=${job.title}", "-movflags", "+faststart", "-f", "mp4"))
    }

    // ---------------------------------------------------------------- MP3

    private suspend fun audio(job: Job, out: File) {
        val v = job.probed.video
        val snd = v.pickAudio(preferAac = false) ?: throw IOException("This video has no sound")
        checkSpace(v.size(snd) * 3)
        val (files, _, _) = download(job, null, snd)
        val cover = Probe.thumbnail(v.id)?.let { File(dir, "cover.jpg").apply { writeBytes(it) } }
        val label = "Converting to MP3"
        report(label, 0f)
        val args = buildList {
            job.start?.let { addAll(listOf("-ss", sec(it))) }
            addAll(listOf("-i", files[0].path))
            cover?.let { addAll(listOf("-i", it.path)) }
            addAll(listOf("-map", "0:a:0"))
            if (cover != null) addAll(listOf("-map", "1:v:0", "-c:v", "copy", "-disposition:v:0", "attached_pic",
                "-metadata:s:v", "title=Album cover", "-metadata:s:v", "comment=Cover (front)"))
            if (job.start != null) addAll(listOf("-t", sec(job.length)))
            addAll(listOf("-c:a", "libmp3lame", "-b:a", "${job.kbps}k", "-map_metadata", "-1", "-id3v2_version", "3",
                "-metadata", "title=${v.title}", "-metadata", "artist=${v.channel}", "-f", "mp3", out.path))
        }
        Engine.ffmpeg(args, job.length) { report(label, it) }
    }

    // ---------------------------------------------------------------- download

    private data class Loaded(val files: List<File>, val pic: Format, val snd: Format?)

    /** Loads the picked formats with yt-dlp, first with the data it already has, else with a fresh look at the video. */
    private suspend fun download(job: Job, pic: Format?, snd: Format?): Loaded {
        try {
            return load(job.probed, pic, snd, js = false)
        } catch (e: ToolError) {
            if (Problem.of(e).final) throw e
            Log.add("Download failed, asking YouTube again")
        }
        report("Asking YouTube again", null)
        dir.listFiles()?.forEach { it.delete() }
        val fresh = Probe.video(context, job.probed.video.id, full = true)
        return load(fresh, pic?.let { fresh.video.pickVideo(job.height) },
            snd?.let { fresh.video.pickAudio(preferAac = !job.audio) }, js = true)
    }

    private suspend fun load(probed: Probed, pic: Format?, snd: Format?, js: Boolean): Loaded {
        val want = listOfNotNull(pic, snd)
        val total = want.sumOf { probed.video.size(it) }.coerceAtLeast(1)
        var before = 0L       // bytes of the files that are done
        var current = 0L
        report("Downloading", 0f)
        Engine.ytdlp(listOf("--load-info-json", probed.json.path, "-f", want.joinToString(",") { it.id },
            "-o", "${dir.path}/%(format_id)s.%(ext)s", "--no-playlist", "--no-mtime", "--newline", "-N", "4",
            "--progress-template", "download:[dl] %(progress.downloaded_bytes)s %(progress.speed)s"), js) { line ->
            if (line.startsWith("[dl] ")) {
                val p = line.split(' ')
                val done = p.getOrNull(1)?.toDoubleOrNull()?.toLong() ?: return@ytdlp
                if (done < current) before += current
                current = done
                val sum = before + current
                val speed = p.getOrNull(2)?.toDoubleOrNull()
                val text = buildString {
                    append("Downloading · ").append(mb(sum)).append(" of ").append(mb(maxOf(total, sum)))
                    if (speed != null) append(" · ").append(mb(speed.toLong())).append("/s")
                }
                report(text, (sum.toFloat() / total).coerceIn(0f, 1f))
            }
        }
        val files = want.map { f ->
            dir.listFiles()?.firstOrNull { it.name.substringBeforeLast('.') == f.id && !it.name.endsWith(".part") }
                ?: throw ToolError("yt-dlp", "No file was downloaded")
        }
        return Loaded(files, pic ?: snd!!, snd)
    }

    // ---------------------------------------------------------------- save

    private suspend fun save(file: File, job: Job): Saved = withContext(Dispatchers.IO) {
        val ext = if (job.audio) "mp3" else "mp4"
        val mime = if (job.audio) "audio/mpeg" else "video/mp4"
        val folder = (if (job.audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES) + "/YouTube Downloader"
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val table = if (job.audio) MediaStore.Audio.Media.getContentUri(volume) else MediaStore.Video.Media.getContentUri(volume)
        val cr = context.contentResolver
        val uri = cr.insert(table, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "${job.name}.$ext")   // Android adds (1), (2) … if it exists
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw IOException("The file can't be saved")
        try {
            (cr.openOutputStream(uri) ?: throw IOException("The file can't be saved")).use { o ->
                file.inputStream().use { it.copyTo(o, 1 shl 20) }
            }
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            cr.delete(uri, null, null)
            throw e
        }
        val name = cr.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "${job.name}.$ext"
        Saved(uri, name, folder, mime)
    }

    private fun checkSpace(need: Long) {
        val free = StatFs(context.cacheDir.path).availableBytes
        if (free < need + 50_000_000) throw IOException("Not enough space: ${mb(need)} needed, ${mb(free)} free")
    }

    companion object {
        const val DIRECT_FROM = 120_000_000L
        private fun sec(s: Double) = String.format(Locale.ROOT, "%.3f", s)
        fun mb(b: Long) = if (b < 10_000_000) String.format(Locale.ROOT, "%.1f MB", b / 1e6)
        else String.format(Locale.ROOT, "%.0f MB", b / 1e6)
    }
}
