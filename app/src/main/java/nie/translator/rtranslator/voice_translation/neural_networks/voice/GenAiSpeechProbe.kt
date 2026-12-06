package nie.translator.rtranslator.voice_translation.neural_networks.voice

import android.content.ContentUris
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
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
import kotlinx.coroutines.withTimeoutOrNull
import nie.translator.rtranslator.tools.PrivacyLog
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gate 0 of the Japanese ML Kit GenAI speech recognition evaluation (spec v6.2): a one-tap probe from the settings
 * screen, changing nothing in the app's own recognition. It logs (tag "genai_probe")
 *  1. the feature status of ja-JP in the advanced (Gemini Nano) and basic modes, downloading the advanced model when
 *     it is only downloadable;
 *  2. whether a recorded file is accepted (AudioSource.fromUri, ONE_SHOT): the newest Japanese part this app saved
 *     (Download/MagiTranslator/asr_*_ja.m4a, setting "save recognition audio") is recognised and the time is logged.
 * Text goes through PrivacyLog (only with the setting "write the conversation text in the log").
 */
object GenAiSpeechProbe {
    private const val TAG = "genai_probe"
    private const val DOWNLOAD_TIMEOUT_MS = 180_000L
    private const val RECOGNITION_TIMEOUT_MS = 120_000L
    private val running = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Starts the probe; false when one is already running. [done] gets a one-line summary (any thread). */
    @JvmStatic
    fun start(context: Context, done: (String) -> Unit): Boolean {
        if (!running.compareAndSet(false, true)) return false
        val app = context.applicationContext
        scope.launch {
            val summary = try {
                run(app)
            } catch (t: Throwable) {
                Log.w(TAG, "probe failed: ${t.javaClass.simpleName}: ${t.message}")
                "failed: ${t.javaClass.simpleName}"
            } finally {
                running.set(false)
            }
            Log.i(TAG, "summary: $summary")
            done(summary)
        }
        return true
    }

    private fun statusName(s: Int): String = when (s) {
        FeatureStatus.AVAILABLE -> "AVAILABLE"
        FeatureStatus.DOWNLOADABLE -> "DOWNLOADABLE"
        FeatureStatus.DOWNLOADING -> "DOWNLOADING"
        FeatureStatus.UNAVAILABLE -> "UNAVAILABLE"
        else -> "status $s"
    }

    private fun client(mode: Int): SpeechRecognizer = SpeechRecognition.getClient(speechRecognizerOptions {
        locale = Locale.JAPAN
        preferredMode = mode
    })

    private suspend fun run(context: Context): String {
        val basic = client(SpeechRecognizerOptions.Mode.MODE_BASIC)
        val basicStatus = try { statusName(basic.checkStatus()) } finally { basic.close() }
        Log.i(TAG, "ja-JP basic: $basicStatus")

        val rec = client(SpeechRecognizerOptions.Mode.MODE_ADVANCED)
        try {
            var status = rec.checkStatus()
            Log.i(TAG, "ja-JP advanced: ${statusName(status)}")
            if (status == FeatureStatus.DOWNLOADABLE || status == FeatureStatus.DOWNLOADING) {
                val t0 = System.currentTimeMillis()
                //bounded: on the device (magi.134) the download started and then reported nothing more, and the
                //probe stayed "running" until the app was restarted
                var lastLog = 0L
                val finished = withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                    rec.download().collect {
                        when (it) {
                            is DownloadStatus.DownloadStarted -> Log.i(TAG, "download started: ${it.bytesToDownload} bytes")
                            is DownloadStatus.DownloadProgress -> {
                                val now = System.currentTimeMillis()
                                if (now - lastLog >= 5000) { lastLog = now; Log.i(TAG, "download progress: ${it.totalBytesDownloaded} bytes") }
                            }
                            is DownloadStatus.DownloadFailed -> Log.w(TAG, "download failed: ${it.e.message}")
                            is DownloadStatus.DownloadCompleted -> Log.i(TAG, "download completed in ${System.currentTimeMillis() - t0} ms")
                            else -> Log.i(TAG, "download: ${it.javaClass.simpleName}")
                        }
                    }
                    true
                }
                if (finished == null) Log.w(TAG, "download: no end after ${DOWNLOAD_TIMEOUT_MS / 1000} s (it may go on in AICore; tap again later)")
                status = rec.checkStatus()
                Log.i(TAG, "ja-JP advanced after download: ${statusName(status)}")
            }
            if (status != FeatureStatus.AVAILABLE) return "advanced ${statusName(status)}, basic $basicStatus"

            val uri = newestJapanesePart(context)
                ?: return "advanced AVAILABLE, basic $basicStatus; no saved Japanese audio (turn on saving recognition audio)"
            val t0 = System.currentTimeMillis()
            var partials = 0
            var firstPartialMs = -1L
            val finals = StringBuilder()
            var error: String? = null
            val ended = withTimeoutOrNull(RECOGNITION_TIMEOUT_MS) { AudioSource.fromUri(context, uri).use { source ->
                rec.startRecognition(speechRecognizerRequest { audioSource = source }).collect { r ->
                    when (r) {
                        is SpeechRecognizerResponse.PartialTextResponse -> {
                            if (partials++ == 0) firstPartialMs = System.currentTimeMillis() - t0
                        }
                        is SpeechRecognizerResponse.FinalTextResponse -> finals.append(r.text)
                        is SpeechRecognizerResponse.ErrorResponse -> error = "${r.e.errorCode} ${r.e.message}"
                        else -> {}
                    }
                }
            }; true }
            if (ended == null) error = "no end after ${RECOGNITION_TIMEOUT_MS / 1000} s"
            val ms = System.currentTimeMillis() - t0
            Log.i(TAG, "file input: ${if (error == null) "accepted" else "error $error"}; ${ms} ms, " +
                    "partials=$partials firstPartialMs=$firstPartialMs, final ${finals.length} chars")
            Log.i(TAG, "result: " + PrivacyLog.text(finals.toString()))
            return if (error == null) "advanced AVAILABLE, file accepted, ${ms} ms, ${finals.length} chars"
                   else "advanced AVAILABLE, file error: $error"
        } finally {
            rec.close()
        }
    }

    /** the newest asr_*_ja.m4a this app saved in Download/MagiTranslator/ (its own MediaStore entries: no permission) */
    private fun newestJapanesePart(context: Context) = context.contentResolver.query(
        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.Downloads._ID),
        "${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
        arrayOf(Environment.DIRECTORY_DOWNLOADS + "/MagiTranslator%", "asr_%_ja.m4a"),
        MediaStore.Downloads.DATE_ADDED + " DESC"
    )?.use { c ->
        if (c.moveToFirst()) ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)) else null
    }
}
