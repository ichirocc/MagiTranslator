package nie.translator.rtranslator.bigtr.keeper;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.bigtr.KaggleBatch;
import nie.translator.rtranslator.bigtr.Route;
import nie.translator.rtranslator.bigtr.Ruled;
import nie.translator.rtranslator.jane.ReviewMarks;
import nie.translator.rtranslator.jane.ReviewReason;
import nie.translator.rtranslator.tools.TalkHistory;
import nie.translator.rtranslator.tools.TalkHistoryStore;
import nie.translator.rtranslator.tools.gui.ReviewBox;

/**
 * Kept sentences translated again by the large model ({@link Retranslate}): the user ticks sentences, says yes to
 * their leaving the phone, compares both translations and takes the better ones into the history. Which computer does
 * it is not the user's concern and is not named, except where its key is typed in, once.
 */
public class RetranslateActivity extends Activity {
    private static final int ROWS = 40;
    /** sentences further apart than this belong to another conversation */
    private static final long PAUSE_MS = 30 * 60_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> ticked = new HashSet<>();
    private List<TalkHistoryStore.Entry> entries = new ArrayList<>();
    private boolean loaded, wantsKey;
    private Retranslate.Stage shown;
    private TextView title, text, listTitle;
    private LinearLayout card, list;
    private Button go, other, all;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (loaded && Retranslate.stage() != shown) stageChanged();
            showHead();
            if (loaded) count();
            main.postDelayed(this, 1000);
        }
    };

    public static void open(Context c) { c.startActivity(new Intent(c, RetranslateActivity.class)); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setTitle("会話を訳し直す");
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(16), dp(16), dp(16));
        TextView head = line("会話を訳し直す", 22, R.color.tz_ink);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        body.addView(head);
        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        title = line("", 19, R.color.tz_ink);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card.addView(title);
        text = line("", 15, R.color.tz_ink2);
        card.addView(text);
        body.addView(card, gap(8));
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        listTitle = line("", 15, R.color.tz_ink2);
        bar.addView(listTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        all = button("すべて外す", this::tickAll);
        bar.addView(all);
        body.addView(bar, gap(12));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list, gap(4));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.VERTICAL);
        foot.setPadding(dp(16), dp(8), dp(16), dp(12));
        go = button("", this::go);
        go.setTextSize(18);
        go.setMinHeight(dp(56));
        go.setBackgroundTintList(null);
        go.setBackground(round(R.color.tz_a, 14));
        go.setTextColor(getColor(R.color.tz_on_a));
        foot.addView(go, gap(0));
        other = button("", this::other);
        foot.addView(other, gap(4));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.tz_bg));
        root.setFitsSystemWindows(true);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(foot);
        setContentView(root);
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (loaded) count();   //the option or the model may have changed on the other screen
        main.post(tick);
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(tick);
        super.onPause();
    }

    private void load() {
        TalkHistory.read(this, 1000, read -> {
            if (isFinishing() || isDestroyed()) return;
            List<String> langs = Arrays.asList("ja", "ne", "vi");
            entries = new ArrayList<>();
            for (TalkHistoryStore.Entry e : read.entries)
                if (!e.photo && e.row.source != null && !e.row.source.trim().isEmpty() && e.row.source.length() <= 500
                        && langs.contains(e.row.from) && langs.contains(e.row.to) && !e.row.from.equals(e.row.to)) entries.add(e);
            loaded = true;
            Retranslate.resume(this, ruled(entries, null));
            stageChanged();
            showHead();
        });
    }

    private static String id(TalkHistoryStore.Entry e) { return "t" + e.row.time + (e.row.mine ? "m" : "p") + "-" + e.row.to; }

    /** the kept sentences for the way out and back; {@code only}: these, null: all */
    private static List<Ruled.Row> ruled(List<TalkHistoryStore.Entry> from, Set<String> only) {
        List<Ruled.Row> out = new ArrayList<>();
        for (TalkHistoryStore.Entry e : from)
            if (e.row.text != null && (only == null || only.contains(id(e)))) out.add(new Ruled.Row(id(e), e.row.from, e.row.to, e.row.source.trim(), e.row.text));
        return out;
    }

    private static boolean done() { return Retranslate.stage() == Retranslate.Stage.DONE; }

    /** the rows on the screen: the newest ones to pick from, or those that came back */
    private List<TalkHistoryStore.Entry> rows() {
        List<TalkHistoryStore.Entry> out = new ArrayList<>();
        Map<String, String> texts = Retranslate.texts();
        if (done()) { for (TalkHistoryStore.Entry e : entries) if (texts.containsKey(id(e))) out.add(e); }
        else out.addAll(entries.subList(Math.max(0, entries.size() - ROWS), entries.size()));
        return out;
    }

    /** the title to check the new translation by, 0 for none */
    private static int check(TalkHistoryStore.Entry e, String better) {
        ReviewReason r = ReviewReason.of(e.row.from, e.row.to, e.row.source, better);
        return r != null ? ReviewBox.title(r) : ReviewMarks.isMarked(better) ? R.string.review_other : 0;
    }

    private boolean same(TalkHistoryStore.Entry e) { return Retranslate.texts().get(id(e)).trim().equals(e.row.text == null ? "" : e.row.text.trim()); }

    private void stageChanged() {
        boolean fresh = shown == null || done() != (shown == Retranslate.Stage.DONE);
        shown = Retranslate.stage();
        List<TalkHistoryStore.Entry> rows = rows();
        if (fresh) {
            ticked.clear();
            if (done()) {
                for (TalkHistoryStore.Entry e : rows) if (!same(e) && check(e, Retranslate.texts().get(id(e))) == 0) ticked.add(id(e));
            } else {   //the last conversation
                for (int i = rows.size() - 1; i >= 0; i--) {
                    if (i + 1 < rows.size() && rows.get(i + 1).row.time - rows.get(i).row.time > PAUSE_MS) break;
                    ticked.add(id(rows.get(i)));
                }
            }
        }
        list.removeAllViews();
        for (TalkHistoryStore.Entry e : rows) list.addView(row(e), gap(8));
        listTitle.setText(done() ? "替える文を選ぶ" : "訳し直す文を選ぶ");
        int see = rows.isEmpty() || Retranslate.busy() ? View.GONE : View.VISIBLE;
        listTitle.setVisibility(see);
        all.setVisibility(see);
        list.setVisibility(Retranslate.busy() ? View.GONE : View.VISIBLE);
        count();
    }

    private View row(TalkHistoryStore.Entry e) {
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(4), dp(8), dp(12), dp(8));
        box.setBackground(round(R.color.tz_surface, 12));
        final String id = id(e);
        CheckBox tick = new CheckBox(this);
        tick.setMinWidth(dp(48));
        tick.setMinHeight(dp(48));
        tick.setChecked(ticked.contains(id));
        tick.setContentDescription(e.row.source);
        tick.setOnCheckedChangeListener((v, on) -> {
            if (on) ticked.add(id); else ticked.remove(id);
            count();
        });
        box.addView(tick);
        LinearLayout lines = new LinearLayout(this);
        lines.setOrientation(LinearLayout.VERTICAL);
        lines.addView(line(e.row.source, 15, R.color.tz_ink2));
        if (!done()) lines.addView(line(e.row.text, 17, R.color.tz_ink));
        else {
            String better = Retranslate.texts().get(id);
            if (same(e)) {
                lines.addView(line(better, 17, R.color.tz_ink));
                lines.addView(line("前と同じ訳です", 14, R.color.tz_ink2));
                tick.setEnabled(false);
            } else {
                lines.addView(line("いまの訳: " + e.row.text, 15, R.color.tz_ink2));
                lines.addView(line("新しい訳: " + better, 17, R.color.tz_a_text));
                int check = check(e, better);
                if (check != 0) lines.addView(line(getString(check), 14, R.color.tz_error));
            }
        }
        box.addView(lines, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (tick.isEnabled()) box.setOnClickListener(v -> tick.toggle());
        return box;
    }

    private void tickAll() {
        boolean off = !ticked.isEmpty();
        ticked.clear();
        if (!off) for (TalkHistoryStore.Entry e : rows()) if (!done() || !same(e)) ticked.add(id(e));
        for (int i = 0; i < list.getChildCount(); i++) {
            CheckBox c = (CheckBox) ((ViewGroup) list.getChildAt(i)).getChildAt(0);
            if (c.isEnabled()) c.setChecked(!off);
        }
        count();
    }

    private void count() {
        put(all, ticked.isEmpty() ? "すべて選ぶ" : "すべて外す");
        wantsKey = false;
        boolean start = false;
        Route route = Retranslate.route(this);
        if (Retranslate.next(this) == null && !done()) {
            if (route == Route.COLAB) start = true;
            else wantsKey = !BigTrMode.there();
        }
        put(go, start ? "大きなモデルを始める" : wantsKey ? "最初の設定をする" : done() ? ticked.size() + " 文をこの訳に替える" : ticked.size() + " 文を訳し直す");
        boolean can = start || wantsKey || !ticked.isEmpty() && (done() || Retranslate.next(this) != null && !Retranslate.mayRun(this));
        go.setEnabled(can);
        go.setAlpha(can ? 1 : 0.5f);
        go.setVisibility(Retranslate.busy() || entries.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showHead() {
        if (!loaded) return;
        Retranslate.Stage s = Retranslate.stage();
        String t, x, o = "";
        long min = Retranslate.sinceMs(this) / 60_000;
        String since = min > 0 ? "始めてから " + min + " 分たちました。" : "";
        String leave = "この画面を閉じて、会話を続けてかまいません。";
        switch (s) {
            case SENDING: t = "送っています"; x = leave; break;
            case WAITING: t = "準備を待っています"; x = since + "数分から 20 分ほどかかる見込みです。" + leave; o = "待つのをやめる"; break;
            case RUNNING: t = "訳しています"; x = since + leave; o = "待つのをやめる"; break;
            case DONE:
                t = "訳が届きました";
                x = Retranslate.why().isEmpty() ? "いまの訳と比べて、よい方を選んでください。" : "一部だけ届きました。" + Retranslate.why();
                o = "替えずに終わる";
                break;
            case FAILED:
                t = "訳し直せませんでした";
                x = Retranslate.why() + "\nいまの訳はそのまま残っています。"
                        + (!BigTrMode.on() && Retranslate.route(this) == Route.AUTO && !Retranslate.mayRun(this) ? "「高精度の訳」を始めると、そちらのモデルで訳し直せます。" : "");
                o = Retranslate.kept(this) ? "もう一度受け取る" : "";
                break;
            default:
                t = entries.isEmpty() ? "訳し直せる会話がありません" : "大きなモデルで訳し直せます";
                x = entries.isEmpty() ? "会話の履歴に文が残ると、ここで選べます。" : use();
                o = Retranslate.kept(this) ? "前の回の訳を受け取る" : "";
        }
        put(title, t);
        put(text, x);
        card.setBackground(round(s == Retranslate.Stage.FAILED ? R.color.tz_warn_soft : R.color.tz_surface, 16));
        put(other, o);
        other.setVisibility(o.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** which model it will be; it says so when a better one waits behind the one that is on */
    private String use() {
        String then = "届いた訳は、比べてから替えられます。";
        if (BigTrMode.there() && !BigTrMode.on()) return "「高精度の訳」を片付けています。1 分ほどで訳し直せます。";
        if (!BigTrMode.on()) return "スマホの中のモデルより大きなモデルが訳します。" + then;
        if (Retranslate.route(this) == Route.KAGGLE) return "「高精度の訳」を使っている間は訳し直せません。終わってから、もう一度開いてください。";
        if (!BigTrMode.usable()) return "大きなモデルの準備が終わると、訳し直せます。";
        return "いま動いている " + BigTrMode.chosenName(this) + " が訳します。" + then
                + (KaggleBatch.MODEL.equals(BigTrMode.chosen(this)) || Retranslate.route(this) == Route.COLAB ? ""
                : "\n" + KaggleBatch.MODEL_NAME + " で訳し直すときは、先に「高精度の訳」を終えてください。");
    }

    private void go() {
        if (Retranslate.busy()) return;
        if (done()) { take(); return; }
        if (wantsKey) {
            askKey();
            return;
        }
        if (Retranslate.next(this) == null) { BigTrDetailActivity.open(this, false); return; }
        List<Ruled.Row> items = ruled(rows(), ticked);
        if (items.isEmpty()) return;
        if (Retranslate.allowed(this)) { send(items); return; }
        new AlertDialog.Builder(this).setTitle("選んだ文をスマホの外へ送りますか")
                .setMessage("大きなモデルは、あなた専用の外の計算機で動きます。選んだ文は、人の名前や施設の名前もそのまま届きます。\n\nたずねるのは今回だけです。次からは、ボタンを押すとすぐに送ります。")
                .setPositiveButton("送る", (d, w) -> { Retranslate.allow(this); send(items); })
                .setNegativeButton("やめる", null).show();
    }

    private void send(List<Ruled.Row> items) {
        Retranslate.start(this, items);
        stageChanged();
        showHead();
    }

    private void other() {
        if (Retranslate.busy()) Retranslate.stopWaiting();
        else if (done()) { Retranslate.finish(this); stageChanged(); showHead(); }
        else Retranslate.resume(this, ruled(entries, null));
    }

    private void take() {
        int n = 0;
        for (TalkHistoryStore.Entry e : rows()) if (ticked.contains(id(e))) { TalkHistory.replace(this, e, Retranslate.texts().get(id(e))); n++; }
        Retranslate.finish(this);
        Toast.makeText(this, "履歴の " + n + " 文を新しい訳に替えました", Toast.LENGTH_LONG).show();
        load();
    }

    /** typed in once by whoever sets the phone up; the only place where the other side has a name */
    private void askKey() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText user = new EditText(this), key = new EditText(this);
        user.setHint("Kaggle の利用者名");
        user.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        key.setHint("Kaggle の鍵");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        for (EditText e : new EditText[]{user, key}) { e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO); box.addView(e); }
        new AlertDialog.Builder(this).setTitle("最初の設定（1 回だけ）")
                .setMessage("鍵はこの端末の中だけに、暗号化して保管します。記録には書きません。")
                .setView(box)
                .setPositiveButton("保管する", (d, w) -> {
                    String u = user.getText().toString().trim(), k = key.getText().toString().trim(), say = "保管しました";
                    if (k.isEmpty() || !u.matches("[A-Za-z0-9_-]+")) say = "利用者名と鍵を入れてください";
                    else try { KaggleKey.store(this, u, k); } catch (Exception e) { say = "保管できませんでした"; }
                    Toast.makeText(this, say, Toast.LENGTH_LONG).show();
                    count();
                })
                .setNegativeButton("やめる", null).show();
    }

    private static void put(TextView t, String s) { if (!s.contentEquals(t.getText())) t.setText(s); }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(top);
        return p;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(getColor(color));
        d.setCornerRadius(dp(radius));
        return d;
    }

    private TextView line(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(getColor(color));
        t.setPadding(0, dp(3), 0, dp(3));
        return t;
    }

    private Button button(String label, Runnable r) {
        Button bt = new Button(this);
        bt.setText(label);
        bt.setAllCaps(false);
        bt.setTextSize(16);
        bt.setMinHeight(dp(48));
        bt.setBackgroundTintList(ColorStateList.valueOf(getColor(R.color.tz_surface2)));
        bt.setTextColor(getColor(R.color.tz_ink));
        bt.setOnClickListener(v -> r.run());
        return bt;
    }
}
