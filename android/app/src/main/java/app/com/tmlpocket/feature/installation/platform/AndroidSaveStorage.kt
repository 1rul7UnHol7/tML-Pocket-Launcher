package app.com.tmlpocket.feature.installation.platform

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import app.com.tmlpocket.feature.installation.domain.SaveBackupRepository
import java.io.File
import java.nio.file.Path

internal fun androidSaveBackups(userData: File, backupRoot: File) =
    SaveBackupRepository(userData, backupRoot, ::flushDirectory)

private fun flushDirectory(path: Path) {
    val descriptor = Os.open(path.toString(), OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
    try {
        Os.fsync(descriptor)
    } catch (failure: ErrnoException) {
        // Some shared Android volumes cannot fsync directories.
        if (failure.errno !in setOf(OsConstants.EINVAL, OsConstants.EOPNOTSUPP, OsConstants.ENOSYS)) throw failure
    } finally {
        Os.close(descriptor)
    }
}
