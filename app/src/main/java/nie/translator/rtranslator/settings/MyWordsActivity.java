package nie.translator.rtranslator.settings;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.PreferenceManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import nie.translator.rtranslator.jane.UserDictionary;
import nie.translator.rtranslator.jane.UserGlossary;

/**
 * 用語集の言葉を見る・直す (Settings, 名前と辞書): the rows of the user's own word table (UserGlossary). Tap to change,
 * long-press to delete, a button to add. The file is read and written off the main thread. Contents are never logged.
 */
public class MyWordsActivity extends AppCompatActivity {
    private static final String[] LABELS = {"日本語", "読み（かな）", "ネパール語の訳", "ベトナム語の訳"};
    private static final String[] NOTES = {null,
            "書いておくと、「用語集の読みで聞き取りを直す」で使えます。空だと、読みでは直りません。", null, null};

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<UserGlossary.Row> all = new ArrayList<>(), shown = new ArrayList<>();
    private String query = "";
    private BaseAdapter adapter;
    private TextView status;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(nie.translator.rtranslator.tools.gui.AppFontScale.wrap(base));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setPadding(dp(12), dp(8), dp(12), dp(8));
        root.addView(text("用語集の言葉を見る・直す", 20));
        root.addView(text("タップで直す・長押しで消す。次の翻訳から使います。この端末の中だけに保存します。", 14));
        root.addView(text("同じ読みで字の違う人がいるとき（菊地さんと菊池さんなど）は、全員を足してください。", 14));
        if (!PreferenceManager.getDefaultSharedPreferences(this).getBoolean(UserGlossary.KEY, true))
            root.addView(text("いまは「用語集の訳を使う」がオフなので、ここの言葉は使われません。", 14));

        EditText search = new EditText(this);
        search.setHint("さがす");
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { query = s.toString().trim(); filter(); }
        });
        root.addView(search);
        Button add = new Button(this);
        add.setText("＋ 足す");
        add.setOnClickListener(v -> edit(null));
        root.addView(add, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        status = text("読み込み中…", 14);
        root.addView(status);

        ListView list = new ListView(this);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) {
                UserGlossary.Row r = shown.get(i);
                LinearLayout row = new LinearLayout(MyWordsActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(0, dp(8), 0, dp(8));
                row.setMinimumHeight(dp(56));
                row.addView(text(r.reading.isEmpty() ? r.ja + "（読みなし）" : r.ja + "（" + r.reading + "）", 16));
                if (!r.ne.isEmpty()) row.addView(text("ネパール語：" + r.ne, 14));
                if (!r.vi.isEmpty()) row.addView(text("ベトナム語：" + r.vi, 14));
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> edit(shown.get(i)));
        list.setOnItemLongClickListener((p, v, i, id) -> { delete(shown.get(i)); return true; });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        io.shutdown();   // a save that has begun is finished
        super.onDestroy();
    }

    private File dir() { return new File(getFilesDir(), UserDictionary.DIR_NAME); }

    private void load() {
        run(() -> {
            try {
                List<UserGlossary.Row> rows = UserGlossary.stored(dir());
                main.post(() -> {
                    if (gone()) return;
                    all.clear();
                    all.addAll(rows);
                    filter();
                });
            } catch (Exception e) {
                main.post(() -> { if (!gone()) status.setText("読み込めませんでした"); });
            }
        });
    }

    private void filter() {
        shown.clear();
        String q = query.toLowerCase(Locale.ROOT);
        for (UserGlossary.Row r : all)
            if (q.isEmpty() || (r.ja + "\n" + r.reading + "\n" + r.ne + "\n" + r.vi).toLowerCase(Locale.ROOT).contains(q)) shown.add(r);
        int read = 0;
        for (UserGlossary.Row r : all) if (!r.reading.isEmpty()) read++;
        //without a reading a word cannot be put right by its sound, and nothing else says so
        String readings = read == 0 ? "\n読みのある言葉がまだ無いので、聞き違いは読みでは直りません。言葉をタップして、読みを書いてください。"
                : "\n読みのある言葉：" + all.size() + " 行中 " + read + " 行（聞き違いを読みで直せるのは、この行だけです）";
        status.setText(all.isEmpty() ? "まだ言葉がありません。「＋ 足す」で足せます。"
                : shown.size() + " 行を表示" + (all.size() > UserGlossary.ASR_ROWS ? "（聞き取りで優先するのは、はじめの " + UserGlossary.ASR_ROWS + " 行です）" : "") + readings);
        adapter.notifyDataSetChanged();
    }

    /** one field per column; r null for a new row */
    private void edit(@Nullable UserGlossary.Row r) {
        String[] values = r == null ? new String[]{"", "", "", ""} : new String[]{r.ja, r.reading, r.ne, r.vi};
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), 0);
        EditText[] fields = new EditText[LABELS.length];
        for (int i = 0; i < LABELS.length; i++) {
            form.addView(text(LABELS[i], 14));
            if (NOTES[i] != null) form.addView(text(NOTES[i], 13));
            EditText e = new EditText(this);
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            e.setText(values[i]);
            fields[i] = e;
            form.addView(e);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(r == null ? "言葉を足す" : "言葉を直す")
                .setView(scroll)
                .setPositiveButton("保存", null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setCanceledOnTouchOutside(false);   // what was typed is not lost by a touch beside the dialog
        dialog.setOnShowListener(x -> {
            Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            save.setOnClickListener(b -> {
                String[] v = new String[fields.length];
                for (int i = 0; i < v.length; i++) v[i] = fields[i].getText().toString().replaceAll("[\\t\\r\\n]+", " ");
                String wrong = UserGlossary.problem(v[0], v[1], v[2], v[3]);
                if (wrong != null) { say(wrong); return; }
                save.setEnabled(false);
                run(() -> {
                    String error = null;
                    try {
                        UserGlossary.put(dir(), r == null ? null : r.ja, v[0], v[1], v[2], v[3]);
                    } catch (IllegalArgumentException e) {
                        error = e.getMessage();
                    } catch (Exception e) {
                        error = "保存できませんでした";
                    }
                    String said = error;
                    main.post(() -> {
                        if (gone()) return;
                        say(said == null ? "保存しました" : said);
                        if (said == null) { dialog.dismiss(); load(); } else save.setEnabled(true);   // the dialog stays, to put it right
                    });
                });
            });
        });
        dialog.show();
    }

    private void delete(UserGlossary.Row r) {
        new AlertDialog.Builder(this)
                .setMessage("「" + r.ja + "」を用語集から消しますか？元には戻せません。")
                .setPositiveButton("消す", (d, w) -> run(() -> {
                    String said;
                    try { UserGlossary.remove(dir(), r.ja); said = "消しました"; } catch (Exception e) { said = "消せませんでした"; }
                    String message = said;
                    main.post(() -> { if (!gone()) { say(message); load(); } });
                }))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** this screen closed or recreated (rotation): its views are no longer used */
    private boolean gone() { return isFinishing() || isDestroyed() || io.isShutdown(); }

    private void run(Runnable r) {
        if (io.isShutdown()) return;
        try { io.execute(r); } catch (java.util.concurrent.RejectedExecutionException ignored) { }
    }

    private void say(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setPadding(0, dp(3), 0, dp(3));
        return t;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
