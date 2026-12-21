package nie.translator.rtranslator.tools.gui;

import android.app.Activity;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import nie.translator.rtranslator.R;

/**
 * magi.417: bottom sheets (the language list, the text screen's history, the mode and text size choices), in place
 * of centred dialogs. A sheet is a dialog: the activity under it is not stopped, so the conversation goes on
 * listening while one is open. The look comes from the theme attr bottomSheetDialogTheme (styles.xml).
 */
public final class Sheets {
    private Sheets() {}

    public interface OnChoice {
        void onChoice(int index);
    }

    /**
     * A sheet with this content, fully open and without the half-open step. Not shown yet: the caller sets the
     * content up and calls show(). Null when the activity is going away (a late call on a gone window threw
     * BadTokenException: magi.214).
     */
    @Nullable
    public static BottomSheetDialog create(@Nullable Activity activity, @NonNull View content) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        BottomSheetDialog dialog = new BottomSheetDialog(activity);
        dialog.setContentView(content);
        BottomSheetBehavior<?> behavior = dialog.getBehavior();
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        return dialog;
    }

    /**
     * Shows a sheet with a title, an optional note and rows to choose from; the row at {@code checked} carries the check.
     * @param hints       a second line for each row, or null
     * @param titleScales a factor on each row's title size (the text size sheet shows each size in itself), or null
     * @param closeOnChoice true: a tap closes the sheet and then tells the listener; false: the sheet stays, the
     *                      check moves to the tapped row and the listener is told each time
     * @return the shown sheet, or null when the activity is going away
     */
    @Nullable
    public static BottomSheetDialog choices(@Nullable Activity activity, CharSequence title, @Nullable CharSequence note, CharSequence[] titles,
                                            @Nullable CharSequence[] hints, @Nullable float[] titleScales, int checked, boolean closeOnChoice, @NonNull OnChoice listener) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        LayoutInflater inflater = activity.getLayoutInflater();
        View content = inflater.inflate(R.layout.sheet_choice, null);
        final BottomSheetDialog dialog = create(activity, content);
        if (dialog == null) return null;
        TextView titleView = content.findViewById(R.id.sheetTitle);
        TextView noteView = content.findViewById(R.id.sheetNote);
        LinearLayout rows = content.findViewById(R.id.sheetRows);
        titleView.setText(title);
        if (note != null && note.length() > 0) {
            noteView.setText(note);
            noteView.setVisibility(View.VISIBLE);
        }
        final View[] checks = new View[titles.length];
        final View[] rowViews = new View[titles.length];
        for (int i = 0; i < titles.length; i++) {
            final int index = i;
            View row = inflater.inflate(R.layout.component_row_sheet_choice, rows, false);
            TextView rowTitle = row.findViewById(R.id.rowTitle);
            TextView rowHint = row.findViewById(R.id.rowHint);
            rowTitle.setText(titles[i]);
            if (titleScales != null && i < titleScales.length) rowTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * titleScales[i]);
            if (hints != null && i < hints.length && hints[i] != null) {
                rowHint.setText(hints[i]);
                rowHint.setVisibility(View.VISIBLE);
            }
            checks[i] = row.findViewById(R.id.rowCheck);
            rowViews[i] = row;
            mark(row, checks[i], i == checked);
            row.setOnClickListener(v -> {
                if (closeOnChoice) {
                    dialog.dismiss();
                } else {
                    for (int k = 0; k < checks.length; k++) mark(rowViews[k], checks[k], k == index);
                }
                listener.onChoice(index);
            });
            rows.addView(row);
        }
        dialog.show();
        return dialog;
    }

    private static void mark(View row, View check, boolean chosen) {
        check.setVisibility(chosen ? View.VISIBLE : View.INVISIBLE);
        row.setSelected(chosen);   //screen readers say which row is the chosen one
    }
}
