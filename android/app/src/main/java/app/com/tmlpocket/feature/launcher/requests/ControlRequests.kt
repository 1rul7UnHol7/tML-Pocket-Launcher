package app.com.tmlpocket.feature.launcher.requests

import app.com.tmlpocket.feature.files.FileBrowserAccess
import app.com.tmlpocket.feature.launcher.ControlLayoutArchive
import app.com.tmlpocket.feature.launcher.ControlLayoutPacks
import app.com.tmlpocket.feature.launcher.MobileControlsSettings
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal fun runControl(
    name: String,
    params: JSONObject,
    controlPacks: ControlLayoutPacks,
    mobileControls: MobileControlsSettings,
    fileBrowser: FileBrowserAccess,
): Any? = when (name) {
    "controls.save" -> mobileControls.save(params)
    "controls.packs.save" -> controlPacks.save(params, mobileControls)
    "controls.packs.apply" -> controlPacks.apply(params.getString("id"), mobileControls)
    "controls.packs.import" -> {
        val source = fileBrowser.repository().selection("control-layout", JSONArray().put(params)).single()
        source.inputStream().use { controlPacks.import(it, mobileControls, source.name) }
    }
    "controls.packs.export" -> {
        val folder = fileBrowser.repository().resolve(params.getString("root"), params.optString("path"), true)
        val source = controlPacks.forExport(params.getString("id"), mobileControls)
        val name = ControlLayoutArchive.filename(params.getString("name"))
        val target = File(folder, name)
        require(target.createNewFile()) { "A file with this name already exists. Choose a different name." }
        try {
            source.inputStream().use { input -> target.outputStream().use { input.copyTo(it) } }
        } catch (failure: Throwable) {
            target.delete()
            throw failure
        }
        JSONObject().put("completed", true).put("path", target.absolutePath)
    }
    "controls.packs.delete" -> controlPacks.delete(params.getString("id"), mobileControls)
    else -> error("Unknown launcher action: $name")
}
