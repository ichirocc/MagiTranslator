package nie.translator.rtranslator.settings;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.fragment.app.Fragment;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import nie.translator.rtranslator.bigtr.KaggleJob;
import nie.translator.rtranslator.bigtr.keeper.KaggleKey;

/** Trial screen, "Kaggle の道を試す": the batch road of the high-accuracy mode tried without a GPU. Four made-up
 *  sentences go to a private script on the user's own Kaggle account, which answers them by echo; the screen shows
 *  each step and how long it took. Nothing the user said is sent. */
public final class KaggleTrial {
    private KaggleTrial() {}

    private static final String TAG = "bigtr_kaggle", SCRIPT = "bigtr_kaggle_echo.py";
    private static volatile boolean running;
    /** the lines of the last trial since the app started: shown again when its window was closed before the end */
    private static volatile String last;

    private static String mark() {
        byte[] b = new byte[8];
        new java.security.SecureRandom().nextBytes(b);
        StringBuilder m = new StringBuilder();
        for (byte x : b) m.append(String.format("%02x", x & 0xff));
        return m.toString();
    }

    static void open(Fragment f) {
        Context c = f.requireContext();
        if (running) { android.widget.Toast.makeText(c, "いま試しています", android.widget.Toast.LENGTH_SHORT).show(); return; }
        if (!KaggleKey.stored(c) || KaggleKey.key(c) == null) { ask(c); return; }
        new AlertDialog.Builder(c).setTitle("Kaggle の道を試す")
                .setMessage("作り物の例文 4 つを、あなたの Kaggle の非公開のスクリプトに置いて動かし、答えを受け取ります。GPU は使いません。話した文は送りません。ふつう 1 分ほどです。\n\n利用者名: " + KaggleKey.user(c) + (last == null ? "" : "\n\n前の結果:\n" + last))
                .setPositiveButton("試す", (d, w) -> run(c))
                .setNeutralButton("鍵を消す", (d, w) -> KaggleKey.forget(c))
                .setNegativeButton("閉じる", null).show();
    }

    public static void ask(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * c.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        EditText user = new EditText(c), key = new EditText(c);
        user.setHint("Kaggle の利用者名");
        user.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        key.setHint("Kaggle の鍵");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        for (EditText e : new EditText[]{user, key}) { e.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO); box.addView(e); }
        new AlertDialog.Builder(c).setTitle("Kaggle の鍵を入れる")
                .setMessage("鍵はこの端末の中だけに、暗号化して保管します。記録には書きません。")
                .setView(box)
                .setPositiveButton("保管する", (d, w) -> {
                    String u = user.getText().toString().trim(), k = key.getText().toString().trim();
                    if (u.isEmpty() || k.isEmpty() || !u.matches("[A-Za-z0-9_-]+")) { toast(c, "利用者名と鍵を入れてください"); return; }
                    try { KaggleKey.store(c, u, k); toast(c, "保管しました。もう一度押すと試せます"); }
                    catch (Exception e) { toast(c, "保管できませんでした"); Log.w(TAG, "key not stored: " + e.getClass().getSimpleName()); }
                })
                .setNegativeButton("やめる", null).show();
    }

    private static void toast(Context c, String s) { android.widget.Toast.makeText(c, s, android.widget.Toast.LENGTH_LONG).show(); }

    private static void run(Context c) {
        Context app = c.getApplicationContext();
        String user = KaggleKey.user(app), key = KaggleKey.key(app);
        if (key == null) { toast(c, "鍵を読めません。入れ直してください"); return; }
        StringBuilder text = new StringBuilder("始めます…");
        boolean[] gaveUp = {false};
        AlertDialog dialog = new AlertDialog.Builder(c).setTitle("Kaggle の道を試す").setMessage(text)
                .setNegativeButton("やめる", (d, w) -> gaveUp[0] = true).setCancelable(false).show();
        Handler main = new Handler(Looper.getMainLooper());
        KaggleJob.Listener say = line -> main.post(() -> {
            text.append('\n').append(line);
            last = text.toString();
            if (dialog.isShowing()) dialog.setMessage(text.toString());
        });
        running = true;
        new Thread(() -> {
            long t0 = System.currentTimeMillis();
            KaggleJob.Result r;
            try {
                String script;
                try (InputStream in = app.getAssets().open(SCRIPT)) { script = new String(all(in), StandardCharsets.UTF_8); }
                r = KaggleJob.run(KaggleTrial::call, new KaggleJob.Clock() {
                    @Override public long now() { return System.currentTimeMillis(); }
                    @Override public boolean sleep(long ms) {
                        for (long left = ms; left > 0 && !gaveUp[0]; left -= 500) {
                            try { Thread.sleep(500); } catch (InterruptedException e) { return false; }
                        }
                        return !gaveUp[0];
                    }
                }, user, key, script, mark(), say);
            } catch (Exception e) {
                r = new KaggleJob.Result();
                r.failure = "始められませんでした（" + e.getClass().getSimpleName() + "）";
            } finally {
                running = false;
            }
            long all = System.currentTimeMillis() - t0;
            Log.i(TAG, "trial: pushed " + r.pushed + " " + r.pushMs + " ms, finished " + r.finished + " " + r.runMs + " ms, fetched " + r.fetched
                    + " " + r.fetchMs + " ms, answers " + r.answers + ", all " + all + " ms");
            say.step(r.ok() ? "できました。全部で " + all / 1000 + " 秒" : "できませんでした: " + r.failure);
            main.post(() -> { if (dialog.isShowing()) dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setText("閉じる"); });
        }, "kaggleTrial").start();
    }

    /** redirects by hand: the key goes to Kaggle's own host only (the answer file is served from elsewhere) */
    public static KaggleJob.Reply call(String method, String url, String auth, String body) throws Exception {
        String at = url;
        for (int hop = 0; hop < 5; hop++) {
            URL u = new URL(at);
            if (!"https".equals(u.getProtocol())) throw new java.io.IOException("not https");
            HttpURLConnection h = (HttpURLConnection) u.openConnection();
            h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(20_000);
            h.setReadTimeout(60_000);
            h.setRequestMethod(hop == 0 ? method : "GET");
            if ("www.kaggle.com".equals(u.getHost())) h.setRequestProperty("Authorization", auth);
            h.setRequestProperty("Accept", "application/json");
            h.setRequestProperty("User-Agent", "kaggle-api/v1.7.0");   //the client the calls were checked with on the real Kaggle
            if (hop == 0 && body != null) {
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", "application/json");
                h.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
            }
            try {
                int code = h.getResponseCode();
                String to = h.getHeaderField("Location");
                if (code / 100 == 3 && to != null) { at = new URL(u, to).toString(); continue; }
                InputStream in = code / 100 == 2 ? h.getInputStream() : h.getErrorStream();
                return new KaggleJob.Reply(code, in == null ? "" : new String(all(in), StandardCharsets.UTF_8));
            } finally {
                h.disconnect();
            }
        }
        throw new java.io.IOException("too many redirects");
    }

    public static byte[] all(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0 && o.size() < 4_000_000; ) o.write(b, 0, n);
        return o.toByteArray();
    }
}
