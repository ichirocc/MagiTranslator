package nie.translator.rtranslator.tools;

/** magi.422: which queued voice sentences are dropped (setting voiceQueueDropStale) */
public class StaleQueueDropTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        check(StaleQueueDrop.drop(true, false, 45_001, 3, true), "voice, 45 s waited, 3 behind: dropped");
        check(!StaleQueueDrop.drop(true, false, 45_001, 3, false), "setting off: never");
        check(!StaleQueueDrop.drop(false, false, 600_000, 10, true), "the text screen: never");
        check(!StaleQueueDrop.drop(true, true, 600_000, 10, true), "a jaFix draft / correction: never");
        check(!StaleQueueDrop.drop(true, false, 45_000, 3, true), "exactly 45 s: kept");
        check(StaleQueueDrop.drop(true, false, 20_001, 5, true), "20 s waited, 5 behind: dropped");
        check(!StaleQueueDrop.drop(true, false, 20_001, 4, true), "20 s waited, 4 behind: kept");
        check(!StaleQueueDrop.drop(true, false, 3_000, 8, true), "the first of 9 sentences of one recording: kept");
        check(!StaleQueueDrop.drop(true, false, 90_000, 2, true), "2 behind: kept");
        for (String s : new String[]{"血圧は120です。", "薬を二錠飲みました。", "まだ飲まないでください。", "食べていません。", "औषधि खानुभयो।", "पानी नदिनुहोस्।", "दुई पटक", "छ वटा दिनुहोस्।", "Bà chưa ăn cơm.", "Uống hai viên.", "Đừng đứng dậy.", "Uống thuốc rồi.",
                "利用者さんが転びました。", "胸が苦しいです。", "廊下で倒れています。", "助けて！", "頭から血が出ています。", "おじいさんが行方不明です。", "उहाँले उल्टी गर्नुभयो।", "हजुरबुबा हराउनुभयो।", "Ông bị lạc rồi.", "Bà đang hôn mê.", "बाथरुममा लड्नुभयो।", "छाती दुख्यो।", "रगत आयो।", "Bà bị ngã.", "Ông khó thở."})
            check(StaleQueueDrop.keep(s), "always translated: " + s);
        for (String s : new String[]{"今日はいい天気ですね。", "おはようございます。", "आज मौसम राम्रो छ।", "Hôm nay trời đẹp quá.", "Con chào bà ạ.", null})
            check(!StaleQueueDrop.keep(s), "may be dropped: " + s);
        for (String[] k : new String[][]{{"medicine", "薬を二錠飲まないでください。"}, {"emergency", "息が苦しいです。"}, {"not", "पानी नदिनुहोस्।"}, {"not", "Đừng đứng dậy."}, {"number", "Uống hai ly."}, {"number", "दुई पटक"}, {"number", "明日は5月です。"}})
            check(k[0].equals(StaleQueueDrop.kept(k[1])), k[0] + ": " + k[1]);
        String mark = StaleQueueDrop.mark("訳を省きました");
        check(StaleQueueDrop.isMark(mark) && mark.endsWith("訳を省きました"), "the mark is known again");
        check(!StaleQueueDrop.isMark("今日はいい天気ですね。") && !StaleQueueDrop.isMark("") && !StaleQueueDrop.isMark(null), "a translation is no mark");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
