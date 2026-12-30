package ly.anoma.hex.keyboard

import android.content.Context
import android.content.res.ColorStateList
import android.media.AudioManager
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ly.anoma.hex.R
import ly.anoma.hex.label
import ly.anoma.hex.speech.DictationLanguage
import ly.anoma.hex.speech.LanguagePins
import ly.anoma.hex.speech.SpokenCleanup
import ly.anoma.hex.speech.Style
import ly.anoma.hex.useInter
import kotlin.math.roundToInt

/** Stays inside the IME window; opening a choice never changes the active editor. */
internal class SpeechMenu(context: Context, private val ime: HexKeyboard,
                          private val title: (String) -> Unit, private val close: () -> Unit) : ScrollView(context) {
    private enum class Page(val title: Int) {
        Home(R.string.keyboard_menu), Style(R.string.keyboard_menu_style), Language(R.string.keyboard_menu_language),
        NextDictation(R.string.keyboard_menu_next_dictation), Feedback(R.string.keyboard_menu_feedback),
        Accents(R.string.keyboard_menu_accents), Clipboard(R.string.keyboard_menu_clipboard),
    }
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var page = Page.Home
    /** Labs › Keyboard › Clipboard history's page; [direct]: opened from the strip's tool, so going back leaves the menu. */
    private val clipboard = ClipboardPage(context, body, paste = { close(); ime.pasteCopied(it) }, redraw = { show(Page.Clipboard) },
        deleteAll = { ime.feedback.clipboardDeleteAll })
    private var direct = false
    private val prefs get() = ime.preferences
    init { addView(body); isFillViewport = true }
    private fun dp(n: Int) = (resources.displayMetrics.density * n).roundToInt()
    private fun s(id: Int) = context.getString(id)
    private fun more(value: String) = context.getString(R.string.keyboard_menu_more_value, value)
    private fun onOff(on: Boolean) = s(if (on) R.string.keyboard_on else R.string.keyboard_off)
    private val chosen get() = s(R.string.keyboard_menu_chosen)
    fun home() = show(Page.Home)
    fun language() = show(Page.Language)
    fun accents(values: List<String>, pick: (String) -> Unit) {
        page = Page.Accents; title(s(page.title)); body.removeAllViews(); scrollTo(0, 0)
        values.forEach { v -> row(v, "") { pick(v) } }
    }
    /** Automatic with the language it dictates in now, in that language's own name ("Automatic · English"): it
     * follows the keyboard layout or the phone, never the speech, so the menu says which one it is. With Labs › Automatic
     * listens for the language choosing among several, it names none ("Automatic"), and its entry in the list names
     * them all ([choices]: "Automatic · English, Español"). */
    private fun automatic(choices: Boolean = false): String {
        val among = prefs.automaticCandidates
        if (among.size <= 1) return s(R.string.keyboard_menu_automatic) + " · " + among.first().label
        return s(R.string.keyboard_menu_automatic) + if (choices) " · " + among.joinToString(s(R.string.language_list_separator)) { it.label } else ""
    }
    /** More characters came from a key, so going back leaves the menu. */
    fun back() { if (page == Page.Home || page == Page.Accents || page == Page.Clipboard && direct) close() else home() }
    fun clipboardPage(direct: Boolean) {
        this.direct = direct; clipboard.holding = null; clipboard.clearing = false; clipboard.deletingAll = false; show(Page.Clipboard)
    }

    private fun show(next: Page) {
        // The Clipboard page redraws in place after a hold, Pin or Clear: it keeps its scroll.
        val again = next == Page.Clipboard && page == Page.Clipboard
        page = next; title(s(next.title)); body.removeAllViews(); if (!again) scrollTo(0, 0)
        when (next) {
            Page.Home -> {
                // Labs › Keyboard › Clipboard history; never in a password field.
                if (ime.feedback.clipboardHistory && !ime.engine.secure)
                    row(s(R.string.keyboard_menu_clipboard), s(R.string.keyboard_menu_arrow)) { clipboardPage(direct = false) }
                row(s(R.string.keyboard_menu_style), more(s(prefs.style.label))) { show(Page.Style) }
                row(s(R.string.keyboard_menu_language), more(prefs.language?.label ?: automatic())) { show(Page.Language) }
                if (prefs.translation && prefs.translatable)
                    row(s(R.string.keyboard_menu_next_dictation),
                        more(s(if (ime.nextEnglish != false) R.string.keyboard_paste_english else R.string.keyboard_paste_spoken))) {
                        show(Page.NextDictation)
                    }
                row(s(R.string.keyboard_menu_feedback), s(R.string.keyboard_menu_arrow)) { show(Page.Feedback) }
                // Cleanup repairs English, Spanish, German, Norwegian and Indonesian: another language says so rather
                // than an On that would never run (SpokenCleanup.supports).
                if ((prefs.language?.let { listOf(it) } ?: prefs.automaticCandidates).all { SpokenCleanup.supports(it.code) })
                    row(s(R.string.keyboard_menu_clean), onOff(prefs.clean)) { prefs.clean = !prefs.clean; home() }
                else row(s(R.string.keyboard_menu_clean), s(R.string.keyboard_menu_clean_unavailable)) {}
                row(s(R.string.keyboard_menu_translate), onOff(prefs.translation)) {
                    prefs.translation = !prefs.translation; ime.nextEnglish = null; home()
                }
                // Labs › Keyboard › Volume in the Hex menu: Android's own volume panel, as a volume key shows it. The
                // volume stays as it is until the person moves a slider; the keyboard and its field stay open.
                if (ime.feedback.volumeInMenu) row(s(R.string.keyboard_menu_volume), "") { close(); showVolumePanel() }
                // Labs › Keyboard › Voice bar from the Hex menu: the keys collapse into a dictation bar in this field.
                if (ime.feedback.voiceBarFromMenu && !ime.engine.secure)
                    row(s(R.string.voice_only), "") { close(); ime.collapseKeys() }
                // The system's own switcher sits in the navigation bar; this reaches the next keyboard without it.
                row(s(R.string.keyboard_next), "") { close(); ime.nextIme() }
            }
            Page.Feedback -> {
                val f = ime.feedback
                row(s(R.string.keyboard_menu_popups), onOff(f.popups)) { f.popups = !f.popups; show(next) }
                row(s(R.string.keyboard_menu_haptics), onOff(f.haptics)) { f.haptics = !f.haptics; show(next) }
            }
            Page.Style -> Style.entries.forEach { value -> row(s(value.label), if (prefs.style == value) chosen else "") {
                prefs.style = value; home()
            } }
            // Pinned languages lead under their heading, then (until anything is pinned) recently used ones (at most
            // three) under theirs; Automatic stays at the very top. Labs › Keyboard › Recent languages first keeps
            // ordering the rest after these, and records its own picks too.
            Page.Language -> {
                val recentLab = ime.feedback.recentLanguagesFirst
                val ordered = if (recentLab) DictationLanguage.recentFirst(prefs.recentLanguages) else DictationLanguage.entries
                val pinned = LanguagePins.pinned(context)
                val recent = LanguagePins.recent(context)
                val arrangement = LanguagePins.arrange(ordered.map { it.code }, pinned, recent)
                val byCode = ordered.associateBy { it.code }
                fun pick(value: DictationLanguage?) {
                    prefs.language = value; ime.nextEnglish = null
                    if (value != null) {
                        LanguagePins.recordUsed(context, value.code)
                        if (recentLab) prefs.recentLanguages = DictationLanguage.recorded(prefs.recentLanguages, value)
                    }
                    close()
                }
                fun languageRow(value: DictationLanguage, isPinned: Boolean) = pinRow(value.label,
                    if (prefs.language == value) chosen else "", isPinned,
                    onPin = { LanguagePins.togglePinned(context, value.code); show(Page.Language) },
                    click = { pick(value) })
                row(automatic(choices = true), if (prefs.language == null) chosen else "") { pick(null) }
                if (arrangement.pinned.isNotEmpty()) {
                    heading(s(R.string.languages_pinned))
                    arrangement.pinned.forEach { code -> byCode[code]?.let { languageRow(it, true) } }
                } else if (arrangement.recent.isNotEmpty()) {
                    heading(s(R.string.languages_recent))
                    arrangement.recent.forEach { code -> byCode[code]?.let { languageRow(it, false) } }
                }
                arrangement.rest.forEach { code -> byCode[code]?.let { languageRow(it, false) } }
            }
            Page.NextDictation -> listOf(true, false).forEach { english ->
                row(s(if (english) R.string.keyboard_paste_english else R.string.keyboard_paste_spoken),
                    if ((ime.nextEnglish ?: true) == english) chosen else "") {
                    ime.nextEnglish = english; close()
                }
            }
            Page.Accents -> Unit
            Page.Clipboard -> clipboard.fill()
        }
    }

    private fun heading(text: String) {
        body.addView(TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            useInter(500)
            setTextColor(context.getColor(R.color.quiet))
            setPadding(dp(16), dp(10), dp(16), dp(2))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    /** A language row with its visible pin button; the title chooses the language, the pin pins or unpins it. */
    private fun pinRow(label: String, value: String, pinned: Boolean, onPin: () -> Unit, click: () -> Unit) {
        val line = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44); setPadding(dp(4), 0, dp(4), 0)
        }
        val pick = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44); isFocusable = true
            setPadding(dp(12), dp(4), dp(4), dp(4))
            contentDescription = if (value.isEmpty()) label else label + ", " + value.trimEnd(' ', '›')
            setOnClickListener { click() }
        }
        fun text(s: String, weight: Int, color: Int) = TextView(context).apply {
            text = s; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f); useInter(weight); includeFontPadding = false
            setTextColor(context.getColor(color)); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        pick.addView(text(label, 500, R.color.ink), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pick.addView(text(value, 450, R.color.quiet))
        line.addView(pick, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val pin = ImageView(context).apply {
            setImageResource(R.drawable.ic_pin)
            imageTintList = ColorStateList.valueOf(context.getColor(if (pinned) R.color.ink else R.color.quiet))
            alpha = if (pinned) 1f else 0.55f
            contentDescription = context.getString(
                if (pinned) R.string.language_unpin_description else R.string.language_pin_description, label)
            isFocusable = true; isClickable = true
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { onPin() }
        }
        line.addView(pin, LinearLayout.LayoutParams(dp(44), dp(44)))
        body.addView(line)
    }

    /** Android chooses the stream (media while something plays, else its default), as a volume key would; ADJUST_SAME
     * changes nothing, so it needs no permission or Do Not Disturb access. */
    private fun showVolumePanel() {
        context.getSystemService(AudioManager::class.java)?.adjustSuggestedStreamVolume(
            AudioManager.ADJUST_SAME, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
    }

    private fun row(label: String, value: String, click: () -> Unit) {
        val line = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(4))
            minimumHeight = dp(44); isFocusable = true
            contentDescription = if (value.isEmpty()) label else label + ", " + value.trimEnd(' ', '›')
            setOnClickListener { click() }
        }
        fun text(s: String, weight: Int, color: Int) = TextView(context).apply {
            text = s; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f); useInter(weight); includeFontPadding = false
            setTextColor(context.getColor(color)); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        line.addView(text(label, 500, R.color.ink), LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(text(value, 450, R.color.quiet))
        body.addView(line)
    }
}
