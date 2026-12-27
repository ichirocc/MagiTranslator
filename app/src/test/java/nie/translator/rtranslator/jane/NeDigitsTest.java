package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;

import nie.translator.rtranslator.jane.text.Numbers;

/** Arabic digits in a Nepali translation as it is shown. Args: optional phrase tables whose numbers must stay the same. */
public class NeDigitsTest {
    static int failures = 0;

    static void eq(Object got, Object want, String what) {
        boolean ok = String.valueOf(want).equals(String.valueOf(got));
        if (!ok) failures++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": want " + want + ", got " + got));
    }

    /** shown as wanted, the same values as before, and no number of the Japanese reported lost or changed by it */
    static void same(String ja, String ne, String want) {
        String shown = NeDigits.shown("ne", ne);
        eq(shown, want, ja);
        eq(Numbers.numbers(shown), Numbers.numbers(ne), "  values");
        eq(kinds(ja, shown), kinds(ja, ne), "  checks");
    }

    private static String kinds(String ja, String ne) {
        StringBuilder b = new StringBuilder();
        List<TranslationValidator.Issue> issues = TranslationValidator.validateJaToNe(ja, ne, Collections.emptyList());
        for (TranslationValidator.Issue i : issues) b.append(i.kind).append(' ');
        return b.toString();
    }

    public static void main(String[] a) throws IOException {
        // times
        same("17時に来てください。", "१७:०० बजे आउनुहोस्।", "17:00 बजे आउनुहोस्।");
        same("朝8時30分に測ります。", "बिहान ८:३० बजे नाप्छु।", "बिहान 8:30 बजे नाप्छु।");
        // doses and measured values
        same("この薬を1回2錠、1日3回飲みます。", "यो औषधि एक पटकमा २ चक्की, दिनमा ३ पटक खाने हो।", "यो औषधि एक पटकमा 2 चक्की, दिनमा 3 पटक खाने हो।");
        same("0.5mgを1錠です。", "०.५ mg को १ चक्की हो।", "0.5 mg को 1 चक्की हो।");
        same("血圧は128の76です。", "रक्तचाप १२८/७६ छ।", "रक्तचाप 128/76 छ।");
        same("熱は37.8度です。", "ज्वरो ३७.८ डिग्री छ।", "ज्वरो 37.8 डिग्री छ।");
        // dates
        same("12月27日です。", "डिसेम्बर २७ तारिख हो।", "डिसेम्बर 27 तारिख हो।");
        same("2026年4月10日から始めます。", "२०२६ अप्रिल १० देखि सुरु गर्छौं।", "2026 अप्रिल 10 देखि सुरु गर्छौं।");
        // phone numbers: the zero at the start and the hyphens stay
        same("電話番号は090-0000-1234です。", "फोन नम्बर ०९०-००००-१२३४ हो।", "फोन नम्बर 090-0000-1234 हो।");
        // amounts, groups by the Nepali comma, scale words
        same("10万5000円です。", "१,०५,००० येन हो।", "1,05,000 येन हो।");
        same("人口は50万人です。", "जनसंख्या ५ लाख छ।", "जनसंख्या 5 लाख छ।");
        // both kinds in one sentence, counting
        same("3階の12号室です。", "3 तलाको १२ नम्बर कोठा हो।", "3 तलाको 12 नम्बर कोठा हो।");
        eq(NeDigits.shown("ne", CountingNumbers.toNe("八、九十。")), "8, 9, 10।", "counting aloud");
        eq(NeDigits.shown("ne", "०१२३४५६७८९"), "0123456789", "every digit");
        // nothing else is touched
        eq(NeDigits.shown("ne", "ॐ डा. राम। १॥"), "ॐ डा. राम। 1॥", "the marks next to the digits in Unicode stay");
        eq(NeDigits.shown("ne", "17:00 बजे"), "17:00 बजे", "Arabic already");
        eq(NeDigits.shown("ja", "१७:००"), "१७:००", "another language stays as it is");
        eq(NeDigits.shown("ne", null), null, "no result");
        eq(NeDigits.shown("ne", ""), "", "empty");
        // the result is read back as said: a reply typed or copied from the screen
        eq(NeNumberNormalizer.forNeJa(NeDigits.shown("ne", "१७:०० बजे २ चक्की")), NeNumberNormalizer.forNeJa("१७:०० बजे २ चक्की"), "read back alike");
        System.setProperty("jane.neDigits", "false");
        eq(NeDigits.shown("ne", "१७:००"), "१७:००", "switched off");
        System.clearProperty("jane.neDigits");
        for (String file : a) {
            int rows = 0, changed = 0, wrong = 0;
            try (BufferedReader r = Files.newBufferedReader(Paths.get(file), StandardCharsets.UTF_8)) {
                for (String line; (line = r.readLine()) != null; rows++) {
                    String shown = NeDigits.shown("ne", line);
                    if (!shown.equals(line)) changed++;
                    if (shown.length() != line.length() || !Numbers.numbers(shown).equals(Numbers.numbers(line))) wrong++;
                }
            }
            eq(wrong, 0, file + ": the numbers of " + changed + " of " + rows + " lines rewritten, values");
        }
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
