package nie.translator.rtranslator.bigtr;

/** What the screen of the high-accuracy mode says in each situation. Plain Java, run by the release workflow. */
public final class GuideTest {
    private static int failed;

    private static void is(Guide.Now n, int step, Guide.Act act, boolean warn, String title, String what) {
        Guide g = Guide.of(n);
        boolean ok = g.step == step && g.act == act && g.warn == warn && g.title.contains(title) && !g.text.isEmpty() && (act == Guide.Act.NONE || !g.button.isEmpty());
        String all = g.title + g.text + g.button;
        ok &= !all.contains("Colab") && !all.contains("サーバ") && !all.contains("ノートブック") && !all.contains("GPU") && !all.contains("null");
        if (!ok) { failed++; System.out.println("FAIL " + what + ": " + g.step + " " + g.act + " " + g.warn + " " + g.title + " / " + g.text); }
    }

    private static void has(Guide.Now n, String part, String what) {
        if (!Guide.of(n).text.contains(part)) { failed++; System.out.println("FAIL " + what + ": " + Guide.of(n).text); }
    }

    private static void same(String got, String want, String what) {
        if (!want.equals(got)) { failed++; System.out.println("FAIL " + what + ": " + got); }
    }

    /** the record: why a sentence stays on the phone before the large model is usable, and the line at the record's head */
    private static void record() {
        Guide.Now n = new Guide.Now();
        same(Guide.stays(n), "使っていない", "record: off");
        same(Guide.record(n), "高精度で訳す: 使っていない", "record: off, nothing counted");
        n.state = Mode.State.PREPARING;
        n.waitsForUser = true;
        n.asked = true;   //a model chosen before: the tap on the switch stands for it, yet nothing is connected
        same(Guide.stays(n), "ログインと ▶ を待っている", "record: not signed in");
        n.waited = 37;
        same(Guide.record(n), "高精度で訳す: ログインと ▶ を待っている。大きなモデルが訳した 0 回、スマホの中で訳した 37 回（うち、使えるようになる前 37 回）", "record: switched on, never connected");
        n.smaller = true;
        is(n, 0, Guide.Act.PAGE, false, "もう 1 度", "no larger machine: the smaller one's page");
        has(n, "小さい方で開き直しました", "why it has to be pressed again");
        n.smaller = false;
        n.runAgain = true;
        same(Guide.stays(n), "▶ の押し直しを待っている", "record: stopped before");
        n.waitsForUser = n.runAgain = false;
        same(Guide.stays(n), "準備を頼んだところ", "record: asked for");
        for (String phase : new String[]{"install", "download", "load", "selftest"}) {
            n.phase = phase;
            n.progress = 40;
            same(Guide.stays(n), "準備中（" + phase + "）", "record: " + phase + " (no percent: the line is written when the reason changes)");
        }
        n.asked = false;
        n.phase = "idle";
        same(Guide.stays(n), "モデルを選んでいない", "record: connected, nothing chosen");
        n.model = "M1";
        same(Guide.stays(n), "モデルの準備を頼んでいない", "record: chosen, not asked for");
        n.refused = "too_big";
        same(Guide.stays(n), "準備を始められない（too_big）", "record: refused");
        n.noRoom = true;
        same(Guide.stays(n), "大きなモデル用の割り当てが無い", "record: no memory for a large model");
        n.phase = "error";
        same(Guide.stays(n), "準備に失敗（error）", "record: failed, kind not told");
        n.errorKind = "oom";
        same(Guide.stays(n), "準備に失敗（oom）", "record: failed");
        n.state = Mode.State.UNAVAILABLE;
        same(Guide.stays(n), "返事が続けて来ないので確かめている", "record: no answers");
        n.state = Mode.State.ENDED;
        n.ended = "idle";
        n.there = 5;
        n.here = 1;
        same(Guide.record(n), "高精度で訳す: 終わった（idle）。大きなモデルが訳した 5 回、スマホの中で訳した 38 回（うち、使えるようになる前 37 回）", "record: ended");
        n.ended = null;
        same(Guide.stays(n), "終わった（理由は不明）", "record: ended, not told why");
        n.state = Mode.State.READY;
        same(Guide.stays(n), "使える", "record: usable");
        for (Mode.State s : Mode.State.values()) {
            n.state = s;
            String line = Guide.record(n);
            if (line.contains("null") || line.contains("Colab") || line.contains("サーバ") || line.contains("ノートブック") || line.contains("GPU")) { failed++; System.out.println("FAIL record words: " + line); }
        }
    }

    public static void main(String[] args) {
        record();
        Guide.Now n = new Guide.Now();
        is(n, -1, Guide.Act.START, false, "使っていません", "off");
        n.state = Mode.State.PREPARING;
        n.waitsForUser = true;
        is(n, 0, Guide.Act.PAGE, false, "ログイン", "the user signs in");
        has(n, "別の方法を試す", "a passkey may not work");
        n.runAgain = true;
        is(n, 0, Guide.Act.PAGE, false, "もう 1 度", "stopped before");
        n.waitsForUser = false;
        n.phase = "idle";
        is(n, 1, Guide.Act.CHOOSE, false, "モデルを選んで", "connected, nothing chosen");
        n.room = 24.2;
        has(n, "大きい割り当て（24 GB）", "what was given");
        same(String.valueOf(Guide.of(n).percent), "-1", "nothing is prepared: no bar");
        n.room = 16.1;
        has(n, "小さい割り当て（16 GB）", "what was given, smaller");
        n.refused = "too_big";
        is(n, 1, Guide.Act.CHOOSE, true, "始められません", "too big");
        n.noRoom = true;
        is(n, 1, Guide.Act.PAGE, true, "動かせません", "no memory for a large model");
        n.noRoom = false;
        n.refused = null;
        n.model = "M1";
        n.asked = true;
        is(n, 2, Guide.Act.TALK, false, "始めて", "asked for, not told back yet");
        n.phase = "install";
        is(n, 2, Guide.Act.TALK, false, "道具", "tools put in first");
        same(String.valueOf(Guide.of(n).percent), "3", "the whole: just begun");
        n.phase = "download";
        n.progress = 40;
        n.minutesInStep = 3;
        n.etaS = 200;
        is(n, 2, Guide.Act.TALK, false, "40%", "fetched");
        has(n, "残りは目安で 3 分", "a guess of the rest");
        same(String.valueOf(Guide.of(n).percent), "45", "the whole: 40% of the model");
        n.phase = "load";
        is(n, 2, Guide.Act.TALK, false, "読み込んで", "read");
        n.phase = "error";
        n.errorKind = "download";
        is(n, 2, Guide.Act.TALK, false, "始めて", "an old failure is not shown while the next try is on its way");
        n.asked = false;
        is(n, 2, Guide.Act.AGAIN, true, "受け取れません", "download failed");
        n.errorKind = "oom";
        is(n, 1, Guide.Act.CHOOSE, true, "大きすぎて", "out of memory");
        n.errorKind = "selftest";
        is(n, 1, Guide.Act.CHOOSE, true, "試しの訳", "self test failed");
        n.errorKind = "internal";
        is(n, 2, Guide.Act.AGAIN, true, "動かせません", "any other failure");
        n.errorKind = null;
        is(n, 2, Guide.Act.AGAIN, true, "動かせません", "a failure without its kind");
        n.state = Mode.State.READY;
        n.minutesLeft = 20;
        is(n, 3, Guide.Act.TALK, false, "使えます", "ready");
        n.there = 5;
        n.here = 1;
        n.middleMs = 2340;
        n.lastReason = "timeout";
        has(n, "大きなモデル 5、スマホの中 1（返事まで 2.3 秒）", "counts");
        has(n, "間に合いませんでした", "why the last one stayed on the phone");
        n.minutesLeft = 4;
        has(n, "30 分延ばせます", "near the end");
        n.state = Mode.State.UNAVAILABLE;
        is(n, 3, Guide.Act.TALK, true, "返事を待って", "no answers for now");
        n.state = Mode.State.ENDED;
        for (String why : new String[]{"idle", "max", "user", "stopped"}) { n.ended = why; is(n, -1, Guide.Act.START, false, "終わりました", why); }
        for (String why : new String[]{"other", "silent"}) { n.ended = why; is(n, -1, Guide.Act.START, true, "終わりました", why); }
        System.out.println(failed == 0 ? "GuideTest OK" : failed + " FAILED");
        if (failed != 0) System.exit(1);
    }
}
