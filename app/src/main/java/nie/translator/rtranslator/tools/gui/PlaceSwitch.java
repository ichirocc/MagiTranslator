package nie.translator.rtranslator.tools.gui;

import android.view.View;

import androidx.annotation.Nullable;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.voice_translation.VoiceTranslationActivity;

/**
 * magi.417: the place switch at the top of both screens (layout component_place_switch): 会話 and テキスト.
 * The label of the shown place is marked selected and does nothing; the other one opens its screen. Opening the
 * text screen stops listening, opening the conversation starts it when that screen has connected
 * (VoiceTranslationActivity.openText / openConversation). Opening the text screen also drops the conversation's
 * rows (they are not stored): when there are rows, a sheet asks first.
 */
public final class PlaceSwitch {
    private PlaceSwitch() {}

    /** whether the conversation shows rows that opening the text screen would drop */
    public interface HasRows {
        boolean hasRows();
    }

    /**
     * @param onText  true on the text screen, false on the conversation
     * @param hasRows on the conversation: asked at the tap; null or false opens the text screen at once
     */
    public static void bind(@Nullable View root, @Nullable final VoiceTranslationActivity activity, boolean onText, @Nullable final HasRows hasRows) {
        if (root == null || activity == null) return;
        View conversation = root.findViewById(R.id.placeConversation);
        View text = root.findViewById(R.id.placeText);
        if (conversation == null || text == null) return;
        conversation.setSelected(!onText);
        text.setSelected(onText);
        if (onText) {
            text.setOnClickListener(null);
            text.setClickable(false);
            conversation.setContentDescription(activity.getString(R.string.place_open_conversation));
            conversation.setOnClickListener(v -> {
                if (!activity.isFinishing()) activity.openConversation();
            });
        } else {
            conversation.setOnClickListener(null);
            conversation.setClickable(false);
            text.setContentDescription(activity.getString(R.string.place_open_text));
            text.setOnClickListener(v -> {
                if (activity.isFinishing()) return;
                if (hasRows == null || !hasRows.hasRows()) {
                    activity.openText();
                    return;
                }
                Sheets.choices(activity, activity.getString(R.string.place_text_confirm_title), nie.translator.rtranslator.tools.TalkHistory.keptNote(activity, R.string.place_text_confirm_note),
                        new CharSequence[]{activity.getString(R.string.place_text_confirm_open), activity.getString(R.string.place_text_confirm_stay)},
                        null, null, -1, true, index -> {
                            if (index == 0 && !activity.isFinishing()) activity.openText();
                        });
            });
        }
    }
}
