package nie.translator.rtranslator.bigtr.keeper;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.bigtr.Catalog;
import nie.translator.rtranslator.bigtr.Guide;
import nie.translator.rtranslator.bigtr.Route;
import nie.translator.rtranslator.bigtr.Where;
import nie.translator.rtranslator.tools.gui.Sheets;

/**
 * The screen of the high-accuracy mode: one card with the four steps, what is going on now and one large button that
 * goes on ({@link Guide} decides which); below it rows, each with its present value: the model, where sentences go, the
 * time left; then what is done after a conversation, and the rarely needed settings folded away. The list of models opens by itself once the
 * page answers and none was chosen before ({@link #CHOOSE}). Every button is the user's own tap: no model is chosen for
 * them, and nothing is sent when they leave the list without choosing.
 */
public class BigTrDetailActivity extends Activity {
    public static final String CHOOSE = "choose";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView[] steps = new TextView[Guide.STEPS.length];
    private final View[] stepBars = new View[Guide.STEPS.length];
    private TextView title, text, after, laterHead;
    private Button go;
    private LinearLayout card, stepRow, more;
    private Row model, where, left, details, idle, route, page, records, look, end, run, laterModel, key;
    private View endGroup;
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

    /** one line of a group: a name, its present value under it, and an arrow when a tap opens something */
    private final class Row {
        final LinearLayout box = new LinearLayout(BigTrDetailActivity.this);
        final TextView name, value;
        final ImageView arrow = new ImageView(BigTrDetailActivity.this);

        Row(LinearLayout group, String label, Runnable tap) {
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setMinimumHeight(dp(60));
            box.setPadding(dp(16), dp(10), dp(12), dp(10));
            box.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.tz_line_strong)), null, new android.graphics.drawable.ColorDrawable(0xFFFFFFFF)));
            box.setOnClickListener(v -> tap.run());
            LinearLayout lines = new LinearLayout(BigTrDetailActivity.this);
            lines.setOrientation(LinearLayout.VERTICAL);
            name = plain(label, 16, R.color.tz_ink);
            value = plain("", 14, R.color.tz_ink2);
            value.setVisibility(View.GONE);
            lines.addView(name);
            lines.addView(value);
            box.addView(lines, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            arrow.setImageResource(R.drawable.right_arrow_icon);
            arrow.setImageTintList(ColorStateList.valueOf(getColor(R.color.tz_ink3)));
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            box.addView(arrow, new LinearLayout.LayoutParams(dp(24), dp(24)));
            group.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        void value(String s) {
            put(value, s);
            value.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
        }

        void show(boolean on) { box.setVisibility(on ? View.VISIBLE : View.GONE); }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("高精度の訳");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(4), dp(16), dp(32));

        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        stepRow = new LinearLayout(this);
        for (int i = 0; i < steps.length; i++) {
            LinearLayout one = new LinearLayout(this);
            one.setOrientation(LinearLayout.VERTICAL);
            stepBars[i] = new View(this);
            one.addView(stepBars[i], new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));
            steps[i] = plain(Guide.STEPS[i], 13, R.color.tz_ink3);
            steps[i].setPadding(0, dp(4), 0, 0);
            one.addView(steps[i]);
            LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            at.setMarginEnd(i + 1 < steps.length ? dp(6) : 0);
            stepRow.addView(one, at);
        }
        card.addView(stepRow);
        title = plain("", 22, R.color.tz_ink);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card.addView(title, gap(12));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(ColorStateList.valueOf(getColor(R.color.tz_a)));
        card.addView(bar, gap(8));
        text = plain("", 16, R.color.tz_ink2);
        text.setLineSpacing(0, 1.2f);
        card.addView(text, gap(8));
        go = new Button(this);
        go.setAllCaps(false);
        go.setTextSize(18);
        go.setMinHeight(dp(56));
        go.setStateListAnimator(null);
        go.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.tz_line_strong)), round(R.color.tz_a, 28), null));
        go.setTextColor(getColor(R.color.tz_on_a));
        go.setOnClickListener(v -> go());
        card.addView(go, gap(16));
        after = plain("", 15, R.color.tz_ink2);
        card.addView(after, gap(12));
        root.addView(card, gap(0));

        //its own group with its name, right under the card: the card's button starts only the model for the conversation, and
        //nobody found where Kaggle is started
        LinearLayout later = group(root, "Kaggle（会話のあとに、まとめて訳す）");
        laterHead = (TextView) root.getChildAt(root.indexOfChild(later) - 1);
        run = new Row(later, "Kaggle で訳し直す", () -> RetranslateActivity.open(this));
        run.name.setTypeface(Typeface.DEFAULT_BOLD);
        run.name.setTextColor(getColor(R.color.tz_a_text));
        laterModel = new Row(later, "Kaggle のモデル", this::chooseLater);
        key = new Row(later, "Kaggle の鍵", this::kaggleKey);

        LinearLayout now = group(root, "会話中");
        model = new Row(now, "モデル", this::chooseModel);
        where = new Row(now, "訳す場所", this::chooseWhere);
        left = new Row(now, "残り時間", this::extend);
        left.arrow.setVisibility(View.GONE);
        look = new Row(now, "ページで、終わったか確かめる", this::openPage);

        more = group(root, null);
        details = new Row(more, "くわしい設定", () -> { opened = !opened; show(); });
        idle = new Row(more, "使わないときに自動で終わるまで", this::chooseIdle);
        route = new Row(more, "大きなモデルの場所", this::chooseRoute);
        page = new Row(more, "ページを見る", this::openPage);
        records = new Row(more, "記録を見る・共有する", () -> KeeperActivity.showLog(this));

        LinearLayout stop = group(root, null);
        endGroup = stop;
        end = new Row(stop, "高精度の訳を終わる", this::askEnd);
        end.name.setTextColor(getColor(R.color.tz_error));
        end.arrow.setVisibility(View.GONE);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(4), dp(4), dp(16), dp(4));
        ImageButton back = new ImageButton(this);
        back.setImageResource(R.drawable.right_arrow_icon);
        back.setRotation(180);
        back.setImageTintList(ColorStateList.valueOf(getColor(R.color.tz_ink)));
        back.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.tz_line_strong)), null, null));
        back.setContentDescription("戻る");
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView name = plain("高精度の訳", 20, R.color.tz_ink);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setAccessibilityHeading(true);
        head.addView(name);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(getColor(R.color.tz_bg));
        screen.setFitsSystemWindows(true);
        screen.addView(head);
        screen.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(screen);
        if (b == null) asked(getIntent());
    }

    /** a rounded group of rows with a small heading over it (null: none); the lines between leave hidden rows out */
    private LinearLayout group(LinearLayout root, String heading) {
        if (heading != null) {
            TextView h = plain(heading, 14, R.color.tz_ink3);
            h.setTypeface(Typeface.DEFAULT_BOLD);
            h.setAccessibilityHeading(true);
            LinearLayout.LayoutParams at = gap(24);
            at.setMarginStart(dp(16));
            root.addView(h, at);
        }
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackground(round(R.color.tz_surface, 16));
        g.setClipToOutline(true);
        GradientDrawable between = new GradientDrawable();
        between.setColor(getColor(R.color.tz_line));
        between.setSize(1, Math.max(1, dp(1)));
        g.setDividerDrawable(between);
        g.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        root.addView(g, gap(heading == null ? 16 : 8));
        return g;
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

    private TextView plain(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(getColor(color));
        return t;
    }

    private void show() {
        Guide g = BigTrMode.guide(this);
        act = g.act;
        put(title, g.title);
        put(text, g.text);
        put(go, g.button);
        go.setVisibility(g.act == Guide.Act.NONE ? View.GONE : View.VISIBLE);
        card.setBackground(round(g.warn ? R.color.tz_warn_soft : R.color.tz_surface, 20));
        stepRow.setVisibility(g.step < 0 ? View.GONE : View.VISIBLE);
        for (int i = 0; i < steps.length; i++) {
            boolean now = i == g.step, done = i < g.step;
            put(steps[i], (done ? "✓ " : "") + Guide.STEPS[i]);
            stepBars[i].setBackground(round(now || done ? R.color.tz_a : R.color.tz_line, 2));
            steps[i].setTextColor(getColor(now ? R.color.tz_ink : done ? R.color.tz_a_text : R.color.tz_ink3));
            steps[i].setTypeface(now ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        bar.setVisibility(g.percent < 0 ? View.GONE : View.VISIBLE);
        bar.setProgress(Math.max(0, g.percent));
        String stopped = BigTrMode.afterStop();
        put(after, stopped == null ? "" : stopped);
        after.setVisibility(stopped == null ? View.GONE : View.VISIBLE);
        look.show(stopped != null);
        boolean on = BigTrMode.on(), there = on && BigTrMode.connected();
        String chosen = BigTrMode.chosenName(this);
        model.show(on || Retranslate.route(this) != Route.KAGGLE);
        boolean kaggle = Retranslate.route(this) != Route.COLAB, stored = KaggleKey.stored(this);
        put(laterHead, kaggle ? "Kaggle（会話のあとに、まとめて訳す）" : "会話のあと");
        put(run.name, kaggle ? "Kaggle で訳し直す" : "会話の履歴を訳し直す");
        run.value(Retranslate.busy() ? "動いています。押すと、ようすが見られます"
                : Retranslate.stage() == Retranslate.Stage.DONE || Retranslate.kept(this) ? "押すと、届いた訳を見られます"
                : !kaggle ? "いま動いている大きなモデルで、まとめて訳し直します"
                : BigTrMode.there() ? "「高精度の訳」を使っている間は、そちらのモデルで訳し直します"
                : stored ? "押すと、会話の履歴から文を選んで始められます" : "先に、下の「Kaggle の鍵」を入れてください");
        key.show(kaggle);
        key.value(stored ? "入れてあります" : "まだ入っていません。押すと入れられます（1 回だけ）");
        laterModel.show(kaggle);
        laterModel.value(Retranslate.model(this).name);
        model.value((chosen == null ? "まだ選んでいません" : chosen) + (BigTrMode.preparing() ? "（準備中）" : ""));
        where.value(BigTrMode.where(this).label);
        left.show(there && g.step == 3);
        left.value((g.minutesLeft < 0 ? "" : "あと " + g.minutesLeft + " 分。") + "押すと 30 分延びます");
        details.arrow.setRotation(opened ? 270 : 90);
        details.box.setContentDescription(opened ? "くわしい設定を閉じる" : "くわしい設定を開く");
        idle.show(opened && there);
        route.show(opened);
        route.value(Retranslate.route(this).label);
        page.show(opened && (there || stopped != null));
        records.show(opened);
        endGroup.setVisibility(on ? View.VISIBLE : View.GONE);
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
                    new AlertDialog.Builder(this).setMessage("使う先が「Kaggle だけ」なので、会話中はスマホの中のモデルで訳します。Kaggle は、下の「Kaggle で訳し直す」から始めます。会話中も大きなモデルで訳すには、使う先を変えてください。")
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
        String[] labels = new String[all.length];
        for (int i = 0; i < all.length; i++) labels[i] = all[i].label;
        choices("会話中に訳す場所", null, labels, BigTrMode.where(this).ordinal(), i -> {
            BigTrMode.where(this, all[i]);
            show();
        });
    }

    /** the option: one place with the other as its fail-safe, or one only */
    private void chooseRoute() {
        if (BigTrMode.on() || Retranslate.busy()) { say("いまの訳が終わってから変えてください"); return; }
        final Route[] all = Route.values();
        final boolean key = KaggleKey.stored(this);
        String[] labels = new String[all.length + (key ? 1 : 0)];
        for (int i = 0; i < all.length; i++) labels[i] = all[i].label;
        if (key) labels[all.length] = "Kaggle の鍵を消す（次に使うときに、もう一度入れます）";
        choices("大きなモデルの場所", null, labels, Retranslate.route(this).ordinal(), i -> {
            if (i < all.length) Retranslate.route(this, all[i]);
            else askForget();
            show();
        });
    }

    private void askForget() {
        new AlertDialog.Builder(this).setMessage("この端末にしまった Kaggle の鍵を消しますか。")
                .setPositiveButton("消す", (d, w) -> { KaggleKey.forget(this); say("消しました"); })
                .setNegativeButton("戻る", null).show();
    }

    private void kaggleKey() {
        if (Retranslate.busy()) { say("いまの訳が終わってから変えてください"); return; }
        if (!KaggleKey.stored(this)) { RetranslateActivity.askKey(this, this::show); return; }
        choices("Kaggle の鍵", null, new String[]{"入れ直す", "消す"}, -1, i -> {
            if (i == 0) RetranslateActivity.askKey(this, this::show);
            else askForget();
        });
    }

    private void chooseIdle() {
        final int[] minutes = {10, 30, 60};
        choices("使わないときに自動で終わるまで", null, new String[]{"10 分", "30 分", "60 分"}, -1,
                i -> set("idle_min", minutes[i], "使わないと " + minutes[i] + " 分で終わります"));
    }

    /** a sheet of choices; what stands in （） at the end of a label goes on the line under it */
    private void choices(String title, String note, String[] labels, int checked, Sheets.OnChoice taken) {
        CharSequence[] names = new CharSequence[labels.length], hints = new CharSequence[labels.length];
        for (int i = 0; i < labels.length; i++) {
            int at = labels[i].indexOf('（');
            boolean split = at > 0 && labels[i].endsWith("）");
            names[i] = split ? labels[i].substring(0, at) : labels[i];
            hints[i] = split ? labels[i].substring(at + 1, labels[i].length() - 1) : null;
        }
        Sheets.choices(this, title, note, names, hints, null, checked, true, taken);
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
        if (!BigTrMode.on() || BigTrMode.waitsForUser()) {   //no list from the other side before the page answers
            chooseBefore();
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
            final int usable = models.size();
            models.addAll(not);
            CharSequence[] names = new CharSequence[models.size()], hints = new CharSequence[models.size()];
            int mine = -1;
            for (int i = 0; i < names.length; i++) {
                names[i] = name(models.get(i));
                hints[i] = hint(models.get(i));
                if (!models.get(i).get("id").equals(BigTrMode.chosen(this))) continue;
                mine = i;
                if (BigTrMode.preparing()) hints[i] = "いま準備しています・" + hints[i];
                else if (BigTrMode.usable()) hints[i] = "いま使っています・" + hints[i];
            }
            Sheets.choices(this, "訳のモデルを選ぶ", "選ぶと、次の画面で確かめてから準備を始めます。", names, hints, null, mine, true, i -> {
                if (i < usable) askPrepare(models.get(i));
                else new AlertDialog.Builder(this).setMessage(name(models.get(i)) + " は、いまの割り当てでは動きません。大きい割り当てが取れると選べます。")
                        .setPositiveButton("一覧に戻る", (d, w) -> chooseModel()).setNegativeButton("閉じる", null).show();
            });
        });
    }

    /** Before the page answers: the app's own copy of the list. Nothing is fetched here; "はじめる" stands for it. */
    private void chooseBefore() {
        models("訳のモデルを選ぶ", BigTrMode.on() ? "つながると、選んだモデルの準備が始まります。" : "「はじめる」を押してつながると、選んだモデルの準備が始まります。",
                Catalog.TALK, Catalog.at(Catalog.TALK, BigTrMode.chosen(this)), true, m -> {
                    if (BigTrMode.on() && !BigTrMode.waitsForUser()) { chooseModel(); return; }   //the page answered while the list was open
                    BigTrMode.choseBefore(this, m.id, m.name);
                });
    }

    private void chooseLater() {
        if (Retranslate.busy()) { say("いまの訳が終わってから変えてください"); return; }
        models("Kaggle のモデル", "会話の履歴を訳し直すときに使います。", Catalog.LATER, Catalog.LATER.indexOf(Retranslate.model(this)), false,
                m -> Retranslate.model(this, m.id));
    }

    private void models(String title, String note, List<Catalog.One> list, int checked, boolean hints, java.util.function.Consumer<Catalog.One> taken) {
        CharSequence[] names = new CharSequence[list.size()], under = new CharSequence[list.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = list.get(i).name;
            if (hints) under[i] = list.get(i).hint();
        }
        Sheets.choices(this, title, note, names, under, null, checked, true, i -> { taken.accept(list.get(i)); show(); });
    }

    /** a row was tapped: the model is fetched only after a second tap, with what it means for the one in use */
    private void askPrepare(Map<?, ?> m) {
        final String id = (String) m.get("id");
        boolean same = id.equals(BigTrMode.chosen(this));
        if (same && BigTrMode.preparing()) {   //asked again it is only refused as busy
            say("もう準備しています。終わるまでお待ちください");
            return;
        }
        if (same && BigTrMode.usable()) {
            say("いま使っているモデルです");
            return;
        }
        boolean replaces = BigTrMode.preparing() || BigTrMode.usable();
        new AlertDialog.Builder(this).setTitle(name(m))
                .setMessage(hint(m) + "\n\n" + (replaces ? "いまのモデルを止めて、このモデルを準備します。" : "このモデルを準備します。") + "使えるようになるまでは、スマホの中のモデルで訳します。")
                .setPositiveButton("準備する", (d, w) -> {
                    BigTrMode.chose(this, id, name(m));
                    BigTrMode.prepare(this, id);
                    show();
                })
                .setNegativeButton("戻る", (d, w) -> chooseModel()).show();
    }

    private static String name(Map<?, ?> m) {
        return m.get("name") instanceof String ? (String) m.get("name") : (String) m.get("id");
    }

    private static String hint(Map<?, ?> m) {
        Object size = m.get("size_gb"), score = m.get("score");
        StringBuilder s = new StringBuilder();
        if (Boolean.FALSE.equals(m.get("fits"))) s.append("いまは使えません・");
        if (size instanceof Number) s.append(Math.round(((Number) size).doubleValue())).append(" GB・");
        s.append(score == null ? "訳の良さは未測定" : score instanceof Number || score instanceof String ? "訳の点 " + score : "訳の点は測定あり");
        if (Boolean.TRUE.equals(m.get("downloaded"))) s.append("・受け取り済み");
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
