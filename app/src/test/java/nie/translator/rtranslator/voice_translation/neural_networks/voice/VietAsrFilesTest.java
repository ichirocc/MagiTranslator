package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** The Vietnamese speech model in use: the new one beside the earlier one, and back with the setting. Run in the project's folder. */
public class VietAsrFilesTest {
    private static int failed = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    private static void put(File dir, String... names) throws Exception {
        dir.mkdirs();
        for (String n : names) Files.write(new File(dir, VietAsrFiles.PREFIX + n).toPath(), new byte[]{1});
    }

    public static void main(String[] args) throws Exception {
        File files = Files.createTempDirectory("vietasr").toFile();
        File earlier = new File(files, "VietASR"), v2 = new File(files, "VietASR_v2/VietASR");
        check(!VietAsrFiles.installed(VietAsrFiles.choose(files, true)) && !VietAsrFiles.installed(VietAsrFiles.choose(files, false)), "nothing downloaded: no model");

        put(earlier, VietAsrFiles.FILES);
        check(VietAsrFiles.choose(files, true).equals(earlier) && !VietAsrFiles.both(files), "after the update, before the download: the earlier model");

        put(v2, "encoder.int8.onnx", "decoder.int8.onnx");
        check(VietAsrFiles.choose(files, true).equals(earlier), "the new one half unpacked: the earlier model");
        put(v2, VietAsrFiles.FILES);
        File mark = new File(v2, VietAsrFiles.UNPACKING);
        check(mark.createNewFile() && VietAsrFiles.choose(files, true).equals(earlier) && !VietAsrFiles.both(files), "all files there, unpack not finished: the earlier model");
        check(mark.delete() && VietAsrFiles.choose(files, true).equals(v2) && VietAsrFiles.both(files), "unpacked: the new model");
        check(VietAsrFiles.choose(files, false).equals(earlier) && VietAsrFiles.installed(earlier), "setting off: back to the earlier model, whose files are still there");

        check(new File(earlier, "VietASR_tokens.txt").delete() && VietAsrFiles.choose(files, false).equals(v2) && !VietAsrFiles.both(files), "setting off without the earlier model: the new one");
        put(earlier, VietAsrFiles.FILES);

        File v3 = new File(files, "VietASR_v3/VietASR");
        put(v3, VietAsrFiles.FILES);
        File mark3 = new File(v3, VietAsrFiles.UNPACKING);
        check(mark3.createNewFile() && VietAsrFiles.choose(files, true, true).equals(v2) && !VietAsrFiles.bothTrained(files), "v3 unpack not finished: v2");
        check(mark3.delete() && VietAsrFiles.choose(files, true, true).equals(v3) && VietAsrFiles.bothTrained(files) && VietAsrFiles.both(files), "v3 unpacked: v3");
        check(VietAsrFiles.choose(files, true, false).equals(v2), "setting vietAsrV3 off: back to v2, whose files are still there");
        check(VietAsrFiles.choose(files, false, true).equals(earlier) && VietAsrFiles.choose(files, false, false).equals(earlier), "setting vietAsrV2 off: the publisher's model");
        check(VietAsrFiles.isTrained(files, v3) && VietAsrFiles.isTrained(files, v2) && !VietAsrFiles.isTrained(files, earlier), "v2 and v3 are asked again when they write nothing, the publisher's model is not");
        check(new File(v2, "VietASR_tokens.txt").delete() && VietAsrFiles.choose(files, true, false).equals(v3) && !VietAsrFiles.bothTrained(files), "setting vietAsrV3 off without v2: v3");
        put(v2, VietAsrFiles.FILES);
        File v4 = new File(files, "VietASR_v4/VietASR");
        put(v4, VietAsrFiles.FILES);
        check(VietAsrFiles.choose(files, true, true).equals(v4) && VietAsrFiles.bothTrained(files) && VietAsrFiles.isTrained(files, v4), "v4 unpacked: v4");
        check(VietAsrFiles.choose(files, true, false).equals(v3), "setting vietAsrV3 off with v4: back to v3");
        check(new File(v3, "VietASR_tokens.txt").delete() && VietAsrFiles.choose(files, true, false).equals(v2), "setting vietAsrV3 off with v4 and v2 only: v2");
        File only = Files.createTempDirectory("vietasr3").toFile();
        put(new File(only, "VietASR_v3/VietASR"), VietAsrFiles.FILES);
        check(VietAsrFiles.choose(only, false).equals(new File(only, "VietASR_v3/VietASR")) && !VietAsrFiles.both(only), "a new phone with v3 only: v3, no setting row");

        String src = "app/src/main/java/nie/translator/rtranslator/";
        String downloader = new String(Files.readAllBytes(Paths.get(src + "downloader/Downloader.java")), StandardCharsets.UTF_8);
        check(downloader.contains("UNPACKING = \"" + VietAsrFiles.UNPACKING + "\";"), "the marker is the one the downloader writes");
        String global = new String(Files.readAllBytes(Paths.get(src + "Global.java")), StandardCharsets.UTF_8);
        int at = global.indexOf("getVietAsrDownloadInfo(){");
        check(at > 0 && global.substring(at, global.indexOf("});", at)).contains("VietAsrFiles.V4_ROOT + \"/\""), "the download goes to the folder of its own");

        System.out.println(failed == 0 ? "VietAsrFilesTest: all passed" : "VietAsrFilesTest: " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
