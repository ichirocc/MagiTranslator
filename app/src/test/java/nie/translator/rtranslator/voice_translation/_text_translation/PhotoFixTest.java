package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.List;

/** magi.442: the misreadings offered for the text of a photo. */
public class PhotoFixTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    private static String show(List<PhotoFix.Candidate> l) {
        StringBuilder b = new StringBuilder();
        for (PhotoFix.Candidate c : l) b.append(b.length() > 0 ? " " : "").append(c.before).append(">").append(c.after).append(c.number ? "#" : "");
        return b.toString();
    }

    private static String changes(String line, String fixed) { return show(PhotoFix.changes(line, fixed, 0)); }

    public static void main(String[] args) {
        eq(changes("測地曲線の突分原理を使う", "測地曲線の変分原理を使う"), "突>変", "kanji");
        eq(changes("ここでお持ちください", "ここでお待ちください"), "持>待", "kanji that look alike");
        eq(changes("こちらほ入口です", "こちらは入口です"), "ほ>は", "hiragana");
        eq(changes("エレベーターのメソテナンス", "エレベーターのメンテナンス"), "ソ>ン", "katakana");
        eq(changes("デ一タを保存する", "データを保存する"), "一>ー", "a long mark read as the number one is no figure");
        eq(changes("Wi-Fiのパスワ-ドです", "Wi-Fiのパスワードです"), "->ー", "a symbol");
        eq(changes("WI-Flをご利用ください", "WI-Fiをご利用ください"), "l>i", "a letter");
        eq(changes("受付は1O時からです", "受付は10時からです"), "O>0#", "a letter for a digit is marked as a number");
        eq(changes("受付は8時からです", "受付は3時からです"), "8>3#", "a digit is marked as a number");
        eq(changes("三階の受付です", "二階の受付です"), "三>二#", "a kanji number is marked");
        eq(changes("ご注くださいませ", "ご注意くださいませ"), ">意", "a character left out");
        eq(changes("ここは撮影できます", "ここは撮影できません"), "す>せん", "a changed ending is shown, never made by itself");
        eq(changes("立入可の場所です", "立入不可の場所です"), "", "a negation is never added");
        eq(changes("1回05mgを服用", "1回0.5mgを服用"), ">.#", "a lost decimal point");
        eq(changes("体温は365度です", "体温は36.5度です"), ">.#", "a lost decimal point in a temperature");
        eq(changes("1000から開きます", "10:00から開きます"), ">:#", "a lost colon in a time");
        eq(changes("1000円です", "1,000円です"), "", "a comma in thousands is no change");
        eq(changes("りごを食べます", "りんごを食べます"), ">ん", "ん inside a word");
        eq(changes("みさんへのお願い", "みなさんへのお願い"), ">な", "な inside a word");
        eq(changes("ここを触る", "ここを触るな"), "", "a prohibition is never added");
        eq(changes("今は飲まい", "今は飲まない"), "", "ない is never added");
        eq(changes("受付は１０時です", "受付は10時です。"), "", "width and punctuation are no change");
        eq(changes("明日は休みです", "明日の営業はお休みとさせていただきます"), "", "a new wording is not used");
        eq(changes("同じ文です", "同じ文です"), "", "no change");

        String text = "お知らせ\n出火は期限までに返信\n03-1234-5678\nお持ちください、お持ちください";
        List<PhotoFix.Chunk> chunks = PhotoFix.chunks(text);
        eq(chunks.size(), 1, "one question");
        eq(chunks.get(0).prompt.endsWith("文章:\n1: お知らせ\n2: 出火は期限までに返信\n3: 03-1234-5678\n4: お持ちください、お持ちください\n"), true, "numbered lines");
        List<PhotoFix.Candidate> c = PhotoFix.candidates(text, chunks.get(0), "直しました。\n1: お知らせ\n２：出欠は期限までに返信\n3: 03-1234-5679\n4: お待ちください、お待ちください\n9: 余分");
        eq(show(c), "火>欠 持>待 持>待", "the answer's lines; a line without Japanese is left alone");
        eq(c.get(0).shownBefore + "→" + c.get(0).shownAfter, "出火は期限→出欠は期限", "shown with its surroundings");
        eq(PhotoFix.applyAll(text, c), "お知らせ\n出欠は期限までに返信\n03-1234-5678\nお待ちください、お待ちください", "all taken");
        eq(PhotoFix.applyAll(text, java.util.Collections.singletonList(c.get(2))), "お知らせ\n出火は期限までに返信\n03-1234-5678\nお持ちください、お待ちください", "only the last one taken");
        eq(PhotoFix.applyAll("ご注くださいお持ちください", PhotoFix.changes("ご注くださいお持ちください", "ご注意くださいお待ちください", 0)), "ご注意くださいお待ちください", "an added character moves nothing");

        List<PhotoFix.Char> chars = new java.util.ArrayList<>();
        String printed = "お知らせ出火は期限までに返信03-1234-5678お持ちください、お持ちください";
        for (int i = 0; i < printed.length(); i++) {
            int line = i < 4 ? 1 : i < 14 ? 2 : i < 26 ? 3 : 4;
            chars.add(new PhotoFix.Char(printed.substring(i, i + 1), line, i * 20, line * 100, i * 20 + 20, line * 100 + 20, i == 5 ? 0.42f : 0.9f));
        }
        int[] places = PhotoFix.places(text, chars);
        eq(PhotoFix.sure(chars, places, c.get(0)), 42, "ML Kit's doubt about the character");
        eq(java.util.Arrays.toString(PhotoFix.box(text, chars, places, c.get(0))), "[75, 195, 185, 225]", "the piece of the photo stays on its printed line");
        chars.remove(2);
        eq(PhotoFix.sure(chars, PhotoFix.places(text, chars), c.get(0)), 42, "a character missing in the list does not shift the others");
        eq(PhotoFix.box(text, new java.util.ArrayList<>(), PhotoFix.places(text, new java.util.ArrayList<>()), c.get(0)) == null, true, "no places, no piece");
        eq(show(PhotoFix.candidates(text, chunks.get(0), null)), "", "no answer");
        eq(show(PhotoFix.candidates(text, chunks.get(0), "読み間違いはありません。")), "", "an answer without lines");

        String day = "10:30\n看護へ報告をします\n10:30 居室でお持ちいただく\nお茶を飲む";
        PhotoFix.Chunk asked = PhotoFix.chunks(day).get(0);
        for (String form : new String[]{"2. %s\n3. %s", "2）%s\n3）%s", "(2) %s\n(3) %s", "**2:** %s\n**3:** %s", "- 2: %s\n- 3: %s", "%s\n%s", "- %s\n- %s", "1: %s\n2: %s", "7: %s\n8: %s"})
            eq(show(PhotoFix.candidates(day, asked, String.format(form, "看護へ報告をしまず", "10:30 居室でお待ちいただく"))), "す>ず 持>待", "numbered " + form.replace("\n", " "));
        eq(show(PhotoFix.candidates(day, asked, "直した結果は次のとおりです。\n全体に問題はありませんでした。")), "", "what the model says about it is no line");
        eq(PhotoFix.tally(day, asked, "1: 看護へ報告をします\n2: 10:30 居室でお待ちいただく"), "lines=3 rows=2 matched=2 unchanged=1 not usable=0", "counts for the log");

        StringBuilder paragraph = new StringBuilder();
        for (int i = 0; i < 9; i++) paragraph.append("お薬は食後に水で飲んでからお持ちください。");
        String longText = "見出し\n" + paragraph;
        String wrong = longText;
        List<PhotoFix.Candidate> everywhere = new java.util.ArrayList<>();
        for (PhotoFix.Chunk k : PhotoFix.chunks(wrong)) {
            String body = k.prompt.substring(k.prompt.indexOf("文章:\n") + 4);
            everywhere.addAll(PhotoFix.candidates(wrong, k, body.replace("お持ち", "お待ち")));
        }
        eq(PhotoFix.applyAll(wrong, everywhere), longText.replace("お持ち", "お待ち"), "a long paragraph is asked in pieces");
        eq(PhotoFix.cutShort(wrong, PhotoFix.chunks(wrong)), false, "all of it was asked");

        PhotoFix.Candidate guess = new PhotoFix.Candidate(3, "問", "門", "私の専問は数学", "私の専門は数学", false, 3);
        PhotoFix.Candidate typed = guess.typed("私の専門科は数学");
        eq(typed.start + typed.before + ">" + typed.after, "3問>門科", "what the user wrote, only the changed characters");
        eq(PhotoFix.applyAll("私の専問は数学", java.util.Arrays.asList(guess, typed)), "私の専門科は数学", "it goes before the guess at the same place");
        eq(guess.typed("私の専問は数学") == null && guess.typed(null) == null, true, "nothing written, nothing changed");
        eq(PhotoFix.applyAll("私の専問は数学", java.util.Arrays.asList(guess.typed(""))), "", "an emptied field takes the characters out");
        PhotoFix.Candidate inserted = guess.typed("私の専問では数学");
        eq(PhotoFix.applyAll("私の専問は数学", java.util.Arrays.asList(inserted)), "私の専問では数学", "a character added");
        List<PhotoFix.Char> unsure = new java.util.ArrayList<>();
        String said = "私の専問は\n10時";
        for (char ch : said.toCharArray()) if (ch != '\n') unsure.add(new PhotoFix.Char("" + ch, 1, 0, 0, 1, 1, "専問1".indexOf(ch) >= 0 ? 0.3f : 0.9f));
        List<PhotoFix.Candidate> look = PhotoFix.doubtful(said, unsure, PhotoFix.places(said, unsure), new java.util.ArrayList<>());
        eq(look.size() + look.get(0).before + look.get(0).shownBefore + look.get(1).before + look.get(1).number, "2専問私の専問は1true", "doubtful characters to be looked at");
        eq(PhotoFix.doubtful(said, unsure, PhotoFix.places(said, unsure), java.util.Arrays.asList(guess)).size(), 1, "not where a change is offered");

        PhotoFix.Candidate spaced = new PhotoFix.Candidate(5, "太", "太", " 山田太郎", " 山田太郎", false, 3);
        eq(spaced.typed(" 山田太郎") == null, true, "OK without a change");
        eq(PhotoFix.applyAll("氏名 山田太郎", java.util.Arrays.asList(spaced.typed("山田大郎"))), "氏名 山田大郎", "the space at the edge stays");
        PhotoFix.Candidate narrow = new PhotoFix.Candidate(2, "室", "室", "会議室は三", "会議室は三", false, 2).typed("会議堂は三");
        PhotoFix.Candidate wide = new PhotoFix.Candidate(4, "三", "三", "議室は三階", "議室は三階", false, 3).typed("議堂は二階");
        eq(PhotoFix.applyAll("会議室は三階奥です", java.util.Arrays.asList(narrow, wide)), "会議堂は二階奥です", "the one with more corrections, ticked second");
        eq(PhotoFix.applyAll("会議室は三階奥です", java.util.Arrays.asList(wide, narrow)), "会議堂は二階奥です", "and ticked first");
        PhotoFix.Candidate ends = new PhotoFix.Candidate(3, "は", "は", "会議室は三階奥", "会議室は三階奥", false, 3).typed("会義室は二階奥");
        for (List<PhotoFix.Candidate> both : java.util.Arrays.asList(java.util.Arrays.asList(narrow, ends), java.util.Arrays.asList(ends, narrow)))
            eq(PhotoFix.applyAll("会議室は三階奥です", both), "会義堂は二階奥です", "a character the longer one left wrong is taken from the other");
        eq(PhotoFix.applyAll("会議室は三階奥です", java.util.Arrays.asList(ends, new PhotoFix.Candidate(4, "三", "三", "は三階", "は三階", false, 1).typed("は四階"))), "会義室は二階奥です", "the same character written in two ways: once, that of the longer one");
        PhotoFix.Candidate far = new PhotoFix.Candidate(7, "で", "で", "です", "です", false, 0).typed("だす");
        eq(PhotoFix.applyAll("会議室は三階奥です", java.util.Arrays.asList(narrow, wide, far)), "会議堂は二階奥だす", "three corrections, all in the text");
        PhotoFix.Candidate one = new PhotoFix.Candidate(2, "室", "室", "議室は三階奥で", "議室は三階奥で", false, 1).typed("議室は三階の奥で");
        PhotoFix.Candidate two = new PhotoFix.Candidate(6, "奥", "奥", "は三階奥です", "は三階奥です", false, 3).typed("は三階の奥です");
        eq(PhotoFix.applyAll("会議室は三階奥です", java.util.Arrays.asList(one, two)), "会議室は三階の奥です", "written in two rows, added once");

        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 100; i++) many.append("これは写真から読み取った長めの一行の文章で、三十文字ほどあります\n");
        chunks = PhotoFix.chunks(many.toString());
        eq(chunks.size(), PhotoFix.MAX_CHUNKS, "a long page is asked in part");
        eq(PhotoFix.cutShort(many.toString(), chunks), true, "and that is known");
        boolean fits = true;
        for (PhotoFix.Chunk k : chunks) fits &= k.chars <= PhotoFix.CHUNK_CHARS;
        eq(fits, true, "each question fits the answer");
        eq(PhotoFix.chunks("980円\n03-1234").size() , 1, "a price is Japanese (円)");
        eq(PhotoFix.chunks("Wi-Fi\n1234").size(), 0, "nothing Japanese, nothing asked");

        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
