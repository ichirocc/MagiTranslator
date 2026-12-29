package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import androidx.annotation.Nullable;

import java.util.List;

import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.gui.ReviewBox;
import nie.translator.rtranslator.tools.gui.messages.GuiMessage;

/** What the new conversation screen (setting talkStage) shows and asks for: the conversation of WalkieTalkieFragment. */
interface TalkHost {
    /** all rows, oldest first; empty before the service has answered */
    List<GuiMessage> rows();
    ReviewBox.Try reviewTry(GuiMessage row);
    void again(GuiMessage row);
    void alternatives(GuiMessage row);
    void fullScreen(String text, @Nullable CustomLocale language);
    void openHistory();
    /** listening, translating, paused: in the app's language */
    String status();
    /** the language buttons are used, not the automatic microphone */
    boolean languageButtons();
    boolean micOpen(boolean first);
    void languageMic(boolean first);
    CustomLocale language(boolean first);
    /** several people talk (グループ), not two */
    boolean group();
}
