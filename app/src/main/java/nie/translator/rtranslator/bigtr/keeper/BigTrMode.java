package nie.translator.rtranslator.bigtr.keeper;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import nie.translator.rtranslator.bigtr.BigTr;
import nie.translator.rtranslator.jane.PlamoPrompt;
import nie.translator.rtranslator.jane.PlamoTranslator;

/**
 * High-accuracy mode (setting bigTr, off by default): sentences go to the large model of the notebook the user started
 * in the kept page, and to the phone's own model whenever that gives nothing in time. Nothing is started here: without
 * the kept page (the user opens it), or without the notebook's bridge, every sentence stays on the phone.
 * The log gets counts and reasons only, never a sentence.
 */
public final class BigTrMode {
    private BigTrMode() {}

    public static final String KEY = "bigTr";
    private static final String TAG = "bigtr";
    /** health is asked again this long after it was lost or last seen, while sentences come */
    private static final long HEALTH_EVERY_MS = 15_000;

    private static BigTr client;
    private static Bridge clientBridge;
    private static long healthAt, lastHeard, lastPing;
    private static int utterance;

    /** at the app's start and when the switch changes */
    public static void apply(Context context) {
        final Context app = context.getApplicationContext();
        final SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(app);
        PlamoTranslator.remote = sp.getBoolean(KEY, false) ? (src, tgt, text, conversation) -> complete(app, src, tgt, text, conversation) : null;
    }

    private static synchronized String complete(Context app, String src, String tgt, String text, List<PlamoPrompt.Turn> conversation) {
        Keeper keeper = Keeper.peek();
        Bridge bridge = keeper == null ? null : keeper.bridge();
        if (bridge == null || !bridge.connected()) return null;
        if (client == null || clientBridge != bridge) {
            client = new BigTr(bridge);
            clientBridge = bridge;
            healthAt = 0;
        }
        long now = SystemClock.elapsedRealtime();
        lastHeard = now;
        BigTr.Health h = client.health();
        if ((h == null || !h.ready || now - healthAt > 4 * HEALTH_EVERY_MS) && now - healthAt > HEALTH_EVERY_MS) {
            healthAt = now;
            h = client.refresh();
            Log.i(TAG, "health: " + (h == null ? "none" : h.phase + " model=" + h.modelId + " caps=" + h.caps));
        }
        if (h == null || !h.ready) return null;
        List<Map<String, Object>> history = new ArrayList<>();
        if (conversation != null) {
            for (PlamoPrompt.Turn t : conversation) {
                if (t == null || t.source == null || t.translation == null) continue;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("src", src);
                m.put("text", t.source);
                m.put("tgt", tgt);
                m.put("out", t.translation);
                history.add(m);
            }
        }
        long t0 = SystemClock.elapsedRealtime();
        BigTr.Outcome o = client.translate("u-" + (++utterance), src, tgt, text, null, history, null);
        Log.i(TAG, src + "->" + tgt + " " + BigTr.chars(text) + " chars: " + (o.remote() ? "remote model=" + o.model + " used=" + o.used : "own (" + o.reason + ")")
                + " in " + (SystemClock.elapsedRealtime() - t0) + " ms; " + client.counts());
        if (!o.remote() && ("timeout".equals(o.reason) || "internal".equals(o.reason))) healthAt = SystemClock.elapsedRealtime();   //not asked again at once
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        if (BigTr.pingDue(now, lastHeard, lastPing, pm != null && pm.isInteractive()) && !o.remote()) {
            lastPing = now;
            client.command("ping", null, false);
        } else if (o.remote()) {
            lastPing = now;   //a translation counts as use on the other side
        }
        return o.text;
    }
}
