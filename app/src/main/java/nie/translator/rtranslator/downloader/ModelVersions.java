package nie.translator.rtranslator.downloader;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The version of an unpacked speech model, and the way back to the one before it. A newer zip unpacks into the folder of
 * the older one ({@code files/Parakeet_ja/}), so the older folder is moved to {@code .older/} beside it first; going back
 * exchanges the two folders. A phone short of space keeps only the newer one.
 *
 * Pure Java (no Android dependency) so it can be tested on a PC.
 */
public final class ModelVersions {
    private ModelVersions() {}

    static final String OLDER = ".older";
    /** in the folder of a model: the name of the zip it came from */
    static final String STAMP = ".version";
    private static final Pattern VERSION = Pattern.compile("_(v\\d+)(?:\\.zip)?$");

    /** where the model before the one in {@code dir} is */
    static File older(File dir) {
        return new File(new File(dir.getParentFile(), OLDER), dir.getName());
    }

    /**
     * Before {@code zip} is unpacked into {@code dir}: moves a complete model of another version aside. Nothing is moved
     * when an unpack into it was stopped half way, or when too little space would be left.
     */
    static void keep(File dir, String zip, long zipBytes, long freeBytes) {
        if (of(zip) == null || !dir.isDirectory() || new File(dir, UNPACKING).exists() || zip.equals(stamp(dir))) return;
        //an unpacked model is up to half as large again as its zip
        if (freeBytes - zipBytes * 3 / 2 < ModelStore.PREVIOUS_KEEP_MARGIN_BYTES) return;
        File to = older(dir);
        delete(to);
        //noinspection ResultOfMethodCallIgnored
        to.getParentFile().mkdirs();
        //noinspection ResultOfMethodCallIgnored
        dir.renameTo(to);
    }

    /** Downloader.UNPACKING (Downloader needs Android) */
    private static final String UNPACKING = ".unpacking";

    /** After a stopped unpack was removed: the model that was moved aside is used again. */
    static void restore(File dir) {
        File from = older(dir);
        if (!dir.exists() && from.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            from.renameTo(dir);
        }
    }

    /** Notes in {@code dir} which zip it was unpacked from. */
    static void unpacked(File dir, String zip) {
        if (of(zip) == null) return;
        try {
            Files.write(new File(dir, STAMP).toPath(), zip.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // the screen shows no version then
        }
    }

    private static String stamp(File dir) {
        try {
            return new String(Files.readAllBytes(new File(dir, STAMP).toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    /** "v5" of "Parakeet_ja_v5.zip" or "VietASR_v4", null when the name has none */
    public static String of(String name) {
        Matcher m = VERSION.matcher(name);
        return m.find() ? m.group(1) : null;
    }

    /** the version of the model in {@code dir}, null when it was unpacked before versions were noted */
    public static String version(File dir) {
        return of(stamp(dir));
    }

    /** whether another version waits beside the model in {@code dir} */
    public static boolean canSwap(File dir) {
        return older(dir).isDirectory();
    }

    /**
     * Exchanges the model in {@code dir} with the one beside it; the loaded one stays in memory until the app is started
     * again. With no model beside it, the one in {@code dir} is only moved aside. False when nothing was changed.
     */
    public static boolean swap(File dir) {
        File beside = older(dir);
        File tmp = new File(beside.getParentFile(), dir.getName() + ".swap");
        boolean had = beside.isDirectory();
        if (!had && !dir.isDirectory()) return false;
        //noinspection ResultOfMethodCallIgnored
        beside.getParentFile().mkdirs();
        if (dir.isDirectory() && !dir.renameTo(tmp)) return false;
        if (had && !beside.renameTo(dir)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(dir);
            return false;
        }
        return !tmp.isDirectory() || tmp.renameTo(beside);
    }

    /** Deletes the model kept beside {@code dir} (the user deletes the model). */
    public static void forget(File dir) {
        delete(older(dir));
    }

    private static void delete(File f) {
        File[] in = f.listFiles();
        if (in != null) for (File g : in) delete(g);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
