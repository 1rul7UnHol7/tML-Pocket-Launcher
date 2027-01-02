package dev.tmod.studio

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.documentfile.provider.DocumentFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

data class Project(val name: String, val key: String, val sample: Boolean, val warning: String = "")
data class Entry(val path: String, val directory: Boolean) { val name get() = path.substringAfterLast('/') }
data class Source(val text: String, val version: String)

internal class Workspace(private val context: Context) {
    private val prefs = context.getSharedPreferences("workspace", Context.MODE_PRIVATE)
    private lateinit var root: DocumentFile

    fun restore(): Project {
        val saved = prefs.getString("tree", null)
        if (saved != null) runCatching {
            val tree = tree(Uri.parse(saved))
            root = prefs.getString("child", "")!!.takeIf { it.isNotEmpty() }?.let { tree.findFile(it) ?: error("Project moved") } ?: tree
            check(root.isDirectory && root.canRead())
            return project(false)
        }
        val sample = File(context.filesDir, "Starfall")
        if (!sample.exists()) {
            val pending = File(context.filesDir, "sample-staging")
            pending.deleteRecursively()
            check(pending.mkdir())
            scaffold(DocumentFile.fromFile(pending), sample.name)
            check(pending.renameTo(sample))
        }
        root = DocumentFile.fromFile(sample)
        return project(true).copy(warning = if (saved != null) "The previous project is inaccessible. Select its folder again." else "")
    }

    private fun project(sample: Boolean) = Project(root.name ?: "Mod project", root.uri.toString(), sample)
    fun openLocal(dir: File): Project {
        require(dir.isDirectory && File(dir, "build.txt").isFile) { "The project has moved or build.txt is missing" }
        root = DocumentFile.fromFile(dir)
        return project(false)
    }
    private fun tree(uri: Uri) = requireNotNull(DocumentFile.fromTreeUri(context, uri)) { "Folder inaccessible" }

    fun select(uri: Uri, action: String, name: String): Project {
        val parent = tree(uri)
        val child = when (action) {
            "export" -> requireNotNull(root.name)
            "new" -> name
            else -> ""
        }
        val selected = if (action == "open") {
            require(parent.findFile("build.txt")?.isFile == true) { "Select a mod project folder containing build.txt" }
            parent
        } else {
            require(child.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,63}"))) { "Use letters, digits and underscores. The name cannot start with a digit." }
            val dest = create(parent, child, true)
            try {
                if (action == "export") copyTree(root, dest) else scaffold(dest, child)
            } catch (e: Exception) { dest.delete(); throw e }
            dest
        }
        root = selected
        prefs.edit().putString("tree", uri.toString()).putString("child", child).apply()
        return project(false)
    }

    fun list(path: String): List<Entry> = resolve(path).listFiles().mapNotNull { file ->
        file.name?.takeUnless { it.startsWith('.') || it in setOf("bin","obj","compile_temp") }?.let {
            Entry(join(path, it), file.isDirectory)
        }
    }.sortedWith(compareBy<Entry> { !it.directory }.thenBy { it.name.lowercase() })

    fun add(parent: String, name: String, dir: Boolean): String {
        validate(name)
        create(resolve(parent), name, dir)
        return join(parent, name)
    }

    private fun join(parent: String, name: String) = if (parent.isEmpty()) name else "$parent/$name"
    private fun validate(name: String) = require(name.isNotBlank() && name !in listOf(".", "..") &&
        name.none { it == '/' || it == '\\' || it.code < 32 }) { "Invalid file name" }
    private fun resolve(path: String): DocumentFile = if (path.isEmpty()) root else
        path.split('/').fold(root) { dir, name ->
            validate(name)
            dir.findFile(name) ?: error("Could not find $path. Refresh the folder.")
        }

    private fun create(parent: DocumentFile, name: String, dir: Boolean): DocumentFile {
        require(parent.isDirectory && parent.findFile(name) == null) { "The folder is unavailable or the file already exists" }
        if (parent.uri.scheme == "file") {
            val out = File(parent.uri.path!!, name)
            check(if (dir) out.mkdir() else out.createNewFile()) { "Could not create item" }
            return DocumentFile.fromFile(out)
        }
        val file = (if (dir) parent.createDirectory(name) else parent.createFile("application/octet-stream", name))
            ?: error("Could not create item. Check folder write permissions.")
        if (file.name != name && (!file.renameTo(name) || file.name != name)) {
            file.delete()
            error("The document provider cannot use that file name")
        }
        return file
    }

    private val limit = 2 * 1024 * 1024
    private fun bytes(file: DocumentFile): ByteArray {
        require(file.isFile && file.length() <= limit) { "Choose a text file no larger than 2 MiB" }
        return requireNotNull(context.contentResolver.openInputStream(file.uri)).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(out.size() + count <= limit) { "File exceeds 2 MiB" }
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
    }

    private fun version(raw: ByteArray) = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(raw), Base64.NO_WRAP)
    fun read(path: String): Source {
        val raw = bytes(resolve(path))
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString()
        require('\u0000' !in text) { "This file is not UTF-8 text" }
        return Source(text, version(raw))
    }

    fun save(path: String, expected: String, text: String): String {
        val file = resolve(path)
        val raw = text.toByteArray()
        require(raw.size <= limit) { "File exceeds 2 MiB" }
        check(version(bytes(file)) == expected) { "The file on disk has changed. Save a copy of your edits before reopening it." }
        write(file, raw)
        check(bytes(file).contentEquals(raw)) { "Write incomplete. Your edits have been kept." }
        return version(raw)
    }

    private fun write(file: DocumentFile, raw: ByteArray) {
        requireNotNull(context.contentResolver.openOutputStream(file.uri, "rwt")) { "Cannot write to file" }.use { it.write(raw) }
    }
    internal fun copyTree(from: DocumentFile, to: DocumentFile) {
        for (entry in from.listFiles()) {
            val leaf = requireNotNull(entry.name)
            validate(leaf)
            if (leaf.startsWith('.') || leaf in setOf("bin", "obj", "compile_temp")) continue
            val dest = create(to, leaf, entry.isDirectory)
            if (entry.isDirectory) copyTree(entry, dest) else {
                requireNotNull(context.contentResolver.openInputStream(entry.uri)).use { input ->
                    requireNotNull(context.contentResolver.openOutputStream(dest.uri, "wt")).use { input.copyTo(it) }
                }
            }
        }
    }

    fun snapshotForBuild(): File {
        val name = requireNotNull(root.name)
        validate(name)
        val staging = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "studio-build-").toFile()
        fun copy(from: DocumentFile, to: File) {
            check(to.mkdir()) { "Could not create the build folder" }
            for (entry in from.listFiles()) {
                val leaf = requireNotNull(entry.name)
                validate(leaf)
                if (leaf.startsWith('.') || leaf in setOf("bin", "obj", "compile_temp")) continue
                val target = File(to, leaf)
                if (entry.isDirectory) copy(entry, target)
                else requireNotNull(context.contentResolver.openInputStream(entry.uri)).use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
            }
        }
        try {
            return File(staging, name).also { copy(root, it); check(File(it, "build.txt").isFile) { "Missing project build.txt" } }
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        }
    }

    internal fun scaffold(dir: DocumentFile, name: String) {
        fun text(parent: DocumentFile, file: String, source: String) = write(create(parent, file, false), source.toByteArray())
        text(dir, "build.txt", "displayName = $name\nauthor = Modder\nversion = 0.1\n")
        text(dir, "description.txt", "$name\n")
        text(dir, "$name.csproj", "<Project Sdk=\"Microsoft.NET.Sdk\">\n  <Import Project=\"..\\tModLoader.targets\" />\n</Project>\n")
        text(dir, "$name.cs", "using Terraria.ModLoader;\n\nnamespace @$name;\n\npublic class %sMod : Mod\n{\n}\n".format(name))
        val items = create(create(dir, "Content", true), "Items", true)
        val template = context.assets.open("Starblade.cs.template").bufferedReader().use { it.readText() }
        text(items, "Starblade.cs", template.replace("__MOD__", name))
    }
}
