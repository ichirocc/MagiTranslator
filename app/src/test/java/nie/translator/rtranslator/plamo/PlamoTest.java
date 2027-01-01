package nie.translator.rtranslator.plamo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import nie.translator.rtranslator.downloader.ModelSources;
import nie.translator.rtranslator.jane.Glossary;
import nie.translator.rtranslator.jane.JaNeTranslator;
import nie.translator.rtranslator.jane.PhraseBook;
import nie.translator.rtranslator.jane.PlamoPrompt;
import nie.translator.rtranslator.jane.PlamoTranslator;
import nie.translator.rtranslator.jane.TextCompletion;

/**
 * PLaMo path without the model (a scripted TextCompletion): PFML3 prompts, glossary terms, conversation
 * history, phrase book, review fallback, model files and license. Run: java nie.translator.rtranslator.plamo.PlamoTest
 */
public class PlamoTest {
    static int failures = 0;

    static void check(boolean ok, String what) {
        if (ok) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    /** returns scripted outputs in order and records the prompts and slots */
    static final class Fake implements TextCompletion {
        final List<String> outputs = new ArrayList<>(), prompts = new ArrayList<>();
        final List<Integer> slots = new ArrayList<>();
        int unread = -1;   //what the cache lacks of the conversation, as the engine would say
        int retryUnread = 0;   //what the retry slot lacks of the turn before the sentence
        @Override public int unread(int slot, String prefix) { return slot == PlamoTranslator.SLOT_RETRY ? retryUnread : unread; }
        Fake(String... out) { outputs.addAll(Arrays.asList(out)); }
        @Override public String complete(String prompt, int maxTokens, String... stops) { return complete(-1, prompt, maxTokens, stops); }
        @Override public String complete(int slot, String prompt, int maxTokens, String... stops) {
            prompts.add(prompt);
            slots.add(slot);
            check(Arrays.asList(stops).contains("<|plamo:tag|>"), "stops at the next PFML3 element");
            return outputs.isEmpty() ? "" : outputs.remove(0);
        }
    }

    /** a pasted text of several lines (device 12-30 00:05): line breaks, list marks and ``` stay, the model reads the sentences only */
    static void severalLines() throws Exception {
        Fake f = new Fake("सात बजेअघि खाइसक्नुपर्छ।", "यो औषधि चाहियो।");
        PlamoTranslator pt = new PlamoTranslator(f, new Glossary());
        List<String> drafts = new ArrayList<>();
        pt.setDraftListener(drafts::add);
        String in = "\n\n**5**　では、7時前に食べ終えます。\n```\nए सात बजे\n```\n- この薬がほしいです。\n";
        JaNeTranslator.Result r = pt.translate(in, "ja", "ne");
        check(r.text.equals("\n\n**5**　सात बजेअघि खाइसक्नुपर्छ।\n```\nए सात बजे\n```\n- यो औषधि चाहियो।\n"), "lines kept: " + r.text.replace("\n", "|"));
        check(f.prompts.size() == 2, "two model calls for two sentences: " + f.prompts.size());
        check(f.prompts.stream().noneMatch(x -> x.contains("**") || x.contains("```") || x.contains("ए सात")), "no mark or Nepali line read by the model");
        check(pt.historySize() <= 1, "one text is at most one turn: " + pt.historySize());

        f = new Fake("क।", "ख।", "ग।");
        r = new PlamoTranslator(f, new Glossary()).translate("5、6人が来ました。\n3.5度です。\n**38**度です。", "ja", "ne");
        check(f.prompts.size() == 3 && f.prompts.get(0).contains("6人が来ました") && f.prompts.get(1).contains("3.5度") && f.prompts.get(2).contains("**38**度"),
                "a number of the sentence is no list mark: " + f.prompts);

        f = new Fake("क।");
        new PlamoTranslator(f, new Glossary()).translate("朝食の前に、\nこの薬を飲みます。", "ja", "ne");
        check(f.prompts.size() == 1 && f.prompts.get(0).contains("前") && f.prompts.get(0).contains("この薬を飲みます。"), "a sentence broken over two lines is read whole");

        f = new Fake("薬があります。", "7時です。");
        r = new PlamoTranslator(f, new Glossary()).translate("औषधि छ।\n१. सात बजे हो।", "ne", "ja");
        check(r.text.equals("薬があります。\n१. 7時です。"), "ne -> ja lines: " + r.text);
        check(nie.translator.rtranslator.jane.JaTone.fit("औषधि छ है।\nसात बजे हो।", "ne", "薬があります。\n7時です。").contains("\n"), "the tone keeps the line break");

        f = new Fake("क।", "");
        r = new PlamoTranslator(f, new Glossary()).translate("薬を飲みます。\n水を飲みます。", "ja", "ne");
        check(r.text.isEmpty(), "a line the model left empty is not dropped silently: " + r.text);

        String one = "薬を飲みました。水も飲みました。それからご飯を食べて、少し休んで、あとで外へ散歩に行ってから帰りました。```";
        f = new Fake("क।", "ख।", "ग।");
        r = new PlamoTranslator(f, new Glossary()).translate(one, "ja", "ne");
        check(f.prompts.size() == 3 && f.prompts.stream().noneMatch(x -> x.contains("```")), "``` after the last sentence is not sent to the model: " + f.prompts.size() + " " + r.text);
    }

    public static void main(String[] args) throws Exception {
        // ---- the threads of a translation ----
        check(PlamoEngine.defaultThreads(6) == 6 && PlamoEngine.defaultThreads(8) == 6 && PlamoEngine.defaultThreads(3) == 3 && PlamoEngine.defaultThreads(1) == 1, "6 threads, fewer on fewer cores");
        check(PlamoEngine.cap(6, false) == 6 && PlamoEngine.cap(6, true) == 4 && PlamoEngine.cap(3, true) == 3 && PlamoEngine.cap(0, false) == 4 && PlamoEngine.cap(0, true) == 4,
                "6 only on a cool phone whose heat is watched and while the noise reduction rests");
        check(PlamoEngine.threadsBeside(4, 6, false) == 4 && PlamoEngine.threadsBeside(6, 6, false) == 4, "beside a recognition: 4 of 6 cores, as before, not 2");
        check(PlamoEngine.threadsBeside(4, 6, true) == 3 && PlamoEngine.threadsBeside(6, 6, true) == 3, "with half the cores each: 3, as before");
        check(PlamoEngine.threadsBeside(4, 3, false) == 2 && PlamoEngine.threadsBeside(1, 1, false) == 1, "never more than its own count");

        // ---- PFML3: the model card's glossary example, byte for byte ----
        Glossary card = new Glossary();
        card.put("管理画面", "dashboard");
        card.put("プロジェクト", "project");
        List<Glossary.Term> t = card.termsJaNe("プロジェクトの管理画面を開いてください。", null, 24);
        String p = PlamoPrompt.build("ja", "en", "プロジェクトの管理画面を開いてください。", Collections.emptyList(), t, false);
        check(p.equals("<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>glossary"
                + "<|plamo:index|>プロジェクト<|plamo:item|>project<|plamo:index|>管理画面<|plamo:item|>dashboard"
                + "<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>プロジェクトの管理画面を開いてください。"
                + "<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>en<|plamo:msg|>"), "glossary prompt as on the model card: " + p);

        // history before the glossary, glossary right before the input; polite only for Japanese output
        List<PlamoPrompt.Turn> h = Collections.singletonList(new PlamoPrompt.Turn("नमस्ते", "こんにちは"));
        String q = PlamoPrompt.build("ne", "ja", "धन्यवाद", h, Collections.emptyList(), true);
        check(q.equals("<|plamo:tag|>dataset<|plamo:msg|>translation"
                + "<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>नमस्ते"
                + "<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>こんにちは"
                + "<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>धन्यवाद"
                + "<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ja<|plamo:key|>form<|plamo:val|>polite<|plamo:msg|>"), "history + polite: " + q);
        check(!PlamoPrompt.build("ja", "ne", "はい", null, null, true).contains("form"), "polite style only for Japanese output");
        // the warm-up prefix (PlamoTranslator.warmUp) is the start of every prompt with that conversation, ending
        // before a special token (so it tokenizes as the start of the full prompt)
        String pre = PlamoPrompt.prefix("ne", "ja", h);
        check(q.startsWith(pre) && q.substring(pre.length()).startsWith("<|plamo:tag|>"), "warm-up prefix: " + pre);
        check(PlamoPrompt.build("ja", "ne", "はい", Collections.singletonList(new PlamoPrompt.Turn("こんにちは", "नमस्ते")), null, false)
                .startsWith(PlamoPrompt.prefix("ja", "ne", Collections.singletonList(new PlamoPrompt.Turn("こんにちは", "नमस्ते")))), "warm-up prefix ja->ne");
        check(PlamoPrompt.clean("a<|plamo:tag|>output<|plamo:msg|>b").equals("aoutputb"), "control markers removed from user text");

        // ---- glossary terms ----
        Glossary g = Glossary.withDefaults();
        g.put("車椅子", "ह्वीलचियर");
        g.put("椅子", "कुर्सी");
        g.putUser("移乗", "स्थानान्तरण");
        List<Glossary.Term> wc = g.termsJaNe("田中さんをベッドから車椅子に移乗します", null, 24);
        check(wc.size() == 2 && wc.get(0).source.equals("車椅子") && wc.get(1).source.equals("移乗"), "longest match, source order, no 椅子 inside 車椅子: " + wc);
        check(wc.get(0).required && !wc.get(1).required, "glossary terms required, user terms preferred");
        check(g.termsJaNe("日本語を勉強します", null, 24).toString().equals("[日本語=जापानी भाषा]"), "日本語 is one term, 日本 is not added: " + g.termsJaNe("日本語を勉強します", null, 24));
        Glossary many = new Glossary();
        for (int i = 0; i < 30; i++) many.putUser("語" + (char) ('ア' + i), "x" + i);
        many.put("東京", "टोकियो");
        StringBuilder src = new StringBuilder();
        for (int i = 0; i < 30; i++) src.append("語").append((char) ('ア' + i)).append("、");
        src.append("東京");
        List<Glossary.Term> lim = many.termsJaNe(src.toString(), null, 24);
        check(lim.size() == 24 && lim.get(lim.size() - 1).source.equals("東京"), "limit keeps required terms (東京 is last in the text)");
        List<Glossary.Term> ne = g.termsNeJa("म काठमाडौंमा बस्छु र नेपाली बोल्छु", 24);
        check(ne.toString().equals("[काठमाडौं=カトマンズ]"), "Nepali term with case marker, demonym नेपाली not reversed: " + ne);
        check(g.termsNeJa("काठमाडौँमा", 24).size() == 1, "ँ / ं spellings are the same term");
        check(g.termsNeJa("नेपालीहरू", 24).isEmpty(), "नेपाल not inside नेपाली");

        // ---- translator: phrase book, slots, history, review ----
        PhraseBook book = new PhraseBook();
        book.add("ありがとうございます。", "धन्यवाद।", false);
        Fake f = new Fake("तानाका जीलाई बेडबाट ह्वीलचियरमा सार्नेछु।", "車椅子に移ります。", "म ठीक छु।");
        PlamoTranslator tr = new PlamoTranslator(f, g);
        tr.setPhraseBook(book);
        JaNeTranslator.Result r0 = tr.translate("ありがとうございます", "ja", "ne");
        check(r0.text.equals("धन्यवाद।") && f.prompts.isEmpty(), "phrase book hit needs no model call");
        JaNeTranslator.Result r1 = tr.translate("田中さんをベッドから車椅子に移動します。", "ja", "ne");
        check(r1.text.equals("तानाका जीलाई बेडबाट ह्वीलचियरमा सार्नेछु।") && !r1.needsReview(), "ja->ne through the model: " + r1.text);
        check(f.slots.get(0) == 0 && f.prompts.get(0).contains("<|plamo:index|>車椅子<|plamo:item|>ह्वीलचियर"), "slot 0, glossary term in the prompt");
        check(f.prompts.get(0).contains("<|plamo:msg|>ありがとうございます<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>धन्यवाद।"), "the phrase-book turn is history (normalised source)");
        JaNeTranslator.Result r2 = tr.translate("ह्वीलचियरमा सर्छु।", "ne", "ja");
        check(r2.text.equals("車椅子に移ります。"), "ne->ja: " + r2.text);
        String p2 = f.prompts.get(1);
        check(f.slots.get(1) == 1 && p2.contains("<|plamo:val|>ne<|plamo:msg|>तानाका जीलाई बेडबाट ह्वीलचियरमा सार्नेछु।<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>田中さんをベッドから車椅子に移動します。"),
                "slot 1, the earlier ja->ne turn is history in the ne->ja direction");
        check(p2.contains("<|plamo:index|>ह्वीलचियर<|plamo:item|>車椅子"), "reverse glossary in ne->ja");
        check(tr.historySize() == 3, "three turns remembered");

        // a line of a photo: no conversation in its prompt, nothing of it in the conversation, the question still open
        {
            Fake fa = new Fake("म पानी पिउँछु।", "手伝いましょうか？", "ढोका बन्द छ।", "पर्दैन।");
            PlamoTranslator ta = new PlamoTranslator(fa, Glossary.withDefaults());
            ta.translate("私は水を飲みます。", "ja", "ne");
            ta.translate("सहयोग गरौँ?", "ne", "ja");
            int turns = ta.historySize();
            ta.apartNext();
            ta.translate("ドアは閉まっています。", "ja", "ne");
            String photo = fa.prompts.get(fa.prompts.size() - 1);
            check(!photo.contains("水を飲みます") && photo.contains("ドアは閉まっています") && ta.historySize() == turns, "a photo's line is translated apart from the conversation");
            ta.translate("大丈夫です", "ja", "ne");
            String after = fa.prompts.get(fa.prompts.size() - 1);
            check(after.contains("水を飲みます") && !after.contains("ドアは閉まっています") && after.contains("必要ありません"), "the conversation goes on as before the photo: " + after);
        }

        // the question just asked: a phrase-book hit uses it up (ja->ne) and sets it (ne->ja), like the model path
        {
            PhraseBook qb = new PhraseBook();
            qb.add("ありがとうございます。", "धन्यवाद।", false);
            qb.add("手伝いましょうか？", "म सहयोग गरूँ?", false);
            Fake fq = new Fake("手伝いましょうか？", "ठिक छ।", "ठिक छ।", "ठिक छ।");
            PlamoTranslator tq = new PlamoTranslator(fq, Glossary.withDefaults());
            tq.setPhraseBook(qb);
            tq.translate("सहयोग गरौँ?", "ne", "ja");                 // the model: a question (an offer)
            tq.translate("ありがとうございます", "ja", "ne");          // a phrase-book hit answers it
            tq.translate("大丈夫です", "ja", "ne");                    // no longer an answer to the offer
            String last = fq.prompts.get(fq.prompts.size() - 1);
            check(!last.contains("必要ありません"), "a phrase-book hit uses up the question: a later 大丈夫です is not read against it");
            tq.clearConversation();
            tq.translate("म सहयोग गरूँ?", "ne", "ja");               // a phrase-book hit that is a question
            tq.translate("大丈夫です", "ja", "ne");
            last = fq.prompts.get(fq.prompts.size() - 1);
            check(last.contains("大丈夫です、必要ありません。"), "a question from the phrase book is the question a short answer is read against");
        }

        // 元気です。あなたは？: the model translates the rest alone, "and you?" is written after its answer
        Fake fy = new Fake("म ठीक छु।", "ए।");
        PlamoTranslator ty = new PlamoTranslator(fy, Glossary.withDefaults());
        JaNeTranslator.Result ry = ty.translate("元気です。あなたは？", "ja", "ne");
        check(ry.text.equals("म ठीक छु। तपाईं नि?") && !fy.prompts.get(0).contains("あなたは"), "the question back at the end: " + ry.text);
        ty.translate("昨日は雨でした。", "ja", "ne");
        check(fy.prompts.get(1).contains("元気です。あなたは？") && fy.prompts.get(1).contains("म ठीक छु। तपाईं नि?"), "the history keeps what was said, and the whole answer");

        // magi.506: two of a medicine came out as two days: once more with the count as a figure, kept when it is right
        {
            Fake fp = new Fake("この薬を２日分ください。", "この薬を2錠服用してください。");
            JaNeTranslator.Result rp = new PlamoTranslator(fp, Glossary.withDefaults()).translate("यो औषधि दुईवटा दिनुहोस्।", "ne", "ja");
            check(rp.text.equals("この薬を2錠服用してください。") && !rp.needsReview(), "two tablets, not two days: " + rp.text);
            check(fp.prompts.get(fp.prompts.size() - 1).contains("औषधि 2 वटा दिनुहोस्"), "the count as a figure in the last try only: " + fp.prompts.size());
            Fake fr = new Fake("この薬を2錠服用してください。");
            new PlamoTranslator(fr, Glossary.withDefaults()).translate("यो औषधि दुईवटा दिनुहोस्।", "ne", "ja");
            check(fr.prompts.size() == 1 && fr.prompts.get(0).contains("दुईवटा"), "a right translation is left alone");
            Fake fw = new Fake("これを２日ください。", "これを２日ください。");
            check(new PlamoTranslator(fw, Glossary.withDefaults()).translate("यो दुईवटा दिनुहोस्।", "ne", "ja").needsReview(), "still days: marked for review");
            // magi.514: no name of the thing: "thing" in the last try only, and out of the Japanese again
            Fake fn = new Fake("これを２日ください。", "この品物を2個ください。");
            JaNeTranslator.Result rn = new PlamoTranslator(fn, Glossary.withDefaults()).translate("यो दुईवटा दिनुहोस्।", "ne", "ja");
            check(!rn.text.contains("品物") && !rn.text.contains("日") && !rn.needsReview() && fn.prompts.get(fn.prompts.size() - 1).contains("2 वटा सामान"), "two of these, not two days: " + rn.text + " after " + fn.prompts.size());
        }

        // a translation with a hard problem is retried without history and is not remembered
        Fake bad = new Fake("हो।", "म ३ बजे आउँछु।", "म ३ बजे आउँछु।");   // 2時 -> 3, with and without history
        PlamoTranslator tb = new PlamoTranslator(bad, Glossary.withDefaults());
        tb.translate("はい。", "ja", "ne");
        int before = tb.historySize();
        check(before == 1, "first turn remembered");
        JaNeTranslator.Result rb = tb.translate("2時に来ます。", "ja", "ne");
        check(rb.needsReview(), "wrong number is marked for review");
        check(bad.prompts.size() == 3 && bad.prompts.get(1).contains("हो।") && !bad.prompts.get(2).contains("हो।"), "retried once without history");
        check(bad.slots.get(1) == 0 && bad.slots.get(2) == 2, "the retry has its own slot (the history cache stays): " + bad.slots);
        check(tb.historySize() == before, "a translation marked for review is not remembered");

        // history grows to max, then is cut back to keep (so most prompts extend the previous one)
        Fake echo = new Fake();
        PlamoTranslator th = new PlamoTranslator(echo, Glossary.withDefaults());
        th.setHistory(2, 4);
        for (int i = 0; i < 5; i++) { echo.outputs.add("वाक्य " + (i + 1) + "।"); th.translate("文" + (i + 1) + "です。", "ja", "ne"); }
        check(th.historySize() == 2, "history cut back to 2 after exceeding 4: " + th.historySize());
        check(echo.prompts.get(3).startsWith(echo.prompts.get(2).substring(0, echo.prompts.get(2).indexOf("<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>文3"))),
                "between cuts each prompt starts with the previous history");
        th.clearConversation();
        check(th.historySize() == 0, "clearConversation forgets the history");

        // magi.379 (desk check of magi.363): the short history (plamoShortHistory) turned on mid-conversation is cut at
        // once by its 200 characters too, not only by its 2 turns; turned off again, nothing is cut
        {
            Fake sh = new Fake();
            PlamoTranslator ts = new PlamoTranslator(sh, Glossary.withDefaults());
            String[] shJa = {"今日はとても良い天気なので、午後から家族と一緒に近くの公園まで散歩に行こうと思っています。",
                    "公園の池には大きな鯉がたくさん泳いでいて、子どもたちはそれを見るのをいつも楽しみにしています。"};
            String[] shNe = {"आज मौसम धेरै राम्रो छ, त्यसैले दिउँसो परिवारसँग नजिकैको पार्कसम्म हिँड्न जाने सोच्दैछु।",
                    "पार्कको पोखरीमा धेरै ठूला माछाहरू पौडिरहेका हुन्छन्, र केटाकेटीहरू सधैं तिनलाई हेर्न रमाउँछन्।"};
            for (int i = 0; i < 2; i++) { sh.outputs.add(shNe[i]); ts.translate(shJa[i], "ja", "ne"); }
            check(ts.historySize() == 2, "two long turns remembered (" + (shJa[0].length() + shNe[0].length() + shJa[1].length() + shNe[1].length()) + " chars): " + ts.historySize());
            ts.setShortHistory(false);
            check(ts.historySize() == 2, "short history off (unchanged): nothing cut");
            ts.setShortHistory(true);
            check(ts.historySize() == 1, "short history turned on with 2 turns over 200 characters: cut to the last turn at once: " + ts.historySize());
            ts.setShortHistory(false);
            check(ts.historySize() == 1, "turned off again: nothing more cut");
        }

        // warm-up reads only the turn the cache does not hold yet (device magi.50: it read the whole history again
        // after every translation, 2.3 s of CPU by the fifth turn)
        Fake warm = new Fake();
        PlamoTranslator tw = new PlamoTranslator(warm, Glossary.withDefaults());
        tw.setHistory(8, 16);
        int[] warmCalls = new int[5];
        for (int i = 0; i < 5; i++) {
            warm.outputs.add("वाक्य " + (i + 1) + "।");
            tw.translate("文" + (i + 1) + "です。", "ja", "ne");
            int n = warm.prompts.size();
            tw.warmUp();
            warmCalls[i] = warm.prompts.size() - n;
            if (warmCalls[i] > 0) {
                String last = warm.prompts.get(warm.prompts.size() - 1);
                check(last.contains("文" + (i + 1) + "です。") && warm.prompts.get(warm.prompts.size() - 2).startsWith(last.substring(0, last.lastIndexOf("<|plamo:tag|>input"))),
                        "warm-up reads the newest turn after the cached ones");
            }
        }
        check(java.util.Arrays.equals(warmCalls, new int[]{1, 1, 1, 1, 1}), "one warm-up step per translation: " + java.util.Arrays.toString(warmCalls));
        int n0 = warm.prompts.size();
        tw.warmUp();
        check(warm.prompts.size() == n0, "nothing left to warm up");
        // device magi.581: sentences that skip the conversation as busy, one after another: the direction is no
        // longer warmed (nothing would use it) until a translation uses the conversation again
        check(tw.warmSkips() == null, "every translation used the conversation: all warmed");
        int[] busyCalls = new int[4];
        for (int i = 0; i < 3; i++) {
            warm.outputs.add("व्यस्त " + (i + 1) + "।");
            tw.noHistoryNext();
            tw.translate("忙しい文" + (i + 1) + "です。", "ja", "ne");
            int n = warm.prompts.size();
            tw.warmUp();
            busyCalls[i] = warm.prompts.size() - n;
        }
        check(busyCalls[0] == 1 && busyCalls[1] == 0 && busyCalls[2] == 0, "after 2 translations without the conversation its warm-up stops: " + java.util.Arrays.toString(busyCalls));
        check("ja-ne unused=3".equals(tw.warmSkips()), "the log names the direction and the count: " + tw.warmSkips());
        warm.outputs.add("फेरि।");
        tw.translate("また使います。", "ja", "ne");
        int nb = warm.prompts.size();
        tw.warmUp();
        check(warm.prompts.size() > nb && tw.warmSkips() == null, "one translation with the conversation: warmed again, the turns missed too (" + (warm.prompts.size() - nb) + " steps)");
        // setting plamoColdNoHistory: the first sentence after the busy ones does not read the conversation while someone
        // waits; it is read ahead after it, and the sentence after that uses it
        tw.setColdNoHistory(true);
        for (int i = 0; i < 2; i++) {
            warm.outputs.add("व्यस्त " + (i + 7) + "।");
            tw.noHistoryNext();
            tw.translate("混んだ文" + (i + 7) + "です。", "ja", "ne");
        }
        warm.outputs.add("ठण्डा।");
        tw.translate("短い文です。", "ja", "ne");
        String coldPrompt = warm.prompts.get(warm.prompts.size() - 1);
        check(!coldPrompt.contains("混んだ文7") && coldPrompt.contains("混んだ文8"), "after busy sentences the next one leaves the conversation out but the turn before it");
        int nc = warm.prompts.size();
        tw.warmUp();
        check(warm.prompts.size() > nc && tw.warmSkips() == null, "and it is read ahead again");
        warm.outputs.add("न्यानो।");
        tw.translate("次の文です。", "ja", "ne");
        check(warm.prompts.get(warm.prompts.size() - 1).contains("短い文です。"), "the one after uses the conversation");
        check(tw.historyUnread == -1 && !tw.restsWhenHot(), "an engine that cannot say what its cache holds: never rested, nothing to log");
        // the engine says how much of the conversation is not read yet: over the limit it is left out whatever the reason
        // (no idle time, the conversation cut, a hot phone), at the limit it is used
        warm.unread = PlamoTranslator.UNREAD_MAX;
        warm.outputs.add("अलि।");
        tw.translate("少しだけ残っている文です。", "ja", "ne");
        check(warm.prompts.get(warm.prompts.size() - 1).contains("短い文です。") && tw.historyUnread == -1, "a turn or two not read yet: the conversation is used");
        check(tw.restsWhenHot(), "its reading ahead may rest on a hot phone");
        warm.unread = PlamoTranslator.UNREAD_MAX + 1;
        warm.outputs.add("धेरै।");
        tw.translate("たくさん残っているときの文です。", "ja", "ne");
        String p65 = warm.prompts.get(warm.prompts.size() - 1);
        check(p65.contains("少しだけ残っている") && !p65.contains("短い文です。") && warm.slots.get(warm.slots.size() - 1) == PlamoTranslator.SLOT_RETRY && tw.historyUnread == PlamoTranslator.UNREAD_MAX + 1,
                "more not read yet: translated with the turn before it only, the conversation's slot kept, the count for the log");
        // the retry slot would read more of the turn before it than the conversation's slot lacks: the conversation is used
        warm.retryUnread = PlamoTranslator.UNREAD_MAX + 2;
        warm.outputs.add("सस्तो।");
        tw.translate("前の文を読むほうが高いときの文です。", "ja", "ne");
        String pCheap = warm.prompts.get(warm.prompts.size() - 1);
        check(pCheap.contains("少しだけ残っている") && warm.slots.get(warm.slots.size() - 1) == PlamoTranslator.SLOT_JA_NE && tw.historyUnread == -1,
                "the retry slot would read more: the conversation's slot with the conversation");
        warm.retryUnread = 0;
        warm.outputs.add("लामो।");
        tw.translate("とても長い文なので、前の文は付けません。車椅子のブレーキをかけてから、ゆっくり立ち上がるのを手伝ってください。", "ja", "ne");
        check(!warm.prompts.get(warm.prompts.size() - 1).contains("たくさん残っているとき"), "a long one goes without any turn");
        tw.setColdNoHistory(false);
        warm.outputs.add("पहिलेजस्तै।");
        tw.translate("設定を切ったときの文です。", "ja", "ne");
        check(warm.prompts.get(warm.prompts.size() - 1).contains("少しだけ残っている") && !tw.restsWhenHot(), "switched off: the conversation is read however much is missing, as before");
        // a direction nobody speaks any more is not read ahead (it was, after every sentence of the other one)
        warm.unread = 0;
        for (boolean on : new boolean[]{false, true}) {
            tw.clearConversation();
            tw.setColdNoHistory(on);
            warm.outputs.add("はい。");
            tw.translate("हजुर, ठिक छ है।", "ne", "ja");
            int[] neReads = new int[6];
            for (int i = 0; i < 6; i++) {
                warm.outputs.add("क्रम " + "कखगघङच".charAt(i) + "।");
                tw.translate("続けて話す" + "あいうえおか".charAt(i) + "の文です。", "ja", "ne");
                int from = warm.slots.size();
                tw.warmUp();
                for (int s : warm.slots.subList(from, warm.slots.size())) if (s == PlamoTranslator.SLOT_NE_JA) neReads[i]++;
            }
            int late = neReads[3] + neReads[4] + neReads[5];
            check(neReads[0] > 0 && (on ? late == 0 : late > 0), "only Japanese for " + PlamoTranslator.OTHER_WAY_MAX + " sentences, setting " + on + ": reads into the other slot " + java.util.Arrays.toString(neReads));
        }
        tw.clearConversation();

        // ---- model files and license ----
        File dir = Files.createTempDirectory("plamo").toFile();
        check(PlamoModels.usable(dir) == null, "nothing installed: not usable");
        File small = PlamoModels.file(dir, PlamoModels.Variant.SMALL);
        check(small.getParentFile().mkdirs(), "model dir");
        try (RandomAccessFile raf = new RandomAccessFile(small, "rw")) { raf.setLength(PlamoModels.Variant.SMALL.sizeBytes); }
        check(PlamoModels.isInstalled(dir, PlamoModels.Variant.SMALL), "installed by size");
        check(PlamoModels.usable(dir) == null, "license not accepted: not usable");
        PlamoModels.acceptLicense(dir);
        check(PlamoModels.isLicenseAccepted(dir) && small.equals(PlamoModels.usable(dir)), "accepted: usable");
        PlamoModels.choose(dir, PlamoModels.Variant.LARGE);
        check(small.equals(PlamoModels.usable(dir)), "chosen variant missing: the installed one is used");
        check(small.equals(PlamoModels.usable(dir, true)), "typed text without the 2B installed: the 0.8B");
        PlamoModels.choose(dir, PlamoModels.Variant.SMALL);
        File large = PlamoModels.file(dir, PlamoModels.Variant.LARGE);
        try (RandomAccessFile raf = new RandomAccessFile(large, "rw")) { raf.setLength(PlamoModels.Variant.LARGE.sizeBytes); }
        check(small.equals(PlamoModels.usable(dir, false)) && large.equals(PlamoModels.usable(dir, true)), "speech: chosen 0.8B, typed text: the 2B");
        check(!PlamoModels.tellUnfit(dir, large) && PlamoModels.tellUnfit(dir, small), "an adapter that does not fit: told for 0.8B, not for 2B beside it");
        check(large.delete(), "2B removed");
        try (FileOutputStream o = new FileOutputStream(new File(PlamoModels.dir(dir), PlamoModels.ACCEPTED_FILE))) { o.write("2025-01-01".getBytes()); }
        check(!PlamoModels.isLicenseAccepted(dir), "acceptance of an older license text does not count");
        PlamoModels.revokeLicense(dir);
        check(PlamoModels.usable(dir) == null, "revoked: not usable");
        check(small.delete(), "cleanup");
        check(PlamoModels.tellUnfit(dir, large), "told for 2B when it is the only one");

        // personal adapter import: GGUF only, atomic, removable
        check(PlamoModels.adapter(dir) == null, "no adapter at first");
        byte[] fake = new byte[1000];
        fake[0] = 'G'; fake[1] = 'G'; fake[2] = 'U'; fake[3] = 'F';
        check(PlamoModels.importAdapter(new java.io.ByteArrayInputStream(fake), dir) == 1000 && PlamoModels.adapter(dir) != null, "GGUF adapter imported");
        boolean refused = false;
        try { PlamoModels.importAdapter(new java.io.ByteArrayInputStream("#!jane phrases\n".getBytes()), dir); } catch (java.io.IOException e) { refused = true; }
        check(refused && PlamoModels.adapter(dir).length() == 1000, "a dictionary file is not an adapter, the old adapter is kept");
        java.io.BufferedInputStream peek = new java.io.BufferedInputStream(new java.io.ByteArrayInputStream("#!jane phrases".getBytes()));
        check(!PlamoModels.looksLikeGguf(peek) && peek.read() == '#', "peeking does not consume the stream");
        PlamoModels.deleteAdapter(dir);
        check(PlamoModels.adapter(dir) == null, "adapter deleted");

        // pinned publisher download, not mirrored
        for (PlamoModels.Variant v : PlamoModels.Variant.values()) {
            String url = ModelSources.directUrl(v.fileName);
            check(url != null && url.startsWith("https://huggingface.co/pfnet/") && url.matches(".*/resolve/[0-9a-f]{40}/.*") && url.endsWith("/" + v.fileName), "pinned Hugging Face revision: " + v);
            check(ModelSources.expectedSha256(v.fileName) != null && ModelSources.expectedSha256(v.fileName).matches("[0-9a-f]{64}"), "SHA-256 pinned: " + v);
            check(!ModelSources.expectedHashes().containsKey(v.fileName), "not in the mirrored list (models.tsv): " + v);
        }

        // ---- drafts: the text as the model writes it, during the first model call only ----
        final class Streaming implements TextCompletion {
            final List<String> outputs = new ArrayList<>(Arrays.asList(
                    "दुई बजे आउँछु।",          // first call (no history yet): fine
                    "तीन बजे आउँछु।",          // next translation, with history: number lost -> retried
                    "दुई बजे आउँछु।",          // the retry without history
                    "हो।"));                    // a translation without a draft listener
            @Override public String complete(String prompt, int maxTokens, String... stops) { throw new AssertionError(); }
            @Override public String complete(int slot, String prompt, int maxTokens, java.util.function.Consumer<String> draft, String... stops) {
                String out = outputs.remove(0);
                if (draft != null) for (int k = 1; k <= out.length(); k++) draft.accept(out.substring(0, k));
                return out;
            }
            @Override public String complete(int slot, String prompt, int maxTokens, String... stops) {
                return complete(slot, prompt, maxTokens, (java.util.function.Consumer<String>) null, stops);
            }
        }
        PlamoTranslator ts = new PlamoTranslator(new Streaming(), Glossary.withDefaults());
        List<String> drafts = new ArrayList<>();
        ts.setDraftListener(drafts::add);
        JaNeTranslator.Result rs = ts.translate("2時に来ます。", "ja", "ne");
        check(!drafts.isEmpty() && drafts.get(drafts.size() - 1).equals("दुई बजे आउँछु।") && drafts.get(0).length() == 1, "drafts grow to the model text: " + drafts.size());
        check(rs.text.equals("दुई बजे आउँछु।"), "result unchanged by drafts");
        drafts.clear();
        JaNeTranslator.Result rs2 = ts.translate("2時に来ます。", "ja", "ne");
        check(drafts.size() == "तीन बजे आउँछु।".length() && drafts.get(drafts.size() - 1).equals("तीन बजे आउँछु।"),
                "drafts of the first call only, not of the retry: " + drafts.size());
        check(rs2.text.equals("दुई बजे आउँछु।"), "the checked result replaces the draft (retry kept the number)");
        ts.setDraftListener(null);
        drafts.clear();
        ts.translate("はい。", "ja", "ne");
        check(drafts.isEmpty(), "no listener, no drafts");

        // ---- magi.414: a long turn going sentence by sentence keeps the sentences already written in the draft ----
        final class Scripted implements TextCompletion {
            final List<String> outputs;
            Scripted(String... o) { outputs = new ArrayList<>(Arrays.asList(o)); }
            @Override public String complete(String prompt, int maxTokens, String... stops) { throw new AssertionError(); }
            @Override public String complete(int slot, String prompt, int maxTokens, java.util.function.Consumer<String> draft, String... stops) {
                String out = outputs.isEmpty() ? "अन्त।" : outputs.remove(0);
                if (draft != null) for (int k = 1; k <= out.length(); k++) draft.accept(out.substring(0, k));
                return out;
            }
            @Override public String complete(int slot, String prompt, int maxTokens, String... stops) {
                return complete(slot, prompt, maxTokens, (java.util.function.Consumer<String>) null, stops);
            }
        }
        String turn414 = "今日は朝から利用者さんの体調を確認しました。昼ご飯のあとで一緒に散歩に行きました。夕方には家族の方が面会に来られます。";
        PlamoTranslator tl = new PlamoTranslator(new Scripted("एक।", "दुई।", "तीन।"), Glossary.withDefaults());
        List<String> ld = new ArrayList<>();
        tl.setDraftListener(ld::add);
        tl.translate(turn414, "ja", "ne");
        check(ld.contains("एक।") && ld.contains("एक। दुई।") && ld.contains("एक। दुई। तीन।"), "the draft keeps the earlier sentences: " + ld.size() + " drafts");
        int shrink = 0;
        for (int k = 1; k < ld.size() && ld.get(k).startsWith("एक। "); k++) if (ld.get(k).length() < ld.get(k - 1).length()) shrink++;
        check(shrink == 0, "the draft only grows while the sentences are written");
        // a sentence left empty: by-sentence is given up and the whole turn is drawn without the old sentences in front
        PlamoTranslator te = new PlamoTranslator(new Scripted("एक।", "", "पूरा अनुवाद भयो।"), Glossary.withDefaults());
        List<String> ed = new ArrayList<>();
        te.setDraftListener(ed::add);
        te.translate(turn414, "ja", "ne");
        boolean stale = false;
        for (String d : ed) if (d.startsWith("एक। ") ) stale = true;
        check(ed.contains("पूरा अनुवाद भयो।") && !stale, "given up: the next draft has no stale sentence in front");
        // the model throwing in the middle: the next translation's draft starts clean
        final class Throwing implements TextCompletion {
            int n = 0;
            @Override public String complete(String prompt, int maxTokens, String... stops) { throw new AssertionError(); }
            @Override public String complete(int slot, String prompt, int maxTokens, java.util.function.Consumer<String> draft, String... stops) throws java.io.IOException {
                n++;
                if (n == 2) throw new java.io.IOException("engine closed");
                String out = n == 1 ? "एक।" : "हो।";
                if (draft != null) for (int k = 1; k <= out.length(); k++) draft.accept(out.substring(0, k));
                return out;
            }
            @Override public String complete(int slot, String prompt, int maxTokens, String... stops) throws java.io.IOException {
                return complete(slot, prompt, maxTokens, (java.util.function.Consumer<String>) null, stops);
            }
        }
        PlamoTranslator tt = new PlamoTranslator(new Throwing(), Glossary.withDefaults());
        List<String> td = new ArrayList<>();
        tt.setDraftListener(td::add);
        try { tt.translate(turn414, "ja", "ne"); } catch (Exception expected) { }
        td.clear();
        try { tt.translate("はい。", "ja", "ne"); } catch (Exception ignored) { }
        boolean stale2 = false;
        for (String d : td) if (d.startsWith("एक।")) stale2 = true;
        check(!stale2, "after an error: the next translation's draft has no stale sentence in front (" + td.size() + " drafts)");

        // CPU features line of /proc/cpuinfo
        check(CpuFeatures.hasAll("fp asimd evtstrm aes asimddp sha512 i8mm bf16", "asimddp", "i8mm"), "features found");
        check(!CpuFeatures.hasAll("fp asimd asimddp", "asimddp", "i8mm"), "missing i8mm detected");
        check(!CpuFeatures.hasAll("fp asimd asimddpx i8mmx", "asimddp", "i8mm"), "whole words only");

        // audit 2026-11-30: a long text whose second piece comes back empty is not returned as if complete
        {
            StringBuilder s1 = new StringBuilder(), s2 = new StringBuilder();
            while (s1.length() < 240) s1.append("हामी आज बिहान अस्पतालमा काम सुरु गर्छौं र ");
            while (s2.length() < 240) s2.append("बिरामीलाई पानी दिनुहोस् र आराम गर्न भन्नुहोस् ");
            String longNe = s1.toString().trim() + "। " + s2.toString().trim() + "।";
            Fake part = new Fake("作業を続けます。", "", "作業を続けます。", "", "作業を続けます。", "");
            PlamoTranslator tp = new PlamoTranslator(part, Glossary.withDefaults());
            JaNeTranslator.Result rp = tp.translate(longNe, "ne", "ja");
            check(!"作業を続けます。".equals(rp.text) || rp.needsReview(), "a missing piece is not a complete translation: " + rp.text);
        }
        // re-review J2: the sentence-by-sentence retry does not drop an empty sentence either
        {
            StringBuilder j1 = new StringBuilder(), j2 = new StringBuilder();
            while (j1.length() < 250) j1.append("本日は病棟で患者さんの体温と血圧を測り記録してから");
            while (j2.length() < 250) j2.append("夜間は転倒に注意して必ずナースコールの位置を説明してから");
            String longJa = j1 + "終わります。" + j2 + "休みます。";
            String ne1 = "आज वार्डमा बिरामीको तापक्रम र रक्तचाप नापेर रेकर्ड गर्छौं।";
            Fake f2 = new Fake(ne1, "", ne1, "");   // first pass: second piece empty; retry: second sentence empty
            JaNeTranslator.Result rj2 = new PlamoTranslator(f2, Glossary.withDefaults()).translate(longJa, "ja", "ne");
            check(!ne1.equals(rj2.text) || rj2.needsReview(), "an empty retried sentence is not a complete translation: " + rj2.text);
            Fake f3 = new Fake(ne1, ne1, "");      // short text: the model stops after sentence 1, the retry of sentence 2 is empty
            JaNeTranslator.Result rj3 = new PlamoTranslator(f3, Glossary.withDefaults()).translate("体温を測りました。夜は転倒に注意してください。", "ja", "ne");
            for (JaNeTranslator.Candidate c : rj3.candidates) check(!c.label.equals("plamo-by-sentence"), "no by-sentence candidate with a missing sentence");
        }
        // re-review J3: the prompt PLaMo reads
        {
            Fake fp = new Fake("ठिक छ।");
            new PlamoTranslator(fp, Glossary.withDefaults()).translate("一時、危険な状態でしたが、今は安定しています。", "ja", "ne");
            check(fp.prompts.get(0).contains("一時期、危険な状態"), "period 一時 reaches the model as 一時期");
            Fake ft = new Fake("ठिक छ।");
            new PlamoTranslator(ft, Glossary.withDefaults()).translate("一時は空いていますが、二時は予約済みです。", "ja", "ne");
            check(ft.prompts.get(0).contains("1時は空いていますが、2時は予約済み") && !ft.prompts.get(0).contains("一時期"), "clock 一時 reaches the model as 1時");
        }
        // ---- magi.317: loop stop and busy (no history) ----
        String lp = "यो पनि किसिमको किसिमको किसिमको ";
        check(PlamoEngine.loopCut(lp) == "यो पनि किसिमको".length(), "loop of one word 3 times: keeps one copy: " + PlamoEngine.loopCut(lp));
        check(PlamoEngine.loopCut("यो पनि किसिमको किसिमको ") == -1, "twice is not a loop");
        check(PlamoEngine.loopCut("यो पनि किसिमको किसिमको किसिम") == -1, "a word still being written is not counted");
        check(PlamoEngine.loopCut("क ख ग क ख ग क ख ग ") == "क ख ग".length() || PlamoEngine.loopCut("कक खख कक खख कक खख ") == "कक खख".length(), "a loop of a word group");
        check(PlamoEngine.loopCut("१३ गुणा, १३ गुणा पनि हुन्छ।") == -1, "an honest repeat (twice) is kept");
        check(PlamoEngine.loopCut("सार्छु। सार्छु। सार्छु। ") >= 0, "punctuation ignored");
        check(PlamoEngine.loopCut("はいはいはい") == -1, "no spaces: no check");
        // magi.337 (device 12-15 16:48): the source says 走る five times: five copies are the translation, a sixth is a loop
        {
            String run3 = "हजुर, दौडिन्छु, दौडिन्छु, दौडिन्छु, ";
            check(PlamoEngine.loopCut(run3) == "हजुर, दौडिन्छु,".length(), "no repeat in the source: three copies stop, one kept");
            check(PlamoEngine.loopCut(run3, 2) == PlamoEngine.loopCut(run3) && PlamoEngine.loopCut(run3, 0) == PlamoEngine.loopCut(run3), "a source repeat under 3 changes nothing");
            check(PlamoEngine.loopCut(run3, 5) == -1, "five in the source: three copies go on");
            String five = "हजुर, दौडिन्छु, दौडिन्छु, दौडिन्छु, दौडिन्छु, दौडिन्छु,";
            check(PlamoEngine.loopCut(five + " ", 5) == -1, "five in the source: five copies are the translation");
            check(PlamoEngine.loopCut(five + " दौडिन्छु, ", 5) == five.length(), "five in the source: a sixth copy stops, five kept: " + PlamoEngine.loopCut(five + " दौडिन्छु, ", 5));
            check(PlamoEngine.loopCut("क ख क ख क ख क ख ", 3) == "क ख क ख क ख".length() || PlamoEngine.loopCut("कक खख कक खख कक खख कक खख ", 3) == "कक खख कक खख कक खख".length(), "a word group: four copies stop when the source has three");
            check(nie.translator.rtranslator.jane.ir.Traps.jaRepeats("はい、走る、走る、走る、走る、走る。がんばって走ります。") == 5, "the source's repeat count");
            // the translator passes the count to the engine (Japanese source only)
            final int[] seen = {-1, -1};
            TextCompletion counting = new TextCompletion() {
                @Override public String complete(String prompt, int maxTokens, String... stops) { return "दौडिन्छु।"; }
                @Override public String complete(int slot, String prompt, int maxTokens, java.util.function.Consumer<String> draft, int sourceRepeats, String... stops) {
                    if (seen[0] < 0) { seen[0] = sourceRepeats; return "हजुर, दौडिन्छु।"; }
                    seen[1] = sourceRepeats;
                    return "はい、走ります。";
                }
            };
            PlamoTranslator rt = new PlamoTranslator(counting, Glossary.withDefaults());
            rt.translate("はい、走る、走る、走る、走る、走る。", "ja", "ne");
            rt.translate("म दौडिन्छु, दौडिन्छु, दौडिन्छु।", "ne", "ja");
            check(seen[0] == 5 && seen[1] == 0, "ja->ne passes the source's repeats, ne->ja none: " + seen[0] + " " + seen[1]);
        }
        // magi.337 (device 12-15 16:53): with the conversation, the model dropped the second sentence and nothing was hard,
        // so the dropped-sentence check (retry only) never ran: now each sentence again, with the same conversation
        {
            Fake fs = new Fake("नमस्ते।", "सान्ताबाट उपहार आइपुग्यो?", "सान्ताबाट उपहार आइपुग्यो?", "अझै आएको छैन।");
            PlamoTranslator tsent = new PlamoTranslator(fs, Glossary.withDefaults());
            tsent.translate("こんにちは。", "ja", "ne");
            JaNeTranslator.Result rsent = tsent.translate("サンタさんからのプレゼント、届きましたか?まだです。", "ja", "ne");
            check(rsent.text.contains("आइपुग्यो") && rsent.text.contains("अझै"), "both sentences translated: " + rsent.text);
            check(!rsent.candidates.isEmpty() && "plamo+history-by-sentence".equals(rsent.candidates.get(0).label), "by sentence with the conversation: " + (rsent.candidates.isEmpty() ? "-" : rsent.candidates.get(0).label));
            check(fs.prompts.size() == 4 && fs.slots.subList(1, 4).equals(Arrays.asList(0, 0, 0))
                    && fs.prompts.get(2).contains("<|plamo:msg|>こんにちは。") && fs.prompts.get(3).contains("<|plamo:msg|>こんにちは。")
                    && fs.prompts.get(3).endsWith("<|plamo:val|>ja<|plamo:msg|>まだです。<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>"),
                    "each sentence in the conversation's slot, the conversation kept: " + fs.slots);
            Fake fo = new Fake("नमस्ते।", "उपहार आइपुग्यो? अझै छैन।");   // both sentences there: no extra call
            PlamoTranslator to = new PlamoTranslator(fo, Glossary.withDefaults());
            to.translate("こんにちは。", "ja", "ne");
            to.translate("プレゼント、届きましたか?まだです。", "ja", "ne");
            check(fo.prompts.size() == 2, "no sentence dropped: one call: " + fo.prompts.size());
            // the same for ne -> ja (3 languages, mutual): the Nepali's second sentence dropped in the Japanese
            Fake fn = new Fake("プレゼントは届きましたか?", "プレゼントは届きましたか?", "まだです。");
            JaNeTranslator.Result rn = new PlamoTranslator(fn, Glossary.withDefaults()).translate("उपहार आइपुग्यो? अझै छैन।", "ne", "ja");
            check(rn.text.contains("届きましたか") && rn.text.contains("まだ"), "ne->ja: both sentences translated: " + rn.text);
        }
        check(!nie.translator.rtranslator.jane.PlamoTranslator.busy(216, 0, "これから古田さんを、ストレッチャーから二人介助でベッドに移動します。"), "care sentence (34 chars, 216 ms) keeps the history");
        check(nie.translator.rtranslator.jane.PlamoTranslator.busy(15479, 0, "黒酢と黒ニンニク、発酵のパワーが凝縮された。"), "waited 15.5 s: no history");
        check(nie.translator.rtranslator.jane.PlamoTranslator.busy(0, 1, "はい"), "one waiting behind: no history");
        String long44 = "これから古田さんを、ストレッチャーから二人介助でベッドに移動します。よろしくお願いします。";
        check(nie.translator.rtranslator.jane.PlamoTranslator.busy(0, 0, long44) && !nie.translator.rtranslator.jane.PlamoTranslator.busy(0, 0, long44, true),
                "plamoLongHistory: a long sentence that did not wait keeps the history (" + long44.length() + " chars)");
        check(nie.translator.rtranslator.jane.PlamoTranslator.busy(15479, 0, long44, true) && nie.translator.rtranslator.jane.PlamoTranslator.busy(0, 1, long44, true),
                "plamoLongHistory: one that waited, or with one behind, still goes without");
        //magi.348: a sentence under 40 characters keeps the last turn unless very busy (setting plamoBusyLastTurn)
        check(nie.translator.rtranslator.jane.PlamoTranslator.maxTokens("あいうえお", false, true) == 73, "ja->ne 48+5/char: a record cell is not cut off");
        check(nie.translator.rtranslator.jane.PlamoTranslator.maxTokens("abcde", true, false) == 63, "magi.351: off keeps the old cap");
        check(nie.translator.rtranslator.jane.PlamoTranslator.maxTokens("abcde", true, true) == 53, "magi.351: into Japanese 48+1/char");
        check(nie.translator.rtranslator.jane.PlamoTranslator.maxTokens("x".repeat(600), true, true) == 512, "magi.351: at most 512");
        check(nie.translator.rtranslator.jane.PlamoTranslator.keepLastTurn(2000, 0, "数十キロ。"), "magi.348: 数十キロ。 keeps the last turn");
        check(nie.translator.rtranslator.jane.PlamoTranslator.keepLastTurn(2000, 1, "いつもより高いです。") && nie.translator.rtranslator.jane.PlamoTranslator.keepLastTurn(0, 0, "そんな野草を使って、新潟県で作られています。"), "one behind, or 22 characters: the turn is kept");
        check(!nie.translator.rtranslator.jane.PlamoTranslator.keepLastTurn(2000, 2, "数十キロ。") && !nie.translator.rtranslator.jane.PlamoTranslator.keepLastTurn(10_000, 0, "数十キロ。"), "very busy (two behind, or 10 s waited): no turn");
        check(!nie.translator.rtranslator.jane.PlamoTranslator.keepLastTurn(0, 0, "そんな野草を使って、新潟県の小さな工場で、昔から変わらない作り方のまま、毎日少しずつ作られています。"), "magi.348: long: no turn");
        check(nie.translator.rtranslator.jane.PlamoTranslator.recentTurn(100_000L, 80_000L), "magi.349: a turn 20 s old is given");
        check(!nie.translator.rtranslator.jane.PlamoTranslator.recentTurn(200_000L, 80_000L), "magi.349: a turn 2 min old is not");
        check(!nie.translator.rtranslator.jane.PlamoTranslator.recentTurn(100_000L, 0L), "magi.349: no turn kept");
        check(nie.translator.rtranslator.jane.PlamoTranslator.busy(1, 0, "生と黒を比べますと、栄養価が上がるっていうのが黒の特徴です。生を熟成させると、ポリフェノールが増えます。"), "long sentence: no history");
        {   //magi.319: 四人 -> चारैजना is the number kept; 3億8500万円 -> ३८५ लाख is a lost (10x) number
            java.util.List<nie.translator.rtranslator.jane.TranslationValidator.Issue> a = nie.translator.rtranslator.jane.TranslationValidator.validateJaToNe("パパは四人みんなで。", "बुबा चारैजना मिलेर।", java.util.Collections.emptyList());
            boolean lost = false; for (nie.translator.rtranslator.jane.TranslationValidator.Issue i : a) if (i.kind == nie.translator.rtranslator.jane.TranslationValidator.Kind.NUMBER_LOST) lost = true;
            check(!lost, "चारैजना keeps 4: " + a);
            a = nie.translator.rtranslator.jane.TranslationValidator.validateJaToNe("3億8500万円。", "३८५ लाख ०० हजार येन।", java.util.Collections.emptyList());
            lost = false; for (nie.translator.rtranslator.jane.TranslationValidator.Issue i : a) if (i.kind == nie.translator.rtranslator.jane.TranslationValidator.Kind.NUMBER_LOST) lost = true;
            check(lost, "10x number caught: " + a);
        }
        {   //magi.319
            java.util.List<nie.translator.rtranslator.jane.PlamoPrompt.Turn> h319 = new java.util.ArrayList<>();
            h319.add(new nie.translator.rtranslator.jane.PlamoPrompt.Turn("なぜ。", "किन?"));
            check(nie.translator.rtranslator.jane.PlamoTranslator.repeatsLastShort("ユーロビジョン。", "किन?", h319), "short copy of the last turn");
            check(!nie.translator.rtranslator.jane.PlamoTranslator.repeatsLastShort("なぜ?", "किन?", h319), "short input repeats honestly");
            check(!nie.translator.rtranslator.jane.PlamoTranslator.repeatsLastShort("ユーロビジョン。", "युरोभिजन।", h319), "a different output");
            check(nie.translator.rtranslator.jane.PlamoTranslator.fragmentJa("以上の。"), "fragment の");
            check(nie.translator.rtranslator.jane.PlamoTranslator.fragmentJa("以上のアルバムを。"), "fragment を");
            check(!nie.translator.rtranslator.jane.PlamoTranslator.fragmentJa("なの?"), "question");
            java.util.List<String> pc = nie.translator.rtranslator.jane.PlamoTranslator.sentencePieces("佐伯さんだったんですけど、下のお名前、ちょっと振り仮名なんか正しいか分からない、奏でる音ですよ、下の名前が。だってもう、きっともしかしたら八十年続いてるから、親御さんがもうそこの願いも込めて付けられた名前なんじゃないかというぐらい。");
            check(pc.size() == 2 && pc.get(0).endsWith("下の名前が。"), "116 chars in two pieces: " + pc);
            check(nie.translator.rtranslator.jane.PlamoTranslator.sentencePieces("古田さんをストレッチャーからベッドに二人で移乗します。").size() == 1, "short: one piece");
            pc = nie.translator.rtranslator.jane.PlamoTranslator.sentencePieces("はい。今日はこのあと、日本海側の地域を中心に断続的に雨が降るでしょう。明日は太平洋側を中心に晴れます。");
            check(pc.size() == 2 && pc.get(0).startsWith("はい。今日は") && pc.get(1).equals("明日は太平洋側を中心に晴れます。"), "short pieces join: " + pc);
            check(!nie.translator.rtranslator.jane.PlamoTranslator.fragmentJa("こんにちは。"), "greeting");
            check(!nie.translator.rtranslator.jane.PlamoTranslator.fragmentJa("ご飯を食べました。"), "full sentence");
        }
        for (String hum : new String[] {"んー。", "うーん。", "ふーん。", "んー、うーん。", "うーん…", "ん。", "んっ。", "むー。", "はぁ。", "ふー。", "はあ。 はあ。", "ふぅ", "うっうん。", "ううんうん。"}) check(nie.translator.rtranslator.jane.PlamoTranslator.humOnly(hum), "a hum: " + hum);
        for (String said : new String[] {"んーん。", "んんん。", "んーん、んーん。", "うん。", "ううん。", "うんうん。", "はい。", "え?", "ええ。", "えー。", "うーん、痛い。", "", "えーと、明日です。", "うーん?", "ふんふん。", "うんー、そう。", "うん…", "ふん。", "はあ?", "うんうんうん。", "は?", "はー?"}) check(!nie.translator.rtranslator.jane.PlamoTranslator.humOnly(said), "words, translated: " + said);
        check(nie.translator.rtranslator.jane.PlamoTranslator.latinOnly("I know you love them millions of years."), "English: shown as it is");
        check(nie.translator.rtranslator.jane.PlamoTranslator.latinOnly("And there's no song."), "English 2");
        check(!nie.translator.rtranslator.jane.PlamoTranslator.latinOnly("bbcの担当者から電話がかかってきます。"), "Japanese with BBC: translated");
        check(!nie.translator.rtranslator.jane.PlamoTranslator.latinOnly("13倍。"), "digits only: not latin");
        check(!nie.translator.rtranslator.jane.PlamoTranslator.latinOnly("ああああああ"), "kana: translated");
        check(nie.translator.rtranslator.jane.PlamoTranslator.punctOnly("。"), "only 。: dropped");
        check(nie.translator.rtranslator.jane.PlamoTranslator.punctOnly(" । "), "only danda: dropped");
        check(!nie.translator.rtranslator.jane.PlamoTranslator.punctOnly("नमस्ते।"), "real text kept");
        check(!nie.translator.rtranslator.jane.PlamoTranslator.punctOnly("１３"), "digits kept");
        check(!nie.translator.rtranslator.jane.PlamoTranslator.punctOnly(""), "empty is handled elsewhere");
        severalLines();
        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
