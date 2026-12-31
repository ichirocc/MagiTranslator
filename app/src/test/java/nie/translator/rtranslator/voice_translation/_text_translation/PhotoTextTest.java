package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.List;

/** The cases of amount.rs, paste.rs and page.rs of MPtranslation, so that both apps go on treating a picture alike. */
public class PhotoTextTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        if (want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + ": got <" + got + "> want <" + want + ">");
    }

    public static void main(String[] args) {
        for (String[] t : new String[][]{
                {"水分1圓c c", "水分（量は不明）"}, {"飲み物: 1圓、汁: 10/10", "飲み物: （量は不明）、汁: 10/10"}, {"飲み物ロ圓、汁", "飲み物（量は不明）、汁"},
                {"麦茶2圓mlとプリン", "麦茶（量は不明）とプリン"}, {"麦茶2ロ0mlとプリン", "麦茶（量は不明）とプリン"}, {"水分0c c", "水分（量は不明）"},
                {"飲み物: 1 8 ロ、汁", "飲み物: （量は不明）、汁"}, {"汁: 4/1ロ お茶", "汁: 4/（量は不明） お茶"},
                {"麦茶2 0 0 m lとプリン", "麦茶200mlとプリン"}, {"ジュース1 25mレを飲む", "ジュース125mlを飲む"}, {"ジュース125引を飲む", "ジュース125mlを飲む"},
                {"飲み物: 1 80、汁 : 10/10", "飲み物: 180、汁 : 10/10"}, {"ビタミン2 0 0 mg開始", "ビタミン200mg開始"}, {"5 mgを1錠", "5mgを1錠"}})
            eq(PhotoText.toTranslate(t[0]), t[1], t[0]);
        for (String t : new String[]{"お茶を2口飲まれる", "お茶200mlを飲まれる", "12/24 8:30 体温 36.8", "3 5 7号室", "10分程で帰られる", "10引くと5になる", "500円をお預かりする",
                "窓口で1回", "10:圓", "尿 180m", "10", "", " "})
            eq(PhotoText.toTranslate(t), t, "stays: " + t);
        for (String[] t : new String[][]{{"08:圓", "08:00"}, {"12/29 6：圓 □", "12/29 6：00 □"}, {"10:圓形", "10:圓形"}, {"81:圓", "81:圓"}, {"水分2圓ml", "水分2圓ml"}, {":圓", ":圓"}})
            eq(PhotoText.sureTimes(t[0]), t[1], t[0]);
        for (String[] t : new String[][]{
                {"『甲A』と『乙B』", "'ka A' र 'kha B'", "『ka A』 र 『kha B』"}, {"「はい」と言う", "\"हो\" भन्छ", "「हो」 भन्छ"}, {"【甲】に変更", "[[ka]] मा", "【ka】 मा"},
                {"『甲』と【乙】", "[kha] र 'ka'", "【kha】 र 『ka』"}, {"『甲』と「乙」", "'ka' र kha", "'ka' र kha"}, {"甲", "it's 'ka'", "it's 'ka'"}, {"「甲」", "it's Tom's", "it's Tom's"}})
            eq(PhotoText.withMarks(t[0], t[1]), t[2], t[0]);
        for (String[] t : new String[][]{{"血庄（高/低）：120/70", "血圧（高/低）：120/70"}, {"夜間に幅吐あり、誤燕に注意", "夜間に嘔吐あり、誤嚥に注意"},
                {"本日再人居、惠化なし", "本日再入居、悪化なし"}, {"移秉動作、体干の筋力", "移乗動作、体幹の筋力"}, {"布団を一体干した", "布団を一体干した"}, {"居室は3人居ます", "居室は3人居ます"},
                {"眠前薬は飲まれす。", "眠前薬は飲まれず。"}, {"出血は認めす、様子を見る", "出血は認めず、様子を見る"}, {"呼びかけに応じす", "呼びかけに応じず"}, {"手を洗わすに食べた", "手を洗わずに食べた"}, {"食事は召し上がらす、お茶のみ", "食事は召し上がらず、お茶のみ"},
                {"朝食を食べます。", "朝食を食べます。"}, {"夕方に出来事を話す。", "夕方に出来事を話す。"}, {"体を起こす", "体を起こす"}, {"職員が知らせます", "職員が知らせます"}})
            eq(PhotoText.sureWords(t[0]), t[1], t[0]);
        eq(PhotoText.staffNumber("004417 ﾐﾎﾝ ﾋﾟﾉｷｵ"), "004417", "a staff number");
        eq(PhotoText.staffNumber("36 ﾐﾎﾝ") == null && PhotoText.staffNumber("004417 入浴") == null, true, "no staff number");
        eq(PhotoText.atArrows("→安静"), List.of("→安静"), "an arrow in front is no change");
        eq(PhotoText.around("「甲」と「乙」") == null, true, "two pairs are not around the whole");
        if (failed > 0) throw new AssertionError(failed + " failed");
        System.out.println("ok");
    }
}
