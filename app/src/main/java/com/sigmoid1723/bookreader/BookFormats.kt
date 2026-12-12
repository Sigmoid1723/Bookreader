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
    )
    val supported = mimeTypes.keys
    val converted = supported - setOf("PDF", "EPUB")
    // Some Android providers report FB2 and Markdown as generic XML or binary data.
    val pickerTypes = (mimeTypes.values.flatten() + listOf("application/octet-stream", "application/xml", "text/xml"))
        .toTypedArray()

    fun detect(name: String?, mime: String?): String? {
        val extension = name?.substringAfterLast('.', "")?.uppercase()
        return when (extension) {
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
