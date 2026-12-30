package ly.anoma.hex.speech

/** tinyasr (the standard speech model) through the thin JNI library libhextinyasr.so, loaded only when it is first used. */
internal object TinyAsr {
    init { System.loadLibrary("hextinyasr") }

    /** Loads the uncompressed .tzf and silero_vad.onnx files, or returns 0 and keeps [error] for why. */
    external fun load(asrPath: String, vadPath: String, threads: Int): Long
    external fun error(): String?
    external fun free(handle: Long)

    /** Final text from tinyasr's full-context pass (beam 4): UTF-8 bytes, or null when it failed or [job] was aborted.
     * [lang] is the model's own language code; [context] is raw custom-word text for context biasing (null when none). */
    external fun decode(handle: Long, lang: String, pcm: ShortArray, count: Int, beam: Int, context: String?, job: Long): ByteArray?
    external fun abort(job: Long)

    /** tinylid over the candidates ("en,es"): "chosen\tprobability\tmicros\tp0,p1,..." or null without speech. */
    external fun detect(lidPath: String, vadPath: String, pcm: ShortArray, count: Int, candidates: String): String?
}
