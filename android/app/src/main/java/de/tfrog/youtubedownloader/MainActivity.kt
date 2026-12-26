package de.tfrog.youtubedownloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import de.tfrog.youtubedownloader.ui.AppTheme
import de.tfrog.youtubedownloader.ui.Screen

class MainActivity : ComponentActivity() {
    private val model: Model by viewModels()
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { model.download() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        if (savedInstanceState == null) shared(intent)
        setContent { AppTheme { Screen(model, onDownload = ::download) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shared(intent)
    }

    private fun shared(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.let { model.paste(it) }
    }

    /** The first time Android asks whether the progress may be shown as a notification. It downloads either way. */
    private fun download() {
        val ask = Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (ask && !getPreferences(0).getBoolean("asked", false)) {
            getPreferences(0).edit().putBoolean("asked", true).apply()
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else model.download()
    }
}
