package nie.translator.rtranslator.bigtr.keeper;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The details of the high-accuracy mode (deep in the settings): the model, the time left, the minutes without use
 * until it ends, more time, the end; and the list of models (opened at once with {@link #CHOOSE}). Every button is the
 * user's own tap. Nothing is chosen for the user in the list, and nothing is sent when they leave it without choosing.
 */
public class BigTrDetailActivity extends Activity {
    public static final String CHOOSE = "choose";
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView model, state, idleTitle;
    private Button longer, end, page;
    private LinearLayout idleRow;
    private boolean closeAfterChoice;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            show();
            main.postDelayed(this, 2000);
        }
    };

    public static void open(Context context, boolean choose) {
        Intent i = new Intent(context, BigTrDetailActivity.class).putExtra(CHOOSE, choose);
        if (!(context instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("高精度の訳");
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setFitsSystemWindows(true);
        root.addView(line("高精度の訳", 20));
        state = line("", 16);
        root.addView(state);
        model = line("", 16);
        root.addView(model);
        page = button("ログインと ▶ の画面を開く", this::openPage);
        root.addView(page);
        root.addView(button("モデルを選び直す", () -> chooseModel(false)));
        longer = button("30 分延ばす", this::extend);
        root.addView(longer);
        idleTitle = line("使わないときに終わるまで", 14);
        root.addView(idleTitle);
        idleRow = new LinearLayout(this);
        idleRow.setOrientation(LinearLayout.HORIZONTAL);
        for (final int min : new int[]{10, 30, 60}) {
            Button bt = button(min + " 分", () -> set("idle_min", min, "使わないと " + min + " 分で終わります"));
            idleRow.addView(bt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        root.addView(idleRow);
        end = button("高精度の訳を終わる", this::askEnd);
        root.addView(end);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
        if (getIntent().getBooleanExtra(CHOOSE, false)) {
            closeAfterChoice = true;
            chooseModel(true);
        }
    }

    private TextView line(String text, int sp) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        int v = (int) (8 * getResources().getDisplayMetrics().density);
        t.setPadding(0, v, 0, v);
        return t;
    }

    private Button button(String label, Runnable r) {
        Button bt = new Button(this);
        bt.setText(label);
        bt.setAllCaps(false);
        bt.setOnClickListener(v -> r.run());
        return bt;
    }

    private void show() {
        boolean there = BigTrMode.on() && BigTrMode.connected();
        String label = BigTrMode.label();
        state.setText(label.isEmpty() ? "切" : label);
        String id = BigTrMode.chosen(this);
        model.setText("モデル: " + (id == null ? "まだ選んでいません" : id));
        int more = there ? View.VISIBLE : View.GONE;   //not connected: the model and choosing again only
        longer.setVisibility(more);
        idleTitle.setVisibility(more);
        idleRow.setVisibility(more);
        end.setVisibility(more);
        page.setVisibility(BigTrMode.waitsForUser() ? View.VISIBLE : View.GONE);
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

    private void say(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private boolean gone() {
        return isFinishing() || isDestroyed();
    }

    /** screen B: the list is the other side's; the model chosen before is only marked */
    private void chooseModel(final boolean first) {
        if (BigTrMode.waitsForUser()) {   //no list before the page answers: the page comes first, the list after it by itself
            openPage();
            if (first) finish();
            return;
        }
        BigTrMode.command("models", null, false, got -> {
            if (gone()) return;
            Object list = got == null ? null : got.get("models");
            final List<String> ids = new ArrayList<>(), rows = new ArrayList<>();
            if (list instanceof List) for (Object o : (List<?>) list) {
                if (!(o instanceof Map) || !(((Map<?, ?>) o).get("id") instanceof String)) continue;
                Map<?, ?> m = (Map<?, ?>) o;
                ids.add((String) m.get("id"));
                rows.add(row(m));
            }
            if (ids.isEmpty()) {
                say("いまは使えません");
                if (first) finish();
                return;
            }
            final int[] picked = {ids.indexOf(BigTrMode.chosen(this))};
            final AlertDialog d = new AlertDialog.Builder(this).setTitle("訳のモデルを選ぶ")
                    .setSingleChoiceItems(rows.toArray(new String[0]), picked[0], (dialog, which) -> {
                        picked[0] = which;
                        ((AlertDialog) dialog).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    })
                    .setPositiveButton("これを使う", (dialog, w) -> {
                        if (picked[0] < 0) return;
                        prepare(ids.get(picked[0]));
                    })
                    .setNegativeButton("戻る", (dialog, w) -> { if (closeAfterChoice) finish(); })
                    .setOnCancelListener(dialog -> { if (closeAfterChoice) finish(); })
                    .create();
            d.show();
            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);   //a tap on a row first, also on the one chosen before
        });
    }

    static String row(Map<?, ?> m) {
        Object name = m.get("name"), size = m.get("size_gb"), score = m.get("score");
        StringBuilder s = new StringBuilder(name instanceof String ? (String) name : (String) m.get("id"));
        if (size instanceof Number) s.append("  ").append(Math.round(((Number) size).doubleValue())).append(" GB");
        s.append("  ").append(score == null ? "未測定" : score instanceof Number || score instanceof String ? "評価 " + score : "測定あり");
        if (Boolean.FALSE.equals(m.get("fits"))) s.append("  入らない見込み");
        return s.toString();
    }

    private void prepare(final String id) {
        BigTrMode.chose(this, id);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("model", id);
        BigTrMode.command("prepare", args, true, r -> {
            if (gone()) return;
            say(r == null || r.get("error") != null ? "いまは使えません" : "高精度の訳を準備中");
            if (closeAfterChoice) finish();
        });
    }

    private void extend() {
        BigTrMode.command("status", null, false, st -> {
            if (gone()) return;
            //the end moves 30 minutes on: the limit is counted from the start, so the minutes used and left are added
            Object stop = st == null ? null : st.get("stop_at"), used = st == null ? null : st.get("used_min");
            if (!(stop instanceof Number) || !(used instanceof Number)) { say("いまは使えません"); return; }
            long left = Math.max(0, (((Number) stop).longValue() - System.currentTimeMillis() / 1000) / 60);
            long max = Math.min(720, ((Number) used).longValue() + left + 30);
            set("max_min", (int) max, "30 分延ばしました");
        });
    }

    private void set(String key, int value, final String done) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put(key, value);
        BigTrMode.command("set", args, true, r -> {
            if (!gone()) say(r == null || r.get("error") != null ? "いまは使えません" : done);
        });
    }

    private void askEnd() {
        new AlertDialog.Builder(this).setMessage("高精度の訳を終わりますか。訳は端末の中のモデルに戻ります。")
                .setPositiveButton("終わる", (d, w) -> {
                    BigTrMode.switched(this, false);   //tells the other side to stop
                    androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).edit().putBoolean(BigTrMode.KEY, false).apply();
                    say("高精度の訳を終わりました");
                    finish();
                })
                .setNegativeButton("戻る", null).show();
    }
}
