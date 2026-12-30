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
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.bigtr.Guide;
import nie.translator.rtranslator.bigtr.Route;
import nie.translator.rtranslator.bigtr.Where;

/**
 * The screen of the high-accuracy mode: the four steps, what is going on now, and one large button that goes on
 * ({@link Guide} decides which); below it the model, more time and the end. The list of models opens by itself once the
 * page answers and none was chosen before ({@link #CHOOSE}). Every button is the user's own tap: no model is chosen for
 * them, and nothing is sent when they leave the list without choosing.
 */
public class BigTrDetailActivity extends Activity {
    public static final String CHOOSE = "choose";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView[] steps = new TextView[Guide.STEPS.length];
    private TextView title, text, after, idleTitle;
    private Button go, choose, longer, end, page, look, route, where;
    private LinearLayout card, idleRow, more;
    private Button details;
    private ProgressBar bar;
    private boolean opened;
    private Guide.Act act = Guide.Act.NONE;
    private boolean asking;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            show();
            main.postDelayed(this, 1000);
        }
    };

    public static void open(Context context, boolean choose) {
        Intent i = new Intent(context, BigTrDetailActivity.class).putExtra(CHOOSE, choose).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (!(context instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setTitle("高精度の訳");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
        TextView head = line("高精度の訳", 22, R.color.tz_ink);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(head);

        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < steps.length; i++) {
            TextView t = line((i + 1) + " " + Guide.STEPS[i], 14, R.color.tz_ink3);
            t.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            at.setMarginEnd(i + 1 < steps.length ? dp(6) : 0);
            row.addView(t, at);
            steps[i] = t;
        }
        root.addView(row, gap(8));

        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(16));
        title = line("", 20, R.color.tz_ink);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card.addView(title);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(ColorStateList.valueOf(getColor(R.color.tz_a)));
        card.addView(bar, gap(4));
        text = line("", 16, R.color.tz_ink2);
        text.setLineSpacing(0, 1.2f);
        card.addView(text);
        go = button("", this::go);
        go.setTextSize(18);
        go.setMinHeight(dp(56));
        go.setBackground(round(R.color.tz_a, 14));
        go.setTextColor(getColor(R.color.tz_on_a));
        card.addView(go, gap(8));
        root.addView(card, gap(12));

        where = button("", this::chooseWhere);
        root.addView(where, gap(12));
        after = line("", 15, R.color.tz_ink2);
        root.addView(after);
        look = button("ページで、終わったか確かめる", this::openPage);
        root.addView(look);
        choose = button("モデルを選び直す", this::chooseModel);
        root.addView(choose, gap(12));
        longer = button("30 分延ばす", this::extend);
        root.addView(longer, gap(4));
        root.addView(button("会話の履歴を訳し直す", () -> RetranslateActivity.open(this)), gap(4));
        details = button("", () -> { opened = !opened; show(); });
        root.addView(details, gap(12));
        more = new LinearLayout(this);
        more.setOrientation(LinearLayout.VERTICAL);
        root.addView(more);
        idleTitle = line("使わないときに自動で終わるまで", 14, R.color.tz_ink2);
        more.addView(idleTitle, gap(8));
        idleRow = new LinearLayout(this);
        for (final int min : new int[]{10, 30, 60}) {
            Button bt = button(min + " 分", () -> set("idle_min", min, "使わないと " + min + " 分で終わります"));
            idleRow.addView(bt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        more.addView(idleRow);
        page = button("ページを見る", this::openPage);
        more.addView(page, gap(4));
        route = button("", this::chooseRoute);
        more.addView(route, gap(4));
        more.addView(button("記録を見る・共有する", () -> KeeperActivity.showLog(this)), gap(4));
        end = button("高精度の訳を終わる", this::askEnd);
        end.setTextColor(getColor(R.color.tz_error));
        root.addView(end, gap(12));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(getColor(R.color.tz_bg));
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);
        if (b == null) asked(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        asked(i);
    }

    /** the page answered and no model was chosen before: the list comes next by itself */
    private void asked(Intent i) {
        if (i.getBooleanExtra(CHOOSE, false) && BigTrMode.on() && BigTrMode.connected()) chooseModel();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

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
        t.setPadding(0, dp(6), 0, dp(6));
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

    private void show() {
        Guide g = BigTrMode.guide(this);
        act = g.act;
        put(title, g.title);
        put(text, g.text);
        put(go, g.button);
        go.setVisibility(g.act == Guide.Act.NONE ? View.GONE : View.VISIBLE);
        card.setBackground(round(g.warn ? R.color.tz_warn_soft : R.color.tz_surface, 16));
        for (int i = 0; i < steps.length; i++) {
            boolean now = i == g.step, done = i < g.step;
            put(steps[i], (done ? "✓ " : (i + 1) + " ") + Guide.STEPS[i]);
            steps[i].setBackground(round(now ? R.color.tz_a : done ? R.color.tz_a_soft : R.color.tz_surface2, 10));
            steps[i].setTextColor(getColor(now ? R.color.tz_on_a : done ? R.color.tz_a_text : R.color.tz_ink3));
        }
        String stopped = BigTrMode.afterStop();
        put(after, stopped == null ? "" : stopped);
        after.setVisibility(stopped == null ? View.GONE : View.VISIBLE);
        look.setVisibility(after.getVisibility());
        boolean on = BigTrMode.on(), there = on && BigTrMode.connected();
        int shown = there ? View.VISIBLE : View.GONE;
        choose.setVisibility(there && g.act != Guide.Act.CHOOSE ? View.VISIBLE : View.GONE);
        longer.setVisibility(there && g.step == 3 ? View.VISIBLE : View.GONE);
        idleTitle.setVisibility(shown);
        idleRow.setVisibility(shown);
        put(choose, BigTrMode.preparing() ? "準備をやめて、別のモデルにする" : "別のモデルに替える");
        bar.setVisibility(g.percent < 0 ? View.GONE : View.VISIBLE);
        bar.setProgress(Math.max(0, g.percent));
        put(details, opened ? "くわしい設定を閉じる ▲" : "くわしい設定 ▼");
        more.setVisibility(opened ? View.VISIBLE : View.GONE);
        put(where, "会話中の訳: " + BigTrMode.where(this).label);
        put(route, "使う先: " + Retranslate.route(this).label);
        page.setVisibility(there || stopped != null ? View.VISIBLE : View.GONE);
        end.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    /** only a changed text is set, so that a screen reader does not read it again every second */
    private static void put(TextView t, String s) {
        if (!s.contentEquals(t.getText())) t.setText(s);
    }

    private void go() {
        switch (act) {
            case START:
                if (Retranslate.mayRun(this)) {
                    say("会話の訳し直しが動いています。終わってから始めてください");
                    break;
                }
                if (BigTrMode.where(this) == Where.PHONE) {
                    new AlertDialog.Builder(this).setMessage("会話中の訳が「端末だけ」なので、始めても会話の文は送りません。会話中もサーバーで訳すには、設定を変えてください。")
                            .setPositiveButton("設定を変える", (d, w) -> chooseWhere()).setNegativeButton("戻る", null).show();
                    break;
                }
                if (Retranslate.route(this) == Route.KAGGLE) {
                    new AlertDialog.Builder(this).setMessage("使う先が「Kaggle だけ」なので、会話中はスマホの中のモデルで訳します。Kaggle は会話のあとの訳し直しに使います。会話中も大きなモデルで訳すには、使う先を変えてください。")
                            .setPositiveButton("使う先を変える", (d, w) -> chooseRoute()).setNegativeButton("戻る", null).show();
                    break;
                }
                BigTrMode.switched(this, true);
                if (BigTrMode.waitsForUser()) openPage();
                else if (BigTrMode.chosen(this) == null) chooseModel();
                break;
            case PAGE: openPage(); break;
            case CHOOSE: chooseModel(); break;
            case AGAIN: {
                String id = BigTrMode.chosen(this);
                if (id == null) chooseModel();
                else BigTrMode.prepare(this, id);
                break;
            }
            case TALK:
                startActivity(new Intent(this, nie.translator.rtranslator.voice_translation.VoiceTranslationActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                finish();
                break;
            default:
        }
        show();
    }

    /** the option: the server, the phone, or both; also while a conversation is going on */
    private void chooseWhere() {
        final Where[] all = Where.values();
        CharSequence[] names = new CharSequence[all.length];
        for (int i = 0; i < all.length; i++) names[i] = all[i].label;
        new AlertDialog.Builder(this).setTitle("会話中の訳")
                .setSingleChoiceItems(names, BigTrMode.where(this).ordinal(), (d, i) -> {
                    BigTrMode.where(this, all[i]);
                    d.dismiss();
                    show();
                })
                .setNegativeButton("戻る", null).show();
    }

    /** the option: one place with the other as its fail-safe, or one only */
    private void chooseRoute() {
        if (BigTrMode.on() || Retranslate.busy()) { say("いまの訳が終わってから変えてください"); return; }
        final Route[] all = Route.values();
        CharSequence[] names = new CharSequence[all.length];
        for (int i = 0; i < all.length; i++) names[i] = all[i].label;
        AlertDialog.Builder box = new AlertDialog.Builder(this);
        if (KaggleKey.stored(this)) box.setNeutralButton("Kaggle の鍵を消す", (d, w) -> { KaggleKey.forget(this); say("消しました"); });
        box.setTitle("大きなモデルを使う先")
                .setSingleChoiceItems(names, Retranslate.route(this).ordinal(), (d, i) -> {
                    Retranslate.route(this, all[i]);
                    d.dismiss();
                    show();
                })
                .setNegativeButton("戻る", null).show();
    }

    private void openPage() {
        startActivity(new Intent(this, KeeperActivity.class));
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

    private void say(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private boolean gone() {
        return isFinishing() || isDestroyed();
    }

    /** The list is the other side's, those that can run now first; the model chosen before is only marked. */
    private void chooseModel() {
        if (BigTrMode.waitsForUser()) {   //no list before the page answers
            openPage();
            return;
        }
        if (asking) return;
        asking = true;
        BigTrMode.command("models", null, false, got -> {
            asking = false;
            if (gone()) return;
            Object list = got == null ? null : got.get("models");
            final List<Map<?, ?>> models = new ArrayList<>(), not = new ArrayList<>();
            if (list instanceof List) for (Object o : (List<?>) list) {
                if (!(o instanceof Map) || !(((Map<?, ?>) o).get("id") instanceof String)) continue;
                (Boolean.FALSE.equals(((Map<?, ?>) o).get("fits")) ? not : models).add((Map<?, ?>) o);
            }
            if (models.isEmpty() && not.isEmpty()) {
                new AlertDialog.Builder(this).setTitle("いまは動かせません").setMessage(Guide.NONE_FITS)
                        .setPositiveButton("ページを開く", (d, w) -> openPage()).setNegativeButton("戻る", null).show();
                return;
            }
            if (models.isEmpty()) {
                say("一覧を受け取れませんでした。もう一度押してください");
                return;
            }
            final List<String> rows = new ArrayList<>();
            final int[] picked = {-1};
            for (int i = 0; i < models.size(); i++) {
                boolean mine = models.get(i).get("id").equals(BigTrMode.chosen(this));
                rows.add(row(models.get(i)) + (!mine ? "" : BigTrMode.preparing() ? "\n→ いま準備しています" : BigTrMode.usable() ? "\n→ いま使っています" : ""));
                if (mine) picked[0] = i;
            }
            ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_single_choice, rows);
            final AlertDialog d = new AlertDialog.Builder(this).setTitle("訳のモデルを選ぶ")
                    .setSingleChoiceItems(adapter, picked[0], (dialog, which) -> {
                        picked[0] = which;
                        ((AlertDialog) dialog).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    })
                    .setPositiveButton("これを準備する", (dialog, w) -> {
                        if (picked[0] < 0) return;
                        Map<?, ?> m = models.get(picked[0]);
                        String id = (String) m.get("id");
                        if (BigTrMode.preparing() && id.equals(BigTrMode.chosen(this))) {   //asked again it is only refused as busy
                            say("もう準備しています。終わるまでお待ちください");
                            return;
                        }
                        BigTrMode.chose(this, id, m.get("name") instanceof String ? (String) m.get("name") : id);
                        BigTrMode.prepare(this, id);
                        show();
                    })
                    .setNegativeButton("戻る", null)
                    .create();
            if (!not.isEmpty()) d.setButton(AlertDialog.BUTTON_NEUTRAL, "使えない " + not.size() + " 件", (dialog, w) -> {
                StringBuilder s = new StringBuilder("いまの割り当てでは、次のモデルは動きません。大きい割り当てが取れると選べます。\n");
                for (Map<?, ?> m : not) s.append("\n").append(m.get("name") instanceof String ? m.get("name") : m.get("id"));
                new AlertDialog.Builder(this).setTitle("使えないモデル").setMessage(s).setPositiveButton("一覧に戻る", (d2, w2) -> chooseModel()).show();
            });
            d.show();
            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);   //a tap on a row first, also on the one chosen before
        });
    }

    static String row(Map<?, ?> m) {
        Object name = m.get("name"), size = m.get("size_gb"), score = m.get("score");
        StringBuilder s = new StringBuilder(name instanceof String ? (String) name : (String) m.get("id")).append('\n');
        if (size instanceof Number) s.append(Math.round(((Number) size).doubleValue())).append(" GB、");
        s.append(score == null ? "訳の良さは未測定" : score instanceof Number || score instanceof String ? "訳の点 " + score : "訳の点は測定あり");
        if (Boolean.TRUE.equals(m.get("downloaded"))) s.append("、受け取り済み");
        if (Boolean.FALSE.equals(m.get("fits"))) s.append("、いまの割り当てでは使えません");
        return s.toString();
    }

    private void extend() {
        BigTrMode.command("status", null, false, st -> {
            if (gone()) return;
            //the end moves 30 minutes on: the limit is counted from the start, so the minutes used and left are added
            Object stop = st == null ? null : st.get("stop_at"), used = st == null ? null : st.get("used_min");
            if (!(stop instanceof Number) || !(used instanceof Number)) { say("返事がありませんでした"); return; }
            long left = Math.max(0, (((Number) stop).longValue() - System.currentTimeMillis() / 1000) / 60);
            long max = Math.min(720, ((Number) used).longValue() + left + 30);
            set("max_min", (int) max, "30 分延ばしました");
        });
    }

    private void set(String key, int value, final String done) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put(key, value);
        BigTrMode.command("set", args, true, r -> {
            if (!gone()) say(r == null || r.get("error") != null ? "変えられませんでした" : done);
        });
    }

    private void askEnd() {
        if (!BigTrMode.connected()) {   //nothing was prepared: nothing to lose
            BigTrMode.switched(this, false);
            show();
            return;
        }
        new AlertDialog.Builder(this).setMessage("高精度の訳を終わりますか。準備したモデルは消え、次はもう一度準備から始まります。訳はスマホの中のモデルに戻ります。")
                .setPositiveButton("終わる", (d, w) -> {
                    BigTrMode.switched(this, false);   //tells the other side to stop
                    show();
                })
                .setNegativeButton("戻る", null).show();
    }
}
