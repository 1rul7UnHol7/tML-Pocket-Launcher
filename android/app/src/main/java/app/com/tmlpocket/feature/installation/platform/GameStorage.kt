package app.com.tmlpocket.feature.installation.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import app.com.tmlpocket.feature.installation.domain.GamePackageInstaller
import app.com.tmlpocket.feature.installation.domain.PackageZipReader
import app.com.tmlpocket.feature.installation.domain.SteamGameLibrary
import app.com.tmlpocket.feature.installation.domain.deleteTree
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.CancellationException

internal fun hasSharedStorageAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else
        context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED

internal class GameStorage(private val context: Context) {
    private val preferences = context.getSharedPreferences("game-storage", Context.MODE_PRIVATE)
    val sharedEnabled: Boolean get() = preferences.getBoolean("shared", false)
    val granted: Boolean get() = hasSharedStorageAccess(context)

    @Suppress("DEPRECATION")
    val sharedRoot: File get() = File(Environment.getExternalStorageDirectory(), "tML Pocket Launcher")
    val sharedExists: Boolean get() = granted && SharedGameMigration.isManaged(sharedRoot.toPath())

    fun root(): File {
        if (!sharedEnabled) return context.filesDir
        requireSharedAccess()
        return sharedRoot.also { SharedGameMigration.openExisting(it.toPath()) }
    }

    private fun requireSharedAccess() {
        check(granted) { "Restore file access to use the shared game folder." }
        check(Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED) {
            "Device storage is unavailable or read-only. Try again when it is writable."
        }
    }

    fun instances() = GameInstances(root())

    fun userData() = instances().userData()

    fun installer(): GamePackageInstaller = packageInstaller(packageRoot, SteamGameLibrary(context.noBackupFilesDir))

    val packageRoot: File get() = File(context.filesDir, "game-packages")

    fun preparePackages(cancelled: () -> Boolean, progress: (String, Int) -> Unit) {
        val shared = if (sharedEnabled) root() else null
        SharedGameMigration.relocatePackages(context.filesDir, shared, packageRoot, cancelled, progress)
    }

    fun enableShared(cancelled: () -> Boolean, gameStopped: () -> Boolean) {
        requireSharedAccess()
        SharedGameMigration.prepare(context.filesDir, sharedRoot, cancelled, sharedEnabled, context.packageName, gameStopped)
        val instances = GameInstances(sharedRoot)
        instances.ensureModsDirectory(GameInstances.DEFAULT)
        val active = instances.activeId()
        if (active != GameInstances.DEFAULT) instances.ensureModsDirectory(active)
        check(preferences.edit().putBoolean("shared", true).commit()) { "Could not save the game storage setting." }
    }
}

internal object SharedGameMigration {
    private const val MARKER = ".tml-pocket-storage"
    private val entries = listOf("userdata", "instances", "instances.json", "backups")
    private val packageEntries = listOf("games", "installed-packages.json")
    private const val CLEANUP = ".legacy-package-origin"

    fun relocatePackages(
        privateRoot: File,
        sharedRoot: File?,
        destination: File,
        cancelled: () -> Boolean,
        progress: (String, Int) -> Unit,
    ) {
        val target = destination.toPath()
        val cleanup = target.resolve(CLEANUP)
        if (!Files.exists(target, NOFOLLOW_LINKS)) {
            val source = sharedRoot?.takeIf { root ->
                packageEntries.any { Files.exists(root.toPath().resolve(it), NOFOLLOW_LINKS) } ||
                    File(root, ".package-install-transaction.json").isFile
            } ?: privateRoot
            val staging = Files.createTempDirectory(target.parent, ".game-package-migration-")
            try {
                packageInstaller(source).recoverBeforeRelocation()
                if (packageEntries.any { File(source, it).exists() }) progress("Migrating game assets…", -1)
                for (name in packageEntries) {
                    copyEntry(source.toPath().resolve(name), staging.resolve(name), cancelled)
                }
                Files.write(staging.resolve(CLEANUP), byteArrayOf(if (source == sharedRoot) 1 else 0))
                if (cancelled()) throw CancellationException("Operation canceled.")
                Files.move(staging, target, ATOMIC_MOVE)
            } finally {
                if (Files.exists(staging, NOFOLLOW_LINKS)) removeTree(staging)
            }
        }
        check(Files.isDirectory(target, NOFOLLOW_LINKS)) { "Invalid game asset directory." }
        if (!Files.isRegularFile(cleanup, NOFOLLOW_LINKS)) return
        val source = if (Files.readAllBytes(cleanup).single() == 1.toByte()) sharedRoot ?: return else privateRoot
        for (name in packageEntries) {
            val legacy = source.toPath().resolve(name)
            if (Files.exists(legacy, NOFOLLOW_LINKS)) removeTree(legacy)
        }
        Files.delete(cleanup)
    }

    fun isManaged(directory: Path): Boolean =
        Files.isDirectory(directory, NOFOLLOW_LINKS) &&
            Files.isRegularFile(directory.resolve(MARKER), NOFOLLOW_LINKS)

    fun openExisting(directory: Path) {
        check(!Files.notExists(directory, NOFOLLOW_LINKS)) {
            "The tML Pocket Launcher folder is missing. Put the original folder back in internal storage, or recreate it from Game directories."
        }
        check(Files.isDirectory(directory, NOFOLLOW_LINKS)) {
            "Cannot open the tML Pocket Launcher folder. Check file access and whether a file has the same name."
        }
        if (!isManaged(directory)) {
            // File managers and backups can omit dotfiles. Recognize the existing
            // launcher layout before restoring the marker; leave unrelated folders alone.
            val userData = directory.resolve("userdata")
            val hasGameData = Files.isDirectory(userData, NOFOLLOW_LINKS) &&
                listOf("Mods", "Players", "Worlds").any { Files.isDirectory(userData.resolve(it), NOFOLLOW_LINKS) }
            check(hasGameData || Files.isRegularFile(directory.resolve("instances.json"), NOFOLLOW_LINKS) &&
                Files.isDirectory(directory.resolve("instances"), NOFOLLOW_LINKS)) {
                "A folder already occupies the shared game path."
            }
            GameInstances(directory.toFile()).activeId()
            try {
                Files.createFile(directory.resolve(MARKER))
            } catch (e: FileAlreadyExistsException) {
                check(isManaged(directory)) { "The shared folder marker is invalid. Check the .tml-pocket-storage file." }
            } catch (e: IOException) {
                throw IllegalStateException("Cannot write to the shared game folder. Check file access and write permissions for this folder.", e)
            }
        }
        // Android storage providers can reject access(W_OK) even when a
        // create/write operation is allowed. Verify the operation in that case.
        if (!directory.toFile().canWrite()) {
            try {
                val probe = Files.createTempFile(directory, ".tml-write-", ".tmp")
                try { Files.write(probe, byteArrayOf(1)) } finally { Files.delete(probe) }
            } catch (e: IOException) {
                throw IllegalStateException("Cannot write to the shared game folder. Check file access and write permissions for this folder.", e)
            }
        }
    }

    // A second build can use the same folder. Its first launch is not a reinstall of the owner.
    private fun ownedBy(directory: Path, packageName: String): Boolean {
        if (!isManaged(directory)) return false
        val marker = directory.resolve(MARKER)
        val owner = packageName.toByteArray()
        return when (Files.size(marker)) {
            0L -> packageName == "app.com.tmlpocket" // Legacy release marker.
            owner.size.toLong() -> Files.readAllBytes(marker).contentEquals(owner)
            else -> false
        }
    }

    fun prepare(
        source: File,
        destination: File,
        cancelled: () -> Boolean,
        alreadyShared: Boolean,
        packageName: String,
        gameStopped: () -> Boolean,
    ) {
        val target = destination.toPath()
        if (cancelled()) throw CancellationException("Operation canceled.")
        if (Files.exists(target, NOFOLLOW_LINKS)) {
            // App updates retain the private preference. Reinstalling or clearing app data loses it.
            // Never purge a folder that is only being recognized or migrated for the first time.
            val reset = !alreadyShared && ownedBy(target, packageName)
            openExisting(target)
            if (reset) {
                check(gameStopped()) { "Close the game and server before resetting settings." }
                GameInstances(destination).resetForFreshInstall(cancelled)
                // Do not migrate obsolete shared game packages back into a clean installation.
                for (name in packageEntries + ".package-install-transaction.json") deleteTree(File(destination, name))
            }
            return
        }
        val staging = Files.createTempDirectory(target.parent, ".tml-storage-")
        try {
            for (name in entries) {
                copyEntry(source.toPath().resolve(name), staging.resolve(name), cancelled)
            }
            val instances = GameInstances(staging.toFile())
            instances.ensureModsDirectory(GameInstances.DEFAULT)
            val active = instances.activeId()
            if (active != GameInstances.DEFAULT) instances.ensureModsDirectory(active)
            if (cancelled()) throw CancellationException("Operation canceled.")
            Files.createFile(staging.resolve(".nomedia"))
            Files.write(staging.resolve(MARKER), packageName.toByteArray())
            check(!Files.exists(target, NOFOLLOW_LINKS)) { "The shared game folder already exists. Try again." }
            Files.move(staging, target, ATOMIC_MOVE)
        } finally {
            if (Files.exists(staging, NOFOLLOW_LINKS)) removeTree(staging)
        }
    }

    private fun copyEntry(source: Path, destination: Path, cancelled: () -> Boolean) {
        if (!Files.exists(source, NOFOLLOW_LINKS)) return
        Files.walk(source).use { paths ->
            paths.forEach { path ->
                if (cancelled()) throw CancellationException("Operation canceled.")
                val copy = destination.resolve(source.relativize(path))
                val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                if (attributes.isDirectory) {
                    Files.createDirectory(copy)
                } else {
                    check(attributes.isRegularFile) { "The game folder contains an unsupported file." }
                    Files.copy(path, copy, NOFOLLOW_LINKS)
                    check(Files.size(copy) == attributes.size()) { "A game file could not be copied completely." }
                    Files.setLastModifiedTime(copy, attributes.lastModifiedTime())
                }
            }
        }
    }

    private fun removeTree(root: Path) {
        Files.walk(root).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
        }
    }
}

private fun packageInstaller(root: File, steam: SteamGameLibrary? = null) = GamePackageInstaller(
    root,
    if (Build.VERSION.SDK_INT < 26) PackageZipReader.LEGACY else PackageZipReader.COMMONS,
    steam,
)
