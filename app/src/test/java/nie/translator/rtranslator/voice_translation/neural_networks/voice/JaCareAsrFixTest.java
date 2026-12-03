package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** 移乗 misheard as 異常 / 以上 / 上を, fixed only where the context says transfer. Plain Java. */
public class JaCareAsrFixTest {
    static int failures = 0;

    static void eq(String want, String got) {
        if (want.equals(got)) System.out.println("ok   " + got);
        else { failures++; System.out.println("FAIL want " + want + "\n     got  " + got); }
    }

    public static void main(String[] args) {
        // device log magi.29
        eq("フルタさんをベッドに移乗して", JaCareAsrFix.fix("フルタさんをベッドに異常して"));
        eq("車椅子からベッドに移乗をしてください", JaCareAsrFix.fix("車椅子からベッドに上をしてください"));
        eq("ベッドから車椅子へ移乗します。", JaCareAsrFix.fix("ベッドから車椅子へ以上します。"));
        eq("トイレへの移乗介助をお願いします。", JaCareAsrFix.fix("トイレへの異常介助をお願いします。"));
        eq("移乗の介助が必要です。", JaCareAsrFix.fix("以上の介助が必要です。"));
        eq("移乗動作を確認します。", JaCareAsrFix.fix("移譲動作を確認します。"));
        // device magi.35: 車椅子 written クルマイス
        eq("鈴木さんをベッドからクルマイスに移乗してください。", JaCareAsrFix.fix("鈴木さんをベッドからクルマイスに異常してください。"));
        eq("ベットから車椅子に移乗します。", JaCareAsrFix.fix("ベットから車椅子に以上します。"));
        // device magi.50 (screenshot 2026-12-03)
        eq("フルタさんの移乗をしてください", JaCareAsrFix.fix("フルタさんの異常をしてください"));
        eq("ウルタさんの移乗をお願いします", JaCareAsrFix.fix("ウルタさんの以上をお願いします"));
        eq("移乗をしてください。", JaCareAsrFix.fix("異常をしてください。"));
        eq("フルタさんの目薬をしてください。", JaCareAsrFix.fix("フルタさんの目にすりをしてください。"));
        // left alone
        eq("以上をお願いします。", JaCareAsrFix.fix("以上をお願いします。"));
        eq("以上をもって終わります。", JaCareAsrFix.fix("以上をもって終わります。"));
        eq("体に異常をきたしました。", JaCareAsrFix.fix("体に異常をきたしました。"));
        eq("フルタさんの異常に気づきました。", JaCareAsrFix.fix("フルタさんの異常に気づきました。"));
        eq("目にすりきずがあります。", JaCareAsrFix.fix("目にすりきずがあります。"));
        eq("ベッドに異常は見られません。", JaCareAsrFix.fix("ベッドに異常は見られません。"));
        eq("以上です。", JaCareAsrFix.fix("以上です。"));
        eq("異常はありません。", JaCareAsrFix.fix("異常はありません。"));
        eq("ベッドの上を片付けてください。", JaCareAsrFix.fix("ベッドの上を片付けてください。"));
        eq("38度以上の熱があります。", JaCareAsrFix.fix("38度以上の熱があります。"));
        eq("ベッドに異常がないか見てください。", JaCareAsrFix.fix("ベッドに異常がないか見てください。"));
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
