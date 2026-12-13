package app.com.tmlpocket.feature.installation

import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

/** Matches PlayerPreviewStorage.ModStamp. A TMOD header includes the package content hash. */
internal object PlayerModStamp {
    fun read(userData: File): String {
        val mods = File(userData, "Mods").toPath()
        val rows = ArrayList<String>()
        var enabled = ""
        val sha = MessageDigest.getInstance("SHA-256")
        fun digest(bytes: ByteArray): String = sha.digest(bytes).joinToString("") {
            (it.toInt() and 255).toString(16).padStart(2, '0')
        }
        if (!Files.notExists(mods, NOFOLLOW_LINKS)) {
            require(Files.isDirectory(mods, NOFOLLOW_LINKS))
            Files.newDirectoryStream(mods).use { files ->
                for (path in files) {
                    val name = path.fileName.toString()
                    val config = name == "enabled.json"
                    if (!config && !name.endsWith(".tmod",true)) continue
                    val attr = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                    require(attr.isRegularFile && rows.size <= 4096)
                    if (config) require(attr.size() in 1L..262144L)
                    val bytes = ByteArray(if (config) attr.size().toInt() else minOf(128L,attr.size()).toInt())
                    DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS)).use { it.readFully(bytes) }
                    if (config) enabled = digest(bytes)
                    else rows.add("$name\u0000${attr.size()}\u0000${attr.lastModifiedTime().toMillis()}\u0000${digest(bytes)}\n")
                }
            }
        }
        rows.sort()
        return digest((enabled + "\n" + rows.joinToString("")).toByteArray(Charsets.UTF_8))
    }
}
