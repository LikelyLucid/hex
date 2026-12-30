package ly.anoma.hex.speech

import android.content.Context
import ly.anoma.hex.R
import ly.anoma.hex.TinyRowState
import ly.anoma.hex.tinyAsrActionRes
import ly.anoma.hex.tinyRowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TinyAsrSettingsTest {
    private lateinit var app: Context
    private lateinit var speech: SpeechPreferences
    private val prefs get() = app.getSharedPreferences("speech", Context.MODE_PRIVATE)

    @Before fun clean() {
        app = RuntimeEnvironment.getApplication()
        prefs.edit().clear().commit()
        speech = SpeechPreferences(app)
    }

    @Test fun tinyAsrIsStandardForANewInstallOrAnyoneWhoNeverChose() {
        assertNull(prefs.getString("speechModel", null))
        assertEquals(SpeechModelChoice.TinyAsr, speech.speechModel)
        assertNull(speech.lastDictation)
        val options = speech.options(null)
        assertEquals(SpeechModelChoice.TinyAsr, options.speechModel)
        assertEquals(Engine.TinyAsr, engineFor(options))
    }

    @Test fun anExplicitEarlierChoiceStaysAndSwitchingBothWaysWorks() {
        // 0.2.6 users who explicitly picked Whisper keep using it after the update.
        prefs.edit().putString("speechModel", SpeechModelChoice.Current.name).commit()
        assertEquals(SpeechModelChoice.Current, SpeechPreferences(app).speechModel)
        assertEquals(Engine.Standard, engineFor(SpeechPreferences(app).options(null)))
        speech.fastEnglish = true
        assertEquals(Engine.English, engineFor(SpeechPreferences(app).options(null)))
        // An explicit TinyASR choice also stays; switching back to Whisper is saved to the next dictation.
        speech.speechModel = SpeechModelChoice.TinyAsr
        assertEquals(SpeechModelChoice.TinyAsr, SpeechPreferences(app).speechModel)
        assertEquals(Engine.TinyAsr, engineFor(SpeechPreferences(app).options(null)))
        speech.speechModel = SpeechModelChoice.Current
        val back = SpeechPreferences(app).options(null)
        assertEquals(SpeechModelChoice.Current, back.speechModel)
        assertEquals(Engine.English, engineFor(back))
        // An earlier captured dictation keeps its model.
        val before = speech.options(null)
        speech.speechModel = SpeechModelChoice.TinyAsr
        assertEquals(SpeechModelChoice.Current, before.speechModel)
        assertEquals(Engine.TinyAsr, engineFor(speech.options(null)))
    }

    @Test fun everyLanguageUsesTinyAsrWhenChosenAndFallsBackForTranslation() {
        speech.speechModel = SpeechModelChoice.TinyAsr
        speech.language = DictationLanguage.Vietnamese
        assertEquals(Engine.TinyAsr, engineFor(speech.options(null)))
        speech.language = DictationLanguage.Dutch
        assertEquals(Engine.TinyAsr, engineFor(speech.options(null)))
        speech.language = DictationLanguage.English
        assertEquals(Engine.TinyAsr, engineFor(speech.options(null)))
        // Translation remains Whisper's task even with TinyASR chosen.
        val translated = speech.options(null).copy(translate = true)
        assertEquals(Engine.Standard, engineFor(translated))
        // An explicit Whisper choice stays for every language.
        speech.speechModel = SpeechModelChoice.Current
        speech.language = DictationLanguage.Dutch
        assertEquals(Engine.Standard, engineFor(speech.options(null)))
    }

    @Test fun theLastDictationLineKeepsOnlyTheModelAndTime() {
        speech.recordLastDictation(DictationModel.TinyAsr, 412)
        val saved = SpeechPreferences(app).lastDictation!!
        assertEquals(DictationModel.TinyAsr, saved.model)
        assertEquals(412L, saved.decodeMs)
        // A later dictation replaces it (last dictation only), and negative time is clamped.
        speech.recordLastDictation(DictationModel.Current, -5)
        assertEquals(LastDictation(DictationModel.Current, 0), SpeechPreferences(app).lastDictation)
        assertTrue(prefs.contains("lastDictationModel"))
        assertTrue(prefs.contains("lastDictationMs"))
    }

    @Test fun aFallbackToWhisperIsNamedWhisperInTheLastDictationLine() {
        // A TinyASR fallback that ran Whisper records the model that really ran.
        for (ran in listOf(RanOn.Standard, RanOn.TinyNoFile, RanOn.TinyLowMemory, RanOn.TinyLoadFailed, RanOn.TinyFailed,
            RanOn.NoFile, RanOn.LowMemory, RanOn.LoadFailed, RanOn.FasterFailed))
            assertEquals(ran.name, DictationModel.Current, dictationModel(ran))
        assertEquals(DictationModel.TinyAsr, dictationModel(RanOn.TinyAsr))
        assertEquals("Whisper", app.getString(R.string.dictation_model_current))
        assertEquals("Whisper", app.getString(R.string.speech_model_current))
        assertEquals("TinyASR", app.getString(R.string.speech_model_tiny_asr))
        val missing = app.getString(R.string.tiny_asr_missing_notice, "English")
        assertTrue(missing.contains("English") && missing.contains("Whisper"))
    }

    @Test fun aMissingTinyAsrModelOffersOneTapDownloadAndShowsProgressOrErrors() {
        val stores = TinyAsrModels.storesFor(TinyAsrModels.forLanguage(DictationLanguage.English).model)
        val ready = List(stores.size) { ModelStore.State.Ready }
        val missing = List(stores.size) { ModelStore.State.Available }
        assertEquals(TinyRowState.Ready, tinyRowState(stores, ready))
        val offered = tinyRowState(stores, missing)
        assertEquals(TinyRowState.Available, offered)
        assertEquals(R.string.model_download, tinyAsrActionRes(offered))
        // A partially installed language (support ready, model missing) still offers the download.
        val partial = listOf(ModelStore.State.Ready, ModelStore.State.Ready, ModelStore.State.Available)
        assertEquals(TinyRowState.Available, tinyRowState(stores, partial))
        assertEquals(R.string.model_download, tinyAsrActionRes(TinyRowState.Available))
        assertEquals(R.string.model_try_again, tinyAsrActionRes(TinyRowState.Retry(ModelStore.Problem.Connection)))
        assertEquals(R.string.model_try_again, tinyAsrActionRes(TinyRowState.Retry(ModelStore.Problem.Space)))
        assertEquals(R.string.model_try_again, tinyAsrActionRes(TinyRowState.Retry(ModelStore.Problem.Server)))
        assertEquals(R.string.model_use_mobile_data, tinyAsrActionRes(TinyRowState.WaitingForWifi))
        assertNull(tinyAsrActionRes(TinyRowState.Loading(40)))
        assertNull(tinyAsrActionRes(TinyRowState.Ready))
        val loading = tinyRowState(stores, listOf(ModelStore.State.Loading(40), ModelStore.State.Ready, ModelStore.State.Ready))
        assertTrue(loading is TinyRowState.Loading)
        assertEquals(TinyRowState.WaitingForWifi,
            tinyRowState(stores, listOf(ModelStore.State.WaitingForWifi, ModelStore.State.Ready, ModelStore.State.Ready)))
        assertEquals(TinyRowState.Retry(ModelStore.Problem.Server),
            tinyRowState(stores, listOf(ModelStore.State.Ready, ModelStore.State.Retry(ModelStore.Problem.Server), ModelStore.State.Ready)))
    }

    @Test fun theSpeechModelChoicesAreNamedTinyAsrAndWhisperInAllFiveLanguagesWithoutTestWording() {
        val dirs = listOf("values", "values-de", "values-ru", "values-tr", "values-zh-rCN")
        fun string(dir: String, name: String): String {
            val file = java.io.File("src/main/res/$dir/strings.xml")
            val xml = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = xml.getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as org.w3c.dom.Element
                if (e.getAttribute("name") == name) return e.textContent.trim()
            }
            error("$dir missing $name")
        }
        for (dir in dirs) {
            assertEquals(dir, "TinyASR", string(dir, "speech_model_tiny_asr"))
            assertEquals(dir, "Whisper", string(dir, "speech_model_current"))
            assertEquals(dir, "Whisper", string(dir, "dictation_model_current"))
            for (name in listOf("speech_model_tiny_asr", "speech_model_tiny_asr_detail", "tiny_asr_missing_notice")) {
                val text = string(dir, name).lowercase()
                assertFalse("$dir $name: $text", "test" in text || "тест" in text || "测试" in text)
            }
        }
    }
}
