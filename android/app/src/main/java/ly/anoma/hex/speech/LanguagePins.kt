package ly.anoma.hex.speech

import android.content.Context

/** Settings › Dictation language, Keyboard layout and the Hex menu's language list share one pin list and one
 * recently-used list, in their own private preferences file. Codes are [DictationLanguage.code] / [Spoken.code] so a
 * language present in both lists has one pin; a pin for a language the other list doesn't have is simply not shown
 * there. Nothing but language codes is kept. */
internal object LanguagePins {
    const val FILE = "languages"
    const val RECENT_SHOWN = 3
    private const val RECENT_STORED = 12
    private const val PINNED = "pinned"
    private const val RECENT = "recent"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun codes(text: String?) = text.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun pinned(context: Context): List<String> = codes(prefs(context).getString(PINNED, null))

    /** The stored recent list, migrating the existing dictation-menu recents once before anyone pins. */
    fun recent(context: Context): List<String> {
        val own = prefs(context)
        if (own.contains(RECENT)) return codes(own.getString(RECENT, null))
        val legacy = context.applicationContext.getSharedPreferences("speech", Context.MODE_PRIVATE)
            .getString("recentLanguages", null)
        return codes(legacy)
    }

    /** Puts [code] at the end of the pins, or removes it if it was pinned. Pins keep the order they were pinned. */
    fun togglePinned(context: Context, code: String): List<String> {
        if (code.isEmpty()) return pinned(context)
        val old = pinned(context)
        val next = if (code in old) old - code else old + code
        prefs(context).edit().putString(PINNED, next.joinToString(",")).apply()
        return next
    }

    /** Marks [code] as just used; it moves to the front of the recent list, kept distinct and bounded. */
    fun recordUsed(context: Context, code: String): List<String> {
        if (code.isEmpty()) return recent(context)
        val old = recent(context)
        val next = (listOf(code) + old.filter { it != code }).take(RECENT_STORED)
        prefs(context).edit().putString(RECENT, next.joinToString(",")).apply()
        return next
    }

    /** The order a language list is drawn in: pinned languages (in their pin order), else recently used languages
     * (at most [RECENT_SHOWN]) at the top, then the remaining languages in the list's own order. Codes absent from
     * [items] are ignored in this list. */
    fun arrange(items: List<String>, pinned: List<String>, recent: List<String>): Arrangement {
        val present = items.toSet()
        val pins = pinned.filter { it in present }.distinct()
        val recents = if (pins.isNotEmpty()) emptyList()
            else recent.filter { it in present }.distinct().take(RECENT_SHOWN)
        val top = (pins + recents).toSet()
        return Arrangement(pins, recents, items.filter { it !in top })
    }

    class Arrangement(val pinned: List<String>, val recent: List<String>, val rest: List<String>)
}
