package app.com.tmlpocket.feature.game

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.annotation.RequiresApi
import app.com.tmlpocket.R

/** Gives the in-progress game load foreground priority while its activity is hidden. */
@RequiresApi(29)
class ModLoadingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val title = getString(R.string.background_mod_loading)
        val channel = NotificationChannel("mod-loading", title, NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val iconRes = app.com.tmlpocket.feature.settings.LauncherAppIcon.mipmapRes(
            app.com.tmlpocket.feature.settings.LauncherAppIcon.readSavedPreset(this)
        )
        val notification = Notification.Builder(this, channel.id)
            .setSmallIcon(iconRes)
            .setContentTitle(title)
            .setOngoing(true)
            .setProgress(0, 0, true)
            .build()
        startForeground(1, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        running = this
        if (!requested) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (running === this) running = null
        super.onDestroy()
    }

    companion object {
        // The service and Activity share the game process and main looper. A quick
        // switch back may arrive before Android delivers the service start.
        private var requested = false
        private var running: ModLoadingService? = null

        @JvmStatic fun begin(context: Context) {
            context.startForegroundService(Intent(context, ModLoadingService::class.java))
            requested = true
        }

        @JvmStatic fun end() {
            requested = false
            running?.stopSelf()
        }
    }
}
