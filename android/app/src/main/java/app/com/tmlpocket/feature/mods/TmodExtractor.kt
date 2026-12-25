package app.com.tmlpocket.feature.mods

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInput
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class TmodArchiveInfo(
    val name: String,
    val version: String,
    val loaderVersion: String,
    val entryCount: Int,
    val unpackedBytes: Long,
    val packedBytes: Long,
    val codeCount: Int,
    val symbolCount: Int,
    val sourceCount: Int,
    val resourceCount: Int,
    val metadataCount: Int,
)

data class TmodExtractSelection(
    val code: Boolean = true,
    val symbols: Boolean = true,
    val sources: Boolean = true,
    val resources: Boolean = true,
    val metadata: Boolean = true,
    val report: Boolean = false,
) {
    val hasEntries: Boolean get() = code || symbols || sources || resources || metadata
}

data class TmodExtractResult(
    val info: TmodArchiveInfo,
    val extractedCount: Int,
    val extractedBytes: Long,
    val reportAdded: Boolean,
)

/** Validates a .tmod archive and extracts entries into a ZIP without loading it into memory. */
object TmodExtractor {
    private const val REPORT_NAME = "_file_sizes.txt"

    private enum class Kind { CODE, SYMBOL, SOURCE, RESOURCE, METADATA }

    private data class Entry(val path: String, val size: Int, val packed: Int, val kind: Kind)

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        var count: Long = 0L
            private set

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) count++
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val read = super.read(b, off, len)
            if (read > 0) count += read
            return read
        }

        override fun skip(n: Long): Long {
            val skipped = super.skip(n)
            if (skipped > 0) count += skipped
            return skipped
        }
    }

    fun inspect(file: File): TmodArchiveInfo {
        val fileLength = file.length()
        val buffered = BufferedInputStream(FileInputStream(file), 64 * 1024)
        val counting = CountingInputStream(buffered)
        val input = DataInputStream(counting)
        try {
            return parse(input, counting, fileLength).first
        } finally {
            input.close()
        }
    }

    fun extract(
        file: File,
        output: OutputStream,
        selection: TmodExtractSelection = TmodExtractSelection(),
    ): TmodExtractResult {
        require(selection.hasEntries) { "请至少选择一种要提取的内容" }
        val fileLength = file.length()
        val buffered = BufferedInputStream(FileInputStream(file), 64 * 1024)
        val counting = CountingInputStream(buffered)
        val input = DataInputStream(counting)
        try {
            val (info, entries) = parse(input, counting, fileLength)
            if (selection.report &&
                entries.any { selection.includes(it.kind) && it.path.equals(REPORT_NAME, ignoreCase = true) }
            ) {
                throw IllegalArgumentException("模组已包含 _file_sizes.txt，无法附加大小报告")
            }
            val report = StringBuilder()
            if (selection.report) {
                report.append(info.name).append(" v").append(info.version)
                    .append(" (tModLoader ").append(info.loaderVersion).append(")\n")
                report.append("status\tsize in bytes\tfile\n")
            }
            var extractedCount = 0
            var extractedBytes = 0L
            ZipOutputStream(BufferedOutputStream(output, 64 * 1024)).use { zip ->
                for (entry in entries) {
                    val included = selection.includes(entry.kind)
                    if (included) {
                        zip.putNextEntry(ZipEntry(entry.path))
                        if (entry.size == entry.packed) {
                            copyExact(input, zip, entry.packed.toLong())
                        } else {
                            inflateExact(input, zip, entry)
                        }
                        zip.closeEntry()
                        extractedCount++
                        extractedBytes = Math.addExact(extractedBytes, entry.size.toLong())
                    } else {
                        skipExact(input, entry.packed.toLong())
                    }
                    if (selection.report) {
                        report.append(if (included) "kept" else "skipped").append('\t')
                            .append(entry.size).append('\t').append(entry.path).append('\n')
                    }
                }
                if (selection.report) {
                    zip.putNextEntry(ZipEntry(REPORT_NAME))
                    zip.write(report.toString().toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                require(counting.count == fileLength) { "模组数据区不完整" }
            }
            return TmodExtractResult(info, extractedCount, extractedBytes, selection.report)
        } catch (error: EOFException) {
            throw IOException("模组长度不匹配或已损坏", error)
        } finally {
            input.close()
        }
    }

    private fun TmodExtractSelection.includes(kind: Kind): Boolean = when (kind) {
        Kind.CODE -> code
        Kind.SYMBOL -> symbols
        Kind.SOURCE -> sources
        Kind.RESOURCE -> resources
        Kind.METADATA -> metadata
    }

    private fun kindOf(path: String): Kind {
        if (path == "Info") return Kind.METADATA
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        val extension = if (dot > 0) name.substring(dot + 1).lowercase() else ""
        return when (extension) {
            "dll" -> Kind.CODE
            "pdb" -> Kind.SYMBOL
            "cs" -> Kind.SOURCE
            else -> Kind.RESOURCE
        }
    }

    private fun parse(
        input: DataInputStream,
        counting: CountingInputStream,
        fileLength: Long,
    ): Pair<TmodArchiveInfo, List<Entry>> {
        try {
            val magic = ByteArray(4).also(input::readFully)
            require(String(magic, Charsets.US_ASCII) == "TMOD") { "游戏模组格式无效" }
            val loader = readString(input)
            require(
                (loader.substringBefore('.').toIntOrNull() ?: 0) >= 1 || loader.startsWith("0.11")
            ) {
                "游戏模组格式过旧，请导入适用于新版 tModLoader 的模组"
            }
            input.readFully(ByteArray(20)) // hash
            input.readFully(ByteArray(256)) // signature
            val dataLength = readInt(input)
            require(dataLength >= 0 && fileLength - counting.count == dataLength.toLong()) {
                "模组长度不匹配或已损坏"
            }
            val name = readString(input)
            val version = readString(input)
            val count = readInt(input)
            require(count in 1..100_000) { "模组文件表超出限制" }
            val entries = ArrayList<Entry>(count)
            val seen = HashSet<String>(count * 4 / 3 + 1)
            var packedTotal = 0L
            var unpackedTotal = 0L
            var codeCount = 0
            var symbolCount = 0
            var sourceCount = 0
            var resourceCount = 0
            var metadataCount = 0
            repeat(count) {
                val path = readString(input)
                val size = readInt(input)
                val packed = readInt(input)
                require(size >= 0 && packed >= 0) { "模组文件长度无效" }
                validatePath(path)
                check(seen.add(path)) { "模组包含重复的文件路径" }
                val kind = kindOf(path)
                when (kind) {
                    Kind.CODE -> codeCount++
                    Kind.SYMBOL -> symbolCount++
                    Kind.SOURCE -> sourceCount++
                    Kind.RESOURCE -> resourceCount++
                    Kind.METADATA -> metadataCount++
                }
                entries.add(Entry(path, size, packed, kind))
                packedTotal = Math.addExact(packedTotal, packed.toLong())
                unpackedTotal = Math.addExact(unpackedTotal, size.toLong())
                require(counting.count + packedTotal <= fileLength) { "模组文件表越界" }
            }
            require(counting.count + packedTotal == fileLength) { "模组数据区不完整" }
            return TmodArchiveInfo(
                name = name,
                version = version,
                loaderVersion = loader,
                entryCount = entries.size,
                unpackedBytes = unpackedTotal,
                packedBytes = packedTotal,
                codeCount = codeCount,
                symbolCount = symbolCount,
                sourceCount = sourceCount,
                resourceCount = resourceCount,
                metadataCount = metadataCount,
            ) to entries
        } catch (error: EOFException) {
            throw IOException("模组长度不匹配或已损坏", error)
        }
    }

    private fun validatePath(path: String) {
        require(
            path.isNotEmpty() &&
                !path.startsWith('/') &&
                !path.endsWith('/') &&
                '\\' !in path &&
                path.none { it.code < 32 || it == '\u007f' } &&
                path.split('/').none { it.isEmpty() || it == "." || it == ".." }
        ) {
            "模组包含不安全的文件路径"
        }
    }

    private fun copyExact(input: DataInputStream, output: OutputStream, count: Long) {
        val buffer = ByteArray(64 * 1024)
        var remaining = count
        while (remaining > 0L) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IOException("模组长度不匹配或已损坏")
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun inflateExact(input: DataInputStream, output: OutputStream, entry: Entry) {
        val inflater = Inflater(true)
        try {
            val inputBuffer = ByteArray(64 * 1024)
            val outputBuffer = ByteArray(64 * 1024)
            var packedRemaining = entry.packed.toLong()
            var written = 0L
            while (!inflater.finished()) {
                if (inflater.needsInput()) {
                    if (packedRemaining <= 0L) throw IOException("模组长度不匹配或已损坏")
                    val read = input.read(inputBuffer, 0, minOf(inputBuffer.size.toLong(), packedRemaining).toInt())
                    if (read < 0) throw IOException("模组长度不匹配或已损坏")
                    inflater.setInput(inputBuffer, 0, read)
                    packedRemaining -= read
                }
                if (inflater.needsDictionary()) throw IOException("模组长度不匹配或已损坏")
                val inflated = try {
                    inflater.inflate(outputBuffer)
                } catch (error: DataFormatException) {
                    throw IOException("模组长度不匹配或已损坏", error)
                }
                if (inflated > 0) {
                    written += inflated
                    if (written > entry.size.toLong()) throw IOException("模组条目解压长度不匹配")
                    output.write(outputBuffer, 0, inflated)
                } else if (!inflater.finished() && !inflater.needsInput() && !inflater.needsDictionary()) {
                    throw IOException("模组长度不匹配或已损坏")
                }
            }
            if (written != entry.size.toLong()) throw IOException("模组条目解压长度不匹配")
            skipExact(input, packedRemaining)
        } finally {
            inflater.end()
        }
    }

    private fun skipExact(input: DataInputStream, count: Long) {
        val buffer = ByteArray(8 * 1024)
        var remaining = count
        while (remaining > 0L) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IOException("模组长度不匹配或已损坏")
            remaining -= read
        }
    }

    private fun readInt(input: DataInput): Int = Integer.reverseBytes(input.readInt())

    private fun readString(input: DataInput): String {
        var size = 0
        var shift = 0
        while (true) {
            val next = input.readUnsignedByte()
            require(shift < 28 || next <= 7) { "游戏模组中的字符串长度无效" }
            size = size or ((next and 127) shl shift)
            if (next and 128 == 0) break
            shift += 7
            require(shift <= 28) { "游戏模组中的字符串长度无效" }
        }
        require(size in 0..262_144) { "游戏模组中的字符串过长" }
        val bytes = ByteArray(size).also(input::readFully)
        return String(bytes, Charsets.UTF_8)
    }
}
