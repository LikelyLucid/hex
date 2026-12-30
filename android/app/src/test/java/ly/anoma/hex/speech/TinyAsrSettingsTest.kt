package ly.anoma.hex.speech

import android.content.Context
import org.junit.Assert.assertEquals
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

    @Before fun clean() {
        app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("speech", Context.MODE_PRIVATE).edit().clear().commit()
        speech = SpeechPreferences(app)
    }

    @Test fun currentModelIsTheDefaultAndUnchanged() {
        assertEquals(SpeechModelChoice.Current, speech.speechModel)
        assertNull(speech.lastDictation)
        val options = speech.options(null)
        assertEquals(SpeechModelChoice.Current, options.speechModel)
        assertEquals(Engine.Standard, engineFor(options))
    }

    @Test fun switchingModelsIsSavedAndAppliesToTheNextDictationWithoutChangingACapturedOne() {
        val before = speech.options(null)
        speech.speechModel = SpeechModelChoice.TinyAsr
        // A fresh preferences object reads the choice: no restart or cached model needed.
        val after = SpeechPreferences(app).options(null)
        assertEquals(SpeechModelChoice.TinyAsr, after.speechModel)
        assertEquals(Engine.TinyAsr, engineFor(after))
        assertEquals(SpeechModelChoice.Current, before.speechModel)
        assertEquals(Engine.Standard, engineFor(before))
        // Going back always works, and faster English keeps its old route again.
        speech.fastEnglish = true
        speech.speechModel = SpeechModelChoice.Current
        val back = SpeechPreferences(app).options(null)
        assertEquals(SpeechModelChoice.Current, back.speechModel)
        assertEquals(Engine.English, engineFor(back))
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
    }

    @Test fun theLastDictationLineKeepsOnlyTheModelAndTime() {
        speech.recordLastDictation(DictationModel.TinyAsr, 412)
        val saved = SpeechPreferences(app).lastDictation!!
        assertEquals(DictationModel.TinyAsr, saved.model)
        assertEquals(412L, saved.decodeMs)
        // A later dictation replaces it (last dictation only), and negative time is clamped.
        speech.recordLastDictation(DictationModel.Current, -5)
        assertEquals(LastDictation(DictationModel.Current, 0), SpeechPreferences(app).lastDictation)
        val prefs = app.getSharedPreferences("speech", Context.MODE_PRIVATE)
        assertTrue(prefs.contains("lastDictationModel"))
        assertTrue(prefs.contains("lastDictationMs"))
    }
}
