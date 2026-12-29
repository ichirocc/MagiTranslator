package nie.translator.rtranslator.tools.gui;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.jane.ReviewReason;

/** The red box of a translation to be checked, the same in the conversation and on the cards of a photo. */
public final class ReviewBox {
    private ReviewBox() {}

    /** what came of 「訳し直す」 for a translation still on the screen */
    public enum Try { NONE, RUNNING, FAILED, BUSY }

    public static int title(@NonNull ReviewReason r) {
        return r.kind == ReviewReason.Kind.NUMBER ? R.string.review_number : r.kind == ReviewReason.Kind.NOT ? R.string.review_not : R.string.review_other;
    }

    /** The words in question: red, bold and underlined; as it was when it cannot be told which they are. */
    public static void mark(@NonNull SpannableStringBuilder text, @Nullable int[] range, int color) {
        if (range == null || range[0] < 0 || range[1] > text.length() || range[0] >= range[1]) return;
        text.setSpan(new ForegroundColorSpan(color), range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new StyleSpan(Typeface.BOLD), range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new UnderlineSpan(), range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** The buttons and the note of component_review_actions, inside {@code box}. */
    public static void actions(@NonNull View box, @NonNull Try state, boolean canTry, @NonNull Runnable again, @NonNull Runnable source) {
        TextView note = box.findViewById(R.id.review_note);
        int text = state == Try.RUNNING ? R.string.review_running : state == Try.FAILED ? R.string.review_failed : state == Try.BUSY ? R.string.review_busy : 0;
        if (text != 0) note.setText(text);
        note.setVisibility(text == 0 ? View.GONE : View.VISIBLE);
        View retry = box.findViewById(R.id.review_again);
        retry.setVisibility(canTry ? View.VISIBLE : View.GONE);
        retry.setEnabled(state != Try.RUNNING);
        retry.setOnClickListener(v -> again.run());
        box.findViewById(R.id.review_source).setOnClickListener(v -> source.run());
    }
}
