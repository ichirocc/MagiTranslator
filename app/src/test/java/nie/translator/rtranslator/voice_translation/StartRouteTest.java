package nie.translator.rtranslator.voice_translation;

import static nie.translator.rtranslator.voice_translation.StartRoute.*;

public class StartRouteTest {
    static int failures = 0;
    static void yes(boolean c, String what) { System.out.println((c ? "ok   " : "FAIL ") + what); if (!c) failures++; }

    public static void main(String[] a) {
        // the numbers are stored in the preferences "fragment" and "voiceMode": they must not move
        yes(TWO == 2 && TEXT == 3 && GROUP == 4 && NONE == -1, "screen numbers are the stored ones");

        // a launch (icon, widget, notification): the conversation, in the last mode
        yes(target(true, NONE, TEXT, TWO) == TWO, "launch after the text screen was the last one: conversation, not text");
        yes(target(true, NONE, TEXT, GROUP) == GROUP, "launch: the last face-to-face mode is remembered");
        yes(target(true, NONE, TEXT, NONE) == TWO, "launch after an upgrade (no voiceMode stored, text saved): ふたり");
        yes(target(true, NONE, GROUP, NONE) == GROUP, "launch after an upgrade with グループ saved: グループ");
        yes(target(true, NONE, NONE, NONE) == TWO && target(true, NONE, 0, 1) == TWO && target(true, NONE, 99, 99) == TWO, "first launch or stored nonsense: ふたり");
        yes(target(true, TEXT, TEXT, GROUP) == GROUP, "icon while the app is alive on the text screen: conversation");
        yes(target(true, GROUP, GROUP, GROUP) == GROUP && target(true, TWO, TWO, TWO) == TWO, "widget or notification while a mode runs: the same mode");
        yes(target(true, GROUP, TWO, TWO) == GROUP, "a running mode wins over what is stored (never restarted by a launch)");

        // a return to the app: the screen that was shown
        yes(target(false, TEXT, TEXT, TWO) == TEXT, "resume on text (unlock, settings, full screen): text");
        yes(target(false, TEXT, TWO, TWO) == TEXT, "resume on text even when the stored screen differs");
        yes(target(false, TWO, TEXT, GROUP) == TWO && target(false, GROUP, TEXT, TWO) == GROUP, "resume on the conversation: the same mode");

        // the activity created again without a new intent (text size or colours changed, rotation, process death)
        yes(target(false, NONE, TEXT, TWO) == TEXT, "re-created on text: text");
        yes(target(false, NONE, GROUP, GROUP) == GROUP && target(false, NONE, TWO, TWO) == TWO, "re-created on the conversation: its mode");
        yes(target(false, NONE, TWO, GROUP) == GROUP, "re-created: voiceMode decides the mode");
        yes(target(false, NONE, NONE, NONE) == TWO && target(false, NONE, 0, NONE) == TWO && target(false, NONE, 1, NONE) == TWO, "re-created with nothing stored or an old screen number: ふたり");

        // never anything but the three screens
        boolean three = true;
        int[] vals = {NONE, 0, 1, TWO, TEXT, GROUP, 5, 99};
        for (int asked = 0; asked < 2; asked++) for (int c : vals) for (int s : vals) for (int v : vals) {
            int t = target(asked == 1, c, s, v);
            three &= t == TWO || t == TEXT || t == GROUP;
            if (asked == 1) three &= t != TEXT;   //a launch never opens the text screen
        }
        yes(three, "every combination gives one of the three screens, and a launch never gives text");

        yes(asksConversation("conversation") && asksConversation("walkieTalkie") && !asksConversation(null) && !asksConversation("") && !asksConversation("text"), "start_mode values");

        // Back
        yes(back(TWO) == BACK_LEAVE_AND_STOP && back(GROUP) == BACK_LEAVE_AND_STOP, "Back on the conversation: leave and stop listening");
        yes(back(TEXT) == BACK_TO_CONVERSATION, "Back on text: the conversation");
        yes(back(NONE) == BACK_DEFAULT, "Back with no screen: the system's");
        yes(back(TWO) != BACK_TO_CONVERSATION && back(TWO) != BACK_DEFAULT, "Back on the conversation never lands on another screen with the service running");

        // what stops the service
        yes(stopsService(TWO, TEXT) && stopsService(GROUP, TEXT) && stopsService(NONE, TEXT), "opening text stops listening");
        yes(stopsService(TWO, GROUP) && stopsService(GROUP, TWO), "switching ふたり/グループ restarts the service");
        yes(!stopsService(NONE, TWO) && !stopsService(NONE, GROUP), "a new activity instance joins the running service (notification tap keeps the list)");
        yes(!stopsService(TEXT, TWO) && !stopsService(TEXT, GROUP), "from text nothing runs: nothing to stop");
        yes(!stopsService(TWO, TWO) && !stopsService(GROUP, GROUP), "the same mode is not restarted");

        // what may start it
        yes(mayStartService(false, false, TWO, true) && mayStartService(false, false, GROUP, true), "conversation shown with permission: start");
        yes(!mayStartService(true, false, TWO, true), "not after Back left the conversation (the delayed connection)");
        yes(!mayStartService(false, true, TWO, true), "not on a finishing activity");
        yes(!mayStartService(false, false, TEXT, true) && !mayStartService(false, false, NONE, true), "not while the text screen or nothing is shown");
        yes(!mayStartService(false, false, TWO, false), "not without the microphone permission");

        // microphone permission
        yes(micButton(true, false) == MIC_NOTHING && micButton(true, true) == MIC_NOTHING, "granted: nothing to ask");
        yes(micButton(false, false) == MIC_ASK, "not granted: the system's dialog");
        yes(micButton(false, true) == MIC_OPEN_SYSTEM_SETTINGS, "blocked: the app's page in the system settings");
        yes(!micBlocked(false, true, 3000), "first denial (the system will ask again): not blocked");
        yes(micBlocked(true, false, 3000), "second denial: blocked");
        yes(micBlocked(false, false, 50), "answered at once without a dialog: blocked");
        yes(!micBlocked(false, false, 3000), "the dialog was shown and dismissed without a choice: not blocked");
        yes(!micBlocked(true, true, 10), "the system still asks: never blocked");

        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
