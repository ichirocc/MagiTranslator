package nie.translator.rtranslator.voice_translation.neural_networks.voice

import android.content.Context
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.prompt.PromptPrefix
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.createCachedContextRequest
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generationConfig
import com.google.mlkit.genai.prompt.modelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import nie.translator.rtranslator.tools.PrivacyLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Trial (setting "nanoAsrFix", off by default): the recognised Japanese text, after the app's own rules
 * (JaCareAsrFix, NameHints), is corrected by on-device Gemini Nano 4 or newer before it is translated.
 * Never blocks for long and never makes things worse on failure: until the model is ready, on a timeout, an error,
 * or an answer that does not look like a light correction of the input, the input is used as it is.
 * Every call is logged (tag "nano_asr"): time, and the text before/after through PrivacyLog.
 */
object NanoAsrFix {
    const val KEY = "nanoAsrFix"
    private const val TAG = "nano_asr"
    private const val MIN_NANO_VERSION = 4
    private const val TIMEOUT_MS = 3000L
    /** an answer this much longer/shorter than the input is not a correction (a translation, an explanation...) */
    private const val MAX_LENGTH_CHANGE = 6
    private const val QUOTA_PAUSE_MS = 3_600_000L
    private const val DOWNLOAD_TIMEOUT_MS = 600_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val preparing = AtomicBoolean(false)
    @Volatile private var model: GenerativeModel? = null
    /** explicit AICore cache of the fixed instruction + glossary (ported from googlesamples/mlkit OpenPromptActivity,
     *  Apache-2.0): only the recognised text is processed per call. Null: not supported, the prompt is sent whole */
    @Volatile private var cacheName: String? = null
    /** versioned: a changed instruction gets a new cache, the old one is deleted */
    private const val CACHE_NAME = "magi_asr_fix_v1"
    /** no Nano 4+ found: not asked again until then (it may be downloaded later, e.g. with the probe) */
    @Volatile private var unusableUntil = 0L
    private const val RETRY_MS = 600_000L
    private val unusable get() = System.currentTimeMillis() < unusableUntil
    @Volatile private var pausedUntil = 0L

    @JvmStatic
    fun enabled(context: Context): Boolean =
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean(KEY, false)

    /** Loads a Nano 4+ model in the background (FAST first: latency matters here). Safe to call often. */
    @JvmStatic
    fun prepare() {
        if (model != null || unusable || !preparing.compareAndSet(false, true)) return
        scope.launch {
            try {
                //FAST first (latency), then FULL: a device may offer Nano 4+ in only one of them
                for ((stage, pref) in listOf(ModelReleaseStage.PREVIEW to ModelPreference.FAST, ModelReleaseStage.PREVIEW to ModelPreference.FULL,
                        ModelReleaseStage.STABLE to ModelPreference.FAST, ModelReleaseStage.STABLE to ModelPreference.FULL)) {
                    val mc = modelConfig { releaseStage = stage; preference = pref }
                    //the model runs on the TPU in the AICore process; here the calls only suspend (no CPU taken from
                    //Whisper/Madlad)
                    val m = Generation.getClient(generationConfig { modelConfig = mc })
                    try {
                        var status = m.checkStatus()
                        //desk review magi.143: a model that is only downloadable was never fetched unless the probe ran;
                        //fetched here (bounded), the part goes on uncorrected meanwhile
                        if (status == FeatureStatus.DOWNLOADABLE || status == FeatureStatus.DOWNLOADING) {
                            val d0 = System.currentTimeMillis()
                            Log.i(TAG, "${stageName(stage)}/${prefName(pref)}: downloading the model")
                            val done = withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                                m.download().collect {
                                    if (it is DownloadStatus.DownloadStarted) Log.i(TAG, "download started: ${it.bytesToDownload} bytes")
                                    if (it is DownloadStatus.DownloadFailed) Log.w(TAG, "download failed: ${it.e.message}")
                                }
                                true
                            }
                            status = m.checkStatus()
                            Log.i(TAG, "${stageName(stage)}/${prefName(pref)}: download ${if (done == true) "ended" else "not finished"} in ${System.currentTimeMillis() - d0} ms, status ${NanoFixProbe.statusName(status)}")
                        }
                        val name = if (status == FeatureStatus.AVAILABLE) m.getBaseModelName() else null
                        val v = NanoFixProbe.nanoVersion(name)
                        Log.i(TAG, "${stageName(stage)}/${prefName(pref)}: status ${NanoFixProbe.statusName(status)}, model $name (version $v)")
                        if (status == FeatureStatus.AVAILABLE && v != null && v >= MIN_NANO_VERSION) {
                            val w0 = System.currentTimeMillis()
                            m.warmup()
                            Log.i(TAG, "ready: $name, warmup ${System.currentTimeMillis() - w0} ms")
                            cacheName = createCache(m)
                            model = m
                            return@launch
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "${stageName(stage)}/${prefName(pref)}: ${describe(e)}")
                    }
                    m.close()
                }
                unusableUntil = System.currentTimeMillis() + RETRY_MS
                Log.w(TAG, "no Gemini Nano $MIN_NANO_VERSION+ on this device: correction off (use the probe to download)")
            } finally {
                preparing.set(false)
            }
        }
    }

    private suspend fun createCache(m: GenerativeModel): String? {
        return try {
            if (!m.isCachingFeatureAvailable()) { Log.i(TAG, "cache: not supported, whole prompt each call"); return null }
            val c0 = System.currentTimeMillis()
            for (c in m.caches.list()) if (c.name.startsWith("magi_asr_fix") ) m.caches.delete(c.name)   //old versions too
            val name = m.caches.create(createCachedContextRequest(CACHE_NAME, PromptPrefix(NanoFixProbe.PROMPT_HEAD))).name
            Log.i(TAG, "cache: $name created in ${System.currentTimeMillis() - c0} ms")
            name
        } catch (e: Exception) {
            Log.w(TAG, "cache: ${describe(e)}; whole prompt each call")
            null
        }
    }

    /** the error by name (BUSY, BACKGROUND_USE_BLOCKED...), also when AICore's exception comes wrapped */
    private fun describe(e: Throwable): String {
        val g = generateSequence(e) { it.cause }.take(4).filterIsInstance<GenAiException>().firstOrNull()
        return if (g != null) "${NanoFixProbe.errorName(g.errorCode)} (aicore ${g.aiCoreErrorType}/${g.aiCoreErrorCode}) ${g.message}"
        else "${e.javaClass.simpleName}: ${e.message}"
    }

    private fun stageName(s: Int) = if (s == ModelReleaseStage.PREVIEW) "PREVIEW" else "STABLE"
    private fun prefName(p: Int) = if (p == ModelPreference.FAST) "FAST" else "FULL"

    /** Called on the recognizer's worker thread (blocks up to TIMEOUT_MS). Returns [text] itself when not corrected. */
    @JvmStatic
    fun fix(text: String): String {
        val m = model
        if (m == null) { Log.i(TAG, if (unusable) "skipped: no Nano $MIN_NANO_VERSION+" else "skipped: not ready yet"); prepare(); return text }
        if (System.currentTimeMillis() < pausedUntil) { Log.i(TAG, "skipped: quota pause"); return text }
        if (text.isBlank()) return text
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) { Log.w(TAG, "skipped: called on the main thread"); return text }
        val t0 = System.currentTimeMillis()
        val out: String? = try {
            //the call runs in its own coroutine and only the wait is bounded: if AICore ignores cancellation the
            //recognizer still goes on after TIMEOUT_MS (spiral desk review magi.143)
            //room for the whole sentence (a cut answer would be rejected by the length check anyway)
            val outTokens = (text.length * 2 + 16).coerceAtMost(256)
            val call = scope.async {
                    val cache = cacheName
                    val req = if (cache != null) generateContentRequest(TextPart(text)) {
                        cachedContextName = cache; temperature = 0f; topK = 1; candidateCount = 1; maxOutputTokens = outTokens
                    } else generateContentRequest(TextPart(NanoFixProbe.PROMPT_HEAD + text)) {
                        temperature = 0f; topK = 1; candidateCount = 1; maxOutputTokens = outTokens
                    }
                    m.generateContent(req).candidates.firstOrNull()?.text
            }
            runBlocking { withTimeoutOrNull(TIMEOUT_MS) { call.await() } }.also { if (it == null) call.cancel() }
        } catch (e: GenAiException) {
            //a lost cache (AICore may drop it): later calls send the whole prompt
            if (e.errorCode == GenAiException.ErrorCode.CACHE_PROCESSING_ERROR && cacheName != null) { cacheName = null; Log.w(TAG, "cache dropped") }
            if (e.errorCode == GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED) pausedUntil = System.currentTimeMillis() + QUOTA_PAUSE_MS
            Log.w(TAG, "error after ${System.currentTimeMillis() - t0} ms: ${describe(e)}")
            return text
        } catch (e: Exception) {
            Log.w(TAG, "error after ${System.currentTimeMillis() - t0} ms: ${describe(e)}")
            return text
        }
        val ms = System.currentTimeMillis() - t0
        if (out == null) { Log.w(TAG, "timeout after $ms ms: input kept"); return text }
        val fixed = clean(out)
        val verdict = when {
            fixed.isEmpty() -> "rejected (empty)"
            Math.abs(fixed.length - text.length) > MAX_LENGTH_CHANGE -> "rejected (length ${text.length} -> ${fixed.length})"
            fixed == text -> "same"
            else -> "changed"
        }
        Log.i(TAG, "$verdict in $ms ms (${if (cacheName != null) "cached" else "whole prompt"}, ${text.length} -> ${fixed.length} chars): "
                + "${PrivacyLog.text(text)} -> ${PrivacyLog.text(fixed)}")
        return if (verdict == "changed") fixed else text
    }

    /** first line, without quotes or a "文:" label the model may echo */
    internal fun clean(out: String): String {
        var s = out.trim().lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return ""
        s = s.removePrefix("文:").removePrefix("文：").trim()
        if (s.length >= 2 && (s.first() == '「' && s.last() == '」' || s.first() == '"' && s.last() == '"')) s = s.substring(1, s.length - 1).trim()
        return s
    }
}
