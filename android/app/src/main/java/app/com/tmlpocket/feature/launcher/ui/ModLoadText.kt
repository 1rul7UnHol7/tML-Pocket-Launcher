package app.com.tmlpocket.feature.launcher.ui

// tML sends formatted headers in the game's language, independent of the launcher locale.
// Several headers share a progress bucket, so the stage number alone loses information.
private fun headerKey(value: String): String = value.trim().trimEnd('.', '…', ':', '：', ' ').lowercase()

private val modHeaders = buildMap {
    fun header(source: String, vararg aliases: String) {
        put(headerKey(source), source)
        aliases.forEach { put(headerKey(it), source) }
    }
    header("查找模组…", "Finding Mods", "Buscando mods", "Encontrando Mods", "Поиск модов", "Mods finden", "Listage des Mods", "Szukanie modów")
    header("加载程序集", "Sandboxing", "Sandboxing Mods", "Aislando", "Isolando", "Загрузка сборки", "Compatibilisation", "Kompatybilizowanie")
    header("初始化模组…", "初始化", "Constructing Mods", "Instantiating Mods", "Instanciando mods", "Построение модов", "Mods instanziieren", "Instanciation des Mods", "Tworzenie modów")
    header("正在卸载模组…", "卸载中", "Unloading", "Unloading Mods", "Desactivando", "Descarregando", "Выгрузка", "Entlade Mod", "Rozładowywanie")
    header("正在加载模组…", "Loading Mods")
    header("正在重新加载模组…", "Reloading mods")
    header("正在添加内容…", "自动加载中", "Adding Content", "Cargando mod", "Carregando", "Добавление ресурсов", "Lade Mod", "Lancement du Mod", "Dodawanie zawartości")
    header("正在调整数组大小…", "增容中", "Resizing", "Resizing Arrays", "Redimensionando", "Изменение размеров", "Größenänderung", "Zmiana rozmiaru")
    header("正在配置内容…", "特殊调整内容", "Configuring Content", "Setting up Content", "Configurando contenido", "Configurando Conteúdo", "Настройка ресурсов", "Inhalt konfigurieren", "Konfigurowanie zawartości")
    header("正在完成内容设置…", "完成最后步骤", "Finalizing Content", "Completando contenido", "Finalizando Conteúdo", "Завершение настройки", "Inhalt finalisieren", "Finalizowanie zawartości")
    header("正在完成资源加载…", "资源加载完成", "Finishing Resource Loading", "Finalizando carga de recursos", "Terminando o Carregamento de Recursos", "Завершение загрузки ресурсов", "Stelle Ressourcen-Ladevorgang fertig", "Finalisation du chargement des ressources", "Kończenie ładowania zasobów")
    header("正在添加合成配方…", "添加合成配方", "Adding Recipes", "Añadiendo recetas", "Adicionando Receitas", "Добавление рецептов", "Füge Rezepte hinzu", "Ajout des recettes d'artisanat", "Dodawanie receptur")
    header("正在编译着色器…", "Compiling Shaders")
    header("正在返回模组菜单…", "Returning to Mods menu")
    header("正在清理…", "Cleaning up")
    header("正在完成清理…", "Finishing cleanup")
    header("正在取消…", "Cancelling", "Canceling")
}

internal fun ModLoadSnapshot.localized(t: (String) -> String): ModLoadSnapshot {
    fun translate(value: String) = t(modHeaders[headerKey(value)] ?: value)
    val label = when {
        cancelling -> t("正在取消…")
        stageLabel.isNotBlank() -> translate(stageLabel)
        isShaderStage -> t("正在编译着色器…")
        reload -> t("正在重新加载模组…")
        else -> t("正在加载模组…")
    }
    val detail = when {
        sub.isBlank() -> ""
        cancelling && sub.startsWith("Cleaning up · ") -> t("正在清理…") + " · " + translate(sub.substringAfter(" · "))
        cancelling && sub.startsWith("Finishing ") && sub.endsWith("...") && sub != "Finishing cleanup..." ->
            t("正在结束 {mod}…").replace("{mod}", sub.removePrefix("Finishing ").removeSuffix("..."))
        else -> translate(sub)
    }
    return copy(stageLabel = label, sub = detail)
}
