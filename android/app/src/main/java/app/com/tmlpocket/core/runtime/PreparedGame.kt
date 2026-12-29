package app.com.tmlpocket.core.runtime

import app.com.tmlpocket.feature.installation.domain.TerrariaSource

data class PreparedGame(
    val assemblyPath: String,
    val runtimeRoot: String,
    val workingDirectory: String,
    val arguments: Array<String>,
    val tmlVersion: String,
    val tmlAssembly: String,
    val contentDirectory: String,
    val terrariaDirectory: String,
    val terrariaSource: TerrariaSource,
    val layoutArtDirectory: String,
    val userDataDirectory: String,
    val textureCacheDirectory: String? = null,
)
