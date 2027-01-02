package app.voiceflow

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import org.json.JSONArray

/** TinyASR returns one JSON word array per line. */
fun offlineWords(output: String): String = buildString {
    for (line in output.lineSequence().filter { it.isNotBlank() }) {
        val words = JSONArray(line)
        for (i in 0 until words.length()) {
            val word = words.getJSONObject(i)
            if (isNotEmpty() && !word.optBoolean("join")) append(' ')
            append(word.getString("text"))
        }
    }
}

/**
 * Chooses the language for Auto from the detector's answer, such as "en 0.97", or null when it heard
 * no speech. It was right on all 450 complete test recordings, even when unsure. On recordings cut to
 * 1-3 seconds its usual mistake was to take Gujarati for English with a low probability, so only then
 * does the last language win.
 */
fun autoLanguage(answer: String?, seconds: Float, last: DictationLanguage): DictationLanguage {
    val (code, probability) = answer?.split(' ') ?: return last
    val heard = DictationLanguage.spoken.find { it.offlineCode == code } ?: return last
    val doubtful =
        heard == DictationLanguage.ENGLISH && seconds < 4 && probability.toFloat() < 0.15f
    return if (doubtful) last else heard
}

private object NativeAsr {
    init {
        System.loadLibrary("voiceflow_asr")
    }

    /** Throws IllegalStateException with TinyASR's reason when a pack cannot load. */
    external fun load(assets: AssetManager, pack: String, vad: String): Long

    external fun transcribe(model: Long, language: String, pcm: ByteArray): ByteArray

    external fun free(model: Long)

    external fun loadDetector(assets: AssetManager, model: String, vad: String): Long

    /** The likeliest candidate and its probability, or null when there is no speech. */
    external fun detect(detector: Long, candidates: String, pcm: ByteArray): String?

    external fun freeDetector(detector: Long)
}

/** Keeps one speech pack (about 120 MiB of RAM) loaded between nearby dictations. */
object OfflineEngine {
    private const val IDLE_MILLIS = 2 * 60 * 1000L
    // TinyASR objects are not thread-safe, and its worker threads follow the calling thread.
    private val worker =
        Executors.newSingleThreadExecutor { Thread(it, "offline-asr") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private var model = 0L
    private var loaded: String? = null
    private var detector = 0L
    private var unload: Job? = null

    /** Loads the pack while the user is still speaking. Auto loads the one it expects to need. */
    fun warm(context: Context, language: DictationLanguage) {
        val app = context.applicationContext
        scope.launch {
            runCatching {
                    if (language == DictationLanguage.AUTO) {
                        load(app.assets, Settings(app).lastSpoken)
                        loadDetector(app.assets)
                    } else load(app.assets, language)
                }
                .onFailure { Log.w("OfflineEngine", "Speech pack did not load", it) }
            unloadLater()
        }
    }

    /** Falls back to the last language, so a detector problem never costs the user a recording. */
    suspend fun detect(context: Context, audio: ByteArray): DictationLanguage =
        withContext(worker) {
            val app = context.applicationContext
            val settings = Settings(app)
            try {
                loadDetector(app.assets)
                val candidates = DictationLanguage.spoken.joinToString(",") { it.offlineCode }
                val answer = NativeAsr.detect(detector, candidates, audio)
                autoLanguage(answer, audio.size / 32000f, settings.lastSpoken).also {
                    settings.lastSpoken = it
                }
            } catch (error: Throwable) {
                Log.w("OfflineEngine", "Language detection failed", error)
                settings.lastSpoken
            } finally {
                unloadLater()
            }
        }

    suspend fun transcribe(
        context: Context,
        language: DictationLanguage,
        audio: ByteArray,
    ): String =
        withContext(worker) {
            try {
                load(context.applicationContext.assets, language)
                offlineWords(
                    String(NativeAsr.transcribe(model, language.offlineCode, audio))
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                // A missing native library is an Error, not an Exception.
                Log.w("OfflineEngine", "Offline transcription failed", error)
                throw Failure(Fault.ENGINE)
            } finally {
                unloadLater()
            }
        }

    private fun load(assets: AssetManager, language: DictationLanguage) {
        unload?.cancel()
        val pack = language.pack
        if (loaded == pack) return
        release()
        model = NativeAsr.load(assets, "speech/$pack", "speech/silero_vad.onnx")
        loaded = pack
    }

    private fun loadDetector(assets: AssetManager) {
        unload?.cancel()
        if (detector == 0L)
            detector =
                NativeAsr.loadDetector(assets, "speech/tinylid.bin", "speech/silero_vad.onnx")
    }

    private fun release() {
        if (loaded != null) NativeAsr.free(model)
        model = 0L
        loaded = null
    }

    private fun unloadLater() {
        unload?.cancel()
        unload =
            scope.launch {
                delay(IDLE_MILLIS)
                release()
                if (detector != 0L) NativeAsr.freeDetector(detector)
                detector = 0L
            }
    }
}

/** Turns one finished recording into text in English letters. Nothing leaves the phone. */
suspend fun transcribe(context: Context, v: Config, audio: ByteArray): String {
    val language =
        if (v.language == DictationLanguage.AUTO) OfflineEngine.detect(context, audio)
        else v.language
    val words = OfflineEngine.transcribe(context, language, audio)
    if (words.isBlank()) throw Failure(Fault.EMPTY)
    return localTranscript(words, clean = v.clean, punctuate = v.punctuate)
}
