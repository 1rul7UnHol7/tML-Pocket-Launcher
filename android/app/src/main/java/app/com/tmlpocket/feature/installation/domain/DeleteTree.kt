package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal fun deleteTree(file: File) {
    if (!Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return
    // Never follow links even if another process modified a previous installation.
    Files.walkFileTree(
        file.toPath(),
        object : SimpleFileVisitor<Path>() {
            override fun visitFile(
                path: Path,
                attributes: BasicFileAttributes,
            ): FileVisitResult {
                Files.delete(path)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(
                path: Path,
                failure: IOException?,
            ): FileVisitResult {
                if (failure != null) throw failure
                Files.delete(path)
                return FileVisitResult.CONTINUE
            }
        },
    )
}
