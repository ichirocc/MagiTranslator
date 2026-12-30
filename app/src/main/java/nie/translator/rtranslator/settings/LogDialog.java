package nie.translator.rtranslator.settings;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.AudioDump;
import nie.translator.rtranslator.tools.CrashLog;

/** The app's log over the whole screen, at its newest lines: copy, share, save to Drive, delete. */
final class LogDialog extends Dialog {
    /** characters shown (the newest): laying out the whole log, about 400,000, held the main thread about 1 s (BUG-36) */
    private static final int SHOWN = 30000;
    /** characters shared (the newest): an intent holds no more */
    private static final int SHARED = 100000;

    private LogDialog(@NonNull Activity activity) {
        super(activity, R.style.MagiFullScreenDialog);
    }

    /** @param pickPlace opens the system's file picker for a new log file */
    static void show(@NonNull Activity activity, @NonNull String log, @NonNull Runnable pickPlace) {
        LogDialog d = new LogDialog(activity);
        View content = d.getLayoutInflater().inflate(R.layout.dialog_log, null);
        d.setContentView(content);
        if (d.getWindow() != null) d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        TextView text = content.findViewById(R.id.log_text);
        text.setText(log.length() > SHOWN ? activity.getString(R.string.log_tail_note) + "\n" + log.substring(log.indexOf('\n', log.length() - SHOWN) + 1) : log);
        ScrollView scroll = content.findViewById(R.id.log_scroll);
        scroll.post(() -> scroll.scrollTo(0, text.getHeight()));   //the newest lines
        content.findViewById(R.id.log_close).setOnClickListener(v -> d.dismiss());
        content.findViewById(R.id.log_copy).setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("MagiTranslator log", log));
        });
        content.findViewById(R.id.log_share).setOnClickListener(v -> {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "MagiTranslator log");
            send.putExtra(Intent.EXTRA_TEXT, log.length() > SHARED ? log.substring(log.length() - SHARED) : log);
            activity.startActivity(Intent.createChooser(send, activity.getString(R.string.log_share)));
        });
        content.findViewById(R.id.log_drive).setOnClickListener(v -> {
            Context app = activity.getApplicationContext();
            Uri file = LogUpload.chosen(app);
            if (file == null) {
                new AlertDialog.Builder(activity)
                        .setMessage(R.string.log_drive_first)
                        .setPositiveButton(R.string.log_drive_choose, (q, w) -> pickPlace.run())
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                return;
            }
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.log_drive)
                    .setItems(new CharSequence[]{activity.getString(R.string.log_drive_again), activity.getString(R.string.log_drive_delete), activity.getString(R.string.log_drive_other)}, (q, which) -> {
                        if (which == 0) LogUpload.save(app, file);
                        else if (which == 1) LogUpload.delete(app, file);
                        else pickPlace.run();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        });
        content.findViewById(R.id.log_clear).setOnClickListener(v -> new AlertDialog.Builder(activity)
                .setMessage(R.string.log_clear_confirm)
                .setPositiveButton(R.string.log_clear, (q, w) -> {
                    CrashLog.clearAll(activity.getApplicationContext());
                    AudioDump.deleteAll();
                    d.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show());
        if (activity instanceof LifecycleOwner) {   //the screen made again behind it: its window goes with it
            DefaultLifecycleObserver closer = new DefaultLifecycleObserver() {
                @Override public void onDestroy(@NonNull LifecycleOwner owner) { d.dismiss(); }
            };
            ((LifecycleOwner) activity).getLifecycle().addObserver(closer);
            d.setOnDismissListener(x -> ((LifecycleOwner) activity).getLifecycle().removeObserver(closer));
        }
        d.show();
    }
}
