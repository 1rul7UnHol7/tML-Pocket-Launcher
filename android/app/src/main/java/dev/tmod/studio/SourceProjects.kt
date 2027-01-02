package dev.tmod.studio

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import app.com.tmlpocket.feature.installation.platform.GameStorage
import java.io.File
import java.nio.file.Files

internal class SourceProjects(private val context: Context) {
    private val root = File(GameStorage(context).userData(), "ModSources")
    private val workspace = Workspace(context)

    private fun directory(): File {
        check(!Files.isSymbolicLink(root.toPath()) && (root.isDirectory || root.mkdirs())) { "Cannot access ModSources for this instance" }
        return root
    }

    fun list(): List<File> = requireNotNull(directory().listFiles()) { "Could not read the source folder" }
        .filter { !it.name.startsWith('.') && !Files.isSymbolicLink(it.toPath()) && File(it, "build.txt").isFile }
        .sortedBy { it.name.lowercase() }

    fun create(name: String) {
        require(name.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,63}"))) { "Start the name with a letter or underscore and use only letters, digits and underscores." }
        publish(name) { workspace.scaffold(it, name) }
    }

    fun import(uri: Uri) {
        val source = requireNotNull(DocumentFile.fromTreeUri(context, uri))
        require(source.findFile("build.txt")?.isFile == true) { "Select a source folder containing build.txt" }
        publish(requireNotNull(source.name)) { workspace.copyTree(source, it) }
    }

    private fun publish(name: String, fill: (DocumentFile) -> Unit) {
        require(name.isNotBlank() && !name.startsWith('.') && name.none { it == '/' || it == '\\' || it.code < 32 }) { "Invalid project folder name" }
        val parent = directory()
        val dest = File(parent, name)
        check(!dest.exists()) { "A project with that name already exists in this instance." }
        val temp = Files.createTempDirectory(parent.toPath(), ".import-").toFile()
        try {
            fill(DocumentFile.fromFile(temp))
            check(File(temp, "build.txt").isFile) { "Missing project build.txt" }
            Files.move(temp.toPath(), dest.toPath())
        } finally {
            temp.deleteRecursively()
        }
    }
}
