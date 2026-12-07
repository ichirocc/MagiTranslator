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

    /** magi.191: a recognition is queued or running now */
    @JvmStatic fun asrBusy(): Boolean = asr.get() > 0

    @JvmStatic fun asrDone() {
        //desk review magi.170: no set(0) here, it could wipe out a recognition queued in between
        if (asr.decrementAndGet() == 0) synchronized(lock) { lock.notifyAll() }
    }

    /** called by Nano before it starts: waits while recognition is queued or running; logs the wait. Returns the
     *  ms waited (taken from Nano's own timeout: the translator waits for Nano a fixed time), -1 when interrupted
     *  (the translator gave up: Nano should not start) */
    @JvmStatic fun beforeNano(who: String): Long {
        if (asr.get() == 0) return 0
        val t0 = System.currentTimeMillis()
        val end = t0 + MAX_WAIT_MS
        synchronized(lock) {
            while (asr.get() > 0) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) break
                try { lock.wait(left) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
            }
        }
        val ms = System.currentTimeMillis() - t0
        Log.i(TAG, "$who waited $ms ms for recognition" + if (asr.get() > 0) " (gave up, still busy)" else "")
        Log.i("metrics", "aicore_gate who=$who wait_ms=$ms timeout=${asr.get() > 0}")
        return if (Thread.currentThread().isInterrupted) -1 else ms
    }
}
