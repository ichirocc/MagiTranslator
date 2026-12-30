package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Random;

/**
 * Listening with a button over simulated rooms (plain Java): each read has a level and the VAD's word, as the recorder
 * gives them to the gate and to GateRelief. The share of the voice's reads taken as near speech is what is checked.
 */
public class GateReliefTest {
    static int failures = 0;

    static void yes(boolean c, String what) {
        if (c) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    static final Random RND = new Random(11);
    static NoiseGate gate;
    static GateRelief relief;
    static boolean on;   //false: the gate alone, as before

    static boolean read(double level, boolean voice) {
        boolean near = on ? relief.near(level, gate) : gate.isNear(level);
        gate.observe(level, voice);
        if (on) relief.read(level, voice, near, gate);
        return near && voice;
    }

    /** a level that moves as a sound does from read to read */
    static double about(double rms) { return rms * (0.7 + 0.6 * RND.nextDouble()); }

    /** n reads: the room's sound alone, never a voice */
    static int room(double rms, int n) {
        int speech = 0;
        for (int i = 0; i < n; i++) if (read(about(rms), false)) speech++;
        return speech;
    }

    /** n reads of someone talking over the room's sound (3 reads of voice, 1 between); the share of the voice's reads taken as speech */
    static double talk(double voice, double room, int n) {
        int said = 0, taken = 0;
        for (int i = 0; i < n; i++) {
            boolean v = i % 4 != 3;
            if (v) said++;
            if (read(about(v ? Math.hypot(voice, room) : room), v) && v) taken++;
        }
        return (double) taken / said;
    }

    /** n reads of far voices alone (the room is quiet between them): the VAD hears them */
    static double farVoices(double voice, double quiet, int n) {
        int said = 0, taken = 0;
        for (int i = 0; i < n; i++) {
            boolean v = i % 3 != 2;
            if (v) said++;
            if (read(about(v ? voice : quiet), v) && v) taken++;
        }
        return (double) taken / said;
    }

    static void start(boolean withRelief) {
        gate = new NoiseGate(NoiseGate.GROUP_SPEECH_RATIO);
        relief = new GateRelief();
        on = withRelief;
    }

    public static void main(String[] args) {
        // music under a programme: the voice is a little under the music
        start(false);
        room(900, 240);
        double before = talk(600, 900, 400);
        start(true);
        room(900, 240);
        double first = talk(600, 900, 120), after = talk(600, 900, 400);
        yes(before < 0.25, "voice a little under the music, the gate alone: mostly under it (" + Math.round(before * 100) + "%)");
        yes(relief.active(), "... the line came down");
        yes(after > 0.8, "... and the voice is taken (" + Math.round(after * 100) + "%, the first 15 s " + Math.round(first * 100) + "%)");
        yes(relief.line(gate) >= gate.background(), "... never under the room's own level");
        int music = room(900, 300);
        yes(!relief.active(), "the voice stopped: the gate's own line again within 10 s");
        yes(music == 0, "music alone starts nothing");

        // a quiet room: nothing changes
        start(true);
        room(60, 240);
        double quiet = talk(1500, 60, 400);
        yes(quiet > 0.95 && !relief.active(), "a quiet room: the voice is over the gate, no relief");

        // a voice well over the music is over the gate: no relief
        start(true);
        room(500, 240);
        double loud = talk(2500, 500, 400);
        yes(loud > 0.95 && !relief.active(), "a voice well over the music: no relief");

        // far voices alone under the gate (a louder sound set the background before): the reads between them are quiet
        start(true);
        room(900, 240);
        farVoices(700, 100, 400);
        yes(!relief.active(), "far voices alone, quiet between them: no relief once the louder sound has left the window");

        // 1 to 1 (ratio 2.5): the line never goes under the quiet room's threshold
        gate = new NoiseGate(NoiseGate.NEAR_SPEECH_RATIO); relief = new GateRelief(); on = true;
        room(900, 240);
        talk(600, 900, 400);
        yes(relief.line(gate) >= NoiseGate.MIN_BACKGROUND * NoiseGate.NEAR_SPEECH_RATIO, "1 to 1: the line stays over the quiet room's threshold");

        // a quiet room with a faint voice just under the gate: the full ratio stays
        start(true);
        room(70, 240);
        double faint = talk(60, 70, 400);
        yes(!relief.active() && faint < 0.3, "a quiet room, a faint voice under the gate: no relief (" + Math.round(faint * 100) + "%)");

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        if (failures != 0) System.exit(1);
    }
}
