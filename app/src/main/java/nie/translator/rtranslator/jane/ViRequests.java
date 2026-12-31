package nie.translator.rtranslator.jane;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * vi->ja: 頼む文に hãy（〜してください）を足す。{@link ViNormalizer} の中で使う。
 * ベトナム語の頼む文は、動詞のうしろに giúp tôi・giùm em・hộ・với・đi を付けて言う。いまの本番の翻訳モデルはこれを、話し手が
 * する文や、別の動詞に読む: Thở sâu giúp tôi（深呼吸して）→「深呼吸が役に立ちます」、Há miệng ra đi（口を開けて）→「息を
 * 引き取っています」、Chị thay giúp em ga giường nhé（シーツを替えて）→「替えますね」。hãy を足して giúp tôi などを取ると、
 * 文の意味は変わらず、頼む文として訳せる（自作の文、2026-12-23）。済んだ文（… rồi）、たずねる文はそのままにする。
 * 話し手がする文は、逆に頼む文に読む: Để em lấy giúp bà cái khăn（私が取ります）→「取ってあげてください」、Cho tôi về nhà
 * （帰らせて）→「家まで送ってください」、Bác cho con đo nhiệt độ nhé（熱を測らせて）→「お子さんに測ってもらいますね」。
 * Em sẽ …（〜します）、Tôi … được không ạ?（〜してもいいですか）に直すと、正しく訳せる。
 */
final class ViRequests {
    private ViRequests() {}

    private static final Pattern GIUM = Patterns.of("(?<!\\p{L})(?:giùm|dùm)(?!\\p{L})");

    private static Set<String> set(String words) { return new HashSet<>(Arrays.asList(words.split(" "))); }

    // what one asks somebody to do: the sentence, or the word after anh, chị, bác, starts with it
    private static final Set<String> ASKED = set("lấy mở đóng tắt bật gọi uống ăn nằm ngồi đứng rửa đánh thay mặc cởi tháo đeo đo dọn giặt nghỉ chờ đợi nói nhìn há thở giơ nắm viết ký kí mang đem đẩy kéo "
            + "kiểm bỏ dìu đỡ gác co duỗi đút xúc bưng rót khuấy vắt lật chườm pha cài hâm lau quét gội tắm cắt đưa giữ cầm xem thử tập xoay quay nghiêng nhắm chải nuốt nhai súc ngậm nhổ khạc hít báo hỏi trả ghi đọc gửi "
            + "đặt treo xếp cất vứt đổ xả nấu hấp luộc dừng ngừng trông coi theo chăm xoa bóp bôi dán nhỏ xịt đắp kê chỉnh hạ nâng bế cõng dắt dẫn chuyển dời thả buông bấm nhấn khóa khoá sạc cắm rút mua chụp dịch "
            + "nhắc nhắn chỉ giải hướng sửa vặn tăng giảm tìm xách khiêng phơi gấp cho làm cứu giúp khám tiêm băng tính đổi nhận liên phiên dạy gắp bóc gọt thái mài tra để nhặt cạo buộc xỏ hút thoa thắt trải sấy gài dẹp cúi ngẩng bám vịn tựa xích nhích");
    private static final Set<String> LISTENER = set("anh chị bạn bác ông bà cô chú cụ"), COLLEAGUE = set("anh chị bạn");
    private static final Set<String> LISTENERS = new HashSet<>(Arrays.asList("mọi người", "các anh", "các chị", "các bạn", "các bác", "bác sĩ", "y tá"));
    private static final Set<String> SPEAKER = set("tôi em cháu con mình tớ"), PEOPLE = set("ông bà bác cụ cô chú anh chị mẹ bố ba má bé tôi em cháu con mình");
    // em bé (the baby), cháu ấy (that child), con tôi (my child): somebody else
    private static final Set<String> OTHER = set("bé ấy nó gái trai nhỏ này kia út cả tôi em anh chị ông bà bác cô chú mình");
    // bà co giật gọi cấp cứu đi: a fit, not "bend"
    private static final Set<String> SPASM = set("giật cứng thắt quắp rút cơ");
    private static final Set<String> FOR = set("giúp giùm dùm hộ"), SOFT_END = set("ạ nhé nha nhá nào nghe nghen");
    // giúp việc, giúp đỡ, hộ chiếu, bảo hộ are words of their own
    private static final Set<String> NOT_FOR = set("việc đỡ ích chiếu lý khẩu sinh tống gia"), BEFORE_HO = set("bảo giám ủng căn phù biện cứu");
    // a statement, a question or a condition
    private static final Set<String> TOLD = set("đã đang sẽ vừa chưa không chẳng hả à sao gì ai đâu mấy nếu khi thì là nãy hay thường muốn");
    // uống nước giúp hạ sốt, uống thuốc giúp tôi ngủ được: it helps to get there
    private static final Set<String> EFFECT = set("giảm tăng cải ngăn phòng duy bảo hỗ cho làm người cơ máu chúng họ các mọi tránh dễ hạ ngủ khỏe khoẻ đỡ hiểu nhớ cảm thấy đi đứng ngồi có bớt hết vui yên thoải tự sống học biết "
            + "được mau nhanh tốt ấm mát bình quên hồi thư ổn phục lưu tiêu phát"), NOT_THING = set("bệnh người các mọi nó họ chúng");
    private static final Set<String> PAST = set("hôm tối đêm sáng chiều"), GO_ALONG = set("đi ăn chơi về theo"), NOT_GO = set("rồi hãy hẵng mới cùng mà không muốn"), TURN = set("ra vào lên xuống lại dậy");
    // bác súc miệng đi ạ: what one does to oneself, asked for; bác mang cơm đi: he takes it away
    private static final Set<String> ONESELF = set("uống ăn nằm ngồi đứng rửa đánh thay mặc cởi tháo đeo đo nghỉ chờ đợi nói nhìn há thở giơ nắm viết ký kí gác co duỗi gội tắm cắt thử tập xoay quay nghiêng nuốt nhai súc ngậm nhổ hít nhắm chải lau bôi xỏ cúi ngẩng bám vịn tựa xích nhích lật nâng");

    /** "Lấy giúp em cái khăn với ạ" -> "Hãy lấy cái khăn ạ"; the text itself when nothing is asked. */
    static String rewrite(String text) {
        StringBuilder out = null;
        int n = text.length(), done = 0;
        for (int from = 0; from < n; ) {
            int to = from;
            while (to < n && ".,!?;:…\n\"”“".indexOf(text.charAt(to)) < 0) to++;
            boolean question = to < n && text.charAt(to) == '?';
            String part = text.substring(from, to), called = younger(text.substring(0, from)), asked = self(part, from == 0 || ".!?\n".indexOf(text.charAt(from - 1)) >= 0, called);
            if (asked == null && !question) asked = clause(part, called != null);
            if (asked != null) {
                if (out == null) out = new StringBuilder(n + 16);
                out.append(text, done, from).append(asked);
                done = asked.endsWith("?") && to < n && ".,?".indexOf(text.charAt(to)) >= 0 ? to + 1 : to;   // its own question mark
            }
            from = to + 1;
        }
        // the southern giùm, dùm is read as an umbrella (dù)
        return GIUM.matcher(out == null ? text : out.append(text, done, n)).replaceAll("giúp");
    }

    // what the speaker does for somebody, after để em; what the speaker wants to do, after cho tôi; what a carer asks to do, after bác cho con
    private static final Set<String> HELP = set("lấy mở đóng tắt bật gọi rửa đánh thay đo dọn giặt mang đem đẩy kéo kiểm bỏ dìu đỡ đút xúc bưng rót khuấy vắt lật chườm pha cài lau quét gội cắt đưa giữ cầm báo ghi đọc gửi đặt treo xếp cất vứt đổ nấu hấp "
            + "luộc trông chăm xoa bóp bôi dán nhỏ xịt đắp kê chỉnh hạ nâng bế cõng dắt dẫn chuyển dời bấm khóa khoá sạc cắm rút mua chụp nhắc nhắn chỉ hướng sửa vặn tăng giảm tìm xách khiêng phơi gấp làm giúp khám tiêm băng đổi liên bóc gọt thái dịch cạo nhặt");
    private static final Set<String> LET = set("nằm ngồi đứng về đi nghỉ đo thay vào ra mở đóng tắt bật gọi nói tắm rửa kiểm lau bôi thử dùng chụp hút ngủ chờ đợi"), CARE = set("đo thay kiểm lau bôi rửa tiêm băng dán cắt đỡ");
    private static final Set<String> DAY = new HashSet<>(Arrays.asList("hôm nay", "ngày mai", "sáng mai", "chiều mai", "tối mai", "sáng nay", "trưa nay", "chiều nay", "tối nay", "tuần sau", "tháng sau"));
    private static final Set<String> OPENING = set("xin hãy vui lòng làm ơn phép"), CHILD = set("con cháu"), ELDER = set("ông bà bác cụ cô chú"), TOLD_SELF = set("đã đang sẽ vừa chưa chẳng hả sao gì ai đâu mấy nếu khi thì là rồi");

    private static final Pattern YOUNGER = Patterns.of("(?<!\\p{L})(em|con|cháu) ơi\\s*,?\\s*$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** em, con, cháu when {@code before} ends by calling somebody younger (em ơi, ...): that word is then the listener and not the speaker */
    private static String younger(String before) {
        Matcher m = YOUNGER.matcher(before);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
    }

    /** "Để em lấy giúp bà cái khăn" -> "Em sẽ lấy cái khăn cho bà"; "Cho tôi về nhà" -> "Tôi về nhà được không ạ?"; {@code first}: the sentence starts here */
    private static String self(String part, boolean first, String called) {
        String body = part.trim();
        if (body.isEmpty()) return null;
        List<String> w = new ArrayList<>(Arrays.asList(body.split("\\s+"))), low = new ArrayList<>();
        for (String x : w) low.add(x.toLowerCase(Locale.ROOT));
        int size = w.size(), from = low.lastIndexOf("ơi") + 1, at = from;
        while (at < size && OPENING.contains(low.get(at))) at++;
        String listener = at < size && LISTENER.contains(low.get(at)) ? w.get(at++) : null;
        if (at + 2 >= size) return null;
        boolean let = low.get(at).equals("cho"), own = SPEAKER.contains(low.get(at)), leave = own && low.get(at + 1).equals("xin") && low.get(at + 2).equals("phép");
        if (!let && !own && !low.get(at).equals("để")) return null;
        int me = own ? at : let && low.get(at + 1).equals("phép") ? at + 2 : at + 1, verb = leave ? at + 3 : me + 1;
        if (let && verb < size && low.get(verb).equals("được")) verb++;
        if (verb >= size || !SPEAKER.contains(low.get(me))) return null;
        int last = size - 1;
        while (last > verb && (SOFT_END.contains(low.get(last)) || let && low.get(last).equals("với") && !GO_ALONG.contains(low.get(last - 1)))) last--;
        boolean may = last > verb + 1 && low.get(last).equals("không") && low.get(last - 1).equals("được");
        if (may) last -= 2;
        if (let && low.get(last).equals("với")) return null;   // cho tôi đi với: take me along
        for (int i = verb; i <= last; i++) if (TOLD_SELF.contains(low.get(i))) return null;
        if (own && low.get(verb).equals("về")) return null;   // em về trước được không ạ? is read right as it stands
        if (from > 0) called = younger(String.join(" ", low.subList(0, from)));
        if (own && !leave && !may && !low.get(me).equals(called) && offers(low, me, last)) {
            w.add(verb, "sẽ");
            return put(part, body, 0, w);
        }
        if (own) {
            // em đo huyết áp cho bà được không ạ? (may I ...), con xin phép thay tã cho bác nhé: somebody younger speaks politely
            if (leave ? !CARE.contains(low.get(verb)) : low.get(me).equals("tôi") || !may || !low.get(size - 1).equals("ạ") || !HELP.contains(low.get(verb)) && !LET.contains(low.get(verb))) return null;
            for (int i = verb + 1; i < last; i++) if ((FOR.contains(low.get(i)) || low.get(i).equals("cho")) && PEOPLE.contains(low.get(i + 1))) { w.subList(i, i + 2).clear(); last -= 2; break; }
            return joined(part, body, w, from, new ArrayList<>(w.subList(verb, last + 1)));
        }
        boolean child = CHILD.contains(low.get(me)), soft = last < size - 1;
        List<String> out = new ArrayList<>(w.subList(0, from));
        if (let) {
            if (child ? !CARE.contains(low.get(verb)) || !(soft || low.get(last).equals("chút")) || listener != null && !ELDER.contains(listener.toLowerCase(Locale.ROOT)) : !LET.contains(low.get(verb))) return null;
            return joined(part, body, w, from, w.subList(verb, last + 1));
        } else {
            int help = -1;
            for (int i = verb + 1; i <= last && help < 0; i++) if ((FOR.contains(low.get(i)) || low.get(i).equals("cho")) && (i == last || PEOPLE.contains(low.get(i + 1)))) help = i;
            if (!HELP.contains(low.get(verb)) && !(help > 0 && ASKED.contains(low.get(verb)))) return first && !child && LET.contains(low.get(verb)) ? joined(part, body, w, from, w.subList(verb, last + 1)) : null;
            out.add(child ? "em" : low.get(me).equals("em") ? "em" : "tôi");
            out.add("sẽ");
            boolean move = help > 0 && (help == last || !low.get(help).equals("cho"));   // kê gối cho bà dễ ngủ stays as it is
            String whom = listener;
            for (int i = verb; i <= last; i++) {
                if (i == help && move) { if (i < last) whom = w.get(++i); } else out.add(w.get(i));
            }
            if (move || help < 0 && listener != null) out.add(whom == null ? "cho" : "cho " + whom.toLowerCase(Locale.ROOT));
            out.addAll(w.subList(last + 1, size));
        }
        return put(part, body, from, out);
    }

    // giữ sức khỏe nhé, đưa tay ra nhé: the listener does it
    private static final Set<String> CLOSER = set("nhé nha nhá"), BODY = set("tay chân đầu mặt miệng mắt lưng người cằm lưỡi gối vai răng sức"), NOT_OFFERED = set("chỉ nhắc giữ"), DRESS = set("tắm mặc cởi đeo tháo chải");

    /** "em tắt đèn nhé": the speaker offers to do it, read as asked of the listener; "em ơi, em tắt đèn nhé" is asked */
    private static boolean offers(List<String> low, int me, int last) {
        String what = low.get(me + 1);
        int whom = low.indexOf("cho");
        boolean elder = whom > me && whom < last && ELDER.contains(low.get(whom + 1));
        if (low.get(me).equals("mình") || !CLOSER.contains(low.get(low.size() - 1)) || !(HELP.contains(what) || elder && DRESS.contains(what)) || NOT_OFFERED.contains(what) || what.equals("bỏ") && low.get(me + 2).equals("qua") || low.get(last).equals("đi")) return false;
        for (int i = me + 2; i < last; i++) if (FOR.contains(low.get(i)) && COLLEAGUE.contains(low.get(i + 1))) return false;   // em lấy giúp chị cái khăn nhé: chị asks
        return elder || last < me + 2 || !BODY.contains(low.get(me + 2));
    }

    /** the words up to {@code from}, then "tôi ... được không ạ?"; a day said last (về sớm hôm nay) goes first, or it is read as asked of the listener */
    private static String joined(String part, String body, List<String> w, int from, List<String> what) {
        List<String> out = new ArrayList<>(w.subList(0, from));
        int n = what.size();
        String day = n < 3 ? "" : what.get(n - 2).toLowerCase(Locale.ROOT) + " " + what.get(n - 1).toLowerCase(Locale.ROOT);
        if (DAY.contains(day)) { out.add(day); what = what.subList(0, n - 2); }
        out.add("tôi");
        out.addAll(what);
        out.add("được không ạ?");
        return put(part, body, from, out);
    }

    private static String put(String part, String body, int from, List<String> out) {
        String t = String.join(" ", out);
        if (from == 0 && Character.isUpperCase(body.charAt(0))) t = t.substring(0, 1).toUpperCase(Locale.ROOT) + t.substring(1);
        return part.substring(0, part.indexOf(body)) + t + part.substring(part.indexOf(body) + body.length());
    }

    // how to sit or lie, and which way: bác nằm nghiêng ạ, bác ngồi thẳng lên ạ, đeo khẩu trang vào ạ
    private static final Set<String> POSTURE = set("nghiêng ngửa sấp thẳng yên im trước sâu"), A_LITTLE = set("chút tí xíu"), STAFF = set("sĩ tá");

    /** "bác há miệng ra ạ": a direction and ạ ask for it (read as 口を開けています without hãy); without ạ it may be told of him (ông ngồi xuống) */
    private static boolean politely(List<String> low, int verb, int last, boolean who) {
        String end = low.get(last);
        if (last == verb || !ONESELF.contains(low.get(verb))) return false;
        boolean turn = false;
        for (int i = verb + 1; i <= last; i++) turn |= TURN.contains(low.get(i)) || low.get(i).equals("sang");
        return low.get(low.size() - 1).equals("ạ") ? TURN.contains(end) || who && (turn || POSTURE.contains(end)) : who && turn && A_LITTLE.contains(end);
    }

    /** nhờ anh, phiền chị, em nhờ anh ...: the index of the listener after the words that open a request, {@code from} when there are none */
    private static int opened(List<String> low, int from) {
        int i = from, n = low.size();
        if (i + 2 < n && low.get(i).equals("cho") && SPEAKER.contains(low.get(i + 1)) && low.get(i + 2).equals("nhờ")) i += 2;
        else if (i + 1 < n && (SPEAKER.contains(low.get(i)) || low.get(i).equals("làm")) && (low.get(i + 1).equals("nhờ") || low.get(i + 1).equals("phiền"))) i++;
        return i + 1 < n && (low.get(i).equals("nhờ") || low.get(i).equals("phiền")) ? i + 1 : from;
    }

    private static String clause(String part, boolean young) {
        String body = part.trim();
        if (body.isEmpty()) return null;
        List<String> w = new ArrayList<>(Arrays.asList(body.split("\\s+"))), low = new ArrayList<>();
        for (String x : w) low.add(x.toLowerCase(Locale.ROOT));
        int size = w.size(), from = low.lastIndexOf("ơi") + 1;   // chị ơi lấy giúp em ...
        if (from >= size) return null;
        int open = from;
        from = opened(low, from);
        boolean please = from > open;
        int verb = from;
        if (from + 1 < size && LISTENERS.contains(low.get(from) + " " + low.get(from + 1))) verb = from + 2;
        else if (LISTENER.contains(low.get(from))) verb = from + 1;
        boolean who = verb > from;
        if (verb >= size || !ASKED.contains(low.get(verb)) || please && !who) return null;
        int last = size - 1;
        while (last > verb && SOFT_END.contains(low.get(last))) last--;
        boolean soft = last < size - 1;
        String first = verb < last ? low.get(verb + 1) : "";
        if (low.get(last).equals("rồi") || low.get(verb).equals("co") && SPASM.contains(first) || low.get(verb).equals("để") && (first.isEmpty() || PEOPLE.contains(first) || NOT_THING.contains(first))   // để em: let me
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
            // em ơi lấy giúp chị cái khăn: the elder one speaks
            boolean elder = (young || younger(String.join(" ", low.subList(0, open))) != null) && help < last && LISTENER.contains(low.get(help + 1))
                    || !who && !please && verb == from && help < last && (low.get(help + 1).equals("chị") || low.get(help + 1).equals("anh"));   // lấy giúp chị cái khăn: chị is the one speaking
            boolean me = help < last && (elder || SPEAKER.contains(low.get(help + 1))) && !(help + 2 < size && (OTHER.contains(low.get(help + 2)) || Character.isUpperCase(w.get(help + 2).charAt(0))));
            // chị lấy giúp bà cái khăn: she does it for her; bà gấp quần áo giúp em: she does, unless a particle asks for it
            if (who && !please && !(me && (soft || with || COLLEAGUE.contains(low.get(from)) || verb == from + 2))) return null;
            boolean someone = help < last && PEOPLE.contains(low.get(help + 1)), bare = !someone && help < last && low.get(help).equals("giúp") && !low.get(help + 1).equals("với") && !low.get(help + 1).equals("cái");
            int then = someone ? help + 2 : help + 1;   // the word after giúp tôi
            if (bare && help > verb + 2 || then <= last && EFFECT.contains(low.get(then)) && (bare || !soft && !with)) return null;
            if (me) w.set(help + 1, "");
            if (me || help == last || !PEOPLE.contains(low.get(help + 1))) w.set(help, "");
            if (help + 1 == last && low.get(last).equals("cái")) w.set(last, "");   // mở cửa hộ cái
            if (with) w.set(last, "");
        } else if (with) {
            w.set(last, "");
        } else if (politely(low, verb, last, who) && !(verb == from + 2 && STAFF.contains(low.get(from + 1)))) {
            // hãy is added below; bác sĩ quay lại ạ: the doctor came back
        } else if (!please && (last == verb || !low.get(last).equals("đi") || NOT_GO.contains(low.get(last - 1)) || who && !TURN.contains(low.get(last - 1)) && !ONESELF.contains(low.get(verb)))) {
            return null;
        }
        for (int i = open; i < from; i++) w.set(i, "");
        if (please && open == 0 && Character.isUpperCase(body.charAt(0))) w.set(from, w.get(from).substring(0, 1).toUpperCase(Locale.ROOT) + w.get(from).substring(1));
        String v = w.get(verb);
        w.set(verb, verb == 0 && Character.isUpperCase(v.charAt(0)) ? "Hãy " + low.get(verb) : "hãy " + v);
        StringBuilder b = new StringBuilder(part.substring(0, part.indexOf(body)));
        for (String x : w) if (!x.isEmpty()) { if (b.length() > 0 && !Character.isWhitespace(b.charAt(b.length() - 1))) b.append(' '); b.append(x); }
        return b.append(part.substring(part.indexOf(body) + body.length())).toString();
    }
}
