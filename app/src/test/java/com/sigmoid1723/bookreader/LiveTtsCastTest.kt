package com.sigmoid1723.bookreader

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTtsCastTest {
    private val sampleId = "a".repeat(64)
    private val otherId = "b".repeat(64)

    @Test
    fun segmentParagraphHandlesQuotesContractionsEmDashAndCarry() {
        // Straight quotes + contraction inside dialogue
        val (s1, c1) = DialogueAttributor.segmentParagraph("""Alice said, "Don't touch the king's crown!" softly.""")
        assertFalse(c1)
        assertEquals(3, s1.size)
        assertFalse(s1[0].isDialogue)
        assertTrue(s1[1].isDialogue)
        assertEquals(""""Don't touch the king's crown!"""", s1[1].text)
        assertFalse(s1[2].isDialogue)

        // Curly quotes
        val (s2, c2) = DialogueAttributor.segmentParagraph("“Good morning,” whispered Elena.")
        assertFalse(c2)
        assertEquals(2, s2.size)
        assertTrue(s2[0].isDialogue)
        assertEquals("“Good morning,”", s2[0].text)

        // Guillemets
        val (s3, c3) = DialogueAttributor.segmentParagraph("«Bonjour!» dit Pierre.")
        assertFalse(c3)
        assertTrue(s3[0].isDialogue)
        assertEquals("«Bonjour!»", s3[0].text)

        // Em-dash dialogue with narration tag
        val (s4, c4) = DialogueAttributor.segmentParagraph("— Wait for me — cried Leo.")
        assertFalse(c4)
        assertTrue(s4[0].isDialogue)
        assertFalse(s4[1].isDialogue)

        // Unclosed quote carries over to next paragraph
        val (s5, c5) = DialogueAttributor.segmentParagraph("“First paragraph of a long speech.")
        assertTrue(c5)
        assertTrue(s5.single().isDialogue)
        val (s6, c6) = DialogueAttributor.segmentParagraph("Second paragraph ends here.”", carryOpenQuote = c5)
        assertFalse(c6)
        assertTrue(s6.single().isDialogue)
    }

    @Test
    fun scanParagraphsDetectsCharactersFablesAliasesGendersAndTurnTaking() {
        val paragraphs = listOf(
            "“Don't go into the dark woods,” said Alice. She adjusted her cloak.",
            "“Why not?” asked Mr. Darcy. He smiled warmly.",
            "“Because the wind howls,” Alice replied.",
            "Darcy chuckled, “I am not afraid.”",
            "“Please, mighty king!” squeaked the Mouse. “Spare me.”",
            "The Lion roared: “Run away, little one!”",
            "“Wait,” said Alice, “I forgot my map.”",
            "“Here it is.”", // Alternating turn-taking should resolve to Darcy / Alice context
        )
        val found = DialogueAttributor.scanParagraphs(paragraphs)
        val byKey = found.associateBy { it.canonicalKey }

        assertTrue("Expected Alice in $found", byKey.containsKey("alice"))
        assertTrue("Expected Darcy/Mr. Darcy in $found", byKey.containsKey("mr. darcy") || byKey.containsKey("darcy"))
        assertTrue("Expected Lion in $found", byKey.containsKey("lion"))
        assertTrue("Expected Mouse in $found", byKey.containsKey("mouse"))

        assertEquals(VoiceGender.FEMALE, byKey.getValue("alice").gender)
        val darcy = byKey["mr. darcy"] ?: byKey.getValue("darcy")
        assertEquals(VoiceGender.MALE, darcy.gender)
        assertTrue("Alias merging should combine Darcy and Mr. Darcy", darcy.dialogueCount >= 2)
    }

    @Test
    fun voiceCastAssignerUsesKokoroKittenSupertonicAndSystemFallback() {
        val kokoro = CustomVoice(
            id = sampleId,
            name = "Kokoro Multi",
            engineType = CustomVoiceEngineType.KOKORO,
            languageTag = "en-US",
            sampleRate = 24_000,
            numSpeakers = 53,
            totalBytes = 1000L,
            addedAt = 1L,
            modelFile = "kokoro.onnx",
            voicesFile = "voices.bin",
            tokensFile = "tokens.txt",
        )
        val chars = listOf(
            BookCharacter(id = 1, bookId = "b1", canonicalKey = "alice", displayName = "Alice", genderHint = VoiceGender.FEMALE.name, dialogueCount = 10),
            BookCharacter(id = 2, bookId = "b1", canonicalKey = "bob", displayName = "Bob", genderHint = VoiceGender.MALE.name, dialogueCount = 8),
            BookCharacter(id = 3, bookId = "b1", canonicalKey = "claire", displayName = "Claire", genderHint = VoiceGender.FEMALE.name, dialogueCount = 5),
        )
        val narratorPref = kokoro.preferenceValue(0) // Reserve sid=0 (af_alloy)
        val assigned = VoiceCastAssigner.assign(
            characters = chars,
            narratorPreference = narratorPref,
            customVoices = listOf(kokoro),
            systemVoices = emptyList(),
            bookLocale = Locale.US,
        )
        val sels = assigned.mapNotNull { CustomVoices.parsePreference(it.voicePreference) }
        assertEquals(3, sels.size)
        assertTrue("Narrator sid 0 must be reserved", sels.none { it.speakerId == 0 })
        assertEquals(3, sels.map { it.speakerId }.toSet().size)
        val speakers = VoiceSpeakerCatalog.speakersFor(kokoro)
        assertEquals(53, speakers.size)
        assertEquals(VoiceGender.FEMALE, speakers[sels[0].speakerId].gender)
        assertEquals(VoiceGender.MALE, speakers[sels[1].speakerId].gender)
        assertEquals(VoiceGender.FEMALE, speakers[sels[2].speakerId].gender)

        // Kitten 8-voice pack check
        val kitten = kokoro.copy(id = otherId, name = "Kitten Nano", engineType = CustomVoiceEngineType.KITTEN, numSpeakers = 8)
        assertEquals(8, VoiceSpeakerCatalog.speakersFor(kitten).size)

        // Supertonic multi-style check (first half female, second half male)
        val supertonic = kokoro.copy(id = otherId, name = "Supertonic", engineType = CustomVoiceEngineType.SUPERTONIC, numSpeakers = 4, tokensFile = "")
        val supSpeakers = VoiceSpeakerCatalog.speakersFor(supertonic)
        assertEquals(4, supSpeakers.size)
        assertEquals(VoiceGender.FEMALE, supSpeakers[0].gender)
        assertEquals(VoiceGender.FEMALE, supSpeakers[1].gender)
        assertEquals(VoiceGender.MALE, supSpeakers[2].gender)
        assertEquals(VoiceGender.MALE, supSpeakers[3].gender)

        // System voice fallback with pitch differentiation when fewer voices than characters
        val sysFallback = VoiceCastAssigner.assign(
            characters = chars,
            narratorPreference = "en-us-x-sfg",
            customVoices = emptyList(),
            systemVoices = listOf(SystemVoiceChoice("en-us-x-sfg", Locale.US, "English (US)")),
            bookLocale = Locale.US,
        )
        assertTrue(sysFallback.all { !it.voicePreference.isNullOrBlank() })
        assertNotEquals(sysFallback[0].pitchShift, sysFallback[1].pitchShift)
    }

    @Test
    fun liveCastRouterRoutesOffsetsFallbackAndChapterResets() {
        val kokoro = CustomVoice(
            id = sampleId,
            name = "Kokoro",
            engineType = CustomVoiceEngineType.KOKORO,
            languageTag = "en-US",
            sampleRate = 24_000,
            numSpeakers = 53,
            totalBytes = 1000L,
            addedAt = 1L,
            modelFile = "kokoro.onnx",
            voicesFile = "voices.bin",
            tokensFile = "tokens.txt",
        )
        val alice = BookCharacter(
            id = 1, bookId = "b1", canonicalKey = "alice", displayName = "Alice",
            genderHint = VoiceGender.FEMALE.name, dialogueCount = 5,
            voicePreference = kokoro.preferenceValue(2),
        )
        val ghost = BookCharacter(
            id = 2, bookId = "b1", canonicalKey = "ghost", displayName = "Ghost",
            genderHint = VoiceGender.NEUTRAL.name, dialogueCount = 2,
            voicePreference = "custom:${"c".repeat(64)}:3", // Removed pack -> must fall back to narrator
        )
        val router = LiveCastRouter(listOf(alice, ghost))

        val full = """“Hello world,” said Alice."""
        val segments = router.route(
            href = "ch1.xhtml",
            fullText = full,
            spokenText = full,
            dropOffset = 0,
            narratorCustom = kokoro,
            narratorSpeakerId = 0,
            customVoicesById = mapOf(kokoro.id to kokoro),
            narratorSystemVoice = null,
            availableSystemVoiceIds = emptySet(),
            basePitch = 1.0,
        )
        assertEquals(2, segments.size)
        assertEquals("Alice", segments[0].speakerName)
        assertEquals(2, segments[0].customSpeakerId)
        assertNull(segments[1].speakerName)
        assertEquals(0, segments[1].customSpeakerId)
        for (seg in segments) {
            assertTrue(seg.rangeInUtterance.first >= 0)
            assertTrue(seg.rangeInUtterance.last < full.length)
            assertEquals(full.substring(seg.rangeInUtterance.first, seg.rangeInUtterance.last + 1), seg.text)
        }

        // Mid-sentence resume with dropOffset must keep indices strictly inside spokenText.
        val drop = 6
        val spoken = full.drop(drop)
        val resumedSegments = router.route(
            href = "ch1.xhtml",
            fullText = full,
            spokenText = spoken,
            dropOffset = drop,
            narratorCustom = kokoro,
            narratorSpeakerId = 0,
            customVoicesById = mapOf(kokoro.id to kokoro),
            narratorSystemVoice = null,
            availableSystemVoiceIds = emptySet(),
            basePitch = 1.0,
        )
        for (seg in resumedSegments) {
            assertTrue(seg.rangeInUtterance.first in spoken.indices)
            assertTrue(seg.rangeInUtterance.last in spoken.indices)
            assertEquals(spoken.substring(seg.rangeInUtterance.first, seg.rangeInUtterance.last + 1), seg.text)
        }

        // Missing voice pack falls back to narrator voice (speakerId = 0, speakerName = null).
        val ghostLine = """“Boo!” whispered Ghost."""
        val ghostSegs = router.route(
            href = "ch2.xhtml",
            fullText = ghostLine,
            spokenText = ghostLine,
            dropOffset = 0,
            narratorCustom = kokoro,
            narratorSpeakerId = 0,
            customVoicesById = mapOf(kokoro.id to kokoro),
            narratorSystemVoice = null,
            availableSystemVoiceIds = emptySet(),
            basePitch = 1.0,
        )
        assertTrue(ghostSegs.all { it.speakerName == null && it.customSpeakerId == 0 })
    }

    @Test
    fun parsePreferenceHandlesLegacyAndMultiSpeakerIds() {
        val base = "custom:$sampleId"
        val parsedBase = CustomVoices.parsePreference(base)
        assertNotNull(parsedBase)
        assertEquals(sampleId, parsedBase?.voiceId)
        assertEquals(0, parsedBase?.speakerId)

        val parsedSid = CustomVoices.parsePreference("$base:14")
        assertNotNull(parsedSid)
        assertEquals(sampleId, parsedSid?.voiceId)
        assertEquals(14, parsedSid?.speakerId)
        assertEquals(sampleId, CustomVoices.customVoiceId("$base:14"))

        assertNull(CustomVoices.parsePreference("custom:$sampleId:-1"))
        assertNull(CustomVoices.parsePreference("custom:$sampleId:abc"))
        assertNull(CustomVoices.parsePreference("en-us-x-sfg"))
        assertNull(CustomVoices.parsePreference(null))
    }

    @Test
    fun honorificsSeparateCouplesOverridePronounsAndSkipPossessives() {
        val paragraphs = listOf(
            "Elizabeth walked past Mrs. Bennet’s drawing room while she sighed deeply and folded her handkerchief.",
            "“My dear Mr. Bennet,” said Mrs. Bennet, “have you heard about Netherfield Park?” She looked at her husband.",
            "“No, I have not,” replied Mr. Bennet dryly.",
            "“You are quite mistaken,” cried Mrs. Bennet’s sister? No, “you are mistaken,” said Mrs. Bennet’s.",
            "Elizabeth turned to her mother and sister; she watched Mr. Darcy standing silently beside her.",
            "“Indeed,” said Mr. Darcy. Elizabeth felt her heart race as she looked away.",
            "“Good evening,” murmured Wickham. She smiled at her new acquaintance.",
            "“A fine evening,” replied Mr. Wickham.",
        )
        val found = DialogueAttributor.scanParagraphs(paragraphs)
        val byKey = found.associateBy { it.canonicalKey }

        assertTrue("Expected Mr. Bennet in $found", byKey.containsKey("mr. bennet"))
        assertTrue("Expected Mrs. Bennet in $found", byKey.containsKey("mrs. bennet"))
        assertEquals(VoiceGender.MALE, byKey.getValue("mr. bennet").gender)
        assertEquals(VoiceGender.FEMALE, byKey.getValue("mrs. bennet").gender)
        assertTrue("Possessive must not create duplicate character: $found", found.none { "’s" in it.displayName || "'s" in it.displayName })

        assertTrue("Expected Mr. Darcy in $found", byKey.containsKey("mr. darcy"))
        assertEquals(VoiceGender.MALE, byKey.getValue("mr. darcy").gender)

        val wickham = byKey["mr. wickham"] ?: byKey.getValue("wickham")
        assertEquals(VoiceGender.MALE, wickham.gender)
    }

    @Test
    fun voiceCastAssignerKeepsEnglishBooksOnEnglishKokoroVoicesAndMaps54Speakers() {
        val kokoro54 = CustomVoice(
            id = sampleId,
            name = "Kokoro Multi-Lang",
            engineType = CustomVoiceEngineType.KOKORO,
            languageTag = "en-US",
            sampleRate = 24_000,
            numSpeakers = 54,
            totalBytes = 1000L,
            addedAt = 1L,
            modelFile = "model.int8.onnx",
            voicesFile = "voices.bin",
            tokensFile = "tokens.txt",
        )
        val speakers = VoiceSpeakerCatalog.speakersFor(kokoro54)
        assertEquals(54, speakers.size)
        assertEquals("Santa", speakers[53].name)
        assertEquals("es", speakers[53].languageCode)

        val largeCast = (1..20).map { idx ->
            BookCharacter(
                id = idx.toLong(),
                bookId = "pp",
                canonicalKey = "char$idx",
                displayName = "Char $idx",
                genderHint = if (idx % 2 == 0) VoiceGender.MALE.name else VoiceGender.FEMALE.name,
                dialogueCount = 30 - idx,
            )
        }
        val assigned = VoiceCastAssigner.assign(
            characters = largeCast,
            narratorPreference = kokoro54.preferenceValue(3), // Heart (US Female)
            customVoices = listOf(kokoro54),
            systemVoices = emptyList(),
            bookLocale = Locale.US,
        )
        for (ch in assigned) {
            val sel = requireNotNull(CustomVoices.parsePreference(ch.voicePreference))
            val sp = speakers[sel.speakerId]
            assertEquals("Character ${ch.displayName} got non-English voice ${sp.name} (${sp.detail})", "en", sp.languageCode)
            assertEquals("Gender mismatch for ${ch.displayName} -> ${sp.name}", ch.gender, sp.gender)
        }
    }

    @Test
    fun ttsTextNormalizerStripsQuotesExpandsAbbreviationsAndSplitsFastClauses() {
        val input = "“My dear Mr. Bennet , ” said Mrs. Bennet — “have you heard that Netherfield Park is let ?”"
        val normalized = TtsTextNormalizer.normalizeForNeuralTts(input)
        assertFalse(normalized.contains('“'))
        assertFalse(normalized.contains('”'))
        assertFalse(normalized.contains('—'))
        assertTrue(normalized.contains("My dear Mister Bennet,"))
        assertTrue(normalized.contains("Missus Bennet"))
        assertTrue(normalized.contains("have you heard"))
        assertFalse("Space before comma should be collapsed: $normalized", normalized.contains(" ,"))
        assertFalse("Space before question mark should be collapsed: $normalized", normalized.contains(" ?"))

        val normalSentence = "However little known the feelings or views of such a man may be on his first entering a neighbourhood, this truth is so well fixed in the minds of the surrounding families, that he is considered as the rightful property of some one or other of their daughters."
        val whole = TtsTextNormalizer.splitIntoFastClauses(normalSentence)
        assertEquals("Normal 260-char sentence should stay intact for natural prosody", 1, whole.size)

        val veryLong = "$normalSentence $normalSentence"
        val clauses = TtsTextNormalizer.splitIntoFastClauses(veryLong)
        assertTrue("Expected at least 2 clauses for 500+ char text, got ${clauses.size}", clauses.size >= 2)
        assertTrue("First clause should end cleanly within limit: ${clauses.first().length}", clauses.first().length <= 285)
    }

    @Test
    fun voiceCastAssignerReusesSameGenderEnglishVoicesBeforeCrossGenderFallback() {
        val kokoro54 = CustomVoice(
            id = sampleId,
            name = "Kokoro Multi-Lang",
            engineType = CustomVoiceEngineType.KOKORO,
            languageTag = "en-US",
            sampleRate = 24_000,
            numSpeakers = 54,
            totalBytes = 1000L,
            addedAt = 1L,
            modelFile = "model.int8.onnx",
            voicesFile = "voices.bin",
            tokensFile = "tokens.txt",
        )
        val speakers = VoiceSpeakerCatalog.speakersFor(kokoro54)
        val chars = (1..18).map { i ->
            BookCharacter(
                id = i.toLong(),
                bookId = "pp",
                canonicalKey = "f$i",
                displayName = "Lady $i",
                genderHint = VoiceGender.FEMALE.name,
                dialogueCount = 50 - i,
            )
        } + (19..22).map { i ->
            BookCharacter(
                id = i.toLong(),
                bookId = "pp",
                canonicalKey = "m$i",
                displayName = "Lord $i",
                genderHint = VoiceGender.MALE.name,
                dialogueCount = 50 - i,
            )
        }
        val assigned = VoiceCastAssigner.assign(
            characters = chars,
            narratorPreference = kokoro54.preferenceValue(3), // Heart (US Female)
            customVoices = listOf(kokoro54),
            systemVoices = emptyList(),
            bookLocale = Locale.US,
        )
        for (ch in assigned) {
            val sel = requireNotNull(CustomVoices.parsePreference(ch.voicePreference))
            val sp = speakers[sel.speakerId]
            assertEquals("Non-English voice ${sp.name} assigned to ${ch.displayName}", "en", sp.languageCode)
            assertEquals("Cross-gender fallback ${sp.name} (${sp.gender}) assigned to ${ch.displayName} (${ch.gender})", ch.gender, sp.gender)
        }
    }

    @Test
    fun kokoroLexiconOrderingAndFstFilteringPreferEnglish() {
        val rawLexicons = listOf("lexicon-gb-en.txt", "lexicon-us-en.txt", "lexicon-zh.txt")
        assertEquals(
            listOf("lexicon-us-en.txt", "lexicon-gb-en.txt", "lexicon-zh.txt"),
            CustomVoices.orderKokoroLexicons(rawLexicons, "en-US"),
        )
        assertEquals(
            listOf("lexicon-us-en.txt", "lexicon-gb-en.txt", "lexicon-zh.txt"),
            CustomVoices.orderKokoroLexicons(rawLexicons, ""),
        )
        assertEquals(
            listOf("lexicon-gb-en.txt", "lexicon-us-en.txt", "lexicon-zh.txt"),
            CustomVoices.orderKokoroLexicons(rawLexicons, "en-GB"),
        )

        val fsts = listOf("date-zh.fst", "phone-zh.fst", "en-tn.fst")
        assertEquals(
            listOf("en-tn.fst"),
            CustomVoices.filterRuleFsts(fsts, CustomVoiceEngineType.KOKORO, "en-US"),
        )
        assertEquals(
            fsts,
            CustomVoices.filterRuleFsts(fsts, CustomVoiceEngineType.KOKORO, "zh-CN"),
        )
        assertEquals(
            fsts,
            CustomVoices.filterRuleFsts(fsts, CustomVoiceEngineType.VITS, "en-US"),
        )
    }

    @Test
    fun pcmAudioConditionerSoftLimitsAndFadesEdges() {
        val raw = FloatArray(1000) { idx ->
            when (idx) {
                200 -> 1.8f
                201 -> -2.5f
                202 -> Float.NaN
                203 -> Float.POSITIVE_INFINITY
                else -> 0.5f
            }
        }
        val out = PcmAudioConditioner.condition(raw, sampleRate = 24_000, fadeIn = true, fadeOut = true)
        assertEquals(raw.size, out.size)
        assertTrue("Positive spike must be soft-limited <= 1.0: ${out[200]}", out[200] in 0.92f..1.0f)
        assertTrue("Negative spike must be soft-limited >= -1.0: ${out[201]}", out[201] in -1.0f..-0.92f)
        assertEquals(0f, out[202], 0f)
        assertEquals(0f, out[203], 0f)
        assertEquals("Fade-in start should be 0", 0f, out.first(), 1e-5f)
        assertEquals("Fade-out end should be 0", 0f, out.last(), 1e-5f)
        assertEquals("Interior sample should stay untouched", 0.5f, out[500], 1e-5f)
    }

    @Test
    fun mergeScannedCharactersRefreshesGenderResetsBadVoiceAndPrunesStaleAutoRows() {
        val kokoro54 = CustomVoice(
            id = sampleId,
            name = "Kokoro Multi-Lang",
            engineType = CustomVoiceEngineType.KOKORO,
            languageTag = "en-US",
            sampleRate = 24_000,
            numSpeakers = 54,
            totalBytes = 1000L,
            addedAt = 1L,
            modelFile = "model.int8.onnx",
            voicesFile = "voices.bin",
            tokensFile = "tokens.txt",
        )
        val existing = listOf(
            // Stale wrong gender (Female -> Male) should refresh gender and clear voice.
            BookCharacter(
                id = 1, bookId = "pp", canonicalKey = "mr. darcy", displayName = "Mr. Darcy",
                genderHint = VoiceGender.FEMALE.name, dialogueCount = 80,
                voicePreference = kokoro54.preferenceValue(2), // Bella (US Female)
            ),
            // Correct gender but stale non-English voice (Dora = sid 28, ES) should clear voice.
            BookCharacter(
                id = 2, bookId = "pp", canonicalKey = "maria", displayName = "Maria",
                genderHint = VoiceGender.FEMALE.name, dialogueCount = 4,
                voicePreference = kokoro54.preferenceValue(28), // Dora (ES Female)
            ),
            // Stale auto-scanned possessive duplicate should be pruned.
            BookCharacter(
                id = 3, bookId = "pp", canonicalKey = "mrs. bennet’s", displayName = "Mrs. Bennet’s",
                genderHint = VoiceGender.FEMALE.name, dialogueCount = 6,
                voicePreference = kokoro54.preferenceValue(28),
            ),
            // Manually added character (dialogueCount == 0) must be preserved.
            BookCharacter(
                id = 4, bookId = "pp", canonicalKey = "narrator ghost", displayName = "Narrator Ghost",
                genderHint = VoiceGender.NEUTRAL.name, dialogueCount = 0,
                voicePreference = kokoro54.preferenceValue(11),
            ),
        )
        val scanned = listOf(
            ScannedCharacter("mr. darcy", "Mr. Darcy", emptyList(), VoiceGender.MALE, 82),
            ScannedCharacter("maria", "Maria", emptyList(), VoiceGender.FEMALE, 5),
        )
        val merged = BookCharacterScanner.mergeScannedCharacters(
            bookId = "pp",
            scanned = scanned,
            existing = existing,
            customVoices = listOf(kokoro54),
            bookLocale = Locale.US,
        )
        val byKey = merged.associateBy { it.canonicalKey }
        assertEquals(3, merged.size)
        assertFalse("Stale possessive auto-row should be pruned", byKey.containsKey("mrs. bennet’s"))
        assertTrue("Manual character should be kept", byKey.containsKey("narrator ghost"))
        assertEquals(VoiceGender.MALE, byKey.getValue("mr. darcy").gender)
        assertNull("Voice should reset when gender changes", byKey.getValue("mr. darcy").voicePreference)
        assertNull("Non-English voice should reset on English book", byKey.getValue("maria").voicePreference)
    }

    @Test
    fun supertonicCatalogMatchesRealTenVoiceOrderAndCastsBothGenders() {
        val supertonic = CustomVoice(
            id = otherId,
            name = "Supertonic 2 Lite",
            engineType = CustomVoiceEngineType.SUPERTONIC,
            languageTag = "en-US",
            sampleRate = 44_100,
            numSpeakers = 10,
            totalBytes = 1000L,
            addedAt = 1L,
            modelFile = "duration_predictor.int8.onnx",
            vocoderFile = "vocoder.int8.onnx",
            textEncoderFile = "text_encoder.int8.onnx",
            vectorEstimatorFile = "vector_estimator.int8.onnx",
            ttsJsonFile = "tts.json",
            unicodeIndexerFile = "unicode_indexer.bin",
            voiceStyleFile = "voice.bin",
        )
        val speakers = VoiceSpeakerCatalog.speakersFor(supertonic)
        assertEquals(10, speakers.size)
        assertEquals("Clara (F1)", speakers[0].name)
        assertEquals("Grace (F5)", speakers[4].name)
        assertEquals("Arthur (M1)", speakers[5].name)
        assertEquals("Julian (M5)", speakers[9].name)
        assertTrue((0..4).all { speakers[it].gender == VoiceGender.FEMALE })
        assertTrue((5..9).all { speakers[it].gender == VoiceGender.MALE })

        val cast = listOf(
            BookCharacter(id = 1, bookId = "pp", canonicalKey = "elizabeth", displayName = "Elizabeth", genderHint = VoiceGender.FEMALE.name, dialogueCount = 50),
            BookCharacter(id = 2, bookId = "pp", canonicalKey = "darcy", displayName = "Mr. Darcy", genderHint = VoiceGender.MALE.name, dialogueCount = 40),
            BookCharacter(id = 3, bookId = "pp", canonicalKey = "jane", displayName = "Jane", genderHint = VoiceGender.FEMALE.name, dialogueCount = 30),
        )
        val assigned = VoiceCastAssigner.assign(
            characters = cast,
            narratorPreference = supertonic.preferenceValue(0), // Clara (F1) reserved for narrator
            customVoices = listOf(supertonic),
            systemVoices = emptyList(),
            bookLocale = Locale.US,
        )
        val eliz = speakers[requireNotNull(CustomVoices.parsePreference(assigned[0].voicePreference)).speakerId]
        val darcy = speakers[requireNotNull(CustomVoices.parsePreference(assigned[1].voicePreference)).speakerId]
        val jane = speakers[requireNotNull(CustomVoices.parsePreference(assigned[2].voicePreference)).speakerId]
        assertEquals(VoiceGender.FEMALE, eliz.gender)
        assertEquals(VoiceGender.MALE, darcy.gender)
        assertEquals(VoiceGender.FEMALE, jane.gender)
        assertNotEquals(0, eliz.speakerId)
        assertNotEquals(eliz.speakerId, jane.speakerId)
    }

    @Test
    fun recommendedVoicePacksAndSupertonicLanguageCodeAreValid() {
        val packs = CustomVoices.RECOMMENDED_VOICE_PACKS
        assertTrue(packs.size >= 3)
        assertTrue("First recommended bundle should be low-end-friendly Supertonic", packs.first().id.contains("supertonic"))
        for (pack in packs) {
            assertTrue("Expected HTTPS URL for ${pack.id}", pack.downloadUrl.startsWith("https://"))
            assertTrue("Expected .tar.bz2 archive for ${pack.id}", pack.downloadUrl.endsWith(".tar.bz2"))
        }
        assertEquals("en", CustomVoices.supertonicLanguageCode("en-US"))
        assertEquals("hi", CustomVoices.supertonicLanguageCode("hi_IN"))
        assertEquals("en", CustomVoices.supertonicLanguageCode(""))
        assertEquals("en", CustomVoices.supertonicLanguageCode(null))
    }

    @Test
    fun formatActiveVoiceLabelDescribesMultiSpeakerSingleAndSystemVoices() {
        val supertonic = CustomVoice(
            id = otherId,
            name = "Supertonic 2 Lite",
            engineType = CustomVoiceEngineType.SUPERTONIC,
            languageTag = "en-US",
            sampleRate = 44_100,
            numSpeakers = 10,
            totalBytes = 1000L,
            addedAt = 1L,
            modelFile = "duration_predictor.int8.onnx",
            vocoderFile = "vocoder.int8.onnx",
            textEncoderFile = "text_encoder.int8.onnx",
            vectorEstimatorFile = "vector_estimator.int8.onnx",
            ttsJsonFile = "tts.json",
            unicodeIndexerFile = "unicode_indexer.bin",
            voiceStyleFile = "voice.bin",
        )
        val kokoro = CustomVoice(
            id = sampleId,
            name = "Kokoro Multi-Lang",
            engineType = CustomVoiceEngineType.KOKORO,
            languageTag = "en-US",
            sampleRate = 24_000,
            numSpeakers = 54,
            totalBytes = 1000L,
            addedAt = 1L,
            modelFile = "model.int8.onnx",
            voicesFile = "voices.bin",
            tokensFile = "tokens.txt",
        )
        val singlePiper = CustomVoice(
            id = sampleId,
            name = "Piper Amy",
            engineType = CustomVoiceEngineType.VITS,
            languageTag = "en-US",
            sampleRate = 22_050,
            numSpeakers = 1,
            totalBytes = 1000L,
            addedAt = 1L,
            modelFile = "amy.onnx",
            tokensFile = "tokens.txt",
        )
        assertEquals("Clara (F1)", formatActiveVoiceLabel(supertonic, 0))
        assertEquals("Owen (M4)", formatActiveVoiceLabel(supertonic, 8))
        assertEquals("Heart", formatActiveVoiceLabel(kokoro, 3))
        assertEquals("Piper Amy", formatActiveVoiceLabel(singlePiper, 0))
        assertEquals("System voice", formatActiveVoiceLabel(null, 0, systemVoiceId = "en-us-x-sfg-local"))
        assertNull(formatActiveVoiceLabel(null, 0, systemVoiceId = null))
    }

    @Test
    fun mergeAbbreviationRangesKeepsTitledSpeakerIntactForLiveCast() {
        val text = "The girls stared at their father. Mrs. Bennet said only, “Nonsense, nonsense!”"
        val firstEnd = text.indexOf('.') // "father."
        val mrsStart = text.indexOf("Mrs.")
        val mrsEnd = text.indexOf('.', mrsStart) // "Mrs."
        val restStart = text.indexOf("Bennet")
        val rawRanges = listOf(
            0..firstEnd,
            mrsStart..mrsEnd,
            restStart..text.lastIndex,
        )
        val merged = SpeechPassage.mergeAbbreviationRanges(text, rawRanges)
        assertEquals(2, merged.size)
        assertEquals("The girls stared at their father.", text.substring(merged[0]))
        val secondSentence = text.substring(merged[1])
        assertEquals("Mrs. Bennet said only, “Nonsense, nonsense!”", secondSentence)

        val supertonic = CustomVoice(
            id = otherId,
            name = "Supertonic 2 Lite",
            engineType = CustomVoiceEngineType.SUPERTONIC,
            languageTag = "en-US",
            sampleRate = 44_100,
            numSpeakers = 10,
            totalBytes = 1000L,
            addedAt = 1L,
            modelFile = "duration_predictor.int8.onnx",
            vocoderFile = "vocoder.int8.onnx",
            textEncoderFile = "text_encoder.int8.onnx",
            vectorEstimatorFile = "vector_estimator.int8.onnx",
            ttsJsonFile = "tts.json",
            unicodeIndexerFile = "unicode_indexer.bin",
            voiceStyleFile = "voice.bin",
        )
        val mrsBennet = BookCharacter(
            id = 1, bookId = "pp", canonicalKey = "mrs. bennet", displayName = "Mrs. Bennet",
            genderHint = VoiceGender.FEMALE.name, dialogueCount = 114,
            voicePreference = supertonic.preferenceValue(2), // Maya (F3)
        )
        val routed = LiveCastRouter(listOf(mrsBennet)).route(
            href = "ch2.xhtml",
            fullText = secondSentence,
            spokenText = secondSentence,
            dropOffset = 0,
            narratorCustom = supertonic,
            narratorSpeakerId = 0,
            customVoicesById = mapOf(supertonic.id to supertonic),
            narratorSystemVoice = null,
            availableSystemVoiceIds = emptySet(),
            basePitch = 1.0,
        )
        assertEquals(2, routed.size)
        assertNull("Lead-in narration should use narrator", routed[0].speakerName)
        assertEquals("Mrs. Bennet", routed[1].speakerName)
        assertEquals(2, routed[1].customSpeakerId)
    }

    @Test
    fun defaultClaraPackAndNarratorFallbackResolutionWorkCorrectly() {
        val pack = CustomVoices.DEFAULT_CLARA_PACK
        assertEquals("supertonic-2-lite", pack.id)
        assertEquals("81 MB", pack.sizeLabel)
        assertTrue(pack.downloadUrl.startsWith("https://"))
        assertTrue(pack.downloadUrl.endsWith(".tar.bz2"))

        val claraPref = "custom:$otherId"
        val customBookPref = "custom:$sampleId:3"
        assertEquals(customBookPref, ReadAloudPrefs.resolveNarratorPreference(customBookPref, claraPref))
        assertEquals(claraPref, ReadAloudPrefs.resolveNarratorPreference(null, claraPref))
        assertEquals(claraPref, ReadAloudPrefs.resolveNarratorPreference("", claraPref))
        assertNull(ReadAloudPrefs.resolveNarratorPreference(null, null))
        assertNull(ReadAloudPrefs.resolveNarratorPreference("  ", ""))
    }

    @Test
    fun mergeAbbreviationRangesHandlesOpeningQuoteBeforeHonorific() {
        val text = "“Mr. Bennet,” said his wife, “have you heard?”"
        val mrEnd = text.indexOf('.')
        val restStart = text.indexOf("Bennet")
        val rawRanges = listOf(0..mrEnd, restStart..text.lastIndex)
        val merged = SpeechPassage.mergeAbbreviationRanges(text, rawRanges)
        assertEquals(1, merged.size)
        assertEquals(text, text.substring(merged.single()))
    }
}
