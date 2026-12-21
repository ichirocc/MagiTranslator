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
import android.text.SpannableString;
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
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.cardview.widget.CardView;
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
    private final float historyFontScale;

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

    /** The layout for each item in the RecycleView list*/
    private static class ReceivedHolder extends MessageHolder {
        TextView sender;

        ReceivedHolder(LayoutInflater inflater, ViewGroup parent) {
            super(inflater.inflate(R.layout.component_message_received, parent, false));
            sender = itemView.findViewById(R.id.text_sender);
        }

        @Override
        public void bind(GuiMessage message, long playingMessageID, View.OnClickListener playListener, float fontScale) {
            super.bind(message, playingMessageID, playListener, fontScale);
            // the sender's name was shown in the two-phone conversation mode only (removed)
            sender.setVisibility(View.GONE);
        }
    }

    /** The layout for each item in the RecycleView list*/
    private static class SendHolder extends MessageHolder {
        SendHolder(LayoutInflater inflater, ViewGroup parent) {
            super(inflater.inflate(R.layout.component_message_send, parent, false));
        }
    }

    /** magi.414: the listening row in the middle (the speaker is not known yet): the send layout's views, centred */
    private static class ListeningHolder extends MessageHolder {
        ListeningHolder(LayoutInflater inflater, ViewGroup parent) {
            super(inflater.inflate(R.layout.component_message_listening, parent, false));
        }
    }

    private static abstract class MessageHolder extends RecyclerView.ViewHolder {
        @Nullable
        protected GuiMessage message;
        protected TextView originalTextToBeTranslated;
        protected TextView text;
        private final float baseOriginalTextPx;
        private final float baseTextPx;
        private final android.content.res.ColorStateList mainColors;
        private final android.content.res.ColorStateList subColors;
        protected ImageView ttsButton;
        protected TextView timeView;
        protected CardView container;

        @SuppressLint("ClickableViewAccessibility")
        public MessageHolder(@NonNull View itemView) {
            super(itemView);
            container = itemView.findViewById(R.id.cardContainer);
            originalTextToBeTranslated = itemView.findViewById(R.id.original_text_to_be_translated);
            if (!showOriginalTranscriptionMsg) {
                originalTextToBeTranslated.setVisibility(View.GONE);
            }
            text = itemView.findViewById(R.id.text);
            baseOriginalTextPx = originalTextToBeTranslated.getTextSize();
            baseTextPx = text.getTextSize();
            mainColors = text.getTextColors();
            subColors = originalTextToBeTranslated.getTextColors();
            ttsButton = itemView.findViewById(R.id.tts_button);
            timeView = itemView.findViewById(R.id.message_time);

            // Gesture Detector for sighted users
            GestureDetector gestureDetector = new GestureDetector(itemView.getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                    Context context = itemView.getContext();
                    Toast.makeText(context, context.getResources().getString(R.string.description_double_tap_fullscreen), Toast.LENGTH_SHORT).show();
                    return true;
                }

                @Override
                public boolean onDoubleTap(@NonNull MotionEvent e) {
                    if(message != null && message.getState() == GuiMessage.STATE_NORMAL) {   //magi.414: not a listening row
                        startFullScreenTextActivity(itemView.getContext(), message.getMessage().getText(), message.getContentLanguage());
                    }
                    return true;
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
                            if(message != null && message.getState() == GuiMessage.STATE_NORMAL) {   //magi.414
                                startFullScreenTextActivity(itemView.getContext(), message.getMessage().getText(), message.getContentLanguage());
                            }
                            return true;
                        }
                    }
            );
        }

        public void bind(GuiMessage message, long playingMessageID, View.OnClickListener playListener, float fontScale){
            this.message = message;
            //magi.301 (UD mock): the Japanese line is the big one in both bubbles, the other language smaller
            boolean srcJa = isJa(message.getSourceLanguage());
            boolean dstJa = isJa(message.getContentLanguage());
            TextView big = (srcJa && !dstJa) ? originalTextToBeTranslated : text;
            TextView small = big == text ? originalTextToBeTranslated : text;
            big.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseTextPx * JA_SCALE * fontScale);
            small.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseTextPx * OTHER_SCALE * fontScale);
            big.setTypeface(null, android.graphics.Typeface.BOLD);
            small.setTypeface(null, android.graphics.Typeface.NORMAL);
            big.setTextColor(mainColors);
            small.setTextColor(subColors);
            //magi.414: a listening row or text heard ahead is not confirmed: dimmed and slanted (a recycled row is set back)
            boolean provisional = message.getState() != GuiMessage.STATE_NORMAL;
            if (provisional) {
                big.setTypeface(null, android.graphics.Typeface.BOLD_ITALIC);
                small.setTypeface(null, android.graphics.Typeface.ITALIC);
            }
            text.setAlpha(provisional ? PROVISIONAL_ALPHA : 1f);
            originalTextToBeTranslated.setAlpha(provisional ? PROVISIONAL_ALPHA : 1f);
            if (timeView != null) timeView.setText(timeLabel(message.getTime()));
            // Bind message text
            setText(message.getMessage().getTextToTranslate(), message.getMessage().getText());
            // Bind tts button status and listener
            setIsPlayingTTS(message.getMessageID() == playingMessageID);
            //magi.414: a listening row has nothing to read aloud (its text is the placeholder); a recycled row is set back
            ttsButton.setOnClickListener(provisional ? null : playListener);
            ttsButton.setClickable(!provisional);
            // insert language infos in the views for accessibility
            GuiTools.setTextLanguageInfoForAccessibility(originalTextToBeTranslated, message.getSourceLanguage());
            //magi.414: the placeholder of a listening row is in the app's language, not the translation's: no language tag
            if (message.getState() == GuiMessage.STATE_LISTENING) ViewCompat.setAccessibilityDelegate(text, null);
            else GuiTools.setTextLanguageInfoForAccessibility(text, message.getContentLanguage());
        }

        private static final float PROVISIONAL_ALPHA = 0.55f;
        private static final float JA_SCALE = 1.15f;
        private static final float OTHER_SCALE = 0.95f;

        /** magi.302: hours and minutes only ("9:02") */
        static String timeLabel(long time) {
            java.util.Calendar a = java.util.Calendar.getInstance();
            a.setTimeInMillis(time);
            return a.get(java.util.Calendar.HOUR_OF_DAY) + ":" + String.format(java.util.Locale.ROOT, "%02d", a.get(java.util.Calendar.MINUTE));
        }

        private static boolean isJa(CustomLocale l) {
            return l != null && "ja".equals(l.getLanguage());
        }

        private void setText(String originalTextToBeTranslated, String text){
            if(originalTextToBeTranslated != null && !originalTextToBeTranslated.isEmpty()){
                this.originalTextToBeTranslated.setText(marked(this.originalTextToBeTranslated.getContext(), originalTextToBeTranslated));
                this.originalTextToBeTranslated.setVisibility(View.VISIBLE);   //a recycled row may have hidden it
            }else{
                this.originalTextToBeTranslated.setVisibility(View.GONE);
            }
            String shown = text;
            //display only: the numbers of the original next to those of the translation (9時 -> 9), not spoken
            String numbers = nie.translator.rtranslator.tools.gui.NumberEcho.line(originalTextToBeTranslated, text);
            if (numbers != null) shown = shown + "\n" + numbers;
            if (nie.translator.rtranslator.jane.ReviewMarks.isMarked(text)) {
                //display only: the message text itself (TTS, copy, history) stays unchanged
                shown = shown + "\n" + this.text.getContext().getString(R.string.translation_needs_review);
            }
            this.text.setText(shown);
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

    private static void startFullScreenTextActivity(Context context, String text, CustomLocale language) {
        Intent intent = new Intent(context, FullScreenTextActivity.class);
        intent.putExtra(FullScreenTextActivity.EXTRA_TEXT, text);
        intent.putExtra(FullScreenTextActivity.EXTRA_LANGUAGE, language);
        context.startActivity(intent);
    }

    public interface Callback {
        void onFirstItemAdded();
        void onTTSButtonClick(GuiMessage message, boolean play);
    }
}
