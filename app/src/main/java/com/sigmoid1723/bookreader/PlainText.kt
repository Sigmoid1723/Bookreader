package com.sigmoid1723.bookreader

import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.LineNumberReader
import java.nio.charset.CharacterCodingException

internal object PlainText {
    fun writePublication(source: File, destination: File, book: Book) {
        TextPublication.write(source, destination, book.copy(format = "TXT"))
    }

    fun readSections(file: File, emit: (String) -> Unit) {
        openReader(file).use { reader ->
            val section = StringBuilder()
            var hasText = false
            try {
                while (true) {
                    val code = reader.read()
                    if (code < 0) break
                    val char = code.toChar()
                    if ((char.isISOControl() && char !in "\t\n\u000c") || char == '\ufffe' || char == '\uffff') {
                        throw IOException("This file contains binary data. Choose a plain-text book.")
                    }
                    if (!char.isWhitespace()) hasText = true
                    val lineBreak = char == '\n' || char == '\u000c'
                    // Prefer line boundaries and keep even an unbroken line small enough for the WebView.
                    if (section.length >= 32_768 && lineBreak) {
                        emit(section.toString())
                        section.clear()
                    } else {
                        section.append(if (lineBreak) '\n' else char)
                        if (section.length >= 65_536 && !char.isHighSurrogate()) {
                            emit(section.toString())
                            section.clear()
                        }
                    }
                }
            } catch (e: CharacterCodingException) {
                throw IOException("Use UTF-8 or UTF-16 with a byte-order mark for plain-text books.", e)
            }
            if (!hasText) throw IOException("This plain-text file has no readable text.")
            if (section.isNotEmpty()) emit(section.toString())
        }
    }

    fun openingText(file: File): String = openReader(file).use { reader ->
        buildString {
            var hasText = false
            while (length < 1600) {
                val code = reader.read()
                if (code < 0) break
                val char = code.toChar()
                if (!hasText && char.isWhitespace()) continue
                hasText = true
                append(if (char == '\u000c') '\n' else char)
            }
            if (lastOrNull()?.isHighSurrogate() == true) deleteCharAt(lastIndex)
        }
    }

    fun openReader(file: File): LineNumberReader {
        val input = file.inputStream().buffered()
        try {
            input.mark(3)
            val first = input.read()
            val second = input.read()
            val charset = when {
                first == 0xff && second == 0xfe -> Charsets.UTF_16LE
                first == 0xfe && second == 0xff -> Charsets.UTF_16BE
                else -> {
                    if (!(first == 0xef && second == 0xbb && input.read() == 0xbf)) input.reset()
                    Charsets.UTF_8
                }
            }
            return LineNumberReader(InputStreamReader(input, charset.newDecoder()))
        } catch (e: IOException) {
            input.close()
            throw e
        }
    }
}
