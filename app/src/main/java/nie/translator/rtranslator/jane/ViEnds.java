package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Vietnamese speech is written in small letters and without a mark at its end; the model learnt sentences that have both. With them put back, 26 of 430 real sentences
 *  came out better and 7 worse (production model; public model 15 and 6 of 280, 2027-01-01). A question mark only where the words ask, a full stop only where no word could ask (on 33,036 sentences
 *  written with marks 98 of 100 such question marks and 99 of 100 full stops are right), otherwise the text stays without. For what the model reads, never for the screen. */
final class ViEnds {
    private ViEnds() {}

    private static final Set<String> CALL = words("bác ông bà cụ cô chú chị anh em cháu con bạn mẹ bố"), TAIL = words("ạ vậy thế hả ta nhỉ ơi thưa"), WONDER = words("à hả hử hở ư"),
            // xem bác có sốt không, không biết ai làm: a question inside a sentence
            INSIDE = words("xem liệu biết rõ chắc hỏi hiểu nhớ kể tùy hay dù"), INSIDE_PAIR = words("kiểm_tra quan_sát theo_dõi xác_nhận bất_kể quyết_định"),
            // không ai, ai cũng, không đau đâu: no question
            NOT_ASKED = words("không chẳng chả chưa đừng chớ đâu cũng dù dẫu miễn cấm bất"), BEFORE_NO = words("thì cũng là nói lời hàng trên số đường hơn ngồi hư"), BEFORE_YET = words("vẫn thì cũng còn là"),
            HOW = words("tại vì làm ra bị thì"), MUCH = words("nhiêu giờ lâu xa"), COUNTED = words("giờ ngày người tuổi lần viên tháng tuần tiếng phút năm cái đứa con bữa ly cốc"),
            WHICH = words("ca phòng lúc khi ngày hôm giờ bác ông bà cụ thuốc loại cái người thế như chỗ bên giường tầng món bữa tháng năm buổi nơi việc chuyện nước màu cô anh chị bạn số kiểu cách lớp nhà xe tuần thứ"),
            // khi nào hạ sốt thì ..., ai đó giúp tôi nhé
            GOES_ON = words("thì nếu mà đấy nấy đó hãy sẽ nhé nha đi"), ASKING = words("gì ai đâu nào sao mấy bao hay chăng"), MAY_ASK = words("chứ nhỉ sao không chưa à hả hử hở ư"),
            TOLD = words("rồi đã sẽ đang xin dạ vâng tôi"), SPEAKER = words("em cháu con"),
            EITHER_NOT = words("liệu biết rõ luận cần nếu khi để các những"), MIDDLE = words("mấy_giờ ở_đâu đi_đâu tại_sao đâu_rồi"), WE = words("tôi mình dạ vâng");

    /** trà hay cà phê, nằm hay ngồi: two of a kind */
    private static final List<Set<String>> CHOICE = Arrays.asList(words("trà cà sữa nước cháo cơm mì phở bánh súp thịt cá trứng rau"), words("nóng lạnh ấm nguội"), words("sáng trưa chiều tối nay mai ngày hôm"), words("trái phải trên dưới trong ngoài"), words("trước sau"), words("nằm ngồi đứng"), words("to nhỏ lớn nhiều ít"), words("đặc loãng mềm cứng"));

    private static Set<String> words(String s) { return new HashSet<>(Arrays.asList(s.split(" "))); }

    /** @param said what was heard; @param read the same after all other rules. The capital letter and the mark for it, or {@code read} itself */
    static String mark(String said, String read) {
        if (said == null || read == null || read.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.viWords", "true"))) return read;
        // by code point and Unicode's own classes, the same on desktop Java, Android (ICU) and Rust
        for (int i = 0, c; i < said.length(); i += Character.charCount(c))
            if (".,!?;:…\n\"()".indexOf(c = said.codePointAt(i)) >= 0 || Character.isUpperCase(c)) return read;
        // ai vẫn chưa tắm?: a rule has put the mark, the capital letter is still missing
        if (!alphanumeric(read.codePointBefore(read.length())) && !read.endsWith("%")) return read.endsWith("?") || read.endsWith(".") ? capital(read) : read;
        int last = 0;
        for (String stop : new String[]{". ", "? ", "! "}) last = Math.max(last, read.lastIndexOf(stop) < 0 ? 0 : read.lastIndexOf(stop) + stop.length());
        String end = end(tokens(read.substring(last).toLowerCase(Locale.ROOT)));
        return end.isEmpty() && last == 0 ? read : capital(read) + end;
    }

    private static String capital(String s) {
        int n = Character.charCount(s.codePointAt(0));
        return s.substring(0, n).toUpperCase(Locale.ROOT) + s.substring(n);
    }

    private static boolean alphanumeric(int c) {
        int t = Character.getType(c);
        return Character.isAlphabetic(c) || t == Character.DECIMAL_DIGIT_NUMBER || t == Character.LETTER_NUMBER || t == Character.OTHER_NUMBER;
    }

    /** split at Unicode's White_Space (also the no-break and the full-width space), as Rust's split_whitespace */
    private static String[] tokens(String s) {
        List<String> w = new ArrayList<>();
        for (int i = 0, from = -1, c; i <= s.length(); i += i < s.length() ? Character.charCount(c) : 1) {
            c = i < s.length() ? s.codePointAt(i) : ' ';
            boolean space = Character.isSpaceChar(c) || c >= 0x09 && c <= 0x0D || c == 0x85;
            if (space && from >= 0) { w.add(s.substring(from, i)); from = -1; }
            else if (!space && from < 0) from = i;
        }
        return w.toArray(new String[0]);
    }

    private static String end(String[] w) {
        int n = w.length, e = n, k = n, f = 0;
        if (n == 0) return "";
        while (k > 0 && (w[k - 1].equals("ạ") || CALL.contains(w[k - 1]))) k--;
        if (n >= 3 && k > 0 && WONDER.contains(w[k - 1])) return "?";
        while (e > 0 && (TAIL.contains(w[e - 1]) || CALL.contains(w[e - 1]))) e--;
        if (e == 0) return "";
        if (w[e - 1].equals("không")) return e >= 2 && !inside(w, 0, e - 1) && !BEFORE_NO.contains(w[e - 2]) && (e > 2 || !alone(w[0])) ? "?" : "";
        if (w[e - 1].equals("chưa")) return e >= 2 && !inside(w, 0, e - 1) && !BEFORE_YET.contains(w[e - 2]) && (e > 2 || !alone(w[0])) ? "?" : "";
        int a = asking(w, e);
        if (a >= 0) return any(w, 0, a, NOT_ASKED) || inside(w, 0, a) ? "" : "?";
        if (CALL.contains(w[0])) f = at(w, 1).equals("ơi") ? 2 : at(w, 2).equals("ơi") ? 3 : 0;   // bác ơi, chị Lan ơi
        String x = at(w, f), y = at(w, f + 1);
        if ((x.equals("ai") || x.equals("sao") || x.equals("bao") && MUCH.contains(y) || x.equals("mấy") && y.equals("giờ") || x.equals("khi") && y.equals("nào")
                || (x.equals("tại") || x.equals("vì")) && y.equals("sao") || x.equals("có") && y.equals("phải"))
                && !any(w, f + 1, n, NOT_ASKED) && !any(w, f + 1, n, GOES_ON) && !inside(w, f, n)) return "?";
        for (int i = 0; i + 1 < n; i++)
            if (MIDDLE.contains(w[i] + "_" + w[i + 1]) || w[i].equals("từ") && w[i + 1].equals("bao") && at(w, i + 2).equals("giờ"))
                return any(w, 0, i, NOT_ASKED) || any(w, i + 2, n, NOT_ASKED) || inside(w, 0, n) ? "" : "?";
        if (either(w)) return "?";
        if (any(w, 0, n, ASKING) || MAY_ASK.contains(w[n - 1])) return "";
        // con trai ông sống ở Osaka ạ: told or asked, nobody can say; em làm rồi ạ is told
        return w[n - 1].equals("ạ") && !any(w, 0, n, TOLD) && !SPEAKER.contains(w[0]) ? "" : ".";
    }

    /** where the question word at the end begins (mấy giờ, bao lâu rồi, ca nào), -1: there is none */
    private static int asking(String[] w, int e) {
        String x = w[e - 1], p = e > 1 ? w[e - 2] : "^", b = e > 2 ? w[e - 3] : "^";
        if (x.equals("rồi") && p.equals("lâu") && b.equals("bao")) return e - 3;
        if (p.equals("bao") && MUCH.contains(x) || p.equals("khi") && x.equals("nào")) return e - 2;
        if (b.equals("bao") && p.equals("nhiêu")) return e - 3;
        if (p.equals("mấy") && COUNTED.contains(x)) return e - 2;
        if (x.equals("nào")) return WHICH.contains(p) ? e - 2 : -1;
        if (x.equals("sao")) return HOW.contains(p) ? e - 2 : -1;
        if (x.equals("đâu")) return p.equals("gì") || Arrays.asList(w).subList(0, e - 1).contains("có") ? -1 : e - 1;   // có gì đâu, có đau đâu
        return x.equals("gì") || x.equals("ai") || x.equals("mấy") ? e - 1 : -1;
    }

    /** trà nóng hay trà lạnh, nằm hay ngồi: a short sentence with the same word, or two of a kind, on both sides of hay */
    private static boolean either(String[] w) {
        int e = w.length, i;
        while (e > 0 && (w[e - 1].equals("ạ") || CALL.contains(w[e - 1]))) e--;
        for (i = e - 2; i > 0 && !w[i].equals("hay"); ) i--;
        if (w.length > 12 || i < 1 || e - i > 5) return false;
        for (int j = 0; j < i; j++) if (w[j].equals("hay") || NOT_ASKED.contains(w[j]) || EITHER_NOT.contains(w[j])) return false;
        for (int j = i + 1; j < e; j++) if (w[j].equals("cũng") || w[j].equals("đều")) return false;   // trà nóng hay trà lạnh cũng được
        for (int j = Math.max(0, i - 4); j < i; j++) {
            if (w[j].equals(w[i + 1])) return true;
            for (Set<String> c : CHOICE) if (c.contains(w[j]) && c.contains(w[i + 1])) return true;
        }
        return false;
    }

    /** em không, dạ chưa: an answer; đau không, ăn chưa asks */
    private static boolean alone(String w) { return CALL.contains(w) || WE.contains(w); }

    private static String at(String[] w, int i) { return i < w.length ? w[i] : "#"; }

    private static boolean any(String[] w, int from, int to, Set<String> of) {
        for (int i = from; i < to; i++) if (of.contains(w[i])) return true;
        return false;
    }

    private static boolean inside(String[] w, int from, int to) {
        for (int i = from; i < to; i++) if (INSIDE.contains(w[i]) || i + 1 < to && INSIDE_PAIR.contains(w[i] + "_" + w[i + 1])) return true;
        return false;
    }
}
