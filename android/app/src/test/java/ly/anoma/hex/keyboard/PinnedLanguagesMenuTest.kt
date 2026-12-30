package ly.anoma.hex.keyboard

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import ly.anoma.hex.speech.LanguagePins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PinnedLanguagesMenuTest {
    private lateinit var app: Context
    private lateinit var menu: SpeechMenu

    @Before fun start() {
        app = RuntimeEnvironment.getApplication()
        for (file in listOf("speech", "typing", LanguagePins.FILE)) app.getSharedPreferences(file, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun open() {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        menu = SpeechMenu(ime, ime, {}, {})
        menu.language()
    }

    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun labels(): List<String> {
        menu.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.AT_MOST))
        menu.layout(0, 0, 800, menu.measuredHeight)
        return views(menu).filterIsInstance<TextView>().map { it.text.toString() }.filter { it.isNotEmpty() && it != "✓" }
    }
    private fun pinButton(description: String): ImageView? = views(menu).filterIsInstance<ImageView>().firstOrNull { it.contentDescription?.toString() == description }

    @Test fun beforeAnyPinTheMenuShowsRecentLanguagesAtTheTopAndAPinButtonOnEveryRow() {
        LanguagePins.recordUsed(app, "vi")
        LanguagePins.recordUsed(app, "de")
        LanguagePins.recordUsed(app, "fr")
        open()
        val text = labels()
        assertEquals("Automatic · English", text.first())
        assertEquals("Recent", text[1])
        // Each row's first TextView is its language name; recent rows come before the rest.
        assertEquals(listOf("Français", "Deutsch", "Tiếng Việt"), text.drop(2).take(3))
        assertNotNull(pinButton("Pin Français"))
        // 18 languages (including Automatic's third line? Automatic row has one text; each language row has name + tick? no tick only selected)
        assertEquals(17, views(menu).filterIsInstance<ImageView>().count { it.contentDescription?.toString()?.startsWith("Pin ") == true })
    }

    @Test fun tappingTheVisiblePinButtonPinsUnpinsAndPersists() {
        LanguagePins.recordUsed(app, "fr")
        open()
        val pin = pinButton("Pin Français")!!
        pin.performClick()
        assertEquals(listOf("fr"), LanguagePins.pinned(app))
        val text = labels()
        assertTrue(text.contains("Pinned"))
        assertEquals("Français", text[text.indexOf("Pinned") + 1])
        val unpin = pinButton("Unpin Français")!!
        unpin.performClick()
        assertEquals(emptyList<String>(), LanguagePins.pinned(app))
        // With no pins, recent is back at the top and the button pins again.
        assertEquals("Recent", labels()[1])
        assertNotNull(pinButton("Pin Français"))
    }
}
