package com.sigmoid1723.bookreader

/** The original format is kept on the shelf and in backups, even when we read a cached EPUB. */
internal object BookFormats {
    private val mimeTypes = mapOf(
        "EPUB" to listOf("application/epub+zip"),
        "PDF" to listOf("application/pdf"),
        "TXT" to listOf("text/plain"),
        "MD" to listOf("text/markdown", "text/x-markdown"),
        "HTML" to listOf("text/html", "application/xhtml+xml"),
        "DOCX" to listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        "ODT" to listOf("application/vnd.oasis.opendocument.text"),
        "FB2" to listOf("application/x-fictionbook+xml", "application/fb2+xml"),
        "MOBI" to listOf("application/x-mobipocket-ebook"),
        "AZW" to listOf("application/vnd.amazon.ebook", "application/x-amz-ebook"),
        "AZW3" to listOf("application/x-azw3", "application/vnd.amazon.azw3", "application/vnd.amazon.mobi8"),
        "PRC" to listOf("application/x-pilot"),
        "PDB" to listOf("application/vnd.palm", "application/x-palm-database"),
        "RTF" to listOf("application/rtf", "text/rtf", "application/x-rtf"),
        "FBZ" to listOf("application/x-zip-compressed-fb2", "application/fb2+zip"),
        "HTMLZ" to listOf("application/x-htmlz"),
        "TXTZ" to listOf("application/x-txtz"),
        "CBZ" to listOf("application/vnd.comicbook+zip", "application/x-cbz"),
        "CBR" to listOf("application/vnd.comicbook-rar", "application/x-cbr"),
        "CB7" to listOf("application/x-cb7"),
        "CBT" to listOf("application/x-cbt"),
    )
    val comics = setOf("CBZ", "CBR", "CB7", "CBT")
    val supported = mimeTypes.keys
    val converted = supported - setOf("PDF", "EPUB")
    // Providers often identify ebooks and comics only by their underlying container.
    val pickerTypes = (mimeTypes.values.flatten() + listOf(
        "application/octet-stream", "application/xml", "text/xml", "application/zip",
        "application/x-zip-compressed", "application/vnd.rar", "application/x-rar-compressed",
        "application/x-7z-compressed", "application/x-tar",
    )).toTypedArray()

    fun detect(name: String?, mime: String?): String? {
        if (name?.endsWith(".fb2.zip", ignoreCase = true) == true) return "FBZ"
        val extension = name?.substringAfterLast('.', "")?.uppercase()
        return when (extension) {
            "KEPUB" -> "EPUB"
            "MARKDOWN" -> "MD"
            "HTM", "XHTML" -> "HTML"
            in supported -> extension
            else -> {
                val type = mime?.substringBefore(';')?.trim()?.lowercase()
                mimeTypes.entries.firstOrNull { type in it.value }?.key
            }
        }
    }
}
