package de.tfrog.youtubedownloader

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** A 20 s test video that behaves like one from YouTube: picture and sound in two files on a (local) server. */
object TestVideo {
    suspend fun make(context: Context): File {
        Engine.attach(context)
        val dir = File(context.cacheDir, "test").apply { mkdirs() }
        if (!File(dir, "a.m4a").exists()) {
            Engine.ffmpeg(listOf("-f", "lavfi", "-i", "testsrc2=s=1280x720:r=30:d=20", "-c:v", "libx264", "-preset", "ultrafast",
                "-pix_fmt", "yuv420p", "-g", "150", "-movflags", "+faststart", "$dir/v.mp4"), 20.0) {}
            Engine.ffmpeg(listOf("-f", "lavfi", "-i", "sine=f=440:d=20", "-c:a", "aac", "-movflags", "+faststart", "$dir/a.m4a"), 20.0) {}
        }
        return dir
    }

    fun probed(dir: File, port: Int, big: Boolean = false): Probed {
        fun size(f: String) = if (big) 200_000_000 else File(dir, f).length()
        val base = "http://127.0.0.1:$port"
        fun pic(id: String, w: Int, h: Int) = """{"format_id":"$id","ext":"mp4","url":"$base/v.mp4","protocol":"http","vcodec":"avc1.4d401f","acodec":"none","width":$w,"height":$h,"fps":30,"tbr":900,"filesize":${size("v.mp4")},"http_headers":{"User-Agent":"test","Accept":"*/*"}}"""
        val json = """{"id":"aqz-KE-bpKQ","title":"Test: colours & sound?","channel":"tfrog","duration":20,"extractor":"youtube","extractor_key":"Youtube",
            "webpage_url":"https://www.youtube.com/watch?v=aqz-KE-bpKQ","formats":[
            {"format_id":"140","ext":"m4a","url":"$base/a.m4a","protocol":"http","vcodec":"none","acodec":"mp4a.40.2","tbr":129,"filesize":${size("a.m4a")},"http_headers":{"User-Agent":"test","Accept":"*/*"}},
            ${pic("134", 640, 360)},${pic("135", 854, 480)},${pic("136", 1280, 720)}
            ]}""".replace("\n", "")
        val f = File(dir, "info.json").apply { writeText(json) }
        return Probed(Video.parse(json), f)
    }
}

/** Files with byte ranges, like YouTube's servers */
class TestServer(private val dir: File) {
    private val socket = ServerSocket(0)
    val port = socket.localPort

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
            }
        }
        o.flush()
    }
}
