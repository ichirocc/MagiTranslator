package nie.translator.rtranslator.jane;

/** magi.234 (plain Java, run by the release workflow) */
public class ShinshuDialectTest {
    static int failures = 0;
    static void eq(String want, String got) {
        boolean ok = want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL ") + got + (ok ? "" : "  (want " + want + ")"));
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        eq("今日は疲れた。", ShinshuDialect.toStandard("今日はごしたい。"));
        eq("ああ、疲れた", ShinshuDialect.toStandard("ああ、ごしてー"));
        eq("水が冷たいね。", ShinshuDialect.toStandard("水がしゃっこいね。"));
        eq("部屋が暖かい。", ShinshuDialect.toStandard("部屋がぬくい。"));
        eq("少しだけ食べる。", ShinshuDialect.toStandard("ちょびっとだけ食べる。"));
        eq("足がくすぐったい。", ShinshuDialect.toStandard("足がこちょばい。"));
        eq("机を片付けてください。", ShinshuDialect.toStandard("机をかたしてください。"));
        eq("布団を片付けておいてね。", ShinshuDialect.toStandard("布団をかたしといてね。"));
        eq("今日はやる気がない。", ShinshuDialect.toStandard("今日はずくがない。"));
        eq("味噌汁は温かいね。", ShinshuDialect.toStandard("おつけは温かいね。"));
        for (String t : new String[]{"おつけものを食べました。", "名札はおつけのままで。", "マスクはおつけもしますか。"}) eq(t, ShinshuDialect.toStandard(t));
        eq("電気をおつけします。", ShinshuDialect.toStandard("電気をおつけします。"));
        eq("面倒くさがりだね。", ShinshuDialect.toStandard("ずくなしだに。"));
        eq("雨が降るだろう。", ShinshuDialect.toStandard("雨が降るずら。"));
        eq("そうだろう?違うだろうか", ShinshuDialect.toStandard("そうずら?違うずらか"));
        eq("そうだね。", ShinshuDialect.toStandard("そうだに。"));
        eq("雨だから、行かない。", ShinshuDialect.toStandard("雨だもんで、行かない。"));
        eq("私たちの村", ShinshuDialect.toStandard("おらほの村"));
        // 2026-12-29: Kansai / Toyama / Nagoya words in care talk
        eq("それ、触ったらだめだよ。", ShinshuDialect.toStandard("それ、触ったらあかんよ。"));
        eq("お金、ここに置いとかないでね。", ShinshuDialect.toStandard("お金、ここに置いとかんといてね。"));
        eq("そんなこと言わないで。", ShinshuDialect.toStandard("そんなこと言わんといて。"));
        eq("心配しないで。", ShinshuDialect.toStandard("心配せんといて。"));
        eq("もう来ないで。", ShinshuDialect.toStandard("もう来んといて。"));
        eq("足、痛いと言っています。", ShinshuDialect.toStandard("足、痛いがやって。"));
        eq("これ、捨てといて。", ShinshuDialect.toStandard("これ、ほかしといて。"));
        eq("なんぼ言っても聞いてくれないんです。", ShinshuDialect.toStandard("なんぼ言っても聞かへんねん。"));
        eq("つらかったら言ってね。", ShinshuDialect.toStandard("えらかったら言ってね。"));
        eq("えらそうに言わないで。", ShinshuDialect.toStandard("えらそうに言わないで。"));
        eq("いらっしゃい。", ShinshuDialect.toStandard("おいでなんし。"));
        eq("おじいさんとおばあさん", ShinshuDialect.toStandard("じっちゃんとばっちゃん"));
        // standard Japanese is left as it is
        eq("薬を飲んだら？", ShinshuDialect.toStandard("薬を飲んだら？"));
        eq("ご飯がこわい。", ShinshuDialect.toStandard("ご飯がこわい。"));
        eq("お気の毒に。", ShinshuDialect.toStandard("お気の毒に。"));
        eq("ずくずくと痛む", ShinshuDialect.toStandard("ずくずくと痛む"));
        eq("伊藤さんをベッドに移乗してください。", ShinshuDialect.toStandard("伊藤さんをベッドに移乗してください。"));
        String same = "こんにちは";
        System.out.println((ShinshuDialect.toStandard(same) == same ? "ok   " : "FAIL ") + "unchanged: the same object");
        if (ShinshuDialect.toStandard(same) != same) failures++;
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
