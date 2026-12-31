package nie.translator.rtranslator.voice_translation.neural_networks;

import nie.translator.rtranslator.voice_translation.neural_networks.voice.GeminiAudioPrep;

/** magi.227 (plain Java, run by the release workflow): AICore limit pauses and Gemini audio preparation */
public class AiCoreBackoffTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    public static void main(String[] args) {
        AiCoreBackoff b = new AiCoreBackoff();
        yes(b.remaining(0) == 0, "no pause at first");
        yes(b.limited(1000) == 30_000L, "first limit: 30 s");
        yes(b.remaining(1000) == 30_000L && b.remaining(31_000) == 0, "30 s, then free");
        yes(b.limited(32_000) == 60_000L, "back soon: 60 s");
        yes(b.limited(95_000) == 120_000L, "again: 120 s");
        yes(b.limited(220_000) == 120_000L, "never above 120 s");
        b.answered();
        yes(b.limited(400_000) == 30_000L, "after an answer: 30 s again");
        yes(b.limited(400_000 + AiCoreBackoff.FORGET_MS + 1) == 30_000L, "5 minutes later: 30 s again");
        AiCoreBackoff c = new AiCoreBackoff();
        c.limited(0);
        c.limited(1000);   // 60 s from 1 s
        yes(c.remaining(20_000) == 41_000L, "a pause is never shortened");
        AiCoreBackoff d = new AiCoreBackoff();
        d.limited(0); d.limited(1000); d.clear();
        yes(d.remaining(2000) == 0 && d.limited(3000) == 30_000L, "power save off: pause cleared, 30 s again");
        AiCoreBackoff h = new AiCoreBackoff();
        h.limited(0, AiCoreBackoff.BATTERY_QUOTA_MS); h.limited(1000); h.clear();
        yes(h.remaining(2000) == 3_598_000L, "power save off: the battery quota's hour stays");
        AiCoreBackoff q = new AiCoreBackoff();
        yes(q.limited(0, AiCoreBackoff.BATTERY_QUOTA_MS) == 3_600_000L && q.remaining(1000) == 3_599_000L, "battery quota: an hour");
        yes(AiCoreBackoff.pauseFor("PER_APP_BATTERY_USE_QUOTA_EXCEEDED", false, false, 0) == 3_600_000L, "battery quota, no retryDelay: 1 h");
        yes(AiCoreBackoff.pauseFor(null, true, false, 120_000) == 120_000L, "battery quota with retryDelay: that");
        yes(AiCoreBackoff.pauseFor("ERROR_TYPE_AICORE_NOT_ENABLED_RUNTIME_LIMITS", false, false, 0) == 0L, "runtime limit: the steps");
        yes(AiCoreBackoff.pauseFor("BUSY", false, true, 5000) == 5000L && AiCoreBackoff.pauseFor("BUSY", false, true, 0) == -1L, "BUSY: shared only with a retryDelay");
        yes(AiCoreBackoff.pauseFor("NO_SPEECH_DETECTED", false, false, 0) == -1L, "other errors: no pause");
        yes(new AiCoreBackoff().limited(0, 5000) == 30_000L, "a short retryDelay: the step is longer");
        yes(AiCoreBackoff.isLimit("error 0 Speech recognition engine is closed due to internal error: ERROR_TYPE_AICORE_NOT_ENABLED_RUNTIME_LIMITS"), "runtime limit text");
        yes(AiCoreBackoff.isLimit("PER_APP_BATTERY_USE_QUOTA_EXCEEDED"), "battery quota");
        yes(!AiCoreBackoff.isLimit("BUSY") && !AiCoreBackoff.isLimit("ERROR_TYPE_NO_SPEECH_DETECTED") && !AiCoreBackoff.isLimit(null), "busy, no speech: not a limit");

        yes(GeminiAudioPrep.gain(0.1f) == 4f, "quiet 0.1: 4x");
        yes(GeminiAudioPrep.gain(0.25f) == 2f, "0.25: 2x");
        yes(GeminiAudioPrep.gain(0.5f) == 1f && GeminiAudioPrep.gain(0.01f) == 1f, "loud or near silence: as it is");
        float[] in = {0.1f, -0.05f, Float.NaN};
        float[] out = GeminiAudioPrep.apply(in);
        yes(out.length == 3 + GeminiAudioPrep.LEAD_SAMPLES + GeminiAudioPrep.TRAIL_SAMPLES, "padded 150 + 250 ms");
        int s = GeminiAudioPrep.LEAD_SAMPLES;
        yes(out[0] == 0f && out[s - 1] == 0f && out[out.length - 1] == 0f, "silence around");
        yes(Math.abs(out[s] - 0.4f) < 1e-6 && Math.abs(out[s + 1] + 0.2f) < 1e-6 && out[s + 2] == 0f, "raised 4x, NaN -> 0");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
