package nie.translator.rtranslator.voice_translation;

/**
 * magi.417: which screen {@link VoiceTranslationActivity} shows, what Back does there, and when the listening service
 * may run. Pure Java (no Android types): unit-tested on the JVM (StartRouteTest).
 *
 * Until magi.416 the routing ran on every onResume from the saved screen alone, and the text screen was the place
 * Back led to. Now a launch (the icon, the widget, the notification) opens the conversation, a return to the app
 * stays on the screen that was shown, and Back on the conversation leaves the app with the microphone stopped.
 * The icon pressed while the app is alive is a return, not a launch: the screen that is shown stays (ASK_LAUNCH).
 */
public final class StartRoute {
    private StartRoute() {}

    /** the screens: the values of VoiceTranslationActivity's fragment constants (the same numbers are stored) */
    public static final int NONE = -1, TWO = 2, TEXT = 3, GROUP = 4;

    /** what Back does */
    public static final int BACK_LEAVE_AND_STOP = 0, BACK_TO_CONVERSATION = 1, BACK_DEFAULT = 2;

    /**
     * What a new intent asks for. ASK_LAUNCH: the launcher icon (LoadingActivity sends "launch"); it opens the
     * conversation only in an activity instance that shows nothing yet. ASK_CONVERSATION: the notification
     * ("conversation") and the widget ("walkieTalkie", its old name) ask for the conversation itself.
     */
    public static final int ASK_NONE = 0, ASK_LAUNCH = 1, ASK_CONVERSATION = 2;
    /** a picture shared from another app (PhotoShareActivity): the text screen, which reads it */
    public static final int ASK_PHOTO = 3;

    public static int ask(String startMode) {
        if ("launch".equals(startMode)) return ASK_LAUNCH;
        if ("photo".equals(startMode)) return ASK_PHOTO;
        if ("conversation".equals(startMode) || "walkieTalkie".equals(startMode)) return ASK_CONVERSATION;
        return ASK_NONE;
    }

    /**
     * The screen to show when the activity resumes.
     * @param ask        what a NEW intent asked for (ASK_*). An intent the system hands back to a re-created
     *                   activity is not new: ASK_NONE.
     * @param current    the screen this activity instance shows (NONE right after it was created)
     * @param saved      the stored screen (preference "fragment"); anything else than the three screens is unknown
     * @param savedVoice the stored face-to-face mode (preference "voiceMode"); NONE before magi.417
     */
    public static int target(int ask, int current, int saved, int savedVoice) {
        int voice = voiceMode(saved, savedVoice);
        if (ask == ASK_CONVERSATION) return isVoice(current) ? current : voice;   //a running mode is never restarted
        if (ask == ASK_PHOTO) return TEXT;
        //the icon: the conversation when nothing is shown yet. On a live screen (the text screen too) it is a return
        //to the app: moving to the conversation would start the microphone without the user asking for it.
        if (ask == ASK_LAUNCH && current == NONE) return voice;
        if (current == TWO || current == TEXT || current == GROUP) return current;   //a return to the app: stay
        return saved == TEXT ? TEXT : voice;   //the activity was created again: where the user was
    }

    /** The face-to-face mode the conversation opens in: the last one used, ふたり when there is none. */
    public static int voiceMode(int saved, int savedVoice) {
        if (isVoice(savedVoice)) return savedVoice;
        return saved == GROUP ? GROUP : TWO;   //an upgrade from magi.416 has no "voiceMode" yet
    }

    public static boolean isVoice(int screen) {
        return screen == TWO || screen == GROUP;
    }

    /** Back: the conversation leaves the app and stops listening; the text screen goes to the conversation. */
    public static int back(int current) {
        if (isVoice(current)) return BACK_LEAVE_AND_STOP;
        if (current == TEXT) return BACK_TO_CONVERSATION;
        return BACK_DEFAULT;
    }

    /**
     * Whether the listening service must be stopped when the shown screen changes from one to another: always when
     * the text screen is opened (as before), and when one face-to-face mode replaces the other (the recorder and
     * the notification are built for one mode). Not when a new activity instance (NONE) meets the running mode.
     */
    public static boolean stopsService(int from, int to) {
        if (to == TEXT) return true;
        return isVoice(from) && isVoice(to) && from != to;
    }

    /**
     * Whether the listening service may be started (and bound) now. Not after Back left the conversation (the
     * screen's delayed connection would start the microphone again behind the closed app), not on a finishing
     * activity, not while another screen than the conversation is shown, and not without the microphone permission.
     */
    public static boolean mayStartService(boolean leaving, boolean finishing, int current, boolean micPermission) {
        return !leaving && !finishing && isVoice(current) && micPermission;
    }

    /**
     * magi.420: whether the conversation stays stopped after the activity resumes. Back stopped it (stopped, kept in
     * the process: Global): a return to the app (Recents, or the activity created again while the process lives:
     * ASK_NONE) shows the conversation paused, and only a tap on a microphone (or 再開) starts listening. A launch
     * the user asked for (the icon, the notification, the widget: ASK_LAUNCH / ASK_CONVERSATION) behaves as before
     * magi.420 and clears it, unless that launch was the system re-opening the task from Recents (fromHistory).
     * After the process died nothing is stored: the app starts fresh as before.
     */
    public static boolean staysStopped(boolean stopped, int ask, boolean fromHistory) {
        if (!stopped) return false;
        if (fromHistory) return true;
        return ask == ASK_NONE || ask == ASK_PHOTO;   //a shared picture opens the text screen, not the conversation
    }

    /** what the button of the "microphone not allowed" panel does */
    public static final int MIC_NOTHING = 0, MIC_ASK = 1, MIC_OPEN_SYSTEM_SETTINGS = 2;

    public static int micButton(boolean granted, boolean blocked) {
        if (granted) return MIC_NOTHING;
        return blocked ? MIC_OPEN_SYSTEM_SETTINGS : MIC_ASK;
    }

    /** an answer that comes back sooner than this was given by the system without showing its dialog */
    public static final long NO_DIALOG_MS = 400;

    /**
     * Whether the system no longer shows its permission dialog after this denial, so that only the system settings
     * can grant the microphone. The system does not tell; three signs are used, the time alone is not relied on
     * (a slow device answers a silent denial late):
     * the system asked for a rationale earlier (in this request, or in an earlier one: deniedBefore, which is stored)
     * and no longer does; or the answer came at once; or the request before this one ended the same unclear way
     * (the second press of the button then opens the settings instead of doing nothing visible again).
     * @param rationaleBefore shouldShowRequestPermissionRationale when the request was made (true after one denial)
     * @param rationaleAfter  the same when the denial came back
     * @param elapsedMs       time between the request and the denial
     * @param deniedBefore    the stored mark: the system asked for a rationale at some earlier time (micDeniedMark)
     * @param unclearBefore   the previous denial in this activity had no rationale before or after and was not
     *                        taken as blocked
     */
    public static boolean micBlocked(boolean rationaleBefore, boolean rationaleAfter, long elapsedMs, boolean deniedBefore, boolean unclearBefore) {
        if (rationaleAfter) return false;   //the system will ask once more
        return rationaleBefore || deniedBefore || unclearBefore || elapsedMs < NO_DIALOG_MS;
    }

    /**
     * The same question with no request made (a new activity or process): blocked when a denial was seen earlier
     * (the stored mark) and the system does not ask for a rationale now. No timing.
     */
    public static boolean micBlockedAtRest(boolean granted, boolean rationaleNow, boolean deniedBefore) {
        return !granted && deniedBefore && !rationaleNow;
    }

    /**
     * The stored mark "the system asked for a rationale" (a denial was seen): set while the rationale is asked for,
     * cleared by a grant, otherwise kept.
     */
    public static boolean micDeniedMark(boolean stored, boolean granted, boolean rationaleNow) {
        if (granted) return false;
        return stored || rationaleNow;
    }
}
