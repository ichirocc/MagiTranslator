package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.Calendar;
import java.util.Locale;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.jane.ReviewMarks;
import nie.translator.rtranslator.jane.ReviewReason;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.TalkHistoryStore;
import nie.translator.rtranslator.tools.gui.AccentPalette;
import nie.translator.rtranslator.tools.gui.GuiTools;
import nie.translator.rtranslator.tools.gui.LangBadge;
import nie.translator.rtranslator.tools.gui.ReviewBox;
import nie.translator.rtranslator.tools.gui.RowLook;
import nie.translator.rtranslator.tools.gui.messages.GuiMessage;

/** What the parts of the new conversation screen (setting talkStage) share: colours, sizes, the marked text. */
final class TalkLook {
    private TalkLook() {}

    /** the badge of the language that was spoken, in the colour of the side or of the person, as in the list */
    static void badge(TextView badge, @Nullable CustomLocale language, boolean mine, int person) {
        Context c = badge.getContext();
        int fill, ink;
        if (person >= 3) {
            int[] p = AccentPalette.person(c, person == 3 ? 3 : 4);
            fill = p[0];
            ink = p[1];
        } else if (person == 0) {
            fill = GuiTools.getColor(c, R.attr.colorBackgroundStrong);
            ink = GuiTools.getColor(c, R.attr.colorTextLevel4);
        } else {
            boolean a = person == GuiMessage.BY_LANGUAGE ? mine : person == 1;
            fill = GuiTools.getColor(c, a ? R.attr.magiSpeakerA : R.attr.magiSpeakerB);
            ink = GuiTools.getColor(c, a ? R.attr.magiOnSpeakerA : R.attr.magiOnSpeakerB);
        }
        badge.setText(LangBadge.glyph(language == null ? null : language.getLanguage()));
        badge.setBackgroundTintList(ColorStateList.valueOf(fill));
        badge.setTextColor(ink);
    }

    /** the colour of the name beside the badge */
    static int nameInk(Context c, boolean mine, int person) {
        if (person >= 3) return AccentPalette.person(c, person == 3 ? 3 : 4)[2];
        if (person == 0) return GuiTools.getColor(c, R.attr.colorTextLevel4);
        return GuiTools.getColor(c, (person == GuiMessage.BY_LANGUAGE ? mine : person == 1) ? R.attr.magiSpeakerAText : R.attr.magiSpeakerBText);
    }

    /** the number of the person beside a badge without a name: colours alone do not tell everybody */
    static void person(TextView view, GuiMessage m) {
        view.setVisibility(m.getPerson() > 0 ? View.VISIBLE : View.GONE);
        view.setText(String.valueOf(m.getPerson()));
        view.setTextColor(nameInk(view.getContext(), m.isMine(), m.getPerson()));
    }

    /** the time, with the day when it was not today */
    static String when(long time) {
        Calendar a = Calendar.getInstance(), today = Calendar.getInstance();
        a.setTimeInMillis(time);
        boolean same = a.get(Calendar.YEAR) == today.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR);
        return same ? time(time) : (a.get(Calendar.MONTH) + 1) + "/" + a.get(Calendar.DAY_OF_MONTH) + " " + time(time);
    }

    static String ownName(CustomLocale language) {
        Locale l = language == null ? null : language.getLocale();
        String n = l == null ? "" : l.getDisplayLanguage(l);
        return n.isEmpty() ? "" : n.substring(0, 1).toUpperCase(l) + n.substring(1);
    }

    /** the title to check a kept row by, 0 for none */
    static int check(TalkHistoryStore.Entry e) {
        if (!e.photo) {
            ReviewReason r = ReviewReason.of(code(CustomLocale.getInstance(e.row.from)), code(CustomLocale.getInstance(e.row.to)), e.row.source, e.row.text);
            if (r != null) return ReviewBox.title(r);
        }
        return ReviewMarks.isMarked(e.row.text) ? R.string.review_other : 0;
    }

    static String time(long time) {
        Calendar a = Calendar.getInstance();
        a.setTimeInMillis(time);
        return a.get(Calendar.HOUR_OF_DAY) + ":" + String.format(Locale.ROOT, "%02d", a.get(Calendar.MINUTE));
    }

    static boolean waiting(GuiMessage m) {
        String t = m.getMessage().getText();
        return !m.isFinal() && (t == null || t.isEmpty() || RowLook.PLACEHOLDER.equals(t));
    }

    static void size(TextView view, float sp, float scale) { view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * scale); }

    static void language(TextView view, @Nullable CustomLocale language) {
        view.setTextLocale(language == null || language.getLocale() == null ? Locale.getDefault() : language.getLocale());
        if (language != null) GuiTools.setTextLanguageInfoForAccessibility(view, language);
    }

    /** what to check in a finished or streaming row; null: nothing */
    @Nullable
    static ReviewReason review(GuiMessage m) {
        String source = m.getMessage().getTextToTranslate(), text = m.getMessage().getText();
        if (source == null || source.isEmpty() || waiting(m) || !ReviewMarks.isMarked(text)) return null;
        return ReviewReason.marked(code(m.getSourceLanguage()), code(m.getContentLanguage()), source, text);
    }

    @Nullable
    static String code(@Nullable CustomLocale l) { return l == null ? null : l.getLanguage(); }

    /** the numbers of a text bold and underlined */
    static SpannableStringBuilder numbers(@Nullable String text) {
        SpannableStringBuilder s = new SpannableStringBuilder(text == null ? "" : text);
        for (int[] at : TalkWords.numbers(text)) {
            s.setSpan(new StyleSpan(Typeface.BOLD), at[0], at[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            s.setSpan(new UnderlineSpan(), at[0], at[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return s;
    }

    /**
     * The largest size at which the content is not higher than this, in whole sp steps.
     * @return the size in sp; the smallest one when the text does not fit at all ({@link #over})
     */
    static float fit(View content, TextView text, int width, int height, float maxSp, float minSp) {
        int low = Math.round(minSp), high = Math.max(low, Math.round(maxSp));
        while (low < high) {
            int mid = (low + high + 1) / 2;
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, mid);
            if (over(content, width, height)) high = mid - 1; else low = mid;
        }
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, low);
        return low;
    }

    static boolean over(View content, int width, int height) {
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return content.getMeasuredHeight() > height;
    }

    /** the button under a text that is longer than its place: the next part, and from the end back to the start */
    static void pages(ScrollView box, View button) {
        button.setOnClickListener(v -> {
            if (box.canScrollVertically(1)) box.smoothScrollBy(0, box.getHeight() * 3 / 4);
            else box.smoothScrollTo(0, 0);
        });
    }

    /** a tap, or a drag up or down */
    static void tapOrDrag(View view, boolean down, Runnable then) {
        view.setOnClickListener(v -> then.run());
        final float far = ViewConfiguration.get(view.getContext()).getScaledTouchSlop() * 2f;
        final float[] from = {0};
        view.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) from[0] = e.getRawY();
            float moved = e.getRawY() - from[0];
            if (e.getAction() == MotionEvent.ACTION_UP && (down ? moved > far : moved < -far)) {
                v.setPressed(false);
                v.cancelPendingInputEvents();
                then.run();
                return true;
            }
            return false;
        });
    }
}
