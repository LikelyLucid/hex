package ly.anoma.hex.speech

import android.content.Context

/** tinyasr's one language-group model file, pinned to commit c2e03f26442ab2e4b9e14c3919a85eede2f86d84. The sizes and
 * hashes are both of the downloaded .gz and of its uncompressed contents; ModelStore checks both before using either. */
internal enum class TinyAsrModel(val file: String, val downloadSize: Long, val downloadHash: String,
                                 val rawSize: Long, val rawHash: String) {
    EnRuUk("en-ru-uk.tzf.gz", 33_400_935, "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
        38_257_705, "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69"),
    EnEsItPt("en-es-it-pt.tzf.gz", 32_201_841, "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20",
        36_923_569, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
    FrDe("fr-de.tzf.gz", 32_274_593, "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226",
        37_013_290, "18d414e8063fc51930fde88790432d1072043f8a23962c494371471d3cdbb4dc"),
    NlSvNoDaIsAf("nl-sv-no-da-is-af.tzf.gz", 38_278_216, "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234",
        42_774_575, "e1e95c3cee91f2c3f812ef772588260b91312858924b791976af831baa1604be"),
    PlCsSk("pl-cs-sk.tzf.gz", 31_813_790, "571550b959e5214de3d8426db75cf108eda63bb532795200c32f0838fbb91849",
        39_697_123, "85fe86f3c4dd21c290d8e564def1b3c0b45c92590a39f17baf3205d16189ca84"),
    HuFiEt("hu-fi-et.tzf.gz", 37_774_766, "1a9748a89206e1dd0d34111d36e9c26e6ce81118da9258287601adcaaebca353",
        42_240_304, "0195c174615b8ebf537631b4d7e701afccb4267fbca371d0db6b58ab89790566"),
    TrAz("tr-az.tzf.gz", 31_313_514, "84120b4649fa4d0d44888ef149d03cac9e4cdfd895d3dd17739f07cc63c85f67",
        37_020_527, "7026d94521e77c9a85daa14a24a5b255cb27fce9455de2bb4d1c92a3ff2cd3e6"),
    Zh("zh.tzf.gz", 37_248_441, "5c381dab6ed388ac485c957835e3fe0d67edaebf00c98163b0666dabab478eea",
        49_852_403, "77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd"),
    IdMs("id-ms.tzf.gz", 31_307_751, "6182c427226c7ac59e92690fb86cde8414eba8ecb41af1d048bfb19d0e552756",
        37_020_915, "6cf71c6dff66da4e56b82cba4aa1b2042674cd3da3ba599e84e9fdf9b3533b3b"),
    El("el.tzf.gz", 35_845_004, "d3f8672c1908d2bcc34c92ee33b32ea89deea0c0e94559b923d5b4a7f3cc2361",
        40_113_843, "1812d4438bf59356ffc03658f2a6889b59a7dec00269f3735a0c7465e55c5c6a"),
    Vi("vi.tzf.gz", 36_794_081, "3181dd5e2382c447fb09e204b90dd43f5cf93d44dab32ee20bb2b162cee139bb",
        41_179_177, "6c4f2ad58ad6444bae8c636c98d0ed6ef8305f266bac5769d948dcb366ade31f")
}

/** The language code the model file names, and the base ISO code tinylid uses. */
internal data class TinyAsrLanguage(val model: TinyAsrModel, val modelCode: String, val lidCode: String = modelCode)

internal object TinyAsrModels {
    const val COMMIT = "c2e03f26442ab2e4b9e14c3919a85eede2f86d84"
    private const val BASE_URL = "https://raw.githubusercontent.com/dkaraush/tinyasr/$COMMIT/models/"
    const val VAD_URL = "${BASE_URL}silero_vad.onnx.gz"
    const val LID_URL = "${BASE_URL}tinylid.bin.gz"

    /** Silero VAD (MIT) and the optional spoken-language identifier (Apache-2.0 model), shared by every TinyASR model. */
    val vad = ModelStore.packed("tinyasr-vad", 1_936_861, "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
        2_204_103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31", VAD_URL, "onnx")
    val lid = ModelStore.packed("tinyasr-lid", 3_878_012, "3c5a84e8ef21c8245f07a9fe1f3ea2c0bf1366b2a2db7ecc26668d491ecf8e79",
        4_443_098, "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc", LID_URL, "bin")

    private val stores: Map<TinyAsrModel, ModelStore> = TinyAsrModel.entries.associateWith { model ->
        ModelStore.packed("tinyasr-${model.name.lowercase()}", model.downloadSize, model.downloadHash,
            model.rawSize, model.rawHash, BASE_URL + model.file, "tzf")
    }

    fun store(model: TinyAsrModel): ModelStore = stores.getValue(model)
    fun storesFor(model: TinyAsrModel): List<ModelStore> = listOf(vad, lid, store(model))
    fun allStores(): List<ModelStore> = listOf(vad, lid) + TinyAsrModel.entries.map(::store)
    fun refresh(context: Context) { allStores().forEach { it.refresh(context) } }

    /** Every dictation language Hex offers, mapped to its tinyasr model and language code. English uses `en-ru-uk`:
     * tinyasr's published English word error rate (7.8 FLEURS / 13.5 Common Voice 17) is for the 31.9 MiB row, and the
     * README table lists English there. Russian and Ukrainian share that model. */
    private val mapping: Map<DictationLanguage, TinyAsrLanguage> = mapOf(
        DictationLanguage.English to TinyAsrLanguage(TinyAsrModel.EnRuUk, "en"),
        DictationLanguage.Spanish to TinyAsrLanguage(TinyAsrModel.EnEsItPt, "es"),
        DictationLanguage.German to TinyAsrLanguage(TinyAsrModel.FrDe, "de"),
        DictationLanguage.Norwegian to TinyAsrLanguage(TinyAsrModel.NlSvNoDaIsAf, "no", "no"),
        DictationLanguage.French to TinyAsrLanguage(TinyAsrModel.FrDe, "fr"),
        DictationLanguage.Italian to TinyAsrLanguage(TinyAsrModel.EnEsItPt, "it"),
        DictationLanguage.Dutch to TinyAsrLanguage(TinyAsrModel.NlSvNoDaIsAf, "nl"),
        DictationLanguage.Portuguese to TinyAsrLanguage(TinyAsrModel.EnEsItPt, "pt"),
        DictationLanguage.Polish to TinyAsrLanguage(TinyAsrModel.PlCsSk, "pl"),
        DictationLanguage.Russian to TinyAsrLanguage(TinyAsrModel.EnRuUk, "ru"),
        DictationLanguage.Hungarian to TinyAsrLanguage(TinyAsrModel.HuFiEt, "hu"),
        DictationLanguage.Swedish to TinyAsrLanguage(TinyAsrModel.NlSvNoDaIsAf, "sv"),
        DictationLanguage.Turkish to TinyAsrLanguage(TinyAsrModel.TrAz, "tr"),
        DictationLanguage.Chinese to TinyAsrLanguage(TinyAsrModel.Zh, "zh-Hans", "zh"),
        DictationLanguage.Indonesian to TinyAsrLanguage(TinyAsrModel.IdMs, "id"),
        DictationLanguage.Greek to TinyAsrLanguage(TinyAsrModel.El, "el"),
        DictationLanguage.Vietnamese to TinyAsrLanguage(TinyAsrModel.Vi, "vi"),
    )

    fun forLanguage(language: DictationLanguage): TinyAsrLanguage =
        mapping.getValue(language)

    /** Which Hex language names a model row stands for, in their own names (Python script in tests checks coverage). */
    fun languagesOf(model: TinyAsrModel): List<DictationLanguage> =
        DictationLanguage.entries.filter { mapping[it]?.model == model }

    /** Models for the TinyASR models page: models serving pinned languages first (in pin order), else models serving the
     * recent languages (at most three), then the remaining models in their usual order. Only dictation languages
     * TinyASR has models for count; a layout-only pin (Arabic, Korean) is ignored here. */
    class ModelOrder(val pinned: List<TinyAsrModel>, val recent: List<TinyAsrModel>, val rest: List<TinyAsrModel>)

    fun ordered(pinnedCodes: List<String>, recentCodes: List<String>): ModelOrder {
        fun modelsOf(codes: List<String>, limit: Int? = null): List<TinyAsrModel> {
            val models = codes.mapNotNull { code -> DictationLanguage.matching(code)?.let { forLanguage(it).model } }.distinct()
            return if (limit != null) models.take(limit) else models
        }
        val pinned = modelsOf(pinnedCodes)
        if (pinned.isNotEmpty()) return ModelOrder(pinned, emptyList(), TinyAsrModel.entries - pinned.toSet())
        val recentLanguages = recentCodes.mapNotNull { DictationLanguage.matching(it) }.distinct()
            .take(LanguagePins.RECENT_SHOWN)
        val recent = recentLanguages.map { forLanguage(it).model }.distinct()
        return ModelOrder(emptyList(), recent, TinyAsrModel.entries - recent.toSet())
    }

    /** Deletes a language model; shared support files go too once no language model is installed or downloading. */
    fun delete(context: Context, model: TinyAsrModel) {
        store(model).delete(context)
        val active = TinyAsrModel.entries.any {
            val s = store(it)
            s.installed(context) != null || s.downloading || s.state.value == ModelStore.State.WaitingForWifi
        }
        if (!active) { vad.delete(context); lid.delete(context) }
    }
}
