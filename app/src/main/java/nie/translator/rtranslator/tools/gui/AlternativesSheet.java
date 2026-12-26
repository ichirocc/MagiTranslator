package nie.translator.rtranslator.tools.gui;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.jane.Alternatives;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator;

/**
 * 代案 (ほかの言い方): a sheet with other wordings of one translation (Translator.alternatives), each with its Japanese as a
 * rough check. They come one by one while the sheet is open; closing it ends the search. Nothing is logged.
 */
public final class AlternativesSheet {
    private AlternativesSheet() {}

    public interface OnPick {
        void onPick(String text);
    }

    /** @param shown the translation on the screen now; {@code pick} is told on the main thread which one takes its place */
    public static void show(@Nullable Activity activity, Global global, @Nullable String source, String src, String tgt, String shown, @NonNull OnPick pick) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (!Alternatives.offered(src, tgt, source)) {
            Toast.makeText(activity, R.string.alternatives_not_offered, Toast.LENGTH_LONG).show();
            return;
        }
        final Translator translator = global.getTranslator();
        if (translator == null) return;
        LayoutInflater inflater = activity.getLayoutInflater();
        View content = inflater.inflate(R.layout.sheet_choice, null);
        final BottomSheetDialog dialog = Sheets.create(activity, content);
        if (dialog == null) return;
        ((TextView) content.findViewById(R.id.sheetTitle)).setText(R.string.alternatives_title);
        final TextView note = content.findViewById(R.id.sheetNote);
        note.setText(R.string.alternatives_searching);
        note.setVisibility(View.VISIBLE);
        final LinearLayout rows = content.findViewById(R.id.sheetRows);
        final float scale = AppFontScale.of(activity);
        final AtomicBoolean closed = new AtomicBoolean(false);
        dialog.setOnDismissListener(d -> closed.set(true));
        final Handler main = new Handler(Looper.getMainLooper());
        //magi.510: one word chosen anew, the sentence written again around it
        View other = inflater.inflate(R.layout.component_row_sheet_choice, rows, false);
        ((TextView) other.findViewById(R.id.rowTitle)).setText(R.string.word_choice_title);
        TextView about = other.findViewById(R.id.rowHint);
        about.setText(R.string.word_choice_about);
        about.setVisibility(View.VISIBLE);
        other.setOnClickListener(v -> {
            if (closed.getAndSet(true)) return;
            dialog.dismiss();   // ends the search
            WordChoiceDialog.show(activity, global, source.trim(), src, tgt, pick);
        });
        ((ViewGroup) rows.getParent()).addView(other);   // below the wordings, which are counted
        dialog.show();

        Thread search = new Thread(() -> {
            List<Alternatives.Choice> all = null;
            try {
                all = translator.alternatives(source, src, tgt, shown, closed::get, c -> main.post(() -> {
                    if (closed.get()) return;
                    View row = inflater.inflate(R.layout.component_row_sheet_choice, rows, false);
                    TextView title = row.findViewById(R.id.rowTitle), hint = row.findViewById(R.id.rowHint);
                    title.setText(c.text);
                    title.setTextLocale(Locale.forLanguageTag(tgt));
                    title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f * scale);
                    if (!c.back.isEmpty()) {
                        hint.setText(activity.getString(R.string.alternatives_back, c.back));
                        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * scale);
                        hint.setVisibility(View.VISIBLE);
                    }
                    row.setOnClickListener(v -> {
                        if (closed.getAndSet(true)) return;   // two quick taps
                        dialog.dismiss();
                        pick.onPick(c.text);
                    });
                    rows.addView(row);
                }));
            } catch (RuntimeException e) {
                android.util.Log.i("alternatives", "not finished: " + e.getClass().getSimpleName());
            }
            final boolean ran = all != null;
            main.post(() -> {
                if (closed.get()) return;
                note.setText(rows.getChildCount() > 0 ? R.string.alternatives_choose : ran ? R.string.alternatives_none : R.string.alternatives_busy);
            });
        }, "alternatives");
        search.setDaemon(true);
        search.start();
    }
}
