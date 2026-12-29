package app.com.tmlpocket.feature.stores.deck

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The guest is little-endian ARM64. Only decode method headers and string arguments. */
internal data class DeckBusCall(
    val serial: Int, val destination: String, val path: String, val api: String, val method: String,
    val args: List<String>, val needsReply: Boolean,
) {
    companion object {
        private fun ByteBuffer.align(boundary: Int) = position((position() + boundary - 1) and -boundary)

        private fun ByteBuffer.string(signature: Boolean = false): String {
            if (!signature) align(4)
            val size = if (signature) get().toInt() and 255 else int
            require(size in 0 until remaining())
            val value = ByteArray(size)
            get(value)
            require(get().toInt() == 0)
            return value.toString(Charsets.UTF_8)
        }

        fun read(input: DataInputStream): DeckBusCall? {
            val fixed = ByteBuffer.wrap(ByteArray(16).also(input::readFully)).order(ByteOrder.LITTLE_ENDIAN)
            require(fixed.get().toInt() == 'l'.code)
            val kind = fixed.get().toInt()
            val flags = fixed.get().toInt()
            require(fixed.get().toInt() == 1)
            val length = fixed.int
            val serial = fixed.int
            val header = fixed.int
            require(header in 0..16384 && length in 0..65536)
            val offset = (header + 7) and -8
            val data = ByteBuffer.wrap(ByteArray(offset + length).also(input::readFully)).order(ByteOrder.LITTLE_ENDIAN)
            if (kind != 1) return null
            val fields = mutableMapOf<Int, String>()
            data.limit(header)
            while (data.hasRemaining()) {
                data.align(8)
                val field = data.get().toInt()
                when (data.string(true)) {
                    "s", "o" -> fields[field] = data.string()
                    "g" -> fields[field] = data.string(true)
                    "u" -> require(data.int == 0) // No file descriptors.
                    else -> error("Unsupported D-Bus header")
                }
            }
            data.limit(data.capacity())
            data.position(offset)
            val args = when (fields[8]) {
                "s", "su" -> listOf(data.string())
                "ss" -> listOf(data.string(), data.string())
                else -> emptyList()
            }
            return DeckBusCall(serial, fields[6].orEmpty(), fields[1].orEmpty(), fields[2].orEmpty(),
                fields[3].orEmpty(), args, flags and 1 == 0)
        }
    }
}

/** D-Bus arrays count bytes after the alignment padding of the first element. */
internal class DeckBusMessage : ByteArrayOutputStream() {
    private fun align(boundary: Int) {
        while (count % boundary != 0) write(0)
    }

    private fun patch(offset: Int, value: Int) {
        for (index in 0..3) buf[offset + index] = (value ushr (index * 8)).toByte()
    }

    fun uint(value: Int) {
        align(4)
        for (index in 0..3) write(value ushr (index * 8))
    }

    fun string(value: String) {
        val bytes = value.toByteArray()
        uint(bytes.size)
        write(bytes)
        write(0)
    }

    fun signature(value: String) {
        write(value.length)
        write(value.toByteArray())
        write(0)
    }

    fun array(alignment: Int, entries: DeckBusMessage.() -> Unit) {
        uint(0)
        val size = count - 4
        align(alignment)
        val start = count
        entries()
        patch(size, count - start)
    }

    fun <T> dictionary(items: Map<String, T>, value: DeckBusMessage.(T) -> Unit) = array(8) {
        for ((key, item) in items) {
            align(8)
            string(key)
            value(item)
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun variant(property: DeckBusProperty) {
        signature(property.type)
        val value = property.value
        when (property.type) {
            "s", "o" -> string(value as String)
            "u" -> uint(value as Int)
            "b" -> uint(if (value as Boolean) 1 else 0)
            "y" -> write(value as Int)
            "ay" -> array(1) { write((value as String).toByteArray()) }
            "ao" -> array(4) { (value as List<*>).forEach { string(it as String) } }
            "aa{sv}" -> array(4) { dictionary(value as DeckProperties) { variant(it) } }
            "(uu)" -> {
                align(8)
                val (state, reason) = value as Pair<Int, Int>
                uint(state)
                uint(reason)
            }
            else -> error("Unsupported network property")
        }
    }

    private fun field(code: Int, type: String, value: String) {
        align(8)
        write(code)
        signature(type)
        if (type == "g") signature(value) else string(value)
    }

    fun send(
        output: OutputStream, serial: Int, sender: String, destination: String, replyTo: Int = 0,
        error: String? = null, path: String = "", api: String = "", signal: String = "",
        type: String = "", body: DeckBusMessage.() -> Unit = {},
    ) {
        write('l'.code)
        write(when { error != null -> 3; signal.isNotEmpty() -> 4; else -> 2 })
        write(1)
        write(1)
        uint(0)
        uint(serial)
        array(8) {
            if (signal.isNotEmpty()) {
                field(1, "o", path)
                field(2, "s", api)
                field(3, "s", signal)
            } else {
                write(5)
                signature("u")
                uint(replyTo)
            }
            if (error != null) field(4, "s", error)
            field(6, "s", destination)
            field(7, "s", sender)
            if (type.isNotEmpty()) field(8, "g", type)
        }
        align(8)
        val start = count
        body()
        patch(4, count - start)
        writeTo(output)
    }
}

internal data class DeckBusProperty(val type: String, val value: Any)
