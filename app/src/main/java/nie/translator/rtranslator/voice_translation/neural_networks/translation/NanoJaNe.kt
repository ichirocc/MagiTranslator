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
 * Setting "nanoJaNe" (off by default): Japanese -> Nepali is translated by on-device Gemini Nano 4 or newer (Prompt API,
 * AICore) before PLaMo / the ja-ne library / Madlad. The answer is used only when it looks like Nepali (mostly
 * Devanagari, a sane length); otherwise, until the model is ready, on a timeout or an error, the existing path translates.
 * The phrase book still comes first (Translator). Log tag "nano_jane".
 */
object NanoJaNe {
    const val KEY = "nanoJaNe"
    private const val TAG = "nano_jane"
    private const val MIN_NANO_VERSION = 4
    private const val TIMEOUT_MS = 6000L
    private const val DOWNLOAD_TIMEOUT_MS = 600_000L
    private const val RETRY_MS = 600_000L
    private const val CACHE_NAME = "magi_ja_ne_v3"   //magi.223: the instruction changed

    /** care-home context; per call the glossary terms found in the sentence follow, then the sentence. Terms in the
     *  prompt (dictionary-based prompting, Ghazvininejad et al. 2023) help an LLM most on rare words and low-resource
     *  targets such as Nepali; they are the app's own glossary (jane/terms_builtin_ja_ne.tsv + the user's), not a
     *  second list kept here */
    internal const val PROMPT_HEAD =
        "あなたは日本の介護施設の通訳です。次の日本語を、ネパール人の介護職員に伝わる自然で丁寧なネパール語（デーヴァナーガリー文字）に翻訳してください。" +
        "「用語」があれば、その訳語を必ずそのまま使ってください。訳文だけを1行で出力し、説明・ローマ字・日本語は出さないでください。" +
        //magi.198: device 12-08 08:45: 28万円 -> २८ लाख रुपैयाँ, 10万円 -> दस लाख रुपैयाँ (yen made rupees, the amount
        //changed), rejected by the number / currency checks and sent to PLaMo (20-32 s on a long sentence)
        "数字・金額・日付・時刻は原文の数字のまま訳し、円は येन と書いてください（ルピーに換算しないでください）。" +
        //magi.223: device 12-09: names guessed from kanji (古田さん -> कुता-सान; now given in Latin letters, Furutaさん),
        //Hindi words (दवा, नहीं, आप) and explanations in brackets sent 45% of the answers to PLaMo
        "ローマ字の人名は読みのとおりデーヴァナーガリー文字で書き、「さん」は जी と訳してください。" +
        "ヒンディー語ではなくネパール語で書き（नहीं・हैं・आप・दवा ではなく छैन・छ・तपाईं・औषधि）、括弧で説明を付け足さないでください。\n"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val preparing = AtomicBoolean(false)
    @Volatile private var model: GenerativeModel? = null
    @Volatile private var cacheName: String? = null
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

    /** loads a Nano 4+ model in the background (FULL first: quality matters more than for a short fix) */
    /** from Settings: the first load can take minutes (a download), so the user sees a message at start and end */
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
                //STABLE first (device magi.150: nano-v4-full is STABLE; asking PREVIEW first cost two FEATURE_NOT_FOUND
                //stack traces of ML Kit in every log and ~25 ms); PREVIEW stays as the fallback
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
                            cacheName = createCache(m)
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
                Log.w(TAG, "no Gemini Nano $MIN_NANO_VERSION+ on this device: the existing translation is used")
            } finally {
                preparing.set(false)
            }
        }
    }

    private suspend fun createCache(m: GenerativeModel): String? = try {
        if (!m.isCachingFeatureAvailable()) null
        else {
            for (c in m.caches.list()) if (c.name.startsWith("magi_ja_ne")) m.caches.delete(c.name)
            m.caches.create(createCachedContextRequest(CACHE_NAME, PromptPrefix(PROMPT_HEAD))).name
        }
    } catch (e: Exception) {
        Log.w(TAG, "cache: ${describe(e)}; whole prompt each call"); null
    }

    private val cacheRebuilding = java.util.concurrent.atomic.AtomicBoolean(false)

    /** magi.237: a broken cache was dropped for good (the whole prompt every call, slower): made again a minute later */
    private fun rebuildCache(m: GenerativeModel) {
        if (!cacheRebuilding.compareAndSet(false, true)) return
        scope.launch {
            try {
                kotlinx.coroutines.delay(60_000L)
                if (cacheName == null && model === m && AiCoreGate.blocked("nano-jane cache") == null) {
                    cacheName = createCache(m)
                    Log.i(TAG, "cache made again: " + (cacheName != null))
                }
            } finally { cacheRebuilding.set(false) }
        }
    }

    private fun describe(e: Throwable): String {
        val g = generateSequence(e) { it.cause }.take(4).filterIsInstance<GenAiException>().firstOrNull()
        return if (g != null) "${NanoFixProbe.errorName(g.errorCode)} ${g.message}" else "${e.javaClass.simpleName}: ${e.message}"
    }

    private val lane = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "nano-jane").apply { isDaemon = true } }

    /**
     * Starts translating [text] at once (AICore, beside the CPU work of the lookups and models); [terms] are
     * "ja=ne" pairs of the glossary found in it, [required] the Nepali words the answer must contain (the same rule as
     * the PLaMo path). Null when not ready; the future gives null when the usual path should translate.
     */
    @JvmStatic
    fun start(text: String, terms: List<String>, required: List<String>): java.util.concurrent.Future<String?>? = start(text, terms, required, emptyList())

    /** magi.211: [names] ({kanji, romaji}, NeNames.found) must be in the answer, else the usual path translates */
    @JvmStatic
    fun start(text: String, terms: List<String>, required: List<String>, names: List<Array<String>>): java.util.concurrent.Future<String?>? {
        if (model == null) { Log.i(TAG, "skipped: not ready"); prepare(); return null }
        if (System.currentTimeMillis() < pausedUntil) { Log.i(TAG, "skipped: quota pause"); return null }
        if (AiCoreGate.blocked("nano-jane") != null) return null   //magi.227/229: the limit pause or power save mode
        if (!nie.translator.rtranslator.tools.AppForeground.isForeground()) { Log.i(TAG, "skipped: app in the background (AICore blocks it)"); return null }
        if (text.isBlank()) return null
        val submitted = System.nanoTime()
        return lane.submit(java.util.concurrent.Callable { translate(text, terms, required, names, submitted) })
    }

    @JvmStatic
    fun timeoutMs(): Long = TIMEOUT_MS

    private fun translate(text: String, terms: List<String>, required: List<String>, names: List<Array<String>>, submitted: Long = System.nanoTime()): String? {
        //desk review magi.170: the translator waits TIMEOUT_MS + 500 from the start, the gate's wait included
        val waited = AiCoreGate.beforeNano("nano-jane")
        if (waited < 0) return null
        //magi.227: the limit pause began while this waited in line: not called
        if (AiCoreGate.blocked("nano-jane (in line)") != null) return null
        //magi.212: from the submit (queue included), never past the translator's wait (see NanoJaVi)
        val budget = TIMEOUT_MS - (System.nanoTime() - submitted) / 1_000_000
        if (budget < 800L) { Log.i(TAG, "skipped: the translator's wait is used up"); return null }
        val m = model ?: return null
        val t0 = System.currentTimeMillis()
        val outTokens = (text.length * 6 + 32).coerceAtMost(512)
        //magi.223: the names as Latin letters (Furutaさん): Nano writes them from the reading, not a guess from kanji
        val body = (if (terms.isEmpty()) "" else "用語: " + terms.joinToString("、") + "\n") + "日本語: " + NeNames.romanized(text, names)
        var cancelled = false
        var limitHit = false
        val out: String? = try {
            val call = scope.async {
                val cache = cacheName
                val req = if (cache != null) generateContentRequest(TextPart(body)) {
                    cachedContextName = cache; temperature = 0f; topK = 1; candidateCount = 1; maxOutputTokens = outTokens
                } else generateContentRequest(TextPart(PROMPT_HEAD + body)) {
                    temperature = 0f; topK = 1; candidateCount = 1; maxOutputTokens = outTokens
                }
                m.generateContent(req).candidates.firstOrNull()?.text
            }
            runBlocking { withTimeoutOrNull(budget) { call.await() } }.also { if (it == null) call.cancel() }
        } catch (e: Exception) {
            cancelled = e is InterruptedException || Thread.currentThread().isInterrupted
            val g = generateSequence<Throwable>(e) { it.cause }.take(4).filterIsInstance<GenAiException>().firstOrNull()
            if (g?.errorCode == GenAiException.ErrorCode.CACHE_PROCESSING_ERROR) { cacheName = null; rebuildCache(m) }
            //magi.237: the battery quota pause is AiCoreGate's (Google's retryDelay, else 1 h), no fixed hour of its own here
            //magi.227: the runtime limit or battery quota pauses every AICore user (Gemini recognition too); not
            //counted as this model's own failure
            if (AiCoreGate.reportError("nano-jane", e, describe(e))) limitHit = true
            Log.w(TAG, "error after ${System.currentTimeMillis() - t0} ms: ${describe(e)}")
            null
        }
        val ms = System.currentTimeMillis() - t0
        noteOutcome(out != null, cancelled || limitHit)
        if (out != null) AiCoreGate.answered()
        if (out == null) { Log.w(TAG, (if (cancelled) "cancelled after $ms ms" else "no answer in $ms ms") + ": existing translation used"); return null }
        val ne = clean(out)
        //desk review magi.154: 57 glossary words carry a gloss in brackets (हाँडे (मम्प्स)); the prompt asks for the
        //word as given, so such brackets are allowed, and a word counts as used when its head is there
        var verdict = check(text, ne, allowBrackets = terms.any { it.contains('(') })
        val heads = required.map { it.substringBefore('(').trim() }.filter { it.isNotEmpty() }
        //the app's ja->ne checks, the ones PLaMo's answers pass (negation kept, numbers, required words with
        //spelling variants: काठमाडौँ = काठमाडौं); a hard problem sends the sentence to the usual path (desk review magi.156)
        if (verdict == "ok") {
            val hard = try {
                nie.translator.rtranslator.jane.TranslationValidator.validateJaToNe(text, ne, heads).filter { it.hard }
            } catch (e: Exception) { Log.w(TAG, "validator: ${e.javaClass.simpleName}"); emptyList() }
            if (hard.isNotEmpty()) verdict = "rejected (${hard.joinToString(", ") { it.kind.name + if (it.detail != null && it.kind == nie.translator.rtranslator.jane.TranslationValidator.Kind.TERM_MISSING) " " + it.detail else "" }})"
        }
        //magi.211: 古田さん -> कुतासा (device magi.172); PLaMo wrote फुरुताजी
        if (verdict == "ok") NeNames.missing(names, ne)?.let { verdict = "rejected ($it)" }
        //magi.211: Hindi passed as Nepali (入れれば -> यदि आप अंदर लाते हैं, device magi.172): the usual path translates
        if (verdict == "ok") NeNames.hindi(ne)?.let { verdict = "rejected ($it)" }
        Log.i(TAG, "$verdict in $ms ms (${if (cacheName != null) "cached" else "whole prompt"}, ${terms.size} terms, ${names.size} names, ${text.length} -> ${ne.length} chars): "
                + "${PrivacyLog.text(text)} -> ${PrivacyLog.text(ne)}")
        return if (verdict == "ok") ne else null
    }

    // ---- probe (Settings): the same care sentences with several instructions, to choose one by measurement ----

    private val probing = AtomicBoolean(false)

    /** instruction variants; each ends where the sentence follows. A = the one in use */
    private val PROBE_HEADS = listOf(
        "A_ja_polite" to PROMPT_HEAD,
        "B_ja_concise" to ("あなたは日本の介護施設の通訳です。次の日本語を、ネパール人の介護職員に伝わる簡潔で分かりやすいネパール語（デーヴァナーガリー文字）に翻訳してください。" +
            "書かれていることだけを訳し、付け足さないでください。「用語」があれば、その訳語を必ずそのまま使ってください。訳文だけを1行で出力してください。\n"),
        "C_en_short" to ("Translate the Japanese into natural, concise Nepali (Devanagari) for a care worker in a Japanese care home.\n" +
            "Output only the Nepali translation on one line: no notes, no alternatives, no romanization. Translate only what is said. " +
            "Use the given glossary words exactly.\n"))

    /** care-home sentences of the device logs and the medical test set (no names of real people) */
    private val PROBE_SENTENCES = listOf(
        "車椅子に移乗して車椅子を介助して入浴室へお連れしてください。その後あなたは入浴の介助をします。",
        "古田さんをベッドから車椅子に移乗してください。",
        "薬を飲まないでください。",
        "3時に来てください。",
        "おむつを交換しましょう。",
        "食事の介助をお願いします。",
        "痛いところはありますか？",
        "です。")

    /** Starts the probe; false when one is running. [done] gets a one-line summary (any thread). Log tag nano_jane_probe. */
    @JvmStatic
    fun startProbe(done: (String) -> Unit): Boolean {
        if (!probing.compareAndSet(false, true)) return false
        prepare()
        scope.launch {
            val tag = "nano_jane_probe"
            try {
                var m: GenerativeModel? = null
                for (i in 0 until 240) { m = model; if (m != null || !preparing.get() && i > 2) break; kotlinx.coroutines.delay(500) }
                val mm = m
                if (mm == null) { done("Gemini Nano 4+ が使えません（ログ nano_jane）"); return@launch }
                val sum = StringBuilder()
                for ((name, head) in PROBE_HEADS) {
                    val label = if (name.contains("_en_")) "Japanese: " else "日本語: "   //the label in the instruction's language
                    var ok = 0; var ms = 0L; var chars = 0
                    for (ja in PROBE_SENTENCES) {
                        val t0 = System.currentTimeMillis()
                        //magi.223: as the live path: names in Latin letters, then the names and Hindi checks
                        val names = NeNames.found(ja, "")
                        val out = try {
                            withTimeoutOrNull(15_000) {
                                mm.generateContent(generateContentRequest(TextPart(head + label + NeNames.romanized(ja, names))) {
                                    temperature = 0f; topK = 1; candidateCount = 1; maxOutputTokens = (ja.length * 6 + 32).coerceAtMost(512)
                                }).candidates.firstOrNull()?.text
                            }
                        } catch (e: Exception) { Log.w(tag, "$name: ${describe(e)}"); null }
                        val dt = System.currentTimeMillis() - t0
                        val ne = if (out == null) "" else clean(out)
                        var verdict = if (out == null) "no answer" else check(ja, ne)
                        if (verdict == "ok") {
                            val hard = try { nie.translator.rtranslator.jane.TranslationValidator.validateJaToNe(ja, ne, emptyList()).filter { it.hard } } catch (e: Exception) { emptyList() }
                            if (hard.isNotEmpty()) verdict = "rejected (${hard.joinToString(", ") { it.kind.name + if (it.detail != null && it.kind == nie.translator.rtranslator.jane.TranslationValidator.Kind.TERM_MISSING) " " + it.detail else "" }})"
                        }
                        if (verdict == "ok") NeNames.missing(names, ne)?.let { verdict = "rejected ($it)" }
                        if (verdict == "ok") NeNames.hindi(ne)?.let { verdict = "rejected ($it)" }
                        if (verdict == "ok") ok++
                        ms += dt; chars += ne.length
                        Log.i(tag, "$name $verdict in $dt ms, ${ja.length} -> ${ne.length} chars: ${PrivacyLog.text(ja)} -> ${PrivacyLog.text(ne)}")
                    }
                    val line = "$name ok=$ok/${PROBE_SENTENCES.size} ms=$ms chars=$chars"
                    Log.i(tag, "summary $line")
                    Log.i("metrics", "nano_jane_probe variant=$name ok=$ok n=${PROBE_SENTENCES.size} ms=$ms out_chars=$chars")
                    sum.append(line).append("; ")
                }
                done(sum.toString())
            } finally {
                probing.set(false)
            }
        }
        return true
    }

    internal fun clean(out: String): String {
        val prefixes = listOf("नेपाली:", "Nepali:", "Nepali translation:", "ネパール語:", "ネパール語：", "ネパール語訳:", "ネパール語訳：", "訳:", "訳：")
        //magi.212: the first line that is more than a label (「ネパール語:」 alone on line 1, the text on line 2 was lost)
        var s = out.trim().lineSequence().map { line ->
            var t = line.trim()
            for (p in prefixes) t = t.removePrefix(p).trim()
            t
        }.firstOrNull { it.isNotEmpty() } ?: return ""
        if (s.length >= 2 && (s.first() == '「' && s.last() == '」' || s.first() == '"' && s.last() == '"')) s = s.substring(1, s.length - 1).trim()
        //magi.236 (device 12-10 12:07:04): the source word added in brackets (कर वृद्धिको विरोध (増税)) rejected the whole
        //answer (Japanese left) and PLaMo took 27 s; a bracket holding Japanese is a note, not the translation
        s = s.replace(JA_NOTE, "").replace(Regex("\\s{2,}"), " ").replace(Regex("\\s+([।?!,])"), "$1").trim()
        return s
    }

    /** "ok" when it looks like a Nepali translation of [ja] */
    internal fun check(ja: String, ne: String, allowBrackets: Boolean = false): String {
        if (ne.isEmpty()) return "rejected (empty)"
        val letters = ne.count { Character.isLetter(it) }
        val deva = ne.count { it in 'ऀ'..'ॿ' && Character.isLetter(it) }
        val kana = ne.count { it in '぀'..'ヿ' || it in '一'..'鿿' }
        //magi.421 (BUG-07): numbers only (「三十五。」 -> 35।): no letters to be Devanagari, the other checks still run
        val numbersOnly = deva == 0 && letters == 0 && ne.any { Character.isDigit(it) } &&
            ja.filter { Character.isLetter(it) }.all { it in "〇零一二三四五六七八九十百千万億" }
        if (!numbersOnly && (letters == 0 || deva * 10 < letters * 8)) return "rejected (not Devanagari: $deva/$letters)"
        if (kana > 0) return "rejected (Japanese left: $kana)"
        //device magi.150: 「নিউयोर्क」 (Bengali letters inside Nepali) and a made-up 「सेन्ड्रिक (या सम्बन्धित नाम)」 passed
        val latinOk = ja.any { it in 'A'..'Z' || it in 'a'..'z' || it in 'Ａ'..'Ｚ' || it in 'ａ'..'ｚ' }
        val foreign = ne.count { Character.isLetter(it) && it !in '\u0900'..'\u097F' && !(latinOk && (it in 'A'..'Z' || it in 'a'..'z')) }
        if (foreign > 0) return "rejected (other script: $foreign letters)"
        if (!allowBrackets && (ne.contains('(') || ne.contains('（')) && !(ja.contains('(') || ja.contains('（'))) return "rejected (an explanation in brackets)"
        if (ne.length > ja.length * 6 + 40 || ne.length * 4 < ja.length) return "rejected (length ${ja.length} -> ${ne.length})"
        //magi.211 (device 12-09 02:47:52): 「下に向かって」 -> नीचे की ओर passed: Hindi in the same script. Words Nepali
        //does not use (Nepali: तल, तिर, औषधि, छन्, छैन, म, छु, के, आफ्नो, मा, कुर्सी)
        //magi.286: after the word fixes (अब से -> अब, हाँ -> हजुर are fixed, not a reason to retry on PLaMo)
        HINDI.find(nie.translator.rtranslator.jane.NeWordFix.fix(ne))?.let { return "rejected (Hindi: ${it.value})" }
        return "ok"
    }

    private val JA_NOTE = Regex("\\s*[(（][^()（）]*[\\u3040-\\u30FF\\u4E00-\\u9FFF][^()（）]*[)）]")

    //magi.236 (device 12-10 12:07:36): 「…देखा है, लेकिन किस तरह का निर्णय लेंगे?」 passed: Hindi but, which kind, the
    //future in -गे / -गा (Nepali: तर, कस्तो, -नेछ / -ला); है alone stays allowed (a Nepali particle: जाऔँ है); देखा only
    //before है (Nepali देखा पर्नु, "appear", is common). magi.263 (device 12-11 16:49:00 「बड़ा मंच समाप्त हो गया है।」 passed):
    //गया / गयी / गई / किया (Nepali गयो / गर्यो) and बड़ा / बड़ी / बड़े (Nepali ठूलो), none of them in the 1300 Nepali phrases
    //magi.286: the words are data (resources jane/ne_hindi_reject.txt, one per line), not code
    private val HINDI: Regex by lazy {
        val words = try {
            NanoJaNe::class.java.getResourceAsStream("/jane/ne_hindi_reject.txt")?.bufferedReader(Charsets.UTF_8)?.useLines { l ->
                l.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
            } ?: emptyList()
        } catch (e: Exception) { emptyList() }
        if (words.isEmpty()) Regex("(?!)")
        else Regex("(?<![\\u0900-\\u0963\\u0966-\\u097F])(" + words.joinToString("|") + ")(?![\\u0900-\\u0963\\u0966-\\u097F])")
    }
}
