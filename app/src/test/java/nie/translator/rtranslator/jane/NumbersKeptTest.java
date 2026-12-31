package nie.translator.rtranslator.jane;

/** Every plain number said in words stays that number (magi.685: 九十錠 became "9 or 10 tablets" for a while). */
public final class NumbersKeptTest {
    private static final String[] JA = "錠 分 日間 時間 回 人 名 週間 か月 包 滴 ミリグラム ミリリットル 単位 歳 度 キロ パーセント".split(" ");
    private static final String[] VI = {"miligam", "mi li lít", "đơn vị", "viên", "giọt", "ngày", "lần", "ký", "độ"};
    private static final String[] DIGIT = "không một hai ba bốn năm sáu bảy tám chín".split(" ");

    public static void main(String[] args) {
        int bad = 0, all = 0;
        for (int n = 1; n < 1000; n++) {
            for (String unit : JA) for (String front : new String[]{"", "薬は", "血圧の薬を"}) {
                String said = front + ja(n) + unit + "です。", got = JaAmounts.toDigits(said);
                all++;
                if (!got.equals(said) && !got.equals(front + n + unit + "です。") && bad++ < 20) System.out.println("FAIL " + said + " -> " + got);
            }
            String unit = VI[n % VI.length], said = "Bác uống " + vi(n) + " " + unit + " rồi", got = ViNormalizer.forViJa(said);
            String digits = got.replaceAll("[^0-9.,]+", " ").trim();
            all++;
            if (!digits.equals(String.valueOf(n)) && !(digits.isEmpty() && got.contains(vi(n))) && bad++ < 20) System.out.println("FAIL " + said + " -> " + got);
        }
        System.out.println(all + " numbers, " + bad + " changed");
        if (bad > 0) System.exit(1);
    }

    private static String ja(int n) {
        StringBuilder b = new StringBuilder();
        for (int p = 100; p > 0; p /= 10) {
            int d = n / p % 10;
            if (d > 1 || d == 1 && p == 1) b.append("〇一二三四五六七八九".charAt(d));
            if (d > 0 && p > 1) b.append(p == 100 ? '百' : '十');
        }
        return b.toString();
    }

    private static String vi(int n) {
        int h = n / 100, t = n / 10 % 10, o = n % 10;
        String s = h > 0 ? DIGIT[h] + " trăm" : "";
        if (t > 1) s += " " + DIGIT[t] + " mươi";
        else if (t == 1) s += " mười";
        else if (h > 0 && o > 0) s += " lẻ";
        if (o > 0) s += " " + (o == 5 && t > 0 ? "lăm" : o == 1 && t > 1 ? "mốt" : DIGIT[o]);
        return s.trim();
    }
}
