package app.com.tmlpocket.feature.stores.deck

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Keep the locally installed ARM64 client on its first build. */
internal object SteamClientPolicy {
    val arguments = listOf("-inhibitbootstrap", "-nobootstrapperupdate")
    private const val setting = "BootStrapperInhibitAll"

    fun configure(client: File) {
        val file = File(client, "steam.cfg")
        val original = if (file.exists()) file.readText() else ""
        val lines = original.lineSequence().filterNot {
            it.substringBefore('=').trim().equals(setting, ignoreCase = true)
        }.toList().dropLastWhile { it.isEmpty() }
        val content = (lines + "$setting=Enable").joinToString("\n", postfix = "\n")
        if (original == content) return
        val temp = File.createTempFile("steam-", ".cfg", client)
        try {
            temp.writeText(content)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}
