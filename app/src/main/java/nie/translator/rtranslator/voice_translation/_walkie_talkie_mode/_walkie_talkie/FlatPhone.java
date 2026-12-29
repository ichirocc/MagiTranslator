package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

/**
 * Whether the phone lies flat on a table between two people, from the accelerometer: then the conversation is shown for
 * both sides (対面), and as before once the phone is picked up. A phone held in the hand to be read is tilted more than
 * this, and a short pass through the flat position does not count. Pure Java.
 */
final class FlatPhone {
    static final double FLAT_DEG = 10, RAISED_DEG = 28;
    static final long FLAT_MS = 1500, RAISED_MS = 600;

    private boolean flat = false;
    private long since = -1;   //when the other position began, -1: it is not in it

    /** @return true when the answer of {@link #isFlat()} changed */
    boolean feel(float x, float y, float z, long nowMs) {
        double g = Math.sqrt((double) x * x + (double) y * y + (double) z * z);
        if (g < 1) return false;   //falling, or no reading
        double tilt = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, z / g))));   //0: lying on its back; 180: on its screen
        boolean other = flat ? tilt > RAISED_DEG : tilt < FLAT_DEG;
        if (!other) { since = -1; return false; }
        if (since < 0) since = nowMs;
        if (nowMs - since < (flat ? RAISED_MS : FLAT_MS)) return false;
        flat = !flat;
        since = -1;
        return true;
    }

    boolean isFlat() { return flat; }
}
