package nie.translator.rtranslator.jane;

/** Plain main: ClauseEnd cuts only where the first part keeps its meaning. "|" marks the one place a cut may be. */
public class ClauseEndTest {
    static int failures = 0;

    /** every way to break the sentence in two: only at the mark (or nowhere) may it be cut */
    static void only(String marked) {
        String t = marked.replace("|", "");
        java.util.Set<Integer> want = new java.util.TreeSet<>(), got = new java.util.TreeSet<>();
        for (int i = 0, n = 0; i < marked.length(); i++) if (marked.charAt(i) == '|') want.add(n); else n++;
        for (int i = 1; i < t.length(); i++) if ("、,".indexOf(t.charAt(i)) < 0 && ClauseEnd.mayCut(t.substring(0, i), t.substring(i))) got.add(i);
        if (!got.equals(want)) { failures++; System.out.println("FAIL [" + marked + "] cut at " + got + ", expected " + want); }
        int last = ClauseEnd.lastCut(t), wantLast = want.isEmpty() ? -1 : java.util.Collections.max(want);
        if (last != wantLast) { failures++; System.out.println("FAIL [" + marked + "] last cut " + last + ", expected " + wantLast); }
    }

    public static void main(String[] args) {
        // "not", "must not", "may I" come last: cut nowhere
        for (String s : new String[]{
                "この薬は食前に飲ませないでください", "食後の薬はまだ田中さんに飲ませてはいけません", "ひとりでトイレに行かせて転ばせないようにしてください",
                "右足には体重をかけないように歩いてもらってください", "お風呂に入れてもいいですか", "熱が下がるまで起き上がってはいけません",
                "お粥を食べさせて薬を飲ませて寝かせてください", "転んだら動かさないで看護師を呼んでください", "めまいがすれば立たせないでください",
                "痛いところがあるときは無理に動かさないでください", "ベッドから車椅子に移すときは手すりから手を離さないでください",
                "朝の八時から夕方の五時まで何も食べないでください", "ご飯を食べてから薬を飲んでください", "この飲み物で薬を飲まないでください", "このくだもので薬を飲まないでください"}) only(s);
        // what follows reaches back and turns the first part round
        for (String s : new String[]{
                "お腹が痛いのではありません", "昨日の薬は飲んだのではないですか", "この薬は毎日飲むのですが", "痛みがあるのでしょうか教えてください", "熱がありますからといって薬を二回飲まないでください",
                "ご飯をもう食べましたからではなくて薬の話です", "「薬は飲みましたので大丈夫です」と言っていませんでした", "田中さんは痛いのでと言っていませんでした"}) only(s);
        // a clause said to its end
        for (String s : new String[]{
                "足元がぬれているので、|気をつけて歩いてください", "今日は熱がありますから、|お風呂には入らないでください", "お昼ご飯は半分食べましたが、|薬はまだ飲んでいません",
                "昨日の夜は眠れなかったけど、|今日は元気です", "少し痛いですけれども、|歩けないほどではないです", "右の膝が痛いので|すぐに立たせないでください",
                "この薬は飲みませんので、|棚に戻してください", "朝の血圧は高かったですが、|昼は下がりました", "先生が来ますから|とてもゆっくり歩いて待っていてください",
                "お茶も飲みましたし、|ご飯も食べました", "はい。お腹が痛いので、|トイレに行きたいです", "雨が降っているので、|散歩はやめますが、|体操はします"}) only(s);
        // nothing said yet, or too little after it
        for (String s : new String[]{"ですから薬は飲まないでください", "なので薬は飲まないでください", "お腹が痛いので", "お腹が痛いので、薬", "痛いので薬をください", ""}) only(s);
        if (ClauseEnd.mayCut(null, "x") || ClauseEnd.mayCut("x", null) || ClauseEnd.lastCut(null) != -1) { failures++; System.out.println("FAIL null"); }
        if (failures > 0) { System.out.println(failures + " failures"); System.exit(1); }
        System.out.println("ClauseEndTest ok");
    }
}
