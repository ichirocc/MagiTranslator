package nie.translator.rtranslator.tools;

import java.util.Arrays;

/** which speech models a conversation keeps, which end of the app was for lack of memory, and the log line */
public class MemoryPlanTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        String app = "a.b";
        check(MemoryPlan.keep("ja", "ne").toString().equals("[ja, ne]"), "Japanese and Nepali");
        check(MemoryPlan.keep("vi-VN", "ja_JP").toString().equals("[ja, vi]"), "Vietnamese and Japanese, with regions");
        check(MemoryPlan.keep("ne", "vi").toString().equals("[ne, vi]"), "no Japanese: its model is not kept");
        check(MemoryPlan.keep("en", null).isEmpty(), "languages without a model of their own");

        check(MemoryPlan.endedForMemory(3, app, app, 30_000), "lack of memory 30 s ago");
        check(MemoryPlan.endedForMemory(3, app, app, 120_000), "lack of memory, just two minutes");
        check(!MemoryPlan.endedForMemory(3, app, app, 120_001), "lack of memory, longer ago");
        check(!MemoryPlan.endedForMemory(3, app, app, -5), "a time after the start (the clock was set)");
        check(!MemoryPlan.endedForMemory(16, app, app, 1_000), "an app update is no lack of memory");
        check(!MemoryPlan.endedForMemory(2, app, app, 1_000), "nor is a signal");
        check(!MemoryPlan.endedForMemory(3, app + ":npuprobe", app, 1_000), "nor the end of another process of the app");

        int[] r = MemoryPlan.resident("Name:\tx\nVmHWM:\t 3000000 kB\nVmRSS:\t 2097152 kB\nRssAnon:\t 1048576 kB\nRssFile:\t  1047552 kB\n");
        check(Arrays.equals(r, new int[]{2048, 1024, 1023}), "sizes read: " + Arrays.toString(r));
        check(Arrays.equals(MemoryPlan.resident("RssAnon: many kB"), new int[]{-1, -1, -1}), "nothing readable");
        check(MemoryPlan.line("x released", 12, new int[]{900, 0, 0}, new int[]{100, 60, 40}).equals("x released in 12 ms: -800 MB, now 100 MB (anonymous 60, files 40)"), "the line");
        check(MemoryPlan.line("x", 1, new int[]{-1, -1, -1}, new int[]{5, 5, 0}).contains(": ? MB"), "the line without the size before");

        java.util.Set<String> held = new java.util.TreeSet<>();
        check(!MemoryPlan.translates(held), "nothing loaded: hearing's TPU model waits");
        check(MemoryPlan.moved(held, "PLaMo opened") && MemoryPlan.translates(held) && !MemoryPlan.speech(held), "the translation model is no speech model");
        check(MemoryPlan.moved(held, "Parakeet ja loaded") && MemoryPlan.moved(held, "VietASR loaded"), "two models came");
        check(!MemoryPlan.moved(held, "Parakeet ja loaded"), "loaded again: nothing new");
        check(!MemoryPlan.moved(held, "Parakeet ne not loaded") && held.toString().equals("[PLaMo, Parakeet ja, VietASR]"), "one that failed is not held: " + held);
        check(MemoryPlan.moved(held, "VietASR released") && MemoryPlan.speech(held), "one left, one stays");
        check(MemoryPlan.moved(held, "speech models released for a photo") && held.toString().equals("[PLaMo]"), "a photo: only the translation model stays");
        check(!MemoryPlan.moved(held, "speech models released for a photo"), "a second photo: none left");
        check(MemoryPlan.settled("[PLaMo]", new int[]{900, 400, 500}).equals("in use [PLaMo]: 900 MB (anonymous 400, files 500)"), "the line of the memory in use");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
