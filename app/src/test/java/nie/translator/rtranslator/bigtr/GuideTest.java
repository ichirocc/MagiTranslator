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

    public static void main(String[] args) {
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
        n.phase = "download";
        n.progress = 40;
        n.minutesInStep = 3;
        n.etaS = 200;
        is(n, 2, Guide.Act.TALK, false, "40%", "fetched");
        has(n, "残りは目安で 3 分", "a guess of the rest");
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
        has(n, "30 分延ばす", "near the end");
        n.state = Mode.State.UNAVAILABLE;
        is(n, 3, Guide.Act.TALK, true, "返事を待って", "no answers for now");
        n.state = Mode.State.ENDED;
        for (String why : new String[]{"idle", "max", "user", "stopped"}) { n.ended = why; is(n, -1, Guide.Act.START, false, "終わりました", why); }
        for (String why : new String[]{"other", "silent"}) { n.ended = why; is(n, -1, Guide.Act.START, true, "終わりました", why); }
        System.out.println(failed == 0 ? "GuideTest OK" : failed + " FAILED");
        if (failed != 0) System.exit(1);
    }
}
