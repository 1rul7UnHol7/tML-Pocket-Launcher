package app.com.tmlpocket.feature.launcher.requests

import app.com.tmlpocket.feature.installation.platform.GameStorage
import app.com.tmlpocket.feature.mods.DownloadedTextures
import app.com.tmlpocket.feature.mods.ModConfigRepository
import app.com.tmlpocket.feature.mods.ModRepository
import app.com.tmlpocket.feature.mods.ModRepository.Companion.strings
import org.json.JSONObject

internal fun runMod(
    name: String,
    params: JSONObject,
    mods: () -> ModRepository,
    gameStorage: GameStorage,
    gameRunning: () -> Boolean,
): Any? = when (name) {
    "mods.enable" -> {
        try {
            mods().setEnabled(
                params.getJSONArray("ids").strings().toSet(),
                params.getBoolean("enabled"),
            )
            true
        } catch (missing: ModRepository.MissingDependencies) {
            JSONObject().put("missingDependencies", JSONObject(missing.versions))
        }
    }
    "textures.manage" -> {
        check(params.getString("instance") == gameStorage.instances().activeId()) { "The active instance changed. Refresh the list." }
        DownloadedTextures(gameStorage.userData()).manage(
            params.getString("file"), params.getBoolean("archived"), params.getString("action"),
        )
    }
    "mods.delete" -> {
        mods().delete(params.getString("id"))
        true
    }
    "mods.configs.save" -> {
        check(!gameRunning()) { "Close the game before saving mod config" }
        ModConfigRepository.save(
            gameStorage.userData(),
            params.getString("file"),
            params.getString("content"),
        )
    }
    "mods.configs.reset" -> {
        check(!gameRunning()) { "Close the game before resetting mod config" }
        ModConfigRepository.reset(
            gameStorage.userData(),
            params.getString("file"),
        )
    }
    "packs.save" -> {
        val name = params.getString("name")
        val ids = params.optJSONArray("mods")
        if (ids == null) mods().savePack(name)
        else mods().savePack(name, (0 until ids.length()).map { ids.getString(it) })
    }
    "packs.apply" -> {
        mods().applyPack(params.getString("name"))
        true
    }
    "packs.delete" -> {
        mods().deletePack(params.getString("name"))
        true
    }
    "packs.export" -> mods().packs()
    else -> error("Unknown launcher action: $name")
}
