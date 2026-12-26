package de.tfrog.youtubedownloader

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

data class Ui(
    val link: String = "",
    val id: String? = null,
    val title: String = "",
    val channel: String = "",
    val picture: Bitmap? = null,
    val duration: Double = 0.0,
    val start: Double = 0.0,
    val end: Double = 0.0,
    val probed: Probed? = null,
    val loading: Boolean = false,
    val problem: Problem? = null,
    val audio: Boolean = false,
    val height: Int = 1080,
    val kbps: Int = 320,
    val name: String = "",
    val ytdlp: String = "",
    val updating: Boolean = false,
    val note: String = "",
) {
    val whole get() = duration <= 0 || (start < 0.05 && end > duration - 0.05)
    val length get() = max(0.0, end - start)
    val autoName get() = if (whole) defaultName(title, null, null) else defaultName(title, start, end)
}

class Model(private val app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("ui", 0)
    private val flow = MutableStateFlow(
        Ui(audio = prefs.getBoolean("audio", false), height = prefs.getInt("height", 1080), kbps = prefs.getInt("kbps", 320))
    )
    val ui: StateFlow<Ui> = flow
    private var work: kotlinx.coroutines.Job? = null

    init {
        Engine.attach(app)
        viewModelScope.launch {
            // in the background: unpack on the first start, look for a newer yt-dlp once a day
            runCatching { Engine.init() }.onFailure { e -> if (e !is CancellationException) flow.update { it.copy(problem = Problem.of(e)) } }
            runCatching { Engine.version() }.onSuccess { v -> flow.update { it.copy(ytdlp = v) } }
            runCatching { if (Engine.update(force = false)) flow.update { it.copy(ytdlp = Engine.version()) } }
        }
    }

    /** For the tests: show this state */
    internal fun show(ui: Ui) {
        flow.value = ui
    }

    /** Typed, pasted or shared text. A link in it is opened right away. */
    fun link(text: String) {
        val id = youtubeId(text)
        flow.update { it.copy(link = if (id != null) "https://youtu.be/$id" else text, note = "") }
        if (id != null && id != flow.value.id) open(id)
    }

    /** Pasted text without a YouTube link needs an answer, typing doesn't */
    fun paste(text: String) {
        link(text)
        if (youtubeId(text) == null) flow.update { it.copy(note = "That's not a YouTube link.") }
    }

    fun retry() {
        flow.value.id?.let { open(it) }
    }

    fun clear() {
        work?.cancel()
        ExportService.dismiss()
        flow.update { Ui(audio = it.audio, height = it.height, kbps = it.kbps, ytdlp = it.ytdlp, updating = it.updating) }
    }

    private fun open(id: String) {
        work?.cancel()
        ExportService.dismiss()
        flow.update {
            Ui(link = "https://youtu.be/$id", id = id, loading = true, audio = it.audio, height = it.height,
                kbps = it.kbps, ytdlp = it.ytdlp, updating = it.updating)
        }
        work = viewModelScope.launch {
            launch {
                Probe.quick(id)?.let { (t, c) -> flow.update { if (it.title.isEmpty()) it.copy(title = t, channel = c) else it } }
            }
            launch {
                Probe.thumbnail(id)?.let { b ->
                    BitmapFactory.decodeByteArray(b, 0, b.size)?.let { bmp -> flow.update { it.copy(picture = bmp) } }
                }
            }
            try {
                val p = Probe.video(app, id)
                if (p.video.live) {
                    flow.update { it.copy(loading = false, problem = Problem("This is a live stream.", "It can be downloaded once it's over.", true)) }
                } else {
                    duration(p.video.duration)
                    flow.update {
                        it.copy(probed = p, loading = false, title = p.video.title.ifEmpty { it.title },
                            channel = p.video.channel.ifEmpty { it.channel })
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                flow.update { it.copy(loading = false, problem = Problem.of(e)) }
            }
        }
    }

    /** From the player or from yt-dlp, whoever is first. */
    fun duration(d: Double) = flow.update {
        when {
            d <= 0 -> it
            it.duration <= 0 -> it.copy(duration = d, start = 0.0, end = d)
            it.end >= it.duration - 0.05 -> it.copy(duration = d, end = d, start = min(it.start, d - GAP))   // still "to the end"
            else -> it.copy(duration = d, end = min(it.end, d), start = min(it.start, d - GAP))
        }
    }

    fun start(t: Double) = flow.update { it.copy(start = t.coerceIn(0.0, max(0.0, it.end - GAP))) }
    fun end(t: Double) = flow.update { it.copy(end = t.coerceIn(min(it.duration, it.start + GAP), max(it.duration, GAP))) }

    /** Start behind the end (or the other way round): the other one moves along instead of blocking. */
    fun startHere(t: Double) = flow.update {
        val s = t.coerceIn(0.0, max(0.0, it.duration - GAP))
        it.copy(start = s, end = if (it.end < s + GAP) it.duration else it.end)
    }

    fun endHere(t: Double) = flow.update {
        val e = t.coerceIn(min(GAP, it.duration), max(it.duration, GAP))
        it.copy(end = e, start = if (it.start > e - GAP) 0.0 else it.start)
    }

    fun wholeVideo() = flow.update { it.copy(start = 0.0, end = it.duration) }

    fun audio(on: Boolean) { prefs.edit().putBoolean("audio", on).apply(); flow.update { it.copy(audio = on) } }
    fun height(h: Int) { prefs.edit().putInt("height", h).apply(); flow.update { it.copy(height = h) } }
    fun kbps(k: Int) { prefs.edit().putInt("kbps", k).apply(); flow.update { it.copy(kbps = k) } }
    fun name(n: String) = flow.update { it.copy(name = n) }

    fun download() {
        val u = flow.value
        val p = u.probed ?: return
        ExportService.start(app, Job(p, if (u.whole) null else u.start, if (u.whole) null else u.end,
            u.audio, u.height, u.kbps, safeName(u.name).ifEmpty { u.autoName }))
    }

    fun updateYtdlp() {
        if (flow.value.updating) return
        flow.update { it.copy(updating = true) }
        viewModelScope.launch {
            val note = try {
                if (Engine.update(force = true)) "yt-dlp updated." else "yt-dlp is up to date."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Update failed: ${Problem.of(e).text}"
            }
            val v = runCatching { Engine.version() }.getOrDefault(flow.value.ytdlp)
            flow.update { it.copy(updating = false, ytdlp = v, note = note) }
        }
    }

    companion object {
        const val GAP = 0.1    // shortest clip
    }
}
