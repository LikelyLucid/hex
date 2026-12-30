package ly.anoma.hex.speech

import java.io.File
import java.io.RandomAccessFile
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TinyAsrModelsTest {
    @Test fun everyDictationLanguageMapsToItsPinnedLanguageGroup() {
        val expected = mapOf(
            DictationLanguage.English to Triple(TinyAsrModel.EnRuUk, "en", "en"),
            DictationLanguage.Spanish to Triple(TinyAsrModel.EnEsItPt, "es", "es"),
            DictationLanguage.German to Triple(TinyAsrModel.FrDe, "de", "de"),
            DictationLanguage.Norwegian to Triple(TinyAsrModel.NlSvNoDaIsAf, "no", "no"),
            DictationLanguage.French to Triple(TinyAsrModel.FrDe, "fr", "fr"),
            DictationLanguage.Italian to Triple(TinyAsrModel.EnEsItPt, "it", "it"),
            DictationLanguage.Dutch to Triple(TinyAsrModel.NlSvNoDaIsAf, "nl", "nl"),
            DictationLanguage.Portuguese to Triple(TinyAsrModel.EnEsItPt, "pt", "pt"),
            DictationLanguage.Polish to Triple(TinyAsrModel.PlCsSk, "pl", "pl"),
            DictationLanguage.Russian to Triple(TinyAsrModel.EnRuUk, "ru", "ru"),
            DictationLanguage.Hungarian to Triple(TinyAsrModel.HuFiEt, "hu", "hu"),
            DictationLanguage.Swedish to Triple(TinyAsrModel.NlSvNoDaIsAf, "sv", "sv"),
            DictationLanguage.Turkish to Triple(TinyAsrModel.TrAz, "tr", "tr"),
            DictationLanguage.Chinese to Triple(TinyAsrModel.Zh, "zh-Hans", "zh"),
            DictationLanguage.Indonesian to Triple(TinyAsrModel.IdMs, "id", "id"),
            DictationLanguage.Greek to Triple(TinyAsrModel.El, "el", "el"),
            DictationLanguage.Vietnamese to Triple(TinyAsrModel.Vi, "vi", "vi"),
        )
        assertEquals(DictationLanguage.entries.toSet(), expected.keys)
        for (language in DictationLanguage.entries) {
            val mapping = TinyAsrModels.forLanguage(language)
            val (model, modelCode, lidCode) = expected.getValue(language)
            assertEquals(language.name, model, mapping.model)
            assertEquals(language.name, modelCode, mapping.modelCode)
            assertEquals(language.name, lidCode, mapping.lidCode)
        }
        // English uses the 31.9 MiB published row (7.8 FLEURS / 13.5 Common Voice 17); Dutch and Vietnamese are present.
        assertEquals("en-ru-uk.tzf.gz", TinyAsrModels.forLanguage(DictationLanguage.English).model.file)
        assertEquals(TinyAsrModel.NlSvNoDaIsAf, TinyAsrModels.forLanguage(DictationLanguage.Dutch).model)
        assertEquals(TinyAsrModel.Vi, TinyAsrModels.forLanguage(DictationLanguage.Vietnamese).model)
    }

    @Test fun everyLanguageGroupHasALanguageAndEveryStoreIsPinned() {
        assertEquals(TinyAsrModel.entries.toSet(), DictationLanguage.entries.map { TinyAsrModels.forLanguage(it).model }.toSet())
        for (model in TinyAsrModel.entries) {
            assertTrue(TinyAsrModels.languagesOf(model).isNotEmpty())
            assertTrue(model.downloadHash.matches(Regex("[0-9a-f]{64}")))
            assertTrue(model.rawHash.matches(Regex("[0-9a-f]{64}")))
            assertTrue(model.downloadSize > 30_000_000L)
            assertTrue(model.rawSize > model.downloadSize)
        }
        // The shared support files plus one store per language group are all that TinyASR can ever download.
        assertEquals(TinyAsrModel.entries.size + 2, TinyAsrModels.allStores().size)
        assertTrue(TinyAsrModels.VAD_URL.endsWith("/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/silero_vad.onnx.gz"))
        assertTrue(TinyAsrModels.LID_URL.contains("/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/tinylid.bin.gz"))
    }

    @Test fun theModelsPageShowsModelsForPinnedLanguagesFirstThenRecentOnes() {
        // Pinned languages in pin order map to their group models, each once; the rest keep their usual order.
        val pinned = TinyAsrModels.ordered(listOf("nl", "en", "vi", "es"), emptyList())
        assertEquals(listOf(TinyAsrModel.NlSvNoDaIsAf, TinyAsrModel.EnRuUk, TinyAsrModel.Vi, TinyAsrModel.EnEsItPt), pinned.pinned)
        assertEquals(emptyList<TinyAsrModel>(), pinned.recent)
        assertEquals(TinyAsrModel.entries - pinned.pinned.toSet(), pinned.rest)
        // Pins for languages without a TinyASR model (layout-only Arabic/Korean) are ignored; recent languages show instead.
        val recent = TinyAsrModels.ordered(listOf("ar", "ko"), listOf("nl", "vi", "de", "en"))
        assertEquals(emptyList<TinyAsrModel>(), recent.pinned)
        assertEquals(listOf(TinyAsrModel.NlSvNoDaIsAf, TinyAsrModel.Vi, TinyAsrModel.FrDe), recent.recent)
        assertEquals(TinyAsrModel.entries - recent.recent.toSet(), recent.rest)
        // Multiple recent languages from one group occupy one row; at most three languages are considered.
        assertEquals(listOf(TinyAsrModel.EnEsItPt, TinyAsrModel.Vi),
            TinyAsrModels.ordered(emptyList(), listOf("es", "it", "vi", "en")).recent)
        // Nothing pinned or recent leaves the usual order.
        val plain = TinyAsrModels.ordered(emptyList(), emptyList())
        assertEquals(emptyList<TinyAsrModel>(), plain.pinned)
        assertEquals(emptyList<TinyAsrModel>(), plain.recent)
        assertEquals(TinyAsrModel.entries.toList(), plain.rest)
    }

    @Test fun anUnpackedTinyAsrFileOfTheRightSizeButWrongBytesFailsItsHashAndIsDeleted() {
        val store = TinyAsrModels.vad
        val dir = createTempDirectory().toFile()
        val file = File(dir, store.fileName)
        RandomAccessFile(file, "rw").use { it.setLength(2_204_103L) }
        assertNotNull(store.installedIn(dir))
        assertNull(store.verifiedIn(dir))
        assertFalse(file.exists())
        assertEquals(ModelStore.State.Available, store.state.value)
    }

    @Test fun aPackedDownloadChecksBothTheGzipAndRawHashBeforeInstalling() {
        // A tiny fabricated store: the final file's name carries the raw hash, and the installed file is checked
        // against it, so a truncated or altered raw file is refused.
        val store = ModelStore.packed("test-packed", 2, "00".repeat(32), 4, "11".repeat(32),
            "https://raw.githubusercontent.com/example/test.gz", "bin")
        val dir = createTempDirectory().toFile()
        val file = File(dir, store.fileName)
        RandomAccessFile(file, "rw").use { it.setLength(4) }
        assertNotNull(store.installedIn(dir))
        assertNull(store.verifiedIn(dir))
        assertFalse(file.exists())
    }

    @Test fun vietnameseIsADictationLanguageWithoutALayout() {
        assertEquals(DictationLanguage.Vietnamese, DictationLanguage.matching("vi"))
        assertEquals("Tiếng Việt", DictationLanguage.Vietnamese.label)
        assertNull(DictationLanguage.Vietnamese.layout)
        assertNull(typingLayout(null, DictationLanguage.Vietnamese))
        assertEquals("Tiếng Việt", swipeUnreadableIn(null, DictationLanguage.Vietnamese))
        assertEquals(DictationLanguage.Vietnamese, DictationLanguage.automatic(null, listOf("vi", "en")))
        val phone = phoneLanguage(null, null, listOf(java.util.Locale.Builder().setLanguage("vi").build(), java.util.Locale.US))
        assertEquals(DictationLanguage.Vietnamese, phone.spoken)
        assertNull(phone.unsupported)
        assertEquals(listOf(DictationLanguage.English), phone.others)
    }
}

class TinyAsrRoutingTest {
    private fun options(spoken: DictationLanguage = DictationLanguage.English, model: SpeechModelChoice = SpeechModelChoice.TinyAsr,
                        translate: Boolean = false, fastEnglish: Boolean = false,
                        candidates: List<DictationLanguage> = emptyList()) =
        SpeechOptions(Style.Polished, spoken, clean = false, translate = translate, fastEnglish = fastEnglish,
            candidates = candidates, speechModel = model)

    private class Models(val tiny: TinyResult, val standard: String? = "standard text") {
        val tinyGot = mutableListOf<Pair<ShortArray, Int>>()
        val standardGot = mutableListOf<Pair<ShortArray, Int>>()
        fun run(engine: Engine, pcm: ShortArray, abandoned: Boolean = false) =
            transcribe(engine, pcm, pcm.size, { abandoned },
                { _, _ -> EnglishResult.Failed }, { audio, n -> standardGot += audio to n; standard },
                { audio, n -> tinyGot += audio to n; tiny })
    }

    @Test fun tinyAsrIsSelectedForEveryLanguageAndOverridesFasterEnglish() {
        for (language in DictationLanguage.entries) {
            assertEquals(language.name, Engine.TinyAsr, engineFor(options(spoken = language)))
        }
        assertEquals(Engine.TinyAsr, engineFor(options(fastEnglish = true)))
        assertEquals(Engine.TinyAsr, engineFor(options(spoken = DictationLanguage.Norwegian)))
        assertEquals(Engine.TinyAsr, engineFor(options(candidates = listOf(DictationLanguage.English, DictationLanguage.Dutch))))
        // Translation is Whisper's task: TinyASR cannot translate Spanish to English, so that stays with today's model.
        assertEquals(Engine.Standard, engineFor(options(translate = true)))
        // Whisper is still selectable, including faster English when explicitly chosen.
        assertEquals(Engine.Standard, engineFor(options(model = SpeechModelChoice.Current)))
        assertEquals(Engine.English, engineFor(options(model = SpeechModelChoice.Current, fastEnglish = true)))
    }

    @Test fun tinyAsrTextIsUsedAndItsFallbacksGoToTodaysModel() {
        val pcm = ShortArray(16_000)
        val text = Models(TinyResult.Text("Hello from TinyASR."))
        assertEquals(Decoded("Hello from TinyASR.", RanOn.TinyAsr), text.run(Engine.TinyAsr, pcm))
        assertTrue(text.standardGot.isEmpty())
        assertEquals(16_000, text.tinyGot.single().second)

        assertEquals(Decoded("standard text", RanOn.TinyNoFile), Models(TinyResult.Unavailable(Unready.NoFile)).run(Engine.TinyAsr, pcm))
        val lowMemory = Models(TinyResult.Unavailable(Unready.LowMemory)).run(Engine.TinyAsr, pcm)
        assertEquals(Decoded("standard text", RanOn.TinyLowMemory), lowMemory)
        assertTrue(lowMemory.lowMemory)
        assertEquals(Decoded("standard text", RanOn.TinyLoadFailed), Models(TinyResult.Unavailable(Unready.LoadFailed)).run(Engine.TinyAsr, pcm))
        assertEquals(Decoded("standard text", RanOn.TinyFailed), Models(TinyResult.Failed).run(Engine.TinyAsr, pcm))
    }

    @Test fun aDiscardedTinyAsrDictationIsNotTriedAgain() {
        val models = Models(TinyResult.Failed)
        assertEquals(Decoded(null, RanOn.TinyAsr), models.run(Engine.TinyAsr, ShortArray(16_000), abandoned = true))
        assertTrue(models.standardGot.isEmpty())
    }

    @Test fun tinyasrOnlyCountsAsItsOwnModelForTheLastDictationLine() {
        assertEquals(DictationModel.TinyAsr, dictationModel(RanOn.TinyAsr))
        assertEquals(DictationModel.Faster, dictationModel(RanOn.Faster))
        for (ran in listOf(RanOn.Standard, RanOn.TinyNoFile, RanOn.TinyLowMemory, RanOn.TinyLoadFailed, RanOn.TinyFailed,
            RanOn.NoFile, RanOn.LowMemory, RanOn.LoadFailed, RanOn.FasterFailed))
            assertEquals(ran.name, DictationModel.Current, dictationModel(ran))
    }

    @Test fun tinylidDetectResultIsParsedAgainstTheCandidates() {
        val candidates = listOf(DictationLanguage.English, DictationLanguage.Dutch)
        val parsed = parsedTinyChoice(candidates, "nl\t0.93\t2500\t0.07,0.93")!!
        assertEquals(DictationLanguage.Dutch, parsed.first)
        assertEquals(1, parsed.second.chosen)
        assertEquals(listOf(0.07, 0.93), parsed.second.probabilities)
        assertEquals(2_500L, parsed.second.micros)
        // A code outside the candidates, or missing probabilities, still chooses safely/with no fake distribution.
        assertNull(parsedTinyChoice(candidates, "fr\t0.9\t2500\t0.1,0.9"))
        val withoutProbs = parsedTinyChoice(candidates, "en\t0.9\t100\tbad")!!
        assertEquals(DictationLanguage.English, withoutProbs.first)
        assertNull(withoutProbs.second.probabilities)
        // Chinese model code is zh-Hans, tinylid's base code zh.
        val zh = parsedTinyChoice(listOf(DictationLanguage.Chinese, DictationLanguage.English), "zh\t0.8\t10\t0.8,0.2")!!
        assertEquals(DictationLanguage.Chinese, zh.first)
    }
}
