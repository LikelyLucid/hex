package ly.anoma.hex

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ly.anoma.hex.speech.DictationModel
import ly.anoma.hex.speech.LastDictation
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

private sealed interface TinyRowState {
    data object Available : TinyRowState
    data object WaitingForWifi : TinyRowState
    data class Loading(val percent: Int) : TinyRowState
    data object Ready : TinyRowState
    data class Retry(val problem: ModelStore.Problem) : TinyRowState
}

private fun tinyRowState(stores: List<ModelStore>, states: List<ModelStore.State>): TinyRowState {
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

private fun tinyAsrProblem(problem: ModelStore.Problem) = when (problem) {
    ModelStore.Problem.Connection -> R.string.tiny_asr_no_connection
    ModelStore.Problem.Space -> R.string.tiny_asr_no_space
    ModelStore.Problem.Server -> R.string.tiny_asr_stopped
}

@Composable internal fun TinyAsrModelsPage() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val vadState = TinyAsrModels.vad.state.collectAsState().value
    val lidState = TinyAsrModels.lid.state.collectAsState().value
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(stringResource(R.string.tiny_asr_models_intro), muted = true, size = 14, lines = Int.MAX_VALUE,
            mod = Modifier.padding(horizontal = 16.dp))
        Card {
            TinyAsrModel.entries.forEachIndexed { index, model ->
                if (index != 0) Rule()
                val modelStore = TinyAsrModels.store(model)
                val modelState = modelStore.state.collectAsState().value
                val stores = TinyAsrModels.storesFor(model)
                val states = listOf(vadState, lidState, modelState)
                val row = tinyRowState(stores, states)
                val label = TinyAsrModels.languagesOf(model).joinToString(", ") { it.label }
                val size = modelStore.megabytes
                when (row) {
                    TinyRowState.Available -> Entry(label, note = stringResource(R.string.tiny_asr_size, size),
                        value = stringResource(R.string.model_download), action = {
                            stores.forEach { store -> store.download(context) }
                        })
                    is TinyRowState.Loading -> Entry(label,
                        note = stringResource(R.string.tiny_asr_loading, size, row.percent))
                    TinyRowState.WaitingForWifi -> Entry(label,
                        note = stringResource(R.string.tiny_asr_waiting_wifi, size),
                        value = stringResource(R.string.model_use_mobile_data), action = {
                            stores.forEach { store ->
                                if (store.state.value == ModelStore.State.WaitingForWifi) store.useMobileData(context)
                            }
                        }, titleLines = 2)
                    is TinyRowState.Retry -> Entry(label,
                        note = stringResource(tinyAsrProblem(row.problem)),
                        value = stringResource(R.string.model_try_again), action = {
                            stores.forEach { store -> if (store.state.value != ModelStore.State.Ready) store.download(context) }
                        })
                    TinyRowState.Ready -> Entry(label,
                        note = stringResource(R.string.tiny_asr_ready, size),
                        value = stringResource(R.string.fast_english_delete), action = {
                            TinyAsrModels.delete(context, model)
                        })
                }
            }
        }
    }
}
