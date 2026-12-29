package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** magi.445: handwriting as people write: crossed out, corrected, slanted, mixed with print, in columns. */
public class PhotoMarksTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    /** a line of characters {@code size} wide; "_" is an empty place */
    private static PhotoMarks.Row row(int block, String text, int left, int top, int size) {
        List<PhotoFix.Char> chars = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) != '_') chars.add(new PhotoFix.Char(text.substring(i, i + 1), 1, left + i * size, top, left + (i + 1) * size, top + size, 0.9f));
        return new PhotoMarks.Row(block, new PhotoLines.Line(text.replaceAll("_+", " "), left, top, left + text.length() * size, top + size), chars);
    }

    private static PhotoMarks.Row strike(PhotoMarks.Row r, int from, int to) {
        for (int i = from; i <= to; i++) r.struck[i] = true;
        return r;
    }

    private static String text(List<PhotoMarks.Row> rows) {
        return PhotoLines.join(PhotoMarks.blocks(rows)).replace("\n", "/");
    }

    private static List<PhotoFix.Char> sure(String text, float... sure) {
        List<PhotoFix.Char> l = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) l.add(new PhotoFix.Char(text.substring(i, i + 1), 1, i * 40, 0, i * 40 + 40, 40, sure[Math.min(i, sure.length - 1)]));
        return l;
    }

    private static String parts(List<PhotoFix.Char> c, boolean own) {
        StringBuilder b = new StringBuilder();
        for (int[] p : PhotoParts.of(c, own)) b.append(p[0]).append('-').append(p[1]).append(' ');
        return b.toString().trim();
    }

    /** a strip with a "character" (a cross and a box) in every 60 pixels */
    private static int[] strip(int width) {
        int[] p = new int[width * PhotoInk.HEIGHT];
        Arrays.fill(p, 0xF0F0F0);
        for (int x = 0; x < width; x++) for (int y = 10; y < 54; y++) {
            int k = x % 60;
            if (k > 8 && k < 50 && (Math.abs(k - 29) < 2 || y > 14 && y < 18 && k > 14 || y > 46 && y < 50 && k < 44)) p[y * width + x] = 0x303030;
        }
        return p;
    }

    private static void stroke(int[] p, int width, int from, int to, int y, int color) {
        for (int x = from; x < to; x++) for (int d = 0; d < 3; d++) p[(y + d) * width + x] = color;
    }

    private static String spans(int[] p, int width) {
        StringBuilder b = new StringBuilder();
        for (PhotoInk.Span s : PhotoInk.takenBack(p, width)) b.append(s.black ? "black " : s.unsure ? "perhaps " : "crossed ").append(Math.round(s.from / 30f)).append('-').append(Math.round(s.to / 30f)).append(' ');
        return b.toString().trim();
    }

    /** 40 pixel characters on a slanted line {@code below} the first */
    private static PhotoMarks.Row slanted(String text, int below, double degrees) {
        double cos = Math.cos(Math.toRadians(degrees)), sin = Math.sin(Math.toRadians(degrees)), len = text.length() * 40;
        double[][] at = {{0, below}, {len, below}, {len, below + 40}, {0, below + 40}};
        float[] c = new float[8];
        double l = 1e9, t = 1e9, r = -1e9, b = -1e9;
        for (int i = 0; i < 4; i++) {
            double x = 500 + at[i][0] * cos - at[i][1] * sin, y = 500 + at[i][0] * sin + at[i][1] * cos;
            c[2 * i] = (float) x; c[2 * i + 1] = (float) y;
            l = Math.min(l, x); r = Math.max(r, x); t = Math.min(t, y); b = Math.max(b, y);
        }
        List<PhotoFix.Char> chars = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) {
            double x = 500 + (i * 40 + 20) * cos - (below + 20) * sin, y = 500 + (i * 40 + 20) * sin + (below + 20) * cos;
            chars.add(new PhotoFix.Char(text.substring(i, i + 1), 1, (int) x - 20, (int) y - 20, (int) x + 20, (int) y + 20, 0.9f));
        }
        return new PhotoMarks.Row(1, new PhotoLines.Line(text, (int) l, (int) t, (int) r, (int) b), chars, c);
    }

    private static List<PhotoLevel.Slant> slants(double... degrees) {
        List<PhotoLevel.Slant> l = new ArrayList<>();
        for (int i = 0; i < degrees.length; i++) l.add(new PhotoLevel.Slant(500, 100 + i * 100, degrees[i], 800));
        return l;
    }

    public static void main(String[] args) {
        PhotoMarks.Result r = PhotoMarks.apply(PhotoMarks.split(Arrays.asList(strike(row(1, "会議は月曜日です", 0, 100, 40), 3, 5))));
        eq(text(r.rows), "会議はです", "crossed out characters are left out");
        eq(r.removed.toString(), "[月曜日]", "and named");
        r = PhotoMarks.apply(PhotoMarks.split(Arrays.asList(row(1, "火曜日", 125, 72, 24), strike(row(1, "会議は月曜日です", 0, 100, 40), 3, 5))));
        eq(text(r.rows), "会議は火曜日です", "a small correction above takes their place");
        eq(r.removed.toString(), "[月曜日→火曜日]", "and is named");
        eq(PhotoMarks.chars(r.rows).size(), 8, "the characters go with the text");
        r = PhotoMarks.apply(PhotoMarks.split(Arrays.asList(row(1, "持ち物は水筒です", 0, 40, 40), strike(row(1, "会議は月曜日です", 0, 100, 40), 3, 5))));
        eq(text(r.rows), "持ち物は水筒です/会議はです", "the line above is no correction");
        r = PhotoMarks.apply(PhotoMarks.split(Arrays.asList(strike(row(1, "取り消し", 0, 0, 40), 0, 3), row(1, "残る文です", 0, 60, 40))));
        eq(text(r.rows), "残る文です", "a whole line crossed out");
        r = PhotoMarks.apply(PhotoMarks.split(Arrays.asList(row(1, "かいぎ", 0, 80, 18), row(1, "会議は月曜日です", 0, 100, 40))));
        eq(text(r.rows), "会議は月曜日です", "furigana are no sentence");
        r = PhotoMarks.apply(PhotoMarks.split(Arrays.asList(row(1, "メモ", 0, 40, 40), row(1, "会議は月曜日です", 0, 100, 40))));
        eq(text(r.rows), "メモ/会議は月曜日です", "kana as large as the text are");
        r = PhotoMarks.apply(PhotoMarks.split(Arrays.asList(row(1, "トル", 125, 40, 40), row(1, "改行", 0, 0, 40))));
        eq(text(r.rows), "トル/改行", "proofreading words are read like any other");

        eq(text(PhotoMarks.split(Arrays.asList(row(1, "品名____数量", 0, 0, 40), row(1, "牛乳____二本", 0, 60, 40), row(1, "食パン___一袋", 0, 120, 40)))), "品名/数量/牛乳/二本/食パン/一袋", "cells stay row by row");
        eq(text(PhotoMarks.split(Arrays.asList(row(1, "お_知_ら_せ", 0, 0, 40)))), "お 知 ら せ", "a heading spread out evenly stays whole");
        eq(text(PhotoMarks.split(Arrays.asList(row(1, "左の段の一行目は長く___右の段の一行目は長く", 0, 0, 40), row(1, "左の段の二行目が続き___右の段の二行目が続き", 0, 60, 40),
                row(1, "左の段の三行目です。___右の段の三行目です。", 0, 120, 40)))), "左の段の一行目は長く左の段の二行目が続き左の段の三行目です。/右の段の一行目は長く右の段の二行目が続き右の段の三行目です。", "two columns are read one after the other");
        eq(PhotoLines.join(Arrays.asList(Arrays.asList(new PhotoLines.Line("お名前をここに書いてください、", 0, 0, 600, 40), new PhotoLines.Line("山田太郎と家族三人です", 0, 60, 700, 150)))).contains("\n"), true, "large handwriting under print is another item");
        eq(PhotoLines.join(Arrays.asList(Arrays.asList(new PhotoLines.Line("水を温めて蒸発させると、", 0, 0, 480, 40), new PhotoLines.Line("→体積が増える", 0, 50, 300, 90)))).contains("\n"), true, "an arrow starts an item");

        eq(parts(sure("氏名山田太郎", 0.95f, 0.95f, 0.5f, 0.4f, 0.9f, 0.6f), false), "2-5", "only the handwriting after the print is read again");
        eq(parts(sure("氏名住所電話番号は次", 0.95f, 0.3f, 0.95f, 0.95f, 0.95f, 0.95f, 0.95f, 0.3f, 0.95f), false), "1-1 7-7", "two pieces of one line");
        eq(parts(sure("よく読めた", 0.95f), true), "", "a line read surely stays, level or not");
        eq(parts(sure("斜めの一行です", 0.95f, 0.5f, 0.9f), true), "0-6", "a doubtful line lying its own way is read again whole");
        eq(PhotoParts.better(sure("山由", 0.5f), sure("山田", 0.9f)), true, "the surer reading is taken");
        eq(PhotoParts.better(sure("山由", 0.5f), sure("山田", 0.52f)), false, "hardly surer: not taken");
        eq(PhotoParts.better(sure("10時", 0.6f), sure("16時", 0.7f)), false, "a number needs more");
        eq(PhotoParts.better(sure("山田太郎", 0.5f), sure("ABCD", 0.9f)), false, "turned characters read as letters are not taken");
        eq(PhotoParts.replaced(row(1, "氏名__山由", 0, 0, 40), 3, 3, sure("田", 0.9f)).line.text, "氏名 山田", "only the piece is replaced");
        eq(Arrays.toString(PhotoParts.corners(new float[]{0, 0, 200, 0, 200, 40, 0, 40}, sure("あいうえお", 1f).subList(2, 4))), "[80.0, 0.0, 160.0, 0.0, 160.0, 40.0, 80.0, 40.0]", "the corners of the piece");

        eq(PhotoParts.replaced(row(1, "10_20_30", 0, 0, 40), 0, 5, sure("102050", 0.9f)).line.text, "10 20 50", "the spaces inside a piece stay");
        PhotoMarks.Row gap = row(1, "品名単価____数量合計", 0, 0, 40);
        List<PhotoFix.Char> unsure = new ArrayList<>();
        for (PhotoFix.Char c : gap.chars) unsure.add(new PhotoFix.Char(c.text, 1, c.left, c.top, c.right, c.bottom, 0.4f));
        StringBuilder cut = new StringBuilder();
        for (int[] q : PhotoParts.of(new PhotoMarks.Row(1, gap.line, unsure), false)) cut.append(q[0]).append('-').append(q[1]).append(' ');
        eq(cut.toString().trim(), "0-3 4-7", "no piece reaches over the gap of a table");
        for (double degrees : new double[]{8, -8}) eq(text(PhotoMarks.apply(PhotoMarks.split(Arrays.asList(slanted("よろしく", 0, degrees), slanted("来週月曜日会議中止連絡事項確認", 60, degrees)))).rows).contains("よろしく"), true, "slanted " + degrees + ": a kana line is no furigana");
        eq(text(PhotoMarks.apply(PhotoMarks.split(Arrays.asList(row(1, "Xあいう", 0, 0, 40)))).rows), "Xあいう", "latin and kana");

        eq(PhotoLevel.page(slants(0.5, -0.4, 0.8, 0.2), 1000, 800) == null, true, "a level page stays");
        PhotoLevel.Page p = PhotoLevel.page(slants(10, 10.3, 9.8, 10.1), 1000, 800);
        eq(p != null && Math.abs(Math.toDegrees(Math.atan2(p.from[3] - p.from[1], p.from[2] - p.from[0])) - 10) < 0.5, true, "a slanted page is turned back");
        p = PhotoLevel.page(slants(-6, -4, -2, 0, 2, 4, 6), 1000, 800);
        eq(p != null && p.from[1] > p.from[3] && p.from[7] < p.from[5], true, "lines running together are made parallel");
        eq(p.from[1] <= 0 && p.from[3] <= 0 && p.from[5] >= 800 && p.from[7] >= 800, true, "and no corner of the photo is cut off");
        eq(PhotoLevel.page(slants(8, -5, 3, -9, 12, 0), 1000, 800) == null, true, "handwriting going all ways: no correction of the page");
        eq(PhotoLevel.page(slants(6, 6.2, 5.9, 6.1, -4, 6), 1000, 800) != null, true, "one handwritten line does not spoil the print");

        //a screen photographed from the side, turned by a step of 30 degrees: no two lines are parallel
        double[] screen = {10, 14, 12, 7.5, 10, 12.4, 7.6, 11.5, 14, 9.7, 12.4, 9.9};
        p = PhotoLevel.page(slants(screen), 1000, 1300);
        eq(p != null, true, "a screen seen from the side is laid level");
        eq(p != null && p.degrees > 8 && p.degrees < 15, true, "by about the slant of its lines");
        double[] level = screen.clone();
        for (int i = 0; i < level.length; i++) level[i] -= 11;
        eq(PhotoLevel.page(slants(level), 1000, 1300) == null, true, "the same lines about the level stay: nothing is gained");
        eq(PhotoLevel.page(slants(20, 5, 12, 25, 8, 15), 1000, 800) == null, true, "steep handwriting going all ways is left");
        eq(PhotoLevel.better(100, 92, 12), true, "far askew: level is taken when it reads nearly as well");
        eq(PhotoLevel.better(100, 85, 12), false, "not when it reads worse");
        eq(PhotoLevel.better(100, 92, 3), false, "a little askew: only when it reads as well");

        int w = 600;
        eq(spans(strip(w), w), "", "plain writing");
        int[] s = strip(w);
        stroke(s, w, 180, 360, 26, 0x303030);
        stroke(s, w, 182, 358, 37, 0x303030);
        eq(spans(s, w), "crossed 6-12", "two lines through three characters");
        s = strip(w);
        stroke(s, w, 180, 300, 26, 0x303030);
        stroke(s, w, 180, 360, 37, 0x303030);
        eq(spans(s, w), "crossed 6-10", "one of the two goes on into a stroke of the next character: that one stays");
        s = strip(w);
        for (int y = 6; y < 58; y++) for (int x = 180; x < 360; x++) s[y * w + x] = (y / 3 == 8 || y / 3 == 12) && x % 60 > 14 && x % 60 < 44 ? 0xF0F0F0 : 0x303030;
        eq(spans(s, w).contains("crossed") || spans(s, w).contains("black"), false, "white writing on a dark box is not crossed out: " + spans(s, w));
        s = strip(w);
        stroke(s, w, 180, 360, 30, 0x303030);
        eq(spans(s, w), "perhaps 6-12", "one dark line is only asked about");
        PhotoMarks.Row m = row(1, "会議は月曜日です", 0, 100, 40);
        for (int i = 3; i <= 5; i++) m.maybe[i] = true;
        r = PhotoMarks.apply(PhotoMarks.split(Arrays.asList(m)));
        eq(text(r.rows) + r.removed + PhotoMarks.maybe(Arrays.asList(m)), "会議は月曜日です[][月曜日]", "it stays in the text until then");
        eq(text(PhotoMarks.apply(PhotoMarks.withMaybe(PhotoMarks.split(Arrays.asList(m)))).rows), "会議はです", "and can be left out");
        eq(PhotoMarks.withMaybe(Arrays.asList(row(1, "普通", 0, 0, 40))) == null, true, "nothing doubtful, nothing asked");
        s = strip(w);
        stroke(s, w, 180, 360, 30, 0xC8282D);
        eq(spans(s, w), "crossed 6-12", "one red line, as in proofreading");
        s = strip(w);
        stroke(s, w, 180, 360, 55, 0x303030);
        stroke(s, w, 180, 360, 61, 0x303030);
        eq(spans(s, w), "", "a double underline takes nothing back");
        s = strip(w);
        stroke(s, w, 180, 360, 57, 0xC8282D);
        eq(spans(s, w), "", "a red underline neither");
        s = strip(w);
        for (int y = 6; y < 58; y++) for (int x = 180; x < 360; x++) if (s[y * w + x] == 0xF0F0F0) s[y * w + x] = 0xF0A0C0;
        eq(spans(s, w), "", "nor a pink marker");
        s = strip(w);
        for (int y = 6; y < 58; y++) for (int x = 180; x < 300; x++) s[y * w + x] = 0x303030;
        eq(spans(s, w), "black 6-10", "blacked out");

        s = strip(w);
        for (int i = 0; i < s.length; i++) s[i] = 0xFFFFFF - s[i];
        eq(spans(s, w), "", "white on a blackboard");
        stroke(s, w, 180, 360, 26, 0xE0E0E0);
        stroke(s, w, 182, 358, 37, 0xE0E0E0);
        eq(spans(s, w), "crossed 6-12", "crossed out on a blackboard");

        int lw = 100, lh = 70;   //paper of 240, half of it in a shadow of 80, a dark stroke through both
        int[] px = new int[lw * lh];
        for (int i = 0; i < px.length; i++) px[i] = (i / lw >= 40 && i / lw < 43 ? 0x010101 : 0x030303) * (i % lw < 50 ? 80 : 26);
        PhotoLight light = new PhotoLight(lw, lh);
        for (int y = 0; y < lh; y += PhotoLight.CELL) light.measure(Arrays.copyOfRange(px, y * lw, Math.min(px.length, (y + PhotoLight.CELL) * lw)), Math.min(PhotoLight.CELL, lh - y), y / PhotoLight.CELL);
        light.smooth();
        light.even(px, lh, 0);
        eq((px[5 * lw + 2] & 255) > 225 && (px[5 * lw + 97] & 255) > (px[41 * lw + 97] & 255) * 2 && (px[5 * lw + 97] & 255) > 110, true, "the shadow gets lighter, the writing stays dark");

        eq(text(PhotoMarks.withoutRules(Arrays.asList(row(1, "|トイレに行く|", 0, 0, 20)))), "トイレに行く", "the rules beside a cell");
        eq(text(PhotoMarks.withoutRules(Arrays.asList(row(1, "|3:15から", 0, 0, 20)))), "|3:15から", "beside a figure it may be a 1");
        eq(text(PhotoMarks.withoutRules(Arrays.asList(row(1, "|_4:40より", 0, 0, 20)))), "4:40より", "with a gap it is the rule");
        eq(text(PhotoMarks.withoutRules(Arrays.asList(row(1, "13|15", 0, 0, 20)))), "13|15", "inside it stays");
        PhotoMarks.Row crossed = PhotoMarks.withoutRules(Arrays.asList(strike(row(1, "|あいう", 0, 0, 20), 2, 2))).get(0);
        eq(Arrays.toString(crossed.struck) + crossed.line.left, "[false, true, false]20", "what was crossed out stays with its character");
        int[] red = {0xFFD02020, 0xFF202020, 0xFFFFFFFF, 0xFF2040D0};
        eq(PhotoLight.red(red, 4), 1, "one red pixel");
        PhotoLight.darkenRed(red, 4);
        eq((red[0] & 255) == 32 && (red[1] & 255) == 32 && (red[2] & 255) == 255, true, "red as dark as black, the paper white");

        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
