package nie.translator.rtranslator.tools.gui;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.jane.Alternatives;
import nie.translator.rtranslator.jane.UserDictionary;
import nie.translator.rtranslator.jane.UserGlossary;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator;

/**
 * magi.510: one word of the sentence and the translation the user wants for it; the sentence is written again around it
 * (Translator.alternativeWithWord) and shown before it takes the place of the translation. On request the word is kept
 * in the user's glossary. Nothing typed here is logged.
 */
final class WordChoiceDialog {
    private WordChoiceDialog() {}

    static void show(@Nullable Activity activity, Global global, String source, String src, String tgt, @NonNull AlternativesSheet.OnPick pick) {
        if (gone(activity)) return;
        final int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(pad, pad / 2, pad, 0);
        TextView sentence = text(activity, source, 16);
        sentence.setTextLocale(Locale.forLanguageTag(src));
        sentence.setTextIsSelectable(true);   // a word can be copied from it
        form.addView(sentence);
        final EditText word = field(activity, form, R.string.word_choice_word, src);
        final EditText chosen = field(activity, form, R.string.word_choice_chosen, tgt);
        final CheckBox keep = new CheckBox(activity);
        keep.setText(R.string.word_choice_keep);
        form.addView(keep);
        final TextView note = text(activity, "", 14);
        note.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        form.addView(note);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.word_choice_title)
                .setView(scroll)
                .setPositiveButton(R.string.word_choice_write, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setCanceledOnTouchOutside(false);   // what was typed is not lost by a touch beside the dialog
        final AtomicBoolean closed = new AtomicBoolean(false);
        dialog.setOnDismissListener(d -> closed.set(true));
        final Handler main = new Handler(Looper.getMainLooper());
        dialog.setOnShowListener(x -> {
            final Button write = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            write.setOnClickListener(b -> {
                final String w = typed(word), c = typed(chosen);
                final Alternatives.WordProblem wrong = Alternatives.wordProblem(source, tgt, w, c);
                if (wrong != null) {
                    note.setText(wrong == Alternatives.WordProblem.EMPTY ? R.string.word_choice_empty
                            : wrong == Alternatives.WordProblem.NOT_IN_SENTENCE ? R.string.word_choice_not_in_sentence : R.string.word_choice_wrong_script);
                    return;
                }
                final Translator translator = global.getTranslator();
                if (translator == null) return;
                write.setEnabled(false);
                note.setText(R.string.word_choice_writing);
                Thread t = new Thread(() -> {
                    Alternatives.Choice found = null;
                    try {
                        found = translator.alternativeWithWord(source, src, tgt, w, c, closed::get);
                    } catch (RuntimeException e) {
                        android.util.Log.i("alternatives", "word not finished: " + e.getClass().getSimpleName());
                    }
                    final Alternatives.Choice got = found;
                    final boolean kept = got == null || Alternatives.senseKept(src, tgt, source, got);
                    main.post(() -> {
                        if (closed.get() || gone(activity)) return;
                        write.setEnabled(true);
                        if (got == null) { note.setText(R.string.word_choice_failed); return; }
                        note.setText("");
                        offer(activity, got, kept, () -> {
                            if (closed.get()) return;
                            boolean store = keep.isChecked();
                            dialog.dismiss();
                            pick.onPick(got.text);
                            if (store) store(activity, main, src, tgt, w, c);
                        });
                    });
                }, "alternatives");
                t.setDaemon(true);
                t.start();
            });
        });
        dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    /** the sentence as written again, before it takes the place of the translation; "back" leaves the words to be changed */
    private static void offer(Activity activity, Alternatives.Choice c, boolean kept, Runnable taken) {
        StringBuilder b = new StringBuilder(c.text);
        if (!c.back.isEmpty()) b.append("\n\n").append(activity.getString(R.string.alternatives_back, c.back));
        if (!kept) b.append("\n\n").append(activity.getString(R.string.word_choice_sense));
        new AlertDialog.Builder(activity)
                .setTitle(R.string.word_choice_result)
                .setMessage(b)
                .setPositiveButton(R.string.word_choice_take, (d, i) -> taken.run())
                .setNegativeButton(R.string.word_choice_again, null)
                .show();
    }

    private static void store(Activity activity, Handler main, String src, String tgt, String word, String chosen) {
        final android.content.Context app = activity.getApplicationContext();
        new Thread(() -> {
            String said;
            try {
                String[] r = Alternatives.glossaryRow(src, tgt, word, chosen);
                UserGlossary.put(new File(app.getFilesDir(), UserDictionary.DIR_NAME), null, r[0], r[1], r[2], r[3]);
                said = app.getString(R.string.word_choice_stored);
            } catch (IllegalArgumentException e) {
                said = e.getMessage();   // a message for the user: already there, too long
            } catch (Exception e) {
                said = app.getString(R.string.word_choice_not_stored);
            }
            final String message = said;
            main.post(() -> Toast.makeText(app, message, Toast.LENGTH_LONG).show());
        }, "my-words").start();
    }

    private static boolean gone(@Nullable Activity a) {
        return a == null || a.isFinishing() || a.isDestroyed();
    }

    private static String typed(EditText e) {
        return e.getText().toString().replaceAll("[\\t\\r\\n]+", " ").trim();
    }

    private static TextView text(Activity activity, CharSequence s, int sp) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(sp * AppFontScale.of(activity));
        return t;
    }

    private static EditText field(Activity activity, LinearLayout form, int label, String language) {
        TextView name = text(activity, activity.getString(label), 14);
        name.setPadding(0, Math.round(12 * activity.getResources().getDisplayMetrics().density), 0, 0);
        EditText e = new EditText(activity);
        e.setId(android.view.View.generateViewId());
        name.setLabelFor(e.getId());
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setImeHintLocales(new android.os.LocaleList(Locale.forLanguageTag(language)));
        form.addView(name);
        form.addView(e);
        return e;
    }
}
