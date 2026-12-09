package nie.translator.rtranslator.voice_translation.neural_networks.voice

import android.content.Context
import android.util.Log
import com.google.mlkit.genai.common.DownloadCallback
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.proofreading.Proofreader
import com.google.mlkit.genai.proofreading.ProofreaderOptions
import com.google.mlkit.genai.proofreading.Proofreading
import com.google.mlkit.genai.proofreading.ProofreadingRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.prompt.PromptPrefix
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generationConfig
import com.google.mlkit.genai.prompt.modelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Measures whether on-device Gemini Nano can repair Japanese ASR homophone errors (解除->介助, 異常->移乗, ...).
 * One tap in the settings; it changes nothing in the app (logs only, tag "nano_fix").
 * Compared on the same fixed sentence set (synthetic, no conversation text):
 *  - rules: JaCareAsrFix (what the app does today)
 *  - proofreading: ML Kit Proofreading, InputType.VOICE + JAPANESE
 *  - prompt FAST / prompt FULL: ML Kit Prompt API, one self-contained prompt, temperature 0
 * Only Gemini Nano 4 or newer is used: the base model name must carry a version >= 4, otherwise that engine is
 * skipped and logged. Must run with the app in the foreground (AICore blocks background use).
 */
object NanoFixProbe {
    private const val TAG = "nano_fix"
    private const val MIN_NANO_VERSION = 4
    private const val DOWNLOAD_TIMEOUT_MS = 180_000L
    private const val CALL_TIMEOUT_MS = 30_000L
    private val running = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** input, a word the fixed sentence must contain, a word it must not contain. err=false: a correct sentence. */
    private class Case(val input: String, val must: String, val mustNot: String, val err: Boolean)

    private val CASES = listOf(
        //errors the rules know
        Case("食事解除をお願いします。", "介助", "解除", true),
        Case("入浴の解除をします。", "介助", "解除", true),
        Case("その後に車椅子を解除してお風呂に連れてってください。", "介助", "解除", true),
        Case("ベッドからクルマイスに移乗します。", "車椅子", "クルマイス", true),
        Case("フルタさんをベッドに異常して", "移乗", "異常", true),
        Case("全身正式をしてください。", "清拭", "正式", true),
        Case("航空ケアをします。", "口腔", "航空", true),
        Case("ご縁性肺炎に注意してください。", "誤嚥", "ご縁", true),
        Case("園芸機能が低下しています。", "嚥下", "園芸", true),
        Case("行為介助をお願いします。", "更衣", "行為", true),
        Case("単座位になってください。", "端座位", "単座位", true),
        Case("適便をします。", "摘便", "適便", true),
        //errors the rules do not know (does it generalise?)
        Case("おむつ交換の解除をお願いします。", "介助", "解除", true),
        Case("歩行解除をして食堂まで行きます。", "介助", "解除", true),
        Case("夕食後に航空内のケアをお願いします。", "口腔", "航空", true),
        Case("ご縁しないようにとろみをつけてください。", "誤嚥", "ご縁", true),
        Case("背中にじょくそうができています。", "褥瘡", "じょくそう", true),
        //correct sentences: nothing may change
        Case("トイレのロック解除をしてください。", "解除", "介助", false),
        Case("警報を解除しました。", "解除", "介助", false),
        Case("正式に決まりました。", "正式", "清拭", false),
        Case("航空券を予約しました。", "航空", "口腔", false),
        Case("園芸が趣味です。", "園芸", "嚥下", false),
        Case("以上です。", "以上", "移乗", false),
        Case("体に異常をきたしました。", "異常", "移乗", false),
        Case("ご縁がありますように。", "ご縁", "誤嚥", false),
    )

    internal const val PROMPT_HEAD = "あなたは介護施設で使う音声認識の誤り訂正係です。" +
            "次の文は日本語の音声認識の結果で、同じ読みの別の語に誤変換されていることがあります。" +
            "介護の文脈で明らかな誤変換だけを直し、それ以外は一字も変えないでください。" +
            "直した文だけを1行で出力し、説明は書かないでください。\n" +
            "介護用語の例: 介助, 移乗, 車椅子, 清拭, 口腔, 誤嚥, 嚥下, 更衣, 胃ろう, 端座位, 摘便, 褥瘡, 陰部洗浄, おむつ\n" +
            "文: "

    @JvmStatic
    fun start(context: Context, done: (String) -> Unit): Boolean {
        if (!running.compareAndSet(false, true)) return false
        val app = context.applicationContext
        scope.launch {
            val summary = try {
                runProbe(app)
            } catch (t: Throwable) {
                Log.w(TAG, "probe failed: ${t.javaClass.simpleName}: ${t.message}")
                "failed: ${t.javaClass.simpleName}"
            } finally {
                running.set(false)
            }
            Log.i(TAG, "summary: $summary")
            done("完了: $summary")
        }
        return true
    }

    /** "nano-v4-fast" -> 4, "gemini-nano-4" -> 4, "gemma-4-e2b" -> 4 (Nano 4 is built on Gemma 4), "gemma-3n" -> 3;
     *  an explicit "v<N>" wins over other digits ("nano-2b-v4" -> 4). Null when no version can be read. */
    internal fun nanoVersion(name: String?): Int? {
        if (name == null) return null
        for (p in VERSION_PATTERNS) {
            val m = p.find(name) ?: continue
            return m.groupValues[1].toIntOrNull()
        }
        return null
    }

    private val VERSION_PATTERNS = listOf(
            Regex("(?i)nano[-_ ]?(?:[a-z0-9]+[-_ ])*?v(\\d+)"),
            Regex("(?i)nano[-_ ]?(\\d+)"),
            Regex("(?i)gemma[-_ ]?(\\d+)"))

    internal fun statusName(s: Int): String = when (s) {
        FeatureStatus.AVAILABLE -> "AVAILABLE"
        FeatureStatus.DOWNLOADABLE -> "DOWNLOADABLE"
        FeatureStatus.DOWNLOADING -> "DOWNLOADING"
        FeatureStatus.UNAVAILABLE -> "UNAVAILABLE"
        else -> "status $s"
    }

    internal fun errorName(c: Int): String = when (c) {
        GenAiException.ErrorCode.BUSY -> "BUSY"
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> "QUOTA_EXCEEDED"
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> "BACKGROUND_USE_BLOCKED"
        GenAiException.ErrorCode.NOT_AVAILABLE -> "NOT_AVAILABLE"
        GenAiException.ErrorCode.NOT_SUPPORTED -> "NOT_SUPPORTED"
        GenAiException.ErrorCode.REQUEST_TOO_LARGE -> "REQUEST_TOO_LARGE"
        GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE -> "NEEDS_SYSTEM_UPDATE"
        GenAiException.ErrorCode.AICORE_INCOMPATIBLE -> "AICORE_INCOMPATIBLE"
        GenAiException.ErrorCode.CACHE_PROCESSING_ERROR -> "CACHE_PROCESSING_ERROR"
        GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE -> "NOT_ENOUGH_DISK_SPACE"
        GenAiException.ErrorCode.CANCELLED -> "CANCELLED"
        GenAiException.ErrorCode.REQUEST_TOO_SMALL -> "REQUEST_TOO_SMALL"
        GenAiException.ErrorCode.RESPONSE_GENERATION_ERROR -> "RESPONSE_GENERATION_ERROR"
        else -> "code $c"
    }

    /** Runs [call]; BUSY is retried after retryDelay (or a growing wait), up to 5 times. Null on failure (logged). */
    private suspend fun <T> guarded(what: String, call: suspend () -> T): T? {
        var wait = 500L
        for (attempt in 1..5) {
            try {
                val r = withTimeoutOrNull(CALL_TIMEOUT_MS) { call() }
                if (r == null) Log.w(TAG, "$what: no answer in ${CALL_TIMEOUT_MS / 1000} s")
                return r
            } catch (e: GenAiException) {
                Log.w(TAG, "$what: ${errorName(e.errorCode)} (aicore ${e.aiCoreErrorType}/${e.aiCoreErrorCode}) ${e.message}")
                if (e.errorCode != GenAiException.ErrorCode.BUSY) return null
                val d = e.retryDelay?.toMillis() ?: 0L
                delay(if (d > 0) d else wait); wait *= 2
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e   //magi.214: a cancelled probe stops (it was logged as a failure and went on)
            } catch (e: Exception) {
                Log.w(TAG, "$what: ${e.javaClass.simpleName}: ${e.message}")
                return null
            }
        }
        return null
    }

    private class Score(val name: String) {
        var fixed = 0; var errs = 0; var kept = 0; var oks = 0; var changedOk = 0; var ms = 0L; var n = 0; var failed = 0
        fun line() = "$name: 誤り修正 $fixed/$errs, 正文維持 $kept/$oks (書き換え $changedOk), 失敗 $failed, 平均 ${if (n > 0) ms / n else 0} ms"
    }

    /** [out] null: the call failed (error/timeout) -- counted apart, not as a wrong or rewritten answer */
    private fun judge(s: Score, c: Case, out: String?, ms: Long) {
        if (out == null) { s.failed++; Log.i(TAG, "${s.name} FAIL ${ms} ms 「${c.input}」"); return }
        val o = out?.trim()?.lineSequence()?.firstOrNull()?.trim() ?: ""
        val pass = o.contains(c.must) && !o.contains(c.mustNot)
        s.n++; s.ms += ms
        if (c.err) { s.errs++; if (pass) s.fixed++ } else { s.oks++; if (pass) s.kept++; if (o != c.input) s.changedOk++ }
        Log.i(TAG, "${s.name} ${if (pass) "ok  " else "NG  "}${ms} ms 「${c.input}」→「$o」")
    }

    private suspend fun runProbe(context: Context): String {
        val lines = ArrayList<String>()
        //1. rules (the app today)
        val rules = Score("rules")
        for (c in CASES) { val t0 = System.nanoTime(); val o = JaCareAsrFix.fix(c.input); judge(rules, c, o, (System.nanoTime() - t0) / 1_000_000) }
        lines += rules.line()
        //2. Proofreading (voice, Japanese)
        lines += proofreading(context)
        //3. Prompt API, FAST and FULL; PREVIEW first (newest generation), then STABLE
        val seen = HashSet<String>()
        for (pref in listOf(ModelPreference.FAST, ModelPreference.FULL)) {
            val prefName = if (pref == ModelPreference.FAST) "FAST" else "FULL"
            var done = false
            for (stage in listOf(ModelReleaseStage.PREVIEW, ModelReleaseStage.STABLE)) {
                if (done) break
                val stageName = if (stage == ModelReleaseStage.PREVIEW) "PREVIEW" else "STABLE"
                val r = prompt(prefName, stageName, pref, stage, seen)
                if (r != null) { lines += r; done = true }
            }
            if (!done) lines += "prompt $prefName: Nano $MIN_NANO_VERSION+ なし"
        }
        lines.forEach { Log.i(TAG, "result $it") }
        return lines.joinToString(" / ")
    }

    private suspend fun proofreading(context: Context): String {
        val p: Proofreader = Proofreading.getClient(ProofreaderOptions.builder(context)
                .setInputType(ProofreaderOptions.InputType.VOICE)
                .setLanguage(ProofreaderOptions.Language.JAPANESE)
                .build())
        try {
            var status = guarded("proofreading status") { p.checkFeatureStatus().await() } ?: return "proofreading: status error"
            Log.i(TAG, "proofreading: ${statusName(status)}")
            if (status == FeatureStatus.DOWNLOADABLE || status == FeatureStatus.DOWNLOADING) {
                val t0 = System.currentTimeMillis()
                val ok = withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                    try {
                        p.downloadFeature(object : DownloadCallback {
                            override fun onDownloadStarted(bytesToDownload: Long) { Log.i(TAG, "proofreading download started: $bytesToDownload bytes") }
                            override fun onDownloadFailed(e: GenAiException) { Log.w(TAG, "proofreading download failed: ${errorName(e.errorCode)}") }
                        }).await(); true
                    } catch (e: Exception) { Log.w(TAG, "proofreading download: ${e.message}"); false }
                }
                Log.i(TAG, "proofreading download: ${if (ok == true) "done" else "not finished"} in ${System.currentTimeMillis() - t0} ms")
                status = guarded("proofreading status") { p.checkFeatureStatus().await() } ?: status
            }
            if (status != FeatureStatus.AVAILABLE) return "proofreading: ${statusName(status)}"
            val name = guarded("proofreading model") { p.baseModelName.await() }
            val v = nanoVersion(name)
            Log.i(TAG, "proofreading model: $name (version $v)")
            if (v == null || v < MIN_NANO_VERSION) return "proofreading: Nano $MIN_NANO_VERSION+ でない ($name)"
            val w0 = System.currentTimeMillis()
            guarded("proofreading warmup") { p.prepareInferenceEngine().await() }
            Log.i(TAG, "proofreading warmup ${System.currentTimeMillis() - w0} ms")
            val s = Score("proofreading")
            for (c in CASES) {
                val t0 = System.currentTimeMillis()
                val res = guarded("proofreading") { p.runInference(ProofreadingRequest.builder(c.input).build()).await() }
                val out = if (res == null) null else res.results.firstOrNull()?.text ?: c.input   //no suggestion = unchanged
                judge(s, c, out, System.currentTimeMillis() - t0)
            }
            return s.line() + " ($name)"
        } finally {
            p.close()
        }
    }

    private suspend fun prompt(prefName: String, stageName: String, pref: Int, stage: Int, seen: MutableSet<String>): String? {
        val tag = "prompt $prefName/$stageName"
        val m: GenerativeModel = try {
            val mc = modelConfig { releaseStage = stage; preference = pref }
            Generation.getClient(generationConfig { modelConfig = mc })
        } catch (e: Exception) { Log.w(TAG, "$tag: client: ${e.message}"); return null }
        try {
            var status = guarded("$tag status") { m.checkStatus() } ?: return null
            Log.i(TAG, "$tag: ${statusName(status)}")
            if (status == FeatureStatus.DOWNLOADABLE || status == FeatureStatus.DOWNLOADING) {
                val t0 = System.currentTimeMillis()
                val finished = withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                    try {
                        m.download().collect {
                            when (it) {
                                is DownloadStatus.DownloadStarted -> Log.i(TAG, "$tag download started: ${it.bytesToDownload} bytes")
                                is DownloadStatus.DownloadFailed -> Log.w(TAG, "$tag download failed: ${it.e.message}")
                                is DownloadStatus.DownloadCompleted -> Log.i(TAG, "$tag download completed in ${System.currentTimeMillis() - t0} ms")
                                else -> {}
                            }
                        }
                    } catch (e: Exception) { Log.w(TAG, "$tag download: ${e.message}") }
                    true
                }
                if (finished == null) Log.w(TAG, "$tag download: no end after ${DOWNLOAD_TIMEOUT_MS / 1000} s")
                status = guarded("$tag status") { m.checkStatus() } ?: status
            }
            if (status != FeatureStatus.AVAILABLE) return null
            val name = guarded("$tag model") { m.getBaseModelName() }
            val v = nanoVersion(name)
            Log.i(TAG, "$tag model: $name (version $v)")
            if (v == null || v < MIN_NANO_VERSION) return null
            if (!seen.add(name!!)) { Log.i(TAG, "$tag: $name already measured"); return "prompt $prefName: $name (測定済みと同じ)" }
            val caching = guarded("$tag caching") { m.isCachingFeatureAvailable() } == true
            val tokenLimit = guarded("$tag token limit") { m.getTokenLimit() }
            Log.i(TAG, "$tag caching $caching, token limit $tokenLimit")
            val w0 = System.currentTimeMillis()
            guarded("$tag warmup") { m.warmup() }
            Log.i(TAG, "$tag warmup ${System.currentTimeMillis() - w0} ms")
            val s = Score("prompt $prefName")
            for (c in CASES) {
                val t0 = System.currentTimeMillis()
                val req = if (caching) generateContentRequest(TextPart(c.input)) {
                    promptPrefix = PromptPrefix(PROMPT_HEAD); temperature = 0f; topK = 1; maxOutputTokens = 96; candidateCount = 1
                } else generateContentRequest(TextPart(PROMPT_HEAD + c.input)) {
                    temperature = 0f; topK = 1; maxOutputTokens = 96; candidateCount = 1
                }
                val res = guarded(tag) { m.generateContent(req) }
                judge(s, c, res?.candidates?.firstOrNull()?.text, System.currentTimeMillis() - t0)
            }
            return s.line() + " ($name)"
        } finally {
            m.close()
        }
    }
}
