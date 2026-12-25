package nie.translator.rtranslator.voice_translation;

import static nie.translator.rtranslator.voice_translation.StartRoute.*;

public class StartRouteTest {
    static int failures = 0;
    static void yes(boolean c, String what) { System.out.println((c ? "ok   " : "FAIL ") + what); if (!c) failures++; }

    public static void main(String[] a) {
        // the numbers are stored in the preferences "fragment" and "voiceMode": they must not move
        yes(TWO == 2 && TEXT == 3 && GROUP == 4 && NONE == -1, "screen numbers are the stored ones");

        final int N = ASK_NONE, L = ASK_LAUNCH, C = ASK_CONVERSATION;
        // the icon on a main screen that shows nothing yet: the conversation, in the last mode
        yes(target(L, NONE, TEXT, TWO) == TWO, "launch after the text screen was the last one: conversation, not text");
        yes(target(L, NONE, TEXT, GROUP) == GROUP, "launch: the last face-to-face mode is remembered");
        yes(target(L, NONE, TEXT, NONE) == TWO, "launch after an upgrade (no voiceMode stored, text saved): ふたり");
        yes(target(L, NONE, GROUP, NONE) == GROUP, "launch after an upgrade with グループ saved: グループ");
        yes(target(L, NONE, NONE, NONE) == TWO && target(L, NONE, 0, 1) == TWO && target(L, NONE, 99, 99) == TWO, "first launch or stored nonsense: ふたり");
        // the icon while the app is alive: a return, the shown screen stays (the microphone is not started from text)
        yes(target(L, TEXT, TEXT, GROUP) == TEXT && target(L, TEXT, TWO, TWO) == TEXT, "icon while the app is alive on the text screen: text stays");
        yes(target(L, GROUP, TWO, TWO) == GROUP && target(L, TWO, TEXT, GROUP) == TWO, "icon while a mode is shown: the same mode");
        // the widget and the notification ask for the conversation itself
        yes(target(C, NONE, TEXT, GROUP) == GROUP && target(C, NONE, TEXT, NONE) == TWO, "widget or notification on a new screen: conversation in the last mode");
        yes(target(C, TEXT, TEXT, GROUP) == GROUP, "widget or notification while the text screen is shown: conversation");
        yes(target(C, GROUP, GROUP, GROUP) == GROUP && target(C, TWO, TWO, TWO) == TWO, "widget or notification while a mode runs: the same mode");
        yes(target(C, GROUP, TWO, TWO) == GROUP, "a running mode wins over what is stored (never restarted)");

        // a return to the app: the screen that was shown
        yes(target(N, TEXT, TEXT, TWO) == TEXT, "resume on text (unlock, settings, full screen): text");
        yes(target(N, TEXT, TWO, TWO) == TEXT, "resume on text even when the stored screen differs");
        yes(target(N, TWO, TEXT, GROUP) == TWO && target(N, GROUP, TEXT, TWO) == GROUP, "resume on the conversation: the same mode");

        // the activity created again without a request (text size or colours changed, rotation, process death, model manager)
        yes(target(N, NONE, TEXT, TWO) == TEXT, "re-created on text: text");
        yes(target(N, NONE, GROUP, GROUP) == GROUP && target(N, NONE, TWO, TWO) == TWO, "re-created on the conversation: its mode");
        yes(target(N, NONE, TWO, GROUP) == GROUP, "re-created: voiceMode decides the mode");
        yes(target(N, NONE, NONE, NONE) == TWO && target(N, NONE, 0, NONE) == TWO && target(N, NONE, 1, NONE) == TWO, "re-created with nothing stored or an old screen number: ふたり");

        // never anything but the three screens
        boolean three = true;
        int[] vals = {NONE, 0, 1, TWO, TEXT, GROUP, 5, 99};
        for (int ask = 0; ask < 3; ask++) for (int c : vals) for (int s : vals) for (int v : vals) {
            int t = target(ask, c, s, v);
            three &= t == TWO || t == TEXT || t == GROUP;
            if (ask == C) three &= t != TEXT;   //the widget and the notification never open the text screen
            if (ask == L && c == NONE) three &= t != TEXT;   //a fresh launch never opens the text screen
            if (ask == L && c != NONE) three &= t == target(N, c, s, v);   //the icon on a live screen is a plain return
        }
        yes(three, "every combination gives one of the three screens; a fresh launch, the widget and the notification never give text");

        //a picture shared from another app: the text screen, whatever is shown; the conversation is not started by it
        boolean photo = ask("photo") == ASK_PHOTO;
        for (int c : vals) for (int sv : vals) for (int v : vals) photo &= target(ASK_PHOTO, c, sv, v) == TEXT;
        photo &= staysStopped(true, ASK_PHOTO, false) && !staysStopped(false, ASK_PHOTO, false);
        yes(photo, "a shared picture opens the text screen and leaves a stopped conversation stopped");

        yes(ask("launch") == L && ask("conversation") == C && ask("walkieTalkie") == C && ask(null) == N && ask("") == N && ask("text") == N, "start_mode values");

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
        //magi.420: after Back, a return to the app stays stopped; a launch the user asked for clears it
        yes(!staysStopped(false, ASK_NONE, false) && !staysStopped(false, ASK_NONE, true), "not stopped: nothing kept");
        yes(staysStopped(true, ASK_NONE, false), "Recents / re-created activity after Back: stays stopped");
        yes(!staysStopped(true, ASK_LAUNCH, false) && !staysStopped(true, ASK_CONVERSATION, false), "icon, notification, widget: listens as before");
        yes(staysStopped(true, ASK_LAUNCH, true), "the task re-opened from Recents through the loading screen: stays stopped");

        // microphone permission
        yes(micButton(true, false) == MIC_NOTHING && micButton(true, true) == MIC_NOTHING, "granted: nothing to ask");
        yes(micButton(false, false) == MIC_ASK, "not granted: the system's dialog");
        yes(micButton(false, true) == MIC_OPEN_SYSTEM_SETTINGS, "blocked: the app's page in the system settings");
        yes(!micBlocked(false, true, 3000, false, false), "first denial (the system will ask again): not blocked");
        yes(micBlocked(true, false, 3000, false, false), "second denial: blocked");
        yes(micBlocked(false, false, 50, false, false), "answered at once without a dialog: blocked");
        yes(!micBlocked(false, false, 3000, false, false), "the dialog was shown and dismissed without a choice: not blocked");
        yes(!micBlocked(true, true, 10, true, true), "the system still asks: never blocked");
        // a slow device: the silent denial comes back late, the time says nothing
        yes(micBlocked(false, false, 3000, true, false), "slow silent denial after a denial seen in an earlier process: blocked");
        yes(micBlocked(false, false, 3000, false, true), "slow silent denial twice in a row: the second one is blocked");
        yes(micBlockedAtRest(false, false, true), "a new process, denied earlier, the system no longer asks: blocked without a request");
        yes(!micBlockedAtRest(false, true, true), "denied once, the system still asks: not blocked");
        yes(!micBlockedAtRest(false, false, false), "never asked: not blocked");
        yes(!micBlockedAtRest(true, false, true), "granted: not blocked");
        yes(micDeniedMark(false, false, true) && micDeniedMark(true, false, false), "the mark is set by a rationale and kept");
        yes(!micDeniedMark(false, false, false), "no denial seen: no mark");
        yes(!micDeniedMark(true, true, false) && !micDeniedMark(true, true, true), "a grant clears the mark");

        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
