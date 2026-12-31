package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.io.File;

/**
 * Where the Vietnamese speech models are, and which of the two is used (VietAsr). The publisher's own model, which the app
 * downloaded first, is in files/VietASR/; the further trained ones are unpacked beside it, never over it: v2 in
 * files/VietASR_v2/VietASR/, v3 in files/VietASR_v3/VietASR/, v4 in files/VietASR_v4/VietASR/. The setting vietAsrV3 goes
 * back from the newest trained one there to the one before it, the setting vietAsrV2 from a trained one to the publisher's.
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
    /** where VietASR_v4.zip is unpacked (it holds a folder VietASR) */
    public static final String V4_ROOT = "VietASR_v4";
    /** the trained models, newest first */
    private static final String[] TRAINED = {V4_ROOT, V3_ROOT, V2_ROOT};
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

    static File v4(File files) {
        return new File(new File(files, V4_ROOT), DIR);
    }

    /** the trained models that are there, newest first */
    private static java.util.List<File> there(File files) {
        java.util.List<File> got = new java.util.ArrayList<>();
        for (String root : TRAINED) {
            File d = new File(new File(files, root), DIR);
            if (installed(d)) got.add(d);
        }
        return got;
    }

    /** the trained model in use: the newest one there when it is wanted or the only one, else the one before it (v2 when none is there) */
    static File trained(File files, boolean newestWanted) {
        java.util.List<File> got = there(files);
        if (got.isEmpty()) return v2(files);
        return got.get(newestWanted || got.size() == 1 ? 0 : 1);
    }

    /** whether a model is there (all its files, no unpack in progress) */
    static boolean installed(File d) {
        if (new File(d, UNPACKING).exists()) return false;
        for (String f : FILES) if (!new File(d, PREFIX + f).isFile()) return false;
        return true;
    }

    /** a trained model and the publisher's are there, so the setting vietAsrV2 has something to choose from */
    public static boolean both(File files) {
        return !there(files).isEmpty() && installed(earlier(files));
    }

    /** two trained models are there, so the setting vietAsrV3 has something to choose from */
    public static boolean bothTrained(File files) {
        return there(files).size() >= 2;
    }

    /** the folder of the newest trained model this app knows, there or moved aside (downloader/ModelVersions) */
    public static File newest(File files) {
        return v4(files);
    }

    /** the version of the trained model in use, null when none is there */
    public static String version(File files) {
        java.util.List<File> got = there(files);
        return got.isEmpty() ? null : nie.translator.rtranslator.downloader.ModelVersions.of(got.get(0).getParentFile().getName());
    }

    /** the folder of a trained model when one is wanted or only trained ones are there, else of the earlier one */
    static File choose(File files, boolean trainedWanted, boolean newestWanted) {
        File t = trained(files, newestWanted);
        return installed(t) && (trainedWanted || !installed(earlier(files))) ? t : earlier(files);
    }

    static File choose(File files, boolean trainedWanted) {
        return choose(files, trainedWanted, true);
    }

    /** whether {@code d} is one of the further trained models (they are asked again when they write nothing) */
    static boolean isTrained(File files, File d) {
        return d.equals(v2(files)) || d.equals(v3(files)) || d.equals(v4(files));
    }
}
