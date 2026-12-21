package nie.translator.rtranslator.tools.gui;

import android.view.View;

import androidx.annotation.Nullable;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.voice_translation.VoiceTranslationActivity;

/**
 * magi.417: the place switch at the top of both screens (layout component_place_switch): 会話 and テキスト.
 * The label of the shown place is marked selected and does nothing; the other one opens its screen. Opening the
 * text screen stops listening, opening the conversation starts it when that screen has connected
 * (VoiceTranslationActivity.openText / openConversation).
 */
public final class PlaceSwitch {
    private PlaceSwitch() {}

    /** @param onText true on the text screen, false on the conversation */
    public static void bind(@Nullable View root, @Nullable final VoiceTranslationActivity activity, boolean onText) {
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
                if (!activity.isFinishing()) activity.openText();
            });
        }
    }
}
