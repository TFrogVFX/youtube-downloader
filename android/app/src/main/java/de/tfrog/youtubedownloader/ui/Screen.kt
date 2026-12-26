package de.tfrog.youtubedownloader.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.tfrog.youtubedownloader.BuildConfig
import de.tfrog.youtubedownloader.Export
import de.tfrog.youtubedownloader.ExportService
import de.tfrog.youtubedownloader.Log
import de.tfrog.youtubedownloader.Model
import de.tfrog.youtubedownloader.Problem
import de.tfrog.youtubedownloader.Saved
import de.tfrog.youtubedownloader.Time
import de.tfrog.youtubedownloader.Ui

private val SHAPE = RoundedCornerShape(8.dp)

@Composable
fun Screen(model: Model, onDownload: () -> Unit) {
    val ui by model.ui.collectAsStateWithLifecycle()
    val export by ExportService.state.collectAsStateWithLifecycle()
    val busy = export is Export.Running

    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).widthIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LinkRow(ui, model)
            if (ui.note.isNotEmpty()) Text(ui.note, color = C.muted, fontSize = 13.sp)
            if (ui.id == null) Empty()
            else key(ui.id) { VideoPart(ui, model, busy) }
        }
        if (ui.id != null) Bottom(ui, export, model, onDownload)
        Footer(ui, model)
    }
}

// -------------------------------------------------------------------- link

@Composable
private fun LinkRow(ui: Ui, model: Model) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Field(ui.link, { model.link(it) }, "YouTube link", Modifier.weight(1f), KeyboardType.Uri, ImeAction.Go) {
            focus.clearFocus()
            model.paste(ui.link)
        }
        if (ui.link.isEmpty()) {
            Quiet("Paste") {
                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                model.paste(text.trim())
            }
        } else Quiet("Clear") { focus.clearFocus(); model.clear() }
    }
}

@Composable
private fun Empty() {
    Column(Modifier.fillMaxWidth().padding(top = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Save a video or just a piece of it", fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, color = C.text)
        Text("In the YouTube app, tap Share under a video and pick YouTube Downloader. Or copy a link and tap Paste.", color = C.muted)
    }
}

// -------------------------------------------------------------------- video, range, output

@Composable
private fun ColumnScope.VideoPart(ui: Ui, model: Model, busy: Boolean) {
    val player = remember { Player(model::duration) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    LaunchedEffect(ui.probed) {
        // a small file with picture and sound, in case YouTube doesn't allow its player for this video
        ui.probed?.video?.formats?.filter { it.video && it.audio && it.direct && it.height <= 480 }?.maxByOrNull { it.height }
            ?.let { player.fallback(it.url) }
    }
    val hasRange = ui.duration > 0 && !busy

    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(SHAPE).background(Color.Black), Alignment.Center) {
        if (!player.failed) player.View(ui.id!!, Modifier.fillMaxSize())
        if (!player.ready) {
            ui.picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (player.failed) Text("No preview for this video. The times below still work.",
                Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0xCC000000)).padding(10.dp), fontSize = 13.sp, color = C.text)
        }
    }

    if (ui.title.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(ui.title, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(listOf(ui.channel, if (ui.duration > 0) Time.short(ui.duration) else "").filter { it.isNotEmpty() }.joinToString(" · "),
            fontSize = 13.sp, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Timeline(ui.duration, ui.start, ui.end, player.time, hasRange, onDrag = { what, t, last ->
            when (what) {
                Grab.START -> { model.start(t); player.seek(model.ui.value.start, last) }
                Grab.END -> { model.end(t); player.seek(model.ui.value.end, last) }
                Grab.HEAD -> player.seek(t, last)
            }
        })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Quiet(if (player.playing) "Pause" else "Play", enabled = player.ready) { player.toggle() }
            Quiet("Play range", enabled = player.ready && !ui.whole) { player.range(ui.start, ui.end) }
            Text(Time.full(player.time), Modifier.weight(1f), color = C.text, fontSize = 15.sp, textAlign = TextAlign.End, style = NUMBERS)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TimeBox("Start", ui.start, hasRange, ui.duration, { model.startHere(it); player.seek(model.ui.value.start) }) { model.startHere(player.time) }
            TimeBox("End", ui.end, hasRange, ui.duration, { model.endHere(it); player.seek(model.ui.value.end) }) { model.endHere(player.time) }
        }
        Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (ui.duration <= 0) "" else if (ui.whole) "Whole video" else "Clip: ${Time.full(ui.length)}", Modifier.weight(1f), color = C.muted, fontSize = 14.sp)
            if (!ui.whole) TextButton(model::wholeVideo, enabled = !busy) { Text("Whole video", color = C.accentText) }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("File name", fontSize = 13.sp, color = C.muted)
        val focus = LocalFocusManager.current
        Field(ui.name, model::name, if (ui.title.isEmpty()) "Video title" else ui.autoName, Modifier.fillMaxWidth(), enabled = !busy) { focus.clearFocus() }
    }
}

@Composable
private fun RowScope.TimeBox(label: String, value: Double, enabled: Boolean, max: Double, onSet: (Double) -> Unit, onHere: () -> Unit) {
    var edit by remember { mutableStateOf(false) }
    Column(Modifier.weight(1f).background(C.panel, SHAPE).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).clickable(enabled, "Type the ${label.lowercase()} time", Role.Button) { edit = true }.padding(2.dp)) {
            Text(label, fontSize = 13.sp, color = C.muted)
            Text(Time.full(value), fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium, color = if (enabled) C.text else C.muted, style = NUMBERS)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Quiet("−", Modifier.width(40.dp), enabled, tight = true, says = "$label 0.1 seconds earlier") { onSet(value - 0.1) }
            Quiet("$label here", Modifier.weight(1f), enabled, tight = true, onClick = onHere)
            Quiet("+", Modifier.width(40.dp), enabled, tight = true, says = "$label 0.1 seconds later") { onSet(value + 0.1) }
        }
    }
    if (edit) TimeDialog(label, value, max, { edit = false }) { edit = false; onSet(it) }
}

@Composable
private fun TimeDialog(label: String, value: Double, max: Double, onClose: () -> Unit, onSet: (Double) -> Unit) {
    val first = Time.full(value)
    var text by remember { mutableStateOf(TextFieldValue(first, TextRange(0, first.length))) }
    val t = Time.parse(text.text)
    val ok = t != null && t <= max + 0.05
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(onClose, containerColor = C.panel, shape = RoundedCornerShape(12.dp),
        title = { Text("$label time", fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus).background(C.bg, SHAPE).border(1.dp, C.borderHi, SHAPE).padding(12.dp),
                    textStyle = TextStyle(C.text, 20.sp), cursorBrush = SolidColor(C.accentText), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (ok) onSet(t!!) }))
                Text(when {
                    t != null && !ok -> "The video ends at ${Time.full(max)}."
                    else -> "For example 1:05.5 or 90s"
                }, fontSize = 13.sp, color = if (t != null && !ok) C.error else C.muted)
            }
        },
        confirmButton = { TextButton({ onSet(t!!) }, enabled = ok) { Text("Set", color = if (ok) C.accentText else C.muted) } },
        dismissButton = { TextButton(onClose) { Text("Cancel", color = C.muted) } })
}

// -------------------------------------------------------------------- bottom: download, progress, result

@Composable
private fun Bottom(ui: Ui, export: Export, model: Model, onDownload: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().background(C.panel), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(16.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                export is Export.Running -> {
                    Text(export.text, color = C.text, fontSize = 14.sp, style = NUMBERS)
                    val bar = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                    if (export.progress == null) LinearProgressIndicator(bar, C.accent, C.panel2)
                    else LinearProgressIndicator({ export.progress }, bar, C.accent, C.panel2, gapSize = 0.dp, drawStopIndicator = {})
                    Quiet("Cancel", Modifier.fillMaxWidth()) { ExportService.cancel(context) }
                }
                ui.problem != null -> Trouble(ui.problem, if (ui.problem.final) null else model::retry)
                export is Export.Failed -> Trouble(export.problem, onDownload)
                export is Export.Done -> {
                    Result(export.saved)
                    TextButton({ ExportService.dismiss() }, Modifier.fillMaxWidth()) { Text("Make another one", color = C.accentText) }
                }
                else -> {
                    Output(ui, model)
                    Button(onDownload, Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = ui.probed != null, shape = SHAPE,
                        colors = ButtonDefaults.buttonColors(C.accent, Color.White, C.panel2, C.muted)) {
                        if (ui.loading) {
                            CircularProgressIndicator(Modifier.padding(end = 10.dp).height(16.dp).aspectRatio(1f), C.muted, 2.dp)
                            Text("Reading the video", fontSize = 16.sp)
                        } else {
                            val what = if (ui.audio) "Download MP3" else "Download MP4"
                            Text(if (ui.whole) what else "$what · ${Time.full(ui.length)}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/** MP4 or MP3 and how good – always visible above the button. */
@Composable
private fun Output(ui: Ui, model: Model) {
    val sizes = ui.probed?.video?.heights ?: listOf(1080, 720, 480, 360)
    val rates = listOf(320, 256, 192, 128)
    var open by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Choice(listOf("MP4 video", "MP3 audio"), if (ui.audio) 1 else 0, Modifier.weight(1f)) { model.audio(it == 1) }
        Box {
            val now = if (ui.audio) "${ui.kbps} kbps" else "${sizes.firstOrNull { it <= ui.height } ?: sizes.last()}p"
            Quiet("$now  ▾", Modifier.widthIn(min = 112.dp), says = "Quality $now") { open = true }
            DropdownMenu(open, { open = false }, containerColor = C.panel2) {
                for (q in if (ui.audio) rates else sizes) {
                    val name = if (ui.audio) "$q kbps" else "${q}p"
                    DropdownMenuItem({ Text(name, color = if (name == now) C.accentText else C.text) }, {
                        if (ui.audio) model.kbps(q) else model.height(q)
                        open = false
                    })
                }
            }
        }
    }
}

@Composable
private fun Result(s: Saved) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(s.name, color = C.text, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("Saved in ${s.folder}", color = C.muted, fontSize = 13.sp)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Quiet("Open", Modifier.weight(1f)) {
            try { context.startActivity(ExportService.viewIntent(s)) } catch (_: ActivityNotFoundException) {}
        }
        Quiet("Share", Modifier.weight(1f)) { context.startActivity(ExportService.shareIntent(s)) }
    }
}

@Composable
private fun Trouble(p: Problem, onRetry: (() -> Unit)?) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(p.text, color = C.error, fontWeight = FontWeight.SemiBold)
        if (p.hint.isNotEmpty()) Text(p.hint, color = C.muted, fontSize = 14.sp, maxLines = 5, overflow = TextOverflow.Ellipsis)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onRetry != null) Quiet("Try again", Modifier.weight(1f)) { onRetry() }
        Quiet("Copy details", Modifier.weight(1f)) {
            val head = "YouTube Downloader ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}"
            context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("details", head + "\n" + p.text + "\n" + Log.text()))
        }
    }
}

@Composable
private fun Footer(ui: Ui, model: Model) {
    Row(Modifier.fillMaxWidth().background(if (ui.id != null) C.panel else C.bg).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        val v = if (ui.ytdlp.isEmpty()) "" else " · yt-dlp ${ui.ytdlp}"
        Text(BuildConfig.VERSION_NAME + v, fontSize = 11.sp, color = C.muted)
        if (ui.ytdlp.isNotEmpty()) TextButton(model::updateYtdlp, enabled = !ui.updating, contentPadding = PaddingValues(8.dp, 0.dp)) {
            Text(if (ui.updating) "Updating" else "Update", fontSize = 11.sp, color = if (ui.updating) C.muted else C.accentText)
        }
        Spacer(Modifier.weight(1f).height(36.dp))
        Text("by tfrog", fontSize = 11.sp, color = C.muted)
    }
}

// -------------------------------------------------------------------- small parts

private val NUMBERS = TextStyle(fontFeatureSettings = "tnum")

@Composable
private fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier, type: KeyboardType = KeyboardType.Text,
    action: ImeAction = ImeAction.Done, enabled: Boolean = true, onDone: () -> Unit = {},
) {
    BasicTextField(value, onChange, modifier.heightIn(min = 46.dp).background(C.panel, SHAPE).border(1.dp, C.border, SHAPE), enabled = enabled,
        textStyle = TextStyle(C.text, 15.sp), cursorBrush = SolidColor(C.accentText), singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = action, autoCorrectEnabled = type != KeyboardType.Uri),
        keyboardActions = KeyboardActions(onDone = { onDone() }, onGo = { onDone() }),
        decorationBox = { inner ->
            Box(Modifier.padding(horizontal = 12.dp), Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, color = C.muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                inner()
            }
        })
}

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, tight: Boolean = false, says: String? = null, onClick: () -> Unit) {
    OutlinedButton(onClick, (if (says != null) modifier.semantics { contentDescription = says } else modifier).heightIn(min = if (tight) 42.dp else 46.dp), enabled, SHAPE,
        ButtonDefaults.outlinedButtonColors(if (tight) C.panel2 else C.panel, C.text, Color.Transparent, C.borderHi),
        border = BorderStroke(1.dp, C.border), contentPadding = PaddingValues(if (tight) 4.dp else 14.dp, 0.dp)) {
        Text(text, fontSize = 14.sp, maxLines = 1)
    }
}

@Composable
private fun Choice(options: List<String>, selected: Int, modifier: Modifier, onPick: (Int) -> Unit) {
    Row(modifier.background(C.panel, SHAPE).border(1.dp, C.border, SHAPE).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Box(Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(6.dp)).background(if (on) C.borderHi else Color.Transparent)
                .selectable(on, role = Role.RadioButton) { onPick(i) }, Alignment.Center) {
                Text(o, fontSize = 14.sp, maxLines = 1, color = if (on) C.text else C.muted, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}
