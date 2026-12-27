package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.io.File;

/**
 * Where the Vietnamese speech models are, and which of the two is used (VietAsr). The publisher's own model, which the app
 * downloaded first, is in files/VietASR/; the further trained one is unpacked beside it, never over it, so the setting
 * vietAsrV2 can go back.
 *
 * Pure Java (no Android dependency) so it can be tested on a PC.
 */
public final class VietAsrFiles {
    private VietAsrFiles() {}

    static final String DIR = "VietASR";
    /** where VietASR_v2.zip is unpacked (it holds a folder VietASR) */
    public static final String V2_ROOT = "VietASR_v2";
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

    /** whether a model is there (all its files, no unpack in progress) */
    static boolean installed(File d) {
        if (new File(d, UNPACKING).exists()) return false;
        for (String f : FILES) if (!new File(d, PREFIX + f).isFile()) return false;
        return true;
    }

    /** both models are there, so the setting vietAsrV2 has something to choose from */
    public static boolean both(File files) {
        return installed(v2(files)) && installed(earlier(files));
    }

    /** the folder of the further trained model when it is wanted or the only one there, else of the earlier one */
    static File choose(File files, boolean v2Wanted) {
        return installed(v2(files)) && (v2Wanted || !installed(earlier(files))) ? v2(files) : earlier(files);
    }
}
