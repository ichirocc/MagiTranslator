package nie.translator.rtranslator.voice_translation.neural_networks.voice

import nie.translator.rtranslator.voice_translation.neural_networks.AiCoreGate
import android.content.Context
import android.util.Log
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
import nie.translator.rtranslator.tools.AppForeground
import nie.translator.rtranslator.tools.PrivacyLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * magi.176, setting "jaFixDraft" (off by default): Gemini Nano 4+ repairs Japanese ASR homophone errors (解除->介助, ...)
 * AFTER the first Nepali draft is already on the screen. The caller (Translator.translateDraftFirst) translates the
 * corrected sentence and rewrites the draft only when the sentence changed. The prompt is the one NanoFixProbe measures
 * (settings, "nano_fix"); the probe's result decides whether to switch this on. Log tag "nano_fix2".
 *
 * Guards (JaFixGuard): one line, no explanation brackets, close to the input; punctuation-only changes count as
 * the same sentence. Otherwise the input stands.
 */
object NanoJaFix {
    const val KEY = "jaFixDraft"
    private const val TAG = "nano_fix2"
    private const val MIN_NANO_VERSION = 4
    private const val TIMEOUT_MS = 2500L
    private const val QUOTA_PAUSE_MS = 3_600_000L
    private const val RETRY_MS = 600_000L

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

    private val lane = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "nano-ja-fix").apply { isDaemon = true } }

    @JvmStatic
    fun enabled(context: Context): Boolean =
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean(KEY, false)

    /** true when a call may start now: ready, not paused, the app on screen (AICore blocks background use) */
    @JvmStatic
    fun ready(): Boolean = model != null && System.currentTimeMillis() >= pausedUntil && AppForeground.isForeground()

    @JvmStatic
    fun timeoutMs(): Long = TIMEOUT_MS

    /**
     * magi.191: a reason not to proofread this sentence now, null when it may run. The proofreading is the one
     * AICore call that can be left out (the draft is confirmed as it is):
     *  - the phone is warm (thermal status MODERATE or above): AICore and the CPU slow down, recognition and
     *    translation get the time;
     *  - a Gemini recognition is queued or running: it needs AICore now, and a proofreading in front of it would
     *    make it wait (AiCoreGate only holds back calls not yet started).
     *  magi.197: "speech being recorded" is no longer a reason: in manual mode the recorder captures for the whole
     *  session, so the proofreading was skipped on every sentence (device log 12-08: 18 of 18 skipped).
     */
    @JvmStatic
    fun skipReason(context: Context): String? {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val thermal = try { pm?.currentThermalStatus ?: 0 } catch (_: Throwable) { 0 }
        return when {
            thermal >= android.os.PowerManager.THERMAL_STATUS_MODERATE -> "thermal=$thermal"
            AiCoreGate.asrBusy() -> "recognition running"
            else -> null
        }
    }

    /** loads a Nano 4+ model in the background; FAST first (a short fix, speed matters) */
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
                for ((stage, pref) in listOf(ModelReleaseStage.STABLE to ModelPreference.FAST, ModelReleaseStage.STABLE to ModelPreference.FULL,
                        ModelReleaseStage.PREVIEW to ModelPreference.FAST, ModelReleaseStage.PREVIEW to ModelPreference.FULL)) {
                    val mc = modelConfig { releaseStage = stage; preference = pref }
                    val m = Generation.getClient(generationConfig { modelConfig = mc })
                    val label = "${if (stage == ModelReleaseStage.PREVIEW) "PREVIEW" else "STABLE"}/${if (pref == ModelPreference.FAST) "FAST" else "FULL"}"
                    try {
                        //no download here (NanoJaNe's settings step does that): only a model that is there already
                        val status = m.checkStatus()
                        val name = if (status == FeatureStatus.AVAILABLE) m.getBaseModelName() else null
                        val v = NanoFixProbe.nanoVersion(name)
                        Log.i(TAG, "$label: status ${NanoFixProbe.statusName(status)}, model $name (version $v)")
                        if (status == FeatureStatus.AVAILABLE && v != null && v >= MIN_NANO_VERSION) {
                            m.warmup()
                            model = m
                            Log.i(TAG, "ready: $name ($label)")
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
                Log.w(TAG, "no Gemini Nano $MIN_NANO_VERSION+ ready: the sentence is not proofread")
            } finally {
                preparing.set(false)
            }
        }
    }

    private fun describe(e: Throwable): String {
        val g = generateSequence(e) { it.cause }.take(4).filterIsInstance<GenAiException>().firstOrNull()
        return if (g != null) "${NanoFixProbe.errorName(g.errorCode)} ${g.message}" else "${e.javaClass.simpleName}: ${e.message}"
    }

    /**
     * Starts the proofreading of [text] at once. Null when it cannot run now (not ready, background, paused, blank);
     * the future gives the corrected sentence, or null when the input stands (no change, error, timeout, rejected answer).
     */
    @JvmStatic
    fun start(text: String): java.util.concurrent.Future<String?>? {
        if (model == null) { prepare(); return null }
        if (System.currentTimeMillis() < pausedUntil) return null
        if (AiCoreGate.blocked("nano-fix") != null) return null   //magi.227/229: the limit pause or power save mode
        if (!AppForeground.isForeground()) { Log.i(TAG, "skipped: app in the background (AICore blocks it)"); return null }
        if (text.isBlank()) return null
        photoCall?.cancel()   //magi.442: the sentence just spoken goes before a photo question
        return lane.submit(java.util.concurrent.Callable { fix(text) })
    }

    /** magi.442: false when a photo question asked now would not be answered (no model, a pause) */
    @JvmStatic
    fun usable(): Boolean = model != null && System.currentTimeMillis() >= pausedUntil && AiCoreGate.pausedMs() <= 0

    /**
     * magi.442: a question about the text of a photo (PhotoFixSearch), whatever the setting of the speech proofreading:
     * the user sees the changes and takes them or not. Waits for the model and the answer (not on the main thread);
     * null when there is none.
     */
    @JvmStatic
    fun askAboutPhoto(prompt: String, chars: Int, stopped: java.util.function.BooleanSupplier): String? {
        if (model == null) {
            prepare()
            val end = System.currentTimeMillis() + PHOTO_MODEL_WAIT_MS
            while (model == null && preparing.get() && !stopped.asBoolean && System.currentTimeMillis() < end) Thread.sleep(100)
        }
        if (!usable() || !AppForeground.isForeground()) { Log.i(TAG, "photo: not asked (model ${model != null}, foreground ${AppForeground.isForeground()})"); return null }
        return lane.submit(java.util.concurrent.Callable { photo(prompt, chars, stopped) }).get()
    }

    private const val PHOTO_MODEL_WAIT_MS = 15_000L
    private const val PHOTO_TIMEOUT_MS = 12_000L

    /** the photo question being asked: a sentence just spoken goes first (start) */
    @Volatile private var photoCall: kotlinx.coroutines.Job? = null

    private fun photo(prompt: String, chars: Int, stopped: java.util.function.BooleanSupplier): String? {
        if (stopped.asBoolean) return null
        if (AiCoreGate.beforeNano("photo-fix") < 0 || AiCoreGate.blocked("photo-fix") != null) return null
        val m = model ?: return null
        val t0 = System.currentTimeMillis()
        val out: String? = try {
            val call = scope.async {
                val req = generateContentRequest(TextPart(prompt)) { temperature = 0f; topK = 1; candidateCount = 1; maxOutputTokens = 256 }
                m.generateContent(req).candidates.firstOrNull()?.text
            }
            photoCall = call
            runBlocking {
                withTimeoutOrNull(PHOTO_TIMEOUT_MS) {
                    while (!call.isCompleted && !stopped.asBoolean) withTimeoutOrNull(100) { call.join() }
                    if (call.isCompleted) call.await() else null
                }
            }.also { if (it == null) call.cancel() }
        } catch (e: Exception) {
            val g = generateSequence<Throwable>(e) { it.cause }.take(4).filterIsInstance<GenAiException>().firstOrNull()
            if (g?.errorCode == GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED) pausedUntil = System.currentTimeMillis() + QUOTA_PAUSE_MS
            AiCoreGate.reportError("photo-fix", e, describe(e))
            Log.w(TAG, "photo: error after ${System.currentTimeMillis() - t0} ms: ${describe(e)}")
            null
        } finally {
            photoCall = null
        }
        //not counted in failStreak: a slow photo question says nothing about the short speech fixes
        if (out != null) AiCoreGate.answered()
        Log.i(TAG, "photo: ${if (out == null) "no answer" else "answer"} in ${System.currentTimeMillis() - t0} ms ($chars -> ${out?.length ?: 0} chars)")
        return out
    }

    private fun fix(text: String): String? {
        val waited = AiCoreGate.beforeNano("nano-fix")
        if (waited < 0) return null
        //magi.227: the limit pause began while this waited in line: not called
        if (AiCoreGate.blocked("nano-fix (in line)") != null) return null
        //magi.270 (desk check): the translator gives up TIMEOUT_MS + 1 s after start(); a call begun after waiting so
        //long that 800 ms no longer fit would finish unheard and only hold AICore from the next Nano call
        if (waited > TIMEOUT_MS + 1000L - 800L) { Log.i(TAG, "skipped: waited $waited ms for Gemini Nano, no answer would be heard"); return null }
        val budget = (TIMEOUT_MS - waited).coerceAtLeast(800L)
        val m = model ?: return null
        val t0 = System.currentTimeMillis()
        var cancelled = false
        var limitHit = false
        val out: String? = try {
            val call = scope.async {
                val req = generateContentRequest(TextPart(NanoFixProbe.PROMPT_HEAD + text)) {
                    temperature = 0f; topK = 1; candidateCount = 1; maxOutputTokens = (text.length * 2 + 32).coerceAtMost(256)
                }
                m.generateContent(req).candidates.firstOrNull()?.text
            }
            runBlocking { withTimeoutOrNull(budget) { call.await() } }.also { if (it == null) call.cancel() }
        } catch (e: Exception) {
            cancelled = e is InterruptedException || Thread.currentThread().isInterrupted
            val g = generateSequence<Throwable>(e) { it.cause }.take(4).filterIsInstance<GenAiException>().firstOrNull()
            if (g?.errorCode == GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED) pausedUntil = System.currentTimeMillis() + QUOTA_PAUSE_MS
            //magi.227: the runtime limit or battery quota pauses every AICore user (Gemini recognition too); not
            //counted as this model's own failure
            if (AiCoreGate.reportError("nano-fix", e, describe(e))) limitHit = true
            Log.w(TAG, "error after ${System.currentTimeMillis() - t0} ms: ${describe(e)}")
            null
        }
        val ms = System.currentTimeMillis() - t0
        noteOutcome(out != null, cancelled || limitHit)
        if (out != null) AiCoreGate.answered()
        if (out == null) { Log.w(TAG, (if (cancelled) "cancelled after $ms ms" else "no answer in $ms ms") + ": the sentence stands"); return null }
        val fixed = out.trim().lineSequence().firstOrNull()?.trim() ?: ""
        val verdict = check(text, fixed)
        Log.i(TAG, "$verdict in $ms ms (${text.length} -> ${fixed.length} chars): ${PrivacyLog.text(text)} -> ${PrivacyLog.text(fixed)}")
        return if (verdict == "changed") fixed else null
    }

    /** "same" (nothing to do), "changed" (use it) or the reason the answer is not used (JaFixGuard, magi.177) */
    internal fun check(input: String, fixed: String): String = JaFixGuard.check(input, fixed)
}
