package nie.translator.rtranslator.voice_translation.neural_networks.voice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import nie.translator.rtranslator.tools.PrivacyLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * magi.167: a one-tap probe of Android's own speech recognition (SpeechRecognizer: the Google app's, no account or
 * key of this app), changing nothing in the app's recognition. It logs (tag "android_asr")
 *  1. which recognizers there are and whether ja-JP is supported (online / installed on the device);
 *  2. the newest 5 saved Japanese parts (Download/MagiTranslator/asr_*_ja.m4a) given as audio (EXTRA_AUDIO_SOURCE, 16 kHz
 *     PCM16 through a pipe), by the default recognizer (online allowed) and by the on-device one, both with the registered
 *     names and care words as biasing strings: accepted or the error, the time, first partial, the text.
 * Text goes through PrivacyLog. Online, the audio goes to Google (the Google app's own terms).
 */
object AndroidAsrProbe {
    private const val TAG = "android_asr"
    private const val TIMEOUT_S = 30L
    private const val PARTS = 5

    private fun msOf(verdict: String): Long = verdict.removePrefix("ok ").substringBefore(' ').toLongOrNull() ?: 0L

    /** the newest saved Japanese parts (name, uri), newest first */
    private fun newestParts(app: Context, max: Int): List<Pair<String, android.net.Uri>> {
        val out = ArrayList<Pair<String, android.net.Uri>>()
        app.contentResolver.query(
            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(android.provider.MediaStore.Downloads._ID, android.provider.MediaStore.Downloads.DISPLAY_NAME),
            "${android.provider.MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${android.provider.MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
            arrayOf(android.os.Environment.DIRECTORY_DOWNLOADS + "/MagiTranslator%", "asr_%_ja.m4a"),
            android.provider.MediaStore.Downloads.DATE_ADDED + " DESC"
        )?.use { c ->
            while (c.moveToNext() && out.size < max) {
                out.add(c.getString(1) to android.content.ContentUris.withAppendedId(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)))
            }
        }
        return out
    }
    private val running = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())

    @JvmStatic
    fun start(context: Context, done: (String) -> Unit): Boolean {
        if (!running.compareAndSet(false, true)) return false
        val app = context.applicationContext
        Thread({
            val summary = try { run(app) } catch (t: Throwable) {
                Log.w(TAG, "probe failed: ${t.javaClass.simpleName}: ${t.message}"); "failed: ${t.javaClass.simpleName}"
            } finally { running.set(false) }
            Log.i(TAG, "summary: $summary")
            done("完了: $summary")
        }, "android-asr-probe").start()
        return true
    }

    private fun run(app: Context): String {
        val avail = SpeechRecognizer.isRecognitionAvailable(app)
        val onDevice = SpeechRecognizer.isOnDeviceRecognitionAvailable(app)
        Log.i(TAG, "available: default=$avail onDevice=$onDevice")
        if (avail) support(app, false)
        if (onDevice) support(app, true)
        //desk review magi.167: one part says little about accuracy; the newest few (the ones the log already has
        //Gemini's / Whisper's text for, by file name) are compared
        val parts = newestParts(app, PARTS)
        if (parts.isEmpty()) return "no saved Japanese audio (setting: save recognition audio)"
        var ok1 = 0; var ok2 = 0; var ms1 = 0L; var ms2 = 0L
        for ((name, uri) in parts) {
            val pcm = try { GenAiSpeechProbe.decodePcm16k(app, uri) } catch (e: Exception) { Log.w(TAG, "$name: decode failed"); continue }
            Log.i(TAG, "audio: $name, ${pcm.size / 32} ms")
            if (avail) recognize(app, pcm, false, name).let { if (it.startsWith("ok")) { ok1++; ms1 += msOf(it) } }
            if (onDevice) recognize(app, pcm, true, name).let { if (it.startsWith("ok")) { ok2++; ms2 += msOf(it) } }
        }
        val n = parts.size
        return "default ok $ok1/$n" + (if (ok1 > 0) " avg ${ms1 / ok1} ms" else "") +
                " / on-device ok $ok2/$n" + (if (ok2 > 0) " avg ${ms2 / ok2} ms" else "")
    }

    /** logs whether ja-JP is supported online / installed (Android 13+) */
    private fun support(app: Context, onDevice: Boolean) {
        val latch = CountDownLatch(1)
        val label = if (onDevice) "on-device" else "default"
        main.post {
            val sr = try { create(app, onDevice) } catch (e: Exception) { Log.w(TAG, "$label support: ${e.message}"); latch.countDown(); return@post }
            sr.checkRecognitionSupport(intent(false, null), app.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(s: RecognitionSupport) {
                    fun ja(l: List<String>) = l.filter { it.startsWith("ja") }
                    Log.i(TAG, "$label support ja: installed=${ja(s.installedOnDeviceLanguages)} pending=${ja(s.pendingOnDeviceLanguages)} " +
                            "onDevice=${ja(s.supportedOnDeviceLanguages)} online=${ja(s.onlineLanguages)}")
                    sr.destroy(); latch.countDown()
                }
                override fun onError(error: Int) {
                    Log.i(TAG, "$label support: error $error (${errorName(error)})"); sr.destroy(); latch.countDown()
                }
            })
        }
        latch.await(10, TimeUnit.SECONDS)
    }

    private fun create(app: Context, onDevice: Boolean): SpeechRecognizer =
        if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(app) else SpeechRecognizer.createSpeechRecognizer(app)

    private fun intent(withAudio: Boolean, pipe: ParcelFileDescriptor?, biasing: ArrayList<String>? = null) =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            if (biasing != null && biasing.isNotEmpty()) putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, biasing)
            if (withAudio && pipe != null) {
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                //the end of the audio is the end of speech: no waiting for silence after it
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)   //desk review magi.171: 500 ms ended a part at its first pause (rest unheard)
            }
        }

    /** the part as audio through a pipe; the result line ("ok 1234 ms" / "error 5 ...") */
    private fun recognize(app: Context, pcm: ByteArray, onDevice: Boolean, name: String): String {
        val label = if (onDevice) "on-device" else "default"
        val pipe = ParcelFileDescriptor.createPipe()
        val latch = CountDownLatch(1)
        var verdict = "timeout"
        val t0 = System.currentTimeMillis()
        var firstPartial = -1L
        var sr: SpeechRecognizer? = null
        //both: the docs promise biasing on-device only; whether the online one uses it is part of the test
        val biasing = ArrayList(biasingWords(app))
        main.post {
            try {
                val r = create(app, onDevice); sr = r
                r.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(p: Bundle?) { Log.i(TAG, "$label ready at ${System.currentTimeMillis() - t0} ms") }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(v: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() { Log.i(TAG, "$label end of speech at ${System.currentTimeMillis() - t0} ms") }
                    override fun onPartialResults(b: Bundle?) {
                        if (firstPartial < 0) firstPartial = System.currentTimeMillis() - t0
                    }
                    override fun onEvent(t: Int, p: Bundle?) {}
                    override fun onError(error: Int) {
                        verdict = "error $error ${errorName(error)} in ${System.currentTimeMillis() - t0} ms"
                        latch.countDown()
                    }
                    override fun onResults(b: Bundle?) {
                        val ms = System.currentTimeMillis() - t0
                        val list = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                        val conf = b?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                        list.forEachIndexed { i, s -> Log.i(TAG, "$label $name result ${i + 1}: ${PrivacyLog.text(s)} (confidence ${conf?.getOrNull(i)})") }
                        verdict = "ok $ms ms, firstPartial $firstPartial ms, ${list.firstOrNull()?.length ?: 0} chars"
                        latch.countDown()
                    }
                })
                r.startListening(intent(true, pipe[0], biasing))
            } catch (e: Exception) {
                verdict = "start failed: ${e.javaClass.simpleName} ${e.message}"; latch.countDown()
            }
        }
        //the whole part at once (it is recorded already), then end of stream
        val writer = Thread({
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { it.write(pcm) }
            } catch (e: Exception) { Log.i(TAG, "$label pipe: ${e.javaClass.simpleName}") }
        }, "android-asr-pipe").apply { start() }
        latch.await(TIMEOUT_S, TimeUnit.SECONDS)
        main.post { try { sr?.destroy() } catch (_: Exception) {} }
        try { pipe[0].close() } catch (_: Exception) {}
        writer.join(1000)
        Log.i(TAG, "$label $name: $verdict (${biasing.size} biasing words)")
        Log.i("metrics", "android_asr mode=$label verdict=${verdict.substringBefore(' ')} audio_ms=${pcm.size / 32}")
        return verdict
    }

    /** the registered names and the built-in care words */
    private fun biasingWords(app: Context): List<String> {
        val setting = NameHints.withDefaults(androidx.preference.PreferenceManager.getDefaultSharedPreferences(app).getString(NameHints.KEY, "")) ?: ""
        val out = LinkedHashSet<String>()
        NameHints.entries(setting).forEach { out.add(NameHints.name(it)) }
        out.addAll(AsrArbiter.CARE_WORDS)
        return out.take(100)
    }

    private fun errorName(e: Int): String = when (e) {
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "NETWORK_TIMEOUT"
        SpeechRecognizer.ERROR_NETWORK -> "NETWORK"
        SpeechRecognizer.ERROR_AUDIO -> "AUDIO"
        SpeechRecognizer.ERROR_SERVER -> "SERVER"
        SpeechRecognizer.ERROR_CLIENT -> "CLIENT"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "SPEECH_TIMEOUT"
        SpeechRecognizer.ERROR_NO_MATCH -> "NO_MATCH"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "BUSY"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "PERMISSIONS"
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "TOO_MANY_REQUESTS"
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "SERVER_DISCONNECTED"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "LANGUAGE_NOT_SUPPORTED"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "LANGUAGE_UNAVAILABLE"
        SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> "CANNOT_CHECK_SUPPORT"
        SpeechRecognizer.ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS -> "CANNOT_LISTEN_TO_DOWNLOAD_EVENTS"
        else -> "?"
    }
}
