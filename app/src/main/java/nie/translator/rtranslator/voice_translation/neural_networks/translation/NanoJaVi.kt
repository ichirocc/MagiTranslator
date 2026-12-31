package nie.translator.rtranslator.voice_translation.neural_networks.translation

import nie.translator.rtranslator.voice_translation.neural_networks.AiCoreGate
import nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoFixProbe
import android.content.Context
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.prompt.TextPart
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
 * magi.163, setting "nanoJaVi" (off by default): Japanese <-> Vietnamese (both ways) is translated by on-device Gemini
 * Nano 4 or newer (Prompt API, AICore) before HY-MT. The answer is used only when it passes NanoViCheck (script,
 * length, numbers, negation); otherwise, until the model is ready, on a timeout or an error, HY-MT translates.
 * Log tag "nano_javi"; one "metrics nano_javi ..." line per call.
 */
object NanoJaVi {
    const val KEY = "nanoJaVi"
    private const val TAG = "nano_javi"
    private const val MIN_NANO_VERSION = 4
    private const val TIMEOUT_MS = 6000L
    private const val QUOTA_PAUSE_MS = 3_600_000L
    private const val DOWNLOAD_TIMEOUT_MS = 600_000L
    private const val RETRY_MS = 600_000L

    internal const val HEAD_JA_VI =
        "あなたは日本の介護施設の通訳です。次の日本語を、ベトナム人の介護職員に伝わる自然で丁寧なベトナム語（声調記号つき）に翻訳してください。" +
        "書かれていることだけを訳し、付け足さないでください。訳文だけを1行で出力し、説明・日本語は出さないでください。\n日本語: "
    internal const val HEAD_VI_JA =
        "あなたは日本の介護施設の通訳です。次のベトナム語（ベトナム人の介護職員または利用者の発話）を、自然で丁寧な日本語に翻訳してください。" +
        "書かれていることだけを訳し、付け足さないでください。訳文だけを1行で出力し、説明・ベトナム語・ローマ字は出さないでください。\nベトナム語: "

    /** the head, then "名前: 古田=Furuta" when registered names are in the sentence, "用語: ..." when words of it are
     *  known to be misread, then the sentence (magi.165) */
    internal fun prompt(text: String, jaVi: Boolean, names: List<NanoViNames.Name>, terms: String = ""): String {
        val head = if (jaVi) HEAD_JA_VI else HEAD_VI_JA
        if (names.isEmpty() && terms.isEmpty()) return head + text
        val label = if (jaVi) "\n日本語: " else "\nベトナム語: "
        val cut = head.lastIndexOf(label)
        val rule = if (names.isEmpty()) "" else if (jaVi) "人名・地名・料理名は「名前」の表記をそのまま使ってください。" else "人名・地名・料理名は「名前」の日本語表記を使ってください。"
        return head.substring(0, cut) + rule + (if (terms.isEmpty()) "" else NanoViTerms.RULE) + "\n" +
            NanoViNames.promptLine(names, jaVi) + terms + label.substring(1) + text
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val preparing = AtomicBoolean(false)
    @Volatile private var model: GenerativeModel? = null
    @Volatile private var unusableUntil = 0L
    @Volatile private var pausedUntil = 0L

    /** magi.179: real failures in a row (no answer, error, timeout; not a cancel by the caller, e.g. a phrase-book
     *  hit or a timeout in the translator); 2 in a row: not called for 60 s. Lane thread only. */
    private var failStreak = 0

    private fun noteOutcome(answered: Boolean, cancelled: Boolean) {
        if (answered) { failStreak = 0; return }
        if (cancelled) return
        if (++failStreak >= 2) {
            pausedUntil = maxOf(pausedUntil, System.currentTimeMillis() + 60_000L)
            Log.w(TAG, "$failStreak failures in a row: not used for 60 s")
        }
    }

    @JvmStatic
    fun enabled(context: Context): Boolean =
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean(KEY, false)

    /** from Settings: messages at start and end (the first load can take minutes) */
    @JvmStatic
    fun prepare(context: Context) {
        val app = context.applicationContext
        if (model != null) return
        toast(app, app.getString(nie.translator.rtranslator.R.string.nano_ja_ne_loading))
        prepare()
        scope.launch {
            while (preparing.get()) kotlinx.coroutines.delay(500)
            toast(app, app.getString(if (model != null) nie.translator.rtranslator.R.string.nano_ja_ne_ready else nie.translator.rtranslator.R.string.nano_ja_ne_unavailable))
        }
    }

    private fun toast(c: Context, m: String) = android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(c, m, android.widget.Toast.LENGTH_LONG).show() }

    /** loads a Nano 4+ model in the background; the same order as NanoJaNe (STABLE first, FULL before FAST) */
    @JvmStatic
    fun prepare() {
        if (model != null || System.currentTimeMillis() < unusableUntil) return
        if (!preparing.compareAndSet(false, true)) return
        scope.launch {
            try {
                //magi.199: AICore refuses an app with no activity on screen (BACKGROUND_USE_BLOCKED). Prepared from
                //Global.onCreate, before the first activity started, the model was found AVAILABLE, refused, the
                //other stages tried for nothing and Nano set aside for 10 minutes (device log 12-08 09:45: no Nano
                //translation at all that session). Waits for the screen (up to 2 minutes) and, if still refused, is
                //tried again at the next use instead of resting
                var waitedForScreen = 0
                while (!nie.translator.rtranslator.tools.AppForeground.isForeground() && waitedForScreen < 240) { kotlinx.coroutines.delay(500); waitedForScreen++ }
                var background = false
                for ((stage, pref) in listOf(ModelReleaseStage.STABLE to ModelPreference.FULL, ModelReleaseStage.STABLE to ModelPreference.FAST,
                        ModelReleaseStage.PREVIEW to ModelPreference.FULL, ModelReleaseStage.PREVIEW to ModelPreference.FAST)) {
                    val mc = modelConfig { releaseStage = stage; preference = pref }
                    val m = Generation.getClient(generationConfig { modelConfig = mc })
                    val label = "${if (stage == ModelReleaseStage.PREVIEW) "PREVIEW" else "STABLE"}/${if (pref == ModelPreference.FAST) "FAST" else "FULL"}"
                    try {
                        var status = m.checkStatus()
                        if (status == FeatureStatus.DOWNLOADABLE || status == FeatureStatus.DOWNLOADING) {
                            Log.i(TAG, "$label: downloading the model")
                            withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                                m.download().collect { if (it is DownloadStatus.DownloadFailed) Log.w(TAG, "download failed: ${it.e.message}") }
                            }
                            status = m.checkStatus()
                        }
                        val name = if (status == FeatureStatus.AVAILABLE) m.getBaseModelName() else null
                        val v = NanoFixProbe.nanoVersion(name)
                        Log.i(TAG, "$label: status ${NanoFixProbe.statusName(status)}, model $name (version $v)")
                        if (status == FeatureStatus.AVAILABLE && v != null && v >= MIN_NANO_VERSION) {
                            val w0 = System.currentTimeMillis()
                            m.warmup()
                            Log.i(TAG, "ready: $name ($label), warmup ${System.currentTimeMillis() - w0} ms")
                            model = m
                            return@launch
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "$label: ${describe(e)}")
                        if (describe(e).contains("BACKGROUND_USE_BLOCKED")) background = true
                    }
                    m.close()
                    if (background) break
                }
                if (background) { Log.w(TAG, "background use refused: tried again at the next use on screen"); return@launch }
                unusableUntil = System.currentTimeMillis() + RETRY_MS
                Log.w(TAG, "no Gemini Nano $MIN_NANO_VERSION+ on this device: HY-MT is used")
            } finally {
                preparing.set(false)
            }
        }
    }

    private fun describe(e: Throwable): String {
        val g = generateSequence(e) { it.cause }.take(4).filterIsInstance<GenAiException>().firstOrNull()
        return if (g != null) "${NanoFixProbe.errorName(g.errorCode)} ${g.message}" else "${e.javaClass.simpleName}: ${e.message}"
    }

    private val lane = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "nano-javi").apply { isDaemon = true } }

    /** Starts translating [text] ([from]/[to]: "ja"/"vi" either way). Null when not ready or not this pair; the
     *  future gives null when HY-MT should translate. */
    @JvmStatic
    fun start(text: String, from: String, to: String): java.util.concurrent.Future<String?>? = start(text, emptyList(), from, to, "")

    /** [text]: as the translator rewrote it for the models, [terms]: its words with their translation (both as PLaMo
     *  gets them). [names]: Settings "names" (recognitionNameHints); the ones in [text] go to Nano with their romaji (magi.165) */
    @JvmStatic
    fun start(text: String, terms: List<Array<String>>, from: String, to: String, names: String?): java.util.concurrent.Future<String?>? {
        val jaVi = from == "ja" && to == "vi"
        if (!jaVi && !(from == "vi" && to == "ja")) return null
        if (model == null) { Log.i(TAG, "skipped: not ready"); prepare(); return null }
        if (System.currentTimeMillis() < pausedUntil) { Log.i(TAG, "skipped: quota pause"); return null }
        if (AiCoreGate.blocked("nano-javi") != null) return null   //magi.227/229: the limit pause or power save mode
        if (!nie.translator.rtranslator.tools.AppForeground.isForeground()) { Log.i(TAG, "skipped: app in the background (AICore blocks it)"); return null }
        if (text.isBlank()) return null
        val found = NanoViNames.found(text, names ?: "", jaVi)
        val hints = NanoViNames.builtIn(text, jaVi, found)   //magi.207: Vietnamese names, places, dishes (not checked)
        val termLine = NanoViTerms.line(terms, found + hints, jaVi)
        val submitted = System.nanoTime()
        return lane.submit(java.util.concurrent.Callable { translate(text, jaVi, found, hints, termLine, submitted) })
    }

    @JvmStatic
    fun timeoutMs(): Long = TIMEOUT_MS

    private fun translate(text: String, jaVi: Boolean, names: List<NanoViNames.Name>, hints: List<NanoViNames.Name> = emptyList(), terms: String = "",
                          submitted: Long = System.nanoTime()): String? {
        //desk review magi.170: the translator waits TIMEOUT_MS + 500 from the start, the gate's wait included
        val waited = AiCoreGate.beforeNano("nano-javi")
        if (waited < 0) return null
        //magi.227: the limit pause began while this waited in line: not called
        if (AiCoreGate.blocked("nano-javi (in line)") != null) return null
        //magi.212: counted from the submit (the lane's queue too), and never past the translator's own wait: a
        //2 s minimum ran Nano on after HY-MT had taken over, AICore busy for the next call
        val budget = TIMEOUT_MS - (System.nanoTime() - submitted) / 1_000_000
        if (budget < 800L) { Log.i(TAG, "skipped: the translator's wait is used up (${TIMEOUT_MS - budget} ms in line)"); return null }
        val m = model ?: return null
        val t0 = System.currentTimeMillis()
        val pair = if (jaVi) "ja->vi" else "vi->ja"
        val outTokens = (text.length * (if (jaVi) 4 else 2) + 32).coerceAtMost(512)
        var cancelled = false
        var limitHit = false
        val out: String? = try {
            val call = scope.async {
                m.generateContent(generateContentRequest(TextPart(prompt(text, jaVi, names + hints, terms))) {
                    temperature = 0f; topK = 1; candidateCount = 1; maxOutputTokens = outTokens
                }).candidates.firstOrNull()?.text
            }
            runBlocking { withTimeoutOrNull(budget) { call.await() } }.also { if (it == null) call.cancel() }
        } catch (e: Exception) {
            cancelled = e is InterruptedException || Thread.currentThread().isInterrupted
            val g = generateSequence<Throwable>(e) { it.cause }.take(4).filterIsInstance<GenAiException>().firstOrNull()
            if (g?.errorCode == GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED) pausedUntil = System.currentTimeMillis() + QUOTA_PAUSE_MS
            //magi.227: the runtime limit or battery quota pauses every AICore user (Gemini recognition too); not
            //counted as this model's own failure
            if (AiCoreGate.reportError("nano-javi", e, describe(e))) limitHit = true
            Log.w(TAG, "$pair error after ${System.currentTimeMillis() - t0} ms: ${describe(e)}")
            null
        }
        val ms = System.currentTimeMillis() - t0
        noteOutcome(out != null, cancelled || limitHit)
        if (out != null) AiCoreGate.answered()
        if (out == null) {
            Log.w(TAG, "$pair " + (if (cancelled) "cancelled after $ms ms" else "no answer in $ms ms") + ": HY-MT used")
            Log.i("metrics", "nano_javi pair=$pair ms=$ms in_chars=${text.length} out_chars=-1 verdict=none")
            return null
        }
        val res = NanoViCheck.clean(out)
        var verdict = if (jaVi) NanoViCheck.checkJaToVi(text, res) else NanoViCheck.checkViToJa(text, res)
        if (verdict == "ok") NanoViNames.missing(names, res, jaVi)?.let { verdict = it }   //a registered name must be kept
        Log.i(TAG, "$pair $verdict in $ms ms (${names.size} names, ${NanoViTerms.count(terms)} terms, ${text.length} -> ${res.length} chars): ${PrivacyLog.text(text)} -> ${PrivacyLog.text(res)}")
        Log.i("metrics", "nano_javi pair=$pair ms=$ms in_chars=${text.length} out_chars=${res.length} verdict=${verdict.substringBefore(' ')}")
        if (verdict != "ok" && !jaVi) synchronized(rejected) {
            rejected[text] = res
            while (rejected.size > 4) rejected.remove(rejected.keys.first())
        }
        return if (verdict == "ok") res else null
    }

    /** the last few vi->ja answers that failed NanoViCheck, by the text Nano read (setting viBothDoubtful) */
    private val rejected = LinkedHashMap<String, String>()

    /** Nano's vi->ja answer of [text] that its checks rejected, null when there is none (taken: asked once) */
    @JvmStatic
    fun rejectedAnswer(text: String): String? = synchronized(rejected) { rejected.remove(text) }

    /** a conversation ended: its texts are not kept */
    @JvmStatic
    fun forgetRejected() { synchronized(rejected) { rejected.clear() } }
}
