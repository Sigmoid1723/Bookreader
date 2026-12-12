package com.sigmoid1723.bookreader

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import org.apache.commons.io.input.BoundedInputStream

/** Read a single book from a wrapper, never using archive paths as filesystem paths. */
internal fun withZippedBook(source: File, destination: File, format: String, read: (File, String) -> Book): Book {
    val inner = when (format) {
        "FBZ" -> "FB2"
        "TXTZ" -> "TXT"
        "HTMLZ" -> "HTML"
        else -> throw IOException("Unsupported book archive.")
    }
    val limit = (if (inner == "HTML") 2L else 16L) * 1024 * 1024
    ZipFile(source).use { zip ->
        if (zip.size() > 4096) throw IOException("Too many entries in the book archive.")
        val candidates = zip.entries().asSequence().filter {
            !it.isDirectory && !it.name.startsWith("__MACOSX/") &&
                !it.name.substringAfterLast('/').startsWith(".") && BookFormats.detect(it.name, null) == inner
        }.toList()
        val entry = candidates.singleOrNull() ?: candidates.singleOrNull { it.name.equals("index.${inner.lowercase()}", true) }
            ?: throw IOException("Choose a $format archive with a single $inner book.")
        if (entry.size !in 1..limit) throw IOException("The compressed book is empty or too large.")
        val temp = File.createTempFile("unpack-", ".tmp", destination.parentFile)
        try {
            zip.getInputStream(entry).use { input ->
                val bounded = BoundedInputStream.builder().setInputStream(input).setMaxCount(limit + 1).get()
                val copied = temp.outputStream().use { bounded.copyTo(it) }
                if (copied != entry.size) throw IOException("The book archive is damaged.")
            }
            return read(temp, inner)
        } finally {
            temp.delete()
        }
    }
}
