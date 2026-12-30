package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.IntUnaryOperator;

/**
 * Whether an encoder on the TPU writes what the CPU writes, told on the phone from the first parts heard: each is
 * recognised on both sides, and the TPU's text is used only after {@link #NEEDED} parts were the same but for a few
 * characters. Two parts that are not end it. Plain Java, tested on a PC.
 */
final class TpuTrust {
    /** parts that must agree */
    static final int NEEDED = 3;
    /** the state is one number: parts that agreed, plus {@link #ONE_BAD} after one that did not; REFUSED: not used */
    static final int ONE_BAD = 100, REFUSED = -1;

    private TpuTrust() {}

    static boolean trusted(int state) { return state >= 0 && state % ONE_BAD >= NEEDED; }

    static boolean refused(int state) { return state < 0; }

    /** a part that differed, or an opening the app did not outlive (it may have been closed just then): the second ends it */
    static int strike(int state) { return refused(state) || state >= ONE_BAD ? REFUSED : state + ONE_BAD; }

    /** it opened and ran: an ending counted before was not its fault, or two user stops months apart would end it */
    static int opened(int state) { return trusted(state) ? NEEDED : state; }

    /** the state kept in {@code f}; 0 when there is none */
    static int read(File f) {
        try {
            return f.isFile() ? Integer.parseInt(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim()) : 0;
        } catch (IOException | NumberFormatException e) {
            return 0;
        }
    }

    /**
     * One step from the state on the disk, not from a copy: while a model is loaded again the one before it may still
     * recognise a part, and would put its older count over the newer one. Returns the state that is on the disk now.
     */
    static synchronized int update(File f, IntUnaryOperator step) {
        int was = read(f), now = step.applyAsInt(was);
        if (now == was) return was;
        File tmp = new File(f.getPath() + ".tmp");
        try {   //whole or not at all: a half-written refusal would read as "nothing known"
            Files.write(tmp.toPath(), String.valueOf(now).getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return now;
        } catch (IOException e) {
            return was;
        }
    }

    static int next(int state, String cpu, String tpu) {
        if (refused(state) || trusted(state)) return state;
        int length = cpu.replaceAll("\\s", "").length();
        if (ParakeetTextDistance.of(cpu, tpu) > Math.max(3, length / 4)) return strike(state);
        return length < 4 ? state : state + 1;   //nothing or next to nothing heard tells nothing
    }
}
