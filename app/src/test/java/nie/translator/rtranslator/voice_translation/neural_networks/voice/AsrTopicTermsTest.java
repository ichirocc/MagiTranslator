package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.io.StringReader;
import java.util.Arrays;
import java.util.List;

/** magi.369: plain-Java checks of AsrTopicTerms (run by CI) */
public class AsrTopicTermsTest {
    private static int failed = 0;

    private static void eq(Object want, Object got, String what) {
        if (want == null ? got != null : !want.equals(got)) { failed++; System.out.println("FAIL " + what + ": " + got + " (want " + want + ")"); }
        else System.out.println("ok " + what);
    }

    public static void main(String[] a) throws Exception {
        String tsv = "#!jane ja-ne-terms\n# header comment\n# --- medical ---\n嚥下\tx\n服薬\tx\n# --- cooking with the residents (care homes) ---\n味噌汁\tx\n包丁\tx\n# --- 長野県の地名 (magi.251: 19 市) ---\n伊那\tx\n";
        List<AsrTopicTerms.Section> s = AsrTopicTerms.parse(new StringReader(tsv));
        eq(3, s.size(), "three sections");
        eq("medical", s.get(0).name, "section name");
        eq("長野県の地名 (magi.251", s.get(2).name, "name cut at the colon");
        eq(Arrays.asList("味噌汁", "包丁"), s.get(1).terms, "section terms");
        List<String> base = Arrays.asList("嚥下", "服薬", "味噌汁", "包丁", "伊那", "車椅子");
        eq(base, AsrTopicTerms.order(base, s, Arrays.asList("おはようございます")), "no topic heard: the dictionary's order");
        eq(Arrays.asList("味噌汁", "包丁", "嚥下", "服薬", "伊那", "車椅子"),
                AsrTopicTerms.order(base, s, Arrays.asList("今日は味噌汁を作ります")), "cooking heard: its terms first");
        eq("medical", AsrTopicTerms.topics(s, Arrays.asList("嚥下が心配", "服薬の時間", "伊那から来た")).get(0).name, "the topic with more terms said first");
        List<String> small = Arrays.asList("車椅子", "嚥下");
        eq(Arrays.asList("嚥下", "車椅子"), AsrTopicTerms.order(small, s, Arrays.asList("嚥下")), "only terms the dictionary has");
        eq(base.size(), AsrTopicTerms.order(base, s, Arrays.asList("包丁と伊那")).size(), "nothing added or lost");
        // the table (magi.377): topic terms first, then the rest, both in the dictionary's order; nothing cut
        eq(base, AsrTopicTerms.table(base, s, Arrays.asList("おはよう")), "no topic: the dictionary as it is");
        eq(Arrays.asList("味噌汁", "包丁", "伊那", "嚥下", "服薬", "車椅子"), AsrTopicTerms.table(base, s, Arrays.asList("包丁と伊那")), "topics heard: their terms first");
        eq(AsrTopicTerms.table(base, s, Arrays.asList("包丁")), AsrTopicTerms.table(base, s, Arrays.asList("味噌汁")), "same topic, same list (no rebuild)");
        eq(base.size(), AsrTopicTerms.table(base, s, Arrays.asList("包丁と伊那と嚥下")).size(), "nothing cut");
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
    }
}
