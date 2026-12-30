package ly.anoma.hex.speech

/** The model a dictation runs on: today's ([Standard]), Labs › Faster English dictation's ([English]), or Settings ›
 * Speech model's tinyasr ([TinyAsr]). */
internal enum class Engine { Standard, English, TinyAsr }

/** Faster English dictation takes English, and only English, decided from the options captured when the dictation
 * started, so changing the language before it finishes doesn't move it. Paste in English (translating Spanish) stays
 * with today's model: the faster one only writes the English it hears. So does Automatic choosing among several
 * languages (Labs › Automatic listens for the language): which one was spoken is known only once today's model heard it. */
internal fun engineFor(options: SpeechOptions): Engine =
    if (options.speechModel == SpeechModelChoice.TinyAsr && !options.translate) Engine.TinyAsr
    else if (options.fastEnglish && options.spoken == DictationLanguage.English && !options.translate && options.candidates.size <= 1)
        Engine.English else Engine.Standard

/** Why the faster model couldn't run: no verified file (missing, or failing its SHA-256), Android short of memory for
 * it (before loading it, or its load ran out), or a load that failed otherwise. */
internal enum class Unready { NoFile, LowMemory, LoadFailed }

/** What the faster model did with a dictation. */
internal sealed interface EnglishResult {
    data class Text(val text: String) : EnglishResult
    data class Unavailable(val why: Unready) : EnglishResult
    /** It ran and failed, or the person discarded the dictation while it ran. */
    data object Failed : EnglishResult
}

/** What tinyasr did with a dictation, in the same three shapes as the faster English model. */
internal sealed interface TinyResult {
    data class Text(val text: String) : TinyResult
    data class Unavailable(val why: Unready) : TinyResult
    data object Failed : TinyResult
}

/** The model that wrote a dictation, for Labs › Diagnostics' last dictation: today's, the faster one, tinyasr, or
 * today's after one of them couldn't run ([Unready] says why) or failed. */
internal enum class RanOn { Standard, Faster, NoFile, LowMemory, LoadFailed, FasterFailed,
    TinyAsr, TinyNoFile, TinyLowMemory, TinyLoadFailed, TinyFailed }

/** What Labs › Automatic listens for the language chose for a dictation among [candidates] (the keyboard's language first):
 * the one it was written in ([chosen], an index), each candidate's probability among them and the choice's microseconds.
 * [probabilities] is null when there was one candidate, so nothing was chosen. */
internal class LanguageChoice(val candidates: List<DictationLanguage>, val chosen: Int, val probabilities: List<Double>?,
                              val micros: Long = 0) {
    val language get() = candidates[chosen]
}

/** A dictation's text (null when it failed), the model that wrote it and, with Labs › Automatic listens for the language,
 * what it chose. */
internal data class Decoded(val text: String?, val ran: RanOn = RanOn.Standard, val choice: LanguageChoice? = null) {
    /** A shortage of memory sent it to today's model. */
    val lowMemory get() = ran == RanOn.LowMemory || ran == RanOn.TinyLowMemory
}

/** Runs the faster model on [pcm] when [engine] says so. When it can't, or it fails, the same audio goes to today's
 * model, so nothing said is lost; only a dictation the person discarded ([abandoned]) is not tried again. */
internal fun transcribe(engine: Engine, pcm: ShortArray, count: Int, abandoned: () -> Boolean,
                        english: (ShortArray, Int) -> EnglishResult, standard: (ShortArray, Int) -> String?,
                        tiny: ((ShortArray, Int) -> TinyResult)? = null): Decoded {
    if (engine == Engine.Standard) return Decoded(standard(pcm, count))
    if (engine == Engine.TinyAsr) return when (val result = tiny?.invoke(pcm, count) ?: TinyResult.Failed) {
        is TinyResult.Text -> Decoded(result.text, RanOn.TinyAsr)
        is TinyResult.Unavailable -> Decoded(standard(pcm, count), when (result.why) {
            Unready.NoFile -> RanOn.TinyNoFile
            Unready.LowMemory -> RanOn.TinyLowMemory
            Unready.LoadFailed -> RanOn.TinyLoadFailed
        })
        TinyResult.Failed -> if (abandoned()) Decoded(null, RanOn.TinyAsr) else Decoded(standard(pcm, count), RanOn.TinyFailed)
    }
    return when (val result = english(pcm, count)) {
        is EnglishResult.Text -> Decoded(result.text, RanOn.Faster)
        is EnglishResult.Unavailable -> Decoded(standard(pcm, count), when (result.why) {
            Unready.NoFile -> RanOn.NoFile
            Unready.LowMemory -> RanOn.LowMemory
            Unready.LoadFailed -> RanOn.LoadFailed
        })
        EnglishResult.Failed -> if (abandoned()) Decoded(null, RanOn.Faster) else Decoded(standard(pcm, count), RanOn.FasterFailed)
    }
}

/** Parses tinylid's "chosen\tprobability\tmicros\tp0,p1,..." (TinyAsr.detect) into the chosen language and
 * [LanguageChoice]; null when the chosen code or the probabilities don't match [candidates]. */
internal fun parsedTinyChoice(candidates: List<DictationLanguage>, raw: String): Pair<DictationLanguage, LanguageChoice>? {
    val fields = raw.split('\t')
    if (fields.size < 4 || candidates.isEmpty()) return null
    val chosen = fields[0]
    val index = candidates.indexOfFirst { TinyAsrModels.forLanguage(it).lidCode.equals(chosen, ignoreCase = true) }
    if (index !in candidates.indices) return null
    val micros = fields[2].toLongOrNull() ?: 0L
    val probs = fields[3].split(',').mapNotNull { it.toDoubleOrNull() }
    val probabilities = probs.takeIf { it.size == candidates.size && it.all(Double::isFinite) }
    return candidates[index] to LanguageChoice(candidates, index, probabilities, micros)
}

/** Which model actually made a dictated text, for Settings' small last-dictation line. A fallback to today's model
 * counts as today's model, whichever engine had tried first. */
internal fun dictationModel(ran: RanOn): DictationModel = when (ran) {
    RanOn.Faster -> DictationModel.Faster
    RanOn.TinyAsr -> DictationModel.TinyAsr
    else -> DictationModel.Current
}

/** Custom vocabulary for today's model: Whisper's initial prompt, as it has always been. The faster model takes the
 * terms themselves. */
internal fun whisperPrompt(vocabulary: List<String>) = vocabulary.takeIf { it.isNotEmpty() }?.joinToString(", ")

/** A dictation shows one note. The 1-minute stop ([recording]) explains words that are missing, so it wins. */
internal fun dictationNote(recording: String?, engine: String?) = recording ?: engine
