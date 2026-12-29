package nie.translator.rtranslator.voice_translation._text_translation;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * magi.442: likely misreadings in the text of a photo, guessed from the sentence around them (no Android class: tested
 * on the desk). Gemini Nano writes the lines again (NanoPhotoFix); here its answer becomes a list of small changes the
 * user can take or leave. Nothing is changed without a tap: a guess that reads well can still be wrong.
 */
public final class PhotoFix {
    /** characters of the lines in one question: the answer repeats them and Nano writes at most 256 tokens */
    static final int CHUNK_CHARS = 120;
    static final int MAX_CHUNKS = 20;
    /** a longer change is a new wording, not a misread character */
    static final int MAX_CHANGE = 4;
    static final int MAX_ADDED = 2;
    static final int MAX_CANDIDATES = 12;
    /** read this surely (percent), the photo itself most likely shows this character: the writer's mistake, or none */
    static final int SURE_READING = 85;
    private static final int AROUND = 3;
    private static final String PUNCTUATION = "。、．，.,!?！？・…「」『』\"' 　:：;；()（）[]［］【】";
    /** added or taken away, these turn the sentence round */
    private static final String[] NEGATIONS = {"ぬ", "不", "無", "非", "未", "否", "禁", "可"};
    private static final String KANJI_NUMBERS = "〇一二三四五六七八九十百千万億";

    private PhotoFix() {}

    /** One change in the text: {@code before} at {@code start} becomes {@code after}. */
    public static final class Candidate {
        public final int start;
        public final String before, after;
        /** the change with the characters around it, to show */
        public final String shownBefore, shownAfter;
        /** a number is concerned: the sentence cannot tell which is right, only the paper can */
        public final boolean number;
        /** characters shown before the change */
        final int head;
        /** magi.447: written by the user with the phone's keyboard */
        boolean typed = false;

        /** Nothing is suggested: only the reading is doubtful. */
        boolean onlyDoubtful() {
            return before.equals(after);
        }

        /** What the user made of the characters shown, or null when nothing was changed. */
        Candidate typed(String written) {
            if (written == null) return null;
            //the piece may begin or end with a space of the text: it stays
            String core = shownBefore.trim();
            int lead = shownBefore.indexOf(core);
            String now = shownBefore.substring(0, lead) + written.replaceAll("\\R", " ").trim() + shownBefore.substring(lead + core.length());
            if (now.equals(shownBefore)) return null;
            int same = 0, most = Math.min(now.length(), shownBefore.length()), tail = 0;
            while (same < most && now.charAt(same) == shownBefore.charAt(same)) same++;
            while (tail < most - same && now.charAt(now.length() - 1 - tail) == shownBefore.charAt(shownBefore.length() - 1 - tail)) tail++;
            Candidate c = new Candidate(start - head + same, shownBefore.substring(same, shownBefore.length() - tail),
                    now.substring(same, now.length() - tail), shownBefore, now, number, same);
            c.typed = true;
            return c;
        }

        Candidate(int start, String before, String after, String shownBefore, String shownAfter, boolean number, int head) {
            this.start = start;
            this.before = before;
            this.after = after;
            this.shownBefore = shownBefore;
            this.shownAfter = shownAfter;
            this.number = number;
            this.head = head;
        }
    }

    /** Lines {@code from} (inclusive) to {@code to} (exclusive) of the text, asked in one question. */
    public static final class Chunk {
        final int from, to;
        public final String prompt;
        public final int chars;

        Chunk(int from, int to, String prompt, int chars) {
            this.from = from;
            this.to = to;
            this.prompt = prompt;
            this.chars = chars;
        }
    }

    static final String INSTRUCTION = "次は、写真の印刷物や手書きから文字認識で読み取った文章です。形の似た別の文字に読み間違えていることがあります。"
            + "書いた人が漢字を間違えていることもあります（専問は専門、講議は講義）。"
            + "漢字（待と持、末と未、士と土）、ひらがな（はとほ、るとろ）、カタカナ（ソとン、シとツ）、長音のーと漢数字の一、"
            + "数字とアルファベット（0とO、1とl、5とS、8とB）、記号のどれにもあります。"
            + "前後の文脈から見て明らかな間違いだけを正しい文字に直し、それ以外は一字も変えないでください。言い換えや書き足しはしないでください。"
            + "直すところがない行は、そのまま書いてください。"
            + "各行を同じ番号で「番号: 文」の形で出力し、説明は書かないでください。\n";

    /** The questions for this text; lines without Japanese only help as context. */
    public static List<Chunk> chunks(String text) {
        String[] lines = pieces(text).toArray(new String[0]);
        List<Chunk> chunks = new ArrayList<>();
        int i = 0;
        while (i < lines.length && chunks.size() < MAX_CHUNKS) {
            if (!PhotoLines.hasJapanese(lines[i])) { i++; continue; }
            int from = i, chars = 0;
            StringBuilder body = new StringBuilder();
            while (i < lines.length && (chars == 0 || chars + lines[i].length() <= CHUNK_CHARS)) {
                body.append(i - from + 1).append(": ").append(lines[i]).append('\n');
                chars += lines[i].length();
                i++;
            }
            StringBuilder prompt = new StringBuilder(INSTRUCTION);
            if (from > 0) prompt.append("前の行（参考、出力しない）: ").append(cut(lines[from - 1])).append('\n');
            if (i < lines.length) prompt.append("次の行（参考、出力しない）: ").append(cut(lines[i])).append('\n');
            chunks.add(new Chunk(from, i, prompt.append("文章:\n").append(body).toString(), chars));
        }
        return chunks;
    }

    /** The lines of the text; a paragraph too long for one question is cut, after a sentence where there is one. */
    private static List<String> pieces(String text) {
        List<String> out = new ArrayList<>();
        for (String line : PhotoLines.split(text)) {
            while (line.length() > CHUNK_CHARS) {
                int cut = CHUNK_CHARS;
                for (int i = CHUNK_CHARS; i > CHUNK_CHARS / 3; i--) if ("。！？!?、".indexOf(line.charAt(i - 1)) >= 0) { cut = i; break; }
                if (Character.isHighSurrogate(line.charAt(cut - 1))) cut--;
                out.add(line.substring(0, cut).trim());
                line = line.substring(cut).trim();
            }
            if (!line.isEmpty()) out.add(line);
        }
        return out;
    }

    /** These questions leave out the end of a very long text. */
    static boolean cutShort(String text, List<Chunk> chunks) {
        List<String> lines = pieces(text);
        for (int i = chunks.isEmpty() ? 0 : chunks.get(chunks.size() - 1).to; i < lines.size(); i++) if (PhotoLines.hasJapanese(lines.get(i))) return true;
        return false;
    }

    private static String cut(String line) {
        return line.length() <= 60 ? line : line.substring(0, 60);
    }

    /** The changes Nano's answer to this question makes, in the order of the text. */
    public static List<Candidate> candidates(String text, Chunk chunk, String answer) {
        List<Candidate> found = new ArrayList<>();
        if (answer == null) return found;
        List<String> lines = pieces(text);
        String[] answers = answers(lines, chunk, answer);
        int at = 0;
        for (int i = 0; i < chunk.to; i++) {
            String line = lines.get(i);
            int start = text.indexOf(line, at);
            if (start < 0) break;
            at = start + line.length();
            if (i >= chunk.from && answers[i - chunk.from] != null && PhotoLines.hasJapanese(line)) found.addAll(changes(line, answers[i - chunk.from], start));
        }
        return found;
    }

    /** What became of an answer, in numbers only, for the log: no offer can mean "nothing wrong", "not understood" or "worded anew". */
    static String tally(String text, Chunk chunk, String answer) {
        List<String> lines = pieces(text);
        String[] answers = answers(lines, chunk, answer);
        int rows = 0, matched = 0, same = 0, none = 0;
        for (String row : answer.split("\\R")) if (!row.trim().isEmpty()) rows++;
        for (int i = 0; i < answers.length; i++) {
            if (answers[i] == null) continue;
            matched++;
            String line = lines.get(chunk.from + i);
            if (bare(line).equals(bare(answers[i]))) same++; else if (changes(line, answers[i], 0).isEmpty()) none++;
        }
        return "lines=" + answers.length + " rows=" + rows + " matched=" + matched + " unchanged=" + same + " not usable=" + none;
    }

    /** "3: text", and the other ways a model numbers its lines: "3. text", "(3) text", "- **3:** text" */
    private static final java.util.regex.Pattern ROW = java.util.regex.Pattern.compile("[(（]?([0-9０-９]{1,3})[)）]?\\**[ 　]*[:：.．、)）]?\\**[ 　]*(.+)");
    /** so much of a line comes back in its corrected form */
    private static final double SAME_LINE = 0.7;

    /**
     * The answer for each line of the question, null where there is none. The number says which line it is, unless the
     * characters say otherwise: the numbers may be missing or counted anew, and a line may begin with a time (10:30).
     */
    private static String[] answers(List<String> lines, Chunk chunk, String answer) {
        String[] answers = new String[chunk.to - chunk.from];
        int next = 0;
        for (String raw : answer.split("\\R")) {
            String row = raw.trim().replaceFirst("^(?:[-*・>]+[ 　]+|\\*\\*)", "").trim();
            if (row.isEmpty()) continue;
            java.util.regex.Matcher m = ROW.matcher(row);
            String body = null;
            int n = -1;
            if (m.matches()) {
                body = m.group(2).trim();
                n = Integer.parseInt(Normalizer.normalize(m.group(1), Normalizer.Form.NFKC)) - 1;
            }
            boolean numbered = n >= 0 && n < answers.length && answers[n] == null;
            double by = numbered ? likeness(lines.get(chunk.from + n), body) : 0, best = 0;
            int line = -1;
            String text = null;
            for (int k = 0; k < answers.length; k++) {
                int i = (next + k) % answers.length;   //of lines that are alike the next one
                if (answers[i] != null) continue;
                String of = lines.get(chunk.from + i);
                double whole = likeness(of, row), without = body == null ? 0 : likeness(of, body);
                if (Math.max(whole, without) > best) {
                    best = Math.max(whole, without);
                    line = i;
                    text = whole >= without ? row : body;
                }
            }
            if (line >= 0 && best >= SAME_LINE && best > by + 0.2) {
                answers[line] = text;
                next = line + 1;
            } else if (numbered && row.matches("[(（]?[0-9０-９]{1,3}[)）]?\\**[ 　]*[:：.．、)）].*")) {
                answers[n] = body;
                next = n + 1;
            }
        }
        return answers;
    }

    /** 0 (nothing in common) to 1 (the same), by the characters that come in the same order. */
    private static double likeness(String a, String b) {
        String x = Normalizer.normalize(a, Normalizer.Form.NFKC), y = Normalizer.normalize(b, Normalizer.Form.NFKC);
        int[] row = new int[y.length() + 1];
        for (int i = 0; i < x.length(); i++) for (int j = 0, corner = 0; j < y.length(); j++) {
            int above = row[j + 1];
            row[j + 1] = x.charAt(i) == y.charAt(j) ? corner + 1 : Math.max(above, row[j]);
            corner = above;
        }
        return x.length() + y.length() == 0 ? 0 : 2.0 * row[y.length()] / (x.length() + y.length());
    }

    /** The small differences between a line and its corrected form; none when the line was worded anew. */
    static List<Candidate> changes(String line, String fixed, int offset) {
        int n = line.length(), m = fixed.length();
        int[][] same = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--) {
            same[i][j] = alike(line.charAt(i), fixed.charAt(j)) ? same[i + 1][j + 1] + 1 : Math.max(same[i + 1][j], same[i][j + 1]);
        }
        List<Candidate> found = new ArrayList<>();
        int i = 0, j = 0, changed = 0;
        while (i < n || j < m) {
            if (i < n && j < m && alike(line.charAt(i), fixed.charAt(j))) { i++; j++; continue; }
            int a = i, b = j;
            while ((i < n || j < m) && !(i < n && j < m && alike(line.charAt(i), fixed.charAt(j)))) {
                if (j >= m || (i < n && same[i + 1][j] >= same[i][j + 1])) i++; else j++;
            }
            String before = line.substring(a, i), after = fixed.substring(b, j);
            boolean mark = markInNumber(line, a, i, before + after);
            if (!mark && bare(before).equals(bare(after))) continue;   //only punctuation or the width of a character
            changed += Math.max(before.length(), after.length());
            if (!acceptable(before, after, line.substring(0, a), line.substring(i))) continue;
            int left = Math.max(0, a - AROUND), right = Math.min(n, i + AROUND);
            String head = line.substring(left, a), tail = line.substring(i, right);
            found.add(new Candidate(offset + a, before, after, head + before + tail, head + after + tail, mark || number(line, a, i, before, after), head.length()));
        }
        if (changed > Math.max(MAX_CHANGE, n * 3 / 10)) return Collections.emptyList();
        return found;
    }

    /** 05mg -> 0.5mg, 1000 -> 10:00: a mark between two digits makes another number (1000 -> 1,000 does not) */
    private static boolean markInNumber(String line, int from, int to, String changed) {
        if (from == 0 || to >= line.length() || !Character.isDigit(line.charAt(from - 1)) || !Character.isDigit(line.charAt(to))) return false;
        for (int i = 0; i < changed.length(); i++) if (".:．：".indexOf(changed.charAt(i)) >= 0) return true;
        return changed.length() > 1 && changed.indexOf(',') >= 0;
    }

    private static boolean acceptable(String before, String after, String head, String tail) {
        if (before.length() > MAX_CHANGE || after.length() > MAX_CHANGE) return false;
        if (!before.isEmpty() && !after.isEmpty()) return true;
        String only = before.isEmpty() ? after : before;
        if (only.length() > MAX_ADDED) return false;
        for (String word : NEGATIONS) if (only.contains(word)) return false;
        //な and ん are parts of many words (みなさん, りんご): only as a negation (触るな, 飲まない, 使えません)
        int na = only.indexOf('な');
        if (na >= 0) {
            String rest = only.substring(na + 1) + tail;
            if (rest.isEmpty() || "いくけかし。、！!".indexOf(rest.charAt(0)) >= 0) return false;
        }
        return !only.contains("ん") || !(tail.isEmpty() || (head + only).contains("せん"));
    }

    /** A figure is changed, comes or goes. 一 beside katakana is a misread ー (デ一タ), not a number. */
    private static boolean number(String line, int from, int to, String before, String after) {
        if (hasFigure(after) || hasDigit(before)) return true;
        if (!hasFigure(before)) return false;
        boolean longMark = before.equals("一") && after.equals("ー") && from > 0 && katakana(line.charAt(from - 1));
        return !longMark;
    }

    private static boolean hasDigit(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isDigit(s.charAt(i)) || "①②③④⑤⑥⑦⑧⑨⑩".indexOf(s.charAt(i)) >= 0) return true;
        return false;
    }

    private static boolean hasFigure(String s) {
        if (hasDigit(s)) return true;
        for (int i = 0; i < s.length(); i++) if (KANJI_NUMBERS.indexOf(s.charAt(i)) >= 0) return true;
        return false;
    }

    private static boolean katakana(char c) {
        return Character.UnicodeScript.of(c) == Character.UnicodeScript.KATAKANA || c == 'ー';
    }

    private static boolean alike(char a, char b) {
        return a == b || Normalizer.normalize(String.valueOf(a), Normalizer.Form.NFKC).equals(Normalizer.normalize(String.valueOf(b), Normalizer.Form.NFKC));
    }

    private static String bare(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) if (PUNCTUATION.indexOf(s.charAt(i)) < 0) b.append(s.charAt(i));
        return Normalizer.normalize(b, Normalizer.Form.NFKC);
    }

    /** One character as ML Kit read it, its box in the photo and how sure it was (0 to 1). */
    public static final class Char {
        final String text;
        final int line, left, top, right, bottom;
        final float sure;

        public Char(String text, int line, int left, int top, int right, int bottom, float sure) {
            this.text = text;
            this.line = line;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.sure = sure;
        }
    }

    /** For each place of the text the index of its character in the photo, or -1. */
    static int[] places(String text, List<Char> chars) {
        int[] at = new int[text.length()];
        java.util.Arrays.fill(at, -1);
        int next = 0;
        for (int i = 0; i < text.length(); ) {
            if (Character.isWhitespace(text.charAt(i))) { i++; continue; }
            int step = 1;
            //the two run side by side; a few characters may be missing on either side
            for (int k = next; k < Math.min(chars.size(), next + 4); k++) {
                String s = chars.get(k).text;
                if (s.isEmpty() || !text.startsWith(s, i)) continue;
                step = s.length();
                for (int n = i; n < i + step; n++) at[n] = k;
                next = k + 1;
                break;
            }
            i += step;
        }
        return at;
    }

    /** The box around the changed characters and their neighbours on the same printed line (left, top, right, bottom), or null. */
    static int[] box(String text, List<Char> chars, int[] places, Candidate c) {
        int anchor = -1;
        for (int i = Math.max(0, c.start - (c.before.isEmpty() ? 1 : 0)); i < Math.min(text.length(), c.start + Math.max(1, c.before.length())); i++) {
            if (places[i] >= 0) { anchor = places[i]; break; }
        }
        if (anchor < 0) return null;
        int[] box = null;
        int size = 0;
        for (int i = Math.max(0, c.start - AROUND); i < Math.min(text.length(), c.start + c.before.length() + AROUND); i++) {
            if (places[i] < 0) continue;
            Char p = chars.get(places[i]);
            if (p.line != chars.get(anchor).line || p.right <= p.left || p.bottom <= p.top) continue;
            size = Math.max(size, Math.min(p.right - p.left, p.bottom - p.top));
            if (box == null) box = new int[]{p.left, p.top, p.right, p.bottom};
            else box = new int[]{Math.min(box[0], p.left), Math.min(box[1], p.top), Math.max(box[2], p.right), Math.max(box[3], p.bottom)};
        }
        if (box == null) return null;
        int edge = Math.max(4, size / 4);
        return new int[]{box[0] - edge, box[1] - edge, box[2] + edge, box[3] + edge};
    }

    /** How sure ML Kit was of the least sure character that would change, in percent; -1 when not known. */
    static int sure(List<Char> chars, int[] places, Candidate c) {
        float least = 2;
        for (int i = c.start; i < c.start + c.before.length(); i++) if (places[i] >= 0) least = Math.min(least, chars.get(places[i]).sure);
        return least > 1 || least <= 0 ? -1 : Math.round(least * 100);
    }

    static int averageSure(List<Char> chars) {
        double sum = 0;
        for (Char c : chars) sum += c.sure;
        return chars.isEmpty() ? -1 : (int) Math.round(sum * 100 / chars.size());
    }

    /** below this the reading itself is doubtful, whatever the sentence says (a first value) */
    static final float DOUBTFUL = 0.5f;
    static final int MAX_DOUBTFUL = 6;

    /** magi.447: the least surely read characters no change is offered for, in the order of the text: to be looked at. */
    static List<Candidate> doubtful(String text, List<Char> chars, int[] places, List<Candidate> offered) {
        List<Candidate> found = new ArrayList<>();
        List<Float> least = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) {
            if (!doubtful(text, chars, places, i)) continue;
            int to = i + 1;
            float sure = chars.get(places[i]).sure;
            while (to < text.length() && to - i < 6 && doubtful(text, chars, places, to)) sure = Math.min(sure, chars.get(places[to++]).sure);
            boolean known = false;
            for (Candidate c : offered) known |= c.start < to && c.start + Math.max(1, c.before.length()) > i;
            if (!known) {
                int left = i, right = to;
                while (left > 0 && i - left < AROUND && text.charAt(left - 1) != '\n') left--;
                while (right < text.length() && right - to < AROUND && text.charAt(right) != '\n') right++;
                String word = text.substring(i, to), shown = text.substring(left, right);
                found.add(new Candidate(i, word, word, shown, shown, word.chars().anyMatch(Character::isDigit), i - left));
                least.add(sure);
            }
            i = to - 1;
        }
        while (found.size() > MAX_DOUBTFUL) {
            int surest = least.indexOf(Collections.max(least));
            found.remove(surest);
            least.remove(surest);
        }
        return found;
    }

    private static boolean doubtful(String text, List<Char> chars, int[] places, int i) {
        return places[i] >= 0 && chars.get(places[i]).sure < DOUBTFUL && Character.isLetterOrDigit(text.charAt(i));
    }

    /** The text with these changes of it (places of the unchanged text). */
    public static String applyAll(String text, List<Candidate> taken) {
        List<Candidate> order = new ArrayList<>();
        List<Candidate> typed = new ArrayList<>();
        for (Candidate c : taken) if (c.typed) typed.add(c);   //what the user wrote goes before a guess at the same place
        typed.sort((a, b) -> b.before.length() - a.before.length());   //of two that overlap the one with more corrections, whichever was ticked first
        for (Candidate c : typed) order.addAll(split(c));   //a character the longer one left as it was may be corrected in the other
        for (Candidate c : taken) if (!c.typed) order.add(c);
        List<Candidate> apart = new ArrayList<>();
        for (Candidate c : order) {
            boolean free = true;
            for (Candidate o : apart) free &= (c.start + c.before.length() <= o.start || o.start + o.before.length() <= c.start) && !writesAgain(c, o) && !writesAgain(o, c);
            if (free) apart.add(c);
        }
        apart.sort((a, b) -> b.start - a.start);
        for (Candidate c : apart) text = apply(text, c);   //from the end: the places before stay right
        return text;
    }

    /** What the user wrote as its single changes, without the characters between them that stayed the same. */
    private static List<Candidate> split(Candidate c) {
        String a = c.before, b = c.after;
        int n = a.length(), m = b.length();
        int[][] same = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--)
            same[i][j] = a.charAt(i) == b.charAt(j) ? same[i + 1][j + 1] + 1 : Math.max(same[i + 1][j], same[i][j + 1]);
        List<Candidate> out = new ArrayList<>();
        int i = 0, j = 0;
        while (i < n || j < m) {
            if (i < n && j < m && a.charAt(i) == b.charAt(j)) { i++; j++; continue; }
            int from = i, start = j;
            while ((i < n || j < m) && !(i < n && j < m && a.charAt(i) == b.charAt(j))) {
                if (j >= m || (i < n && same[i + 1][j] >= same[i][j + 1])) i++; else j++;
            }
            out.add(new Candidate(c.start + from, a.substring(from, i), b.substring(start, j), c.shownBefore, c.shownAfter, c.number, c.head));
        }
        return out;
    }

    /** The same character written in two rows: added at one place twice, or added beside a change that already has it. */
    private static boolean writesAgain(Candidate in, Candidate o) {
        if (!in.before.isEmpty()) return false;
        if (o.before.isEmpty()) return in.start == o.start;
        return (in.start == o.start && o.after.startsWith(in.after)) || (in.start == o.start + o.before.length() && o.after.endsWith(in.after));
    }

    /** The text with this change. */
    private static String apply(String text, Candidate c) {
        return text.substring(0, c.start) + c.after + text.substring(c.start + c.before.length());
    }
}
