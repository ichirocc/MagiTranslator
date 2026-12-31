package nie.translator.rtranslator.voice_translation.neural_networks.translation;

import java.util.ArrayList;
import java.util.List;

/** plain-Java checks for NanoViTerms (no JUnit: run by CI with javac/java) */
public class NanoViTermsTest {
    static int fail = 0;
    static void eq(String what, Object want, Object got) {
        if (!want.equals(got)) { fail++; System.out.println("FAIL " + what + ": want " + want + " got " + got); }
    }
    static List<String[]> terms(String... pairs) {
        List<String[]> out = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) out.add(new String[]{pairs[i], pairs[i + 1]});
        return out;
    }
    public static void main(String[] a) {
        List<NanoViNames.Name> none = new ArrayList<>();
        eq("none", "", NanoViTerms.line(new ArrayList<>(), none, false));
        String two = NanoViTerms.line(terms("cầm máu", "止血", "nhà gái", "新婦側"), none, false);
        eq("two", "用語: cầm máu=止血、nhà gái=新婦側\n", two);
        eq("count", 2, NanoViTerms.count(two));
        eq("count none", 0, NanoViTerms.count(""));
        eq("once", "用語: đùi=太もも\n", NanoViTerms.line(terms("đùi", "太もも", "đùi", "もも"), none, false));
        eq("empty side", "", NanoViTerms.line(terms("đùi", "", null, "太もも"), none, false));
        eq("a line break or a separator inside", "用語: a b=c d\n", NanoViTerms.line(terms("a\nb", "c、d"), none, false));
        List<NanoViNames.Name> names = NanoViNames.found("グエンさん", "グエン=ぐえん", true);
        eq("a name is given once", "用語: 点滴=truyền dịch\n", NanoViTerms.line(terms("グエン", "Nguyễn", "点滴", "truyền dịch"), names, true));
        String[] many = new String[40];
        for (int i = 0; i < many.length; i++) many[i] = "w" + i;
        eq("at most", NanoViTerms.MAX, NanoViTerms.count(NanoViTerms.line(terms(many), none, true)));
        System.out.println(fail == 0 ? "ALL PASSED" : fail + " FAILED");
        if (fail > 0) System.exit(1);
    }
}
