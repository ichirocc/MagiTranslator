package nie.translator.rtranslator.bigtr;

/**
 * What the screen of the high-accuracy mode says now: which of the four steps, one heading, one explanation, and the one
 * button that goes on. Plain Java, tested on the desk. The words name no server, notebook or graphics card.
 */
public final class Guide {
    /** what the one large button does */
    public enum Act { START, PAGE, CHOOSE, AGAIN, TALK, NONE }

    /** what is known now; filled in by BigTrMode */
    public static final class Now {
        public Mode.State state = Mode.State.OFF;
        public Where where = Where.SERVER;
        /** the page does not answer: the user signs in and presses play there; runAgain: it was stopped before */
        public boolean waitsForUser, runAgain;
        /** no larger machine was free: the page asks for a smaller one now, and its ▶ has to be pressed too */
        public boolean smaller;
        /** the model's name, null: none chosen yet */
        public String model;
        /** idle, install, download, load, selftest, ready, error as the other side tells it; "" not told yet */
        public String phase = "";
        public int progress = -1, etaS = -1;
        /** no memory for a large model was given: none can be prepared */
        public boolean noRoom;
        /** the memory given for a large model, in GB; -1: not told */
        public double room = -1;
        public String errorKind;
        /** why the last model was not taken (too_big, busy, no_answer ...), null: it was */
        public String refused;
        /** a chosen model is on its way to being prepared, though the other side does not tell it yet */
        public boolean asked;
        public String ended;
        public int minutesInStep, minutesLeft = -1;
        /** sentences translated by the large model / by the phone since the start, and the middle of its times */
        public int there, here;
        public long middleMs;
        /** why the last sentence stayed on the phone, null: it did not */
        public String lastReason;
        /** times a sentence stayed on the phone because the large model was not usable when it came */
        public int waited;
    }

    public static final String[] STEPS = {"つなぐ", "モデル", "準備", "会話"};

    /** 0 to 3, the step the user is in; -1: off or over */
    public final int step;
    public final String title, text, button;
    public final Act act;
    /** how far the whole preparation is, 0 to 100; -1: nothing is being prepared */
    public int percent = -1;
    /** minutes until the time limit ends it, while a model is usable; -1: not told */
    public int minutesLeft = -1;
    /** something went wrong (shown in the colour of a warning) */
    public final boolean warn;

    private Guide(int step, boolean warn, String title, String text, Act act, String button) {
        this.step = step;
        this.warn = warn;
        this.title = title;
        this.text = text;
        this.act = act;
        this.button = button;
    }

    public static Guide of(Now n) {
        switch (n.state) {
            case OFF: return new Guide(-1, false, "使っていません",
                    "スマホの外の大きなモデルが訳します。聞き取った文はスマホの外へ出ます。準備には 10〜25 分かかる見込みです。まとまった会話の前に始めてください。", Act.START, "はじめる");
            case ENDED: return new Guide(-1, "other".equals(n.ended) || "silent".equals(n.ended), "終わりました",
                    ("idle".equals(n.ended) ? "使わない時間が続いたので、自動で終わりました。"
                            : "max".equals(n.ended) ? "時間の上限になったので、自動で終わりました。"
                            : "user".equals(n.ended) ? ""
                            : "stopped".equals(n.ended) ? "使わない時間が続いたか、時間の上限になりました。"
                            : "other".equals(n.ended) ? "つないだ先が新しくなり、準備したモデルが消えました。もう一度はじめると、同じモデルを準備します。" : "返事が無くなりました。")
                            + "いまはスマホの中のモデルで訳しています。", Act.START, "もう一度はじめる");
            case UNAVAILABLE: return new Guide(3, true, "返事を待っています",
                    "返事が続けて来なかったので、いまはスマホの中のモデルで訳しています。10 秒ごとに確かめ、戻れば自動で続けます。", Act.TALK, "会話に戻る");
            case READY: {
                Guide g = new Guide(3, false, "使えます", ready(n), Act.TALK, "会話に戻る");
                g.minutesLeft = n.minutesLeft;
                return g;
            }
            default: return preparing(n);
        }
    }

    private static Guide preparing(Now n) {
        if (n.waitsForUser && n.smaller) return new Guide(0, false, "▶ をもう 1 度押してください",
                "大きい方の割り当てが空いていないので、小さい方で開き直しました。▶ をもう 1 度押すとつながります。選べるモデルは少なくなります。", Act.PAGE, "▶ を押しに行く");
        if (n.waitsForUser) return new Guide(0, false, n.runAgain ? "▶ をもう 1 度押してください" : "ログインして ▶ を押してください",
                "次の画面で Google にログインし、▶ を 1 度押します。つながると、この画面に自動で戻ります。\nパスキーは使えないことがあります。そのときは「別の方法を試す」からパスワードで入ってください。", Act.PAGE, "ページを開く");
        if ("install".equals(n.phase)) return step(n, "訳すための道具を用意しています（最初だけ、数分）");
        if ("download".equals(n.phase)) return step(n, "モデルを受け取っています" + (n.progress > 0 ? " " + n.progress + "%" : ""));
        if ("load".equals(n.phase)) return step(n, "モデルを読み込んでいます" + (n.progress > 0 ? " " + n.progress + "%" : ""));
        if ("selftest".equals(n.phase)) return step(n, "試しに訳して確かめています");
        if (n.asked) return step(n, "準備を始めています");
        if (n.errorKind != null || "error".equals(n.phase)) {
            String kind = n.errorKind == null ? "" : n.errorKind;
            switch (kind) {
                case "download": return new Guide(2, true, "モデルを受け取れませんでした", "通信が切れたか、置き場所が足りません。もう一度押すと、最初からやり直します。", Act.AGAIN, "もう一度準備する");
                case "oom": return new Guide(1, true, "このモデルは大きすぎて動きません", "もっと小さいモデルを選んでください。", Act.CHOOSE, "別のモデルを選ぶ");
                case "selftest": return new Guide(1, true, "試しの訳が正しく出ませんでした", "このモデルは会話に使わず、止めてあります。別のモデルを選んでください。", Act.CHOOSE, "別のモデルを選ぶ");
                default: return new Guide(2, true, "モデルを動かせませんでした", "もう一度準備するか、下の「モデル」で別のモデルにしてください。", Act.AGAIN, "もう一度準備する");
            }
        }
        if (n.noRoom) return new Guide(1, true, "いまは動かせません", NONE_FITS, Act.PAGE, "ページを開く");
        if (n.refused != null) return new Guide(1, true, "準備を始められませんでした", refused(n.refused), Act.CHOOSE, "モデルを選ぶ");
        return new Guide(1, false, "つながりました。モデルを選んでください", room(n) + "選んだモデルの受け取りが、ここで始まります。", Act.CHOOSE, "モデルを選ぶ");
    }

    private static Guide step(Now n, String title) {
        Guide g = new Guide(2, false, title, (n.model == null ? "" : n.model + "\n") + (n.minutesInStep > 0 ? "この段で " + n.minutesInStep + " 分たちました。" : "")
                + (n.etaS > 0 ? "残りは目安で " + Math.max(1, Math.round(n.etaS / 60f)) + " 分です。" : "")
                + "\n待つだけで大丈夫です。使えるようになったら知らせます。それまではスマホの中のモデルで訳すので、この画面を閉じて会話を始めてもかまいません。", Act.TALK, "会話に戻る");
        g.percent = percent(n.phase, n.progress);
        return g;
    }

    /** the four parts as long as they took on a real machine (12-30, 526 s: tools 164, model 192, reading 168, trial 2) */
    static int percent(String phase, int progress) {
        int p = Math.max(0, Math.min(100, progress));
        switch (phase) {
            case "download": return 31 + p * 36 / 100;
            case "load": return 67 + p * 31 / 100;
            case "selftest": return 98;
            default: return 3;
        }
    }

    /** the size of what was given, in words: it decides which models can be chosen */
    static String room(Now n) {
        return n.room < 1 ? "" : (n.room >= 20 ? "大きい割り当て（" : "小さい割り当て（") + Math.round(n.room) + " GB）です。"
                + (n.room >= 20 ? "重いモデルも選べます。" : "選べるモデルは少なめです。");
    }

    private static String ready(Now n) {
        StringBuilder s = new StringBuilder();
        if (n.minutesLeft >= 0 && n.minutesLeft <= Mode.SOON_MIN) s.append("あと ").append(n.minutesLeft).append(" 分で終わります。続けるときは、下の「残り時間」を押すと 30 分延ばせます。\n");
        if (n.where == Where.PHONE) return s.append("いまの設定は「端末だけ」なので、会話の文は送っていません。").toString();
        if (n.where == Where.BOTH) s.append("ふだんは端末で訳し、順番待ちがたまったときだけサーバーへ送ります。\n");
        if (n.there + n.here == 0) return s.append("会話を始めると、ここに訳した数が出ます。").toString();
        s.append("訳した文: 大きなモデル ").append(n.there).append("、スマホの中 ").append(n.here);
        if (n.there > 0) s.append(String.format(java.util.Locale.ROOT, "（返事まで %.1f 秒）", n.middleMs / 1000.0));
        if (n.lastReason != null) s.append("\n直前の文はスマホの中で訳しました: ").append(reason(n.lastReason));
        return s.toString();
    }

    /** for the record: why a sentence stays on the phone now (where the mode stands; no sentence, no count that moves) */
    public static String stays(Now n) {
        switch (n.state) {
            case OFF: return "使っていない";
            case ENDED: return "終わった（" + (n.ended == null ? "理由は不明" : n.ended) + "）";
            case UNAVAILABLE: return "返事が続けて来ないので確かめている";
            case READY: return "使える";
            default: break;
        }
        if (n.waitsForUser) return n.runAgain ? "▶ の押し直しを待っている" : "ログインと ▶ を待っている";
        if ("install".equals(n.phase) || "download".equals(n.phase) || "load".equals(n.phase) || "selftest".equals(n.phase)) return "準備中（" + n.phase + "）";
        if (n.asked) return "準備を頼んだところ";
        if (n.errorKind != null || "error".equals(n.phase)) return "準備に失敗（" + (n.errorKind == null ? "error" : n.errorKind) + "）";
        if (n.noRoom) return "大きなモデル用の割り当てが無い";
        if (n.refused != null) return "準備を始められない（" + n.refused + "）";
        return n.model == null ? "モデルを選んでいない" : "モデルの準備を頼んでいない";
    }

    /** one line for the head of the app's record: where the mode stands, and where the sentences went since it was switched on */
    public static String record(Now n) {
        String line = "高精度で訳す: " + stays(n);
        if (n.there + n.here + n.waited == 0) return line;
        return line + "。大きなモデルが訳した " + n.there + " 回、スマホの中で訳した " + (n.here + n.waited) + " 回（うち、使えるようになる前 " + n.waited + " 回）";
    }

    /** why a sentence stayed on the phone, in words */
    static String reason(String r) {
        switch (r) {
            case "timeout": return "返事が間に合いませんでした";
            case "too_long": return "文が長すぎました";
            case "lang": return "この言語は扱えません";
            case "no_bridge": return "つながりが切れました";
            default: return "いまは受け付けていません（" + r + "）";
        }
    }

    /** why a model is not prepared, in words */
    public static String refused(String error) {
        switch (error) {
            case "too_big": return "選んだモデルは、いまの割り当てでは使えません。一覧の上の、選べるモデルにしてください。";
            case "busy": return "別の準備が進んでいます。終わってから選び直してください。";
            case "no_answer": return "返事がありませんでした。もう一度選んでください。";
            case "none_fits": return NONE_FITS;
            default: return "もう一度選んでください（" + error + "）。";
        }
    }

    public static final String NONE_FITS = "いまは、どのモデルも動かせません。大きなモデル用の割り当てが付いていないようです。使える量が尽きたか、混んでいるときに起こります。ページで割り当て（ランタイムのタイプ）を確かめるか、時間をおいてやり直してください。";
}
