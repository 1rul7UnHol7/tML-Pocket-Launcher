package app.com.tmlpocket.feature.files

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.com.tmlpocket.feature.launcher.LauncherSettings
import app.com.tmlpocket.feature.launcher.LauncherStrings
import app.com.tmlpocket.feature.launcher.ui.LauncherPopupHost
import app.com.tmlpocket.feature.launcher.ui.LauncherTheme
import app.com.tmlpocket.feature.launcher.ui.SharedFilePicker
import app.com.tmlpocket.feature.launcher.ui.applyLauncherImmersiveMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** In-app Activity result contract shared by the game and the launcher's save tools. */
class SaveFilePickerActivity : ComponentActivity() {
    private val access by lazy { FileBrowserAccess(this) }
    private var granted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val kind = intent.getStringExtra(KIND)?.takeIf { it in kinds } ?: return finish()
        val settings = LauncherSettings(this)
        val preferences = settings.read()
        val language = settings.localizedContext().resources.configuration.locales[0].language
        val strings = LauncherStrings(resources)
        fun label(text: String) = strings.translate(language, text)
        applyLauncherImmersiveMode(window)
        setContent {
            LauncherTheme(preferences) {
                LauncherPopupHost(preferences) {
                    SharedFilePicker(kind, ::finish, language = language, t = ::label, granted = granted,
                        rootsRequest = { withContext(Dispatchers.IO) { access.status() } },
                        listRequest = { withContext(Dispatchers.IO) { access.repository().list(it) } },
                        requestPermission = {
                            try { access.requestPermission(this, PERMISSION) }
                            catch (e: Exception) { Toast.makeText(this, label(e.localizedMessage.orEmpty()), Toast.LENGTH_LONG).show() }
                        }) { files, destination ->
                        val selection = withContext(Dispatchers.IO) {
                            val repository = access.repository()
                            if (kind == "backup-import") {
                                repository.selection(kind, files)
                                JSONObject().put("files", files)
                            } else {
                                repository.exportDirectory(destination.getString("root"), destination.getString("path"))
                                destination
                            }
                        }
                        setResult(RESULT_OK, Intent().putExtra(SELECTION, selection.toString()))
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        granted = access.granted()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION) granted = access.granted()
    }

    companion object {
        private const val KIND = "pickerKind"
        private const val SELECTION = "pickerSelection"
        private const val PERMISSION = 1
        private val kinds = setOf("backup-import", "backup-export")

        fun intent(context: Context, kind: String): Intent {
            require(kind in kinds)
            return Intent(context, SaveFilePickerActivity::class.java).putExtra(KIND, kind)
        }

        fun result(data: Intent?): JSONObject? = data?.getStringExtra(SELECTION)?.let(::JSONObject)
    }
}
