package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.text.SpannableStringBuilder;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;

import java.util.List;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.jane.ReviewReason;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.gui.AppFontScale;
import nie.translator.rtranslator.tools.gui.GuiTools;
import nie.translator.rtranslator.tools.gui.ReviewBox;
import nie.translator.rtranslator.tools.gui.messages.GuiMessage;

/**
 * Setting talkStage: 対面. The phone lies between the two people; each reads the sentence of now in their own language,
 * the far half turned round. The conversation goes on listening under it. One button, to leave; the language microphones
 * only while they are used, 「続き」 only for a text that does not fit.
 */
final class TalkFaceDialog extends Dialog {
    private final TalkHost host;
    /** it was opened because the phone was laid down, so it goes when the phone is picked up */
    final boolean byItself;
    private final Half far, near;
    private final TextView status;

    TalkFaceDialog(@NonNull Activity activity, @NonNull TalkHost host, boolean byItself, @NonNull Runnable leave) {
        super(activity, R.style.MagiFullScreenDialog);
        this.host = host;
        this.byItself = byItself;
        View root = getLayoutInflater().inflate(R.layout.dialog_talk_face, null);
        setContentView(root);
        if (getWindow() != null) getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        far = new Half(root.findViewById(R.id.face_far), false);
        near = new Half(root.findViewById(R.id.face_near), true);
        far.root.setRotation(180);
        status = root.findViewById(R.id.face_status);
        root.findViewById(R.id.face_close).setOnClickListener(v -> leave.run());
        setOnCancelListener(d -> leave.run());
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            //the halves are coloured to the edge; the far one is turned, so its lower edge is the top of the screen
            int side = Math.round(20 * v.getResources().getDisplayMetrics().density), small = side / 2;
            far.root.setPadding(side + bars.right, small, side + bars.left, small + bars.top);
            near.root.setPadding(side + bars.left, small, side + bars.right, small + bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        refresh();
    }

    /** the rows, the state of the microphones or the text size changed */
    void refresh() {
        List<GuiMessage> rows = host.rows();
        boolean[] instant = new boolean[rows.size()];
        for (int i = 0; i < instant.length; i++) instant[i] = rows.get(i).getState() != GuiMessage.STATE_NORMAL;
        int[] at = TalkWords.pick(instant);
        GuiMessage now = at[0] < 0 ? null : rows.get(at[0]), heard = at[2] < 0 ? null : rows.get(at[2]);
        far.show(now, heard);
        near.show(now, heard);
        status.setText(host.status());
    }

    /** one person's half: of the first language (near), or of the second (far) */
    private final class Half {
        final View root;
        private final boolean first;
        private final ScrollView scroll;
        private final View content;
        private final TextView check, text, other, heard;
        private final MaterialButton mic, more;
        private long shownId = Long.MIN_VALUE;
        private boolean shownFinal = false, fitPlanned = false;
        private float cap = 0, scale = 1;

        Half(View root, boolean first) {
            this.root = root;
            this.first = first;
            check = root.findViewById(R.id.review_box_head);
            scroll = root.findViewById(R.id.face_scroll);
            content = root.findViewById(R.id.face_content);
            text = root.findViewById(R.id.face_text);
            other = root.findViewById(R.id.face_other);
            heard = root.findViewById(R.id.face_heard);
            mic = root.findViewById(R.id.face_mic);
            more = root.findViewById(R.id.face_more);
            root.setBackgroundColor(GuiTools.getColor(root.getContext(), first ? R.attr.magiSpeakerASoft : R.attr.magiSpeakerBSoft));
            mic.setOnClickListener(v -> host.languageMic(first));
            TalkLook.pages(scroll, more);
            scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> labelMore());
            scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if ((r - l != or - ol || b - t != ob - ot) && !fitPlanned) {
                    fitPlanned = true;
                    root.post(() -> { fitPlanned = false; fit(); });
                }
            });
        }

        private TalkWords.Side words() { return TalkWords.side(TalkLook.code(host.language(first))); }

        private float max() { return (first ? 30 : 44) * scale; }

        void show(@Nullable GuiMessage m, @Nullable GuiMessage hearing) {
            scale = AppFontScale.of(root.getContext());
            CustomLocale mine = host.language(first);
            long id = m == null ? Long.MIN_VALUE : m.getMessageID();
            if (id != shownId) scroll.scrollTo(0, 0);
            if (id != shownId || m == null || m.isFinal() || cap == 0) cap = max();
            shownId = id;
            shownFinal = m == null || m.isFinal();
            ReviewReason review = m == null ? null : TalkLook.review(m);
            check.setVisibility(review == null ? View.GONE : View.VISIBLE);
            check.setText(words().check);
            boolean spoke = m != null && m.isMine() == first;   //what this person said, or its translation for them
            String shown = m == null ? null : spoke ? m.getMessage().getTextToTranslate() : m.getMessage().getText();
            String theirs = m == null ? null : spoke ? m.getMessage().getText() : m.getMessage().getTextToTranslate();
            if (m == null) {
                text.setText(words().speak);
            } else if (shown == null || shown.isEmpty()) {   //a notice of the app
                text.setText(theirs);
            } else {
                SpannableStringBuilder s = TalkLook.numbers(shown);
                if (review != null) ReviewBox.mark(s, spoke ? review.source : review.target, GuiTools.getColor(root.getContext(), R.attr.colorError));
                text.setText(s);
            }
            TalkLook.language(text, mine);
            //the other language too, small, on the side of the one who holds the phone
            boolean both = first && m != null && shown != null && !shown.isEmpty() && theirs != null && !theirs.isEmpty();
            other.setVisibility(both ? View.VISIBLE : View.GONE);
            if (both) {
                other.setText(theirs);
                TalkLook.size(other, 15, scale);
                TalkLook.language(other, host.language(false));
            }
            boolean here = hearing != null && !hearing.isSideUnknown() && hearing.isMine() == first && hearing.getState() == GuiMessage.STATE_HEARD;
            heard.setVisibility(here ? View.VISIBLE : View.GONE);
            if (here) {
                heard.setText(hearing.getMessage().getText());
                TalkLook.size(heard, 16, scale);
            }
            boolean buttons = host.languageButtons();
            mic.setVisibility(buttons ? View.VISIBLE : View.GONE);
            if (buttons) {
                boolean open = host.micOpen(first);
                java.util.Locale l = mine.getLocale();
                mic.setText(l == null ? mine.getDisplayNameWithoutTTS() : l.getDisplayLanguage(l));
                mic.setContentDescription(getContext().getString(open ? R.string.description_stop_manual_recognition : R.string.description_start_manual_recognition, mine.getDisplayNameWithoutTTS()));
                int fill = GuiTools.getColor(getContext(), first ? (open ? R.attr.magiSpeakerA : R.attr.colorBackground) : (open ? R.attr.magiSpeakerB : R.attr.colorBackground));
                int ink = GuiTools.getColor(getContext(), first ? (open ? R.attr.magiOnSpeakerA : R.attr.magiSpeakerAText) : (open ? R.attr.magiOnSpeakerB : R.attr.magiSpeakerBText));
                mic.setBackgroundTintList(ColorStateList.valueOf(fill));
                mic.setTextColor(ink);
                mic.setIconTint(ColorStateList.valueOf(ink));
            }
            fit();
        }

        private void fit() {
            if (scroll.getHeight() == 0) return;
            boolean alone = more.getVisibility() == View.VISIBLE && mic.getVisibility() != View.VISIBLE;
            int width = scroll.getWidth(), height = scroll.getHeight() + (alone ? more.getHeight() : 0);
            float size = TalkLook.fit(content, text, width, height, Math.min(cap, max()), (first ? 16 : 18) * scale);
            if (!shownFinal) cap = size;
            more.setVisibility(TalkLook.over(content, width, height) ? View.VISIBLE : View.GONE);
            content.requestLayout();
            labelMore();
        }

        private void labelMore() {
            more.setText(scroll.canScrollVertically(1) || scroll.getScrollY() == 0 ? words().more : words().start);
        }
    }
}
