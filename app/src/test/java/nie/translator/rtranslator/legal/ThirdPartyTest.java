package nie.translator.rtranslator.legal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Plain main, run at the root of the repository: every library of app/build.gradle and every crate of Cargo.lock is named in THIRD_PARTY.txt, which carries the license texts. */
public class ThirdPartyTest {
    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws IOException {
        String list = read("THIRD_PARTY.txt");
        int missing = 0, libraries = 0, crates = 0;
        Matcher m = Pattern.compile("(?m)^\\s*(?:implementation|api|runtimeOnly)\\s*\\(?\\s*['\"]([^:'\"]+:[^:'\"]+):").matcher(read("app/build.gradle"));
        while (m.find()) {
            libraries++;
            if (!named(list, m.group(1))) { missing++; System.out.println("FAIL not in THIRD_PARTY.txt: " + m.group(1)); }
        }
        // the Windows crates of the lock file belong to other targets, rtranslator_native is ours
        m = Pattern.compile("(?m)^name = \"([^\"]+)\"").matcher(read("rtranslator-native/Cargo.lock"));
        while (m.find()) {
            String crate = m.group(1);
            if (crate.equals("rtranslator_native") || crate.startsWith("windows") || crate.startsWith("winapi")) continue;
            crates++;
            if (!named(list, crate)) { missing++; System.out.println("FAIL not in THIRD_PARTY.txt: crate " + crate); }
        }
        // the texts these licenses ask to be passed on
        for (String text : new String[]{"The above copyright notice and this permission notice shall be included", "THE SOFTWARE IS PROVIDED \"AS IS\"",
                "Redistributions in binary form must reproduce the above"}) {
            if (!list.contains(text)) { missing++; System.out.println("FAIL license text missing: " + text); }
        }
        if (libraries < 10 || crates < 10) { missing++; System.out.println("FAIL the build files were not read: " + libraries + " libraries, " + crates + " crates"); }
        if (missing > 0) { System.out.println(missing + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED: " + libraries + " libraries, " + crates + " crates");
    }

    /** as a whole name: jni is not found in jni-sys */
    private static boolean named(String list, String name) {
        return Pattern.compile("(?<![A-Za-z0-9_.:-])" + Pattern.quote(name) + "(?![A-Za-z0-9_:-])").matcher(list).find();
    }
}
