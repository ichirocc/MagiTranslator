package nie.translator.rtranslator.voice_translation.neural_networks.voice

import nie.translator.rtranslator.voice_translation.neural_networks.AiCoreGate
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
 * Whisper. The app's own model recognises the part when Gemini is not ready, fails, times out or hears nothing.
 * The recorded part (16 kHz float PCM) is written through a pipe as PCM16 in one ONE_SHOT session, started as soon as
 * the part is recorded (Recognizer.recognize), so it runs on the TPU while Whisper is still busy on the CPU.
 * Log tag "gemini_asr": state, time, sessions and the text through PrivacyLog.
 * magi.163: Vietnamese too (setting "geminiViAsr", vi-VN): one recogniser per language, each prepared on its own.
 */
object GeminiJaAsr {
    const val KEY = "geminiJaAsr"
    const val KEY_VI = "geminiViAsr"
    private const val TAG = "gemini_asr"
    private const val DOWNLOAD_TIMEOUT_MS = 600_000L
    private const val RETRY_MS = 600_000L
    /** wait beyond the audio length (the engine adds its end-of-speech wait) */
    private const val EXTRA_WAIT_MS = 4000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** one recogniser per language (ja-JP, vi-VN) */
    /** [on]: the setting before it is stored, the same as android:defaultValue of its row (a new install reads it here) */
    private class Lang(val code: String, val locale: Locale, val key: String, val on: Boolean) {
        val preparing = AtomicBoolean(false)
        @Volatile var rec: SpeechRecognizer? = null
        @Volatile var mode = "?"
        @Volatile var unusableUntil = 0L
        /** real failures in a row (timeout, error, too slow for the recognizer); recognizer lane thread only (magi.179) */
        var failStreak = 0
    }
    private val LANGS = mapOf(
        "ja" to Lang("ja", Locale.JAPAN, KEY, false),
        "vi" to Lang("vi", Locale.forLanguageTag("vi-VN"), KEY_VI, true))

    /** Japanese (the setting of magi.149) */
    @JvmStatic
    fun enabled(context: Context): Boolean = enabled(context, "ja")

    /** [lang]: a bare code ("ja", "vi"); false for a language without Gemini recognition, and for Vietnamese once VietASR
     *  hears it: Gemini's answer is taken before VietASR is asked, so the downloaded model would never be used */
    @JvmStatic
    fun enabled(context: Context, lang: String?): Boolean {
        val l = LANGS[lang] ?: return false
        if (l.code == "vi" && VietAsr.enabled(context)) return false
        return !resting(l)   //magi.179: resting after failures in a row (or not loaded)
                && androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean(l.key, l.on)
    }

    private fun resting(l: Lang): Boolean = System.currentTimeMillis() < l.unusableUntil

    private fun client(l: Lang, m: Int): SpeechRecognizer = SpeechRecognition.getClient(speechRecognizerOptions {
        locale = l.locale
        preferredMode = m
    })

    /** loads (and if needed downloads) the recogniser in the background; safe to call often */
    /** from Settings: the first load can take minutes (a download), so the user sees a message at start and end */
    @JvmStatic
    fun prepare(context: Context) = prepare(context, "ja")

    @JvmStatic
    fun prepare(context: Context, lang: String) {
        val l = LANGS[lang] ?: return
        val app = context.applicationContext
        cacheDir = app.cacheDir
        if (l.rec != null) return
        toast(app, app.getString(nie.translator.rtranslator.R.string.gemini_ja_asr_loading))
        prepare(lang)
        scope.launch {
            while (l.preparing.get()) kotlinx.coroutines.delay(500)
            toast(app, app.getString(if (l.rec != null) nie.translator.rtranslator.R.string.gemini_ja_asr_ready else nie.translator.rtranslator.R.string.gemini_ja_asr_unavailable))
        }
    }

    private fun toast(c: Context, m: String) = android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(c, m, android.widget.Toast.LENGTH_LONG).show() }

    @JvmStatic
    fun prepare() = prepare("ja")

    @JvmStatic
    fun prepare(lang: String) {
        val l = LANGS[lang] ?: return
        if (l.rec != null || resting(l)) return
        //desk check magi.230: not in power save mode (checkStatus / warmup fail then, and a failed preparation left
        //Whisper alone for 10 minutes after power saving ended); start() prepares again once it has ended
        if (AiCoreGate.powerSave()) { Log.i(TAG, "${l.code} not prepared: power save mode"); return }
        if (!l.preparing.compareAndSet(false, true)) return
        val tag = "$TAG[${l.code}]"
        scope.launch {
            try {
                for ((m, name) in listOf(SpeechRecognizerOptions.Mode.MODE_ADVANCED to "advanced", SpeechRecognizerOptions.Mode.MODE_BASIC to "basic")) {
                    val c = client(l, m)
                    try {
                        var status = c.checkStatus()
                        if (status == FeatureStatus.DOWNLOADABLE || status == FeatureStatus.DOWNLOADING) {
                            val t0 = System.currentTimeMillis()
                            Log.i(tag, "$name: downloading")
                            withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                                c.download().collect { if (it is DownloadStatus.DownloadFailed) Log.w(tag, "$name: download failed: ${it.e.message}") }
                            }
                            status = c.checkStatus()
                            Log.i(tag, "$name: download ended in ${System.currentTimeMillis() - t0} ms")
                        }
                        Log.i(tag, "$name: status $status (${FeatureStatus.AVAILABLE} = available)")
                        if (status == FeatureStatus.AVAILABLE) {
                            //the ML Kit sample warms up before recognising; the probe measured the first call 4.1 s -> 3.0 s
                            val w0 = System.currentTimeMillis()
                            try { c.warmup() } catch (e: Exception) { Log.w(tag, "$name: warmup ${e.javaClass.simpleName}") }
                            l.mode = name; l.rec = c; Log.i(tag, "ready: ${l.locale.toLanguageTag()} $name, warmup ${System.currentTimeMillis() - w0} ms"); return@launch
                        }
                    } catch (e: Exception) {
                        Log.w(tag, "$name: ${e.javaClass.simpleName}: ${e.message}")
                    }
                    c.close()
                }
                l.unusableUntil = System.currentTimeMillis() + RETRY_MS
                Log.w(tag, "no ${l.locale.toLanguageTag()} Gemini speech recognition on this device: the app's own model is used")
            } finally {
                l.preparing.set(false)
            }
        }
    }

    /** one recognition at a time in AICore (a second session on the same client fails); the CPU work of Whisper and
     *  the translator goes on beside it */
    private val lane = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "gemini-asr").apply { isDaemon = true } }

    /**
     * Starts recognising [audio] (16 kHz mono float PCM) at once, beside Whisper still busy with an earlier part
     * (TPU and CPU in parallel: the part waiting in the recognizer queue is already being recognised). Null when
     * not ready (Whisper then recognises it). The future gives null when Whisper should do it.
     */
    @JvmStatic
    fun start(audio: FloatArray): java.util.concurrent.Future<String?>? = start(audio, "ja")

    @JvmStatic
    fun start(audio: FloatArray, lang: String?): java.util.concurrent.Future<String?>? = start(audio, lang, false)

    /** [optional]: only to compare with Parakeet's text (magi.263): Nano translations do not wait for it */
    @JvmStatic
    fun start(audio: FloatArray, lang: String?, optional: Boolean): java.util.concurrent.Future<String?>? {
        val l = LANGS[lang] ?: return null
        //magi.227 (desk check magi.228): the pause first, so that a recogniser closed by the limit is not made again
        //(checkStatus, warmup: AICore calls) during the pause
        if (AiCoreGate.blocked("gemini_asr") != null) return null   //magi.229: power save mode or the limit pause
        //BUG-23: the rest after failures in a row holds for the comparison (AbCompare) too, which does not ask enabled()
        if (resting(l)) { Log.i(TAG, "skipped: ${l.code} resting after failures"); return null }
        if (l.rec == null) { Log.i(TAG, "skipped: ${l.code} not ready, the app's own model is used"); prepare(l.code); return null }
        //magi.178: AICore blocks background use (as for Nano in magi.175): Whisper at once instead of after the error
        if (!nie.translator.rtranslator.tools.AppForeground.isForeground()) { Log.i(TAG, "skipped: app in the background, the app's own model is used"); return null }
        val queued = System.currentTimeMillis()
        if (optional) AiCoreGate.optionalAsrQueued() else AiCoreGate.asrQueued()
        //magi.179: done() runs once whatever happens (finished, failed, or cancelled before it started). The finally
        //inside the job never ran for a part cancelled while it waited in the lane (stop(), a timeout behind a slow
        //part): the gate's count stayed up and every later Nano call waited its 3 s
        val task = object : java.util.concurrent.FutureTask<String?>(java.util.concurrent.Callable { recognize(l, audio, queued) }) {
            override fun done() { if (optional) AiCoreGate.optionalAsrDone() else AiCoreGate.asrDone() }
        }
        return try { lane.execute(task); task } catch (e: java.util.concurrent.RejectedExecutionException) {
            if (optional) AiCoreGate.optionalAsrDone() else AiCoreGate.asrDone(); null
        }
    }

    /** the wait allowed for a started part once the recognizer reaches it (it has run since it arrived) */
    /** where the part's WAV is written (set by prepare(Context)/init) */
    @Volatile private var cacheDir: java.io.File? = null

    /** magi.233: the parts Gemini answered "nothing heard" (by the audio array: the recognizer passes the same one) */
    private val heardNothingParts = java.util.Collections.synchronizedMap(java.util.WeakHashMap<FloatArray, Boolean>())

    /** whether Gemini answered "nothing heard" for [audio] (false when it failed, was skipped or not asked) */
    @JvmStatic
    fun heardNothing(audio: FloatArray?): Boolean = audio != null && heardNothingParts[audio] == true

    @JvmStatic
    fun init(context: Context) { cacheDir = context.cacheDir; appContext = context.applicationContext }

    @Volatile private var appContext: Context? = null

    /** magi.227: setting "geminiAudioPrep" (GeminiAudioPrep): silence around the part and a quiet part raised */
    private fun audioPrep(): Boolean = appContext?.let {
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(it).getBoolean(GeminiAudioPrep.KEY, false)
    } ?: false

    /** 44-byte RIFF header of 16 kHz mono PCM16 */
    private fun wavHeader(dataBytes: Int): ByteArray {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + dataBytes); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(1); b.putInt(16000); b.putInt(32000); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(dataBytes)
        return b.array()
    }

    @JvmStatic
    fun waitMs(audio: FloatArray): Long = audio.size / 16L * 6 / 10 + 1500 + if (audioPrep()) GeminiAudioPrep.EXTRA_WAIT_MS else 0L
    //adversarial review magi.161: the wait in the recognizer, after which Whisper takes the part. It was the part's
    //length + 4 s (a 10 s part could wait 14 s and then still go to Whisper); file input measured 4.6 s for 10.6 s

    private fun recognize(l: Lang, raw: FloatArray, queued: Long): String? {
        if (Thread.currentThread().isInterrupted) return null
        val r = l.rec ?: return null
        //magi.227: a part that waited in line while the limit pause began: Whisper at once, AICore not called
        AiCoreGate.blocked("gemini_asr (in line)")?.let { return null }
        if (resting(l)) { Log.i(TAG, "skipped in line: ${l.code} resting after failures"); return null }
        val prep = audioPrep()
        val audio = if (prep) GeminiAudioPrep.apply(raw) else raw
        val pcm = ByteArray(audio.size * 2)
        for (i in audio.indices) {
            val v = (audio[i].coerceIn(-1f, 1f) * 32767f).toInt()
            pcm[2 * i] = (v and 0xff).toByte(); pcm[2 * i + 1] = (v shr 8 and 0xff).toByte()
        }
        val audioMs = raw.size / 16L
        val t0 = System.currentTimeMillis()
        val text = StringBuilder()
        var error: String? = null
        var errorCause: Throwable? = null   //magi.229: for AICore's error code and retryDelay
        //device magi.150: on the same recording the probe's file input heard 「入浴室」「入浴の介助」 and the stream
        //「ニューヨーク」「会場」; the part is given as a WAV file (AudioSource.fromFile), as the probe did
        //one file per part, deleted after: a part given up on (timeout) may still be read by AICore while the next
        //is written (desk review magi.158)
        val dir = cacheDir ?: run { Log.w(TAG, "no cache folder yet: not recognised"); return null }   //magi.214: said in the log
        val wav = java.io.File(dir, "gemini_asr_${t0}_${audio.size}.wav")
        try {
            java.io.FileOutputStream(wav).use { out -> out.write(wavHeader(pcm.size)); out.write(pcm) }
        } catch (e: java.io.IOException) { Log.w(TAG, "wav: ${e.message}"); return null }
        //magi.179: the lane stops soon after the recognizer has given the part to Whisper (it went on for the part's
        //length + 4 s, and the parts behind it waited)
        val laneBudgetMs = minOf(audioMs + EXTRA_WAIT_MS, waitMs(audio) + 500L)
        var interrupted = false
        val ended = try { runBlocking {
            withTimeoutOrNull(laneBudgetMs) {
                var stop = false
                try {
                    AudioSource.fromFile(wav).use { source ->
                        r.startRecognition(speechRecognizerRequest { audioSource = source }).collect { resp ->
                            when (resp) {
                                is SpeechRecognizerResponse.FinalTextResponse -> text.append(resp.text)
                                is SpeechRecognizerResponse.CompletedResponse -> { stop = true; throw kotlinx.coroutines.CancellationException("completed") }
                                is SpeechRecognizerResponse.ErrorResponse -> {
                                    error = "${resp.e.errorCode} ${resp.e.message}"; errorCause = resp.e; stop = true
                                    throw kotlinx.coroutines.CancellationException("error")
                                }
                                else -> {}
                            }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    if (!stop) throw e
                } catch (e: Exception) {
                    //desk review magi.154: an IOException of fromFile or an AICore error left this function and was
                    //logged only as "ExecutionException" by the recognizer
                    error = "${e.javaClass.simpleName}: ${e.message}"; errorCause = e
                }
                true
            }
        } } catch (_: InterruptedException) {
            interrupted = true   //cancelled by the recognizer (given up on, or stop())
            null
        } finally {
            wav.delete()
        }
        val ms = System.currentTimeMillis() - t0
        val out = text.toString().trim()
        val verdict = when {
            interrupted -> "cancelled"
            ended == null -> "timeout"
            //magi.197: the engine reports silence or noise as an error (ERROR_TYPE_NO_SPEECH_DETECTED); it is an answer.
            //Counted as a failure, two of them in a noisy room (device log 12-08 08:33:58) left Whisper alone for 60 s,
            //which then transcribed train and TV sound
            error != null && error.contains("NO_SPEECH_DETECTED") && out.isEmpty() -> "nothing heard"
            error != null -> "error $error"
            out.isEmpty() -> "nothing heard"
            else -> "ok"
        }
        //magi.179: 2 real failures in a row: Whisper alone for 60 s. A cancel counts only when the recognizer gave up
        //because it was too slow (not stop()); "nothing heard" is an answer, not a failure
        //magi.229: a limit (runtime limit, battery quota, BUSY with a retryDelay) starts the shared pause right here
        val limit = error != null && AiCoreGate.reportError("gemini_asr[${l.code}]", errorCause, error)
        val realFailure = !limit && (verdict == "timeout" || verdict.startsWith("error") || (interrupted && ms >= waitMs(raw) - 500L))
        if (verdict == "nothing heard") heardNothingParts[raw] = true
        if (verdict == "ok" || verdict == "nothing heard") {
            l.failStreak = 0
            AiCoreGate.answeredAsr()
        } else if (limit) {
            //magi.227: the runtime limit is not a failure of this recogniser: the shared pause, 30 s first (it was
            //2 errors in a row and 60 s of Whisper alone; device 12-09 02:35 and 20:50)
            //desk check magi.228: the error says "Speech recognition engine is closed": in every device log no call on
            //the same recogniser succeeded after it (12-09 20:50-20:51, 18:16-18:17, 02:35, 16:15), so the closed
            //client may be why, not the limit lasting. It is closed and made again after the pause (start() finds
            //no recogniser and prepares one; that part goes to Whisper)
            if (l.rec === r) {
                l.rec = null
                try { r.close() } catch (e: Exception) { Log.w(TAG, "close: ${e.javaClass.simpleName}") }
                Log.w(TAG, "${l.code}: recogniser closed by AICore: made again after the pause")
            }
        } else if (realFailure && ++l.failStreak >= 2) {
            l.unusableUntil = System.currentTimeMillis() + 60_000L
            Log.w(TAG, "${l.code}: ${l.failStreak} failures in a row (last: $verdict): the app's own model alone for 60 s")
        }
        Log.i(TAG, "$verdict in $ms ms after ${t0 - queued} ms in line (${l.code} ${l.mode}, audio $audioMs ms${if (prep) ", prepared" else ""}): " + PrivacyLog.text(out))
        Log.i("metrics", "asr engine=gemini lang=${l.code} audio_ms=$audioMs ms=$ms wait_ms=${t0 - queued} rtf=${if (audioMs == 0L) 0.0 else Math.round(ms * 100.0 / audioMs) / 100.0} verdict=${verdict.substringBefore(' ')}")
        //magi.426 (BUG-13): only answers count in the speed averages (an instant error pulled Gemini's average down)
        if (verdict == "ok") Log.i("metrics", nie.translator.rtranslator.voice_translation.neural_networks.translation.SpeedVsNano.asr(l.code, "gemini", ms, audioMs))   //magi.320
        return if (verdict == "ok") out else null
    }
}
