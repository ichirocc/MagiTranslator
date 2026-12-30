package nie.translator.rtranslator.bigtr.keeper;

import nie.translator.rtranslator.BuildConfig;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;


import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;

/** 画面。上に小さなボタンの列、下に Colab のページ。ページそのものは Keeper が持つ（画面が無くなっても続く）。 */
public class KeeperActivity extends Activity {
    private static final int ON = 0xFF8AB4F8;       // いま開いているページのボタンの色
    private static final int WARN = 0xFFFFB74D;
    private static final int ASK_NOTIFY = 1;
    private static final int ASK_CAMERA = 2;

    private Keeper keeper;
    private KeepLog log;
    private GeckoView view;
    private TextView status;
    private int tabColor;
    private boolean onScreen;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        seen = BigTrMode.connected();
        log = KeepLog.get(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        // magi: this page is shown only for what the user alone can do in it; one line says what, and it closes by itself
        status = new TextView(this);
        status.setTextSize(15);
        status.setPadding(24, 0, 0, 0);
        bar.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(button("閉じる", this::finish));
        Button more = button("︙", null);
        more.setContentDescription("メニュー");
        more.setOnClickListener(this::showMenu);
        bar.addView(more);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        view = new GeckoView(this);
        root.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        tabColor = status.getCurrentTextColor();
        setContentView(root);

        keeper = Keeper.get(this);
        keeper.attach(this);
        openTestPage(getIntent());
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, ASK_NOTIFY);
        } else {
            askBatteryOnce();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == ASK_CAMERA) {
            keeper.cameraAnswered();
        } else {
            askBatteryOnce();
        }
    }

    void askCamera() {
        requestPermissions(new String[] {Manifest.permission.CAMERA}, ASK_CAMERA);
    }

    private Button button(String label, Runnable r) {
        Button bt = new Button(this);
        bt.setText(label);
        bt.setTextSize(13);
        bt.setMinWidth(0);
        bt.setMinimumWidth(0);
        bt.setOnClickListener(v -> {
            log.add("ボタン「" + label + "」");
            try {
                r.run();
            } catch (RuntimeException e) {
                log.add("ボタン「" + label + "」で失敗: " + e);
            }
        });
        return bt;
    }

    private void showMenu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add("記録").setOnMenuItemClickListener(i -> {
            showLog();
            return true;
        });
        if (keeper.page() == Keeper.Page.BIGTR_L4 && BigTrMode.on()) {
            m.getMenu().add("小さい方の割り当てで開き直す").setOnMenuItemClickListener(i -> {
                keeper.smaller("メニュー");
                return true;
            });
        }
        if (!batteryFree()) {
            m.getMenu().add("電池の制限を外す").setOnMenuItemClickListener(i -> {
                askBattery();
                return true;
            });
        }
        m.show();
    }

    private void showLog() {
        showLog(this);
    }

    /** the record: times, states, counts and reasons, never a sentence */
    static void showLog(Activity a) {
        final String text = "高精度の訳 " + BuildConfig.VERSION_NAME + " / Android " + Build.VERSION.RELEASE + "\n" + KeepLog.get(a).text();
        new AlertDialog.Builder(a)
                .setTitle("記録")
                .setMessage(text)
                .setPositiveButton("共有", (d, w) -> {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_SUBJECT, "高精度の訳の記録");
                    i.putExtra(Intent.EXTRA_TEXT, text);
                    a.startActivity(Intent.createChooser(i, "記録を共有"));
                })
                .setNegativeButton("閉じる", null)
                .show();
    }

    /** Keeper の今の状態を画面に映す。 */
    void refresh() {
        GeckoSession s = keeper == null ? null : keeper.top();
        if (onScreen && s != null && s.isOpen() && view.getSession() != s) {
            view.releaseSession();
            view.setSession(s);
        }
        String note = keeper == null ? null : keeper.note();
        status.setText(note != null ? note : guide());
        status.setTextColor(note == null ? tabColor : WARN);
    }

    /** the one line above the page: what only the user can do here */
    private String guide() {
        String at = keeper == null ? null : keeper.location();
        if (at != null && at.contains("accounts.google.")) return "ログインしてください（パスキーが使えないときは「別の方法を試す」→ パスワード）";
        if (BigTrMode.connected()) return "つながっています";
        if (!BigTrMode.on()) return "高精度の訳は終わっています";
        if (keeper != null && keeper.page() == Keeper.Page.BIGTR) return "大きい方が空いていません。小さい方の ▶ を押してください";
        if (BigTrMode.runAgain()) return "▶ をもう 1 度押してください（前の回は終わっています）";
        return "▶ を 1 度押してください（画面の確かめが出たら押してください）";
    }

    /** the page answered already when it was opened: the user only looks at it */
    private boolean seen;
    /** the page answers: nothing is left to do here. Without a model chosen before, the list comes next. */
    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            if (BigTrMode.connected()) {
                if (!seen) {   //opened by the user to look at the page itself: it stays
                    android.widget.Toast.makeText(KeeperActivity.this, "つながりました", android.widget.Toast.LENGTH_LONG).show();
                    if (BigTrMode.on()) BigTrDetailActivity.open(KeeperActivity.this, BigTrMode.chosen(KeeperActivity.this) == null);
                    finish();
                    return;
                }
            }
            refresh();
            status.postDelayed(this, 1000);
        }
    };

    void releaseView() {
        view.releaseSession();
    }

    boolean isOnScreen() {
        return onScreen;
    }

    private boolean batteryFree() {
        return ((PowerManager) getSystemService(POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName());
    }

    /** 入れて最初に開いたときだけ、こちらから聞く（以後は、上の「電池の制限あり」を押したとき）。 */
    private void askBatteryOnce() {
        SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        if (!batteryFree() && !prefs.getBoolean("askedBattery", false)) {
            prefs.edit().putBoolean("askedBattery", true).apply();
            askBattery();
        }
    }

    private void askBattery() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    /** 動作確認用（開発版だけ）: adb から渡したページを開く。渡す版では使えない。 */
    private void openTestPage(Intent i) {
        String test = BuildConfig.DEBUG && i != null ? i.getStringExtra("url") : null;
        if (test != null) {
            keeper.top().loadUri(test);
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        openTestPage(i);
    }

    @Override
    protected void onStart() {
        super.onStart();
        onScreen = true;
        startForegroundService(new Intent(this, KeepService.class));
        keeper.ensureOpen("画面を開いた", false);
        keeper.keepActive();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();      // 電池の設定から戻ったとき
        status.removeCallbacks(watch);
        status.postDelayed(watch, 1000);
    }

    @Override
    protected void onStop() {
        super.onStop();
        onScreen = false;
        view.releaseSession();  // 付けたままだと、このあと描く場所が消えるときに GeckoView がページを「見えていない」扱いにする
        keeper.keepActive();
    }

    @Override
    protected void onDestroy() {
        keeper.detach(this);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (!keeper.back()) {
            finish();       // the page itself stays with Keeper
        }
    }
}
