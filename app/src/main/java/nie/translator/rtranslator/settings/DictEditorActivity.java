package nie.translator.rtranslator.settings;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import nie.translator.rtranslator.jane.DictOverlay;

/**
 * 内蔵の辞書を見る・直す (Settings, 名前と辞書): the built-in dictionaries, their rows, and the user's changes to them
 * (DictOverlay; the built-in files are never changed). Without an extra: the list of dictionaries; with
 * {@link #EXTRA_ID}: the rows of one. One finger: tap to edit, long-press to delete, buttons for the rest.
 * Files are read and written off the main thread. Contents are never logged.
 */
public class DictEditorActivity extends AppCompatActivity {
    public static final String EXTRA_ID = "dictId";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private DictOverlay.Dict dict;
    private Map<String, String> builtin = Collections.emptyMap();
    private List<DictOverlay.Row> all = new ArrayList<>();
    private final List<DictOverlay.Row> shown = new ArrayList<>();
    private final List<Object[]> dicts = new ArrayList<>();   // {Dict, rows, changes}
    private String query = "";
    private boolean showDeleted = false;
    private BaseAdapter adapter;
    private TextView status;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(nie.translator.rtranslator.tools.gui.AppFontScale.wrap(base));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String id = getIntent().getStringExtra(EXTRA_ID);
        dict = id == null ? null : DictOverlay.dict(id);
        if (dict == null) buildDictList(); else buildRows();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (dict == null) loadDicts(); else loadRows();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        io.shutdown();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ the list of dictionaries

    private void buildDictList() {
        LinearLayout root = root();
        root.addView(header("内蔵の辞書を見る・直す"));
        root.addView(note("アプリに入っている辞書です。タップすると中身を見て、足す・直す・消すができます。"
                + "変更はこの端末の中だけに保存されます（元の辞書はそのまま。いつでも最初に戻せます）。"));
        ListView list = new ListView(this);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return dicts.size(); }
            @Override public Object getItem(int i) { return dicts.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) {
                Object[] e = dicts.get(i);
                DictOverlay.Dict d = (DictOverlay.Dict) e[0];
                int rows = (Integer) e[1], changes = (Integer) e[2];
                String sub = rows < 0 ? "読み込み中…" : rows + " 行" + (changes > 0 ? "（変更 " + changes + " 件）" : "");
                return twoLines(v, d.title, sub, null, null);
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> {
            DictOverlay.Dict d = (DictOverlay.Dict) dicts.get(i)[0];
            startActivity(new Intent(this, DictEditorActivity.class).putExtra(EXTRA_ID, d.id));
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        dicts.clear();
        for (DictOverlay.Dict d : DictOverlay.ALL) dicts.add(new Object[]{d, -1, 0});
    }

    private void loadDicts() {
        run(() -> {
            List<Object[]> out = new ArrayList<>();
            for (DictOverlay.Dict d : DictOverlay.ALL) {
                int rows = -1, changes = 0;
                try {
                    Map<String, String> b = DictOverlay.builtinRows(d, readBuiltin(d));
                    List<DictOverlay.Row> r = DictOverlay.rows(d, b, DictOverlay.read(d));
                    rows = 0;
                    for (DictOverlay.Row x : r) if (x.status != DictOverlay.Status.DELETED) rows++;
                    changes = DictOverlay.changes(d);
                } catch (Exception ignored) { }
                out.add(new Object[]{d, Math.max(rows, 0), changes});
            }
            main.post(() -> {
                if (gone()) return;
                dicts.clear();
                dicts.addAll(out);
                adapter.notifyDataSetChanged();
            });
        });
    }

    // ------------------------------------------------------------------ the rows of one dictionary

    private void buildRows() {
        LinearLayout root = root();
        root.addView(header(dict.title));
        root.addView(note(liveNote(dict)));

        EditText search = new EditText(this);
        search.setHint("さがす");
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { query = s.toString().trim(); filter(); }
        });
        root.addView(search);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        Button add = new Button(this);
        add.setText("＋ 足す");
        add.setOnClickListener(v -> edit(null));
        buttons.addView(add);
        CheckBox deleted = new CheckBox(this);
        deleted.setText("消した行を表示");
        deleted.setOnCheckedChangeListener((b, on) -> { showDeleted = on; filter(); });
        buttons.addView(deleted);
        root.addView(buttons);

        Button reset = new Button(this);
        reset.setText("この辞書を最初に戻す");
        reset.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setMessage("「" + dict.title + "」の変更をすべて消して、最初の内容に戻しますか？")
                .setPositiveButton("最初に戻す", (dg, w) -> run(() -> {
                    DictOverlay.reset(dict);
                    done("最初に戻しました");
                }))
                .setNegativeButton(android.R.string.cancel, null)
                .show());

        status = note("読み込み中…");
        root.addView(status);

        ListView list = new ListView(this);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) {
                DictOverlay.Row r = shown.get(i);
                String mark;
                switch (r.status) {
                    case CHANGED: mark = "［変更］"; break;
                    case ADDED: mark = "［追加］"; break;
                    case DELETED: mark = "［消した］"; break;
                    default: mark = "［内蔵］"; break;
                }
                String sub = r.status == DictOverlay.Status.CHANGED ? "元: " + pretty(r.builtin) : mark;
                if (r.status == DictOverlay.Status.CHANGED) sub = mark + " " + sub;
                boolean undo = r.status == DictOverlay.Status.CHANGED || r.status == DictOverlay.Status.DELETED;
                return twoLines(v, pretty(r.text), sub, undo ? "元に戻す" : null, undo ? (View.OnClickListener) b -> revert(r) : null);
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> {
            DictOverlay.Row r = shown.get(i);
            if (r.status == DictOverlay.Status.DELETED) revert(r); else edit(r);
        });
        list.setOnItemLongClickListener((p, v, i, id) -> {
            DictOverlay.Row r = shown.get(i);
            if (r.status != DictOverlay.Status.DELETED) delete(r);
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(reset);
        setContentView(root);
    }

    /** when a change is used (the caches that are read again at once, and those read once at start) */
    private static String liveNote(DictOverlay.Dict d) {
        String s = "タップで直す・長押しで消す。変更はこの端末の中だけです。";
        if (d == DictOverlay.TERMS_JA_NE || d == DictOverlay.TERMS_JA_VI)
            return s + "翻訳には次の翻訳から使われます。話題の言葉（音声認識）にはアプリを開き直すと反映されます。";
        if (d == DictOverlay.HINT_WORDS)
            return s + "次の翻訳から使われます。日本語から訳すときは上の3つ、日本語へ訳すときは下の3つの欄を使います。同じ言葉が「介護・医療の言葉」にあれば、そちらが先です。";
        return s + "次の翻訳・音声認識から使われます。";
    }

    private void loadRows() {
        run(() -> {
            try {
                Map<String, String> b = DictOverlay.builtinRows(dict, readBuiltin(dict));
                List<DictOverlay.Row> r = DictOverlay.rows(dict, b, DictOverlay.read(dict));
                main.post(() -> {
                    if (gone()) return;
                    builtin = b;
                    all = r;
                    filter();
                });
            } catch (Exception e) {
                main.post(() -> { if (!gone() && status != null) status.setText("読み込めませんでした"); });
            }
        });
    }

    private void filter() {
        shown.clear();
        String q = query.toLowerCase(Locale.ROOT);
        int deleted = 0, changes = 0;
        for (DictOverlay.Row r : all) {
            if (r.status != DictOverlay.Status.BUILTIN) changes++;
            if (r.status == DictOverlay.Status.DELETED) { deleted++; if (!showDeleted) continue; }
            if (!q.isEmpty() && !r.text.toLowerCase(Locale.ROOT).contains(q)) continue;
            shown.add(r);
        }
        if (status != null) status.setText(shown.size() + " 行を表示" + (changes > 0 ? "（変更 " + changes + " 件" + (deleted > 0 ? "、うち消した行 " + deleted : "") + "）" : ""));
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    /** the edit dialog: one field per column; r null for a new row */
    private void edit(@Nullable DictOverlay.Row r) {
        String[] values = dict.fields(r == null ? null : r.text);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        form.setPadding(pad, dp(8), pad, 0);
        EditText[] fields = new EditText[dict.labels.length];
        for (int i = 0; i < dict.labels.length; i++) {
            TextView label = new TextView(this);
            label.setText(dict.labels[i] + (i < dict.required ? "" : "（なくてもよい）"));
            form.addView(label);
            EditText e = new EditText(this);
            e.setText(values[i]);
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            fields[i] = e;
            form.addView(e);
        }
        if (r != null && r.builtin != null && r.status == DictOverlay.Status.CHANGED) {
            TextView orig = new TextView(this);
            orig.setText("元の内容: " + pretty(r.builtin));
            form.addView(orig);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(r == null ? "行を足す" : "行を直す")
                .setView(scroll)
                .setPositiveButton("保存", null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(x -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
            String[] v = new String[fields.length];
            for (int i = 0; i < v.length; i++) v[i] = fields[i].getText().toString().replace("\n", " ");
            String err = dict.check(v);
            if (err != null) { Toast.makeText(this, err, Toast.LENGTH_LONG).show(); return; }
            String oldKey = r == null ? null : r.key;
            if (r == null && builtin.containsKey(dict.key(dict.row(v)))) {
                Toast.makeText(this, "同じ言葉がもうあります。その行を直します", Toast.LENGTH_SHORT).show();
            }
            Map<String, String> b0 = builtin;
            dialog.dismiss();
            run(() -> {
                try {
                    DictOverlay.save(dict, b0, oldKey, v);
                    done("保存しました");
                } catch (IllegalArgumentException e) {
                    done(e.getMessage());
                } catch (Exception e) {
                    done("保存できませんでした");
                }
            });
        }));
        dialog.show();
    }

    private void delete(DictOverlay.Row r) {
        new AlertDialog.Builder(this)
                .setMessage("この行を消しますか？\n\n" + pretty(r.text) + (r.status == DictOverlay.Status.ADDED ? "" : "\n\n（あとで「元に戻す」で戻せます）"))
                .setPositiveButton("消す", (d, w) -> {
                    Map<String, String> b0 = builtin;
                    run(() -> {
                        try { DictOverlay.delete(dict, b0, r.key); done("消しました"); }
                        catch (Exception e) { done("消せませんでした"); }
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void revert(DictOverlay.Row r) {
        new AlertDialog.Builder(this)
                .setMessage("この行を元に戻しますか？\n\n" + pretty(r.builtin == null ? r.text : r.builtin))
                .setPositiveButton("元に戻す", (d, w) -> run(() -> {
                    try { DictOverlay.revert(dict, r.key); done("元に戻しました"); }
                    catch (Exception e) { done("戻せませんでした"); }
                }))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** on the I/O thread after a change: a short message, then the rows read again */
    private void done(String message) {
        main.post(() -> {
            if (gone()) return;
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            loadRows();
        });
    }

    // ------------------------------------------------------------------ helpers

    /** this screen closed or recreated (rotation): its views and its executor are no longer used */
    private boolean gone() { return isFinishing() || isDestroyed() || io.isShutdown(); }

    /** on the I/O thread; nothing when the screen is gone (the executor may be shut down) */
    private void run(Runnable r) {
        if (io.isShutdown()) return;
        try { io.execute(r); } catch (java.util.concurrent.RejectedExecutionException ignored) { }
    }

    private String readBuiltin(DictOverlay.Dict d) throws Exception {
        InputStream in = d.asset ? getAssets().open(d.path) : DictOverlay.class.getResourceAsStream("/" + d.path);
        if (in == null) return "";
        try (InputStream x = in) { return DictOverlay.readAll(x); }
    }

    /** a row for reading: its columns with arrows between them */
    private String pretty(String row) {
        if (row == null) return "";
        StringBuilder b = new StringBuilder();
        for (String f : dict.fields(row)) {
            if (f.trim().isEmpty()) continue;
            if (b.length() > 0) b.append("  →  ");
            b.append(f.trim());
        }
        return b.toString();
    }

    private LinearLayout root() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setPadding(dp(12), dp(8), dp(12), dp(8));
        return root;
    }

    private TextView header(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        t.setPadding(0, dp(8), 0, dp(8));
        return t;
    }

    private TextView note(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    /** a list row: a main line, a smaller line under it, and a button on the right (or none) */
    private View twoLines(View recycled, String first, String second, @Nullable String button, @Nullable View.OnClickListener onButton) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        row.setMinimumHeight(dp(56));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView a = new TextView(this);
        a.setText(first);
        a.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        TextView b = new TextView(this);
        b.setText(second);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        texts.addView(a);
        texts.addView(b);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (button != null) {
            Button u = new Button(this);
            u.setText(button);
            u.setFocusable(false);   // the row itself stays tappable
            u.setOnClickListener(onButton);
            row.addView(u);
        }
        return row;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
