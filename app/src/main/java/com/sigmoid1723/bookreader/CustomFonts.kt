package com.sigmoid1723.bookreader

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class CustomFont(
    val id: String,
    val name: String,
    val fileName: String,
    val format: String,
    val sizeBytes: Long,
    val addedAt: Long,
) {
    val cssFamily: String get() = "BookreaderCustomFont_${id.take(16)}"
    val mimeType: String get() = if (format == "OTF") "font/otf" else "font/ttf"
    val publicationPath: String get() = "${CustomFonts.PUBLICATION_PREFIX}$fileName"
    val scrollPath: String get() = "${CustomFonts.SCROLL_PREFIX}$fileName"
}

internal data class FontValidationResult(
    val format: String,
    val extension: String,
    val displayName: String,
)

internal object CustomFonts {
    internal const val PUBLICATION_PREFIX = "__bookreader_fonts/"
    internal const val SCROLL_PREFIX = "/custom-fonts/"
    internal val PICKER_MIME_TYPES = arrayOf("*/*")

    private const val DIR_NAME = "custom-fonts"
    private const val CATALOG_FILE = "catalog.json"
    private const val COPY_BUFFER_BYTES = 64 * 1024
    private const val MIN_FONT_BYTES = 128L
    private const val MAX_FONT_BYTES = 25L * 1024L * 1024L
    private const val SFNT_TRUETYPE_1 = 0x00010000
    private const val SFNT_TRUETYPE_MAC = 0x74727565 // 'true'
    private const val SFNT_OTF = 0x4F54544F // 'OTTO'
    private const val SFNT_TTC = 0x74746366 // 'ttcf'
    private const val SFNT_WOFF = 0x774F4646 // 'wOFF'
    private const val SFNT_WOFF2 = 0x774F4632 // 'wOF2'
    private const val HEAD_MAGIC_NUMBER = 0x5F0F3CF5

    private val VALID_FILE_NAME = Regex("^[0-9a-f]{64}\\.(ttf|otf)$")
    private val VALID_ID = Regex("^[0-9a-f]{64}$")
    private val installMutex = Mutex()

    // Instrumentation can supply local font URIs without invoking the external DocumentsUI picker.
    internal var fontImportOverride: (() -> List<Uri>?)? = null

    private fun directory(context: Context): File = File(context.filesDir, DIR_NAME)

    private fun catalogFile(context: Context): File = File(directory(context), CATALOG_FILE)

    fun file(context: Context, font: CustomFont): File = File(directory(context), font.fileName)

    fun fileForName(context: Context, fileName: String): File? {
        if (!VALID_FILE_NAME.matches(fileName)) return null
        val candidate = File(directory(context), fileName)
        return candidate.takeIf { it.isFile && it.length() in MIN_FONT_BYTES..MAX_FONT_BYTES }
    }

    fun list(context: Context): List<CustomFont> {
        val dir = directory(context)
        val catalog = File(dir, CATALOG_FILE)
        if (!catalog.isFile) return emptyList()
        val raw = runCatching { catalog.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val result = mutableListOf<CustomFont>()
        val seenIds = HashSet<String>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").lowercase(Locale.US)
            val fileName = obj.optString("fileName", "")
            val format = obj.optString("format", "").uppercase(Locale.US)
            val name = sanitizeDisplayName(obj.optString("name", ""))
            if (!VALID_ID.matches(id) || !VALID_FILE_NAME.matches(fileName) || format !in setOf("TTF", "OTF")) continue
            if (!seenIds.add(id)) continue
            val file = File(dir, fileName)
            if (!file.isFile || file.length() !in MIN_FONT_BYTES..MAX_FONT_BYTES) continue
            result += CustomFont(
                id = id,
                name = name.ifEmpty { "Custom font" },
                fileName = fileName,
                format = format,
                sizeBytes = file.length(),
                addedAt = obj.optLong("addedAt", 0L),
            )
        }
        return result.sortedWith(compareByDescending<CustomFont> { it.addedAt }.thenBy { it.name.lowercase(Locale.ROOT) })
    }

    fun findValid(context: Context, id: String?): CustomFont? {
        if (id.isNullOrBlank() || !VALID_ID.matches(id)) return null
        return list(context).firstOrNull { it.id == id }
    }

    fun previewFontFamily(context: Context, font: CustomFont): FontFamily = runCatching {
        val target = file(context, font)
        if (target.isFile) FontFamily(Font(target)) else FontFamily.Serif
    }.getOrDefault(FontFamily.Serif)

    suspend fun install(context: Context, uri: Uri): CustomFont = withContext(Dispatchers.IO) {
        installMutex.withLock {
            val dir = directory(context)
            dir.mkdirs()
            val temp = File.createTempFile("font-import-", ".tmp", dir)
            try {
                val resolver = context.contentResolver
                val digest = MessageDigest.getInstance("SHA-256")
                val input = resolver.openInputStream(uri)
                    ?: throw IOException("Could not open the selected font file.")
                var totalBytes = 0L
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                DigestInputStream(input, digest).use { source ->
                    temp.outputStream().use { destination ->
                        while (true) {
                            val read = source.read(buffer)
                            if (read <= 0) break
                            totalBytes += read
                            if (totalBytes > MAX_FONT_BYTES) {
                                throw IOException("Font files must be 25 MB or smaller.")
                            }
                            destination.write(buffer, 0, read)
                        }
                    }
                }
                if (totalBytes < MIN_FONT_BYTES) {
                    throw IOException("This file is too small to be a valid .ttf or .otf font.")
                }

                val fallbackStem = queryDisplayName(context, uri)
                    ?.substringBeforeLast('.')
                    ?.let(::sanitizeDisplayName)
                    ?.takeIf { it.isNotEmpty() }
                    ?: "Custom font"

                val validated = validateFontFile(temp, fallbackStem)
                val id = digest.digest().joinToString("") { "%02x".format(it) }
                val existingList = list(context)
                existingList.firstOrNull { it.id == id }?.let { return@withLock it }

                val fileName = "$id.${validated.extension}"
                val target = File(dir, fileName)
                if (target.isFile) target.delete()
                if (!temp.renameTo(target)) {
                    throw IOException("Could not save the validated font file.")
                }

                val uniqueName = disambiguateName(validated.displayName, existingList.map { it.name })
                val installed = CustomFont(
                    id = id,
                    name = uniqueName,
                    fileName = fileName,
                    format = validated.format,
                    sizeBytes = target.length(),
                    addedAt = System.currentTimeMillis(),
                )
                saveCatalog(context, listOf(installed) + existingList)
                installed
            } finally {
                if (temp.exists()) temp.delete()
            }
        }
    }

    suspend fun remove(context: Context, id: String): Boolean = withContext(Dispatchers.IO) {
        installMutex.withLock {
            val current = list(context)
            val target = current.firstOrNull { it.id == id } ?: return@withLock false
            val updated = current.filterNot { it.id == id }
            saveCatalog(context, updated)
            file(context, target).delete()
            val prefs = Appearance.preferencesStore(context)
            if (prefs.getString("custom_font_id", null) == id) {
                prefs.edit().remove("custom_font_id").apply()
            }
            true
        }
    }

    internal fun validateFontFile(file: File, fallbackName: String): FontValidationResult {
        val fileLength = file.length()
        if (fileLength < MIN_FONT_BYTES) {
            throw IOException("This file is too small to be a valid font.")
        }
        if (fileLength > MAX_FONT_BYTES) {
            throw IOException("Font files must be 25 MB or smaller.")
        }

        val format: String
        val extension: String
        var extractedName: String? = null

        RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(12)
            raf.readFully(header)
            val headerBuf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
            val sfntVersion = headerBuf.int
            when (sfntVersion) {
                SFNT_TRUETYPE_1, SFNT_TRUETYPE_MAC -> {
                    format = "TTF"
                    extension = "ttf"
                }
                SFNT_OTF -> {
                    format = "OTF"
                    extension = "otf"
                }
                SFNT_WOFF, SFNT_WOFF2 -> {
                    throw IOException("WOFF web fonts are not supported. Choose a .ttf or .otf font file.")
                }
                SFNT_TTC -> {
                    throw IOException("Font collections (.ttc) are not supported. Choose a single .ttf or .otf font file.")
                }
                else -> {
                    throw IOException("This file is not a valid TrueType (.ttf) or OpenType (.otf) font.")
                }
            }

            val numTables = headerBuf.short.toInt() and 0xFFFF
            if (numTables !in 5..128) {
                throw IOException("This font file has an invalid table directory ($numTables tables).")
            }
            val directoryEnd = 12L + numTables.toLong() * 16L
            if (directoryEnd > fileLength) {
                throw IOException("This font file is truncated or damaged.")
            }

            val dirBytes = ByteArray(numTables * 16)
            raf.readFully(dirBytes)
            val dirBuf = ByteBuffer.wrap(dirBytes).order(ByteOrder.BIG_ENDIAN)
            val tables = HashMap<String, Pair<Long, Long>>(numTables)
            for (i in 0 until numTables) {
                val tagBytes = ByteArray(4)
                dirBuf.get(tagBytes)
                if (tagBytes.any { (it.toInt() and 0xFF) !in 0x20..0x7E }) {
                    throw IOException("This font file contains a damaged table tag.")
                }
                val tag = String(tagBytes, Charsets.US_ASCII)
                dirBuf.int // checksum
                val offset = dirBuf.int.toLong() and 0xFFFFFFFFL
                val length = dirBuf.int.toLong() and 0xFFFFFFFFL
                if (offset < directoryEnd || length <= 0L || offset + length > fileLength) {
                    throw IOException("This font file is truncated or has invalid table bounds.")
                }
                tables[tag] = offset to length
            }

            val requiredCommon = listOf("head", "hhea", "maxp", "name", "cmap")
            for (req in requiredCommon) {
                if (req !in tables) {
                    throw IOException("This font file is missing required font data ($req table).")
                }
            }
            if (format == "TTF") {
                if ("glyf" !in tables || "loca" !in tables) {
                    throw IOException("This TrueType font is missing glyph outline data.")
                }
            } else {
                if ("CFF " !in tables && "CFF2" !in tables) {
                    throw IOException("This OpenType font is missing CFF outline data.")
                }
            }

            val (headOffset, headLength) = tables.getValue("head")
            if (headLength < 54L) {
                throw IOException("This font file has a damaged head table.")
            }
            val headBytes = ByteArray(54)
            raf.seek(headOffset)
            raf.readFully(headBytes)
            val headBuf = ByteBuffer.wrap(headBytes).order(ByteOrder.BIG_ENDIAN)
            val magic = headBuf.getInt(12)
            val unitsPerEm = headBuf.getShort(18).toInt() and 0xFFFF
            if (magic != HEAD_MAGIC_NUMBER || unitsPerEm !in 16..16384) {
                throw IOException("This font file failed header integrity verification.")
            }

            tables["name"]?.let { (nameOffset, nameLength) ->
                if (nameLength in 6L..(2L * 1024L * 1024L)) {
                    extractedName = runCatching {
                        readFamilyName(raf, nameOffset, nameLength.toInt())
                    }.getOrNull()
                }
            }
        }

        // Verify with Android's native font parser & glyph shaper so broken fonts can never crash or blank pages.
        val typeface = try {
            Typeface.createFromFile(file)
        } catch (e: RuntimeException) {
            throw IOException("Android could not load this font file. It may be corrupted or unsupported.", e)
        } ?: throw IOException("Android could not load this font file.")

        val paint = Paint().apply {
            this.typeface = typeface
            textSize = 32f
        }
        val probes = listOf("A", "a", "0", "e", "一", "अ", "ا", "А", "α", "가")
        val hasUsableGlyph = probes.any { runCatching { paint.hasGlyph(it) }.getOrDefault(false) } ||
            paint.measureText("Aa0") > 0f
        if (!hasUsableGlyph) {
            throw IOException("This font does not contain readable character glyphs.")
        }

        // Also ensure Jetpack Compose's Font loader accepts this file cleanly for live previews.
        runCatching { FontFamily(Font(file)) }.getOrElse {
            throw IOException("This font file could not be prepared for preview rendering.", it)
        }

        val displayName = sanitizeDisplayName(extractedName.orEmpty()).ifEmpty { fallbackName }
        return FontValidationResult(format = format, extension = extension, displayName = displayName)
    }

    private fun readFamilyName(raf: RandomAccessFile, offset: Long, length: Int): String? {
        val data = ByteArray(length)
        raf.seek(offset)
        raf.readFully(data)
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        val format = buf.short.toInt() and 0xFFFF
        if (format != 0 && format != 1) return null
        val count = buf.short.toInt() and 0xFFFF
        val stringOffset = buf.short.toInt() and 0xFFFF
        if (stringOffset > length || 6 + count * 12 > length) return null

        var bestName: String? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until count) {
            val base = 6 + i * 12
            val platformId = buf.getShort(base).toInt() and 0xFFFF
            val encodingId = buf.getShort(base + 2).toInt() and 0xFFFF
            val languageId = buf.getShort(base + 4).toInt() and 0xFFFF
            val nameId = buf.getShort(base + 6).toInt() and 0xFFFF
            val strLen = buf.getShort(base + 8).toInt() and 0xFFFF
            val strOff = buf.getShort(base + 10).toInt() and 0xFFFF
            if (nameId != 1 && nameId != 16) continue
            val start = stringOffset + strOff
            if (strLen <= 0 || start < 0 || start + strLen > length) continue

            val decoded = when (platformId) {
                3, 0 -> String(data, start, strLen, Charsets.UTF_16BE)
                1 -> if (encodingId == 0) String(data, start, strLen, Charsets.ISO_8859_1) else continue
                else -> continue
            }
            val cleaned = sanitizeDisplayName(decoded)
            if (cleaned.isEmpty()) continue

            var score = if (nameId == 16) 100 else 50
            score += when (platformId) {
                3 -> if (languageId == 0x0409) 30 else 20
                0 -> 15
                1 -> if (languageId == 0) 10 else 5
                else -> 0
            }
            if (score > bestScore) {
                bestScore = score
                bestName = cleaned
            }
        }
        return bestName
    }

    internal fun sanitizeDisplayName(raw: String): String {
        val cleaned = buildString(raw.length) {
            for (ch in raw) {
                if (ch.code < 0x20 || ch.code == 0x7F || ch == '"' || ch == '\'' || ch == '\\' || ch == ';') {
                    append(' ')
                } else {
                    append(ch)
                }
            }
        }.replace(Regex("\\s+"), " ").trim()
        return if (cleaned.length > 48) cleaned.take(48).trimEnd() else cleaned
    }

    private fun disambiguateName(desired: String, existingNames: List<String>): String {
        val lowerExisting = existingNames.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
        if (desired.lowercase(Locale.ROOT) !in lowerExisting) return desired
        for (n in 2..99) {
            val candidate = "$desired ($n)"
            if (candidate.lowercase(Locale.ROOT) !in lowerExisting) return candidate
        }
        return desired
    }

    private fun saveCatalog(context: Context, fonts: List<CustomFont>) {
        val dir = directory(context)
        dir.mkdirs()
        val array = JSONArray()
        for (font in fonts) {
            array.put(JSONObject().apply {
                put("id", font.id)
                put("name", font.name)
                put("fileName", font.fileName)
                put("format", font.format)
                put("sizeBytes", font.sizeBytes)
                put("addedAt", font.addedAt)
            })
        }
        val target = catalogFile(context)
        val temp = File.createTempFile("font-catalog-", ".tmp", dir)
        try {
            temp.writeText(array.toString(), Charsets.UTF_8)
            if (target.exists() && !temp.renameTo(target)) {
                target.writeText(array.toString(), Charsets.UTF_8)
            } else if (!target.exists() && !temp.renameTo(target)) {
                target.writeText(array.toString(), Charsets.UTF_8)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    internal fun queryDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column < 0 || !cursor.moveToFirst()) null else cursor.getString(column)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            null
        }
    }
}
