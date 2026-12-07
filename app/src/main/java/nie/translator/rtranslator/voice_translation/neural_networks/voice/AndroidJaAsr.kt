package nie.translator.rtranslator.voice_translation.neural_networks.voice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import nie.translator.rtranslator.tools.PrivacyLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Setting androidJaAsr (magi.169): Japanese parts recognised by Android's own speech recognition (SpeechRecognizer,
 * the Google app's; online the audio goes to Google under the Google app's terms), the part given as 16 kHz PCM16
 * through a pipe (EXTRA_AUDIO_SOURCE), the registered names and care words as biasing strings. It takes the place
 * of Gemini (and is compared with Whisper in the compare mode); Whisper recognises the part when it fails, is late or
 * hears nothing. One part at a time (one recognizer, main thread).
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

    @JvmStatic
    fun enabled(context: Context, lang: String): Boolean = lang == "ja"
            && androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean(KEY, false)
            && System.currentTimeMillis() >= unusableUntil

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
        main.post {
            try {
                val r = SpeechRecognizer.createSpeechRecognizer(app); sr = r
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
                            Log.w(TAG, "error $error: not used for 10 min, Gemini or Whisper recognise Japanese")
                        }
                        latch.countDown()
                    }
                    override fun onResults(b: Bundle?) {
                        text = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                        verdict = if (text.isNullOrEmpty()) "empty" else "ok"
                        latch.countDown()
                    }
                })
                r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(biasingWords(app)))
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
        main.post { try { sr?.destroy() } catch (_: Exception) {} }
        try { pipe[0].close() } catch (_: Exception) {}
        writer.join(500)
        val ms = System.currentTimeMillis() - t0
        Log.i(TAG, "$verdict in $ms ms after ${t0 - queued} ms in line (audio $audioMs ms): " + PrivacyLog.text(text ?: ""))
        Log.i("metrics", "asr engine=android lang=ja audio_ms=$audioMs ms=$ms wait_ms=${t0 - queued} rtf=${if (audioMs == 0L) 0.0 else Math.round(ms * 100.0 / audioMs) / 100.0} verdict=${verdict.substringBefore(' ')}")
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
    private fun biasingWords(app: Context): List<String> {
        val setting = androidx.preference.PreferenceManager.getDefaultSharedPreferences(app).getString(NameHints.KEY, "") ?: ""
        val out = LinkedHashSet<String>()
        NameHints.entries(setting).forEach { out.add(NameHints.name(it)) }
        out.addAll(AsrArbiter.CARE_WORDS)
        return out.take(100)
    }
}
