package com.sigmoid1723.bookreader

import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException

/** Copy compressed artwork unchanged. Only generated names enter the reading copy. */
internal object ComicArchive {
    private const val MAX_PAGE = 32L * 1024 * 1024
    private const val MAX_TOTAL = 512L * 1024 * 1024
    private val extensions = setOf("jpg", "jpeg", "png", "webp", "gif")
    private val digits = Regex("[0-9]+")

    data class Image(val order: String, val path: String, val mime: String, val width: Int, val height: Int)

    fun writePages(source: File, format: String, zip: ZipOutputStream, directory: File?): List<Image> {
        val scratch = File.createTempFile("comic-", ".tmp", directory)
        try {
            val archive = Archive.readNew()
            try {
                when (format) {
                    "CBZ" -> Archive.readSupportFormatZip(archive)
                    "CBR" -> {
                        Archive.readSupportFormatRar(archive)
                        Archive.readSupportFormatRar5(archive)
                    }
                    "CB7" -> Archive.readSupportFormat7zip(archive)
                    "CBT" -> Archive.readSupportFormatTar(archive)
                    else -> throw IOException("Unsupported comic archive.")
                }
                Archive.readOpenFileName(archive, source.absolutePath.toByteArray(), 65536L)
                return copyImages(archive, zip, scratch)
            } finally {
                Archive.readFree(archive)
            }
        } catch (e: ArchiveException) {
            throw IOException("This $format comic is damaged, encrypted or unsupported.", e)
        } finally {
            scratch.delete()
        }
    }

    private fun copyImages(archive: Long, zip: ZipOutputStream, scratch: File): List<Image> {
        val images = mutableListOf<Image>()
        val buffer = ByteBuffer.allocateDirect(64 * 1024)
        val bytes = ByteArray(buffer.capacity())
        var count = 0
        var total = 0L
        // Reuse one bounded buffer across pages. Spill only oversized artwork to disk.
        val page = ByteArray(1024 * 1024)
        val checksum = CRC32()
        while (true) {
            val entry = Archive.readNextHeader(archive)
            if (entry == 0L) break
            if (++count > 8192) throw IOException("Too many entries in this comic.")
            if (ArchiveEntry.isEncrypted(entry)) throw IOException("Encrypted comics are not supported.")
            if (ArchiveEntry.filetype(entry) != ArchiveEntry.AE_IFREG) continue
            val name = ArchiveEntry.pathname(entry)?.decodeToString()?.replace('\\', '/') ?: continue
            if (name.length > 1024 || name.split('/').any { it.startsWith('.') || it == "__MACOSX" } ||
                name.substringAfterLast('.', "").lowercase() !in extensions) continue
            if (images.size >= 3000 || ArchiveEntry.size(entry) > MAX_PAGE) throw IOException("Comic exceeds page limits.")

            var size = 0L
            checksum.reset()
            var overflow: java.io.OutputStream? = null
            try {
                while (true) {
                    buffer.clear()
                    Archive.readData(archive, buffer)
                    val length = buffer.position()
                    if (length == 0) break
                    total += length
                    if (size + length > MAX_PAGE || total > MAX_TOTAL) throw IOException("This comic is too large.")
                    buffer.flip()
                    if (size + length <= page.size) {
                        buffer.get(page, size.toInt(), length)
                        checksum.update(page, size.toInt(), length)
                    } else {
                        if (overflow == null) {
                            overflow = scratch.outputStream()
                            overflow.write(page, 0, size.toInt())
                        }
                        buffer.get(bytes, 0, length)
                        checksum.update(bytes, 0, length)
                        overflow.write(bytes, 0, length)
                    }
                    size += length
                }
            } finally {
                overflow?.close()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (size <= page.size) BitmapFactory.decodeByteArray(page, 0, size.toInt(), bounds)
            else BitmapFactory.decodeFile(scratch.path, bounds)
            val mime = bounds.outMimeType ?: throw IOException("Could not read an image in this comic.")
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong() * bounds.outHeight > 40_000_000 ||
                mime !in setOf("image/jpeg", "image/png", "image/gif", "image/webp")) {
                throw IOException("Unsupported image or page dimensions in this comic.")
            }
            val path = "image${images.size}.${mime.substringAfter('/')}"
            // JPEG/PNG/WebP/GIF are already compressed. A stored entry also avoids inflating on each read.
            zip.putNextEntry(ZipEntry(path).also { image ->
                image.method = ZipEntry.STORED
                image.size = size
                image.compressedSize = size
                image.crc = checksum.value
            })
            if (size <= page.size) zip.write(page, 0, size.toInt())
            else scratch.inputStream().use { it.copyTo(zip, 65536) }
            zip.closeEntry()
            // Order numbered folders and pages naturally (2 before 10), regardless of archive order.
            val order = digits.replace(name.lowercase()) { it.value.trimStart('0').padStart(12, '0') }
            images.add(Image(order, path, mime, bounds.outWidth, bounds.outHeight))
        }
        if (images.isEmpty()) throw IOException("This comic has no JPEG, PNG, WebP or GIF pages.")
        return images.sortedBy { it.order }
    }
}
