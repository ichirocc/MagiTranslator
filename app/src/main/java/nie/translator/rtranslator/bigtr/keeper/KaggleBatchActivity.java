package nie.translator.rtranslator.bigtr.keeper;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.bigtr.KaggleBatch;
import nie.translator.rtranslator.bigtr.KaggleJob;
import nie.translator.rtranslator.settings.KaggleTrial;
import nie.translator.rtranslator.tools.TalkHistory;
import nie.translator.rtranslator.tools.TalkHistoryStore;

/**
 * Sentences translated again by the large model, together, on the user's own Kaggle account: made-up examples, or
 * sentences the user picks from the talk history. Before anything is sent the user is told how many sentences go there
 * and how much of the week's GPU time they can use, and says yes. The run goes on over there when the app is closed:
 * its number is kept, so its translations can be fetched later. The record gets counts and reasons, never a sentence.
 */
public class KaggleBatchActivity extends Activity {
    private static final int ROWS = 40;
    private static final String PREFS = "bigtr_kaggle_run", JOB = "job", MIN = "min", AT = "at";
    /** a file over there is asked for this long after the put at most */
    private static final long KEPT_MS = 24 * 3600_000L;

    /** one row of the screen: what was said, the phone's translation (null: an example), the large model's (null: none yet) */
    private static final class Row {
        final KaggleBatch.Item item;
        final String own;
        Row(KaggleBatch.Item item, String own) { this.item = item; this.own = own; }
    }

    //one run at a time; it outlives the screen
    private static volatile boolean running, gaveUp;
    private static volatile String status = "";
    private static volatile Map<String, String> texts = new HashMap<>();
    private static volatile List<Row> rows = new ArrayList<>();
    private static volatile int version;

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView state;
    private Button examples, talk, again, stop;
    private LinearLayout list;
    private int shown = -1;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            show();
            main.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setTitle("まとめて訳し直す");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
        TextView head = line("まとめて訳し直す", 22, R.color.tz_ink);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(head);
        root.addView(line("あなたの Kaggle で、大きなモデル（" + KaggleBatch.MODEL_NAME + "）が訳します。会話の途中では使えません。結果が出るまで数分から 20 分ほどかかる見込みです。", 15, R.color.tz_ink2));
        state = line("", 17, R.color.tz_ink);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(state);
        examples = button("例文 4 つで試す", () -> confirm(examples(), false));
        root.addView(examples, gap(8));
        talk = button("会話の履歴から選ぶ", this::choose);
        root.addView(talk, gap(4));
        again = button("前の回の訳を受け取る", this::fetchKept);
        root.addView(again, gap(4));
        stop = button("待つのをやめる", () -> gaveUp = true);
        root.addView(stop, gap(4));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list, gap(12));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(getColor(R.color.tz_bg));
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        main.post(tick);
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(tick);
        super.onPause();
    }

    private void show() {
        String s = status.isEmpty() ? "まだ送っていません" : status;
        if (!s.contentEquals(state.getText())) state.setText(s);
        examples.setVisibility(running ? View.GONE : View.VISIBLE);
        talk.setVisibility(running ? View.GONE : View.VISIBLE);
        again.setVisibility(!running && kept(this) != null ? View.VISIBLE : View.GONE);
        stop.setVisibility(running ? View.VISIBLE : View.GONE);
        if (shown == version) return;
        shown = version;
        list.removeAllViews();
        Map<String, String> t = texts;
        for (Row r : rows) {
            String there = t.get(r.item.id);
            list.addView(line(r.item.text, 16, R.color.tz_ink));
            if (r.own != null) list.addView(line("スマホ: " + r.own, 15, R.color.tz_ink2));
            TextView big = line("大きなモデル: " + (there == null ? running ? "待っています" : "訳がありません" : there), 16, there == null ? R.color.tz_ink3 : R.color.tz_a_text);
            big.setTextIsSelectable(true);
            LinearLayout.LayoutParams p = gap(0);
            p.bottomMargin = dp(12);
            list.addView(big, p);
        }
    }

    private static List<Row> examples() {
        String[][] s = {{"ja", "ne", "明日の朝は九時に来てください。"}, {"ja", "vi", "昼ごはんは食べましたか。"}, {"ne", "ja", "म भोलि बिहान आउँछु।"}, {"vi", "ja", "Tôi hơi mệt một chút."}};
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < s.length; i++) out.add(new Row(new KaggleBatch.Item("s" + i, s[i][0], s[i][1], s[i][2]), null));
        return out;
    }

    /** the kept sentences that can be translated again, newest first */
    private static List<Row> talkRows(TalkHistoryStore.Read read) {
        List<String> langs = Arrays.asList("ja", "ne", "vi");
        List<Row> out = new ArrayList<>();
        for (int i = read.entries.size() - 1; i >= 0 && out.size() < ROWS; i--) {
            TalkHistoryStore.Entry e = read.entries.get(i);
            if (e.photo || !e.row.done || e.row.source == null || e.row.source.trim().isEmpty() || e.row.source.length() > 500
                    || !langs.contains(e.row.from) || !langs.contains(e.row.to) || e.row.from.equals(e.row.to)) continue;
            out.add(new Row(new KaggleBatch.Item("t" + e.row.time + (e.row.mine ? "m" : "p") + "-" + e.row.to, e.row.from, e.row.to, e.row.source.trim()), e.row.text));
        }
        return out;
    }

    private void choose() {
        TalkHistory.read(this, 200, read -> {
            if (gone()) return;
            List<Row> all = talkRows(read);
            if (all.isEmpty()) { say("履歴に訳し直せる文がありません"); return; }
            CharSequence[] names = new CharSequence[all.size()];
            boolean[] on = new boolean[all.size()];
            for (int i = 0; i < names.length; i++) names[i] = all.get(i).item.text;
            new AlertDialog.Builder(this).setTitle("訳し直す文を選ぶ（新しい順）")
                    .setMultiChoiceItems(names, on, (d, i, c) -> on[i] = c)
                    .setPositiveButton("次へ", (d, w) -> {
                        List<Row> picked = new ArrayList<>();
                        for (int i = 0; i < on.length; i++) if (on[i]) picked.add(0, all.get(i));   //oldest first, as they were said
                        if (picked.isEmpty()) say("文を選んでください");
                        else confirm(picked, true);
                    })
                    .setNegativeButton("やめる", null).show();
        });
    }

    private void confirm(List<Row> picked, boolean said) {
        if (running) return;
        if (!KaggleKey.stored(this) || KaggleKey.key(this) == null) { KaggleTrial.ask(this); return; }
        int min = KaggleBatch.minutes(picked.size());
        new AlertDialog.Builder(this).setTitle((said ? "会話の文 " : "例文 ") + picked.size() + " つを Kaggle へ送りますか")
                .setMessage("あなたの Kaggle の非公開のスクリプトに入れて動かします。GPU は最大 " + min + " 分使います（今週の枠から減ります）。"
                        + (said ? "\n\n選んだ文は、人の名前や施設の名前もそのまま Kaggle に届き、あなたが消すまで残ります。" : "\n\n話した文は送りません。"))
                .setPositiveButton("送る", (d, w) -> start(picked, min))
                .setNegativeButton("やめる", null).show();
    }

    private void start(List<Row> picked, int min) {
        if (running) return;
        final Context app = getApplicationContext();
        final String user = KaggleKey.user(app), key = KaggleKey.key(app);
        if (key == null) { say("鍵を読めません。入れ直してください"); return; }
        final String job = "a" + Long.toString(new java.security.SecureRandom().nextLong() >>> 1, 36);
        begin(picked, "送っています");
        new Thread(() -> {
            try {
                String template;
                try (InputStream in = app.getAssets().open("bigtr_kaggle_batch.py")) { template = new String(KaggleTrial.all(in), StandardCharsets.UTF_8); }
                List<KaggleBatch.Item> items = new ArrayList<>();
                for (Row r : picked) items.add(r.item);
                String body = KaggleBatch.body(template, user, KaggleBatch.lines(items, KaggleBatch.MODEL), KaggleBatch.MODEL, KaggleBatch.REF, min, job);
                note(app, "送る " + items.size() + " 文、上限 " + min + " 分、番号 " + job);
                String why = KaggleBatch.put(KaggleTrial::call, user, key, body);
                if (why != null) { status = "できませんでした: " + why; note(app, why); return; }
                prefs(app).edit().putString(JOB, job).putInt(MIN, min).putLong(AT, System.currentTimeMillis()).apply();
                status = "送りました。動き出すのを待っています";
                fetch(app, user, key, job, min);
            } catch (Exception e) {
                status = "できませんでした（" + e.getClass().getSimpleName() + "）";
                note(app, "失敗 " + e.getClass().getSimpleName());
            } finally {
                running = false;
                version++;
            }
        }, "kaggleBatch").start();
    }

    private void fetchKept() {
        final Context app = getApplicationContext();
        final String user = KaggleKey.user(app), key = KaggleKey.key(app), job = kept(app);
        if (running || job == null) return;
        if (key == null) { KaggleTrial.ask(this); return; }
        final int min = prefs(app).getInt(MIN, KaggleBatch.MAX_MIN);
        //the sentences are not kept with the number: they are found in the history again by their own numbers
        TalkHistory.read(this, 1000, read -> {
            if (running) return;
            List<Row> known = new ArrayList<>(rows), all = talkRows(read);
            all.addAll(examples());
            begin(known, "前の回を見ています");
            new Thread(() -> {
                try {
                    fetch(app, user, key, job, min);
                    if (known.isEmpty()) {
                        List<Row> found = new ArrayList<>();
                        for (Row r : all) if (texts.containsKey(r.item.id)) found.add(r);
                        rows = found;
                    }
                } finally {
                    running = false;
                    version++;
                }
            }, "kaggleBatch").start();
        });
    }

    private static void begin(List<Row> r, String s) {
        gaveUp = false;
        running = true;
        texts = new HashMap<>();
        rows = r;
        status = s;
        version++;
    }

    private static void fetch(Context app, String user, String key, String job, int min) {
        KaggleBatch.Result r = KaggleBatch.fetch(KaggleTrial::call, new KaggleJob.Clock() {
            @Override public long now() { return android.os.SystemClock.elapsedRealtime(); }
            @Override public boolean sleep(long ms) {
                for (long left = ms; left > 0 && !gaveUp; left -= 500) android.os.SystemClock.sleep(500);
                return !gaveUp;
            }
        }, user, key, job, (min + 30) * 60_000L, s -> { status = s; note(app, s); });
        texts = r.texts;
        String count = r.texts.isEmpty() ? "" : r.texts.size() + " 文の訳を受け取りました（" + Math.max(1, Math.round(r.ms / 60_000f)) + " 分）";
        status = r.failure == null ? count : (count.isEmpty() ? "" : count + "。") + r.failure;
        note(app, "段 " + r.stage + "、訳 " + r.texts.size() + " 文、" + r.ms / 1000 + " 秒" + (r.failure == null ? "" : "、" + r.failure));
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, MODE_PRIVATE); }

    /** the number of the run put last, null: none in the last day */
    private static String kept(Context c) {
        return System.currentTimeMillis() - prefs(c).getLong(AT, 0) < KEPT_MS ? prefs(c).getString(JOB, null) : null;
    }

    private static void note(Context app, String s) {
        KeepLog.get(app).add("まとめ訳: " + s);
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(top);
        return p;
    }

    private TextView line(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(getColor(color));
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private Button button(String label, Runnable r) {
        Button bt = new Button(this);
        bt.setText(label);
        bt.setAllCaps(false);
        bt.setTextSize(16);
        bt.setMinHeight(dp(52));
        bt.setBackgroundTintList(ColorStateList.valueOf(getColor(R.color.tz_surface2)));
        bt.setTextColor(getColor(R.color.tz_ink));
        bt.setOnClickListener(v -> r.run());
        return bt;
    }

    private void say(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private boolean gone() { return isFinishing() || isDestroyed(); }

    static void open(Context c) { c.startActivity(new Intent(c, KaggleBatchActivity.class)); }
}
