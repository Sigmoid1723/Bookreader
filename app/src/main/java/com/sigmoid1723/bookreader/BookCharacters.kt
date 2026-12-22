package com.sigmoid1723.bookreader

import android.content.Context
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.readium.r2.shared.ExperimentalReadiumApi

internal const val NARRATOR_VOICE_PREF = "narrator"

@Entity(
    tableName = "book_characters",
    foreignKeys = [
        ForeignKey(
            entity = Book::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["bookId"]),
        Index(value = ["bookId", "canonicalKey"], unique = true),
    ],
)
data class BookCharacter(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: String,
    val canonicalKey: String,
    val displayName: String,
    val aliases: String = "",
    val genderHint: String = VoiceGender.NEUTRAL.name,
    val dialogueCount: Int = 0,
    val voicePreference: String? = null,
    val pitchShift: Float = 1.0f,
) {
    internal val gender: VoiceGender
        get() = VoiceGender.entries.firstOrNull { it.name == genderHint } ?: VoiceGender.NEUTRAL

    val aliasList: List<String>
        get() = aliases.split('|').map { it.trim() }.filter { it.isNotEmpty() }

    val isUsingNarratorFallback: Boolean
        get() = voicePreference.isNullOrBlank() || voicePreference == NARRATOR_VOICE_PREF
}

internal data class TextSpan(
    val text: String,
    val range: IntRange,
    val isDialogue: Boolean,
)

internal data class AttributedSpan(
    val text: String,
    val range: IntRange,
    val isDialogue: Boolean,
    val speakerKey: String?,
    val speakerDisplay: String?,
)

internal data class ScannedCharacter(
    val canonicalKey: String,
    val displayName: String,
    val aliases: List<String>,
    val gender: VoiceGender,
    val dialogueCount: Int,
)

internal data class SystemVoiceChoice(
    val name: String,
    val locale: Locale,
    val displayName: String,
)

internal data class RoutedSpeechSegment(
    val text: String,
    val rangeInUtterance: IntRange,
    val speakerName: String?,
    val customVoice: CustomVoice?,
    val customSpeakerId: Int,
    val systemVoiceId: String?,
    val pitch: Double,
)

internal object DialogueAttributor {
    private val SPEECH_VERBS = setOf(
        "said", "says", "say", "asked", "asks", "replied", "replies", "answered", "answers",
        "whispered", "whispers", "shouted", "shouts", "cried", "cries", "roared", "roars",
        "murmured", "murmurs", "muttered", "mutters", "called", "calls", "exclaimed", "exclaims",
        "laughed", "laughs", "sighed", "sighs", "growled", "growls", "snapped", "snaps",
        "added", "adds", "continued", "continues", "interrupted", "interrupts", "begged", "begs",
        "pleaded", "pleads", "warned", "warns", "promised", "promises", "explained", "explains",
        "demanded", "demands", "protested", "protests", "gasped", "gasps", "stammered", "stammers",
        "grumbled", "grumbles", "chuckled", "chuckles", "hissed", "hisses", "bellowed", "bellows",
        "declared", "declares", "insisted", "insists", "remarked", "remarks", "observed", "observes",
        "noted", "notes", "suggested", "suggests", "wondered", "wonders", "retorted", "retorts",
        "snorted", "snorts", "breathed", "breathes", "screamed", "screams", "shrieked", "shrieks",
        "mumbled", "mumbles", "purred", "purrs", "barked", "barks", "squeaked", "squeaks",
        "yelped", "yelps", "yelled", "yells", "cheered", "cheers", "greeted", "greets",
        "repeated", "repeats", "responded", "responds", "spoke", "speaks", "told", "tells",
        "offered", "offers", "agreed", "agrees", "admitted", "admits", "confessed", "confesses",
        "announced", "announces", "reported", "reports", "urged", "urges", "chided", "chides",
        "teased", "teases", "joked", "jokes", "mused", "muses", "thought", "thinks",
        "scoffed", "scoffs", "sneered", "sneers", "drawled", "drawls", "croaked", "croaks",
        "boomed", "booms", "chirped", "chirps", "piped", "pipes", "blurted", "blurts",
        "stuttered", "stutters", "wailed", "wails", "moaned", "moans", "groaned", "groans",
        "whined", "whines", "sobbed", "sobs", "panted", "pants", "rasped", "rasps",
        "sung", "sang", "chanted", "chants", "read", "reads", "quoted", "quotes",
    )

    private val VERB_ALTERNATION = SPEECH_VERBS.sortedByDescending { it.length }.joinToString("|")

    private val STOPWORDS = setOf(
        "the", "a", "an", "this", "that", "these", "those", "there", "then", "than",
        "when", "where", "while", "what", "which", "who", "whom", "whose", "why", "how",
        "but", "and", "or", "nor", "for", "yet", "so", "if", "as", "at", "by", "in", "on", "of", "to",
        "now", "still", "just", "only", "even", "also", "too", "very", "here", "again", "once",
        "suddenly", "slowly", "quickly", "quietly", "softly", "loudly", "gently", "finally",
        "chapter", "part", "book", "section", "prologue", "epilogue", "act", "scene",
        "page", "note", "figure", "table", "appendix", "volume",
        "he", "she", "it", "they", "we", "you", "i", "me", "him", "her", "them", "us",
        "his", "hers", "its", "their", "theirs", "our", "ours", "your", "yours", "my", "mine",
        "himself", "herself", "itself", "themselves", "myself", "yourself", "ourselves",
        "someone", "anyone", "everyone", "no one", "nobody", "somebody", "anybody", "everybody",
        "something", "anything", "everything", "nothing", "voice", "voices", "man", "woman",
        "boy", "girl", "one", "other", "another", "all", "both", "each", "many", "most", "some",
        "yes", "no", "oh", "ah", "well", "alas", "however", "meanwhile", "perhaps", "maybe",
        "almost", "already", "always", "never", "often", "sometimes", "soon", "later",
        "after", "before", "during", "until", "since", "through", "across", "around", "about",
        "without", "within", "between", "among", "against", "toward", "towards", "from", "with",
        "god", "lord", "heaven", "hell", "good", "dear", "please", "thank", "thanks", "sorry",
        "hello", "hey", "wait", "stop", "look", "listen", "come", "go",
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "january", "february", "march", "april", "may", "june", "july", "august", "september",
        "october", "november", "december", "english", "french", "german", "latin", "spanish",
    )

    private val MALE_HONORIFICS = setOf(
        "mr", "mr.", "mister", "sir", "lord", "king", "prince", "duke", "earl", "baron", "count",
        "uncle", "father", "brother", "master", "captain", "colonel", "major", "general", "admiral",
        "reverend", "rev.", "friar", "monk", "abbot", "bishop", "pope", "gentleman", "boy", "lad",
    )

    private val FEMALE_HONORIFICS = setOf(
        "mrs", "mrs.", "ms", "ms.", "miss", "madam", "madame", "mme", "mme.", "lady", "queen",
        "princess", "duchess", "countess", "baroness", "aunt", "mother", "sister", "mistress",
        "dame", "girl", "maiden", "lass", "widow",
    )

    private val HONORIFIC_PREFIXES = MALE_HONORIFICS + FEMALE_HONORIFICS + setOf(
        "dr", "dr.", "doctor", "prof", "prof.", "professor", "st", "st.", "saint", "sergeant", "lieutenant",
        "detective", "inspector", "judge", "justice", "president", "governor", "mayor", "old", "young", "little",
        "big", "great", "poor", "good", "wise", "brave", "fair",
    )

    private val NAME_TOKEN = """(?:(?:Mr|Mrs|Ms|Dr|Prof|Rev|St|Mme)\.?|[A-Z][a-zA-Z'’\-]*)"""
    private val SUBJECT_EXPR = """(?:(?:[Tt]he\s+)?$NAME_TOKEN(?:\s+$NAME_TOKEN){0,2})"""

    private val POST_VERB_SUBJECT = Regex(
        """^\s*[,;:\-—]?\s*(?:$VERB_ALTERNATION)(?:\s+(?:softly|quietly|loudly|quickly|slowly|sharply|gently|warmly|coldly|sadly|happily|angrily|nervously|dryly|calmly|eagerly|firmly|politely|bitterly|briskly|faintly|suddenly))?\s+($SUBJECT_EXPR)\b""",
    )
    private val POST_SUBJECT_VERB = Regex(
        """^\s*[,;:\-—]?\s*($SUBJECT_EXPR)(?:\s+(?:softly|quietly|loudly|quickly|slowly|sharply|gently|warmly|coldly|sadly|happily|angrily|nervously|dryly|calmly|eagerly|firmly|politely|bitterly|briskly|faintly|suddenly))?\s+(?:$VERB_ALTERNATION)\b""",
    )
    private val PRE_SUBJECT_VERB = Regex(
        """($SUBJECT_EXPR)(?:\s+(?:softly|quietly|loudly|quickly|slowly|sharply|gently|warmly|coldly|sadly|happily|angrily|nervously|dryly|calmly|eagerly|firmly|politely|bitterly|briskly|faintly|suddenly|had|then|finally|just|also))?\s+(?:$VERB_ALTERNATION)(?:\s+[^,;:."“«]{0,28})?[,;:]\s*$""",
    )
    private val POST_PRONOUN_VERB = Regex(
        """^\s*[,;:\-—]?\s*(?:(?:$VERB_ALTERNATION)\s+(he|she)\b|(he|she)\s+(?:[a-z]+\s+)?(?:$VERB_ALTERNATION)\b)""",
        RegexOption.IGNORE_CASE,
    )
    private val PRE_PRONOUN_VERB = Regex(
        """\b(he|she)(?:\s+[a-z]+)?\s+(?:$VERB_ALTERNATION)[^,;:."“«]{0,24}[,;:]\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val ACTION_BEAT_SUBJECT = Regex(
        """(?:^|[.!?]\s+)($SUBJECT_EXPR)\s+(?:[a-z]+(?:ed|s|ing)?)\b[^.!?]{0,60}[.!?]\s*$""",
    )
    private val MALE_PRONOUN_RE = Regex("""\b(he|him|his|himself)\b""", RegexOption.IGNORE_CASE)
    private val FEMALE_PRONOUN_RE = Regex("""\b(she|her|hers|herself)\b""", RegexOption.IGNORE_CASE)

    /**
     * Splits a single paragraph into alternating narration and dialogue spans.
     * Supports curly quotes (`“...”`), straight double quotes (`"..."`), guillemets (`«...»`),
     * and leading em-dash (`— ...`) dialogue. Distinguishes apostrophes/contractions safely.
     */
    fun segmentParagraph(text: String, carryOpenQuote: Boolean = false): Pair<List<TextSpan>, Boolean> {
        if (text.isEmpty()) return emptyList<TextSpan>() to carryOpenQuote

        // Em-dash dialogue (common in French/Russian/Spanish/classic translations).
        val trimmedStart = text.indexOfFirst { !it.isWhitespace() }
        if (!carryOpenQuote && trimmedStart >= 0) {
            val lead = text[trimmedStart]
            if ((lead == '—' || lead == '–') && trimmedStart + 1 < text.length && text[trimmedStart + 1].isWhitespace()) {
                val spans = mutableListOf<TextSpan>()
                if (trimmedStart > 0) {
                    spans += TextSpan(text.substring(0, trimmedStart), 0 until trimmedStart, isDialogue = false)
                }
                val body = text.substring(trimmedStart)
                // Look for an attributed speech tag after a comma+dash or closing dash.
                val secondDash = Regex("""\s[—–]\s+""").find(body, startIndex = 2)
                if (secondDash != null) {
                    val splitAt = trimmedStart + secondDash.range.first
                    spans += TextSpan(text.substring(trimmedStart, splitAt), trimmedStart until splitAt, isDialogue = true)
                    spans += TextSpan(text.substring(splitAt), splitAt..text.lastIndex, isDialogue = false)
                } else {
                    spans += TextSpan(body, trimmedStart..text.lastIndex, isDialogue = true)
                }
                return spans to false
            }
        }

        val spans = mutableListOf<TextSpan>()
        var inQuote = carryOpenQuote
        var openChar: Char = if (carryOpenQuote) '“' else '\u0000'
        var segStart = 0
        var i = 0

        fun flush(endExclusive: Int, isDialogue: Boolean) {
            if (endExclusive > segStart) {
                spans += TextSpan(
                    text = text.substring(segStart, endExclusive),
                    range = segStart until endExclusive,
                    isDialogue = isDialogue,
                )
            }
        }

        while (i < text.length) {
            val ch = text[i]
            if (!inQuote) {
                val isOpenQuote = ch == '“' || ch == '«' || (ch == '"' && !isApostrophe(text, i))
                if (isOpenQuote) {
                    flush(i, isDialogue = false)
                    segStart = i
                    inQuote = true
                    openChar = ch
                }
            } else {
                val isCloseQuote = when (openChar) {
                    '“' -> ch == '”' || ch == '"'
                    '«' -> ch == '»'
                    '"' -> ch == '"' || ch == '”'
                    else -> ch == '”' || ch == '"'
                }
                if (isCloseQuote) {
                    flush(i + 1, isDialogue = true)
                    segStart = i + 1
                    inQuote = false
                    openChar = '\u0000'
                }
            }
            i++
        }
        flush(text.length, isDialogue = inQuote)

        // If a paragraph ends with an unclosed quote, only carry it forward if the paragraph is substantial
        // dialogue (classic multi-paragraph speech convention).
        val nextCarry = inQuote && text.trim().isNotEmpty()
        return spans to nextCarry
    }

    private fun isApostrophe(text: String, index: Int): Boolean {
        val prev = text.getOrNull(index - 1)
        val next = text.getOrNull(index + 1)
        return prev != null && next != null && prev.isLetterOrDigit() && next.isLetterOrDigit()
    }

    private val FEMALE_GIVEN_NAMES = setOf(
        "elizabeth", "jane", "mary", "lydia", "kitty", "charlotte", "catherine", "alice", "emma",
        "anne", "eleanor", "sarah", "emily", "sophia", "anna", "maria", "clara", "helen", "margaret",
        "julia", "hannah", "grace", "lucy", "laura", "rachel", "rebecca", "caroline", "georgiana",
        "louisa", "eliza", "betsy", "harriet", "fanny", "marianne", "elinor", "susan", "dorothy",
    )

    private val MALE_GIVEN_NAMES = setOf(
        "charles", "william", "george", "henry", "edward", "john", "james", "thomas", "robert",
        "richard", "arthur", "peter", "paul", "david", "michael", "joseph", "daniel", "samuel",
        "benjamin", "alexander", "nicholas", "oliver", "harry", "jack", "frank", "frederick",
        "albert", "edmund", "philip", "stephen", "fitzwilliam", "wickham", "darcy", "bingley",
        "collins", "leo", "theo", "sam", "tom", "bob", "ben", "max",
    )

    private val POSSESSIVE_SUFFIX = Regex("""(?:['’]s|(?<=s)['’])$""", RegexOption.IGNORE_CASE)

    fun canonicalKey(rawName: String): String {
        val cleaned = rawName.trim()
            .replace(Regex("""^(?:the|a|an)\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[.,;:!?'"“”‘’]+$"""), "")
            .replace(POSSESSIVE_SUFFIX, "")
            .replace(Regex("""\s+"""), " ")
            .lowercase(Locale.US)
        return cleaned
    }

    private fun isValidCandidateName(raw: String): Boolean {
        val cleaned = raw.trim().replace(Regex("""[.,;:!?]+$"""), "")
        // Reject raw possessives like "Mrs. Bennet’s" so they never become standalone characters.
        if (POSSESSIVE_SUFFIX.containsMatchIn(cleaned)) return false
        val trimmed = cleaned
        if (trimmed.length < 2 || trimmed.length > 40) return false
        val strippedThe = trimmed.replace(Regex("""^[Tt]he\s+"""), "")
        val hasLeadingThe = strippedThe.length != trimmed.length
        val tokens = strippedThe.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty() || tokens.size > 3) return false
        // Reject if all tokens are stopwords unless preceded by "the" (e.g., "the Lion", "the Mouse").
        val meaningful = tokens.filter { it.lowercase(Locale.US).trimEnd('.') !in HONORIFIC_PREFIXES }
        if (meaningful.isEmpty()) return false
        if (meaningful.all { it.lowercase(Locale.US).trimEnd('.') in STOPWORDS }) {
            return hasLeadingThe && meaningful.size == 1 && meaningful.first().first().isUpperCase()
        }
        // Require the core token to start with an uppercase letter.
        return meaningful.any { it.firstOrNull()?.isUpperCase() == true }
    }

    private fun normalizeDisplayName(raw: String): String {
        val trimmed = raw.trim()
            .replace(Regex("""[.,;:!?]+$"""), "")
            .replace(POSSESSIVE_SUFFIX, "")
            .replace(Regex("""\s+"""), " ")
        if (trimmed.startsWith("the ", ignoreCase = true)) {
            val rest = trimmed.substring(4).trim()
            return "The $rest"
        }
        return trimmed
    }

    private fun detectHonorificGender(rawName: String): VoiceGender? {
        val tokens = rawName.lowercase(Locale.US).split(Regex("""\s+"""))
        for (token in tokens) {
            val clean = token.trimEnd('.')
            if (clean in MALE_HONORIFICS || token in MALE_HONORIFICS) return VoiceGender.MALE
            if (clean in FEMALE_HONORIFICS || token in FEMALE_HONORIFICS) return VoiceGender.FEMALE
        }
        return null
    }

    private fun detectGivenNameGender(rawName: String): VoiceGender? {
        val tokens = rawName.lowercase(Locale.US).split(Regex("""\s+"""))
        for (token in tokens) {
            val clean = token.trimEnd('.')
            if (clean in FEMALE_GIVEN_NAMES) return VoiceGender.FEMALE
            if (clean in MALE_GIVEN_NAMES) return VoiceGender.MALE
        }
        return null
    }

    private fun extractRawSpeakerFromNarration(
        beforeNarration: String,
        afterNarration: String,
    ): Pair<String?, VoiceGender?> {
        // 1. Post-quote: "Hello," said Alice / "Hello!" cried the Mouse
        POST_VERB_SUBJECT.find(afterNarration)?.groupValues?.getOrNull(1)?.let { candidate ->
            if (isValidCandidateName(candidate)) return candidate to null
        }
        // 2. Post-quote: "Hello," Alice said / "Hello!" the Lion roared
        POST_SUBJECT_VERB.find(afterNarration)?.groupValues?.getOrNull(1)?.let { candidate ->
            if (isValidCandidateName(candidate)) return candidate to null
        }
        // 3. Pre-quote: Alice asked, "Hello?" / The Lion roared: "Stop!"
        PRE_SUBJECT_VERB.find(beforeNarration)?.groupValues?.getOrNull(1)?.let { candidate ->
            if (isValidCandidateName(candidate)) return candidate to null
        }
        // 4. Pronoun tag (returns gender for recent-speaker resolution).
        POST_PRONOUN_VERB.find(afterNarration)?.let { m ->
            val p = (m.groupValues.getOrNull(1)?.ifEmpty { null } ?: m.groupValues.getOrNull(2)).orEmpty()
                .lowercase(Locale.US)
            if (p == "he") return null to VoiceGender.MALE
            if (p == "she") return null to VoiceGender.FEMALE
        }
        PRE_PRONOUN_VERB.find(beforeNarration)?.groupValues?.getOrNull(1)?.lowercase(Locale.US)?.let { p ->
            if (p == "he") return null to VoiceGender.MALE
            if (p == "she") return null to VoiceGender.FEMALE
        }
        // 5. Action beat preceding quote: Alice stepped forward. "Wait."
        ACTION_BEAT_SUBJECT.find(beforeNarration)?.groupValues?.getOrNull(1)?.let { candidate ->
            if (isValidCandidateName(candidate)) return candidate to null
        }
        return null to null
    }

    private fun isMidQuoteInterruption(narration: String): Boolean {
        val trimmed = narration.trim()
        return trimmed.isNotEmpty() && trimmed.length <= 80 && !trimmed.contains('\n') &&
            (trimmed.endsWith(",") || trimmed.endsWith(";") || trimmed.endsWith(":"))
    }

    private class MutableCharStats(
        val key: String,
        var displayName: String,
        val aliases: MutableSet<String> = LinkedHashSet(),
        var dialogueCount: Int = 0,
        var maleSignals: Int = 0,
        var femaleSignals: Int = 0,
        var honorificGender: VoiceGender? = null,
    ) {
        fun resolveGender(): VoiceGender {
            // Explicit honorifics (Mr., Mrs., Miss, Sir, Lady, etc.) always win over pronoun counts.
            honorificGender?.let { return it }
            return when {
                maleSignals > femaleSignals -> VoiceGender.MALE
                femaleSignals > maleSignals -> VoiceGender.FEMALE
                else -> VoiceGender.NEUTRAL
            }
        }
    }

    /**
     * Scans a sequence of book paragraphs offline, detects speaking characters, clusters aliases,
     * infers gender hints from honorifics and co-occurring pronouns, and ranks by dialogue count.
     */
    fun scanParagraphs(
        paragraphs: List<String>,
        maxCharacters: Int = 24,
    ): List<ScannedCharacter> {
        val statsByKey = LinkedHashMap<String, MutableCharStats>()
        val recentByGender = mutableMapOf<VoiceGender, String>()
        val lastTwo = ArrayDeque<String>(2)
        var carryQuote = false
        var lastParagraphSpeaker: String? = null

        fun recordSpeaker(raw: String, surroundingNarration: String): String {
            val display = normalizeDisplayName(raw)
            val key = canonicalKey(display)
            val entry = statsByKey.getOrPut(key) {
                MutableCharStats(key = key, displayName = display)
            }
            if (display.length > entry.displayName.length && !display.startsWith("The ", ignoreCase = true)) {
                entry.aliases += entry.displayName
                entry.displayName = display
            } else if (!display.equals(entry.displayName, ignoreCase = true)) {
                entry.aliases += display
            }
            entry.dialogueCount += 1

            detectHonorificGender(display)?.let { g ->
                entry.honorificGender = g
                if (g == VoiceGender.MALE) entry.maleSignals += 10
                else if (g == VoiceGender.FEMALE) entry.femaleSignals += 10
            }
            if (entry.honorificGender == null) {
                detectGivenNameGender(display)?.let { g ->
                    if (g == VoiceGender.MALE) entry.maleSignals += 4
                    else if (g == VoiceGender.FEMALE) entry.femaleSignals += 4
                }
            }
            val maleHits = MALE_PRONOUN_RE.findAll(surroundingNarration).count()
            val femaleHits = FEMALE_PRONOUN_RE.findAll(surroundingNarration).count()
            if (maleHits > femaleHits) entry.maleSignals += 1
            else if (femaleHits > maleHits) entry.femaleSignals += 1

            val gender = entry.resolveGender()
            if (gender != VoiceGender.NEUTRAL) {
                recentByGender[gender] = key
            }
            if (lastTwo.lastOrNull() != key) {
                if (lastTwo.size >= 2) lastTwo.removeFirst()
                lastTwo.addLast(key)
            }
            lastParagraphSpeaker = key
            return key
        }

        for (rawParagraph in paragraphs) {
            val paragraph = rawParagraph.trim()
            if (paragraph.isEmpty()) continue
            val (spans, nextCarry) = segmentParagraph(paragraph, carryQuote)
            val dialogueIndices = spans.indices.filter { spans[it].isDialogue }
            if (dialogueIndices.isEmpty()) {
                // Reset strict 2-speaker ping-pong if there's a long narration-only stretch.
                if (paragraph.length > 260) {
                    lastParagraphSpeaker = null
                }
                // Do NOT scan whole narration paragraphs for pronouns: in single-POV novels,
                // unrelated she/her or he/him pronouns pollute other characters' gender signals.
                carryQuote = nextCarry
                continue
            }

            var currentTurnSpeaker: String? = null
            for (dIdx in dialogueIndices) {
                val prevNarration = if (dIdx > 0 && !spans[dIdx - 1].isDialogue) spans[dIdx - 1].text else ""
                val nextNarration = if (dIdx + 1 < spans.size && !spans[dIdx + 1].isDialogue) spans[dIdx + 1].text else ""

                // Check for mid-quote interruption continuation from previous dialogue span in same paragraph.
                val continuedFromMidQuote = currentTurnSpeaker != null && isMidQuoteInterruption(prevNarration)
                if (continuedFromMidQuote) {
                    statsByKey[currentTurnSpeaker]?.let { it.dialogueCount += 0 }
                    continue
                }

                val (rawName, pronounGender) = extractRawSpeakerFromNarration(prevNarration, nextNarration)
                val resolvedKey = when {
                    rawName != null -> recordSpeaker(rawName, "$prevNarration $nextNarration")
                    pronounGender != null -> {
                        val known = recentByGender[pronounGender]
                        if (known != null) {
                            statsByKey[known]?.let {
                                it.dialogueCount += 1
                                lastParagraphSpeaker = known
                                if (lastTwo.lastOrNull() != known) {
                                    if (lastTwo.size >= 2) lastTwo.removeFirst()
                                    lastTwo.addLast(known)
                                }
                            }
                            known
                        } else null
                    }
                    // Turn-taking fallback when alternating dialogue between 2 known speakers.
                    lastTwo.size == 2 && dIdx == dialogueIndices.first() -> {
                        val nextSpeaker = lastTwo.first()
                        val prevSpeaker = lastTwo.last()
                        if (lastParagraphSpeaker == prevSpeaker) {
                            statsByKey[nextSpeaker]?.let {
                                it.dialogueCount += 1
                                lastParagraphSpeaker = nextSpeaker
                                lastTwo.removeFirst()
                                lastTwo.addLast(nextSpeaker)
                            }
                            nextSpeaker
                        } else null
                    }
                    else -> null
                }
                if (resolvedKey != null) {
                    currentTurnSpeaker = resolvedKey
                }
            }
            carryQuote = nextCarry
        }

        // Cluster aliases such as "Mr. Darcy" <-> "Darcy", "Miss Elizabeth Bennet" <-> "Elizabeth".
        val merged = mergeAliases(statsByKey.values.toList())
        val minCount = if (merged.size > maxCharacters) 2 else 1
        return merged
            .filter { it.dialogueCount >= minCount }
            .sortedWith(compareByDescending<MutableCharStats> { it.dialogueCount }.thenBy { it.displayName.lowercase(Locale.US) })
            .take(maxCharacters)
            .map { entry ->
                ScannedCharacter(
                    canonicalKey = entry.key,
                    displayName = entry.displayName,
                    aliases = entry.aliases
                        .filterNot { it.equals(entry.displayName, ignoreCase = true) }
                        .distinctBy { it.lowercase(Locale.US) }
                        .sorted(),
                    gender = entry.resolveGender(),
                    dialogueCount = entry.dialogueCount,
                )
            }
    }

    private fun mergeAliases(raw: List<MutableCharStats>): List<MutableCharStats> {
        val sorted = raw.sortedWith(
            compareByDescending<MutableCharStats> { it.displayName.split(' ').size }
                .thenByDescending { it.dialogueCount }
        ).toMutableList()
        val result = mutableListOf<MutableCharStats>()
        val consumed = HashSet<String>()

        fun tokensOf(name: String): List<String> =
            canonicalKey(name).split(' ').filter { it.isNotEmpty() && it.trimEnd('.') !in HONORIFIC_PREFIXES }

        fun honorificOf(name: String): String? {
            val first = name.trim().lowercase(Locale.US).substringBefore(' ').trimEnd('.')
            return first.takeIf { it in HONORIFIC_PREFIXES }
        }

        for (candidate in sorted) {
            if (candidate.key in consumed) continue
            val candTokens = tokensOf(candidate.displayName)
            if (candTokens.isEmpty()) continue
            val candHonorific = honorificOf(candidate.displayName)
            val candGender = candidate.honorificGender ?: candidate.resolveGender()
            val target = result.firstOrNull { existing ->
                val existTokens = tokensOf(existing.displayName)
                val existHonorific = honorificOf(existing.displayName)
                val existGender = existing.honorificGender ?: existing.resolveGender()
                // Never merge conflicting genders or differing explicit honorifics (e.g., Mr. Bennet vs Mrs. Bennet).
                if (candGender != VoiceGender.NEUTRAL && existGender != VoiceGender.NEUTRAL && candGender != existGender) {
                    return@firstOrNull false
                }
                if (candHonorific != null && existHonorific != null && candHonorific != existHonorific) {
                    return@firstOrNull false
                }
                // Only merge a bare surname ("Darcy") into a titled entry when there's no conflicting titled sibling.
                val hasBareMatch = candTokens == existTokens && (candHonorific == null || existHonorific == null || candHonorific == existHonorific)
                when {
                    hasBareMatch -> true
                    candTokens.size == 1 && existTokens.size >= 2 -> {
                        val single = candTokens.first()
                        single.length >= 3 && (existTokens.first() == single || existTokens.last() == single)
                    }
                    else -> false
                }
            }
            if (target != null) {
                target.aliases += candidate.displayName
                target.aliases += candidate.aliases
                target.dialogueCount += candidate.dialogueCount
                target.maleSignals += candidate.maleSignals
                target.femaleSignals += candidate.femaleSignals
                if (target.honorificGender == null && candidate.honorificGender != null) {
                    target.honorificGender = candidate.honorificGender
                }
                consumed += candidate.key
            } else {
                result += candidate
            }
        }
        return result
    }

    /**
     * Attributes each span of a single utterance/paragraph against a known cast map.
     * Returns attributed spans and updated turn-taking state.
     */
    fun attributeUtterance(
        text: String,
        castLookup: Map<String, BookCharacter>,
        recentByGender: MutableMap<VoiceGender, BookCharacter>,
        lastTwo: ArrayDeque<BookCharacter>,
        lastSpeaker: BookCharacter?,
        carryOpenQuote: Boolean,
    ): Pair<List<AttributedSpan>, Triple<BookCharacter?, Boolean, Boolean>> {
        val (spans, nextCarry) = segmentParagraph(text, carryOpenQuote)
        if (spans.isEmpty()) return emptyList<AttributedSpan>() to Triple(lastSpeaker, nextCarry, false)

        val attributed = ArrayList<AttributedSpan>(spans.size)
        var currentSpeaker: BookCharacter? = null
        var updatedLast = lastSpeaker
        var matchedAny = false

        fun lookupCharacter(rawName: String): BookCharacter? {
            val key = canonicalKey(rawName)
            castLookup[key]?.let { return it }
            // Check surname / single token fallback inside known cast.
            val tokens = key.split(' ').filter { it.isNotEmpty() && it.trimEnd('.') !in HONORIFIC_PREFIXES }
            for (token in tokens.asReversed()) {
                if (token.length >= 3) {
                    castLookup[token]?.let { return it }
                }
            }
            return null
        }

        fun recordKnown(character: BookCharacter) {
            if (character.gender != VoiceGender.NEUTRAL) {
                recentByGender[character.gender] = character
            }
            if (lastTwo.lastOrNull()?.canonicalKey != character.canonicalKey) {
                if (lastTwo.size >= 2) lastTwo.removeFirst()
                lastTwo.addLast(character)
            }
            updatedLast = character
            currentSpeaker = character
            matchedAny = true
        }

        val dialogueIndices = spans.indices.filter { spans[it].isDialogue }
        val resolvedByIndex = HashMap<Int, BookCharacter?>()

        for (dIdx in dialogueIndices) {
            val prevNarration = if (dIdx > 0 && !spans[dIdx - 1].isDialogue) spans[dIdx - 1].text else ""
            val nextNarration = if (dIdx + 1 < spans.size && !spans[dIdx + 1].isDialogue) spans[dIdx + 1].text else ""

            if (currentSpeaker != null && isMidQuoteInterruption(prevNarration)) {
                resolvedByIndex[dIdx] = currentSpeaker
                continue
            }

            val (rawName, pronounGender) = extractRawSpeakerFromNarration(prevNarration, nextNarration)
            val resolved: BookCharacter? = when {
                rawName != null -> lookupCharacter(rawName)?.also(::recordKnown)
                pronounGender != null -> recentByGender[pronounGender]?.also(::recordKnown)
                lastTwo.size == 2 && dIdx == dialogueIndices.first() -> {
                    val prev = lastTwo.last()
                    val alt = lastTwo.first()
                    if (updatedLast?.canonicalKey == prev.canonicalKey) alt.also(::recordKnown)
                    else null
                }
                else -> null
            }
            resolvedByIndex[dIdx] = resolved
        }

        for ((idx, span) in spans.withIndex()) {
            val speaker = if (span.isDialogue) resolvedByIndex[idx] else null
            attributed += AttributedSpan(
                text = span.text,
                range = span.range,
                isDialogue = span.isDialogue,
                speakerKey = speaker?.canonicalKey,
                speakerDisplay = speaker?.displayName,
            )
        }
        return attributed to Triple(updatedLast, nextCarry, matchedAny)
    }
}

internal object VoiceCastAssigner {
    private val DISTINCT_PITCHES = floatArrayOf(0.90f, 1.08f, 0.86f, 1.12f, 0.94f, 1.04f, 0.88f, 1.10f)

    fun assign(
        characters: List<BookCharacter>,
        narratorPreference: String?,
        customVoices: List<CustomVoice>,
        systemVoices: List<SystemVoiceChoice>,
        bookLocale: Locale,
        overwriteExisting: Boolean = false,
    ): List<BookCharacter> {
        if (characters.isEmpty()) return emptyList()

        val narratorCustomSel = CustomVoices.parsePreference(narratorPreference)
        val narratorCustom = narratorCustomSel?.let { sel -> customVoices.firstOrNull { it.id == sel.voiceId } }
        val narratorSystem = if (narratorCustom == null) narratorPreference else null

        // Priority 1: Multi-speaker custom neural pack (prefer narrator's pack, else any matching language).
        val multiPack = narratorCustom?.takeIf { it.numSpeakers > 1 }
            ?: customVoices.firstOrNull {
                it.numSpeakers > 1 && (bookLocale.language.isEmpty() || it.locale.language.isEmpty() ||
                    it.locale.language.equals(bookLocale.language, ignoreCase = true))
            }

        val usedCustomSids = HashSet<Pair<String, Int>>()
        val usageCount = HashMap<Pair<String, Int>, Int>()
        val narratorKey = narratorCustom?.let { it.id to (narratorCustomSel?.speakerId ?: 0) }
        if (narratorKey != null) {
            usedCustomSids += narratorKey
            usageCount[narratorKey] = 1
        }

        val matchingCustomSingles = customVoices.filter {
            it.numSpeakers == 1 && (bookLocale.language.isEmpty() || it.locale.language.isEmpty() ||
                it.locale.language.equals(bookLocale.language, ignoreCase = true))
        }
        val usedCustomVoices = HashSet<String>()
        if (narratorCustom != null && narratorCustom.numSpeakers == 1) {
            usedCustomVoices += narratorCustom.id
        }

        val matchingSystem = systemVoices.filter {
            bookLocale.language.isEmpty() || it.locale.language.equals(bookLocale.language, ignoreCase = true)
        }.ifEmpty { systemVoices }
        val usedSystemVoices = HashSet<String>()
        if (narratorSystem != null) usedSystemVoices += narratorSystem

        if (!overwriteExisting) {
            for (ch in characters) {
                val pref = ch.voicePreference ?: continue
                if (pref == NARRATOR_VOICE_PREF) continue
                val sel = CustomVoices.parsePreference(pref)
                if (sel != null) {
                    val key = sel.voiceId to sel.speakerId
                    usedCustomSids += key
                    usageCount[key] = (usageCount[key] ?: 0) + 1
                    usedCustomVoices += sel.voiceId
                } else {
                    usedSystemVoices += pref
                }
            }
        }

        var pitchIdx = 0
        fun nextPitch(gender: VoiceGender): Float = when (gender) {
            VoiceGender.MALE -> floatArrayOf(0.90f, 0.85f, 0.94f, 0.82f)[pitchIdx++ % 4]
            VoiceGender.FEMALE -> floatArrayOf(1.08f, 1.14f, 1.04f, 1.18f)[pitchIdx++ % 4]
            VoiceGender.NEUTRAL -> DISTINCT_PITCHES[pitchIdx++ % DISTINCT_PITCHES.size]
        }

        return characters.map { ch ->
            if (!overwriteExisting && !ch.voicePreference.isNullOrBlank()) {
                return@map ch
            }
            // Priority 1: Distinct gender-matched speaker from a multi-speaker neural pack,
            // strictly preferring voices matching the book's language (e.g., US/UK English for English books).
            if (multiPack != null) {
                val allSpeakers = VoiceSpeakerCatalog.speakersFor(multiPack)
                val langFiltered = if (bookLocale.language.isNotEmpty()) {
                    allSpeakers.filter {
                        it.languageCode.isEmpty() || it.languageCode.equals(bookLocale.language, ignoreCase = true)
                    }.ifEmpty { allSpeakers }
                } else allSpeakers
                val unused = langFiltered.filter { (multiPack.id to it.speakerId) !in usedCustomSids }
                val picked = if (ch.gender != VoiceGender.NEUTRAL) {
                    unused.firstOrNull { it.gender == ch.gender }
                        ?: langFiltered
                            .filter { it.gender == ch.gender && (multiPack.id to it.speakerId) != narratorKey }
                            .minByOrNull { usageCount[multiPack.id to it.speakerId] ?: 0 }
                        ?: langFiltered.firstOrNull { it.gender == ch.gender }
                        ?: pickByGender(unused, ch.gender)
                        ?: langFiltered.first()
                } else {
                    unused.firstOrNull { it.gender == VoiceGender.NEUTRAL }
                        ?: unused.firstOrNull()
                        ?: langFiltered
                            .filter { (multiPack.id to it.speakerId) != narratorKey }
                            .minByOrNull { usageCount[multiPack.id to it.speakerId] ?: 0 }
                        ?: langFiltered.first()
                }
                val pickedKey = multiPack.id to picked.speakerId
                usedCustomSids += pickedKey
                usageCount[pickedKey] = (usageCount[pickedKey] ?: 0) + 1
                return@map ch.copy(
                    voicePreference = multiPack.preferenceValue(picked.speakerId),
                    pitchShift = 1.0f,
                )
            }
            // Priority 2: Distinct single-speaker custom neural voices.
            val freeSingle = matchingCustomSingles.firstOrNull { it.id !in usedCustomVoices }
            if (freeSingle != null) {
                usedCustomVoices += freeSingle.id
                return@map ch.copy(
                    voicePreference = freeSingle.preferenceValue,
                    pitchShift = 1.0f,
                )
            }
            // Priority 3: Distinct offline Android system voices + gentle pitch differentiation fallback.
            val freeSys = matchingSystem.firstOrNull { it.name !in usedSystemVoices }
            if (freeSys != null) {
                usedSystemVoices += freeSys.name
                return@map ch.copy(
                    voicePreference = freeSys.name,
                    pitchShift = 1.0f,
                )
            }
            val fallbackSys = matchingSystem.firstOrNull { it.name != narratorSystem }
                ?: matchingSystem.firstOrNull()
            ch.copy(
                voicePreference = fallbackSys?.name ?: NARRATOR_VOICE_PREF,
                pitchShift = nextPitch(ch.gender),
            )
        }
    }

    private fun pickByGender(
        candidates: List<VoiceSpeakerInfo>,
        gender: VoiceGender,
    ): VoiceSpeakerInfo? {
        if (candidates.isEmpty()) return null
        if (gender != VoiceGender.NEUTRAL) {
            candidates.firstOrNull { it.gender == gender }?.let { return it }
        }
        return candidates.firstOrNull { it.gender == VoiceGender.NEUTRAL } ?: candidates.first()
    }
}

/**
 * Thread-safe runtime router mapping each utterance into narrator and character segments
 * while maintaining chapter-scoped pronoun and turn-taking context.
 */
internal class LiveCastRouter(
    characters: List<BookCharacter>,
) {
    private val castLookup: Map<String, BookCharacter> = buildMap {
        for (ch in characters) {
            put(ch.canonicalKey.lowercase(Locale.US), ch)
            put(DialogueAttributor.canonicalKey(ch.displayName), ch)
            for (alias in ch.aliasList) {
                val k = DialogueAttributor.canonicalKey(alias)
                if (k.isNotEmpty() && k !in this) put(k, ch)
            }
        }
    }

    private var lastHref: String? = null
    private val recentByGender = HashMap<VoiceGender, BookCharacter>()
    private val lastTwo = ArrayDeque<BookCharacter>(2)
    private var lastSpeaker: BookCharacter? = null
    private var carryOpenQuote: Boolean = false

    @Synchronized
    fun peekRoute(
        href: String,
        fullText: String,
        spokenText: String,
        dropOffset: Int,
        narratorCustom: CustomVoice?,
        narratorSpeakerId: Int,
        customVoicesById: Map<String, CustomVoice>,
        narratorSystemVoice: String?,
        availableSystemVoiceIds: Set<String>,
        basePitch: Double,
    ): List<RoutedSpeechSegment> {
        val savedHref = lastHref
        val savedRecent = HashMap(recentByGender)
        val savedLastTwo = ArrayList(lastTwo)
        val savedLastSpeaker = lastSpeaker
        val savedCarry = carryOpenQuote
        try {
            return route(
                href = href,
                fullText = fullText,
                spokenText = spokenText,
                dropOffset = dropOffset,
                narratorCustom = narratorCustom,
                narratorSpeakerId = narratorSpeakerId,
                customVoicesById = customVoicesById,
                narratorSystemVoice = narratorSystemVoice,
                availableSystemVoiceIds = availableSystemVoiceIds,
                basePitch = basePitch,
            )
        } finally {
            lastHref = savedHref
            recentByGender.clear()
            recentByGender.putAll(savedRecent)
            lastTwo.clear()
            savedLastTwo.forEach { lastTwo.addLast(it) }
            lastSpeaker = savedLastSpeaker
            carryOpenQuote = savedCarry
        }
    }

    @Synchronized
    fun route(
        href: String,
        fullText: String,
        spokenText: String,
        dropOffset: Int,
        narratorCustom: CustomVoice?,
        narratorSpeakerId: Int,
        customVoicesById: Map<String, CustomVoice>,
        narratorSystemVoice: String?,
        availableSystemVoiceIds: Set<String>,
        basePitch: Double,
    ): List<RoutedSpeechSegment> {
        if (spokenText.isEmpty()) return emptyList()
        if (href != lastHref) {
            lastHref = href
            recentByGender.clear()
            lastTwo.clear()
            lastSpeaker = null
            carryOpenQuote = false
        }

        val effectiveFull = if (fullText.isNotEmpty()) fullText else spokenText
        val safeDrop = dropOffset.coerceIn(0, (effectiveFull.length - spokenText.length).coerceAtLeast(0))

        val (attributed, nextState) = DialogueAttributor.attributeUtterance(
            text = effectiveFull,
            castLookup = castLookup,
            recentByGender = recentByGender,
            lastTwo = lastTwo,
            lastSpeaker = lastSpeaker,
            carryOpenQuote = carryOpenQuote,
        )
        lastSpeaker = nextState.first
        carryOpenQuote = nextState.second

        if (attributed.isEmpty()) {
            return listOf(
                RoutedSpeechSegment(
                    text = spokenText,
                    rangeInUtterance = 0..spokenText.lastIndex,
                    speakerName = null,
                    customVoice = narratorCustom,
                    customSpeakerId = narratorSpeakerId,
                    systemVoiceId = narratorSystemVoice,
                    pitch = basePitch,
                )
            )
        }

        val result = mutableListOf<RoutedSpeechSegment>()
        for (span in attributed) {
            // Clip span to the spoken slice [safeDrop, safeDrop + spokenText.length).
            val clipStart = maxOf(span.range.first, safeDrop)
            val clipEndExclusive = minOf(span.range.last + 1, safeDrop + spokenText.length)
            if (clipEndExclusive <= clipStart) continue

            val relStart = (clipStart - safeDrop).coerceIn(0, spokenText.lastIndex)
            val relEnd = (clipEndExclusive - safeDrop - 1).coerceIn(relStart, spokenText.lastIndex)
            val sliceText = spokenText.substring(relStart, relEnd + 1)
            if (sliceText.isBlank() && result.isEmpty()) continue

            val character = span.speakerKey?.let { castLookup[it] }
            val resolved = resolveVoice(
                character = character,
                narratorCustom = narratorCustom,
                narratorSpeakerId = narratorSpeakerId,
                customVoicesById = customVoicesById,
                narratorSystemVoice = narratorSystemVoice,
                availableSystemVoiceIds = availableSystemVoiceIds,
                basePitch = basePitch,
            )

            val prev = result.lastOrNull()
            if (prev != null &&
                prev.speakerName == resolved.speakerName &&
                prev.customVoice?.id == resolved.customVoice?.id &&
                prev.customSpeakerId == resolved.customSpeakerId &&
                prev.systemVoiceId == resolved.systemVoiceId &&
                prev.pitch == resolved.pitch
            ) {
                val mergedRange = prev.rangeInUtterance.first..relEnd
                result[result.lastIndex] = prev.copy(
                    text = spokenText.substring(mergedRange.first, mergedRange.last + 1),
                    rangeInUtterance = mergedRange,
                )
            } else {
                result += RoutedSpeechSegment(
                    text = sliceText,
                    rangeInUtterance = relStart..relEnd,
                    speakerName = resolved.speakerName,
                    customVoice = resolved.customVoice,
                    customSpeakerId = resolved.customSpeakerId,
                    systemVoiceId = resolved.systemVoiceId,
                    pitch = resolved.pitch,
                )
            }
        }

        return if (result.isEmpty()) {
            listOf(
                RoutedSpeechSegment(
                    text = spokenText,
                    rangeInUtterance = 0..spokenText.lastIndex,
                    speakerName = null,
                    customVoice = narratorCustom,
                    customSpeakerId = narratorSpeakerId,
                    systemVoiceId = narratorSystemVoice,
                    pitch = basePitch,
                )
            )
        } else {
            result
        }
    }

    private data class ResolvedVoice(
        val speakerName: String?,
        val customVoice: CustomVoice?,
        val customSpeakerId: Int,
        val systemVoiceId: String?,
        val pitch: Double,
    )

    private fun resolveVoice(
        character: BookCharacter?,
        narratorCustom: CustomVoice?,
        narratorSpeakerId: Int,
        customVoicesById: Map<String, CustomVoice>,
        narratorSystemVoice: String?,
        availableSystemVoiceIds: Set<String>,
        basePitch: Double,
    ): ResolvedVoice {
        if (character == null || character.isUsingNarratorFallback) {
            return ResolvedVoice(
                speakerName = null,
                customVoice = narratorCustom,
                customSpeakerId = narratorSpeakerId,
                systemVoiceId = narratorSystemVoice,
                pitch = basePitch,
            )
        }
        val pref = character.voicePreference
        val customSel = CustomVoices.parsePreference(pref)
        if (customSel != null) {
            val pack = customVoicesById[customSel.voiceId]
            if (pack != null) {
                val sid = customSel.speakerId.coerceIn(0, (pack.numSpeakers - 1).coerceAtLeast(0))
                return ResolvedVoice(
                    speakerName = character.displayName,
                    customVoice = pack,
                    customSpeakerId = sid,
                    systemVoiceId = null,
                    pitch = basePitch,
                )
            }
        } else if (!pref.isNullOrBlank() && (availableSystemVoiceIds.isEmpty() || pref in availableSystemVoiceIds)) {
            return ResolvedVoice(
                speakerName = character.displayName,
                customVoice = null,
                customSpeakerId = 0,
                systemVoiceId = pref,
                pitch = (basePitch * character.pitchShift).coerceIn(0.6, 1.5),
            )
        }
        // Fallback to narrator voice whenever assigned voice is missing or removed.
        return ResolvedVoice(
            speakerName = null,
            customVoice = narratorCustom,
            customSpeakerId = narratorSpeakerId,
            systemVoiceId = narratorSystemVoice,
            pitch = basePitch,
        )
    }
}

@OptIn(ExperimentalReadiumApi::class)
internal object BookCharacterScanner {
    suspend fun scanBook(
        context: Context,
        library: Library,
        book: Book,
        onProgress: (done: Int, total: Int, foundSoFar: Int) -> Unit = { _, _, _ -> },
    ): List<BookCharacter> = withContext(Dispatchers.IO) {
        val paragraphs = mutableListOf<String>()
        var bookLocale: Locale = Locale.getDefault()

        if (book.format == "PDF") {
            val file = library.file(book)
            runCatching { PdfSpeech.language(context, file) }.getOrNull()?.let { tag ->
                bookLocale = Locale.forLanguageTag(tag.replace('_', '-'))
            }
            var pageCount = 0
            PdfSpeech.forEachEmbeddedPage(context, file) { page, pageParagraphs ->
                currentCoroutineContext().ensureActive()
                paragraphs += pageParagraphs
                pageCount = page
                onProgress(pageCount, pageCount.coerceAtLeast(1), 0)
            }
        } else {
            val publication = library.open(book, forSpeech = true)
            try {
                publication.metadata.language?.locale?.takeIf { it.language.isNotEmpty() }?.let {
                    bookLocale = it
                }
                val order = publication.readingOrder
                val total = order.size.coerceAtLeast(1)
                for ((index, link) in order.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val resource = publication.get(link)
                    val html = if (resource != null) {
                        try {
                            resource.read().getOrNull()?.decodeToString()
                        } finally {
                            resource.close()
                        }
                    } else null
                    if (!html.isNullOrBlank()) {
                        val doc = Jsoup.parse(html)
                        doc.select("script, style, nav").remove()
                        val blocks = doc.select("p, blockquote, h1, h2, h3, h4, h5, h6")
                        if (blocks.isNotEmpty()) {
                            for (el in blocks) {
                                val t = el.text().trim()
                                if (t.isNotEmpty()) paragraphs += t
                            }
                        } else {
                            doc.body().text().split(Regex("""\n{2,}""")).forEach { block ->
                                val t = block.trim()
                                if (t.isNotEmpty()) paragraphs += t
                            }
                        }
                    }
                    onProgress(index + 1, total, 0)
                }
            } finally {
                publication.close()
            }
        }

        val scanned = DialogueAttributor.scanParagraphs(paragraphs)
        val existing = library.books.charactersForBook(book.id)
        val narratorPref = ReadAloudPrefs.effectiveNarratorVoice(context, book.id)
        val customVoices = CustomVoices.list(context)
        val mergedList = mergeScannedCharacters(
            bookId = book.id,
            scanned = scanned,
            existing = existing,
            customVoices = customVoices,
            bookLocale = bookLocale,
        )
        val systemVoices = SpeechVoiceCache.getOrLoad(context).map { voice ->
            SystemVoiceChoice(
                name = voice.name,
                locale = voice.locale,
                displayName = voice.locale.getDisplayName(),
            )
        }
        val assigned = VoiceCastAssigner.assign(
            characters = mergedList,
            narratorPreference = narratorPref,
            customVoices = customVoices,
            systemVoices = systemVoices,
            bookLocale = bookLocale,
            overwriteExisting = false,
        )
        library.replaceCharacters(book.id, assigned)
        onProgress(1, 1, assigned.size)
        library.books.charactersForBook(book.id)
    }

    internal fun mergeScannedCharacters(
        bookId: String,
        scanned: List<ScannedCharacter>,
        existing: List<BookCharacter>,
        customVoices: List<CustomVoice>,
        bookLocale: Locale,
    ): List<BookCharacter> {
        val existingByKey = existing.associateBy { it.canonicalKey }
        val customById = customVoices.associateBy { it.id }
        val mergedList = mutableListOf<BookCharacter>()
        val seenKeys = HashSet<String>()
        for (sc in scanned) {
            seenKeys += sc.canonicalKey
            val prev = existingByKey[sc.canonicalKey]
            mergedList += if (prev != null) {
                val newGender = if (sc.gender != VoiceGender.NEUTRAL) sc.gender else prev.gender
                val prevPref = prev.voicePreference
                var clearVoice = newGender != prev.gender && newGender != VoiceGender.NEUTRAL
                if (!clearVoice && !prevPref.isNullOrBlank() && prevPref != NARRATOR_VOICE_PREF) {
                    val sel = CustomVoices.parsePreference(prevPref)
                    val pack = sel?.let { customById[it.voiceId] }
                    if (pack != null && pack.numSpeakers > 1) {
                        val sp = VoiceSpeakerCatalog.speakerInfo(pack, sel.speakerId)
                        val langMismatch = bookLocale.language.isNotEmpty() &&
                            sp.languageCode.isNotEmpty() &&
                            !sp.languageCode.equals(bookLocale.language, ignoreCase = true)
                        val genderMismatch = newGender != VoiceGender.NEUTRAL &&
                            sp.gender != VoiceGender.NEUTRAL &&
                            sp.gender != newGender
                        if (langMismatch || genderMismatch) {
                            clearVoice = true
                        }
                    }
                }
                prev.copy(
                    displayName = prev.displayName,
                    aliases = (prev.aliasList + sc.aliases).distinctBy { it.lowercase(Locale.US) }.joinToString("|"),
                    genderHint = newGender.name,
                    dialogueCount = sc.dialogueCount,
                    voicePreference = if (clearVoice) null else prevPref,
                )
            } else {
                BookCharacter(
                    bookId = bookId,
                    canonicalKey = sc.canonicalKey,
                    displayName = sc.displayName,
                    aliases = sc.aliases.joinToString("|"),
                    genderHint = sc.gender.name,
                    dialogueCount = sc.dialogueCount,
                )
            }
        }
        // Keep only manually added characters (dialogueCount == 0); prune stale auto-scanned entries.
        for (prev in existing) {
            if (prev.canonicalKey !in seenKeys && prev.dialogueCount == 0) {
                mergedList += prev
            }
        }
        return mergedList
    }
}
