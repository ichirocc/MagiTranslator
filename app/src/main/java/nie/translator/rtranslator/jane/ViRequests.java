package nie.translator.rtranslator.jane;

import java.util.*;

/**
 * vi->ja: 頼む文に hãy（〜してください）を足す。{@link ViNormalizer} の中で使う。
 * ベトナム語の頼む文は、動詞のうしろに giúp tôi・giùm em・hộ・với・đi を付けて言う。いまの本番の翻訳モデルはこれを、話し手が
 * する文や、別の動詞に読む: Thở sâu giúp tôi（深呼吸して）→「深呼吸が役に立ちます」、Há miệng ra đi（口を開けて）→「息を
 * 引き取っています」、Chị thay giúp em ga giường nhé（シーツを替えて）→「替えますね」。hãy を足して giúp tôi などを取ると、
 * 文の意味は変わらず、頼む文として訳せる（自作の文、2026-12-23）。
 * 話し手がする文（Để em lấy giúp bà）、済んだ文（… rồi）、たずねる文はそのままにする。
 */
final class ViRequests {
    private ViRequests() {}

    private static Set<String> set(String words) { return new HashSet<>(Arrays.asList(words.split(" "))); }

    // what one asks somebody to do: the sentence, or the word after anh, chị, bác, starts with it
    private static final Set<String> ASKED = set("lấy mở đóng tắt bật gọi uống ăn nằm ngồi đứng rửa đánh thay mặc cởi tháo đeo đo dọn giặt nghỉ chờ đợi nói nhìn há thở giơ nắm viết ký kí mang đem đẩy kéo "
            + "kiểm bỏ dìu đỡ gác co duỗi đút xúc bưng rót khuấy vắt lật chườm pha cài hâm lau quét gội tắm cắt đưa giữ cầm xem thử tập xoay quay nghiêng nuốt nhai súc ngậm nhổ khạc hít báo hỏi trả ghi đọc gửi "
            + "đặt treo xếp cất vứt đổ nấu hấp luộc dừng ngừng trông coi theo chăm xoa bóp bôi dán nhỏ xịt đắp kê chỉnh hạ nâng bế cõng dắt dẫn chuyển dời thả buông bấm nhấn khóa khoá sạc cắm rút mua chụp dịch "
            + "nhắc nhắn chỉ giải hướng sửa vặn tăng giảm tìm xách khiêng phơi gấp cho làm cứu giúp khám tiêm băng tính đổi nhận liên phiên dạy gắp bóc gọt thái để");
    private static final Set<String> LISTENER = set("anh chị bạn bác ông bà cô chú cụ"), COLLEAGUE = set("anh chị bạn");
    private static final Set<String> LISTENERS = new HashSet<>(Arrays.asList("mọi người", "các anh", "các chị", "các bạn", "các bác", "bác sĩ", "y tá"));
    private static final Set<String> SPEAKER = set("tôi em cháu con mình tớ"), PEOPLE = set("ông bà bác cụ cô chú anh chị mẹ bố ba má bé tôi em cháu con mình");
    // em bé (the baby), cháu ấy (that child), con tôi (my child): somebody else
    private static final Set<String> OTHER = set("bé ấy nó gái trai nhỏ này kia út cả tôi em anh chị ông bà bác cô chú mình");
    private static final Set<String> FOR = set("giúp giùm dùm hộ"), SOFT_END = set("ạ nhé nha nhá nào nghe nghen");
    // giúp việc, giúp đỡ, hộ chiếu, bảo hộ are words of their own
    private static final Set<String> NOT_FOR = set("việc đỡ ích chiếu lý khẩu sinh tống gia"), BEFORE_HO = set("bảo giám ủng căn phù biện cứu");
    // a statement, a question or a condition
    private static final Set<String> TOLD = set("đã đang sẽ vừa chưa không chẳng hả à sao gì ai đâu mấy nếu khi thì là nãy hay thường muốn");
    // khớp gối 90 độ giúp giảm căng cứng: it helps to do something
    private static final Set<String> HELPS = set("giảm tăng cải ngăn phòng duy bảo hỗ cho làm người cơ máu chúng họ các mọi tránh dễ ích"), NOT_THING = set("bệnh người các mọi nó họ chúng");
    private static final Set<String> PAST = set("hôm tối đêm sáng chiều"), GO_ALONG = set("đi ăn chơi về theo"), TURN = set("ra vào lên xuống lại dậy");

    /** "Lấy giúp em cái khăn với ạ" -> "Hãy lấy cái khăn ạ"; the text itself when nothing is asked. */
    static String rewrite(String text) {
        StringBuilder out = null;
        int n = text.length(), done = 0;
        for (int from = 0; from < n; ) {
            int to = from;
            while (to < n && ".,!?;:…\n\"”“".indexOf(text.charAt(to)) < 0) to++;
            String asked = to < n && text.charAt(to) == '?' ? null : clause(text.substring(from, to));
            if (asked != null) {
                if (out == null) out = new StringBuilder(n + 8);
                out.append(text, done, from).append(asked);
                done = to;
            }
            from = to + 1;
        }
        return out == null ? text : out.append(text, done, n).toString();
    }

    private static String clause(String part) {
        String body = part.trim();
        if (body.isEmpty()) return null;
        List<String> w = new ArrayList<>(Arrays.asList(body.split("\\s+"))), low = new ArrayList<>();
        for (String x : w) low.add(x.toLowerCase(Locale.ROOT));
        int size = w.size(), from = low.lastIndexOf("ơi") + 1;   // chị ơi lấy giúp em ...
        if (from >= size) return null;
        int verb = from;
        if (from + 1 < size && LISTENERS.contains(low.get(from) + " " + low.get(from + 1))) verb = from + 2;
        else if (LISTENER.contains(low.get(from))) verb = from + 1;
        boolean who = verb > from;
        if (verb >= size || !ASKED.contains(low.get(verb))) return null;
        int last = size - 1;
        while (last > verb && SOFT_END.contains(low.get(last))) last--;
        boolean soft = last < size - 1;
        String first = verb < last ? low.get(verb + 1) : "";
        if (low.get(last).equals("rồi") || low.get(verb).equals("để") && (first.isEmpty() || PEOPLE.contains(first) || NOT_THING.contains(first))   // để em: let me
                || low.get(verb).equals("làm") && first.equals("ơn")) return null;
        boolean whether = false;   // xem có sốt không: whether, not a question
        for (int i = verb; i <= last; i++) {
            String x = low.get(i);
            if (x.equals("xem") || x.equals("coi")) whether = true;
            else if (i > verb && TOLD.contains(x) && !(whether && (x.equals("không") || x.equals("chưa"))) || x.equals("qua") && PAST.contains(low.get(i - 1))) return null;
        }

        int help = -1;
        for (int i = verb + 1; i <= last && help < 0; i++)
            if (FOR.contains(low.get(i)) && !(i < last && NOT_FOR.contains(low.get(i + 1))) && !(low.get(i).equals("hộ") && BEFORE_HO.contains(low.get(i - 1)))) help = i;
        boolean with = last > verb && low.get(last).equals("với") && !(low.get(verb).equals("cho") && GO_ALONG.contains(low.get(last - 1)));
        if (help > 0) {
            boolean me = help < last && SPEAKER.contains(low.get(help + 1)) && !(help + 2 < size && (OTHER.contains(low.get(help + 2)) || Character.isUpperCase(w.get(help + 2).charAt(0))));
            // chị lấy giúp bà cái khăn: she does it for her; bà gấp quần áo giúp em: she does, unless a particle asks for it
            if (who && !(me && (soft || with || COLLEAGUE.contains(low.get(from)) || verb == from + 2))) return null;
            boolean bare = !me && help < last && low.get(help).equals("giúp") && !low.get(help + 1).equals("với") && !low.get(help + 1).equals("cái") && !PEOPLE.contains(low.get(help + 1));
            if (bare && (help > verb + 2 || HELPS.contains(low.get(help + 1)))) return null;
            if (me) w.set(help + 1, "");
            if (me || help == last || !PEOPLE.contains(low.get(help + 1))) w.set(help, "");
            if (help + 1 == last && low.get(last).equals("cái")) w.set(last, "");   // mở cửa hộ cái
            if (with) w.set(last, "");
        } else if (with) {
            w.set(last, "");
        } else if (last == verb || !low.get(last).equals("đi") || low.get(last - 1).equals("rồi") || who && !TURN.contains(low.get(last - 1))) {
            return null;
        }
        String v = w.get(verb);
        w.set(verb, verb == 0 && Character.isUpperCase(v.charAt(0)) ? "Hãy " + low.get(verb) : "hãy " + v);
        StringBuilder b = new StringBuilder(part.substring(0, part.indexOf(body)));
        for (String x : w) if (!x.isEmpty()) { if (b.length() > 0 && !Character.isWhitespace(b.charAt(b.length() - 1))) b.append(' '); b.append(x); }
        return b.append(part.substring(part.indexOf(body) + body.length())).toString();
    }
}
