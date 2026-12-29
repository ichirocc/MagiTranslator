import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import nie.translator.rtranslator.jane.*;
import nie.translator.rtranslator.plamo.PlamoEngine;

/**
 * plamoColdNoHistory on made-up talks, with the app's PlamoTranslator and the public model: what is read while someone
 * waits, and which translations differ. Way:
 *   warm      setting off, the conversation read ahead after every sentence (the reference)
 *   late      setting off, no idle time to read ahead (now, in a quick exchange)
 *   cold      setting on, no idle time to read ahead (also a hot phone)
 *   coldwarm  setting on, read ahead after every sentence
 *   none      no sentence gets the conversation;   last: as none, a short one gets the turn before it
 * Usage: java -Djava.library.path=rtranslator-native/target/release -cp ... Talks model.gguf talks.tsv way [threads]
 */
public class Talks {
    public static void main(String[] a) throws Exception {
        String way = a[2];
        if (way.equals("coldlast")) System.setProperty("x.last", "true");
        PlamoEngine e = PlamoEngine.open(new File(a[0]), a.length > 3 ? Integer.parseInt(a[3]) : 2, 1024);
        long[] sum = new long[3];   //tokens read, ms reading, calls: of the translations
        PlamoEngine.callLog = l -> {
            if (l.contains("read ahead") || l.contains("/1 ") || !l.contains("promptMs=")) return;
            sum[0] += num(l, "prompt=") - num(l, "reused=");
            sum[1] += num(l, "promptMs=");
            sum[2]++;
        };
        PlamoTranslator t = null;
        int n = 0, left = 0;
        long worst = 0;
        for (String line : Files.readAllLines(Paths.get(a[1]), StandardCharsets.UTF_8)) {
            if (line.startsWith("#")) continue;
            if (line.isEmpty()) { t = null; continue; }
            if (t == null) {
                t = new PlamoTranslator(e, Glossary.withDefaults());
                t.setColdNoHistory(way.startsWith("cold"));
            }
            String[] f = line.split("\t"), d = f[0].split("-");
            if (way.equals("none")) t.noHistoryNext();
            if (way.equals("last")) { if (f[1].length() <= 10) t.lastTurnNext(); else t.noHistoryNext(); }
            long r = sum[0];
            String out = t.translate(f[1], d[0], d[1]).text;
            r = sum[0] - r;
            worst = Math.max(worst, r);
            if (t.historyUnread >= 0) left++;
            System.out.println(++n + "\t" + f[1] + "\t" + r + "\t" + t.historyUnread + "\t" + out);
            if (way.endsWith("warm")) t.warmUp();
        }
        System.err.println(way + ": sentences " + n + ", read while waiting " + sum[0] + " tokens in " + sum[1] + " ms, " + sum[2]
                + " calls, most for one sentence " + worst + " tokens, conversation left out " + left);
        e.close();
    }
    private static long num(String l, String k) {
        int i = l.indexOf(k) + k.length(), j = i;
        while (j < l.length() && Character.isDigit(l.charAt(j))) j++;
        return Long.parseLong(l.substring(i, j));
    }
}
