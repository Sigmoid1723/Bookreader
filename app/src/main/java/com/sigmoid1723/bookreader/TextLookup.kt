package com.sigmoid1723.bookreader

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.widget.Toast
import java.util.Locale
import org.json.JSONArray

internal enum class TextLookupAction {
    TRANSLATE,
    DICTIONARY,
}

internal object TextLookup {
    const val GOOGLE_TRANSLATE_PACKAGE = "com.google.android.apps.translate"
    const val COLORDICT_SEARCH_ACTION = "colordict.intent.action.SEARCH"
    const val COLORDICT_EXTRA_QUERY = "EXTRA_QUERY"
    const val MAX_TRANSLATE_CHARS = 1500
    const val MAX_DICTIONARY_CHARS = 120

    private val WHITESPACE = Regex("\\s+")

    internal var launcherOverride: ((Context, TextLookupAction, String, List<Intent>) -> Boolean)? = null

    fun normalizeForTranslate(raw: String): String {
        val collapsed = raw.replace(WHITESPACE, " ").trim()
        return capAtWordBoundary(collapsed, MAX_TRANSLATE_CHARS)
    }

    fun normalizeForDictionary(raw: String): String {
        val collapsed = raw.replace(WHITESPACE, " ").trim()
        if (collapsed.isEmpty()) return ""
        val stripped = collapsed.trim { !it.isLetterOrDigit() }.ifEmpty { collapsed }
        return capAtWordBoundary(stripped, MAX_DICTIONARY_CHARS)
    }

    private fun capAtWordBoundary(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val truncated = text.substring(0, maxChars)
        val boundary = truncated.lastIndexOf(' ')
        return if (boundary >= (maxChars * 0.7f).toInt()) truncated.substring(0, boundary).trimEnd()
        else truncated.trimEnd()
    }

    fun targetLanguageCode(locale: Locale = Locale.getDefault()): String {
        val lang = locale.language.lowercase(Locale.ROOT)
        if (lang.isBlank()) return "en"
        if (lang == "zh") {
            val traditional = locale.script.equals("Hant", ignoreCase = true) ||
                locale.country.uppercase(Locale.ROOT) in setOf("TW", "HK", "MO")
            return if (traditional) "zh-TW" else "zh-CN"
        }
        return lang
    }

    fun googleTranslateUri(text: String, locale: Locale = Locale.getDefault()): Uri =
        Uri.Builder()
            .scheme("https")
            .authority("translate.google.com")
            .appendQueryParameter("sl", "auto")
            .appendQueryParameter("tl", targetLanguageCode(locale))
            .appendQueryParameter("text", normalizeForTranslate(text))
            .appendQueryParameter("op", "translate")
            .build()

    fun googleDictionaryUri(text: String): Uri =
        Uri.Builder()
            .scheme("https")
            .authority("www.google.com")
            .path("search")
            .appendQueryParameter("q", "define ${normalizeForDictionary(text)}")
            .build()

    fun buildIntents(
        context: Context,
        action: TextLookupAction,
        rawText: String,
        locale: Locale = Locale.getDefault(),
    ): List<Intent> {
        val query = when (action) {
            TextLookupAction.TRANSLATE -> normalizeForTranslate(rawText)
            TextLookupAction.DICTIONARY -> normalizeForDictionary(rawText)
        }
        if (query.isEmpty()) return emptyList()

        val pm = context.packageManager
        return when (action) {
            TextLookupAction.TRANSLATE -> buildList {
                val probe = Intent(Intent.ACTION_PROCESS_TEXT)
                    .setType("text/plain")
                    .setPackage(GOOGLE_TRANSLATE_PACKAGE)
                val target = queryActivities(pm, probe).firstOrNull { it.activityInfo?.exported == true }
                if (target != null) {
                    add(
                        Intent(Intent.ACTION_PROCESS_TEXT)
                            .setType("text/plain")
                            .setComponent(ComponentName(target.activityInfo.packageName, target.activityInfo.name))
                            .putExtra(Intent.EXTRA_PROCESS_TEXT, query)
                            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
                    )
                }
                add(Intent(Intent.ACTION_VIEW, googleTranslateUri(query, locale)).addCategory(Intent.CATEGORY_BROWSABLE))
            }
            TextLookupAction.DICTIONARY -> buildList {
                val probe = Intent(COLORDICT_SEARCH_ACTION)
                val exported = queryActivities(pm, probe).filter { it.activityInfo?.exported == true }
                if (exported.isNotEmpty()) {
                    val intent = Intent(COLORDICT_SEARCH_ACTION).putExtra(COLORDICT_EXTRA_QUERY, query)
                    if (exported.size == 1) {
                        val info = exported.first().activityInfo
                        intent.component = ComponentName(info.packageName, info.name)
                    }
                    add(intent)
                }
                add(Intent(Intent.ACTION_VIEW, googleDictionaryUri(query)).addCategory(Intent.CATEGORY_BROWSABLE))
            }
        }
    }

    fun launch(
        context: Context,
        action: TextLookupAction,
        rawText: String,
        locale: Locale = Locale.getDefault(),
    ): Boolean {
        val normalized = when (action) {
            TextLookupAction.TRANSLATE -> normalizeForTranslate(rawText)
            TextLookupAction.DICTIONARY -> normalizeForDictionary(rawText)
        }
        if (normalized.isEmpty()) return false
        val intents = buildIntents(context, action, normalized, locale)
        if (intents.isEmpty()) return false
        launcherOverride?.let { return it(context, action, normalized, intents) }
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Fall through to the next candidate intent.
            } catch (_: SecurityException) {
                // Fall through if a target activity cannot be launched.
            }
        }
        Toast.makeText(context, "No browser or app available to open this lookup.", Toast.LENGTH_SHORT).show()
        return false
    }

    fun decodeJsString(raw: String?): String {
        if (raw == null || raw == "null") return ""
        return runCatching { JSONArray("[$raw]").optString(0, "") }.getOrDefault("")
    }

    @Suppress("DEPRECATION")
    private fun queryActivities(pm: PackageManager, intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
}
