package com.sigmoid1723.bookreader

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.ArrayDeque

private val hiddenGroups = setOf(
    "fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "shp", "filetbl", "datastore",
    "listtable", "listoverridetable", "listtext", "pntext", "generator", "fldinst", "annotation",
    "header", "headerl", "headerr", "headerf", "footer", "footerl", "footerr", "footerf",
)
private val symbols = mapOf(
    "emdash" to '—', "endash" to '–', "bullet" to '•', "lquote" to '‘', "rquote" to '’',
    "ldblquote" to '“', "rdblquote" to '”', "tab" to '\t', "cell" to '\t', "line" to '\n',
)

private data class RtfGroup(var hidden: Boolean = false, var fallback: Int = 1, var heading: Boolean = false)

/** Decode visible RTF runs. Formatting and Unicode fallback counts are scoped to brace groups. */
internal fun DocumentText.readRichText(file: File) {
    if (file.length() > 8 * 1024 * 1024) throw IOException("Choose an RTF file up to 8 MiB.")
    // One character per byte keeps binary payload lengths and escaped byte sequences exact.
    val source = file.readText(Charsets.ISO_8859_1)
    fun invalid(): Nothing = throw IOException("The RTF document is incomplete or invalid.")
    if (!source.startsWith("{\\rtf1")) invalid()
    var charset = Charset.forName("windows-1252")
    val stack = ArrayDeque<RtfGroup>()
    var group = RtfGroup()
    val bytes = ByteArrayOutputStream()
    val line = StringBuilder()
    var skip = 0
    var index = 0
    fun flushBytes() {
        if (bytes.size() == 0) return
        line.append(bytes.toString(charset.name()))
        bytes.reset()
    }
    fun byte(value: Int) {
        if (skip > 0) skip--
        else if (!group.hidden && value >= 32) bytes.write(value)
    }
    fun finish() {
        flushBytes()
        paragraph(line.toString(), group.heading)
        line.clear()
    }
    while (index < source.length) {
        val char = source[index++]
        when (char) {
            '{' -> {
                if (stack.size >= 128) invalid()
                stack.push(group)
                group = group.copy()
                skip = 0
            }
            '}' -> {
                if (stack.isEmpty()) invalid()
                group = stack.pop()
                skip = 0
                if (stack.isEmpty() && source.substring(index).isNotBlank()) invalid()
            }
            '\r', '\n' -> Unit
            '\\' -> {
                if (index == source.length) invalid()
                when (val token = source[index++]) {
                    '\\', '{', '}' -> byte(token.code)
                    '\'' -> {
                        if (index + 2 > source.length) invalid()
                        byte(source.substring(index, index + 2).toIntOrNull(16) ?: invalid())
                        index += 2
                    }
                    '*' -> group.hidden = true
                    '~' -> byte(32)
                    '_' -> byte(45)
                    in 'a'..'z', in 'A'..'Z' -> {
                        val start = index - 1
                        while (index < source.length && source[index].isLetter()) index++
                        val word = source.substring(start, index)
                        val number = index
                        if (source.getOrNull(index) == '-') index++
                        while (index < source.length && source[index].isDigit()) index++
                        val arg = source.substring(number, index).toIntOrNull()
                        if (source.getOrNull(index) == ' ') index++
                        when {
                            word == "bin" -> {
                                if (arg == null || arg !in 0..source.length - index) invalid()
                                index += arg
                            }
                            word in hiddenGroups -> group.hidden = true
                            group.hidden -> Unit
                            word == "ansicpg" -> {
                                flushBytes()
                                charset = when (arg) {
                                    65001 -> Charsets.UTF_8
                                    in 1250..1258 -> Charset.forName("windows-$arg")
                                    else -> throw IOException("Unsupported RTF character encoding.")
                                }
                            }
                            word == "uc" -> group.fallback = arg?.coerceIn(0, 255) ?: invalid()
                            word == "u" -> {
                                flushBytes()
                                line.append(arg?.toChar() ?: invalid())
                                skip = group.fallback
                            }
                            word == "outlinelevel" -> group.heading = arg in 0..8
                            word == "pard" -> group.heading = false
                            word == "par" || word == "page" || word == "row" || word == "sect" -> finish()
                            word in symbols -> {
                                flushBytes()
                                if (skip > 0) skip-- else line.append(symbols.getValue(word))
                            }
                        }
                    }
                }
            }
            else -> byte(char.code)
        }
    }
    if (stack.isNotEmpty()) invalid()
    finish()
}
