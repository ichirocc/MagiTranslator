// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
/*
 * Copyright 2016 Luca Martino.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copyFile of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package nie.translator.rtranslator.tools.gui.messages;

import android.annotation.SuppressLint;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.LocaleSpan;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.view.accessibility.AccessibilityViewCommand;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Locale;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.gui.AppFontScale;
import nie.translator.rtranslator.tools.gui.GuiTools;
import nie.translator.rtranslator.tools.gui.LangBadge;
import nie.translator.rtranslator.tools.gui.ReviewBox;
import nie.translator.rtranslator.tools.gui.RowLook;
import nie.translator.rtranslator.voice_translation.FullScreenTextActivity;

/** Is used to connect to the RecycleView, which functions as a ListView, a list of strings, which will be inserted in the ViewHolder layout and this will be inserted in the list**/
public class MessagesAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    private static final int MINE = 0;
    private static final int NON_MINE = 1;
    /** magi.414: the listening row while the speaker is not known (in the middle) */
    private static final int UNKNOWN_SIDE = 2;
    private ArrayList<GuiMessage> messages = new ArrayList<>();
    private Callback callback;
    private long playingMessageID = -1;
    private static boolean showOriginalTranscriptionMsg;
    /** the text size factor of the rows; magi.417: not final (the conversation's "Aa" sheet changes it in place) */
    private float historyFontScale;

    public MessagesAdapter(ArrayList<GuiMessage> messages, Application application, long playingMessageID, @NonNull Callback callback) {
        this.callback = callback;
        this.playingMessageID = playingMessageID;
        if (messages != null) {
            if (!messages.isEmpty()) {
                callback.onFirstItemAdded();
            }
            this.messages.addAll(messages);
            notifyItemRangeInserted(0, messages.size());   //magi.212: a count, not the last index
        }
        showOriginalTranscriptionMsg = application.getSharedPreferences("default", Context.MODE_PRIVATE).getBoolean("ShowOriginalTranscriptionMsgPreference", false);
        this.historyFontScale = AppFontScale.of(application);
    }

    /**
     * magi.417: a new text size for the rows, applied at once (every shown row is bound again). Until magi.416 the
     * size was read once here and a change needed the activity created again.
     */
    public void setFontScale(float scale) {
        if (scale != historyFontScale) {
            historyFontScale = scale;
            notifyDataSetChanged();
        }
    }

    /** magi.417: uptime of the last full-screen opening by a tap, shared by all rows (RowTap.GUARD_MS) */
    private static long lastRowOpen = 0;

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        switch (viewType) {
            case MINE:
                return new SendHolder(LayoutInflater.from(parent.getContext()), parent);
            case NON_MINE:
                return new ReceivedHolder(LayoutInflater.from(parent.getContext()), parent);
            case UNKNOWN_SIDE:
                return new ListeningHolder(LayoutInflater.from(parent.getContext()), parent);
        }
        return new SendHolder(LayoutInflater.from(parent.getContext()), parent);  // to not return null
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof MessageHolder) {
            MessageHolder messageHolder = (MessageHolder) holder;
            final GuiMessage message = messages.get(position);
            View.OnClickListener playListener = new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (callback != null && v instanceof android.widget.ImageView) {
                        boolean play = false;
                        if(playingMessageID != message.getMessageID()) play = true;
                        callback.onTTSButtonClick(message, play);
                    }
                }
            };
            messageHolder.onLongPress = callback == null ? null : callback::onRowLongPress;
            messageHolder.onReviewAgain = callback == null ? null : callback::onReviewAgain;
            messageHolder.reviewTry = getReviewTry(message.getMessageID());
            messageHolder.bind(message, playingMessageID, playListener, historyFontScale);
        }
    }

    @Override
    public int getItemViewType(int position) {
        GuiMessage message = messages.get(position);
        if (message.getState() != GuiMessage.STATE_NORMAL && message.isSideUnknown()) {
            return UNKNOWN_SIDE;   //magi.414
        } else if (message.isMine()) {
            return MINE;
        } else {
            return NON_MINE;
        }
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public int getItemCount() {
        return messages.size();
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        super.onViewRecycled(holder);
    }

    @Override
    public boolean onFailedToRecycleView(@NonNull RecyclerView.ViewHolder holder) {
        return super.onFailedToRecycleView(holder);
    }

    public void addMessage(GuiMessage message) {
        if (getItemCount() == 0) {
            callback.onFirstItemAdded();
        }
        messages.add(message);
        notifyItemInserted(getItemCount() - 1);
    }

    /** magi.191: removes the bubble with this ID (no-op when it is not shown) */
    public void removeMessage(long messageID) {
        int index = getMessageIndex(messageID);
        if (index < 0) return;
        messages.remove(index);
        notifyItemRemoved(index);
    }

    public void setMessage(int index, GuiMessage message) {
        messages.set(index, message);
        //notifyItemRangeChanged(0, getItemCount());
        notifyItemChanged(index);
    }

    /** how trying again stands, by the row (setting reviewBox); in memory only */
    private final java.util.Map<Long, ReviewBox.Try> reviewTries = new java.util.HashMap<>();

    /** 「訳し直す」 of a row began, ended without a better translation, or could not run. */
    public void setReviewTry(long messageID, ReviewBox.Try state) {
        reviewTries.put(messageID, state);
        int index = getMessageIndex(messageID);
        if (index >= 0) notifyItemChanged(index);
    }

    public ReviewBox.Try getReviewTry(long messageID) { return reviewTries.getOrDefault(messageID, ReviewBox.Try.NONE); }

    /** another wording of a finished row, chosen by the user: shown, read aloud and opened in full screen from now on */
    public void replaceText(long messageID, String shown, String chosen) {
        int index = getMessageIndex(messageID);
        if (index < 0) return;
        GuiMessage m = messages.get(index);
        if (!m.isFinal() || m.getMessage() == null || !shown.equals(m.getMessage().getText())) return;   //written anew in the meantime
        m.getMessage().setText(chosen);   //the service holds the same object: the row stays so when the screen is opened again
        notifyItemChanged(index);
    }

    public int getMessageIndex(long messageID){
        for(int i = 0; i < messages.size(); i++){
            if(messages.get(i).getMessageID() == messageID){
                return i;
            }
        }
        return -1;
    }

    @Nullable
    public GuiMessage getMessage(long messageID){
        for(int i = 0; i < messages.size(); i++){
            if(messages.get(i).getMessageID() == messageID){
                return messages.get(i);
            }
        }
        return null;
    }

    public GuiMessage getMessage(int index) {
        return messages.get(index);
    }

    public int indexOf(GuiMessage message) {
        return messages.indexOf(message);
    }

    public ArrayList<GuiMessage> getMessages() {
        return messages;
    }

    @Nullable
    private RecyclerView recyclerView;   //the list this adapter is attached to (for scrolling to the playing message)

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onAttachedToRecyclerView(recyclerView);
        this.recyclerView = recyclerView;
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onDetachedFromRecyclerView(recyclerView);
        if (this.recyclerView == recyclerView) this.recyclerView = null;
    }

    public long getPlayingMessageID() {
        return playingMessageID;
    }

    public void setPlayingMessageID(long playingMessageID) {
        long oldPlayingMessageId = this.playingMessageID;
        this.playingMessageID = playingMessageID;
        if(oldPlayingMessageId != playingMessageID){
            if(oldPlayingMessageId != -1) {
                int index = getMessageIndex(oldPlayingMessageId);
                if (index >= 0) notifyItemChanged(index);   //the message may be gone (conversation cleared)
            }
            if(playingMessageID != -1){
                int index = getMessageIndex(playingMessageID);
                if (index >= 0) {
                    notifyItemChanged(index);
                    //the message being read aloud is brought into view (it may have scrolled off while reading the list)
                    if (recyclerView != null) recyclerView.smoothScrollToPosition(index);
                }
            }
        }
    }

    //magi.415: one layout for every row (component_message_row). The three view types stay: a listening row taken
    //over by the recognised text changes its type, so the list makes a fresh holder for it as in magi.414
    private static class ReceivedHolder extends MessageHolder {
        ReceivedHolder(LayoutInflater inflater, ViewGroup parent) {
            super(inflater.inflate(R.layout.component_message_row, parent, false));
        }
    }

    private static class SendHolder extends MessageHolder {
        SendHolder(LayoutInflater inflater, ViewGroup parent) {
            super(inflater.inflate(R.layout.component_message_row, parent, false));
        }
    }

    /** magi.414: the listening row while the speaker is not known yet (magi.415: start-aligned like every row) */
    private static class ListeningHolder extends MessageHolder {
        ListeningHolder(LayoutInflater inflater, ViewGroup parent) {
            super(inflater.inflate(R.layout.component_message_row, parent, false));
        }
    }

    private static abstract class MessageHolder extends RecyclerView.ViewHolder {
        @Nullable
        protected GuiMessage message;
        @Nullable
        java.util.function.Consumer<GuiMessage> onLongPress;
        @Nullable
        java.util.function.Consumer<GuiMessage> onReviewAgain;
        ReviewBox.Try reviewTry = ReviewBox.Try.NONE;
        //setting reviewBox: the red box around a translation to be checked
        private final View reviewFrame;
        private final TextView reviewHead;
        private final View reviewActions;
        private final int errorColor;
        private final int reviewInset;
        private boolean boxed = false;
        protected TextView originalTextToBeTranslated;
        protected TextView text;
        private final float baseTextPx;
        private final float baseSourcePx;   //magi.418: what was said has its own (smaller) base size
        private final android.content.res.ColorStateList mainColors;
        private final android.content.res.ColorStateList subColors;
        protected ImageView ttsButton;
        protected TextView timeView;
        protected View container;
        //magi.415: the badge column and the row header
        private final TextView badgeSource;
        private final TextView badgeTarget;
        private final TextView sourceName;
        private final View threadLine;
        @Nullable
        private final GradientDrawable badgeSourceShape;
        @Nullable
        private final GradientDrawable badgeTargetShape;
        private final int strokePx;
        private final int dashPx;
        private final int gapPx;
        private final int badgeTargetPx;
        //slot A = the first language, slot B = the second: {fill, on fill, text, soft}
        private final int[] slotA;
        private final int[] slotB;
        //setting speakerColors: the third and the fourth person (AccentPalette)
        private final int[] slot3;
        private final int[] slot4;
        private final int ink3;
        private final int neutralFill;
        private final int neutralLine;
        private final int warnColor;

        @SuppressLint("ClickableViewAccessibility")
        public MessageHolder(@NonNull View itemView) {
            super(itemView);
            container = itemView.findViewById(R.id.cardContainer);
            originalTextToBeTranslated = itemView.findViewById(R.id.original_text_to_be_translated);
            if (!showOriginalTranscriptionMsg) {
                originalTextToBeTranslated.setVisibility(View.GONE);
            }
            text = itemView.findViewById(R.id.text);
            baseTextPx = text.getTextSize();
            baseSourcePx = originalTextToBeTranslated.getTextSize();
            mainColors = text.getTextColors();
            subColors = originalTextToBeTranslated.getTextColors();
            ttsButton = itemView.findViewById(R.id.tts_button);
            timeView = itemView.findViewById(R.id.message_time);
            badgeSource = itemView.findViewById(R.id.badge_source);
            badgeTarget = itemView.findViewById(R.id.badge_target);
            sourceName = itemView.findViewById(R.id.source_name);
            threadLine = itemView.findViewById(R.id.thread_line);
            reviewFrame = itemView.findViewById(R.id.review_frame);
            reviewHead = itemView.findViewById(R.id.review_head);
            reviewActions = itemView.findViewById(R.id.review_actions);
            badgeSourceShape = shapeOf(badgeSource);
            badgeTargetShape = shapeOf(badgeTarget);
            Context c = itemView.getContext();
            float density = c.getResources().getDisplayMetrics().density;
            strokePx = Math.max(1, Math.round(2 * density));
            dashPx = Math.round(5 * density);
            gapPx = Math.round(3 * density);
            badgeTargetPx = Math.round(28 * density);
            slotA = new int[]{GuiTools.getColor(c, R.attr.magiSpeakerA), GuiTools.getColor(c, R.attr.magiOnSpeakerA), GuiTools.getColor(c, R.attr.magiSpeakerAText), GuiTools.getColor(c, R.attr.magiSpeakerASoft)};
            slotB = new int[]{GuiTools.getColor(c, R.attr.magiSpeakerB), GuiTools.getColor(c, R.attr.magiOnSpeakerB), GuiTools.getColor(c, R.attr.magiSpeakerBText), GuiTools.getColor(c, R.attr.magiSpeakerBSoft)};
            slot3 = nie.translator.rtranslator.tools.gui.AccentPalette.person(c, 3);
            slot4 = nie.translator.rtranslator.tools.gui.AccentPalette.person(c, 4);
            ink3 = GuiTools.getColor(c, R.attr.colorTextLevel4);
            neutralFill = GuiTools.getColor(c, R.attr.colorBackgroundStrong);
            neutralLine = GuiTools.getColor(c, R.attr.magiLineStrong);
            warnColor = GuiTools.getColor(c, R.attr.magiWarn);
            errorColor = GuiTools.getColor(c, R.attr.colorError);
            reviewInset = Math.round(12 * density);

            // Gesture Detector for sighted users
            GestureDetector gestureDetector = new GestureDetector(itemView.getContext(), new GestureDetector.SimpleOnGestureListener() {
                //magi.417: one tap opens the row in full screen (it was a double tap; a single tap showed a hint).
                //Not the listening row (magi.414), not a row still being written, not a row without text; a second
                //tap right after an opening is ignored (RowTap)
                @Override
                public boolean onSingleTapUp(@NonNull MotionEvent e) {
                    openFullScreenByTap();
                    return true;
                }

                @Override
                public void onLongPress(@NonNull MotionEvent e) {
                    longPressed();
                }

                @Override
                public boolean onDown(@NonNull MotionEvent e) {
                    // Must return true to consume the initial touch and detect subsequent taps
                    return true;
                }
            });

            // Attach touch listener to the container
            container.setOnTouchListener((v, event) -> {
                // Let the gesture detector handle the touch events
                return gestureDetector.onTouchEvent(event);
            });

            Context context = itemView.getContext();

            // Accessibility configuration for TalkBack users
            ViewCompat.replaceAccessibilityAction(
                    container,
                    AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                    context.getResources().getString(R.string.description_message_fullscreen), // Determines what Talkback TTS says
                    new AccessibilityViewCommand() {
                        @Override
                        public boolean perform(@NonNull View view, @Nullable CommandArguments arguments) {
                            openFullScreenByTap();   //magi.417: the same rule as a tap
                            return true;
                        }
                    }
            );
            ViewCompat.addAccessibilityAction(container, context.getString(R.string.alternatives_title), (view, arguments) -> longPressed());
        }

        /** a finished row with a text only, as for the tap */
        private boolean longPressed() {
            GuiMessage m = message;
            if (m == null || m.getMessage() == null || onLongPress == null) return false;
            if (!RowTap.opens(m.getState() == GuiMessage.STATE_NORMAL, m.isFinal(), m.getMessage().getText(), 0, 0)) return false;
            onLongPress.accept(m);
            return true;
        }

        /** the badge's own copy of its shape (each row colours it); null if the background is not a shape */
        @Nullable
        private static GradientDrawable shapeOf(View badge) {
            if (badge == null || !(badge.getBackground() instanceof GradientDrawable)) return null;
            return (GradientDrawable) badge.getBackground().mutate();
        }

        /** magi.417: a tap (or the screen reader's click) on this row: full screen when RowTap allows it */
        private void openFullScreenByTap() {
            GuiMessage m = message;
            if (m == null || m.getMessage() == null) return;
            String shown = m.getMessage().getText();
            long now = android.os.SystemClock.uptimeMillis();
            if (!RowTap.opens(m.getState() == GuiMessage.STATE_NORMAL, m.isFinal(), shown, lastRowOpen, now)) return;
            lastRowOpen = now;
            startFullScreenTextActivity(itemView.getContext(), shown, m.getContentLanguage());
        }

        /**
         * magi.415: both lines at the same size (base 20sp x the fontScale setting). magi.418: the translation, which
         * the partner reads, is larger and medium weight (base 22sp, ink); what was said is smaller (base 17sp, ink2).
         * Both bases come from the XML and are multiplied by the fontScale setting (Aa); a listening row uses the
         * same sizes and weight, so the row does not change size when its text arrives. A row that is not final is grey with
         * dashed badges (RowLook); italics and alpha are not used (alpha 0.55 was below AA, and italics are
         * synthetic for Japanese and Devanagari). Every property is set on every bind: rows are recycled.
         */
        public void bind(GuiMessage message, long playingMessageID, View.OnClickListener playListener, float fontScale){
            this.message = message;
            String source = message.getMessage().getTextToTranslate();
            String shownText = message.getMessage().getText();
            boolean hasSource = source != null && !source.isEmpty();
            RowLook look = RowLook.of(message.getState(), message.isFinal(), hasSource, shownText, message.isSideUnknown());
            boolean provisional = message.getState() != GuiMessage.STATE_NORMAL;

            text.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseTextPx * fontScale);
            originalTextToBeTranslated.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseSourcePx * fontScale);
            text.setAlpha(1f);
            originalTextToBeTranslated.setAlpha(1f);
            setInk(text, look.textInk);
            setInk(originalTextToBeTranslated, look.sourceInk);
            //line breaking and the font fall-back follow the language of each line; the placeholders are in the app's language
            Locale appLocale = Locale.getDefault();
            originalTextToBeTranslated.setTextLocale(localeOf(message.getSourceLanguage(), appLocale));
            boolean ownText = message.getState() == GuiMessage.STATE_LISTENING || look.translatingLabel;
            text.setTextLocale(ownText ? appLocale : localeOf(message.getContentLanguage(), appLocale));

            if (timeView != null) timeView.setText(timeLabel(message.getTime()));
            // Bind message text
            setText(source, shownText, look);
            bindBadges(message, look);
            // Bind tts button status and listener
            setIsPlayingTTS(message.getMessageID() == playingMessageID);
            //magi.414: a listening row has nothing to read aloud (its text is the placeholder); a recycled row is set back
            ttsButton.setOnClickListener(provisional ? null : playListener);
            ttsButton.setClickable(!provisional);
            // insert language infos in the views for accessibility
            GuiTools.setTextLanguageInfoForAccessibility(originalTextToBeTranslated, message.getSourceLanguage());
            //magi.414: the placeholder of a listening row is in the app's language, not the translation's: no language tag
            if (ownText) ViewCompat.setAccessibilityDelegate(text, null);
            else GuiTools.setTextLanguageInfoForAccessibility(text, message.getContentLanguage());
        }

        private void setInk(TextView view, int ink) {
            if (ink == RowLook.INK) view.setTextColor(mainColors);
            else if (ink == RowLook.INK2) view.setTextColor(subColors);
            else view.setTextColor(ink3);
        }

        private static Locale localeOf(@Nullable CustomLocale language, Locale fallback) {
            Locale l = language == null ? null : language.getLocale();
            return l == null ? fallback : l;
        }

        /** the language's own name ("日本語", "नेपाली", "Tiếng Việt"): the partner can read which line is theirs */
        private static String nativeName(@Nullable CustomLocale language) {
            Locale l = language == null ? null : language.getLocale();
            if (l == null) return "";
            String name = l.getDisplayLanguage(l);
            if (name == null || name.isEmpty()) return "";
            return name.substring(0, 1).toUpperCase(l) + name.substring(1);
        }

        /** magi.415: who spoke (filled badge), who reads (outlined badge), the thread between them */
        private void bindBadges(GuiMessage message, RowLook look) {
            //the first language is slot A wherever it appears (isMine: the first language spoke)
            int[] speaker = message.isMine() ? slotA : slotB;
            int[] reader = message.isMine() ? slotB : slotA;
            //setting speakerColors: the colour of the person; grey while and when nobody can tell who spoke
            int person = message.getPerson();
            if (person > 0) speaker = person == 1 ? slotA : person == 2 ? slotB : person == 3 ? slot3 : slot4;
            else if (person == 0) speaker = new int[]{neutralLine, ink3, ink3, neutralFill};
            if (look.sourceBadge == RowLook.BADGE_NEUTRAL) {
                badgeSource.setText(LangBadge.UNKNOWN);
                badgeSource.setTextColor(ink3);
                if (badgeSourceShape != null) {
                    badgeSourceShape.setColor(neutralFill);
                    badgeSourceShape.setStroke(strokePx, neutralLine, dashPx, gapPx);
                }
            } else {
                badgeSource.setText(LangBadge.glyph(message.getSourceLanguage() == null ? null : message.getSourceLanguage().getLanguage()));
                boolean dashed = look.sourceBadge == RowLook.BADGE_DASHED || person == 0;
                badgeSource.setTextColor(dashed ? speaker[2] : speaker[1]);
                if (badgeSourceShape != null) {
                    badgeSourceShape.setColor(dashed ? speaker[3] : speaker[0]);
                    if (dashed) badgeSourceShape.setStroke(strokePx, speaker[0], dashPx, gapPx);
                    else badgeSourceShape.setStroke(0, android.graphics.Color.TRANSPARENT);
                }
            }
            if (look.showName) {
                String name = nativeName(message.getSourceLanguage());
                sourceName.setText(person > 0 ? name + " " + person : name);   //the number too: colours alone do not tell everybody
                sourceName.setTextColor(speaker[2]);
                sourceName.setVisibility(View.VISIBLE);
            } else {
                sourceName.setVisibility(View.GONE);
            }
            if (look.showReader) {
                badgeTarget.setText(LangBadge.glyph(message.getContentLanguage() == null ? null : message.getContentLanguage().getLanguage()));
                badgeTarget.setTextColor(reader[2]);
                if (badgeTargetShape != null) {
                    badgeTargetShape.setColor(reader[3]);
                    if (look.readerDashed) badgeTargetShape.setStroke(strokePx, reader[0], dashPx, gapPx);
                    else badgeTargetShape.setStroke(strokePx, reader[0]);
                }
                //on the first line of the translation at every text size (the thread ends above it)
                if (badgeTarget.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) badgeTarget.getLayoutParams();
                    int top = Math.max(0, Math.round((text.getLineHeight() - badgeTargetPx) / 2f));
                    if (lp.topMargin != top) {
                        lp.topMargin = top;
                        badgeTarget.setLayoutParams(lp);
                    }
                }
                badgeTarget.setVisibility(View.VISIBLE);
                threadLine.setVisibility(View.VISIBLE);
            } else {
                badgeTarget.setVisibility(View.GONE);
                threadLine.setVisibility(View.GONE);
            }
        }

        /** magi.302: hours and minutes only ("9:02") */
        static String timeLabel(long time) {
            java.util.Calendar a = java.util.Calendar.getInstance();
            a.setTimeInMillis(time);
            return a.get(java.util.Calendar.HOUR_OF_DAY) + ":" + String.format(java.util.Locale.ROOT, "%02d", a.get(java.util.Calendar.MINUTE));
        }

        /** Setting reviewBox: the box around the translation, or everything as the layout has it. */
        private void setBoxed(@Nullable nie.translator.rtranslator.jane.ReviewReason reason) {
            boolean box = reason != null;
            if (box != boxed) {
                boxed = box;
                int seen = box ? View.VISIBLE : View.GONE;
                reviewFrame.setVisibility(seen);
                reviewHead.setVisibility(seen);
                reviewActions.setVisibility(seen);
                text.setPaddingRelative(box ? reviewInset : 0, 0, box ? reviewInset : 0, 0);
                androidx.constraintlayout.widget.ConstraintLayout.LayoutParams lp = (androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) text.getLayoutParams();
                lp.topToBottom = box ? R.id.review_head : R.id.original_text_to_be_translated;
                text.setLayoutParams(lp);
            }
            if (!box) return;
            reviewHead.setText(ReviewBox.title(reason));
            final GuiMessage m = message;
            final String source = m.getMessage().getTextToTranslate();
            boolean canTry = onReviewAgain != null && m.isFinal() && m.getSourceLanguage() != null && m.getContentLanguage() != null
                    && nie.translator.rtranslator.jane.Alternatives.offered(m.getSourceLanguage().getLanguage(), m.getContentLanguage().getLanguage(), source);
            ReviewBox.actions(reviewActions, reviewTry, canTry, () -> { if (onReviewAgain != null) onReviewAgain.accept(m); },
                    () -> startFullScreenTextActivity(itemView.getContext(), source, m.getSourceLanguage()));
        }

        /** what to look at in this row; null: not marked, or the setting is off */
        @Nullable
        private nie.translator.rtranslator.jane.ReviewReason reviewOf(String source, String text, RowLook look) {
            if (!look.extras || look.translatingLabel || source == null || source.isEmpty() || !nie.translator.rtranslator.jane.ReviewMarks.isMarked(text)) return null;
            if (!androidx.preference.PreferenceManager.getDefaultSharedPreferences(itemView.getContext()).getBoolean(nie.translator.rtranslator.jane.ReviewReason.KEY, false)) return null;
            return nie.translator.rtranslator.jane.ReviewReason.marked(message.getSourceLanguage() == null ? null : message.getSourceLanguage().getLanguage(),
                    message.getContentLanguage() == null ? null : message.getContentLanguage().getLanguage(), source, text);
        }

        private void setText(String originalTextToBeTranslated, String text, RowLook look){
            nie.translator.rtranslator.jane.ReviewReason review = reviewOf(originalTextToBeTranslated, text, look);
            setBoxed(review);
            if(originalTextToBeTranslated != null && !originalTextToBeTranslated.isEmpty()){
                //grey text is not marked: a mark behind ink3 would fall below the AA contrast
                CharSequence said = look.marks ? marked(this.originalTextToBeTranslated.getContext(), originalTextToBeTranslated) : originalTextToBeTranslated;
                if (review != null && review.source != null) {
                    SpannableStringBuilder s = new SpannableStringBuilder(said);
                    ReviewBox.mark(s, review.source, errorColor);
                    said = s;
                }
                this.originalTextToBeTranslated.setText(said);
                this.originalTextToBeTranslated.setVisibility(View.VISIBLE);   //a recycled row may have hidden it
            }else{
                this.originalTextToBeTranslated.setVisibility(View.GONE);
            }
            if (look.translatingLabel) {
                //display only: the message keeps its "…" (WalkieTalkieFragment and the service compare it)
                this.text.setText(R.string.row_translating);
                return;
            }
            SpannableStringBuilder shown = new SpannableStringBuilder(text == null ? "" : text);
            if (review != null) ReviewBox.mark(shown, review.target, errorColor);
            if (look.extras) {
                //display only: the numbers of the original next to those of the translation (9時 -> 9), not spoken
                String numbers = nie.translator.rtranslator.tools.gui.NumberEcho.line(originalTextToBeTranslated, text);
                if (numbers != null) appendSmall(shown, numbers, subColors.getDefaultColor());
                if (nie.translator.rtranslator.voice_translation.neural_networks.voice.AsrDoubt.isMarked(originalTextToBeTranslated)) {
                    appendSmall(shown, this.text.getContext().getString(R.string.heard_needs_review), warnColor);   //display only (setting asrDoubt)
                }
                if (review == null && nie.translator.rtranslator.jane.ReviewMarks.isMarked(text)) {
                    //display only: the message text itself (TTS, copy, history) stays unchanged
                    appendSmall(shown, this.text.getContext().getString(R.string.translation_needs_review), warnColor);
                }
            }
            this.text.setText(shown);
        }

        /** magi.415: a display-only line under the translation, smaller and in its own colour */
        private static void appendSmall(SpannableStringBuilder to, String line, int color) {
            to.append('\n');
            int start = to.length();
            to.append(line);
            to.setSpan(new android.text.style.RelativeSizeSpan(0.7f), start, to.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            to.setSpan(new android.text.style.ForegroundColorSpan(color), start, to.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        /** magi.242: names, numbers and dates of the recognised text coloured (display only; setting markRecognition) */
        private static CharSequence marked(Context c, String text) {
            android.content.SharedPreferences sp = androidx.preference.PreferenceManager.getDefaultSharedPreferences(c);
            if (!sp.getBoolean(nie.translator.rtranslator.tools.gui.RecognitionMarks.KEY, true)) return text;
            java.util.List<String> names = new java.util.ArrayList<>();
            for (String e : nie.translator.rtranslator.voice_translation.neural_networks.voice.NameHints.entries(
                    nie.translator.rtranslator.voice_translation.neural_networks.voice.NameHints.withDefaults(
                            sp.getString(nie.translator.rtranslator.voice_translation.neural_networks.voice.NameHints.KEY, ""))))
                names.add(nie.translator.rtranslator.voice_translation.neural_networks.voice.NameHints.name(e));
            java.util.List<nie.translator.rtranslator.tools.gui.RecognitionMarks.Mark> marks = nie.translator.rtranslator.tools.gui.RecognitionMarks.find(text, names);
            if (marks.isEmpty()) return text;
            SpannableString s = new SpannableString(text);
            for (nie.translator.rtranslator.tools.gui.RecognitionMarks.Mark m : marks) {
                //translucent, readable on light and dark bubbles: names blue, numbers and dates orange
                int bg = m.kind == nie.translator.rtranslator.tools.gui.RecognitionMarks.NAME ? 0x552196F3 : 0x55FF9800;
                s.setSpan(new android.text.style.BackgroundColorSpan(bg), m.start, m.end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                s.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), m.start, m.end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            return s;
        }

        public boolean isPlayingTTS() {
            return ((int) ttsButton.getTag() == R.drawable.stop_icon);
        }

        public void setIsPlayingTTS(boolean playingTTS) {
            if(playingTTS) {
                ttsButton.setImageResource(R.drawable.stop_icon);
                ttsButton.setTag(R.drawable.stop_icon);
            }else{
                ttsButton.setImageResource(R.drawable.sound_icon);
                ttsButton.setTag(R.drawable.sound_icon);
            }
        }
    }

    public static void startFullScreenTextActivity(Context context, String text, CustomLocale language) {
        Intent intent = new Intent(context, FullScreenTextActivity.class);
        intent.putExtra(FullScreenTextActivity.EXTRA_TEXT, text);
        intent.putExtra(FullScreenTextActivity.EXTRA_LANGUAGE, language);
        context.startActivity(intent);
    }

    public interface Callback {
        void onFirstItemAdded();
        void onTTSButtonClick(GuiMessage message, boolean play);
        /** a long press on a finished row (代案: other wordings of its translation) */
        default void onRowLongPress(GuiMessage message) {}
        /** 「訳し直す」 in the red box of a row to be checked (setting reviewBox) */
        default void onReviewAgain(GuiMessage message) {}
    }
}
