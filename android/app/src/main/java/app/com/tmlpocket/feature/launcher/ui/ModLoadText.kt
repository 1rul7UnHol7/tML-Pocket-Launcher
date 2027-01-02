package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.core.localization.LocalizedInputs
// tML sends formatted headers in the game's language, independent of the launcher locale.
// Several headers share a progress bucket, so the stage number alone loses information.
private fun headerKey(value: String): String = value.trim().trimEnd('.', '…', ':', '：', ' ').lowercase()

private val modHeaders = buildMap {
    fun header(source: String, vararg aliases: String) {
        put(headerKey(source), source)
        aliases.forEach { put(headerKey(it), source) }
    }
    LocalizedInputs.rows("mod-headers.tsv").forEach { row ->
        row.drop(1).forEach { alias -> put(headerKey(alias), row.first()) }
    }
    header("Finding mods…", "Finding Mods", "Buscando mods", "Encontrando Mods", "Поиск модов", "Mods finden", "Listage des Mods", "Szukanie modów")
    header("Loading assemblies", "Sandboxing", "Sandboxing Mods", "Aislando", "Isolando", "Загрузка сборки", "Compatibilisation", "Kompatybilizowanie")
    header("Initializing mods…", "Constructing Mods", "Instantiating Mods", "Instanciando mods", "Построение модов", "Mods instanziieren", "Instanciation des Mods", "Tworzenie modów")
    header("Unloading mods…", "Unloading", "Unloading Mods", "Desactivando", "Descarregando", "Выгрузка", "Entlade Mod", "Rozładowywanie")
    header("Loading mods…", "Loading Mods")
    header("Reloading mods…", "Reloading mods")
    header("Adding content…", "Adding Content", "Cargando mod", "Carregando", "Добавление ресурсов", "Lade Mod", "Lancement du Mod", "Dodawanie zawartości")
    header("Resizing arrays…", "Resizing", "Resizing Arrays", "Redimensionando", "Изменение размеров", "Größenänderung", "Zmiana rozmiaru")
    header("Configuring content…", "Configuring Content", "Setting up Content", "Configurando contenido", "Configurando Conteúdo", "Настройка ресурсов", "Inhalt konfigurieren", "Konfigurowanie zawartości")
    header("Finalizing content…", "Finalizing Content", "Completando contenido", "Finalizando Conteúdo", "Завершение настройки", "Inhalt finalisieren", "Finalizowanie zawartości")
    header("Finishing resource loading…", "Finishing Resource Loading", "Finalizando carga de recursos", "Terminando o Carregamento de Recursos", "Завершение загрузки ресурсов", "Stelle Ressourcen-Ladevorgang fertig", "Finalisation du chargement des ressources", "Kończenie ładowania zasobów")
    header("Adding recipes…", "Adding Recipes", "Añadiendo recetas", "Adicionando Receitas", "Добавление рецептов", "Füge Rezepte hinzu", "Ajout des recettes d'artisanat", "Dodawanie receptur")
    header("Compiling shaders…", "Compiling Shaders")
    header("Returning to the mods menu…", "Returning to Mods menu")
    header("Cleaning up…", "Cleaning up")
    header("Finishing cleanup…", "Finishing cleanup")
    header("Canceling…", "Cancelling", "Canceling")
}

internal fun ModLoadSnapshot.localized(t: (String) -> String): ModLoadSnapshot {
    fun translate(value: String) = t(modHeaders[headerKey(value)] ?: value)
    val label = when {
        cancelling -> t("Canceling…")
        stageLabel.isNotBlank() -> translate(stageLabel)
        isShaderStage -> t("Compiling shaders…")
        reload -> t("Reloading mods…")
        else -> t("Loading mods…")
    }
    val detail = when {
        sub.isBlank() -> ""
        cancelling && sub.startsWith("Cleaning up · ") -> t("Cleaning up…") + " · " + translate(sub.substringAfter(" · "))
        cancelling && sub.startsWith("Finishing ") && sub.endsWith("...") && sub != "Finishing cleanup..." ->
            t("Finishing {mod}…").replace("{mod}", sub.removePrefix("Finishing ").removeSuffix("..."))
        else -> translate(sub)
    }
    return copy(stageLabel = label, sub = detail)
}
