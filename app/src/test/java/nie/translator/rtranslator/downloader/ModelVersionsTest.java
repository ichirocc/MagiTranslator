package nie.translator.rtranslator.downloader;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Plain-Java checks for ModelVersions: the model before a newer one is kept, and the two are exchanged. */
public class ModelVersionsTest {
    static int failures = 0;
    static final long GB = 1L << 30;

    static void check(boolean ok, String what) {
        if (ok) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    static void put(File dir, String what) throws Exception {
        dir.mkdirs();
        Files.write(new File(dir, "encoder").toPath(), what.getBytes(StandardCharsets.UTF_8));
    }

    static String get(File dir) throws Exception {
        File f = new File(dir, "encoder");
        return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "";
    }

    static File fresh() throws Exception {
        return new File(Files.createTempDirectory("versions").toFile(), "Parakeet_ja");
    }

    public static void main(String[] args) throws Exception {
        check("v5".equals(ModelVersions.of("Parakeet_ja_v5.zip")) && "v4".equals(ModelVersions.of("VietASR_v4")), "version in a name");
        check(ModelVersions.of("HY-MT.zip") == null, "no version in a name");

        File d = fresh();
        put(d, "five");
        ModelVersions.unpacked(d, "Parakeet_ja_v5.zip");
        check("v5".equals(ModelVersions.version(d)) && !ModelVersions.canSwap(d), "the version is noted");
        ModelVersions.keep(d, "Parakeet_ja_v5.zip", GB / 2, 9 * GB);
        check(get(d).equals("five") && !ModelVersions.canSwap(d), "the same version again is not kept twice");
        ModelVersions.keep(d, "Parakeet_ja_v6.zip", GB / 2, 9 * GB);
        check(!d.exists() && ModelVersions.canSwap(d), "a newer version moves the older one aside");
        put(d, "half");
        new File(d, ".unpacking").createNewFile();
        ModelVersions.keep(d, "Parakeet_ja_v6.zip", GB / 2, 9 * GB);
        check(get(d).equals("half") && get(ModelVersions.older(d)).equals("five"), "an unpack that goes on does not replace the kept one");
        new File(d, ".unpacking").delete();
        put(d, "six");
        ModelVersions.unpacked(d, "Parakeet_ja_v6.zip");
        check(ModelVersions.swap(d) && get(d).equals("five") && "v5".equals(ModelVersions.version(d)), "back to the version before");
        check(ModelVersions.swap(d) && get(d).equals("six") && "v6".equals(ModelVersions.version(d)), "and to the newer one again");
        ModelVersions.forget(d);
        check(!ModelVersions.canSwap(d) && get(d).equals("six"), "deleted with the model");

        File c = fresh();
        put(c, "five");
        ModelVersions.keep(c, "Parakeet_ja_v6.zip", GB / 2, 9 * GB);
        ModelVersions.restore(c);
        check(get(c).equals("five") && !ModelVersions.canSwap(c), "a cancelled unpack gives the older one back");
        ModelVersions.keep(c, "Parakeet_ja_v6.zip", GB / 2, 2 * GB);
        check(get(c).equals("five"), "short of space: unpacked over the older one as before");

        File vi = fresh();
        put(vi, "four");
        check(ModelVersions.swap(vi) && !vi.exists() && ModelVersions.canSwap(vi), "a model whose older one has its own folder is moved aside");
        check(ModelVersions.swap(vi) && get(vi).equals("four") && !ModelVersions.canSwap(vi), "and comes back");
        check(!ModelVersions.swap(fresh()), "nothing there: nothing changed");

        if (failures > 0) System.exit(1);
    }
}
