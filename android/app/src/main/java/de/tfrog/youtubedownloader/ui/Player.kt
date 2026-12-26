package de.tfrog.youtubedownloader.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import java.util.Locale

/** The preview: YouTube's player in a web view, controlled by the app. */
@Stable
class Player(private val onDuration: (Double) -> Unit) {
    var time by mutableDoubleStateOf(0.0)
        private set
    var playing by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var web: WebView? = null
    private var stream: String? = null     // small stream of the same video, if YouTube doesn't allow the embedded player
    private var usingStream = false
    private var held = 0L                  // the player reports its old time for a moment after a jump

    /** The page only hands over numbers, so it doesn't matter that YouTube's frame could call these too. */
    @Suppress("unused")
    inner class Bridge {
        @JavascriptInterface
        fun ready() = ui { ready = true }

        @JavascriptInterface
        fun duration(d: Double) = ui { onDuration(d) }

        @JavascriptInterface
        fun time(t: Double) = ui { if (System.currentTimeMillis() > held) time = t }

        @JavascriptInterface
        fun playing(on: Boolean) = ui { playing = on }

        @JavascriptInterface
        fun failed(code: Int) = ui { fail() }
    }

    private fun ui(f: () -> Unit) {
        web?.post(f)
    }

    private fun fail() {
        playing = false
        ready = false
        val s = stream
        if (s != null && !usingStream) {
            usingStream = true
            js("file(${JSONObject.quote(s)})")
        } else failed = true
    }

    fun fallback(url: String?) {
        stream = url
        if (failed && url != null && !usingStream) {
            failed = false
            fail()
        }
    }

    fun toggle() = js(if (playing) "pause()" else "play()")
    fun pause() = js("pause()")
    fun range(a: Double, b: Double) {
        time = a
        js("range(${num(a)},${num(b)})")
    }

    fun seek(t: Double, last: Boolean = true) {
        time = t
        held = System.currentTimeMillis() + 350
        js("seek(${num(t)},$last)")
    }

    private fun num(d: Double) = String.format(Locale.ROOT, "%.3f", d)
    private fun js(code: String) {
        web?.evaluateJavascript(code, null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    fun View(id: String, modifier: Modifier) {
        AndroidView(
            modifier = modifier,
            factory = { c ->
                WebView(c).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(android.graphics.Color.BLACK)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        // taps on YouTube's logo or suggestions stay in the app
                        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.isForMainFrame
                    }
                    addJavascriptInterface(Bridge(), "App")
                    web = this
                    // YouTube wants to know which app embeds the player: https://<app id>
                    val origin = "https://" + c.packageName.lowercase(Locale.ROOT)
                    val page = c.assets.open("player.html").bufferedReader().use { it.readText() }
                        .replace("__ID__", id).replace("__ORIGIN__", origin)
                    loadDataWithBaseURL("$origin/", page, "text/html", "utf-8", null)
                }
            },
            onRelease = {
                if (web === it) web = null
                it.destroy()
            },
        )
    }
}
