package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.io.File;

/**
 * Where the Vietnamese speech models are, and which of the two is used (VietAsr). The publisher's own model, which the app
 * downloaded first, is in files/VietASR/; the further trained ones are unpacked beside it, never over it: v2 in
 * files/VietASR_v2/VietASR/, v3 in files/VietASR_v3/VietASR/. The setting vietAsrV3 goes back from v3 to v2, the setting
 * vietAsrV2 from a trained one to the publisher's.
 *
 * Pure Java (no Android dependency) so it can be tested on a PC.
 */
public final class VietAsrFiles {
    private VietAsrFiles() {}

    static final String DIR = "VietASR";
    /** where VietASR_v2.zip is unpacked (it holds a folder VietASR) */
    public static final String V2_ROOT = "VietASR_v2";
    /** where VietASR_v3.zip is unpacked (it holds a folder VietASR) */
    public static final String V3_ROOT = "VietASR_v3";
    /** what the names of the files start with, in both models */
    static final String PREFIX = "VietASR_";
    static final String[] FILES = {"encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"};
    /** Downloader.UNPACKING: in the folder while its unpack is not finished */
    static final String UNPACKING = ".unpacking";

    static File earlier(File files) {
        return new File(files, DIR);
    }

    static File v2(File files) {
        return new File(new File(files, V2_ROOT), DIR);
    }

    static File v3(File files) {
        return new File(new File(files, V3_ROOT), DIR);
    }

    /** the trained model in use: v3 when it is wanted or the only trained one there, else v2 */
    static File trained(File files, boolean v3Wanted) {
        return installed(v3(files)) && (v3Wanted || !installed(v2(files))) ? v3(files) : v2(files);
    }

    /** whether a model is there (all its files, no unpack in progress) */
    static boolean installed(File d) {
        if (new File(d, UNPACKING).exists()) return false;
        for (String f : FILES) if (!new File(d, PREFIX + f).isFile()) return false;
        return true;
    }

    /** a trained model and the publisher's are there, so the setting vietAsrV2 has something to choose from */
    public static boolean both(File files) {
        return (installed(v2(files)) || installed(v3(files))) && installed(earlier(files));
    }

    /** v3 and v2 are there, so the setting vietAsrV3 has something to choose from */
    public static boolean bothTrained(File files) {
        return installed(v3(files)) && installed(v2(files));
    }

    /** the folder of a trained model when one is wanted or only trained ones are there, else of the earlier one */
    static File choose(File files, boolean trainedWanted, boolean v3Wanted) {
        File t = trained(files, v3Wanted);
        return installed(t) && (trainedWanted || !installed(earlier(files))) ? t : earlier(files);
    }

    static File choose(File files, boolean trainedWanted) {
        return choose(files, trainedWanted, true);
    }

    /** whether {@code d} is one of the further trained models (they are asked again when they write nothing) */
    static boolean isTrained(File files, File d) {
        return d.equals(v2(files)) || d.equals(v3(files));
    }
}
