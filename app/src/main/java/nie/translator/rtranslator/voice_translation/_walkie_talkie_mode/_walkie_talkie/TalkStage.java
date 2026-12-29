package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import android.text.SpannableStringBuilder;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.jane.Alternatives;
import nie.translator.rtranslator.jane.ReviewReason;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.gui.AppFontScale;
import nie.translator.rtranslator.tools.gui.GuiTools;
import nie.translator.rtranslator.tools.gui.NumberEcho;
import nie.translator.rtranslator.tools.gui.ReviewBox;
import nie.translator.rtranslator.tools.gui.messages.GuiMessage;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.AsrDoubt;

/**
 * Setting talkStage: the sentence of now as large as it fits, over the list of rows, which goes on under it unchanged.
 * It is drawn anew from the rows at every change ({@link #refresh}); nothing is kept here but what the user opened.
 */
final class TalkStage {
    private static final float TEXT_MAX = 38, TEXT_MIN = 17, SOURCE = 17;

    private final View root, prev, prevLine, box, reviewActions, heardRow, content;
    private final android.widget.LinearLayout older;
    private final TextView prevPerson, prevBadge, prevSource, prevText, badge, name, time, source, sourceMore, reviewHead, text, notes, more, heard;
    private final ScrollView scroll;
    private final TalkHost host;
    private final int errorColor, inset;
    private GuiMessage now;
    private long shownId = Long.MIN_VALUE;
    private boolean sourceOpen = false;
    /** the size of a translation still being written only gets smaller: it does not jump with every word */
    private float cap = TEXT_MAX;
    private float scale = 1;
    private boolean fitPlanned = false;
    /** the sentence that did not fit beside the older ones: they make room for it until the next sentence */
    private long crowdedId = Long.MIN_VALUE;

    TalkStage(View root, TalkHost host) {
        this.root = root;
        this.host = host;
        prev = root.findViewById(R.id.talk_prev);
        prevLine = root.findViewById(R.id.talk_prev_line);
        prevBadge = root.findViewById(R.id.talk_prev_badge);
        older = root.findViewById(R.id.talk_older);
        prevPerson = root.findViewById(R.id.talk_prev_person);
        prevSource = root.findViewById(R.id.talk_prev_source);
        prevText = root.findViewById(R.id.talk_prev_text);
        badge = root.findViewById(R.id.talk_badge);
        name = root.findViewById(R.id.talk_name);
        time = root.findViewById(R.id.talk_time);
        scroll = root.findViewById(R.id.talk_scroll);
        content = root.findViewById(R.id.talk_content);
        source = root.findViewById(R.id.talk_source);
        sourceMore = root.findViewById(R.id.talk_source_more);
        box = root.findViewById(R.id.talk_box);
        reviewHead = root.findViewById(R.id.review_box_head);
        text = root.findViewById(R.id.talk_text);
        notes = root.findViewById(R.id.talk_notes);
        reviewActions = root.findViewById(R.id.talk_review_actions);
        more = root.findViewById(R.id.talk_more);
        heardRow = root.findViewById(R.id.talk_heard_row);
        heard = root.findViewById(R.id.talk_heard);
        errorColor = GuiTools.getColor(root.getContext(), R.attr.colorError);
        inset = Math.round(12 * root.getResources().getDisplayMetrics().density);

        TalkLook.tapOrDrag(prev, true, host::openHistory);
        TalkLook.tapOrDrag(older, true, host::openHistory);
        TalkLook.pages(scroll, more);
        if (host.group()) root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot) root.post(this::refresh);   //another number of sentences has room
        });
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> labelMore());
        sourceMore.setOnClickListener(v -> { sourceOpen = true; fit(); });
        content.setOnClickListener(v -> {
            if (now != null && !TalkLook.waiting(now)) host.fullScreen(now.getMessage().getText(), now.getContentLanguage());
        });
        content.setOnLongClickListener(v -> {
            if (now == null || !now.isFinal() || now.getMessage().getTextToTranslate() == null) return false;
            host.alternatives(now);
            return true;
        });
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) planFit();
        });
    }

    boolean isShown() { return root.getVisibility() == View.VISIBLE; }

    /** the rows changed, or the text size */
    void refresh() {
        List<GuiMessage> rows = host.rows();
        boolean[] instant = new boolean[rows.size()];
        for (int i = 0; i < instant.length; i++) instant[i] = rows.get(i).getState() != GuiMessage.STATE_NORMAL;
        int[] at = TalkWords.pick(instant);
        root.setVisibility(rows.isEmpty() ? View.GONE : View.VISIBLE);   //the empty conversation shows its description
        if (rows.isEmpty()) { shownId = Long.MIN_VALUE; now = null; return; }
        float s = AppFontScale.of(root.getContext());
        if (s != scale) { scale = s; cap = TEXT_MAX * s; crowdedId = Long.MIN_VALUE; }

        GuiMessage before = at[1] < 0 ? null : rows.get(at[1]);
        prev.setVisibility(before == null ? View.GONE : View.VISIBLE);
        prevLine.setVisibility(prev.getVisibility());
        if (before != null) {
            TalkLook.badge(prevBadge, before.getSourceLanguage(), before.isMine(), before.getPerson());
            TalkLook.person(prevPerson, before);
            String said = before.getMessage().getTextToTranslate();
            prevSource.setVisibility(said == null || said.isEmpty() ? View.GONE : View.VISIBLE);
            prevSource.setText(said);
            prevText.setText(TalkLook.waiting(before) ? root.getContext().getString(R.string.row_translating) : before.getMessage().getText());
            TalkLook.size(prevSource, 13, scale);
            TalkLook.size(prevText, 16, scale);
            TalkLook.language(prevSource, before.getSourceLanguage());
            TalkLook.language(prevText, before.getContentLanguage());
            prev.setContentDescription(root.getContext().getString(R.string.talk_prev_description, prevText.getText()));
        }

        showOlder(rows, instant, at[1], at[0] >= 0 && rows.get(at[0]).getMessageID() == crowdedId);

        GuiMessage hearing = at[2] < 0 ? null : rows.get(at[2]);
        heardRow.setVisibility(hearing == null ? View.INVISIBLE : View.VISIBLE);   //its place stays: the translation above does not jump
        if (hearing != null) {
            heard.setText(hearing.getMessage().getText());
            TalkLook.size(heard, 16, scale);
        }
        showNow(at[0] < 0 ? null : rows.get(at[0]));
        fit();
    }

    /** group mode: several people talk one after another, so more of what was just said stays in sight */
    private void showOlder(List<GuiMessage> rows, boolean[] instant, int before, boolean crowded) {
        android.content.res.Resources res = root.getResources();
        int most = host.group() && !crowded ? TalkWords.olderRoom(root.getHeight() / res.getDisplayMetrics().density, scale * res.getConfiguration().fontScale) : 0;
        int[] at = TalkWords.older(instant, before, most);
        older.setVisibility(at.length == 0 ? View.GONE : View.VISIBLE);
        while (older.getChildCount() > at.length) older.removeViewAt(older.getChildCount() - 1);
        while (older.getChildCount() < at.length) android.view.LayoutInflater.from(root.getContext()).inflate(R.layout.component_talk_older_row, older, true);
        for (int i = 0; i < at.length; i++) {
            GuiMessage m = rows.get(at[i]);
            View row = older.getChildAt(i);
            TalkLook.badge(row.findViewById(R.id.talk_older_badge), m.getSourceLanguage(), m.isMine(), m.getPerson());
            TalkLook.person(row.findViewById(R.id.talk_older_person), m);
            TextView t = row.findViewById(R.id.talk_older_text);
            t.setText(TalkLook.waiting(m) ? root.getContext().getString(R.string.row_translating) : m.getMessage().getText());
            TalkLook.size(t, 16, scale);
            TalkLook.language(t, m.getContentLanguage());
        }
    }

    private void showNow(GuiMessage m) {
        now = m;
        int seen = m == null ? View.INVISIBLE : View.VISIBLE;
        badge.setVisibility(seen);
        name.setVisibility(seen);
        time.setVisibility(seen);
        content.setVisibility(seen);
        if (m == null) return;
        if (m.getMessageID() != shownId || m.isFinal()) cap = TEXT_MAX * scale;
        if (m.getMessageID() != shownId) {
            shownId = m.getMessageID();
            sourceOpen = false;
            scroll.scrollTo(0, 0);
        }
        TalkLook.badge(badge, m.getSourceLanguage(), m.isMine(), m.getPerson());
        String language = ownName(m.getSourceLanguage());
        name.setText(m.getPerson() > 0 ? language + " " + m.getPerson() : language);   //the number too, as in the list
        name.setTextColor(TalkLook.nameInk(root.getContext(), m.isMine(), m.getPerson()));
        time.setText(TalkLook.time(m.getTime()));

        String said = m.getMessage().getTextToTranslate(), shown = m.getMessage().getText();
        boolean hasSource = said != null && !said.isEmpty(), waiting = TalkLook.waiting(m);
        ReviewReason review = TalkLook.review(m);
        source.setVisibility(hasSource ? View.VISIBLE : View.GONE);
        SpannableStringBuilder saidMarked = new SpannableStringBuilder(hasSource ? said : "");
        if (review != null) ReviewBox.mark(saidMarked, review.source, errorColor);
        source.setText(saidMarked);
        TalkLook.size(source, SOURCE, scale);
        TalkLook.language(source, m.getSourceLanguage());
        text.setTextColor(GuiTools.getColor(root.getContext(), waiting ? R.attr.colorTextLevel4 : R.attr.colorTextLevel0));
        if (waiting) {
            text.setText(R.string.row_translating);
        } else {
            SpannableStringBuilder marked = TalkLook.numbers(shown);
            if (review != null) ReviewBox.mark(marked, review.target, errorColor);
            text.setText(marked);
        }
        TalkLook.language(text, waiting ? null : m.getContentLanguage());

        StringBuilder small = new StringBuilder();
        String numbers = !hasSource || waiting ? null : NumberEcho.line(said, shown);
        if (numbers != null) small.append(numbers);
        if (hasSource && AsrDoubt.isMarked(said)) small.append(small.length() == 0 ? "" : "\n").append(root.getContext().getString(R.string.heard_needs_review));
        notes.setText(small);
        notes.setVisibility(small.length() == 0 ? View.GONE : View.VISIBLE);

        int boxed = review == null ? View.GONE : View.VISIBLE;
        reviewHead.setVisibility(boxed);
        reviewActions.setVisibility(boxed);
        box.setBackgroundResource(review == null ? 0 : R.drawable.review_frame);
        for (View v : new View[]{text, notes, reviewActions}) v.setPaddingRelative(review == null ? 0 : inset, 0, review == null ? 0 : inset, v == reviewActions ? inset / 2 : 0);
        if (review != null) {
            reviewHead.setText(ReviewBox.title(review));
            boolean canTry = m.isFinal() && Alternatives.offered(TalkLook.code(m.getSourceLanguage()), TalkLook.code(m.getContentLanguage()), said);
            ReviewBox.actions(reviewActions, host.reviewTry(m), canTry, () -> host.again(m), () -> host.fullScreen(said, m.getSourceLanguage()));
        }
    }

    private void planFit() {
        if (fitPlanned) return;
        fitPlanned = true;
        root.post(() -> { fitPlanned = false; fit(); });   //not inside the layout that changed the size
    }

    /** the largest size that fits; then only two lines of the source; then the button for the rest */
    private void fit() {
        if (now == null || scroll.getHeight() == 0) return;   //laid out later: the listener comes back
        int width = scroll.getWidth(), height = scroll.getHeight() + (more.getVisibility() == View.VISIBLE ? more.getHeight() : 0);
        source.setMaxLines(Integer.MAX_VALUE);
        sourceMore.setVisibility(View.GONE);
        float size = TalkLook.fit(content, text, width, height, Math.min(cap, TEXT_MAX * scale), TEXT_MIN * scale);
        boolean over = TalkLook.over(content, width, height);
        if (over && older.getVisibility() == View.VISIBLE) {
            crowdedId = shownId;
            cap = TEXT_MAX * scale;
            older.setVisibility(View.GONE);   //the text gets their place: measured again when it is laid out
            return;
        }
        if (over && !sourceOpen && source.getVisibility() == View.VISIBLE && source.getLineCount() > 3) {
            source.setMaxLines(2);
            sourceMore.setVisibility(View.VISIBLE);
            size = TalkLook.fit(content, text, width, height, Math.min(cap, TEXT_MAX * scale), TEXT_MIN * scale);
            over = TalkLook.over(content, width, height);
        }
        if (!now.isFinal() && !TalkLook.waiting(now)) cap = size;
        more.setVisibility(over ? View.VISIBLE : View.GONE);
        content.requestLayout();
        labelMore();
    }

    private void labelMore() {
        more.setText(scroll.canScrollVertically(1) || scroll.getScrollY() == 0 ? R.string.talk_more : R.string.talk_more_start);
    }

    private static String ownName(CustomLocale language) {
        Locale l = language == null ? null : language.getLocale();
        String n = l == null ? "" : l.getDisplayLanguage(l);
        return n.isEmpty() ? "" : n.substring(0, 1).toUpperCase(l) + n.substring(1);
    }
}
