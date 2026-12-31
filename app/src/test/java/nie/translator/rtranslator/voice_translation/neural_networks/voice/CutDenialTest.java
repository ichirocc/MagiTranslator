package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import nie.translator.rtranslator.tools.TakenBack;

/** plain-Java test (CI: javac + java): a denial cut in two and translated as the opposite */
public class CutDenialTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static String one(String said, String next) {
        int[] at = CutDenial.at(said, next);
        return at == null ? null : said.substring(0, at[0]) + next.substring(at[1]);
    }

    static HeldPart.Out part(HeldPart h, String t, boolean lead) { return h.heard(t, "ja", true, "ja", "ne", -5, false, lead, true, false, false, 1000); }

    public static void main(String[] a) {
        String[][] right = {{"昨日から便が出ています。", "便が出ていません。", "昨日から便が出ていません。"}, {"昨日から便が出ています。", "出ていません。", "昨日から便が出ていません。"},
                {"昨日から便が出ています。", "いません。", "昨日から便が出ていません。"}, {"お昼ごはんは食べます。", "食べませんでした。", "お昼ごはんは食べませんでした。"},
                {"朝の薬はまだ飲んでいます。", "飲んでいません。", "朝の薬はまだ飲んでいません。"}, {"水は飲みます。", "飲んでいません。", "水は飲んでいません。"},
                {"熱があります。", "熱がありません。", "熱がありません。"}, {"薬は飲む。", "飲まないでください。", "薬は飲まないでください。"}, {"家に帰ります。", "せん。", "家に帰りません。"},
                {"家に帰ります。", "ません。", "家に帰りません。"}, {"腰は痛いです。", "痛くないです。", "腰は痛くないです。"}, {"私はアレルギーです。", "アレルギーではありません。", "私はアレルギーではありません。"},
                {"一人でできます。", "できません。", "一人でできません。"}, {"まだ来ます。", "来ません。お昼に来ます。", "まだ来ません。お昼に来ます。"}, {"痛みは下がります。", "下がりません。", "痛みは下がりません。"}};
        for (String[] r : right) check(r[2].equals(one(r[0], r[1])), r[0] + " + " + r[1] + " = " + one(r[0], r[1]));
        for (String[] r : new String[][]{{"食べます。", "飲みません。"}, {"薬を飲みます。", "お茶と牛乳は飲みません。"}, {"食べません。", "食べません。"}, {"食べます。", "食べます。水は飲みません。"},
                {"薬がいります。", "薬はのみません。"}, {"お風呂に入りますか？", "入りません。"}, {"食べます。", "ないです。"}, {"", "食べません。"}, {"食べます。", ""}, {"熱があります。", "熱が下がりません。"}})
            check(one(r[0], r[1]) == null, r[0] + " + " + r[1] + " = " + one(r[0], r[1]));

        HeldPart h = new HeldPart(false);
        part(h, "おはようございます。便が出ています。", false);
        HeldPart.Out o = part(h, "出ていません。水は飲みました。", true);
        check("便が出ています。".equals(o.wrong) && "便が出ていません。水は飲みました。".equals(o.text) && o.dropped == 0, o.wrong + " " + o.text);
        h = new HeldPart(false);
        part(h, "便が出ています。", false);
        o = part(h, "出ていません。", false);
        check(o.wrong == null && "出ていません。".equals(o.text), "not without the sound of the part before");

        TakenBack t = new TakenBack();
        t.later("便が出ています。", 1000);
        check(t.delivered("水を飲みました。", "x", "ne", 2000) == null, "another row");
        String only = t.delivered("便が出ています", "दिसा भएको छ।", "ne", 2000);
        check(only != null && !only.contains("दिसा") && nie.translator.rtranslator.tools.StaleQueueDrop.isMark(only), "the opposite is gone");
        check(t.delivered("便が出ています", "x", "ne", 2000) == null, "once");
        t.later("便が出ています。", 1000);
        check(t.delivered("便が出ています", "x", "ne", 1001 + TakenBack.RECENT_MILLIS) == null, "said again much later, it is true");
        t.later("便が出ています。", 1000);
        check(t.delivered("便が出ています", nie.translator.rtranslator.tools.StaleQueueDrop.mark("m"), "ne", 2000) == null && t.delivered("便が出ています", "x", "ne", 2000) == null, "not translated: nothing to take back");
        check(TakenBack.marked("おはよう。便が出ています。", "便が出ています。", "A. B.", "vi").contains("A. B.\n"), "a longer row keeps its text above the mark");
        System.out.println("CutDenialTest ok");
    }
}
