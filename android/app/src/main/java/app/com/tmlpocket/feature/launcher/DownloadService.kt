package app.com.tmlpocket.feature.launcher

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.com.tmlpocket.R

/** Same process as the queue. Only hold foreground priority while a batch is active. */
class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channel = "launcher-downloads"
        val title = getString(R.string.background_download)
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(channel, title, NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.app_name)).setContentText(title)
            .setOngoing(true).setOnlyAlertOnce(true).setProgress(0, 0, true)
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            notification.setContentIntent(PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE))
        }
        try {
            startForeground(42, notification.build())
            running = this
            if (!requested) stopSelf(startId)
        } catch (e: RuntimeException) {
            Log.w("tMLPocketLauncher", "Download foreground priority unavailable", e)
            requested = false
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        if (running === this) running = null
        super.onDestroy()
    }

    companion object {
        // All callers and service callbacks run on the main looper.
        private var requested = false
        private var running: DownloadService? = null

        fun begin(context: Context) {
            if (requested) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
                requested = true
            } catch (e: RuntimeException) {
                Log.w("tMLPocketLauncher", "Cannot start download service", e)
            }
        }

        fun end() {
            requested = false
            running?.stopSelf()
        }
    }
}
