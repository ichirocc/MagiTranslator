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
 *  3. (streaming) the same file written in real time through a pipe: when partials/finals arrive, see streamTest;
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
            val oneShot = if (error == null) "file ${ms} ms" else "file error: $error"
            return "advanced AVAILABLE, $oneShot; stream: " + streamTest(context, rec, uri)
        } finally {
            rec.close()
        }
    }

    /**
     * Streaming test: the same file decoded to 16 kHz mono PCM16 and written through a pipe (AudioSource STREAMING) in
     * 100 ms chunks at real-time pace, as a microphone would. Every partial and final is logged with the audio position
     * written so far, so the log shows how early text appears while "speaking" and how long the final takes after the
     * audio ends (the wait a user would feel).
     */
    private suspend fun streamTest(context: Context, rec: SpeechRecognizer, uri: android.net.Uri): String {
        val pcm = try { decodePcm16k(context, uri) } catch (e: Exception) { Log.w(TAG, "stream: decode failed", e); return "decode failed ${e.message}" }
        val audioMs = pcm.size / 32L
        Log.i(TAG, "stream: ${audioMs} ms of audio, writing in real time")
        val pipe = android.os.ParcelFileDescriptor.createPipe()
        val written = java.util.concurrent.atomic.AtomicLong(0)
        var endMs = -1L
        var t0 = 0L
        var partials = 0
        var firstPartialMs = -1L
        var firstFinalMs = -1L
        var lastFinalMs = -1L
        var error: String? = null
        val finals = StringBuilder()
        val ended = withTimeoutOrNull(RECOGNITION_TIMEOUT_MS) { kotlinx.coroutines.coroutineScope {
            t0 = System.currentTimeMillis()
            val writer = launch(Dispatchers.IO) {
                android.os.ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                    var off = 0
                    while (off < pcm.size) {
                        val n = minOf(3200, pcm.size - off)
                        out.write(pcm, off, n); out.flush()
                        off += n
                        written.set(off / 32L)
                        val due = t0 + off / 32L
                        val wait = due - System.currentTimeMillis()
                        if (wait > 0) kotlinx.coroutines.delay(wait)
                    }
                }
                endMs = System.currentTimeMillis() - t0
                Log.i(TAG, "stream: audio end written at ${endMs} ms")
            }
            AudioSource.fromPfd(pipe[0], AudioSource.Mode.STREAMING).use { source ->
                rec.startRecognition(speechRecognizerRequest { audioSource = source }).collect { r ->
                    val now = System.currentTimeMillis() - t0
                    when (r) {
                        is SpeechRecognizerResponse.PartialTextResponse -> {
                            if (partials++ == 0) firstPartialMs = now
                            Log.i(TAG, "stream partial at ${now} ms (audio ${written.get()} ms): " + PrivacyLog.text(r.text))
                        }
                        is SpeechRecognizerResponse.FinalTextResponse -> {
                            if (firstFinalMs < 0) firstFinalMs = now
                            lastFinalMs = now
                            finals.append(r.text)
                            Log.i(TAG, "stream final at ${now} ms (audio ${written.get()} ms, ${if (endMs < 0) "before" else "after"} audio end): " + PrivacyLog.text(r.text))
                        }
                        is SpeechRecognizerResponse.CompletedResponse -> Log.i(TAG, "stream completed at ${now} ms")
                        is SpeechRecognizerResponse.ErrorResponse -> { error = "${r.e.errorCode} ${r.e.message}"; Log.w(TAG, "stream error at ${now} ms: $error") }
                        else -> {}
                    }
                }
            }
            writer.join()
            true
        } }
        if (ended == null) error = "no end after ${RECOGNITION_TIMEOUT_MS / 1000} s"
        val wait = if (endMs >= 0 && lastFinalMs >= 0) lastFinalMs - endMs else -1L
        Log.i(TAG, "stream summary: audio ${audioMs} ms, firstPartial ${firstPartialMs} ms, partials $partials, " +
                "firstFinal ${firstFinalMs} ms, lastFinal ${lastFinalMs} ms, wait after audio end ${wait} ms, " +
                "final ${finals.length} chars${if (error != null) ", error $error" else ""}")
        Log.i(TAG, "stream result: " + PrivacyLog.text(finals.toString()))
        return if (error == null) "wait ${wait} ms after end, first partial ${firstPartialMs} ms" else "error $error"
    }

    /** decodes the file to 16 kHz mono little-endian PCM16 (downmix and linear resampling when needed) */
    private fun decodePcm16k(context: Context, uri: android.net.Uri): ByteArray {
        val ex = android.media.MediaExtractor()
        ex.setDataSource(context, uri, null)
        val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        val codec = android.media.MediaCodec.createDecoderByType(fmt.getString(android.media.MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0); codec.start()
        var rate = fmt.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
        val mono = java.io.ByteArrayOutputStream()
        val info = android.media.MediaCodec.BufferInfo()
        var inDone = false
        try {
            while (true) {
                if (!inDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = codec.outputFormat.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
                    ch = codec.outputFormat.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
                } else if (o >= 0) {
                    val b = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    b.position(info.offset); b.limit(info.offset + info.size)
                    val sb = b.asShortBuffer()
                    while (sb.remaining() >= ch) {
                        var sum = 0
                        repeat(ch) { sum += sb.get() }
                        val v = sum / ch
                        mono.write(v and 0xff); mono.write((v shr 8) and 0xff)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally { codec.stop(); codec.release(); ex.release() }
        val src = mono.toByteArray()
        Log.i(TAG, "stream: decoded ${src.size / 2} samples at $rate Hz, $ch ch")
        if (rate == 16000) return src
        val inN = src.size / 2
        val outN = (inN.toLong() * 16000 / rate).toInt()
        val out = ByteArray(outN * 2)
        for (k in 0 until outN) {
            val pos = k.toDouble() * rate / 16000
            val a = pos.toInt().coerceAtMost(inN - 1); val c = (a + 1).coerceAtMost(inN - 1)
            val sa = (src[2 * a].toInt() and 0xff) or (src[2 * a + 1].toInt() shl 8)
            val sc = (src[2 * c].toInt() and 0xff) or (src[2 * c + 1].toInt() shl 8)
            val v = (sa + (sc - sa) * (pos - a)).toInt()
            out[2 * k] = v.toByte(); out[2 * k + 1] = (v shr 8).toByte()
        }
        return out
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
