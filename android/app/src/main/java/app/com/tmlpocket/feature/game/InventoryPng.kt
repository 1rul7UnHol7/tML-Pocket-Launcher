package app.com.tmlpocket.feature.game

import java.io.InputStream

// The native bridge expects a byte count, -1 for an unreadable document or -2 for oversize.
internal fun readInventoryPng(
    buffer: ByteArray,
    onFailure: (Exception) -> Unit,
    open: () -> InputStream?,
): Int = try {
    open()?.use { stream ->
        var size = 0
        while (size < buffer.size) {
            val count = stream.read(buffer, size, buffer.size - size)
            if (count < 0) return@use size
            if (count == 0) return@use -1
            size += count
        }
        if (stream.read() == -1) size else -2
    } ?: -1
} catch (failure: Exception) {
    // Document providers can fail on open, read or close, including after a grant is revoked.
    onFailure(failure)
    -1
}
