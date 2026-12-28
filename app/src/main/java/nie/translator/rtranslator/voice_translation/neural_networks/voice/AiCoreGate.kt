package nie.translator.rtranslator.voice_translation.neural_networks.voice

import android.util.Log
import java.util.concurrent.atomic.AtomicInteger

/**
 * magi.170: Gemini speech recognition and Nano translation share AICore; run at once they slowed each other and
 * failed (ERROR_TYPE_AICORE, timeouts in device logs). Recognition goes first: a Nano translation waits, at most
 * [MAX_WAIT_MS], while a recognition is queued or running. A translation already running is not stopped.
 */
object AiCoreGate {
    private const val TAG = "aicore_gate"
    private const val MAX_WAIT_MS = 3000L
    private val asr = AtomicInteger(0)
    private val lock = Object()

    /** a recognition was queued (call [asrDone] when it ends, also on failure) */
    @JvmStatic fun asrQueued() { asr.incrementAndGet() }

    /** magi.263: comparison-only recognitions (Gemini beside Parakeet, setting asrCompareJa): Parakeet has already
     *  written the text, Gemini only checks it. Nano does not wait for these (device 12-11 16:47: nano-jane waited
     *  918-2888 ms for them while the translation was what the speaker waited for); a comparison Gemini answer
     *  that comes too late is simply not weighed (Parakeet's text stands) */
    private val optionalAsr = AtomicInteger(0)
    @JvmStatic fun optionalAsrQueued() { optionalAsr.incrementAndGet() }
    @JvmStatic fun optionalAsrDone() { optionalAsr.updateAndGet { if (it > 0) it - 1 else 0 } }

    //magi.227: AICore's runtime limit / battery quota: every AICore user pauses together (AiCoreBackoff)
    private val backoff = AiCoreBackoff()
    /*
     * magi.232: the runtime limit pauses Gemini recognition only. Device 12-10 09:46: Nano answered (nano_fix2 in
     * 343 ms, nano_jane in 1068 ms) while Gemini recognition got RUNTIME_LIMITS 3 s later, on a recogniser made
     * again; the shared pause had kept Nano from running for minutes, and Nano's answer reset recognition's steps
     * (30 s again instead of 120 s). The battery quota (per app) and BUSY with a retryDelay still pause everyone.
     */
    private val asrBackoff = AiCoreBackoff()

    private fun isAsr(who: String) = who.startsWith("gemini_asr")

    /** [who] got the runtime limit or battery quota: all AICore users pause 30, 60 or 120 s */
    @JvmStatic fun limited(who: String) = limited(who, 0L)

    /**
     * magi.229: an AICore error from [who] (Gemini recognition, the Nano translators): when it is a limit, every AICore
     * user pauses (AiCoreBackoff.pauseFor: the battery quota its retryDelay or an hour, the runtime limit 30/60/120 s,
     * BUSY with a retryDelay that long). Returns whether it was a limit (not counted as the caller's own failure).
     */
    @JvmStatic fun reportError(who: String, e: Throwable?, text: String?): Boolean {
        val g = generateSequence(e) { it.cause }.take(4).filterIsInstance<com.google.mlkit.genai.common.GenAiException>().firstOrNull()
        val delay = try { g?.retryDelay?.toMillis() ?: 0L } catch (_: Throwable) { 0L }
        val code = g?.errorCode
        val min = AiCoreBackoff.pauseFor(text, code == com.google.mlkit.genai.common.GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED,
            code == com.google.mlkit.genai.common.GenAiException.ErrorCode.BUSY, delay)
        if (min < 0) return false
        if (isAsr(who) && text != null && text.contains("RUNTIME_LIMITS")) {
            val ms = asrBackoff.limited(System.currentTimeMillis(), min)
            Log.w(TAG, "$who: recognition limit (RUNTIME_LIMITS), Gemini recognition pauses ${ms / 1000} s; Nano is not paused (${state()})")
            Log.i("metrics", "aicore_limit who=$who scope=asr pause_ms=$ms power_save=${powerSave()} thermal=${thermal()}")
            return true
        }
        limited(who, min)
        return true
    }

    @JvmStatic fun limited(who: String, minMs: Long) {
        val ms = backoff.limited(System.currentTimeMillis(), minMs)
        Log.w(TAG, "$who: AICore limit, every AICore user pauses ${ms / 1000} s (${state()})")
        Log.i("metrics", "aicore_limit who=$who pause_ms=$ms power_save=${powerSave()} thermal=${thermal()}")
    }

    /*
     * magi.229: "AiCore not enabled due to system runtime limits" is what Google's recogniser logs in power save mode
     * (GitHub cogwheel0/conduit #1429, pingdotgg/t3code #37246: "Device is in power save mode, skip asr enhancement."
     * right before it; it worked again only once power saving was off). The same text is our RUNTIME_LIMITS error.
     * In power save mode AICore is not called at all (Whisper, HY-MT, PLaMo do the work); when it ends, the pause of
     * a limit met meanwhile is cleared. The state is logged at start, on each change and with each limit.
     */
    @Volatile private var app: android.content.Context? = null
    /** power save mode at the last broadcast acted on; null before the first */
    @Volatile private var lastPowerSave: Boolean? = null

    @JvmStatic fun init(context: android.content.Context) {
        if (app != null) return
        val c = context.applicationContext
        app = c
        lastPowerSave = powerSave()
        Log.i(TAG, "AICore state at start: ${state()}")
        try {
            androidx.core.content.ContextCompat.registerReceiver(c, object : android.content.BroadcastReceiver() {
                override fun onReceive(ctx: android.content.Context, i: android.content.Intent) {
                    val on = powerSave()
                    //device 12-28: the broadcast came 8 times in 80 minutes with power save off all along
                    if (lastPowerSave == on) return
                    lastPowerSave = on
                    Log.i(TAG, "power save mode ${if (on) "on: Gemini recognition not called" else "off: Gemini recognition used again"} (${state()})")
                    if (!on) { backoff.clear(); asrBackoff.clear() }
                }
            }, android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        } catch (e: Exception) { Log.w(TAG, "power save receiver: ${e.javaClass.simpleName}") }
    }

    private fun pm(): android.os.PowerManager? = app?.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager

    @JvmStatic fun powerSave(): Boolean = try { pm()?.isPowerSaveMode ?: false } catch (_: Exception) { false }

    @JvmStatic fun thermal(): Int = try { pm()?.currentThermalStatus ?: -1 } catch (_: Throwable) { -1 }

    private fun state(): String = "power save ${if (powerSave()) "on" else "off"}, thermal ${thermal()}"

    @Volatile private var lastBlockLog = 0L

    /** why AICore is not to be called now by [who], or null; logged at most every 30 s. magi.232: power save mode and
     *  the runtime limit stop Gemini recognition only (Nano answered meanwhile); the shared pause stops everyone */
    @JvmStatic fun blocked(who: String): String? {
        val asr = isAsr(who)
        val now0 = System.currentTimeMillis()
        val why = when {
            asr && powerSave() -> "power save mode"
            asr && asrBackoff.remaining(now0) > 0 -> "recognition limit pause (${asrBackoff.remaining(now0) / 1000} s left)"
            pausedMs() > 0 -> "AICore limit pause (${pausedMs() / 1000} s left)"
            else -> return null
        }
        val now = System.currentTimeMillis()
        if (now - lastBlockLog > 30_000L) { lastBlockLog = now; Log.i(TAG, "$who skipped: $why") }
        return why
    }

    /** AICore answered (Nano): the next shared limit pauses 30 s again */
    @JvmStatic fun answered() { backoff.answered() }

    /** magi.232: Gemini recognition answered: its own steps start again too */
    @JvmStatic fun answeredAsr() { backoff.answered(); asrBackoff.answered() }

    /** ms left of the shared pause (0: AICore may be called) */
    @JvmStatic fun pausedMs(): Long = backoff.remaining(System.currentTimeMillis())

    /** whether an error text is the runtime limit or the battery quota */
    @JvmStatic fun isLimit(error: String?): Boolean = AiCoreBackoff.isLimit(error)

    /** magi.191: a recognition is queued or running now */
    @JvmStatic fun asrBusy(): Boolean = asr.get() > 0

    @JvmStatic fun asrDone() {
        //desk review magi.170: no set(0) here, it could wipe out a recognition queued in between
        //magi.212: never below 0 (a second asrDone for one recognition made the next asrQueued count as idle)
        if (asr.updateAndGet { if (it > 0) it - 1 else 0 } == 0) synchronized(lock) { lock.notifyAll() }
    }

    /** called by Nano before it starts: waits while recognition is queued or running; logs the wait. Returns the
     *  ms waited (taken from Nano's own timeout: the translator waits for Nano a fixed time), -1 when interrupted
     *  (the translator gave up: Nano should not start) */
    @JvmStatic fun beforeNano(who: String): Long {
        if (asr.get() == 0) {
            if (optionalAsr.get() > 0) Log.i(TAG, "$who did not wait for a comparison-only recognition")
            return 0
        }
        val t0 = System.nanoTime() / 1_000_000   //magi.212: monotonic (a clock change moved the wall-clock deadline)
        val end = t0 + MAX_WAIT_MS
        synchronized(lock) {
            while (asr.get() > 0) {
                val left = end - System.nanoTime() / 1_000_000
                if (left <= 0) break
                try { lock.wait(left) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
            }
        }
        val ms = System.nanoTime() / 1_000_000 - t0
        Log.i(TAG, "$who waited $ms ms for recognition" + if (asr.get() > 0) " (gave up, still busy)" else "")
        Log.i("metrics", "aicore_gate who=$who wait_ms=$ms timeout=${asr.get() > 0}")
        return if (Thread.currentThread().isInterrupted) -1 else ms
    }
}
