package nie.translator.rtranslator.tools.gui;

/** Desk test of {@link ZoomPlace}: the picture enlarged with two fingers. */
public class ZoomPlaceTest {
    private static int failed = 0;

    private static void eq(double got, double want, String what) {
        boolean ok = Math.abs(got - want) < 0.01;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got " + got + ", want " + want));
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        ZoomPlace p = new ZoomPlace();
        p.sizes(1000, 2000, 2000, 1000);
        eq(p.scale(), 0.5, "whole at first");
        eq(p.left(), 0, "as wide as the view");
        eq(p.top(), 750, "in the middle of its height");
        p.zoom(0.2f, 500, 1000);
        eq(p.scale(), 0.5, "never smaller than whole");
        p.move(300, 300);
        eq(p.left(), 0, "a whole picture does not move sideways");
        eq(p.top(), 750, "nor up or down");

        //the point between the fingers stays: 250 of the view is 500 of the picture
        p.zoom(2, 250, 1000);
        eq(p.scale(), 1, "twice as large");
        eq((250 - p.left()) / p.scale(), 500, "the same place is under the fingers");
        p.move(5000, 0);
        eq(p.left(), 0, "no empty edge on the left");
        p.move(-5000, 0);
        eq(p.left(), -1000, "no empty edge on the right");
        eq(p.top(), 500, "still lower than the view: in the middle");

        p.sizes(1000, 2000, 2000, 1000);
        eq(p.scale(), 1, "the photo as it was, of the same size: still enlarged");
        eq(p.left(), -1000, "and at the same place");
        p.zoom(100, 500, 1000);
        eq(p.scale(), 0.5 * ZoomPlace.LARGEST, "the largest");
        p.zoom(Float.NaN, 0, 0);
        eq(p.scale(), 0.5 * ZoomPlace.LARGEST, "no number: nothing changes");
        p.sizes(2000, 1000, 2000, 1000);
        eq(p.scale(), 1, "the device turned: whole again");
        eq(p.left() + p.top(), 0, "and in its place");
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
        System.out.println("all ok");
    }
}
