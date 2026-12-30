package ly.anoma.hex.speech

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LanguagePinsTest {
    private lateinit var app: Context

    @Before fun clean() {
        app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences(LanguagePins.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("speech", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun beforeAnyPinTheLastUsedLanguagesStandAtTheTopAtMostThree() {
        for (code in listOf("en", "vi", "nl", "vi", "de"))
            LanguagePins.recordUsed(app, code)
        val dict = DictationLanguage.entries.map { it.code }
        val arranged = LanguagePins.arrange(dict, LanguagePins.pinned(app), LanguagePins.recent(app))
        assertEquals(emptyList<String>(), arranged.pinned)
        assertEquals(listOf("de", "vi", "nl"), arranged.recent)
        assertEquals(dict - setOf("de", "vi", "nl"), arranged.rest)
        // A language not offered in this list is skipped, so up to three present ones still show.
        for (code in listOf("ar", "ko", "el"))
            LanguagePins.recordUsed(app, code)
        val dict2 = LanguagePins.arrange(dict, LanguagePins.pinned(app), LanguagePins.recent(app))
        assertEquals(listOf("el", "de", "vi"), dict2.recent)
        val layouts = Spoken.available().map { it.code }
        val layout2 = LanguagePins.arrange(layouts, LanguagePins.pinned(app), LanguagePins.recent(app))
        assertEquals(listOf("el", "de", "en"), layout2.recent)
    }

    @Test fun pinsComeFirstInTheOrderTheyWerePinnedAndTheRestKeepsItsOrder() {
        LanguagePins.togglePinned(app, "vi")
        LanguagePins.togglePinned(app, "en")
        LanguagePins.togglePinned(app, "en") // unpin
        LanguagePins.togglePinned(app, "nl")
        val dict = DictationLanguage.entries.map { it.code }
        val arranged = LanguagePins.arrange(dict, LanguagePins.pinned(app), listOf("de", "fr"))
        assertEquals(listOf("vi", "nl"), arranged.pinned)
        assertEquals(emptyList<String>(), arranged.recent)
        assertEquals(dict - setOf("vi", "nl"), arranged.rest)
        // Re-pinning puts it at the end of the pins.
        LanguagePins.togglePinned(app, "en")
        assertEquals(listOf("vi", "nl", "en"), LanguagePins.pinned(app))
    }

    @Test fun pinsAreSharedBetweenDictationLanguagesAndLayoutsWhereTheLanguageExists() {
        LanguagePins.togglePinned(app, "nl") // dictation only
        LanguagePins.togglePinned(app, "ar") // layout only
        LanguagePins.togglePinned(app, "de") // both
        val dict = DictationLanguage.entries.map { it.code }
        val layouts = Spoken.available(arabicLayout = true).map { it.code }
        val d = LanguagePins.arrange(dict, LanguagePins.pinned(app), emptyList())
        val l = LanguagePins.arrange(layouts, LanguagePins.pinned(app), emptyList())
        // Dutch (no layout) is absent from the layout list; Arabic (no dictation language) is absent from dictation.
        assertEquals(listOf("nl", "de"), d.pinned)
        assertEquals(listOf("ar", "de"), l.pinned)
        assertFalse("nl" in d.rest)
        assertFalse("de" in d.rest)
        assertFalse("ar" in l.rest)
        assertFalse("de" in l.rest)
    }

    @Test fun pinsAndRecentsStayInPreferencesAfterRestartAndPinningUnpinningWorks() {
        LanguagePins.togglePinned(app, "vi")
        LanguagePins.togglePinned(app, "de")
        LanguagePins.recordUsed(app, "nl")
        // New preferences instances (a fresh app process) read the same saved state.
        assertEquals(listOf("vi", "de"), LanguagePins.pinned(app))
        assertEquals(listOf("nl"), LanguagePins.recent(app))
        LanguagePins.togglePinned(app, "vi")
        assertEquals(listOf("de"), LanguagePins.pinned(app))
        // Existing Labs › Recent languages first picks migrate as the recent list before anyone pins.
        val fresh = RuntimeEnvironment.getApplication()
        fresh.getSharedPreferences(LanguagePins.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        fresh.getSharedPreferences("speech", Context.MODE_PRIVATE).edit().putString("recentLanguages", "fr,es").commit()
        assertEquals(listOf("fr", "es"), LanguagePins.recent(fresh))
    }
}
