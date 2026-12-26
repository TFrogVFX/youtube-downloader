package de.tfrog.youtubedownloader.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.tfrog.youtubedownloader.Time
import kotlin.math.abs

enum class Grab { START, END, HEAD }

/** The whole video as a bar: the kept part is highlighted, the two handles set start and end, the line is the playhead. */
@Composable
fun Timeline(
    duration: Double, start: Double, end: Double, head: Double, enabled: Boolean,
    onDrag: (Grab, Double, Boolean) -> Unit, modifier: Modifier = Modifier,
) {
    val state by rememberUpdatedState(doubleArrayOf(duration, start, end))
    val moved by rememberUpdatedState(onDrag)
    Canvas(
        modifier.fillMaxWidth().height(52.dp)
            .semantics { contentDescription = "Range from ${Time.full(start)} to ${Time.full(end)}" }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val grip = GRIP.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val (dur, s, e) = state.let { Triple(it[0], it[1], it[2]) }
                    if (dur <= 0) return@awaitEachGesture
                    val w = size.width - 2 * grip
                    fun x(t: Double) = grip + (t / dur * w).toFloat()
                    val px = down.position.x
                    val ds = abs(px - (x(s) - grip / 2))
                    val de = abs(px - (x(e) + grip / 2))
                    val reach = 24.dp.toPx()
                    val what = when {
                        ds <= reach && (ds < de || ds == de && px < x(s)) -> Grab.START
                        de <= reach -> Grab.END
                        else -> Grab.HEAD
                    }
                    // the handle keeps its distance to the finger, so it doesn't jump when you touch it
                    val off = when (what) { Grab.START -> px - x(s); Grab.END -> px - x(e); Grab.HEAD -> 0f }
                    fun t(p: Float) = ((p - off - grip) / w).coerceIn(0f, 1f) * dur
                    var last = t(px)
                    if (what == Grab.HEAD) moved(what, last, false)
                    drag(down.id) { c ->
                        c.consume()
                        last = t(c.position.x)
                        moved(what, last, false)
                    }
                    moved(what, last, true)
                }
            }
    ) {
        val grip = GRIP.toPx()
        val w = size.width - 2 * grip
        val r = CornerRadius(6.dp.toPx())
        fun x(t: Double) = if (duration > 0) grip + (t / duration).coerceIn(0.0, 1.0).toFloat() * w else grip
        drawRoundRect(C.panel2, Offset(grip, 6.dp.toPx()), Size(w, size.height - 12.dp.toPx()), CornerRadius(4.dp.toPx()))
        if (duration <= 0) return@Canvas
        val a = x(start)
        val b = x(end)
        val hot = if (enabled) C.accent else C.borderHi
        drawRect(hot.copy(alpha = 0.32f), Offset(a, 0f), Size(b - a, size.height))
        drawRoundRect(hot, Offset(a - grip + 1.dp.toPx(), 1.dp.toPx()), Size(b - a + 2 * grip - 2.dp.toPx(), size.height - 2.dp.toPx()),
            r, style = Stroke(2.dp.toPx()))
        for (left in listOf(a - grip, b)) {
            drawRoundRect(hot, Offset(left, 0f), Size(grip, size.height), r)
            val cx = left + grip / 2
            drawLine(Color.White, Offset(cx, size.height * 0.36f), Offset(cx, size.height * 0.64f), 2.dp.toPx())
        }
        val h = x(head)
        drawLine(Color.White, Offset(h, 0f), Offset(h, size.height), 2.dp.toPx())
    }
}

private val GRIP = 16.dp
