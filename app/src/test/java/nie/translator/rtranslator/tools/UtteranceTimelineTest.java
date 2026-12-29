package nie.translator.rtranslator.tools;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** magi.414: the per-utterance log line (plain Java, run by the release workflow) */
public class UtteranceTimelineTest {
    static int failures = 0;
    static void yes(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) failures++; }

    static String field(String line, String key) {
        for (String f : line.split(" ")) if (f.startsWith(key + "=")) return f.substring(key.length() + 1);
        return null;
    }

    public static void main(String[] args) throws Exception {
        List<String> out = Collections.synchronizedList(new ArrayList<>());
        UtteranceTimeline t = new UtteranceTimeline(out::add);
        long t0 = 5_000_000;

        // the whole path: voice, row, provisional text, end, recognised, draft, final
        t.voiceStart(t0);
        t.rowShown(t0 + 35);
        t.rowShown(t0 + 99);   //first time only
        t.provisionalText(t0 + 820);
        t.handedToRecogniser(t0 + 2140);
        t.recognised(t0 + 3310, 0, "parakeet", "おはようございます。");
        int id = t.translationStarts("おはようございます。", "ja-vi", t0 + 3320);
        t.draftShown(id, t0 + 3650);
        t.draftShown(id, t0 + 3900);
        yes(out.isEmpty(), "nothing written before the end");
        t.translated(id, t0 + 4480, false, false);
        yes(out.size() == 1, "one line when the translation is final");
        String l = out.get(0);
        yes(l.equals("u=" + id + " pair=ja-vi base=voice row=35 text=820 end=2140 asr=3310 asr_engine=parakeet draft=3650 final=4480 end_to_final=2340 withdrawn=0 outcome=ok written=4480"), "line: " + l);
        yes(!l.contains("おはよう"), "no text in the line");
        yes(t.size() == 0, "finished: not kept");

        // nothing recognised: discarded, the stages that did not happen are "-" (not 0)
        out.clear();
        t.voiceStart(t0 + 10_000);
        t.rowShown(t0 + 10_020);
        t.handedToRecogniser(t0 + 11_500);
        t.recognised(t0 + 12_000, 0, "none");
        l = out.get(0);
        yes("discarded:empty".equals(field(l, "outcome")) && "-".equals(field(l, "draft")) && "-".equals(field(l, "final"))
                && "-".equals(field(l, "text")) && "-".equals(field(l, "end_to_final")) && "1500".equals(field(l, "end")), "empty recognition: " + l);
        yes(!l.matches(".*(draft|final|text|end_to_final)=0( .*|$)"), "a missing stage is never 0");

        // the voice ended with nothing handed on
        out.clear();
        t.voiceStart(t0 + 20_000);
        t.voiceDiscarded(t0 + 20_400, "no_audio");
        yes(out.size() == 1 && "discarded:no_audio".equals(field(out.get(0), "outcome")) && "-".equals(field(out.get(0), "end")), "dropped voice: " + out.get(0));
        t.voiceDiscarded(t0 + 20_500, "no_audio");
        yes(out.size() == 1, "nothing open: nothing written");

        // answers come in the order handed: two recordings, the first one noise
        out.clear();
        t.voiceStart(t0 + 30_000);
        int a = t.handedToRecogniser(t0 + 31_000);
        t.voiceStart(t0 + 31_200);
        int b = t.handedToRecogniser(t0 + 32_000);
        t.recognised(t0 + 32_500, 0, "whisper");
        t.recognised(t0 + 34_000, 0, "whisper", "Xin chào.", "");
        yes(out.size() == 1 && ("u=" + a).equals(out.get(0).split(" ")[0]), "the first answer is the first recording's");
        int c = t.translationStarts("Xin chào.", "vi-ja", t0 + 34_010);
        yes(c == b, "the translation finds its recording by the text");
        t.draftShown(c, t0 + 34_300);
        t.draftWithdrawn(c);
        t.translated(c, t0 + 60_000, false, true);
        l = out.get(1);
        yes("fallback".equals(field(l, "outcome")) && "1".equals(field(l, "withdrawn")) && "28000".equals(field(l, "end_to_final")), "fallback: " + l);

        // a held part joined to the next one: one line for the sentence, the other part "joined"
        out.clear();
        t.voiceStart(t0 + 100_000);
        int h1 = t.handedToRecogniser(t0 + 101_000);
        t.voiceStart(t0 + 101_100);
        int h2 = t.handedToRecogniser(t0 + 103_000);
        t.recognised(t0 + 102_000, 0, "parakeet", "古田さんを");
        t.recognised(t0 + 104_000, 0, "parakeet", "お風呂に連れて行ってください。");
        int j = t.translationStarts("古田さんをお風呂に連れて行ってください。", "ja-ne", t0 + 104_010);
        yes(j == h1 && out.size() == 1 && ("u=" + h2).equals(out.get(0).split(" ")[0]) && "joined".equals(field(out.get(0), "outcome")), "joined parts: " + out);
        t.translated(j, t0 + 105_000, false, false);
        // a short held part heard again by the next part's lead-in: the text is the next part's, the held one ends "joined"
        out.clear();
        t.voiceStart(t0 + 200_000);
        int k1 = t.handedToRecogniser(t0 + 201_000);
        t.voiceStart(t0 + 201_100);
        int k2 = t.handedToRecogniser(t0 + 203_000);
        t.recognised(t0 + 202_000, 0, "parakeet", "お茶を。");
        t.recognised(t0 + 204_000, 0, "parakeet", "お茶を飲みたいです。");
        int kj = t.translationStarts("お茶を飲みたいです。", "ja-ne", t0 + 204_010);
        yes(kj == k2 && out.size() == 1 && ("u=" + k1).equals(out.get(0).split(" ")[0]) && "joined".equals(field(out.get(0), "outcome")), "held part heard again: " + out);
        t.translated(kj, t0 + 205_000, false, false);

        // a sentence held at the cap joined to the first sentence of the next part: the next part's own utterance
        out.clear();
        t.voiceStart(t0 + 105_100);
        int c1 = t.handedToRecogniser(t0 + 105_200);
        t.recognised(t0 + 105_300, 0, "parakeet", "朝から雨が降っています。夕方には");
        int firstPiece = t.translationStarts("朝から雨が降っています。", "ja-ne", t0 + 105_310);
        t.translated(firstPiece, t0 + 105_320, false, false);
        out.clear();
        t.voiceStart(t0 + 105_400);
        int c2 = t.handedToRecogniser(t0 + 105_500);
        t.recognised(t0 + 105_600, 0, "parakeet", "晴れるでしょう。明日は一日晴れ");
        int joinedPiece = t.translationStarts("夕方には晴れるでしょう。", "ja-ne", t0 + 105_610);
        yes(c1 == firstPiece && joinedPiece == c2, "held at the cap and joined: the piece is the next part's (" + joinedPiece + " vs " + c2 + ")");
        t.translated(joinedPiece, t0 + 105_700, false, false);
        // a later piece of a long part: no recording of its own, the translation is the base
        out.clear();
        int piece = t.translationStarts("二つ目の文です。", "ja-ne", t0 + 106_000);
        t.translated(piece, t0 + 107_200, false, false);
        l = out.get(0);
        yes("translation".equals(field(l, "base")) && "-".equals(field(l, "end")) && "-".equals(field(l, "asr")) && "1200".equals(field(l, "final")), "piece: " + l);

        // reasons: not translated, failed, empty translation, recogniser error
        out.clear();
        t.voiceStart(t0 + 110_000);
        t.handedToRecogniser(t0 + 111_000);
        t.recognised(t0 + 112_000, 0, "whisper", "です。");
        t.notTranslated("です。", t0 + 112_010, "bare_ending");
        yes("discarded:bare_ending".equals(field(out.get(0), "outcome")), "not translated with its reason");
        t.voiceStart(t0 + 113_000);
        t.handedToRecogniser(t0 + 114_000);
        t.recognitionFailed(t0 + 114_500, 0);
        yes("discarded:asr_error".equals(field(out.get(1), "outcome")), "recogniser error");
        int f = t.translationStarts("あ", "ja-vi", t0 + 115_000);
        t.translationFailed(f, t0 + 115_100);
        int e = t.translationStarts("えっと", "ja-vi", t0 + 115_200);
        t.translated(e, t0 + 115_300, true, false);
        yes("discarded:translation_failed".equals(field(out.get(2), "outcome")) && "discarded:empty_translation".equals(field(out.get(3), "outcome")), "failed / empty translation");

        // never finished: written as a timeout by a later call, memory bounded
        out.clear();
        t.voiceStart(t0 + 200_000);
        t.handedToRecogniser(t0 + 201_000);
        t.recognised(t0 + 202_000, 0, "whisper", "忘れられた文。");
        t.voiceStart(t0 + 202_000 + UtteranceTimeline.RECOGNISED_MAX_MS + 1);
        yes(out.size() == 1 && "discarded:not_translated".equals(field(out.get(0), "outcome")), "recognised and never translated: " + out);
        t.voiceDiscarded(t0 + 300_000, "no_audio");
        out.clear();
        for (int i = 0; i < 100; i++) t.translationStarts("文" + i, "ja-vi", t0 + 400_000 + i);
        yes(t.size() <= UtteranceTimeline.MAX_ENTRIES, "at most " + UtteranceTimeline.MAX_ENTRIES + " followed: " + t.size());
        yes(out.size() == 100 - UtteranceTimeline.MAX_ENTRIES && "discarded:overflow".equals(field(out.get(0), "outcome")), "the oldest is written when dropped");
        t.translationStarts("最後", "ja-vi", t0 + 400_200 + UtteranceTimeline.TRANSLATING_MAX_MS + 1);
        yes(t.size() == 1, "a translation that never ended times out: " + t.size());

        // cancelled: everything waiting is written, and the answers the recogniser still gives do not shift later ones
        out.clear();
        UtteranceTimeline r = new UtteranceTimeline(out::add);
        r.voiceStart(1000);
        r.handedToRecogniser(2000);
        r.voiceStart(2100);
        r.reset(2500, "cancelled");
        yes(out.size() == 2 && "discarded:cancelled".equals(field(out.get(0), "outcome")), "reset writes both: " + out);
        r.voiceStart(3000);
        int n = r.handedToRecogniser(4000);
        r.recognised(4100, 0, "none");   //the cancelled recording's empty answer
        yes(out.size() == 2 && r.size() == 1, "the cancelled recording's answer is not the next one's");
        r.recognised(5000, 0, "whisper", "はい。");
        yes(r.translationStarts("はい。", "ja-vi", 5010) == n, "the next recording gets its own answer");

        // threads: recorder, recogniser and main at once, every utterance written exactly once
        out.clear();
        final UtteranceTimeline m = new UtteranceTimeline(out::add);
        Thread[] th = new Thread[4];
        for (int k = 0; k < th.length; k++) {
            final int kk = k;
            th[k] = new Thread(() -> {
                for (int i = 0; i < 500; i++) {
                    int x = m.translationStarts("t" + kk + "-" + i, "ja-vi", i);
                    m.draftShown(x, i + 1);
                    m.translated(x, i + 2, false, false);
                }
            });
            th[k].start();
        }
        for (Thread x : th) x.join();
        yes(out.size() == 2000 && m.size() == 0, "4 threads x 500: " + out.size() + " lines, " + m.size() + " left");

        // a held part and a bare ending dropped together: both lines at once, with the reason
        out.clear();
        UtteranceTimeline be = new UtteranceTimeline(out::add);
        be.voiceStart(0); be.handedToRecogniser(1000); be.recognised(2000, 0, "parakeet", "ご飯を");
        be.voiceStart(3000); be.handedToRecogniser(4000); be.recognised(5000, 0, "parakeet", "です。");
        be.notTranslated("ご飯をです。", 5001, "bare_ending");
        yes(out.size() == 2 && be.size() == 0 && "discarded:bare_ending".equals(field(out.get(0), "outcome"))
                && "discarded:bare_ending".equals(field(out.get(1), "outcome")), "held part + bare ending: " + out);

        // the service stops while a sentence is in translation: it gets its line too
        out.clear();
        UtteranceTimeline s = new UtteranceTimeline(out::add);
        s.voiceStart(0); s.handedToRecogniser(1000); s.recognised(2000, 0, "parakeet", "こんにちは");
        s.translationStarts("こんにちは", "ja-vi", 2100);
        s.reset(2500, "cancelled");
        yes(out.isEmpty() && s.size() == 1, "reset keeps what is in translation (its result still comes)");
        s.resetAll(3000, "service_stopped");
        yes(out.size() == 1 && s.size() == 0 && "discarded:service_stopped".equals(field(out.get(0), "outcome"))
                && "ja-vi".equals(field(out.get(0), "pair")), "resetAll writes it: " + out);

        // a recording that gets no answer: after it timed out the answers meet their own recordings again
        out.clear();
        UtteranceTimeline q = new UtteranceTimeline(out::add);
        q.voiceStart(0); q.handedToRecogniser(1000);                  //u=1: no answer ever
        long later = 1000 + UtteranceTimeline.AWAITING_MAX_MS + 1;
        q.voiceStart(later); int u2 = q.handedToRecogniser(later + 1000);
        yes(out.size() == 1 && "discarded:timeout".equals(field(out.get(0), "outcome")), "the lost one is written as timeout: " + out);
        q.recognised(later + 2000, 0, "parakeet", "はい");
        int tr = q.translationStarts("はい", "ja-vi", later + 2100);
        q.translated(tr, later + 3000, false, false);
        yes(tr == u2 && out.size() == 2 && ("u=" + u2).equals(out.get(1).split(" ")[0]) && "parakeet".equals(field(out.get(1), "asr_engine"))
                && "ok".equals(field(out.get(1), "outcome")), "the next answer is the next recording's: " + out);

        // magi.419: 「はい」 recognised after 「はい、わかりました」: each text finds its own utterance (exact text first)
        out.clear();
        UtteranceTimeline ex = new UtteranceTimeline(out::add);
        ex.voiceStart(0); ex.handedToRecogniser(1000); ex.recognised(2000, 0, "parakeet", "はい、わかりました");
        ex.voiceStart(3000); int u6 = ex.handedToRecogniser(4000); ex.recognised(5000, 0, "parakeet", "はい");
        ex.notTranslated("はい", 5001, "bare_ending");
        yes(out.size() == 1 && ("u=" + u6).equals(out.get(0).split(" ")[0]) && ex.size() == 1, "discarding はい leaves はい、わかりました: " + out);
        out.clear();
        UtteranceTimeline ex2 = new UtteranceTimeline(out::add);
        ex2.voiceStart(0); int u5 = ex2.handedToRecogniser(1000); ex2.recognised(2000, 0, "parakeet", "はい、わかりました");
        ex2.voiceStart(3000); int u6b = ex2.handedToRecogniser(4000); ex2.recognised(5000, 0, "parakeet", "はい");
        int tr6 = ex2.translationStarts("はい", "ja-vi", 5100);
        int tr5 = ex2.translationStarts("はい、わかりました", "ja-vi", 5200);
        yes(tr6 == u6b && tr5 == u5 && out.isEmpty(), "translating はい takes its own utterance: " + tr6 + "/" + tr5 + " " + out);

        // a recording cut in two while the next voice has started: two answers for it, and the new voice stays open
        UtteranceTimeline sp = new UtteranceTimeline(out::add);
        sp.voiceStart(0); int first = sp.handedToRecogniser(1000);
        sp.voiceStart(1200); int second = sp.handedPart(1300);
        sp.recognised(2000, 0, "parakeet", "薬は飲みましたか"); sp.recognised(2500, 0, "parakeet_ne", "खाएँ");
        int next = sp.handedToRecogniser(3000);
        yes(sp.translationStarts("薬は飲みましたか", "ja-ne", 3100) == first && sp.translationStarts("खाएँ", "ne-ja", 3100) == second && next != second,
                "each part of a cut recording is its own utterance");

        // the next recording was handed on before the first one was cut in two: the second part answers before it
        UtteranceTimeline late = new UtteranceTimeline(out::add);
        late.voiceStart(0); int a1 = late.handedToRecogniser(1000);
        late.voiceStart(1200); int after = late.handedToRecogniser(4000);
        int a2 = late.handedPart(9000, a1), a3 = late.handedPart(9000, a2);
        yes(late.recognised(9100, 0, "p", "一") == a1 && late.recognised(9200, 0, "p", "二") == a2 && late.recognised(9300, 0, "p", "三") == a3
                && late.recognised(9400, 0, "p", "四") == after, "the parts of a recording answer before the one handed on meanwhile");

        // issue 445, 1-3: answers told with the number of their audio: swapped, missing, twice, after a stop
        out.clear();
        UtteranceTimeline num = new UtteranceTimeline(out::add);
        int[] said = new int[4];
        for (int i = 0; i < 4; i++) { num.voiceStart(i * 1000); yes(num.openId() != 0, "somebody speaks"); said[i] = num.handedToRecogniser(i * 1000 + 500); }
        yes(num.openId() == 0, "nobody speaks");
        yes(num.recognised(5000, said[2], "p", "三") == said[2] && num.recognised(5100, said[0], "p", "一") == said[0], "swapped answers keep their utterances");
        yes(num.recognised(5200, said[2], "p", "三") == 0, "the second answer for one is nothing");
        yes(num.recognised(5300, said[3], "p", "四") == said[3], "a missing answer (2) does not shift the next");
        num.reset(6000, "cancelled");
        num.voiceStart(6100); int fresh = num.handedToRecogniser(6200);
        yes(num.recognised(6300, said[1], "p", "") == 0 && num.recognised(6400, fresh, "p", "五") == fresh, "the answer for what was cancelled goes to nobody else");

        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("UtteranceTimelineTest: all passed");
    }
}
