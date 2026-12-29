package nie.translator.rtranslator.tools;

/**
 * When the phone is behind, or the talk goes on without a stop, work that only makes an answer come sooner or finer is
 * left out, so that the recognition and the translation get the processor. Device magi.602 12-29 04:51 to 05:01 (a
 * podcast, automatic microphone): of 58 recordings heard ahead (setting speculateAsr) one was used, and the 57 others
 * took 227 s of the 570; while they ran a word of the translation took 104 to 147 ms, with nothing beside it 24 to 26
 * (screen on). Pure Java.
 */
public final class HearBrake {
    /** this many translations waiting behind the running one: the text heard sooner would only wait there */
    static final int WAITING = 2;
    /** a recording this long is a talk that goes on: its next short quiet is hardly its end. 10 s at first; device magi.606
     *  12-29 06:44 to 06:50: the ones used were 2 to 4 s long, those of 7 to 11 s were heard 4 to 6 times for nothing */
    static final long LONG_MS = 5_000;

    private HearBrake() {}

    /** why a recording is not heard ahead now, for the log; null: it is */
    public static String why(int translationsWaiting, long audioMs, boolean screenOn) {
        if (!screenOn) return "screen off";
        if (translationsWaiting >= WAITING) return "translations wait";
        return audioMs >= LONG_MS ? "long talk" : null;
    }

    /** whether a recording is looked at for another speaker only at its pauses (setting speakerSplit): the look between
     *  them is most of the work. {@code recordingsWaiting}: handed on after this one */
    public static boolean pausesOnly(int translationsWaiting, int recordingsWaiting, boolean screenOn) {
        return !screenOn || translationsWaiting >= WAITING || recordingsWaiting >= 1;
    }
}
