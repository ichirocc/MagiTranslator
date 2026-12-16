package nie.translator.rtranslator.tools;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import nie.translator.rtranslator.voice_translation.neural_networks.voice.SceneFeatures;

/**
 * magi.362: setting "sceneLog" (off by default): the background sound of each recorded part (level, rumble, SNR,
 * a voice behind the speaker) and a guessed scene in the log, tag "scene", to read against the misrecognitions.
 * Measurement only: worked out on its own thread after the part is handed to the recognizer, and nothing reads it back.
 * Numbers only: no audio is kept and no text is written.
 */
public final class SceneLog {
    public static final String KEY = "sceneLog";
    private static volatile SharedPreferences prefs;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sceneLog");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private SceneLog() {}

    public static void init(Context context) {
        prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
    }

    public static boolean enabled() {
        SharedPreferences p = prefs;
        return p != null && p.getBoolean(KEY, false);
    }

    /** @param what "part" (recognised) or "noise" (not transcribed); the audio is not changed */
    public static void log(float[] audio, int sampleRate, String what) {
        if (audio == null || !enabled()) return;
        final float[] copy = audio.clone();   // the recognizer keeps using its array
        worker.execute(() -> {
            try {
                SceneFeatures s = SceneFeatures.of(copy, sampleRate);
                if (s != null) android.util.Log.i("scene", what + " " + s.line(copy.length * 1000L / sampleRate));
            } catch (RuntimeException e) {
                android.util.Log.w("scene", "not measured: " + e.getClass().getSimpleName());
            }
        });
    }
}
