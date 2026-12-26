package de.tfrog.youtubedownloader

import android.annotation.SuppressLint
import android.content.Context
import android.system.Os
import android.system.OsConstants
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread
import kotlin.coroutines.resume

class ToolError(val tool: String, val output: String) : Exception("$tool: ${output.trim().lines().lastOrNull { it.isNotBlank() }}")

/** Runs yt-dlp and FFmpeg on the phone. The library only unpacks them (Python, yt-dlp, QuickJS, FFmpeg). */
@SuppressLint("StaticFieldLeak")   // application context
object Engine {
    private lateinit var app: Context
    private val initLock = Mutex()
    private var ready = false

    private val bin get() = File(app.applicationInfo.nativeLibraryDir)
    private val base get() = File(app.noBackupFilesDir, "youtubedl-android")
    private val ytdlp get() = File(base, "yt-dlp/yt-dlp")
    private val staged get() = File(base, "yt-dlp/yt-dlp.new")
    private val prefs get() = app.getSharedPreferences("engine", Context.MODE_PRIVATE)

    fun attach(context: Context) {
        app = context.applicationContext
    }

    /** Unpacks the tools on the first start (a few seconds), afterwards it's instant. */
    suspend fun init() = initLock.withLock {
        if (ready) return@withLock
        withContext(Dispatchers.IO) {
            YoutubeDL.init(app)
            FFmpeg.init(app)
        }
        ready = true
    }

    private fun env(): Map<String, String> {
        val py = File(base, "packages/python/usr")
        val ff = File(base, "packages/ffmpeg/usr")
        return mapOf(
            "LD_LIBRARY_PATH" to "$py/lib:$ff/lib",
            "SSL_CERT_FILE" to "$py/etc/tls/cert.pem",
            "PATH" to System.getenv("PATH").orEmpty() + ":$bin",
            "PYTHONHOME" to "$py",
            "HOME" to "$py",
            "TMPDIR" to app.cacheDir.absolutePath,
            "PYTHONIOENCODING" to "utf-8",
        )
    }

    /** Starts a program, hands over its output line by line, stops it when the coroutine is cancelled. */
    private suspend fun run(tool: String, cmd: List<String>, onLine: (String) -> Unit) {
        val err = StringBuffer()
        val code = suspendCancellableCoroutine { cont ->
            val p = try {
                ProcessBuilder(cmd).apply { environment().putAll(env()) }.start()
            } catch (e: IOException) {
                throw ToolError(tool, e.message ?: "could not be started")
            }
            cont.invokeOnCancellation { p.destroyForcibly() }
            thread(name = tool) {
                val errors = thread {
                    runCatching {
                        p.errorStream.bufferedReader().forEachLine {
                            if (err.length < 60_000) err.append(it).append('\n')
                        }
                    }
                }
                runCatching {
                    p.outputStream.close()
                    p.inputStream.bufferedReader().forEachLine(onLine)
                }
                errors.join()
                cont.resume(p.waitFor())
            }
        }
        Log.add(err.toString())
        if (code != 0) throw ToolError(tool, err.toString().ifBlank { "exit code $code" })
    }

    // ---------------------------------------------------------------- yt-dlp

    private val gate = Mutex()
    private var active = 0

    /** @param js with the JavaScript engine – needed for some of YouTube's formats, but takes 10–20 s on a phone */
    suspend fun ytdlp(args: List<String>, js: Boolean, onLine: (String) -> Unit) {
        init()
        gate.withLock {
            if (active == 0 && staged.exists()) staged.renameTo(ytdlp)   // never swap it while it's running
            active++
        }
        try {
            val cmd = mutableListOf("$bin/libpython.so", ytdlp.path, "--ignore-config", "--no-cache-dir",
                "--socket-timeout", "20")
            if (js) cmd += listOf("--js-runtimes", "quickjs:$bin/libqjs.so")
            run("yt-dlp", cmd + args, onLine)
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) { gate.withLock { active-- } }
        }
    }

    suspend fun version(): String {
        var v = ""
        ytdlp(listOf("--version"), js = false) { if (it.isNotBlank()) v = it.trim() }
        return v
    }

    private val updateLock = Mutex()

    /** YouTube changes often, so the newest yt-dlp is loaded once a day. True if there was a newer one. */
    suspend fun update(force: Boolean): Boolean = updateLock.withLock {
        init()
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("checked", 0) < 20 * 3600_000L) return@withLock false
        withContext(Dispatchers.IO) {
            val site = "https://github.com/yt-dlp/yt-dlp/releases/latest/download"
            val sums = String(fetch("$site/SHA2-256SUMS"))
            val want = sums.lines().map { it.trim().split(Regex("\\s+")) }
                .firstOrNull { it.size == 2 && it[1] == "yt-dlp" }?.get(0)?.lowercase()
                ?: throw IOException("yt-dlp's checksum list can't be read")
            val current = if (staged.exists()) staged else ytdlp
            val newer = sha256(current.readBytes()) != want
            if (newer) {
                val data = fetch("$site/yt-dlp")
                if (sha256(data) != want) throw IOException("The yt-dlp download is damaged")
                val tmp = File(staged.path + ".part")
                tmp.writeBytes(data)
                if (!tmp.renameTo(staged)) throw IOException("yt-dlp can't be saved")
            }
            prefs.edit().putLong("checked", now).apply()
            newer
        }
    }

    private fun sha256(b: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    fun fetch(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode} for $url")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    // ---------------------------------------------------------------- FFmpeg

    /** @param length seconds of the result, for the progress (0–1) */
    suspend fun ffmpeg(args: List<String>, length: Double, onProgress: (Float) -> Unit) {
        init()
        val cmd = listOf("$bin/libffmpeg.so", "-hide_banner", "-nostdin", "-loglevel", "error", "-y",
            "-progress", "pipe:1", "-nostats") + args
        try {
            run("FFmpeg", cmd) { line ->
                if (line.startsWith("out_time_us=") && length > 0) {
                    line.substringAfter('=').toLongOrNull()?.let {
                        onProgress((it / 1e6 / length).toFloat().coerceIn(0f, 1f))
                    }
                }
            }
        } catch (e: ToolError) {
            if ("CANNOT LINK" in e.output && Os.sysconf(OsConstants._SC_PAGESIZE) > 4096)
                throw ToolError("FFmpeg", "FFmpeg doesn't support this phone yet (16 KB memory pages).\n${e.output}")
            throw e
        }
    }
}

/** The last lines of what the tools said, for "Copy details" when something fails. */
object Log {
    private val lines = ArrayDeque<String>()

    @Synchronized
    fun add(text: String) {
        for (l in text.lines()) if (l.isNotBlank()) {
            lines.addLast(l.take(500))
            if (lines.size > 120) lines.removeFirst()
        }
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")
}
