package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import android.text.SpannableStringBuilder;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.List;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.jane.Alternatives;
import nie.translator.rtranslator.jane.ReviewReason;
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

    private final View root, head, line, latest, box, reviewActions, heardRow, content;
    private final TalkPast past;
    private final TextView name, time, source, sourceMore, reviewHead, text, notes, more, heard;
    private final ScrollView scroll;
    private final TalkHost host;
    private final int errorColor, quiet, inset;
    private GuiMessage now;
    private long shownId = Long.MIN_VALUE;
    private boolean sourceOpen = false;
    /** the size of a translation still being written only gets smaller: it does not jump with every word */
    private float cap = TEXT_MAX;
    private float scale = 1;
    private boolean fitPlanned = false;
    private boolean hearing = false;   //the heard row has words of its own
    private String work;
    private boolean workHears, workLate;
    /** the sentence that did not fit beside the older ones: they make room for it until the next sentence */
    private long crowdedId = Long.MIN_VALUE;

    TalkStage(View root, TalkHost host) {
        this.root = root;
        this.host = host;
        head = root.findViewById(R.id.talk_head);
        line = root.findViewById(R.id.talk_past_line);
        latest = root.findViewById(R.id.talk_latest);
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
        quiet = GuiTools.getColor(root.getContext(), R.attr.colorTextLevel4);
        inset = Math.round(12 * root.getResources().getDisplayMetrics().density);

        past = new TalkPast(root.findViewById(R.id.talk_past), host, () -> { showParts(); planFit(); });
        root.findViewById(R.id.talk_latest_button).setOnClickListener(v -> past.toNewest());
        root.findViewById(R.id.talk_history_button).setOnClickListener(v -> host.openHistory());
        TalkLook.pages(scroll, more);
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

    /** the history was cleared or changed on its own screen */
    void historyChanged() { past.reread(); }

    /** the rows changed, or the text size */
    void refresh() {
        List<GuiMessage> rows = host.rows();
        boolean[] instant = new boolean[rows.size()];
        for (int i = 0; i < instant.length; i++) instant[i] = rows.get(i).getState() != GuiMessage.STATE_NORMAL;
        int[] at = TalkWords.pick(instant);
        root.setVisibility(rows.isEmpty() ? View.GONE : View.VISIBLE);   //the empty conversation shows its description
        if (rows.isEmpty()) { shownId = Long.MIN_VALUE; now = null; past.refresh(); showParts(); return; }
        float s = AppFontScale.of(root.getContext());
        if (s != scale) { scale = s; cap = TEXT_MAX * s; crowdedId = Long.MIN_VALUE; }

        boolean crowd = at[0] >= 0 && rows.get(at[0]).getMessageID() == crowdedId;
        past.crowd(crowd);
        past.refresh();
        showParts();

        GuiMessage hearing = at[2] < 0 ? null : rows.get(at[2]);
        heardRow.setVisibility(hearing == null ? View.INVISIBLE : View.VISIBLE);   //its place stays: the translation above does not jump
        if (hearing != null) {
            heard.setText(hearing.getMessage().getText());
            TalkLook.size(heard, 16, scale);
        }
        heard.setTextColor(quiet);
        this.hearing = hearing != null;
        showNow(at[0] < 0 ? null : rows.get(at[0]));
        showWork();
        fit();
    }

    /** what the app is doing, where the reader looks for it: hearing on the heard row, translating in the place of the
     *  translation. Until magi.656 the label under the centre microphone said the same a second time.
     *  @param doing null while nothing is done; the seconds are in it once it is late */
    void work(@Nullable String doing, boolean recognizing, boolean late) {
        boolean ended = work != null && (doing == null || recognizing != workHears || late != workLate);
        work = doing;
        workHears = recognizing;
        workLate = late;
        if (ended) refresh();   //the texts it stood in for come back
        else showWork();
    }

    private void showWork() {
        if (work == null || !isShown()) return;
        boolean back = past.isBack();
        if (!workHears && !workLate) return;   //the sentence itself says that it is being translated
        TextView at;
        if (!workHears && !back && now != null && TalkLook.waiting(now)) at = text;
        else if (!hearing) at = heard;
        else if (!workLate) return;   //the words heard so far stand there
        else at = back ? heard : time;   //both places have a text: beside the name
        if (at == heard) {
            heardRow.setVisibility(View.VISIBLE);
            TalkLook.size(heard, 16, scale);
        }
        at.setVisibility(View.VISIBLE);
        at.setText(work);
        at.setTextColor(workLate ? errorColor : quiet);
    }

    /** either the sentence of now under the ones before it, or only those, pulled back */
    private void showParts() {
        boolean back = past.isBack();
        head.setVisibility(back ? View.GONE : View.VISIBLE);
        scroll.setVisibility(back ? View.GONE : View.VISIBLE);
        if (back) more.setVisibility(View.GONE);
        latest.setVisibility(back ? View.VISIBLE : View.GONE);
        line.setVisibility(past.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showNow(GuiMessage m) {
        now = m;
        int seen = m == null ? View.INVISIBLE : View.VISIBLE;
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
        String language = TalkLook.ownName(m.getSourceLanguage());
        name.setText(m.getPerson() > 0 ? language + " " + m.getPerson() : language);   //the number too, as in the list
        name.setTextColor(TalkLook.nameInk(root.getContext(), m.isMine(), m.getPerson()));
        time.setText(TalkLook.time(m.getTime()));
        time.setTextColor(quiet);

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
        if (!waiting && nie.translator.rtranslator.jane.DraftPhrases.isDraft(shown)) small.append(small.length() == 0 ? "" : "\n").append(root.getContext().getString(R.string.translation_draft));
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
        if (now == null || past.isBack() || scroll.getHeight() == 0) return;   //laid out later: the listener comes back
        int width = scroll.getWidth(), height = scroll.getHeight() + (more.getVisibility() == View.VISIBLE ? more.getHeight() : 0);
        source.setMaxLines(Integer.MAX_VALUE);
        sourceMore.setVisibility(View.GONE);
        float size = TalkLook.fit(content, text, width, height, Math.min(cap, TEXT_MAX * scale), TEXT_MIN * scale);
        boolean over = TalkLook.over(content, width, height);
        if (over && crowdedId != shownId) {
            crowdedId = shownId;
            if (past.crowd(true)) {
                cap = TEXT_MAX * scale;   //the text gets their place: measured again when it is laid out
                return;
            }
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
}
