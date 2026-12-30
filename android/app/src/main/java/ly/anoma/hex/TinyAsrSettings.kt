package ly.anoma.hex

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ly.anoma.hex.speech.DictationLanguage
import ly.anoma.hex.speech.DictationModel
import ly.anoma.hex.speech.LastDictation
import ly.anoma.hex.speech.LanguagePins
import ly.anoma.hex.speech.ModelStore
import ly.anoma.hex.speech.SpeechModelChoice
import ly.anoma.hex.speech.TinyAsrModel
import ly.anoma.hex.speech.TinyAsrModels

@Composable internal fun speechModelLabel(choice: SpeechModelChoice) = stringResource(when (choice) {
    SpeechModelChoice.Current -> R.string.speech_model_current
    SpeechModelChoice.TinyAsr -> R.string.speech_model_tiny_asr
})

@Composable internal fun speechModelDetail(choice: SpeechModelChoice) = stringResource(when (choice) {
    SpeechModelChoice.Current -> R.string.speech_model_current_detail
    SpeechModelChoice.TinyAsr -> R.string.speech_model_tiny_asr_detail
})

@Composable internal fun dictationModelLabel(model: DictationModel) = stringResource(when (model) {
    DictationModel.Current -> R.string.dictation_model_current
    DictationModel.Faster -> R.string.dictation_model_faster
    DictationModel.TinyAsr -> R.string.speech_model_tiny_asr
})

@Composable internal fun lastDictationText(last: LastDictation) =
    stringResource(R.string.last_dictation_line, last.decodeMs, dictationModelLabel(last.model))

internal sealed interface TinyRowState {
    data object Available : TinyRowState
    data object WaitingForWifi : TinyRowState
    data class Loading(val percent: Int) : TinyRowState
    data object Ready : TinyRowState
    data class Retry(val problem: ModelStore.Problem) : TinyRowState
}

internal fun tinyRowState(stores: List<ModelStore>, states: List<ModelStore.State>): TinyRowState {
    if (states.all { it == ModelStore.State.Ready }) return TinyRowState.Ready
    states.filterIsInstance<ModelStore.State.Retry>().firstOrNull()?.let { return TinyRowState.Retry(it.problem) }
    // A file that failed its check is deleted and becomes Available even if the others are Ready: offer the download.
    if (states.none { it is ModelStore.State.Loading || it == ModelStore.State.WaitingForWifi } &&
        states.any { it == ModelStore.State.Available }) return TinyRowState.Available
    if (states.any { it == ModelStore.State.WaitingForWifi }) return TinyRowState.WaitingForWifi
    var total = 0L
    var got = 0L
    for (i in stores.indices) {
        val bytes = stores[i].downloadBytes
        total += bytes
        when (val state = states[i]) {
            ModelStore.State.Ready -> got += bytes
            is ModelStore.State.Loading -> got += bytes * state.percent / 100
            else -> Unit
        }
    }
    val percent = if (total > 0) (got * 100 / total).toInt().coerceIn(0, 99) else 0
    return TinyRowState.Loading(percent)
}

internal fun tinyAsrProblem(problem: ModelStore.Problem) = when (problem) {
    ModelStore.Problem.Connection -> R.string.tiny_asr_no_connection
    ModelStore.Problem.Space -> R.string.tiny_asr_no_space
    ModelStore.Problem.Server -> R.string.tiny_asr_stopped
}

/** The download/retry/mobile-data action a TinyASR row offers for its state, or null while loading or ready. */
internal fun tinyAsrActionRes(state: TinyRowState): Int? = when (state) {
    TinyRowState.Available -> R.string.model_download
    is TinyRowState.Retry -> R.string.model_try_again
    TinyRowState.WaitingForWifi -> R.string.model_use_mobile_data
    is TinyRowState.Loading, TinyRowState.Ready -> null
}

/** Runs the row's one-tap action: Download (all files the language model needs), Try again, or Use mobile data. */
internal fun tinyAsrPerform(stores: List<ModelStore>, state: TinyRowState, context: Context) {
    when (state) {
        TinyRowState.Available -> stores.forEach { store -> store.download(context) }
        is TinyRowState.Retry -> stores.forEach { store ->
            if (store.state.value != ModelStore.State.Ready) store.download(context)
        }
        TinyRowState.WaitingForWifi -> stores.forEach { store ->
            if (store.state.value == ModelStore.State.WaitingForWifi) store.useMobileData(context)
        }
        is TinyRowState.Loading, TinyRowState.Ready -> Unit
    }
}

internal class TinyAsrLanguageState(val state: TinyRowState, val stores: List<ModelStore>, val size: Int)

/** Watches the shared support files and the language's model store; Available means the download is offered. */
@Composable internal fun rememberTinyAsrLanguageState(language: DictationLanguage): TinyAsrLanguageState {
    val model = TinyAsrModels.forLanguage(language).model
    val stores = TinyAsrModels.storesFor(model)
    val vadState = TinyAsrModels.vad.state.collectAsState().value
    val lidState = TinyAsrModels.lid.state.collectAsState().value
    val modelState = TinyAsrModels.store(model).state.collectAsState().value
    return TinyAsrLanguageState(tinyRowState(stores, listOf(vadState, lidState, modelState)), stores, TinyAsrModels.store(model).megabytes)
}

@Composable internal fun tinyAsrStatusText(language: DictationLanguage, state: TinyRowState, size: Int): String = when (state) {
    TinyRowState.Available -> stringResource(R.string.tiny_asr_missing_notice, language.label)
    is TinyRowState.Loading -> stringResource(R.string.tiny_asr_language_loading, language.label, state.percent)
    TinyRowState.WaitingForWifi -> stringResource(R.string.tiny_asr_language_waiting, language.label, size)
    is TinyRowState.Retry -> stringResource(R.string.tiny_asr_language_problem, language.label,
        stringResource(tinyAsrProblem(state.problem)))
    TinyRowState.Ready -> stringResource(R.string.tiny_asr_language_ready, language.label, size)
}

/** In Settings › Dictation while TinyASR is standard: says the language's model is missing (dictation uses Whisper) with
 * one tap to download, or shows its download/progress/error state. Hidden once it is ready. */
@Composable internal fun TinyAsrMissingRow(language: DictationLanguage) {
    val context = LocalContext.current
    val watched = rememberTinyAsrLanguageState(language)
    if (watched.state == TinyRowState.Ready) return
    Rule()
    val action = tinyAsrActionRes(watched.state)
    Entry(tinyAsrStatusText(language, watched.state, watched.size),
        value = action?.let { stringResource(it) } ?: "",
        action = action?.let { { tinyAsrPerform(watched.stores, watched.state, context) } },
        titleLines = 2)
}

@Composable internal fun TinyAsrModelsPage() {
    val context = LocalContext.current
    val vadState = TinyAsrModels.vad.state.collectAsState().value
    val lidState = TinyAsrModels.lid.state.collectAsState().value
    val order = TinyAsrModels.ordered(LanguagePins.pinned(context), LanguagePins.recent(context))
    val sections: List<Pair<Int?, List<TinyAsrModel>>> = buildList {
        when {
            order.pinned.isNotEmpty() -> add(R.string.languages_pinned to order.pinned)
            order.recent.isNotEmpty() -> add(R.string.languages_recent to order.recent)
        }
        if (order.rest.isNotEmpty()) add(null to order.rest)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(stringResource(R.string.tiny_asr_models_intro), muted = true, size = 14, lines = Int.MAX_VALUE,
            mod = Modifier.padding(horizontal = 16.dp))
        sections.forEach { (heading, models) ->
            if (heading != null) LanguageHeading(stringResource(heading))
            Card {
                models.forEachIndexed { index, model ->
                    if (index != 0) Rule()
                    TinyAsrModelRow(context, model, vadState, lidState)
                }
            }
        }
    }
}

@Composable private fun TinyAsrModelRow(context: Context, model: TinyAsrModel, vadState: ModelStore.State,
                                       lidState: ModelStore.State) {
    val modelStore = TinyAsrModels.store(model)
    val modelState = modelStore.state.collectAsState().value
    val stores = TinyAsrModels.storesFor(model)
    val row = tinyRowState(stores, listOf(vadState, lidState, modelState))
    val label = TinyAsrModels.languagesOf(model).joinToString(", ") { it.label }
    val size = modelStore.megabytes
    when (row) {
        TinyRowState.Available -> Entry(label, note = stringResource(R.string.tiny_asr_size, size),
            value = stringResource(R.string.model_download), action = { tinyAsrPerform(stores, row, context) })
        is TinyRowState.Loading -> Entry(label,
            note = stringResource(R.string.tiny_asr_loading, size, row.percent))
        TinyRowState.WaitingForWifi -> Entry(label,
            note = stringResource(R.string.tiny_asr_waiting_wifi, size),
            value = stringResource(R.string.model_use_mobile_data),
            action = { tinyAsrPerform(stores, row, context) }, titleLines = 2)
        is TinyRowState.Retry -> Entry(label,
            note = stringResource(tinyAsrProblem(row.problem)),
            value = stringResource(R.string.model_try_again),
            action = { tinyAsrPerform(stores, row, context) })
        TinyRowState.Ready -> Entry(label,
            note = stringResource(R.string.tiny_asr_ready, size),
            value = stringResource(R.string.fast_english_delete),
            action = { TinyAsrModels.delete(context, model) })
    }
}
