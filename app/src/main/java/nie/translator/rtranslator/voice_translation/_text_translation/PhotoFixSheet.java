package nie.translator.rtranslator.voice_translation._text_translation;

import android.app.Activity;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.gui.Sheets;

/** magi.442: the likely misreadings of a photo, each beside its piece of the photo. None is chosen beforehand. */
final class PhotoFixSheet {
    private PhotoFixSheet() {}

    interface Listener {
        void onTaken(List<PhotoFix.Candidate> taken);
    }

    static void show(Activity activity, List<PhotoFixSearch.Offer> offers, Listener listener) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        LayoutInflater inflater = activity.getLayoutInflater();
        View content = inflater.inflate(R.layout.sheet_choice, null);
        BottomSheetDialog dialog = Sheets.create(activity, content);
        if (dialog == null) return;
        ((TextView) content.findViewById(R.id.sheetTitle)).setText(R.string.photo_fix_title);
        TextView note = content.findViewById(R.id.sheetNote);
        boolean guessed = false;
        for (PhotoFixSearch.Offer offer : offers) guessed |= !offer.change.onlyDoubtful();
        note.setText(guessed ? R.string.photo_fix_note : R.string.photo_fix_note_doubtful);
        note.setVisibility(View.VISIBLE);
        LinearLayout rows = content.findViewById(R.id.sheetRows);
        float density = activity.getResources().getDisplayMetrics().density;

        List<PhotoFix.Candidate> taken = new ArrayList<>();
        MaterialButton apply = new MaterialButton(activity);
        apply.setText(R.string.photo_fix_apply);
        apply.setEnabled(false);
        for (PhotoFixSearch.Offer offer : offers) {
            PhotoFix.Candidate c = offer.change;
            View row = inflater.inflate(R.layout.component_row_photo_fix, rows, false);
            if (offer.piece != null) {
                ImageView piece = row.findViewById(R.id.rowPiece);
                piece.setImageBitmap(offer.piece);
                piece.setVisibility(View.VISIBLE);
                //one height whatever the print's size: small print is enlarged; a piece of vertical writing is taller
                ViewGroup.LayoutParams size = piece.getLayoutParams();
                size.height = (int) ((offer.piece.getHeight() > offer.piece.getWidth() ? 200 : 56) * density);
                piece.setLayoutParams(size);
            }
            TextView title = row.findViewById(R.id.rowTitle);
            title.setText(change(activity, c));
            String doubt = c.onlyDoubtful() ? activity.getString(R.string.photo_fix_doubtful) + "\n" : "";
            String hint = offer.sure < 0 ? "" : activity.getString(R.string.photo_fix_sure, offer.sure);
            hint = doubt + hint;
            if (offer.sure >= PhotoFix.SURE_READING && !c.number) hint += "\n" + activity.getString(R.string.photo_fix_writer);
            if (c.number) hint = activity.getString(R.string.photo_fix_number) + (hint.isEmpty() ? "" : "\n" + hint);
            if (!hint.isEmpty()) {
                TextView hintView = row.findViewById(R.id.rowHint);
                hintView.setText(hint);
                hintView.setVisibility(View.VISIBLE);
            }
            CheckBox check = row.findViewById(R.id.rowCheck);
            PhotoFix.Candidate[] now = {c};   //the user's own words once they are written
            Runnable toggle = () -> {
                boolean on = !taken.remove(now[0]);
                if (on) taken.add(now[0]);
                check.setChecked(on);
                row.setSelected(on);   //for screen readers
                apply.setEnabled(!taken.isEmpty());
            };
            Runnable write = () -> write(activity, offer, now[0], text -> {
                PhotoFix.Candidate typed = c.typed(text);
                if (taken.contains(now[0])) toggle.run();
                now[0] = typed == null ? c : typed;
                title.setText(change(activity, now[0]));
                check.setVisibility(now[0].onlyDoubtful() ? View.INVISIBLE : View.VISIBLE);
                if (typed != null) toggle.run();
            });
            check.setVisibility(c.onlyDoubtful() ? View.INVISIBLE : View.VISIBLE);
            row.setOnClickListener(v -> (now[0].onlyDoubtful() ? write : toggle).run());
            row.findViewById(R.id.rowWrite).setOnClickListener(v -> write.run());
            rows.addView(row);
        }
        LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (56 * density));
        place.setMargins((int) (20 * density), (int) (8 * density), (int) (20 * density), 0);
        rows.addView(apply, place);
        apply.setOnClickListener(v -> {
            dialog.dismiss();
            listener.onTaken(taken);
        });
        dialog.show();
    }

    /**
     * magi.447: the characters in a field, their piece of the photo above it: the user writes them with the phone's own
     * keyboard, whose conversion knows the words. The doubtful ones are selected, so that writing replaces them.
     */
    private static void write(Activity activity, PhotoFixSearch.Offer offer, PhotoFix.Candidate c, java.util.function.Consumer<String> done) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        float density = activity.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (24 * density), (int) (12 * density), (int) (24 * density), 0);
        if (offer.piece != null) {
            ImageView piece = new ImageView(activity);
            piece.setImageBitmap(offer.piece);
            piece.setAdjustViewBounds(true);
            piece.setScaleType(ImageView.ScaleType.FIT_START);
            piece.setContentDescription(activity.getString(R.string.photo_fix_piece));
            box.addView(piece, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (int) ((offer.piece.getHeight() > offer.piece.getWidth() ? 160 : 72) * density)));
        }
        String text = c.typed ? c.shownAfter : c.shownBefore;
        android.widget.EditText field = new android.widget.EditText(activity);
        field.setText(text);
        field.setTextSize(22);
        field.setSingleLine(true);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setImeHintLocales(new android.os.LocaleList(java.util.Locale.JAPANESE));   //a keyboard with several languages opens in Japanese
        box.addView(field, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int from = Math.min(c.head, text.length()), to = Math.min(from + (c.typed ? c.after : c.before).length(), text.length());
        androidx.appcompat.app.AlertDialog dialog = new androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle(R.string.photo_fix_write)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> done.accept(field.getText().toString()))
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        field.setOnEditorActionListener((v, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            done.accept(field.getText().toString());
            dialog.dismiss();
            return true;
        });
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
        field.requestFocus();
        field.setSelection(from, to);
    }

    /** 突分原理 → 変分原理, the changed characters in bold */
    private static CharSequence change(Activity activity, PhotoFix.Candidate c) {
        if (c.onlyDoubtful()) {
            SpannableString s = new SpannableString(c.shownBefore);
            s.setSpan(new StyleSpan(Typeface.BOLD), c.head, c.head + c.before.length(), 0);
            return s;
        }
        String text = activity.getString(R.string.photo_fix_change, c.shownBefore, c.shownAfter);
        SpannableString s = new SpannableString(text);
        int first = text.indexOf(c.shownBefore), second = text.lastIndexOf(c.shownAfter);
        if (first >= 0) s.setSpan(new StyleSpan(Typeface.BOLD), first + c.head, first + c.head + c.before.length(), 0);
        if (second >= 0) s.setSpan(new StyleSpan(Typeface.BOLD), second + c.head, second + c.head + c.after.length(), 0);
        return s;
    }
}
