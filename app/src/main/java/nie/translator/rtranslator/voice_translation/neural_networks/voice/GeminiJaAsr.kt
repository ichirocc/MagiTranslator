package nie.translator.rtranslator.voice_translation.neural_networks.voice

import android.content.Context
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import nie.translator.rtranslator.tools.PrivacyLog
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Setting "geminiJaAsr" (off by default): a Japanese-only part is recognised by on-device Gemini Nano speech
 * recognition (ML Kit GenAI, AICore, ja-JP advanced mode; the basic mode when advanced is not offered) instead of
 * Whisper. Whisper stays loaded and recognises the part when Gemini is not ready, fails, times out or hears nothing.
 * The recorded part (16 kHz float PCM) is written through a pipe as PCM16 (streaming mode, the way GenAiSpeechProbe
 * measured it); the engine ends a session at each final, so a new session takes the rest of the part.
 * Log tag "gemini_asr": state, time, sessions and the text through PrivacyLog.
 */
object GeminiJaAsr {
    const val KEY = "geminiJaAsr"
    private const val TAG = "gemini_asr"
    private const val DOWNLOAD_TIMEOUT_MS = 600_000L
    private const val RETRY_MS = 600_000L
    /** wait beyond the audio length (the engine adds its end-of-speech wait) */
    private const val EXTRA_WAIT_MS = 4000L
    private const val CHUNK = 3200   //100 ms of PCM16 at 16 kHz

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val preparing = AtomicBoolean(false)
    @Volatile private var rec: SpeechRecognizer? = null
    @Volatile private var mode = "?"
    @Volatile private var unusableUntil = 0L

    @JvmStatic
    fun enabled(context: Context): Boolean =
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean(KEY, false)

    private fun client(m: Int): SpeechRecognizer = SpeechRecognition.getClient(speechRecognizerOptions {
        locale = Locale.JAPAN
        preferredMode = m
    })

    /** loads (and if needed downloads) the recogniser in the background; safe to call often */
    /** from Settings: the first load can take minutes (a download), so the user sees a message at start and end */
    @JvmStatic
    fun prepare(context: Context) {
        val app = context.applicationContext
        if (rec != null) return
        toast(app, app.getString(nie.translator.rtranslator.R.string.gemini_ja_asr_loading))
        prepare()
        scope.launch {
            while (preparing.get()) kotlinx.coroutines.delay(500)
            toast(app, app.getString(if (rec != null) nie.translator.rtranslator.R.string.gemini_ja_asr_ready else nie.translator.rtranslator.R.string.gemini_ja_asr_unavailable))
        }
    }

    private fun toast(c: Context, m: String) = android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(c, m, android.widget.Toast.LENGTH_LONG).show() }

    @JvmStatic
    fun prepare() {
        if (rec != null || System.currentTimeMillis() < unusableUntil || !preparing.compareAndSet(false, true)) return
        scope.launch {
            try {
                for ((m, name) in listOf(SpeechRecognizerOptions.Mode.MODE_ADVANCED to "advanced", SpeechRecognizerOptions.Mode.MODE_BASIC to "basic")) {
                    val c = client(m)
                    try {
                        var status = c.checkStatus()
                        if (status == FeatureStatus.DOWNLOADABLE || status == FeatureStatus.DOWNLOADING) {
                            val t0 = System.currentTimeMillis()
                            Log.i(TAG, "$name: downloading")
                            withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                                c.download().collect { if (it is DownloadStatus.DownloadFailed) Log.w(TAG, "$name: download failed: ${it.e.message}") }
                            }
                            status = c.checkStatus()
                            Log.i(TAG, "$name: download ended in ${System.currentTimeMillis() - t0} ms")
                        }
                        Log.i(TAG, "$name: status $status (${FeatureStatus.AVAILABLE} = available)")
                        if (status == FeatureStatus.AVAILABLE) { mode = name; rec = c; Log.i(TAG, "ready: ja-JP $name"); return@launch }
                    } catch (e: Exception) {
                        Log.w(TAG, "$name: ${e.javaClass.simpleName}: ${e.message}")
                    }
                    c.close()
                }
                unusableUntil = System.currentTimeMillis() + RETRY_MS
                Log.w(TAG, "no Japanese Gemini speech recognition on this device: Whisper is used")
            } finally {
                preparing.set(false)
            }
        }
    }

    /**
     * Recognises [audio] (16 kHz mono float PCM). Called on the recognizer's thread; blocks up to the audio length +
     * EXTRA_WAIT_MS. Returns null when Whisper should do it (not ready, error, timeout, nothing heard).
     */
    @JvmStatic
    fun recognize(audio: FloatArray): String? {
        val r = rec
        if (r == null) { Log.i(TAG, "skipped: not ready, Whisper used"); prepare(); return null }
        val pcm = ByteArray(audio.size * 2)
        for (i in audio.indices) {
            val v = (audio[i].coerceIn(-1f, 1f) * 32767f).toInt()
            pcm[2 * i] = (v and 0xff).toByte(); pcm[2 * i + 1] = (v shr 8 and 0xff).toByte()
        }
        val audioMs = audio.size / 16L
        val t0 = System.currentTimeMillis()
        val text = StringBuilder()
        var sessions = 0
        var error: String? = null
        val ended = runBlocking {
            withTimeoutOrNull(audioMs + EXTRA_WAIT_MS) {
                val written = java.util.concurrent.atomic.AtomicInteger(0)
                while (written.get() < pcm.size || sessions == 0) {
                    val from = written.get()
                    sessions++
                    val pipe = android.os.ParcelFileDescriptor.createPipe()
                    var stop = false
                    kotlinx.coroutines.coroutineScope {
                        val writer = launch(Dispatchers.IO) {
                            try {
                                android.os.ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                                    while (written.get() < pcm.size) {
                                        val off = written.get()
                                        val n = minOf(CHUNK, pcm.size - off)
                                        out.write(pcm, off, n); out.flush(); written.set(off + n)
                                    }
                                }
                            } catch (_: java.io.IOException) { }   //the engine closed its end at a final
                        }
                        try {
                            AudioSource.fromPfd(pipe[0], AudioSource.Mode.STREAMING).use { source ->
                                r.startRecognition(speechRecognizerRequest { audioSource = source }).collect { resp ->
                                    when (resp) {
                                        is SpeechRecognizerResponse.FinalTextResponse -> {
                                            text.append(resp.text); stop = true
                                            throw kotlinx.coroutines.CancellationException("final")
                                        }
                                        is SpeechRecognizerResponse.CompletedResponse -> {
                                            stop = true; throw kotlinx.coroutines.CancellationException("completed")
                                        }
                                        is SpeechRecognizerResponse.ErrorResponse -> {
                                            error = "${resp.e.errorCode} ${resp.e.message}"; stop = true
                                            throw kotlinx.coroutines.CancellationException("error")
                                        }
                                        else -> {}
                                    }
                                }
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            if (!stop) throw e
                        }
                        try { pipe[0].close() } catch (_: Exception) {}
                        writer.cancel()
                    }
                    if (error != null) break
                    if (written.get() <= from + CHUNK && written.get() < pcm.size) { error = "no progress"; break }
                }
                true
            }
        }
        val ms = System.currentTimeMillis() - t0
        val out = text.toString().trim()
        val verdict = when {
            ended == null -> "timeout"
            error != null -> "error $error"
            out.isEmpty() -> "nothing heard"
            else -> "ok"
        }
        Log.i(TAG, "$verdict in $ms ms ($mode, audio $audioMs ms, $sessions sessions): " + PrivacyLog.text(out))
        Log.i("metrics", "asr engine=gemini lang=ja audio_ms=$audioMs ms=$ms rtf=${if (audioMs == 0L) 0.0 else Math.round(ms * 100.0 / audioMs) / 100.0} sessions=$sessions verdict=${verdict.substringBefore(' ')}")
        return if (verdict == "ok") out else null
    }
}
