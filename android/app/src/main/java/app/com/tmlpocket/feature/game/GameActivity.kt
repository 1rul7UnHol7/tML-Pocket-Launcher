package app.com.tmlpocket.feature.game

import android.os.Bundle
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.system.Os
import app.com.tmlpocket.feature.stores.deck.DeckActivity
import app.com.tmlpocket.feature.stores.deck.DeckOnlineService
import java.io.File
import app.com.tmlpocket.BuildConfig
import app.com.tmlpocket.feature.stores.deck.SteamOnlineInstall

class GameActivity : org.libsdl.app.SDLActivity() {
    private var bound = false
    private val steam = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            setSteamAction {
                if (service.isBinderAlive) startActivity(DeckActivity.fromGame(this@GameActivity))
            }
        }

        override fun onNullBinding(name: ComponentName) = setSteamAction(null)
        override fun onBindingDied(name: ComponentName) = setSteamAction(null)

        override fun onServiceDisconnected(name: ComponentName) {
            setSteamAction(null)
            android.util.Log.w("DeckSession", "Steam session ended")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (BuildConfig.DECK_POCKET && intent.getBooleanExtra(SteamOnlineInstall.EXTRA, false)) {
            bound = bindService(Intent(this, DeckOnlineService::class.java), steam, BIND_AUTO_CREATE)
            if (bound) {
                val client = SteamOnlineInstall.directory(noBackupFilesDir)
                Os.setenv("TML_STEAM_CLIENT", client.absolutePath, true)
                Os.setenv("TML_STEAM_API", File(applicationInfo.nativeLibraryDir, "libsteam_api.so").path, true)
                Os.setenv("SteamAppId", "1281930", true)
            }
        }
        super.onCreate(savedInstanceState)
    }

    override fun onDestroy() {
        if (bound) unbindService(steam)
        super.onDestroy()
    }
}
