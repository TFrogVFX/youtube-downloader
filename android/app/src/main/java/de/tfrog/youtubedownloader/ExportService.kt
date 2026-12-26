package de.tfrog.youtubedownloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Export {
    data object Idle : Export
    data class Running(val title: String, val text: String, val progress: Float?) : Export
    data class Done(val saved: Saved) : Export
    data class Failed(val problem: Problem) : Export
}

/** Keeps the download running while you use other apps, with the progress in a notification. */
class ExportService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var work: kotlinx.coroutines.Job? = null
    private var shown = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channel(this)
        ServiceCompat.startForeground(this, RUNNING_ID, progress("Starting", null, ""), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (intent?.action == CANCEL) {
            work?.cancel() ?: finish(Export.Idle)
            return START_NOT_STICKY
        }
        val job = next
        next = null
        if (job == null || work?.isActive == true) {
            if (work?.isActive != true) finish(Export.Idle)
            return START_NOT_STICKY
        }
        // starts right here, so a cancel that comes at once still ends in finish()
        work = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = try {
                val saved = withContext(Dispatchers.IO) {
                    Exporter(applicationContext) { text, p -> report(job.title, text, p) }.run(job)
                }
                done(saved)
                Export.Done(saved)
            } catch (e: CancellationException) {
                Export.Idle
            } catch (e: Exception) {
                Log.add(e.toString())
                Export.Failed(Problem.of(e))
            }
            finish(result)
        }
        return START_NOT_STICKY
    }

    /** Android 15: background downloads may run 6 hours a day at most */
    override fun onTimeout(startId: Int, fgsType: Int) {
        work?.cancel()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun finish(result: Export) {
        flow.value = result
        work = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun report(title: String, text: String, p: Float?) {
        flow.value = Export.Running(title, text, p)
        val now = System.currentTimeMillis()
        if (now - shown < 700) return
        shown = now
        manager(this).notify(RUNNING_ID, progress(text, p, title))
    }

    private fun progress(text: String, p: Float?, title: String): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title.ifEmpty { getString(R.string.app_name) })
            .setContentText(text)
            .setProgress(100, ((p ?: 0f) * 100).toInt(), p == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open(this))
            .addAction(0, "Cancel", PendingIntent.getService(this, 1,
                Intent(this, ExportService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE))
            .build()

    private fun done(s: Saved) {
        val view = PendingIntent.getActivity(this, 2, viewIntent(s), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager(this).notify(DONE_ID, NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(s.name)
            .setContentText("Saved in ${s.folder}")
            .setAutoCancel(true)
            .setContentIntent(view)
            .build())
    }

    companion object {
        private const val CHANNEL = "downloads"
        private const val CANCEL = "cancel"
        private const val RUNNING_ID = 1
        private const val DONE_ID = 2
        private val flow = MutableStateFlow<Export>(Export.Idle)
        val state: StateFlow<Export> = flow
        private var next: Job? = null

        fun start(context: Context, job: Job) {
            if (flow.value is Export.Running) return
            next = job
            flow.value = Export.Running(job.title, "Starting", null)
            context.startForegroundService(Intent(context, ExportService::class.java))
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, ExportService::class.java).setAction(CANCEL))
        }

        /** For the tests: show this state */
        internal fun show(state: Export) {
            flow.value = state
        }

        fun dismiss() {
            if (flow.value !is Export.Running) flow.value = Export.Idle
        }

        fun viewIntent(s: Saved): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(s.uri, s.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        fun shareIntent(s: Saved): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND).setType(s.mime)
            .putExtra(Intent.EXTRA_STREAM, s.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)

        private fun open(c: Context) = PendingIntent.getActivity(c, 0,
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

        private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)

        private fun channel(c: Context) = manager(c).createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
    }
}
