package nie.translator.rtranslator.voice_translation.neural_networks.voice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import nie.translator.rtranslator.tools.PrivacyLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Setting androidJaAsr (magi.169): Japanese parts recognised by Android's own speech recognition, the part given as
 * 16 kHz PCM16 through a pipe (EXTRA_AUDIO_SOURCE), the registered names and care words as biasing strings. It takes
 * the place of Gemini (and is compared with Whisper in the compare mode); Whisper recognises the part when it fails,
 * is late or hears nothing. One part at a time (one recognizer, main thread).
 *
 * magi.183: on the device only. It used the default recognizer (the Google app's, online): error 2 (network) without
 * a connection, the audio sent to Google, and, as RecognizerIntent.EXTRA_AUDIO_SOURCE says, "if the recognizer does
 * not support this feature, the recognizer will open the mic": the microphone the app's own recording holds, after
 * the speaker had finished -> error 7 (no match) or an empty result on every part (device logs). Now only
 * createOnDeviceSpeechRecognizer, and only once ja-JP is installed on the device (checkRecognitionSupport at start;
 * not installed: triggerModelDownload, and Gemini / Whisper recognise until it is). No account, key or network.
 */
object AndroidJaAsr {
    const val KEY = "androidJaAsr"
    private const val TAG = "android_asr"
    private const val EXTRA_WAIT_MS = 4000L
    private val main = Handler(Looper.getMainLooper())
    private val lane = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "android-asr").apply { isDaemon = true } }
    @Volatile private var unusableUntil = 0L
    //magi.175b: Whisper waited for Android's answer on every part, also while it failed every time (empty, error 7, error 2:
    //167-5030 ms each, device log). Only a start failure or a fatal error switched it off. After FAIL_STREAK failed parts in
    //a row it now rests for PAUSE_MS; one success resets the count. Only the recognizer lane thread touches the count.
    private const val FAIL_STREAK = 3
    private const val PAUSE_MS = 120_000L
    private var failStreak = 0

    /** ja-JP installed for the on-device recognizer (checked by prepare) */
    @Volatile private var ready = false
    private val preparing = java.util.concurrent.atomic.AtomicBoolean(false)
    private const val LANG = "ja-JP"

    @JvmStatic
    fun enabled(context: Context, lang: String): Boolean = lang == "ja"
            && androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean(KEY, false)
            && System.currentTimeMillis() >= unusableUntil
            && ready.also { if (!it) prepare(context) }

    /**
     * Checks that the on-device recognizer has ja-JP installed; asks for the download when it is only supported or
     * pending. Called at start and when the setting is switched on; again at most every 10 min while not ready.
     */
    @JvmStatic
    fun prepare(context: Context) {
        if (ready || System.currentTimeMillis() < unusableUntil || !preparing.compareAndSet(false, true)) return
        val app = context.applicationContext
        main.post {
            var sr: SpeechRecognizer? = null
            fun done(isReady: Boolean, why: String) {
                ready = isReady
                if (!isReady) unusableUntil = System.currentTimeMillis() + 600_000L
                Log.i(TAG, (if (isReady) "ready: " else "not ready (Gemini / Whisper recognise Japanese): ") + why)
                try { sr?.destroy() } catch (_: Exception) {}
                preparing.set(false)
            }
            try {
                if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(app)) { done(false, "no on-device speech recognition on this device"); return@post }
                val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(app); sr = r
                val check = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANG)
                r.checkRecognitionSupport(check, app.mainExecutor, object : RecognitionSupportCallback {
                    override fun onSupportResult(s: RecognitionSupport) {
                        fun ja(l: List<String>) = l.any { it.startsWith("ja") }
                        when {
                            ja(s.installedOnDeviceLanguages) -> done(true, "$LANG installed on the device")
                            ja(s.supportedOnDeviceLanguages) || ja(s.pendingOnDeviceLanguages) -> {
                                Log.i(TAG, "$LANG not installed: asking for the download")
                                r.triggerModelDownload(check, app.mainExecutor, object : ModelDownloadListener {
                                    override fun onProgress(completedPercent: Int) { Log.i(TAG, "download $completedPercent %") }
                                    override fun onSuccess() { done(true, "$LANG downloaded") }
                                    override fun onScheduled() { done(false, "$LANG download scheduled by the system") }
                                    override fun onError(error: Int) { done(false, "$LANG download error $error") }
                                })
                            }
                            else -> done(false, "$LANG not supported by the on-device recognizer")
                        }
                    }
                    override fun onError(error: Int) { done(false, "support check error $error") }
                })
            } catch (e: Exception) {
                done(false, "${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /** how long the recognizer thread waits for the answer: the audio may be read in real time */
    @JvmStatic
    fun waitMs(audio: FloatArray): Long = audio.size / 16L + EXTRA_WAIT_MS

    @JvmStatic
    fun start(context: Context, audio: FloatArray): java.util.concurrent.Future<String?> {
        val app = context.applicationContext
        val queued = System.currentTimeMillis()
        return lane.submit(java.util.concurrent.Callable { recognize(app, audio, queued) })
    }

    private fun pcm16(audio: FloatArray): ByteArray {
        val out = ByteArray(audio.size * 2)
        for (i in audio.indices) {
            val v = (audio[i].coerceIn(-1f, 1f) * 32767f).toInt()
            out[2 * i] = v.toByte(); out[2 * i + 1] = (v shr 8).toByte()
        }
        return out
    }

    private fun recognize(app: Context, audio: FloatArray, queued: Long): String? {
        if (Thread.currentThread().isInterrupted) return null
        val audioMs = audio.size / 16L
        val pipe = ParcelFileDescriptor.createPipe()
        val latch = CountDownLatch(1)
        var text: String? = null
        var verdict = "timeout"
        val t0 = System.currentTimeMillis()
        var sr: SpeechRecognizer? = null
        val words = biasingWords(app)
        main.post {
            try {
                val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(app); sr = r   //magi.183: never the online one
                r.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(p: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(v: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onPartialResults(b: Bundle?) {}
                    override fun onEvent(t: Int, p: Bundle?) {}
                    override fun onError(error: Int) {
                        verdict = "error $error"
                        //no recognition service, language, permission or quota: not again for a while
                        if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                            || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS || error == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS
                            || error == SpeechRecognizer.ERROR_CLIENT) {
                            unusableUntil = System.currentTimeMillis() + 600_000L
                            if (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) ready = false   //checked again by prepare
                            Log.w(TAG, "error $error: not used for 10 min, Gemini or Whisper recognise Japanese")
                        }
                        latch.countDown()
                    }
                    override fun onResults(b: Bundle?) {
                        //magi.214: up to 5 candidates; the first that holds a registered name or care word wins over
                        //the top one (「ベッドに移乗」 as the second candidate behind 「ベッド2上」), else the top one
                        val list = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
                        text = pick(list, words)
                        verdict = if (text.isNullOrEmpty()) "empty" else "ok"
                        latch.countDown()
                    }
                })
                r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANG)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                    putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(words))
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)   //desk review magi.171: 500 ms ended a part at its first pause (rest unheard)
                })
            } catch (e: Exception) {
                verdict = "start failed ${e.javaClass.simpleName}"
                unusableUntil = System.currentTimeMillis() + 600_000L
                Log.w(TAG, "start failed: not used for 10 min")
                latch.countDown()
            }
        }
        val writer = Thread({
            try { ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { it.write(pcm16(audio)) } } catch (_: Exception) {}
        }, "android-asr-pipe").apply { isDaemon = true; start() }
        try {
            latch.await(audioMs + EXTRA_WAIT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            verdict = "cancelled"
        }
        //magi.212: a late answer (main thread) after the wait ran out is not read: text and verdict are written there
        //without ordering against this thread; the latch's count-down is the only point that orders them
        if (latch.count != 0L) { if (verdict != "cancelled") verdict = "timeout"; text = null }
        main.post { try { sr?.destroy() } catch (_: Exception) {} }
        try { pipe[0].close() } catch (_: Exception) {}   //ours; the recognizer has its own copy (parcelled)
        writer.join(500)
        val ms = System.currentTimeMillis() - t0
        Log.i(TAG, "$verdict in $ms ms after ${t0 - queued} ms in line (audio $audioMs ms): " + PrivacyLog.text(text ?: ""))
        Log.i("metrics", "asr engine=android lang=ja audio_ms=$audioMs ms=$ms wait_ms=${t0 - queued} rtf=${if (audioMs == 0L) 0.0 else Math.round(ms * 100.0 / audioMs) / 100.0} verdict=${verdict.substringBefore(' ')}")
        Log.i("metrics", nie.translator.rtranslator.voice_translation.neural_networks.translation.SpeedVsNano.asr("ja", "android", ms, audioMs))   //magi.320
        noteOutcome(verdict)
        return if (verdict == "ok") text else null
    }

    private fun noteOutcome(verdict: String) {
        if (verdict == "ok") { failStreak = 0; return }
        if (verdict == "cancelled") return   //stopped by the app, not a failure of the recognizer
        failStreak++
        if (failStreak >= FAIL_STREAK && System.currentTimeMillis() >= unusableUntil) {
            unusableUntil = System.currentTimeMillis() + PAUSE_MS
            failStreak = FAIL_STREAK - 1   //after the pause one more failure rests it again
            Log.w(TAG, "$FAIL_STREAK failed parts in a row (last: $verdict): not used for ${PAUSE_MS / 1000} s, Whisper recognises Japanese")
        }
    }

    /** the registered names and the built-in care words */
    /** magi.214: the top candidate, unless a later one holds a biasing word the top one lacks */
    @JvmStatic
    fun pick(candidates: List<String>, words: List<String>): String? {
        val top = candidates.firstOrNull() ?: return null
        fun hits(t: String) = words.count { it.length >= 2 && t.contains(it) }
        val topHits = hits(top)
        return candidates.drop(1).firstOrNull { hits(it) > topHits } ?: top
    }

    private fun biasingWords(app: Context): List<String> {
        val setting = NameHints.withDefaults(androidx.preference.PreferenceManager.getDefaultSharedPreferences(app).getString(NameHints.KEY, "")) ?: ""
        val out = LinkedHashSet<String>()
        NameHints.entries(setting).forEach { out.add(NameHints.name(it)) }
        out.addAll(AsrArbiter.CARE_WORDS)
        return out.take(100)
    }
}
