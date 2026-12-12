package com.sigmoid1723.bookreader

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.Charset

private const val MAX_TEXT = 8 * 1024 * 1024
private val western = Charset.forName("windows-1252")

private fun invalid(): Nothing = throw IOException("The Kindle or Palm book is damaged or unsupported.")

/** Read the first rendition in a Palm database. Hybrid MOBI/KF8 books include the text twice. */
internal fun DocumentText.readPalmBook(file: File) {
    RandomAccessFile(file, "r").use { input ->
        input.seek(60)
        val signature = ByteArray(8).also(input::readFully).decodeToString()
        val palm = signature == "TEXtREAd"
        if (!palm && signature != "BOOKMOBI") invalid()
        input.seek(76)
        val count = input.readUnsignedShort()
        if (count < 2) invalid()
        val offsets = LongArray(count + 1)
        for (index in 0 until count) {
            offsets[index] = input.readInt().toLong() and 0xffffffffL
            input.readInt() // Record attributes and ID
        }
        offsets[count] = input.length()
        if (offsets[0] < input.filePointer || (0 until count).any { offsets[it] > offsets[it + 1] }) invalid()
        fun record(index: Int): ByteArray {
            if (index !in 0 until count) invalid()
            val size = offsets[index + 1] - offsets[index]
            if (size !in 1..1_048_576L) invalid()
            input.seek(offsets[index])
            return ByteArray(size.toInt()).also(input::readFully)
        }

        val header = ByteBuffer.wrap(record(0))
        if (header.limit() < 16) invalid()
        val compression = header.getShort(0).toInt()
        val length = header.getInt(4)
        val records = header.getShort(8).toInt() and 0xffff
        if (header.getShort(12).toInt() != 0) throw IOException("Encrypted Kindle books cannot be opened. Choose a DRM-free copy.")
        if (compression != 1 && compression != 2) throw IOException("Unsupported Kindle compression. Try a DRM-free EPUB copy.")
        if (length !in 1..MAX_TEXT) throw IOException("Choose a book with up to 8 MiB of uncompressed text.")
        if (records !in 1 until count) invalid()

        var flags = 0
        var end = length
        var charset = western
        if (!palm) {
            if (header.limit() < 116 || header.getInt(16) != 0x4d4f4249) invalid() // MOBI
            val size = header.getInt(20)
            if (size !in 100..header.limit() - 16) invalid()
            charset = when (header.getInt(28)) {
                65001 -> Charsets.UTF_8
                1252 -> western
                else -> throw IOException("Unsupported Kindle text encoding.")
            }
            val version = header.getInt(36)
            if (size >= 228 && version >= 5) flags = header.getShort(242).toInt() and 0xffff
            // KF8 stores the book markup in flow zero, followed by separate CSS and SVG flows.
            if (version == 8 && size >= 184 && header.getInt(196) > 1) {
                val flows = ByteBuffer.wrap(record(header.getInt(192)))
                if (flows.limit() < 20 || flows.getInt(0) != 0x46445354 || flows.getInt(12) != 0) invalid()
                end = flows.getInt(16)
                if (end !in 1..length) invalid()
            }
        }
        val bytes = ByteArray(length)
        var cursor = 0
        for (index in 1..records) {
            val data = record(index)
            val limit = data.textLimit(flags)
            if (compression == 1) {
                if (limit > length - cursor) invalid()
                data.copyInto(bytes, cursor, 0, limit)
                cursor += limit
            } else {
                cursor = unpackPalmDoc(data, limit, bytes, cursor)
            }
        }
        if (cursor != length) invalid()
        val text = charset.newDecoder().decode(ByteBuffer.wrap(bytes, 0, end)).toString().trimEnd('\u0000')
        if (text.any { it == '\u0000' || it == '\uffff' || it == '\ufffe' }) invalid()
        if (palm) {
            text.lineSequence().forEach { paragraph(it) }
        } else {
            readHtml(text)
            header.metadata(this, charset)
        }
    }
}

private fun ByteBuffer.metadata(document: DocumentText, charset: Charset) {
    fun value(start: Int, length: Int): String {
        if (start < 0 || length !in 1..8192 || start > limit() - length) return ""
        return String(array(), start, length, charset).trim().filterNot { it.isISOControl() }.take(512)
    }
    val name = value(getInt(84), getInt(88))
    if (name.isNotEmpty()) document.title = name
    val start = 16 + getInt(20)
    if (start > limit() - 12 || getInt(start) != 0x45585448) return // EXTH
    var pos = start + 12
    repeat(getInt(start + 8).coerceIn(0, 1024)) {
        if (pos > limit() - 8) return
        val size = getInt(pos + 4)
        if (size !in 8..limit() - pos) return
        val field = value(pos + 8, size - 8)
        if (field.isNotBlank()) when (getInt(pos)) {
            100 -> document.author = listOf(document.author, field).filter { it.isNotBlank() }.joinToString(", ").take(512)
            503 -> document.title = field
        }
        pos += size
    }
}

// Strip trailing index records and multibyte overlap before decompressing each block.
private fun ByteArray.textLimit(flags: Int): Int {
    var end = size
    repeat(Integer.bitCount(flags ushr 1)) {
        var length = 0
        var shift = 0
        while (true) {
            if (shift >= 28 || end <= shift / 7) invalid()
            val byte = this[end - 1 - shift / 7].toInt()
            length = length or ((byte and 127) shl shift)
            if (byte < 0) break
            shift += 7
        }
        if (length !in (shift / 7 + 1)..end) invalid()
        end -= length
    }
    if (flags and 1 != 0) {
        if (end < 1) invalid()
        end -= 1 + (this[end - 1].toInt() and 3)
    }
    if (end < 0) invalid()
    return end
}

private fun unpackPalmDoc(data: ByteArray, limit: Int, output: ByteArray, start: Int): Int {
    var pos = 0
    var cursor = start
    fun next(): Int {
        if (pos >= limit) invalid()
        return data[pos++].toInt() and 255
    }
    fun emit(byte: Int) {
        if (cursor >= output.size) invalid()
        output[cursor++] = byte.toByte()
    }
    while (pos < limit) {
        val code = next()
        when (code) {
            in 1..8 -> repeat(code) { emit(next()) }
            in 0x80..0xbf -> {
                val pair = ((code and 63) shl 8) or next()
                val distance = pair ushr 3
                if (distance !in 1..cursor - start) invalid()
                repeat((pair and 7) + 3) { emit(output[cursor - distance].toInt()) }
            }
            in 0xc0..0xff -> {
                emit(32)
                emit(code xor 128)
            }
            else -> emit(code)
        }
    }
    return cursor
}
