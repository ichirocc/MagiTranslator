import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import nie.translator.rtranslator.voice_translation.neural_networks.voice.CareFrameFix;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.JaCareAsrFix;

/** The Japanese mishearing tables as the app applies them (Recognizer.careFixed: rules, the last 3 texts, the frames),
 *  over the chat lines and the heard sets. Run once with main's classes and once with the PR's; compare.py tells the difference. */
public class RuleCheck {
    static final int CONTEXT_TEXTS = 3;

    static String fix(String text, Deque<String> recent) {
        String rules = JaCareAsrFix.fixRules(text);
        rules = JaCareAsrFix.fixWithContext(rules, String.join("\n", recent));
        return CareFrameFix.fix(rules, null);
    }

    public static void main(String[] a) throws Exception {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        Deque<String> recent = new ArrayDeque<>();
        for (String line : Files.readAllLines(Path.of(a[0]), StandardCharsets.UTF_8)) {
            if (line.isEmpty()) { recent.clear(); out.println(); continue; }
            String o = fix(line, recent);
            out.println(o);
            recent.addLast(o);
            while (recent.size() > CONTEXT_TEXTS) recent.removeFirst();
        }
        //heard sets: id, fix/keep, voice, right word, the text heard before, the text heard
        try (DirectoryStream<Path> sets = Files.newDirectoryStream(Path.of(a[1]), "*.tsv")) {
            List<Path> sorted = new ArrayList<>();
            sets.forEach(sorted::add);
            Collections.sort(sorted);
            for (Path set : sorted)
                for (String line : Files.readAllLines(set, StandardCharsets.UTF_8)) {
                    String[] f = line.split("\t", -1);
                    //two forms: id, kind, voice, word, heard before, heard (6 columns), or
                    //set, used up, kind, voice, condition, word, heard before, heard, id (9 columns, from 12-29)
                    String name, id, kind, voice, word, prev, text;
                    if (f.length >= 9) { name = f[0] + "_" + f[4]; id = f[8]; kind = f[2]; voice = f[3]; word = f[5]; prev = f[6]; text = f[7]; }
                    else if (f.length >= 6) { name = set.getFileName().toString().replace(".tsv", ""); id = f[0]; kind = f[1]; voice = f[2]; word = f[3]; prev = f[4]; text = f[5]; }
                    else continue;
                    Deque<String> before = new ArrayDeque<>();
                    before.add(fix(prev, new ArrayDeque<>()));
                    out.println("#heard\t" + name + "\t" + String.join("\t", id, kind, voice, word, text) + "\t" + fix(text, before));
                }
        }
        //heard chat (optional third argument): everyday talk read by machine voices and written by the model
        //(gzip, columns id, voice, the text heard before, the text heard, the right text); no line may change
        if (a.length > 2) {
            try (DirectoryStream<Path> sets = Files.newDirectoryStream(Path.of(a[2]), "*.tsv.gz")) {
                List<Path> sorted = new ArrayList<>();
                sets.forEach(sorted::add);
                Collections.sort(sorted);
                for (Path set : sorted)
                    try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                            new java.util.zip.GZIPInputStream(Files.newInputStream(set)), StandardCharsets.UTF_8))) {
                        for (String line; (line = r.readLine()) != null; ) {
                            String[] f = line.split("\t", -1);
                            if (f.length < 4) continue;
                            Deque<String> before = new ArrayDeque<>();
                            if (!f[2].isEmpty()) before.add(fix(f[2], new ArrayDeque<>()));
                            out.println("#chat\t" + f[0] + "_" + f[1] + "\t" + f[3] + "\t" + fix(f[3], before));
                        }
                    }
            }
        }
    }
}
