package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** Where a manual recording is cut into parts while the speaker goes on (simultaneous translation). Plain Java. */
public class PhraseSplitTest {
    static int failures = 0;

    static void yes(boolean c, String what) {
        if (c) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    /**
     * Replays a talk on the recorder's rule, 32 ms blocks: speech[i] says whether block i holds near speech.
     * Returns the part lengths in blocks, the last one (the recording's end) negative when it is silence only.
     */
    static java.util.List<Integer> replay(boolean[] speech) {
        final int rate = 16000, block = 512;
        long t0 = 1_000_000, lastSpeech = 0, lastCut = 0;
        int partStart = 0;
        java.util.List<Integer> parts = new java.util.ArrayList<>();
        for (int i = 0; i < speech.length; i++) {
            long now = t0 + i * 32L;
            if (speech[i]) lastSpeech = now;
            if (lastSpeech != 0 && now - lastSpeech > PhraseSplit.END_PAUSE_MILLIS) {
                parts.add(PhraseSplit.saidSinceCut(lastSpeech, lastCut) ? i - partStart : -(i - partStart));
                return parts;
            }
            if (PhraseSplit.shouldCut(now, lastSpeech, lastCut, (i - partStart) * block, rate)) {
                parts.add(i - partStart);
                lastCut = now;
                partStart = i - PhraseSplit.leadInSamples((i - partStart) * block, rate) / block;
            }
        }
        parts.add(speech.length - partStart);
        return parts;
    }

    /** as replay, with the recognizer busy: after the first part, one part stays in flight for the whole talk and a
     *  second one is waiting (the gate is closed) until the recording ends */
    static java.util.List<Integer> replayGated(boolean[] speech) {
        final int rate = 16000, block = 512;
        long t0 = 1_000_000, lastSpeech = 0, lastCut = 0;
        int partStart = 0, inFlight = 0;
        java.util.List<Integer> parts = new java.util.ArrayList<>();
        for (int i = 0; i < speech.length; i++) {
            long now = t0 + i * 32L;
            if (speech[i]) lastSpeech = now;
            if (lastSpeech != 0 && now - lastSpeech > PhraseSplit.END_PAUSE_MILLIS) {
                parts.add(PhraseSplit.saidSinceCut(lastSpeech, lastCut) ? i - partStart : -(i - partStart));
                return parts;
            }
            if (PhraseSplit.shouldCut(now, lastSpeech, lastCut, (i - partStart) * block, rate) && PhraseSplit.mayCut(inFlight, now, now)) {
                parts.add(i - partStart);
                inFlight += 2;   // slow: the first part and its translation are still running at the next pause
                lastCut = now;
                partStart = i - PhraseSplit.leadInSamples((i - partStart) * block, rate) / block;
            }
        }
        parts.add(speech.length - partStart);
        return parts;
    }

    /** blocks of 32 ms: speech for s ms, then silence for q ms, repeated */
    static boolean[] talk(int[]... pieces) {
        java.util.List<Boolean> b = new java.util.ArrayList<>();
        for (int[] p : pieces) {
            for (int i = 0; i < p[0] / 32; i++) b.add(true);
            for (int i = 0; i < p[1] / 32; i++) b.add(false);
        }
        boolean[] out = new boolean[b.size()];
        for (int i = 0; i < out.length; i++) out[i] = b.get(i);
        return out;
    }

    public static void main(String[] args) {
        // three sentences with 1 s pauses, then the speaker stops: three parts, the end is silence only
        java.util.List<Integer> p = replay(talk(new int[]{5000, 1200}, new int[]{4500, 1200}, new int[]{6000, 2000}));
        yes(p.size() == 4 && p.get(3) < 0, "three sentences -> three parts, the silence after the last is not recognised: " + p);
        // short pauses inside a sentence (0.3 s) do not cut
        p = replay(talk(new int[]{1000, 300}, new int[]{1000, 300}, new int[]{1000, 2000}));
        yes(p.size() == 2 && p.get(1) < 0, "pauses of 0.3 s inside a sentence: one part: " + p);
        // a short reply then a pause: not cut alone (shorter than MIN_PART_MILLIS), joined with what follows
        p = replay(talk(new int[]{600, 1200}, new int[]{4000, 2000}));
        yes(p.size() == 2 && p.get(1) < 0, "「はい、」 (0.6 s) stays with the next sentence: " + p);
        // a single sentence then silence: handed on at the 0.8 s pause (0.7 s before the recording ends), the end is silence
        p = replay(talk(new int[]{4500, 2000}));
        yes(p.size() == 2 && p.get(0) > 0 && p.get(1) < 0, "one sentence: handed on at the pause, not at the end: " + p);
        // a short sentence (under 4 s) is not cut at the pause: it goes whole at the end, with its context
        p = replay(talk(new int[]{2500, 2000}));
        yes(p.size() == 1 && p.get(0) > 0, "short sentence: one part at the end: " + p);
        // a tap while the speaker is still talking: the end carries the speech after the last cut
        p = replay(talk(new int[]{5000, 1200}, new int[]{2000, 0}));
        yes(p.size() == 2 && p.get(1) > 0, "a tap during speech: the last part is the end's audio: " + p);
        yes(!PhraseSplit.shouldCut(5000, 0, 0, 16000 * 5, 16000), "nothing said: no cut");
        //magi.212: 5 s kept silence, speech from 5000 to 7000, pause: 8.2 s of audio but 2 s of speech: no cut
        yes(PhraseSplit.shouldCut(8200, 7000, 0, (int) (16000 * 8.2), 16000), "old rule cut it");
        yes(!PhraseSplit.shouldCut(8200, 7000, 0, (int) (16000 * 8.2), 16000, 5000), "counted from speech: no cut");
        yes(PhraseSplit.shouldCut(10200, 9000, 0, (int) (16000 * 10.2), 16000, 5000), "4 s of speech: cut");
        yes(PhraseSplit.shouldCut(8200, 7000, 0, (int) (16000 * 8.2), 16000, 0), "no start known: as before");
        float[] clip = new float[16000 * 6];
        for (int i = 0; i < 16000 * 6; i++) clip[i] = (float) (0.0005 * Math.sin(i));
        for (int i = 16000 * 5; i < 16000 * 5 + 8000; i++) clip[i] = (float) (0.2 * Math.sin(i * 0.3));
        long v = PhraseSplit.voicedMillis(clip, 16000);
        yes(v >= 480 && v <= 520, "voiced 500 ms of 6 s: " + v);
        yes(PhraseSplit.voicedMillis(new float[16000], 16000) == 0, "zeros: not voiced");
        // backlog: with two parts still waiting, no new cut while the speaker goes on (held, handed on as one part)
        long t = 1_000_000;
        yes(PhraseSplit.mayCut(0, t, t) && PhraseSplit.mayCut(1, t, t), "0-1 parts waiting: cut");
        yes(!PhraseSplit.mayCut(2, t, t + 5000), "2 parts waiting: held");
        yes(PhraseSplit.mayCut(2, t, t + PhraseSplit.IN_FLIGHT_STALE_MILLIS + 1), "a count stuck for 30 s is not trusted");
        // three sentences while the first two are still being translated: the 2nd and 3rd go as one part
        java.util.List<Integer> held = replayGated(talk(new int[]{5000, 1200}, new int[]{4500, 1200}, new int[]{6000, 2000}));
        yes(held.size() == 2 && held.get(1) > held.get(0) * 2, "backlog: sentences 2 and 3 handed on together at the end: " + held);
        // conversation mode: idle for 3 minutes ends the recording
        yes(!PhraseSplit.idleTooLong(t + 60_000, t, t - 1000), "1 min without speech: listening goes on");
        yes(PhraseSplit.tooMuchText("1987年(昭和62年)4月1日 東京都交通局(東京都交通局)の駅として開業", 3), "magi.298: 19:38 made up, 3 reads");
        yes(!PhraseSplit.tooMuchText("翻訳が何できているか確認しますご注文はこちら、カウンター4番、スマートフォンでqrコードを読み取って注文してください。お席から注文可能、スタッフを呼まずに注文できます。", 215), "a real sentence, 215 reads");
        yes(!PhraseSplit.tooMuchText("はい、ありがとうございます。", 2), "a short reply: not checked");
        yes(!PhraseSplit.tooMuchText("1987年(昭和62年)4月1日", -1), "reads unknown: not checked");
        yes(!PhraseSplit.tooMuchText("Bạn có nghĩ sẽ tìm ra điều này không?", 10), "Vietnamese spoken over 10 reads: kept");
        //magi.426 (BUG-14): 36 letters in a 4.5 s part fit; 25 letters in 1 s do not
        yes(PhraseSplit.fitsPartLength("あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもや", 72000, 16000), "magi.426: 36 letters over 4.5 s fit");
        yes(!PhraseSplit.fitsPartLength("1987年(昭和62年)4月1日 東京都交通局の駅", 16000, 16000), "magi.426: 25 letters over 1 s do not");
        yes(!PhraseSplit.fitsPartLength("あいう", 0, 16000), "magi.426: length unknown: not kept");
        String quick = "Hôm qua bác bị ngã trong nhà tắm nhưng bây giờ thì không đau nữa";   //50 letters, said in 3 s
        yes(!PhraseSplit.fitsPartLength(quick, 48000, 16000) && PhraseSplit.fitsPartLength(quick, 48000, 16000, PhraseSplit.MAX_VI_LETTERS_PER_SECOND),
                "Vietnamese spoken quickly (17 letters a second) fits by its own rate");
        yes(!PhraseSplit.fitsPartLength(quick, 32000, 16000, PhraseSplit.MAX_VI_LETTERS_PER_SECOND), "25 letters a second do not");
        yes(!PhraseSplit.idleTooLong(t + 5 * 60_000, t, t - 1000), "5 min without speech (pocket): listening goes on");
        yes(PhraseSplit.idleTooLong(t + PhraseSplit.KEEP_LISTENING_IDLE_MILLIS + 1, t, t - 1000), "10 min without speech: ends");
        yes(PhraseSplit.idleTooLong(t + PhraseSplit.KEEP_LISTENING_IDLE_MILLIS + 1, 0, t), "nothing said since the start: ends after 10 min");
        yes(PhraseSplit.leadInSamples(100, 16000) == 100, "lead-in never longer than the part");
        yes(PhraseSplit.silenceKeepSamples(16000) == 80000, "conversation mode keeps 5 s of silence before speech");
        // a part cut in the middle of a sentence waits for the next one
        yes(PhraseSplit.jaContinues("フィルターさんを"), "「古田さんを」 goes on");
        yes(PhraseSplit.jaContinues("ベッドに移乗して"), "て form goes on");
        yes(PhraseSplit.jaContinues("食事の後、"), "a comma goes on");
        yes(!PhraseSplit.jaContinues("古田さんをベッドに入れています。"), "a full stop ends it");
        yes(!PhraseSplit.jaContinues("ベッドに移乗してください"), "a request ends it (no full stop)");
        yes(!PhraseSplit.jaContinues("大丈夫ですか？"), "a question ends it");
        yes(!PhraseSplit.jaContinues(""), "empty: nothing to wait for");
        yes(PhraseSplit.jaContinues("倉庫から必要な"), "必要な: a noun follows");
        //magi.345: the recogniser's full stop at a cut after a particle
        yes(PhraseSplit.jaContinues("古田さんを三人で。"), "「古田さんを三人で。」 goes on");
        yes(PhraseSplit.withoutCutPeriod("古田さんを三人で。").equals("古田さんを三人で"), "its full stop goes before the join");
        yes(!PhraseSplit.jaContinues("ちょっと待って。"), "「待って。」 is a request");
        yes(!PhraseSplit.jaContinues("だから。") && !PhraseSplit.jaContinues("私も。"), "から / も with a full stop end it");
        yes(PhraseSplit.withoutCutPeriod("お願いします。").equals("お願いします。"), "a sentence keeps its full stop");
        // a noise read as a short word is dropped; a confident short reply is kept
        yes(PhraseSplit.isNoise("おか", -0.85) && PhraseSplit.isNoise("アクラル", -1.33), "noise: おか / アクラル (device magi.30)");
        yes(!PhraseSplit.isNoise("はい", -0.2) && !PhraseSplit.isNoise("はい。", -0.3), "a short reply is kept");
        yes(!PhraseSplit.isNoise("オムツを持ってきてください", -1.2), "a long text is never noise by this rule");
        yes(!PhraseSplit.isNoise("はい。", -1.3) && !PhraseSplit.isNoise("待って", -1.5), "a common short reply over a noise is kept");
        yes(PhraseSplit.isNoise("はい", -1.8), "... but not when very unsure");
        yes(PhraseSplit.isNoise("(拍手)", -0.1) && PhraseSplit.isNoise("[音楽]", -0.1) && PhraseSplit.isNoise("♪", -0.1)
                && PhraseSplit.isNoise("<|ja|>", -0.1) && PhraseSplit.isNoise("…", -0.1), "a sound tag / token / no letter is noise");
        yes(!PhraseSplit.isNoise("38度です", -0.1) && !PhraseSplit.isNoise("ネパール語(ネ)です", -0.1), "a letter or digit text is kept");
        //magi.326: speech after a leading tag is kept (the tag is removed later); a tag alone is still noise
        yes(!PhraseSplit.isNoise("（笑）はい、そうです。", -0.1) && !PhraseSplit.isNoise("(人)ありがとうございます", -0.1)
                && PhraseSplit.isNoise("(拍手)(笑)", -0.1) && PhraseSplit.isNoise("♪ラララ", -0.1), "speech after a leading tag is kept");
        // the length cap: cut at the quietest point of the last 3 s, not inside a word
        {
            int rate = 16000;
            float[] part = new float[29 * rate];
            java.util.Random rnd = new java.util.Random(1);
            for (int i = 0; i < part.length; i++) part[i] = (float) (0.3 * Math.sin(i * 0.05) + 0.05 * rnd.nextGaussian());   // speech-like
            int gap = 27 * rate;   // a 150 ms breath at 27.0 s
            for (int i = gap; i < gap + rate * 150 / 1000; i++) part[i] = (float) (0.002 * rnd.nextGaussian());
            int cut = PhraseSplit.quietestCut(part, rate);
            yes(cut > gap && cut < gap + rate * 150 / 1000, "cap: cut inside the breath at 27.0 s (" + cut * 1000L / rate + " ms)");
            float[] even = new float[29 * rate];
            for (int i = 0; i < even.length; i++) even[i] = (float) (0.3 * Math.sin(i * 0.05));
            int c2 = PhraseSplit.quietestCut(even, rate);
            yes(c2 >= even.length - 3 * rate && c2 <= even.length, "cap: no quiet point, the cut stays in the last 3 s");
            float[] old = new float[29 * rate];
            for (int i = 0; i < old.length; i++) old[i] = (float) (0.3 * Math.sin(i * 0.05));
            for (int i = 10 * rate; i < 11 * rate; i++) old[i] = 0;   // silence long before the end is not searched
            int c3 = PhraseSplit.quietestCut(old, rate);
            yes(c3 >= old.length - 3 * rate, "cap: only the last 3 s are searched");
            float[] shortPart = new float[3 * rate];
            yes(PhraseSplit.quietestCut(shortPart, rate) == shortPart.length, "cap: a part under the minimum length is handed on whole");
            float[] fivePart = new float[5 * rate];
            for (int i = 0; i < fivePart.length; i++) fivePart[i] = (float) (0.3 * Math.sin(i * 0.05));
            for (int i = 2 * rate; i < 2 * rate + rate / 5; i++) fivePart[i] = 0;   // quiet before the minimum length
            int c5 = PhraseSplit.quietestCut(fivePart, rate);
            yes(c5 >= PhraseSplit.MIN_PART_MILLIS * rate / 1000, "cap: the part handed on keeps its minimum length");
        }
        {   // magi.219: leading silence trimmed to 1.5 s before the first speech
            int r = 16000;
            float[] lead = new float[r * 12];
            yes(PhraseSplit.trimLead(lead, r, 2000).length == r * 7 / 2, "12 s part, speech 2 s before the end: 3.5 s kept");
            yes(PhraseSplit.trimLead(lead, r, 11000).length == r * 12, "speech from the start: whole");
            yes(PhraseSplit.trimLead(lead, r, -1).length == r * 12, "unknown: whole");
            // device magi.652: the noise reduction leaves out the same silence, 0.25 s less, so the part heard lies inside it
            yes(PhraseSplit.soFarSkip(r * 12, r, 2000) == r * 12 - r * 15 / 4, "12 s, speech 2 s before the end: 3.75 s kept");
            yes(PhraseSplit.soFarSkip(r * 12, r, 2000) <= r * 12 - PhraseSplit.trimLead(lead, r, 2000).length, "starts before the heard part");
            yes(PhraseSplit.soFarSkip(r * 12, r, 11000) == 0 && PhraseSplit.soFarSkip(r * 12, r, -1) == 0, "speech from the start, unknown: none left out");
        }
        {   // magi.216: parts with almost no voiced speech, device 12-09 16:15 (audio checked)
            yes(PhraseSplit.unvoicedPart(2, 0), "BGM singing 2/0 not recognised");
            yes(PhraseSplit.unvoicedPart(1, 0), "BGM singing 1/0 not recognised");
            yes(!PhraseSplit.unvoicedPart(1, 1), "1/1 recognised (magi.219: real speech in a loud room counted so)");
            yes(PhraseSplit.emptyShortInDual(4), "magi.399: two languages, Parakeet empty, 4 speech reads: nothing said");
            yes(PhraseSplit.emptyShortInDual(6), "magi.399: 13:22:13 (6 reads, Nepali row) nothing said");
            yes(!PhraseSplit.emptyShortInDual(56), "magi.399: 56 speech reads: a voice");
            yes(!PhraseSplit.emptyShortInDual(-1), "magi.399: unknown reads: not judged");
            yes(PhraseSplit.askNepaliWhenShort(4, -0.12), "a short reply the Japanese model is not quite sure of: the Nepali model hears it too");
            yes(PhraseSplit.askNepaliWhenShort(10, -0.07), "ten speech reads are short");
            yes(!PhraseSplit.askNepaliWhenShort(11, -0.12), "a longer part: as before");
            yes(!PhraseSplit.askNepaliWhenShort(4, -0.03), "clear Japanese is taken at once");
            yes(!PhraseSplit.askNepaliWhenShort(-1, -0.12), "unknown reads: as before");
            yes(PhraseSplit.askNepaliAtStart(true, 18_516, 110), "18.5 s with Japanese all through: the Nepali model hears the start first");
            yes(!PhraseSplit.askNepaliAtStart(true, 18_516, 9), "a short Japanese answer and a long rest: all of it is heard");
            yes(!PhraseSplit.askNepaliAtStart(false, 29_000, 0), "nothing sure in Japanese: all of it is heard");
            yes(!PhraseSplit.askNepaliAtStart(true, 7_764, 60), "a short part: all of it is heard");
            yes(!PhraseSplit.unvoicedPart(7, 0), "magi.246: 7/0 recognised again (quiet speech)");
            yes(!PhraseSplit.unvoicedPart(3, 0), "magi.246: 3/0 recognised again");
            yes(!PhraseSplit.unvoicedPart(7, 1), "magi.242: 7/1 recognised");
            yes(!PhraseSplit.unvoicedPart(19, 17), "the real sentence 19/17 recognised");
            yes(!PhraseSplit.unvoicedPart(3, 2), "a short voiced word (はい) recognised");
            yes(!PhraseSplit.unvoicedPart(2, 2), "two voiced reads recognised");
            yes(PhraseSplit.skipWithoutVoice(true, 1, 0), "magi.307: no voice, a part waiting behind: skipped");
            yes(PhraseSplit.skipWithoutVoice(true, 0, 9000), "magi.307: no voice, waited 9 s: skipped");
            yes(!PhraseSplit.skipWithoutVoice(true, 0, 500), "magi.307: no voice, nothing waiting: still recognised (quiet speech)");
            yes(!PhraseSplit.skipWithoutVoice(false, 3, 9000), "magi.307: voiced or manual parts never skipped");
        }
        //magi.322: the part cap (device: TV-held parts of 26 s, 22 s, 19 s)
        yes(PhraseSplit.partTooLong(26194 * 16, 16000), "a 26 s part is over the part cap");
        yes(!PhraseSplit.partTooLong(12631 * 16, 16000), "a 12.6 s part is not");
        yes(!PhraseSplit.partTooLong(1, 0), "no sample rate, no cap");
        //the lead-in heard twice (device 12-16, TV voice): 「…中村さんめん」 + 「村さんです…」
        yes(PhraseSplit.dropOverlap("株式会社の中村大学SESからまかげて 中村さんめん", "村さんですよろしくお願いいたします")
                .equals("ですよろしくお願いいたします"), "the repeated 村さん is dropped");
        yes(PhraseSplit.dropOverlap("古田さんを三人で。", "ベッドに移動します。").equals("ベッドに移動します。"), "no overlap: kept");
        yes(PhraseSplit.dropOverlap("お願いします。", "お願いします。").equals("お願いします。"), "a part said again is kept");
        yes(PhraseSplit.dropOverlap("はい。", "はい、わかりました").equals("はい、わかりました"), "two characters are not taken");
        yes(PhraseSplit.dropOverlap("車椅子からベッドに", "ベッドに移乗します").equals("移乗します"), "the end heard again");
        yes(PhraseSplit.dropOverlap("はい、じゃあね、ベッド動きます。", "ベッドは上に動いています。").equals("ベッドは上に動いています。"),
                "magi.395: a word followed by a whole word in the previous part is not a lead-in heard twice");
        yes(PhraseSplit.dropOverlap("ベッドに移乗してから食事をします", "ベッドにもどります").equals("ベッドにもどります"),
                "words far from the end are not the lead-in");
        yes(PhraseSplit.leadInSpoken(true, false, -1) && PhraseSplit.leadInSpoken(false, false, 300), "lead-in: speech in it at the cap and after a short pause");
        yes(!PhraseSplit.leadInSpoken(false, false, 1530) && !PhraseSplit.leadInSpoken(false, false, 1022) && !PhraseSplit.leadInSpoken(false, true, 0)
                && !PhraseSplit.leadInSpoken(false, false, -1), "lead-in: nothing heard twice after a pause, between two sentences, or unknown");
        float[] led = new float[1];
        PhraseSplit.putLeadSpoken(led);
        yes(!PhraseSplit.takeLeadSpoken(new float[1]) && PhraseSplit.takeLeadSpoken(led) && !PhraseSplit.takeLeadSpoken(led), "lead-in: the mark is the part's own, once");
        float[] capped = new float[1];
        short[] waiting = new short[1];
        PhraseSplit.putCapCut(capped);
        yes(!PhraseSplit.takeCapCut(new float[1]) && PhraseSplit.takeCapCut(capped) && !PhraseSplit.takeCapCut(capped), "cap cut: the mark is the part's own, once");
        PhraseSplit.putCapCut(capped);
        PhraseSplit.rekey(capped, waiting);
        yes(!PhraseSplit.takeCapCut(capped) && PhraseSplit.takeCapCut(waiting), "cap cut: the mark follows the audio waiting as 16 bit");
        //magi.642 with capPartJoin: the text CtcCheck.withoutTailAfterCut leaves (no 。, the word cut) is held as its last
        //sentence, and the next part, which hears the cut word again, is joined to it once
        String[] cutHeld = PhraseSplit.capHold("熱はありません。明日は仕事がで", false);
        yes(cutHeld != null && cutHeld[0].equals("熱はありません。") && cutHeld[1].equals("明日は仕事がで"), "cap cut: the cut sentence is held, the earlier one goes now");
        yes(PhraseSplit.capHold("明日は仕事がで", false, s -> nie.translator.rtranslator.jane.SentenceEnd.complete(s, "ja"), true) != null, "cap cut: a cut word is no whole sentence, held");
        yes(PhraseSplit.dropOverlap(null, "あいう").equals("あいう") && PhraseSplit.dropOverlap("あいう", "") .isEmpty(), "empty sides");
        yes(PhraseSplit.spoken(6, 6) && PhraseSplit.spoken(8, 4), "spoken: speech");
        yes(!PhraseSplit.spoken(3, 3) && !PhraseSplit.spoken(64, 3) && !PhraseSplit.spoken(20, 9) && !PhraseSplit.spoken(-1, -1) && !PhraseSplit.spoken(-1, 9), "spoken: short, noise or unknown");
        // magi.428 (capPartJoin): a part cut at the cap holds its last sentence
        String[] cs = PhraseSplit.capSplit("今日は晴れです。午後から散歩に行って。");
        yes(cs != null && cs[0].equals("今日は晴れです。") && cs[1].equals("午後から散歩に行って"), "cap: earlier sentences now, the last held without its 。");
        cs = PhraseSplit.capSplit("午後から散歩に行って。");
        yes(cs != null && cs[0].isEmpty() && cs[1].equals("午後から散歩に行って"), "cap: one sentence held whole");
        cs = PhraseSplit.capSplit("お元気ですか？まだ寒い");
        yes(cs != null && cs[0].equals("お元気ですか？") && cs[1].equals("まだ寒い"), "cap: a question mark ends a sentence");
        yes(PhraseSplit.capSplit("お元気ですか？") == null && PhraseSplit.capSplit("。") == null && PhraseSplit.capSplit(null) == null, "cap: nothing to hold");
        String talk = "きのうの夜は台風の影響で各地で強い風が吹いて交通機関にも大きな乱れが出ましたが";   // no 。 in a TV's talk
        yes(PhraseSplit.capHold(talk + talk, false) != null, "cap: a first part is held whatever its length");
        yes(PhraseSplit.capHold(talk, true) != null, "cap: a short joined sentence is held again");
        yes(PhraseSplit.capHold(talk + talk, true) == null, "cap: a long joined sentence is translated now, not held again");
        cs = PhraseSplit.capHold(talk + "。" + talk, true);
        yes(cs != null && cs[1].equals(talk), "cap: joined, but an earlier sentence can go: the last is held");
        java.util.function.Predicate<String> said = h -> h.endsWith("でした") || h.endsWith("いいです");
        yes(PhraseSplit.joinHeld("風邪なんで", "風邪なんで。", x -> false).equals("風邪なんで。"), "held: the same words said again are not written twice");
        yes(PhraseSplit.joinHeld("お茶を", "お茶を飲みたいです。", x -> false).equals("お茶を飲みたいです。"), "held: a next part that begins with the held words is taken alone");
        yes(PhraseSplit.joinHeld("古田さんを", "お風呂に連れて行ってください。", x -> false).equals("古田さんをお風呂に連れて行ってください。"), "held: other words are joined as before");
        yes(PhraseSplit.joinHeld("昨年は赤字でした", "来年は黒字の見込みです。", said).equals("昨年は赤字でした。来年は黒字の見込みです。"),
                "held: a sentence said to its end gets its 。 back");
        yes(PhraseSplit.joinHeld("それはいいです", "よね。", said).equals("それはいいですよね。") && PhraseSplit.joinHeld("それはいいです", "、私も。", said).equals("それはいいです、私も。"),
                "held: よね or a comma goes on with it");
        yes(PhraseSplit.joinHeld("午後から散歩に", "行きます。", said).equals("午後から散歩に行きます。"), "held: a sentence cut in the middle is joined as it is");
        // conversation mode: the part so far is heard ahead once per quiet, and cut when it is a whole sentence
        yes(!PhraseSplit.hearAhead(10_200, 10_000, 5_000, 0) && PhraseSplit.hearAhead(10_300, 10_000, 5_000, 0), "ahead: after 300 ms of quiet");
        yes(!PhraseSplit.hearAhead(10_400, 10_000, 5_000, 10_000) && PhraseSplit.hearAhead(11_400, 11_000, 5_000, 10_000), "ahead: once for a quiet, again after more speech");
        yes(!PhraseSplit.hearAhead(10_400, 0, 0, 0) && !PhraseSplit.hearAhead(10_400, 4_000, 5_000, 0) && !PhraseSplit.hearAhead(12_000, 10_000, 5_000, 0),
                "ahead: not without speech, not for speech before the cut, not once the usual cut is due");
        yes(PhraseSplit.cutAtSentence(10_300, 10_300, 10_000) && !PhraseSplit.cutAtSentence(10_300, 10_300, 10_500)
                && !PhraseSplit.cutAtSentence(0, 0, 0) && !PhraseSplit.cutAtSentence(10_300, 9_000, 10_000), "ahead: cut at a whole sentence only while nobody spoke since");
        yes(!PhraseSplit.hearMidSpeech(4_900, 1_000, 0, false, 0) && PhraseSplit.hearMidSpeech(5_000, 1_000, 0, false, 0), "mid-speech: from 4 s of the part on");
        yes(!PhraseSplit.hearMidSpeech(8_000, 1_000, 0, false, 7_300) && PhraseSplit.hearMidSpeech(8_000, 1_000, 0, false, 7_200), "mid-speech: not within 0.8 s of a hearing ahead");
        yes(!PhraseSplit.midTooLate(13 * 16000, 16000) && PhraseSplit.midTooLate(13 * 16000 + 1, 16000) && !PhraseSplit.midTooLate(1, 0), "mid-speech: not in the last 2 s before the cap");
        yes(!PhraseSplit.hearMidSpeech(7_900, 1_000, 5_000, false, 0) && PhraseSplit.hearMidSpeech(8_000, 1_000, 5_000, false, 0), "mid-speech: every 3 s");
        yes(!PhraseSplit.hearMidSpeech(9_000, 1_000, 5_000, true, 0) && PhraseSplit.hearMidSpeech(10_000, 6_000, 5_000, false, 0) && !PhraseSplit.hearMidSpeech(10_000, 0, 0, false, 0),
                "mid-speech: never while the last one is not back; a hearing before this part does not count");
        PhraseSplit.countMid(0, 77L, 5_000, 400);
        yes(PhraseSplit.isMidToken(77L) && !PhraseSplit.isMidToken(78L) && !PhraseSplit.isMidToken(0), "mid-speech: its parts are told by the token");
        java.util.function.Predicate<String> ended = last -> last.endsWith("でした");
        String list = "りんご、みかん、ぶどう、いちご、すいか、めろん、もも、なし、かき。";
        yes(PhraseSplit.capHold(list, false, ended, false) != null && PhraseSplit.capHold(list, false, ended, true) == null,
                "cap: one long sentence without an ending form goes now with capWholeNow only");
        yes(PhraseSplit.capHold("りんご、みかん。", false, ended, true) != null, "cap: a short one is held with capWholeNow too");
        yes(PhraseSplit.capHold("今日は晴れです。" + list, false, ended, true) != null, "cap: after an earlier sentence the last one is held");
        yes(PhraseSplit.capHold("今年は黒字です。昨年は赤字でした。", false, ended) == null && PhraseSplit.capHold("昨年は赤字でした。", false, ended) == null,
                "cap: a last sentence said to its end is not held");
        cs = PhraseSplit.capHold("今年は黒字です。昨年は赤字で。", false, ended);
        yes(cs != null && cs[1].equals("昨年は赤字で"), "cap: a last sentence cut in the middle is held");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
