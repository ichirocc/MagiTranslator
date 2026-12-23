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
        note.setText(R.string.photo_fix_note);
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
            ((TextView) row.findViewById(R.id.rowTitle)).setText(change(activity, c));
            String hint = offer.sure < 0 ? "" : activity.getString(R.string.photo_fix_sure, offer.sure);
            if (offer.sure >= PhotoFix.SURE_READING && !c.number) hint += "\n" + activity.getString(R.string.photo_fix_writer);
            if (c.number) hint = activity.getString(R.string.photo_fix_number) + (hint.isEmpty() ? "" : "\n" + hint);
            if (!hint.isEmpty()) {
                TextView hintView = row.findViewById(R.id.rowHint);
                hintView.setText(hint);
                hintView.setVisibility(View.VISIBLE);
            }
            CheckBox check = row.findViewById(R.id.rowCheck);
            row.setOnClickListener(v -> {
                boolean on = !taken.remove(c);
                if (on) taken.add(c);
                check.setChecked(on);
                row.setSelected(on);   //for screen readers
                apply.setEnabled(!taken.isEmpty());
            });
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

    /** 突分原理 → 変分原理, the changed characters in bold */
    private static CharSequence change(Activity activity, PhotoFix.Candidate c) {
        String text = activity.getString(R.string.photo_fix_change, c.shownBefore, c.shownAfter);
        SpannableString s = new SpannableString(text);
        int first = text.indexOf(c.shownBefore), second = text.lastIndexOf(c.shownAfter);
        if (first >= 0) s.setSpan(new StyleSpan(Typeface.BOLD), first + c.head, first + c.head + c.before.length(), 0);
        if (second >= 0) s.setSpan(new StyleSpan(Typeface.BOLD), second + c.head, second + c.head + c.after.length(), 0);
        return s;
    }
}
