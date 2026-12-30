package nie.translator.rtranslator.bigtr;

import java.util.LinkedHashMap;
import java.util.Map;

/** Plain Java: java -cp ... nie.translator.rtranslator.bigtr.ModeTest */
public final class ModeTest {
    private static int failed;

    private static void check(boolean ok, String what) {
        if (!ok) { failed++; System.out.println("FAIL " + what); }
    }

    private static BigTr.Health health(String phase, boolean ready, String boot, Object... more) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("phase", phase);
        m.put("ready", ready);
        m.put("boot", boot);
        for (int i = 0; i + 1 < more.length; i += 2) m.put((String) more[i], more[i + 1]);
        return new BigTr.Health(m);
    }

    public static void main(String[] args) {
        Mode m = new Mode();
        check(!m.maySend() && m.label(0).isEmpty(), "off: nothing sent, nothing shown");
        m.health(health("ready", true, "b1"));
        check(!m.maySend(), "off: an answer does not turn it on");
        {   //begun anew over there while a model was prepared (device 12-30 12:37): the preparation starts again, twice at most
            Mode p = new Mode();
            p.switchedOn();
            p.health(health("install", false, "a"));
            check(!p.takeAgain(), "the same one: nothing to ask again");
            p.health(health("idle", false, "b"));
            check(p.state() == Mode.State.PREPARING && p.takeAgain() && !p.takeAgain(), "anew: the model is asked for once more");
            p.health(health("idle", false, "c"));
            p.health(health("idle", false, "d"));
            check(p.state() == Mode.State.ENDED && "other".equals(p.ended()), "the third time: over");
        }
        m.switchedOn();
        check(m.state() == Mode.State.PREPARING && !m.maySend(), "on: being prepared, nothing sent yet");
        m.health(health("download", false, "b1", "progress", 40.0));
        check(m.label(0).contains("40%") && !m.maySend(), "progress shown");
        m.health(health("ready", true, "b1", "stop_at", 6000.0, "idle_stop_at", 1200.0));
        check(m.maySend() && m.minutesLeft(0) == 20 && m.label(0).contains("20"), "ready: sent, minutes from the earlier stop");
        //one failure does not stop the sending; a sentence refused for itself does not count
        m.sent(false, "timeout", 0);
        m.sent(false, "too_long", 0);
        check(m.maySend(), "one failure: still sent");
        m.sent(true, null, 0);
        m.sent(false, "internal", 0);
        check(m.maySend(), "a success between: counted anew");
        m.sent(false, "timeout", 1000);
        check(!m.maySend() && m.state() == Mode.State.UNAVAILABLE && m.probeDue(1000), "two in a row: not sent, asked at once");
        m.probed(null, 1000);
        check(!m.probeDue(5000) && m.probeDue(11000), "asked again ten seconds later");
        m.probed(health("ready", true, "b1"), 11000);
        check(m.maySend(), "same machine, ready: back");
        //three unanswered: over
        m.sent(false, "timeout", 0);
        m.sent(false, "timeout", 0);
        m.probed(null, 0);
        m.probed(null, 10000);
        check(m.state() == Mode.State.UNAVAILABLE, "two unanswered: still asking");
        m.probed(null, 20000);
        check(m.state() == Mode.State.ENDED && !m.maySend() && !m.label(0).isEmpty(), "three unanswered: ended");
        check(!m.switchedOff(), "ended: nothing to tell the other side");
        //another machine, and stopped
        m.switchedOn();
        m.health(health("ready", true, "b1"));
        m.health(health("ready", true, "b2"));
        check(m.state() == Mode.State.ENDED, "another machine: ended");
        m.switchedOn();
        m.health(health("ready", true, "b2"));
        m.health(health("stopped", false, "b2"));
        check(m.state() == Mode.State.ENDED, "stopped: ended");
        m.switchedOn();
        m.health(health("ready", true, "b2"));
        m.health(health("stopped", false, "b2", "why", "idle"));
        check("idle".equals(m.ended()), "why it ended");
        m.switchedOn();
        m.health(health("idle", false, "b2", "gpu_gb", 0.0));
        check(m.noRoom() && "idle".equals(m.phase()) && m.ended() == null, "no memory given, told by the other side");
        m.health(health("download", false, "b2", "gpu_gb", 24.2, "step", "install", "progress", 0.0));
        check("install".equals(m.phase()) && !m.noRoom() && m.state() == Mode.State.PREPARING, "the finer step of a preparation");
        m.switchedOn();
        m.health(health("ready", true, "b3"));
        m.sent(false, "timeout", 0);
        m.sent(false, "timeout", 0);
        m.probed(health("ready", true, "b4"), 0);
        check(m.state() == Mode.State.ENDED, "asked again, another machine: ended");
        //a failed preparation is said, and nothing is sent
        m.switchedOn();
        m.health(health("error", false, "b5", "error_kind", "oom"));
        check(!m.maySend() && "oom".equals(m.errorKind()) && !m.label(0).isEmpty(), "failed preparation: said");
        check(m.switchedOff() && m.state() == Mode.State.OFF, "off after it was reached: the other side is told");
        for (Mode.State s : Mode.State.values()) check(s != null, "");
        String all = "";
        m.switchedOn(); all += m.label(0);
        m.health(health("ready", true, "b6")); all += m.label(0);
        m.sent(false, "timeout", 0); m.sent(false, "timeout", 0); all += m.label(0);
        check(!all.contains("Colab") && !all.contains("サーバ") && !all.contains("ノートブック") && !all.contains("GPU"), "no word of a server on screen");
        System.out.println(failed == 0 ? "ModeTest OK" : failed + " FAILED");
        if (failed != 0) System.exit(1);
    }
}
