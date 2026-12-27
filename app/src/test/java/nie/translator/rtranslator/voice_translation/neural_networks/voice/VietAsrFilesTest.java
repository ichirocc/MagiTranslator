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

        String src = "app/src/main/java/nie/translator/rtranslator/";
        String downloader = new String(Files.readAllBytes(Paths.get(src + "downloader/Downloader.java")), StandardCharsets.UTF_8);
        check(downloader.contains("UNPACKING = \"" + VietAsrFiles.UNPACKING + "\";"), "the marker is the one the downloader writes");
        String global = new String(Files.readAllBytes(Paths.get(src + "Global.java")), StandardCharsets.UTF_8);
        int at = global.indexOf("getVietAsrDownloadInfo(){");
        check(at > 0 && global.substring(at, global.indexOf("});", at)).contains("VietAsrFiles.V2_ROOT + \"/\""), "the download goes to the folder of its own");

        System.out.println(failed == 0 ? "VietAsrFilesTest: all passed" : "VietAsrFilesTest: " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
