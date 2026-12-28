package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.R

internal val mainRail = listOf(
    "home" to "Home",
    "games" to "Games",
    "mods" to "Mods",
    "manage" to "Manage",
    "controls" to "Controls",
    "settings" to "Settings",
)

internal fun mainRailRoute(page: String): String = when (page) {
    "steam", "gog", "instances", "versions", "installed-versions" -> "games"
    "workshop", "workshop-resources", "mod-projects" -> "mods"
    "textures", "packs", "players", "worlds" -> "manage"
    "about", "storage", "logs", "backups", "patches", "files" -> "settings"
    else -> page
}

internal fun routeIcon(route: String) = when (route) {
    "home" -> R.drawable.launcher_home
    "games", "versions", "instances" -> R.drawable.launcher_game
    "mods", "workshop" -> R.drawable.launcher_mod
    "manage" -> R.drawable.launcher_wrench
    "workshop-resources" -> R.drawable.launcher_wallpaper
    "browse", "downloads", "tasks" -> R.drawable.launcher_download
    "controls" -> R.drawable.launcher_sliders
    "settings", "about" -> R.drawable.launcher_settings
    "activity" -> R.drawable.launcher_reset
    "logs", "news" -> R.drawable.launcher_file
    "accounts", "steam", "gog" -> R.drawable.launcher_user
    "patches" -> R.drawable.launcher_patch
    "hoster" -> R.drawable.launcher_server
    else -> R.drawable.launcher_folder
}
