// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
/*
 * Copyright 2016 Luca Martino.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copyFile of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import android.os.Looper;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;

import androidx.annotation.NonNull;

import java.util.ArrayList;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.tools.gui.messages.Message;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.ErrorCodes;
import nie.translator.rtranslator.tools.Tools;
import nie.translator.rtranslator.tools.gui.messages.GuiMessage;
import nie.translator.rtranslator.voice_translation.VoiceTranslationService;
import nie.translator.rtranslator.voice_translation.neural_networks.NeuralNetworkApiResult;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.Recognizer;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.RecognizerListener;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.RecognizerMultiListener;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.Recorder;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.SpeakerSplit;


public class WalkieTalkieService extends VoiceTranslationService {
    /** id of the latest manual recording (left / right / auto button) */
    private volatile int manualRecordingId = 0;
    /** the parts of language-button recordings handed to the recognizer and not answered yet, by the number of their
     *  utterance: the recording's id for its last part, minus the id for a part cut off at a pause while it went on
     *  (simultaneous translation, Recorder.setPhraseSplitting), whose result does not end the recording */
    private final nie.translator.rtranslator.tools.HandedParts handedParts = new nie.translator.rtranslator.tools.HandedParts();

    private static final int TIME_BEFORE_REACTIVATING_TTS_AFTER_VOICE_END = 500;
    /** settings key: conversation mode (a language button keeps listening through silences; see Recorder.setKeepListening) */
    public static final String CONVERSATION_MODE_KEY = "conversationMode";
    /** manual parts handed to recognition whose translation has not been shown yet (the recorder holds new cuts
     *  while there are many, so the delay of a long talk does not keep growing; PhraseSplit.mayCut) */
    private final java.util.concurrent.atomic.AtomicInteger partsInFlight = new java.util.concurrent.atomic.AtomicInteger();
    private volatile long partsInFlightChanged = 0;
    /** conversation hand-over: the language button pressed while the other one was recording; started once the
     *  other recording has handed on its last part (0 none, 1 first, 2 second) */
    private volatile int handOverTo = 0;

    private void partStarted() {
        partsInFlight.incrementAndGet();
        partsInFlightChanged = System.currentTimeMillis();
        notifyBusy();
    }

    // ---- magi.197: what the app is doing, for the operator (asked 12-08: "frozen or working?") ----
    /** parts given to the recogniser and not answered yet */
    private final java.util.concurrent.atomic.AtomicInteger recognizing = new java.util.concurrent.atomic.AtomicInteger();
    private int lastBusy = -1;   //main thread

    private void recognitionStarted() {
        recognizing.incrementAndGet();
        notifyBusy();
    }

    /** setting speakerSplit: looks for another person's voice in the recordings, one after the other */
    private final java.util.concurrent.atomic.AtomicInteger speakerQueue = new java.util.concurrent.atomic.AtomicInteger();   //the one looked at and those after it
    private final java.util.concurrent.ExecutorService speakerThread = java.util.concurrent.Executors.newSingleThreadExecutor();

    /**
     * Recorder thread: hands the recording (already counted as one) on in parts of one voice each. The comparison runs on
     * its own thread, so the microphone listens on. False when the service is ending: nothing was taken.
     */
    private boolean recogniseBySpeaker(Recognizer recognizer, float[] data, String language1, String language2, int utterance, boolean unvoiced) {
        final int generation = recognizer.generation();
        speakerQueue.incrementAndGet();
        try {
            speakerThread.execute(() -> {
                try {
                    float[][] parts = {data};
                    //noise by partVoiceCheck: left whole, the recogniser drops it (cut, its parts went on unchecked)
                    if (!unvoiced && generation == recognizer.generation() && !recognizer.noiseOnlyAhead(data)) parts = SpeakerSplit.parts(this, data,
                            nie.translator.rtranslator.tools.NoiseGuard.othersRest()
                                    || nie.translator.rtranslator.tools.HearBrake.pausesOnly(translationsWaiting(), speakerQueue.get() - 1, screenIsOn()));
                    if (parts.length > 1) nie.translator.rtranslator.tools.Timeline.split(data, parts);
                    //one answer comes for each part: all are counted before the first can be answered
                    int[] said = new int[parts.length];
                    said[0] = utterance;
                    for (int i = 1; i < parts.length; i++) {
                        recognitionStarted();
                        said[i] = utterances.handedPart(instantNow(), said[i - 1]);
                        instantRow.handed(instantNow());
                    }
                    for (int i = 0; i < parts.length; i++) {
                        nie.translator.rtranslator.tools.FlowShadow.handing(said[i]);
                        recognizer.recognize(parts[i], SPEECH_BEAM_SIZE, language1, language2, unvoiced, generation, said[i]);
                    }
                    for (int i = 0; i < parts.length && !unvoiced; i++) tellPerson(said[i], parts[i]);   //after them: the words come first
                } finally {
                    speakerQueue.decrementAndGet();
                }
            });
            return true;
        } catch (java.util.concurrent.RejectedExecutionException e) {
            speakerQueue.decrementAndGet();
            return false;
        }
    }

    // ---- setting speakerColors: a row in the colour of the person who spoke ----
    private final nie.translator.rtranslator.voice_translation.neural_networks.voice.VoicePeople people =
            new nie.translator.rtranslator.voice_translation.neural_networks.voice.VoicePeople();
    private final java.util.concurrent.atomic.AtomicInteger voicesWaiting = new java.util.concurrent.atomic.AtomicInteger();
    /** voices waiting to be told, at most: with more the sentences go on without a person */
    private static final int MOST_VOICES_WAITING = 4;
    /** main thread: the rows shown before their voice was told, by their utterance */
    private final java.util.Map<GuiMessage, Integer> rowsWithoutPerson = new java.util.LinkedHashMap<>();

    /** any thread: the voice of the sound that was handed on as {@code utterance} is told on the speaker thread */
    private void tellPerson(int utterance, float[] sound) {
        if (!SpeakerSplit.tellsPeople(this) && !SpeakerSplit.restsLanguages(this)) return;
        if (voicesWaiting.incrementAndGet() > MOST_VOICES_WAITING) { voicesWaiting.decrementAndGet(); return; }
        people.expected(utterance);
        try {
            final Recognizer hearing = speechRecognizer;
            speakerThread.execute(() -> {
                try {
                    //with work waiting the translations need the cores (HearBrake): the row stays grey then
                    if (destroyed || nie.translator.rtranslator.tools.NoiseGuard.othersRest() || nie.translator.rtranslator.tools.HearBrake.pausesOnly(translationsWaiting(), speakerQueue.get(), screenIsOn()))
                        people.heard(utterance, null, 0, instantNow());
                    //noise by partVoiceCheck (the recogniser drops it): no voice to tell. Its answer is kept, so it is not heard twice
                    else if (hearing != null && hearing.noiseOnlyAhead(sound)) people.heard(utterance, null, 0, instantNow());
                    else SpeakerSplit.voice(this, sound, (voice, ms) -> people.heard(utterance, voice, ms, instantNow()));
                } finally {
                    voicesWaiting.decrementAndGet();
                }
                mainHandler.post(() -> personTold(utterance));
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            voicesWaiting.decrementAndGet();   //the service is ending
        }
    }

    /** setting speakerLanguage, asked on the recogniser's thread: the only language of the person who speaks in the sound */
    private final Recognizer.VoiceLanguage voiceLanguage = new Recognizer.VoiceLanguage() {
        @Override
        public boolean anybody(String language) {
            return !destroyed && SpeakerSplit.restsLanguages(WalkieTalkieService.this) && people.speaksOnly(language, instantNow());
        }

        @Override
        public String only(float[] sound) {
            String[] language = {null};
            SpeakerSplit.voiceNow(WalkieTalkieService.this, sound, (voice, ms) -> language[0] = people.onlyLanguage(voice, ms, instantNow()));
            return language[0];
        }
    };

    /** main thread: the row of a translation, with the person who spoke when the setting is on */
    private GuiMessage withPerson(GuiMessage row, int utterance) {
        if (!SpeakerSplit.tellsPeople(this)) return row;
        row.saidBy(people.number(utterance, row.isMine()));
        rowsWithoutPerson.keySet().removeIf(old -> old.getMessageID() == row.getMessageID());
        if (row.getPerson() == 0 && people.pending(utterance)) rowsWithoutPerson.put(row, utterance);
        return row;
    }

    private void personTold(int utterance) {
        if (destroyed) return;
        for (java.util.Iterator<java.util.Map.Entry<GuiMessage, Integer>> it = rowsWithoutPerson.entrySet().iterator(); it.hasNext(); ) {
            java.util.Map.Entry<GuiMessage, Integer> e = it.next();
            if (e.getValue() != utterance) continue;
            it.remove();
            GuiMessage row = e.getKey();
            int n = people.number(utterance, row.isMine());
            if (n == 0) continue;
            row.saidBy(n);
            notifyMessage(row);
            addOrUpdateMessage(row);
        }
    }

    /** main thread: the utterance of the result that is being delivered (set by translate's listener) */
    private int utteranceDelivered = 0;

    private void recognitionDone() {
        recognizing.updateAndGet(v -> Math.max(0, v - 1));
        notifyBusy(BUSY_RECOGNIZING);   //magi.379: a recognition ended
    }

    /** 1 recognising, 2 translating (a part recognised, its translation not shown yet), 0 idle; sent when it changes */
    private void notifyBusy() {
        notifyBusy(BUSY_IDLE);
    }

    /** magi.379 (desk check): also sent when a recognition or a part's translation ended (progress) while the app stays
     *  busy, so the screen counts the wait from the last one that ended: a long talk whose parts keep coming out is
     *  not shown as stuck, a translation that never ends is, though parts are still recognised (tools.BusyClock) */
    private void notifyBusy(int progress) {
        mainHandler.post(() -> {
            int state = recognizing.get() > 0 ? BUSY_RECOGNIZING : partsInFlight.get() > 0 ? BUSY_TRANSLATING : BUSY_IDLE;
            if (state == lastBusy && (progress == BUSY_IDLE || state == BUSY_IDLE)) return;
            lastBusy = state;
            notifyBusyState(state, progress);
        });
    }

    /** a part's translation was shown, failed or skipped (auto-mode results also pass here: never below 0) */
    private void partDone() {
        partsInFlight.updateAndGet(v -> Math.max(0, v - 1));
        partsInFlightChanged = System.currentTimeMillis();
        notifyBusy(BUSY_TRANSLATING);   //magi.379: a part's translation ended
    }

    // a Japanese part that stopped mid-sentence (「古田さんを」), waiting to go with the next part of its recording
    private final Object heldLock = new Object();
    private String heldText = null;
    private CustomLocale heldLanguage = null;
    private int heldRecording = 0;
    private static final Object HELD_FLUSH = new Object();
    /** a held part is translated on its own after this long (the speaker stopped there) */
    private static final int HELD_MAX_MILLIS = 2000;   //6000 until magi.624 (user 12-29: a short held part kept its translation back for 6 s)
    /**
     * The wait is counted from the end of speech: while the next part is being spoken it does not run out (device
     * magi.137 13:22: the 6 s ran out at 18.6 s while the second sentence was spoken until 19.0 s, so the first one
     * was translated alone and 「その後に」 dangled). It never goes past this from the first hold (TV sound speaks on).
     */
    private static final int HELD_CAP_MILLIS = 15000;
    /** how often a held part looks whether the part being recognised after it has been answered */
    private static final int HELD_LOOK_MILLIS = 200;
    /** heldLock: the held part waited for the answer of a later part at its last look */
    private boolean heldForPart = false;
    /** a longer part is not held: it is no clipped phrase (device magi.137 12:38: 100 chars of TV advert held, then
     *  joined to the staff member's 「…移乗してください」 9 s later and translated as one 12 s sentence) */
    private static final int HELD_MAX_CHARS = 60;
    private long heldSince = 0;
    private boolean voiceGoesOn = false;
    /** when speech last ended (uptime), for the wait of a held part */
    private long voiceEndedAt = 0;

    /**
     * Translates a recognised manual part (recording: its id, minus the id for a part cut at a pause). A held part of
     * the same recording goes in front; a Japanese part that stops in the middle of a sentence waits for the next
     * one (PhraseSplit.jaContinues: translated alone, 「古田さんを」 became फिल्टरजीलाई).
     */
    /** magi.319: a result less sure than this is translated without the conversation history */
    private static final double NO_HISTORY_SCORE = -0.9;

    /** the last recognised part of a recording (heldLock): the next part's lead-in may repeat its last words */
    private String lastPartText = null;
    private CustomLocale lastPartLanguage = null;
    private int lastPartRecording = 0;

    /** inside a result callback: the part this answer is for (null: none waits for it). Parts before it whose answer
     *  never came no longer count as being worked on */
    private nie.translator.rtranslator.tools.HandedParts.Part answeredPart() {
        nie.translator.rtranslator.tools.HandedParts.Part part = handedParts.answered(answeredUtterance());
        if (part == null || part.lost > 0) Log.w("walkieTalkie", "an answer " + (part == null ? "for no part" : "past " + part.lost + " parts without one") + "; " + handedParts.counts());
        if (part != null) for (int i = 0; i < part.lost; i++) { recognitionDone(); partDone(); }
        return part;
    }

    /** the recogniser's number for the answer it is giving now (called inside its callback) */
    private int answeredUtterance() {
        Recognizer r = speechRecognizer;
        return r == null ? 0 : r.answeredUtterance();
    }

    private boolean capWholeNow() {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean(nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.CAP_WHOLE_NOW_KEY, false);
    }

    private void translateRecognized(String text, CustomLocale language, int recording, boolean capCut, boolean leadSpoken) {
        String now = null;   //magi.428: the earlier sentences of a part cut at the cap, translated now
        long heldSinceKept = -1;
        long heldBefore = -1;   //when the part now joined in front was first held
        boolean dropBare = false;
        synchronized (heldLock) {
            //the lead-in of this part heard the end of the previous one again (device 12-16: 「…中村さんめん」 then
            //「村さんです…」): the repeated start is dropped (PhraseSplit.dropOverlap)
            if (!isMetaText(text)) {
                if (lastPartText != null && lastPartRecording == Math.abs(recording) && language.equals(lastPartLanguage)) {
                    String trimmed = !leadSpoken ? text : nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.dropOverlap(lastPartText, text);
                    if (!trimmed.equals(text)) Log.i("walkieTalkie", "lead-in heard twice: " + (text.length() - trimmed.length()) + " chars dropped");
                    lastPartText = text;
                    text = trimmed;
                } else {
                    lastPartText = text;
                }
                lastPartLanguage = language;
                lastPartRecording = Math.abs(recording);
            }
        }
        String joined = text;
        synchronized (heldLock) {
            if (heldText != null) {
                if (heldRecording == Math.abs(recording) && language.equals(heldLanguage)) {
                    heldBefore = heldSince;
                    if (isMetaText(text)) heldSinceKept = heldSince;
                    joined = isMetaText(text) ? heldText : !"ja".equals(language.getLanguage()) ? heldText + text
                            : nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.joinHeld(heldText, text,
                                    held -> nie.translator.rtranslator.jane.SentenceEnd.complete(held, "ja"));
                    clearHeldLocked();
                } else {
                    flushHeldLocked();   //another recording or language: the held part goes on its own first
                }
            }
            //device magi.150: after 「…介助をします。」 a 2.9 s tail came back as 「です。」 alone and was translated as
            //यो हो (“this is”); a bare ending with nothing before it says nothing: dropped (with a held part it is joined)
            if ("ja".equals(language.getLanguage()) && (BARE_ENDING.matcher(joined.trim()).matches() || LONE_PARTICLE.matcher(joined.trim()).matches())) {
                Log.i("walkieTalkie", "dropped a bare sentence ending: " + joined.trim().length() + " chars");
                utterances.notTranslated(joined, instantNow(), "bare_ending");   //magi.414
                partDone();
                dropBare = true;
            }
            if (!dropBare) {
            //held only while its recording goes on (a later part can still come)
            boolean goesOn = -recording == manualRecordingId && (manualRecognizingFirstLanguage || manualRecognizingSecondLanguage);
            //magi.428 (setting capPartJoin): a part cut at the length cap stops inside its last sentence. The earlier
            //sentences go now; the last one (its 「。」 off) waits for the next part, whatever its length (no
            //HELD_MAX_CHARS), and goes alone through the held flush (HELD_CAP_MILLIS at the latest) if none comes
            String[] cap = capCut && recording < 0 && goesOn && "ja".equals(language.getLanguage()) && !isMetaText(joined)
                    && androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)
                            .getBoolean(nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.CAP_PART_JOIN_KEY, false)
                    ? nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.capHold(joined, heldBefore >= 0, last ->
                            capWholeNow() && nie.translator.rtranslator.jane.SentenceEnd.complete(last, "ja"), capWholeNow()) : null;
            if (cap != null) {
                //the same sentence held again keeps its first time, so that HELD_CAP_MILLIS ends the wait
                long since = cap[0].isEmpty() && heldBefore >= 0 ? heldBefore : android.os.SystemClock.uptimeMillis();
                heldText = cap[1];
                heldLanguage = language;
                heldRecording = -recording;
                heldSince = since;
                scheduleHeldFlushLocked();
                Log.i("walkieTalkie", "cap part: last sentence held (" + cap[1].length() + " chars)");
                if (cap[0].isEmpty()) {
                    partDone();   //nothing translated now; the part it joins is counted
                    instantDropped("held");   //magi.414
                    showHeldRow(heldText, language);
                    return;
                }
                now = cap[0];
            }
            //a text that already waited once is not held again (user 12-29; a noise part between is no second hold)
            if (now == null && (heldBefore < 0 || heldSinceKept >= 0)
                    && recording < 0 && goesOn && "ja".equals(language.getLanguage()) && !isMetaText(joined)
                    && joined.length() <= HELD_MAX_CHARS
                    && nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.jaContinues(joined)) {
                //a noise part between keeps the first hold time (it does not stretch the wait)
                long since = heldSinceKept >= 0 ? heldSinceKept : android.os.SystemClock.uptimeMillis();
                heldText = nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.withoutCutPeriod(joined);
                heldLanguage = language;
                heldRecording = -recording;
                heldSince = since;
                partDone();   //this part is not translated now; the one it joins is counted
                instantDropped("held");   //magi.414: no bubble for it now (it comes with the part it joins, or alone later)
                showHeldRow(heldText, language);
                scheduleHeldFlushLocked();
                Log.d("walkieTalkie", "part held: it stops mid-sentence (" + joined.length() + " chars, held for "
                        + (android.os.SystemClock.uptimeMillis() - since) + " ms)");
                return;
            }
            if (now == null && recording < 0 && joined.length() > HELD_MAX_CHARS && continuesJa(joined)) {
                Log.d("walkieTalkie", "part not held: " + joined.length() + " chars is no clipped phrase");
            }
            }
        }
        if (dropBare) { skipResult(); return; }
        //magi.212: the languages changed while the part was recognised: it was translated as the second language
        //into the first (the held path drops such a part already)
        if (!language.equals(firstLanguage) && !language.equals(secondLanguage)) {
            Log.i("walkieTalkie", "part dropped: its language is no longer selected");
            utterances.notTranslated(joined, instantNow(), "language");   //magi.414
            partDone();
            skipResult();
            return;
        }
        translateIn(now != null ? now : joined, language);
    }

    private void translateIn(String text, CustomLocale language) {
        //magi.320: a long Japanese part sentence by sentence (PlamoTranslator.sentencePieces): each piece is a part of
        //its own (counted, with its own bubble), so the first sentence shows while the rest is translated
        if ("ja".equals(language.getLanguage()) && !isMetaText(text)) {
            java.util.List<String> pieces = nie.translator.rtranslator.jane.PlamoTranslator.sentencePieces(text);
            if (pieces.size() > 1) {
                Log.i("walkieTalkie", "long part translated in " + pieces.size() + " pieces (" + text.length() + " chars)");
                for (int i = 1; i < pieces.size(); i++) partStarted();
                for (String piece : pieces) translateInOne(piece, language);
                return;
            }
        }
        translateInOne(text, language);
    }

    private void translateInOne(String text, CustomLocale language) {
        if (language.equals(firstLanguage)) {
            translate(text, firstLanguage, secondLanguage, TRANSLATOR_BEAM_SIZE, false, firstResultTranslateListener);
        } else {
            translate(text, secondLanguage, firstLanguage, TRANSLATOR_BEAM_SIZE, false, secondResultTranslateListener);
        }
    }

    /** a part that is only a sentence ending (です。/ます。/でした。/ました。): no content of its own */
    /** magi.197: a particle alone says nothing either (device 12-08 07:19:34: 「の」 from 2.5 s of sound, held, then
     *  translated on its own as को). Only particles: はい / うん / いや / ね are answers and stay */
    private static final java.util.regex.Pattern LONE_PARTICLE = java.util.regex.Pattern.compile("(の|が|を|に|へ|と|で|は|や|から|まで|より)[。．.、]?");
    private static final java.util.regex.Pattern BARE_ENDING = java.util.regex.Pattern.compile("(です|ます|でした|ました|ございます)[。．.、]?");

    private static boolean continuesJa(String ja) {
        return nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.jaContinues(ja);
    }

    /** the held part goes on its own HELD_MAX_MILLIS after speech ended, at the latest HELD_CAP_MILLIS after it was held */
    private void scheduleHeldFlushLocked() {
        mainHandler.removeCallbacksAndMessages(HELD_FLUSH);
        if (heldText == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        long cap = heldSince + HELD_CAP_MILLIS;
        //counted from the end of speech, not from the hold: the part is held when it has been recognised, 0.5 to 1 s
        //after its speaker stopped (device magi.638 12-30: a short sentence waited 2 s more after 1.5 s of quiet and 1 s of hearing)
        long at = voiceGoesOn ? cap : Math.min(Math.max(now, voiceEndedAt + HELD_MAX_MILLIS), cap);
        mainHandler.postAtTime(this::heldWaitEnded, HELD_FLUSH, at);
    }

    /**
     * The wait ran out. A later part of the same recording still being recognised (slow recognition, the Gemini Nano
     * trial adding up to 3 s) is waited for, up to the cap: flushing now would translate the clipped phrase alone and
     * then the next part without it (desk review magi.144).
     */
    private void heldWaitEnded() {
        synchronized (heldLock) {
            if (heldText == null) return;
            long now = android.os.SystemClock.uptimeMillis();
            long cap = heldSince + HELD_CAP_MILLIS;
            boolean partComing = handedParts.waits(-heldRecording) || handedParts.waits(heldRecording);
            if ((partComing || heldForPart) && now < cap) {
                if (partComing && !heldForPart) Log.d("walkieTalkie", "held part waits: the next part is still being recognised");
                //looked at again soon: that part may come back empty and then never joins this one (device magi.645:
                //held 13.5 s). Once more after its answer: with text in it, it is about to be joined
                heldForPart = partComing;
                mainHandler.postAtTime(this::heldWaitEnded, HELD_FLUSH, Math.min(cap, now + HELD_LOOK_MILLIS));
                return;
            }
            flushHeldLocked();
        }
    }

    /** speech started or ended (recorder thread): a held part waits while the next part is spoken */
    private void heldVoice(boolean on) {
        mainHandler.post(() -> {
            synchronized (heldLock) {
                voiceGoesOn = on;
                if (!on) voiceEndedAt = android.os.SystemClock.uptimeMillis();
                if (heldText != null) {
                    scheduleHeldFlushLocked();
                    Log.d("walkieTalkie", on ? "held part waits: speech goes on" : "held part: speech ended, waiting up to "
                            + HELD_MAX_MILLIS + " ms");
                }
            }
        });
    }

    /** translates a held part on its own (its recording ended, or nothing followed in time) */
    private void flushHeld() {
        synchronized (heldLock) { flushHeldLocked(); }
    }

    private void flushHeldLocked() {
        if (heldText == null) return;
        String text = heldText;
        CustomLocale language = heldLanguage;
        clearHeldLocked();
        //compared by value: the service gets new language objects when the screen comes back (onStartCommand), and the
        //held part was dropped by an identity check (device log magi.131: 「…調査中で」 never translated)
        if (!language.equals(firstLanguage) && !language.equals(secondLanguage)) {   //the languages changed meanwhile
            Log.i("walkieTalkie", "held part dropped: its language is no longer selected");
            return;
        }
        if ("ja".equals(language.getLanguage()) && (LONE_PARTICLE.matcher(text.trim()).matches() || BARE_ENDING.matcher(text.trim()).matches())) {
            Log.i("walkieTalkie", "held part dropped: a particle or ending alone (" + text.trim().length() + " chars)");   //magi.197
            return;
        }
        Log.d("walkieTalkie", "held part translated on its own");
        partStarted();
        translateIn(text, language);
    }

    private void clearHeldLocked() {
        heldText = null;
        heldLanguage = null;
        heldRecording = 0;
        heldForPart = false;
        mainHandler.removeCallbacksAndMessages(HELD_FLUSH);
        mainHandler.post(this::removeHeldRow);   //before the bubble of the sentence it became part of (posted after this)
    }

    /** main thread only: the row of the held part on screen, 0: none */
    private long heldRowId;

    /**
     * A held part stays readable while it waits (device log magi.624: the row was taken away and what was heard was
     * gone from the screen until its translation started). Dimmed, as text heard ahead; taken away when the part is
     * joined, translated on its own or dropped, and the sentence's own bubble follows. The text is never logged.
     */
    private void showHeldRow(final String text, final CustomLocale language) {
        if (text == null || text.trim().isEmpty() || language == null || !instantRowEnabled()) return;
        mainHandler.post(() -> {
            CustomLocale a = firstLanguage, b = secondLanguage;
            if (a == null || b == null) return;
            removeHeldRow();
            boolean first = language.equals(a);
            heldRowId = nextEarlyBubbleId--;
            GuiMessage row = new GuiMessage(new Message(text, WalkieTalkieService.this, EARLY_BUBBLE_TEXT), first ? a : b, first ? b : a, heldRowId, first, false)
                    .asInstant(GuiMessage.STATE_HEARD, false);
            notifyMessage(row);
            addOrUpdateMessage(row);
            Log.i("instant_row", "held part shown id=" + heldRowId + " chars=" + text.length());
        });
    }

    private void removeHeldRow() {
        if (heldRowId == 0) return;
        notifyMessageRemoved(heldRowId);
        Log.i("instant_row", "held part row removed id=" + heldRowId);
        heldRowId = 0;
    }

    private boolean conversationMode() {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getBoolean(CONVERSATION_MODE_KEY, false);
    }

    /** starts a manual recording in the first (true) or second language */
    private void startManualRecording(boolean first) {
        manualRecordingId++;   //results of earlier recordings no longer clear this one's flag
        if (first) manualRecognizingFirstLanguage = true; else manualRecognizingSecondLanguage = true;
        manualVoiceHeard = false;
        partsInFlight.set(0);
        partsInFlightChanged = System.currentTimeMillis();
        notifyBusy();
        if (mVoiceRecorder != null) {
            mVoiceRecorder.setPhraseSplitting(true);   //simultaneous: translated part by part while speaking
            mVoiceRecorder.setKeepListening(conversationMode());
            mVoiceRecorder.setPhraseGate(() -> nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.mayCut(
                    partsInFlight.get(), partsInFlightChanged, System.currentTimeMillis()));
            mVoiceRecorder.startRecording();
        }
        Log.d("voice", "started manual listening " + (first ? "left" : "right"));
    }
    //properties
    public static final int SPEECH_BEAM_SIZE = 1;
    public static final int TRANSLATOR_BEAM_SIZE = 1;

    // commands
    public static final int CHANGE_FIRST_LANGUAGE = 22;
    public static final int CHANGE_SECOND_LANGUAGE = 23;
    public static final int GET_FIRST_LANGUAGE = 24;
    public static final int GET_SECOND_LANGUAGE = 25;
    public static final int START_MANUAL_RECOGNITION = 26;
    private boolean isManualListening() { return manualRecognizingFirstLanguage || manualRecognizingSecondLanguage || manualRecognizingAutoLanguage; }

    /** the manual recording is dropped (screen left, or recording stopped in the background) */
    private void cancelManualListening() {
        if (isManualListening()) {
            manualRecordingId++;   //a result already on its way belongs to no recording now
            //a held part was fully recognised: translated now (it was lost before), not dropped
            flushHeld();
            //magi.414: the recorder drops the voice without onVoiceEnd (dismiss): the listening row goes here
            instantReset("cancelled");
            //and the recognizer drops its queued parts and does not transcribe the running one again
            Recognizer cancelRecognizer = speechRecognizer;
            if (cancelRecognizer != null) cancelRecognizer.stop();
            //desk check magi.197: parts dropped by the stop may get no answer: the status must not stay busy
            recognizing.set(0);
            partsInFlight.set(0);
            notifyBusy();
            if (mVoiceRecorder != null) {
                mVoiceRecorder.dismiss();
                mVoiceRecorder.stop();
            }
            manualRecognizingFirstLanguage = false;
            manualRecognizingSecondLanguage = false;
            manualRecognizingAutoLanguage = false;
            manualVoiceHeard = false;
            handOverTo = 0;
            Log.d("voice", "manual listening cancelled (screen left)");
        }
    }

    @Override
    protected void cancelManualInBackground() {
        cancelManualListening();
    }

    public static final int STOP_MANUAL_RECOGNITION = 27;
    /** leaving the screen during a manual recording: the audio is dropped, not recognised */
    public static final int CANCEL_MANUAL_LISTENING = 451;
    public static final int START_RECOGNIZING_FIRST_LANGUAGE = 28;
    public static final int STOP_RECOGNIZING_FIRST_LANGUAGE = 29;
    public static final int START_RECOGNIZING_SECOND_LANGUAGE = 30;
    public static final int STOP_RECOGNIZING_SECOND_LANGUAGE = 31;
    public static final int START_RECOGNIZING_AUTO_LANGUAGE = 32;
    public static final int STOP_RECOGNIZING_AUTO_LANGUAGE = 33;
    /** set when the recorder hears speech in the current manual recognition; set on the audio thread */
    private volatile boolean manualVoiceHeard = false;
    // callbacks
    public static final int ON_FIRST_LANGUAGE = 22;
    public static final int ON_SECOND_LANGUAGE = 23;
    private RecognizerMultiListener speechRecognizerCallback;
    private RecognizerListener speechRecognizerSingleCallback;

    // objects
    private Translator translator;
    private Recognizer speechRecognizer;
    //magi.178: written on the main thread, read by the recognizer/audio threads
    private volatile CustomLocale firstLanguage;
    private volatile CustomLocale secondLanguage;
    private Translator.TranslateListener firstResultTranslateListener;
    private Translator.TranslateListener secondResultTranslateListener;


    @Override
    public void onCreate() {
        super.onCreate();
        translator = ((Global) getApplication()).getTranslator();
        speechRecognizer = ((Global) getApplication()).getSpeechRecognizer();
        SharedPreferences sharedPreferences = this.getSharedPreferences("default", Context.MODE_PRIVATE);
        isAudioMute = !sharedPreferences.getBoolean("walkieTalkieAutoTTS", true);
        //the mic starts muted: listening began the moment the screen opened and picked up a TV or video playing
        //in the room before anyone spoke; a tap on the mic button starts it (the button shows the muted state)
        isMicMute = true;
        clientHandler = new Handler(Looper.myLooper(), new Handler.Callback() {
            @Override
            public boolean handleMessage(@NonNull android.os.Message message) {
                int command = message.getData().getInt("command", -1);
                if (command != -1) {
                    if (!WalkieTalkieService.super.executeCommand(command, message.getData())) {
                        switch (command) {
                            case START_SOUND: {
                                isAudioMute = false;
                                SharedPreferences sharedPreferences = WalkieTalkieService.this.getSharedPreferences("default", Context.MODE_PRIVATE);
                                SharedPreferences.Editor editor = sharedPreferences.edit();
                                editor.putBoolean("walkieTalkieAutoTTS", true);
                                editor.apply();
                                break;
                            }
                            case STOP_SOUND: {
                                isAudioMute = true;
                                SharedPreferences sharedPreferences = WalkieTalkieService.this.getSharedPreferences("default", Context.MODE_PRIVATE);
                                SharedPreferences.Editor editor = sharedPreferences.edit();
                                editor.putBoolean("walkieTalkieAutoTTS", false);
                                editor.apply();
                                if(ttsEngine != null) {
                                    ttsEngine.stop();
                                }
                                break;
                            }
                            case CHANGE_FIRST_LANGUAGE:
                                CustomLocale newFirstLanguage = message.getData().getSerializable("language", CustomLocale.class);
                                //magi.214: a missing value is ignored, and no language yet (before onStartCommand) is no crash
                                if (newFirstLanguage != null && !newFirstLanguage.equals(firstLanguage)) {
                                    firstLanguage = newFirstLanguage;
                                    applyInstant(instantRow.removeOnly(), "language_changed");   //magi.414: its side and languages are old
                                }
                                break;
                            case CHANGE_SECOND_LANGUAGE:
                                CustomLocale newSecondLanguage = message.getData().getSerializable("language", CustomLocale.class);
                                //magi.214: a missing value is ignored, and no language yet (before onStartCommand) is no crash
                                if (newSecondLanguage != null && !newSecondLanguage.equals(secondLanguage)) {
                                    secondLanguage = newSecondLanguage;
                                    applyInstant(instantRow.removeOnly(), "language_changed");   //magi.414
                                }
                                break;
                            case GET_FIRST_LANGUAGE:
                                Bundle bundle = new Bundle();
                                bundle.putInt("callback", ON_FIRST_LANGUAGE);
                                bundle.putSerializable("language", firstLanguage);
                                WalkieTalkieService.super.notifyToClient(bundle);
                                break;
                            case GET_SECOND_LANGUAGE:
                                Bundle bundle2 = new Bundle();
                                bundle2.putInt("callback", ON_SECOND_LANGUAGE);
                                bundle2.putSerializable("language", secondLanguage);
                                WalkieTalkieService.super.notifyToClient(bundle2);
                                break;
                            case RECEIVE_TEXT:
                                String text = message.getData().getString("text", null);
                                if (text != null && translator != null) {   //magi.214: no translator yet: nothing to do
                                    //we stop speech recognition
                                    stopVoiceRecorder();
                                    notifyMicDeactivated();   // we notify the client
                                    translator.detectLanguage(new NeuralNetworkApiResult(text), true, new CustomLocale[]{firstLanguage, secondLanguage}, new Translator.DetectLanguageListener() {
                                        @Override
                                        public void onDetectedText(final NeuralNetworkApiResult result) {
                                            // here the result returns with the same language as the text sent from the Fragment editText
                                            if (result.getLanguage().equalsLanguage(firstLanguage)) {
                                                translator.translate(result.getText(), firstLanguage, secondLanguage, TRANSLATOR_BEAM_SIZE, false, Global.RTranslatorMode.WALKIE_TALKIE_MODE, firstResultTranslateListener);
                                            } else {
                                                translator.translate(result.getText(), secondLanguage, firstLanguage, TRANSLATOR_BEAM_SIZE, false, Global.RTranslatorMode.WALKIE_TALKIE_MODE, secondResultTranslateListener);
                                            }
                                        }

                                        @Override
                                        public void onFailure(int[] reasons, long value) {
                                            WalkieTalkieService.super.notifyError(reasons,value);
                                            //nothing will be translated: turn the mic stopped above back on (it stayed off)
                                            startVoiceRecorder();
                                            notifyMicActivated();
                                        }
                                    });
                                }
                                break;
                            case START_MANUAL_RECOGNITION:
                                isMicAutomatic = false;
                                //magi.211: which mic listens, in the log (device magi.172: the center mic listened in both
                                //languages for ten minutes; the log had no line saying so)
                                Log.i("mic", "mode: manual (left / right button, one language)");
                                if(mVoiceRecorder != null) {
                                    mVoiceRecorder.setManualMode(true);
                                }
                                break;
                            case CANCEL_MANUAL_LISTENING:
                                //the screen went away (settings, home, back) while a manual recording ran: it was stopped
                                //like the button, so the half-said audio was recognised and translated behind the settings
                                //screen (device log magi.28, twice). Dropped instead.
                                if (message.getData().getBoolean("unlessOtherApp") && otherAppShown()) {
                                    if (isManualListening()) Log.i("background", "another app shown: listening goes on");
                                    break;
                                }
                                cancelManualListening();
                                break;
                            case STOP_MANUAL_RECOGNITION:
                                isMicAutomatic = true;
                                //the screen shows the automatic mic unmuted when it comes back: the service must agree,
                                //or the mic stopped by the next reading was not started again (restart needs !isMicMute)
                                isMicMute = false;
                                flushHeld();   //magi.212: a held manual part is translated now, not carried into the automatic mode
                                Log.i("mic", "mode: automatic (center button, both languages)");
                                if(manualRecognizingFirstLanguage || manualRecognizingSecondLanguage || manualRecognizingAutoLanguage){
                                    if(mVoiceRecorder != null) {
                                        mVoiceRecorder.stop();
                                    }
                                    manualRecognizingFirstLanguage = false;
                                    manualRecognizingSecondLanguage = false;
                                    manualRecognizingAutoLanguage = false;
                                }
                                if(mVoiceRecorder != null) {
                                    mVoiceRecorder.setManualMode(false);
                                }
                                break;
                            case START_RECOGNIZING_FIRST_LANGUAGE:
                                if(!manualRecognizingSecondLanguage && !isMicAutomatic) {
                                    startManualRecording(true);
                                } else if (manualRecognizingSecondLanguage && !isMicAutomatic && mVoiceRecorder != null) {
                                    if (mVoiceRecorder.isRecording()) {
                                        //conversation: the other speaker takes over; the right recording ends (its last
                                        //part is recognised in its language) and the left one starts when it has (onVoiceEnd)
                                        handOverTo = 1;
                                        mVoiceRecorder.stopRecording();
                                    } else {
                                        //the right recording is over and only waits for its result: start at once (the
                                        //result belongs to an older recording id and no longer clears the new flag)
                                        manualRecognizingSecondLanguage = false;
                                        startManualRecording(true);
                                    }
                                }
                                break;
                            case STOP_RECOGNIZING_FIRST_LANGUAGE:
                                if(mVoiceRecorder != null) {
                                    mVoiceRecorder.stopRecording();
                                }
                                //stopped before anything was said: no utterance and no result will come to clear the
                                //flag, which then kept the other language's button from starting
                                if (!manualVoiceHeard) manualRecognizingFirstLanguage = false;
                                Log.d("voice", "stopped manual listening left");
                                break;
                            case START_RECOGNIZING_SECOND_LANGUAGE:
                                if(!manualRecognizingFirstLanguage && !isMicAutomatic) {
                                    startManualRecording(false);
                                } else if (manualRecognizingFirstLanguage && !isMicAutomatic && mVoiceRecorder != null) {
                                    if (mVoiceRecorder.isRecording()) {
                                        handOverTo = 2;   //conversation hand-over (see the left button)
                                        mVoiceRecorder.stopRecording();
                                    } else {
                                        manualRecognizingFirstLanguage = false;
                                        startManualRecording(false);
                                    }
                                }
                                break;
                            case STOP_RECOGNIZING_SECOND_LANGUAGE:
                                if(mVoiceRecorder != null) {
                                    mVoiceRecorder.stopRecording();
                                }
                                //stopped before anything was said: no utterance and no result will come to clear the
                                //flag, which then kept the other language's button from starting
                                if (!manualVoiceHeard) manualRecognizingSecondLanguage = false;
                                Log.d("voice", "stopped manual listening right");
                                break;
                            case START_RECOGNIZING_AUTO_LANGUAGE:
                                if(!manualRecognizingAutoLanguage && !isMicAutomatic) {
                                    manualRecordingId++;
                                    manualRecognizingAutoLanguage = true;
                                    manualVoiceHeard = false;
                                    if(mVoiceRecorder != null) {
                                        mVoiceRecorder.setPhraseSplitting(false);   //two languages: one recording, one result
                                        mVoiceRecorder.setKeepListening(false);
                                        mVoiceRecorder.startRecording();
                                    }
                                }
                                break;
                            case STOP_RECOGNIZING_AUTO_LANGUAGE:
                                if(mVoiceRecorder != null) {
                                    mVoiceRecorder.stopRecording();
                                }
                                //stopped before anything was said: no utterance and no result will come to clear the
                                //flag, which then kept the other language's button from starting
                                if (!manualVoiceHeard) manualRecognizingAutoLanguage = false;
                                break;
                        }
                    }
                }
                return false;
            }
        });
        mVoiceCallback = new Recorder.SimpleCallback() {
            @Override
            public void onVoiceStart() {
                super.onVoiceStart();
                manualVoiceHeard = true;   //an utterance is in progress: stopping delivers it, and its result clears the flag
                heldVoice(true);
                //magi.414: in automatic mode this is the start of a voice (with a language button it is the press:
                //the voice is onPartSpeech then)
                Recorder started = mVoiceRecorder;
                if (started != null && !started.isManualMode()) instantVoiceStarted();
                if(ttsEngine != null){
                    mainTTSHandler.removeCallbacksAndMessages(null);  //cancel an eventual delayed resume command
                    ttsEngine.pause();
                }
                // we notify the client
                WalkieTalkieService.super.notifyVoiceStart();
            }

            @Override
            public void onMidSpeech(@NonNull float[] data, long token) {   //setting midSentenceCut
                Recorder r = mVoiceRecorder;
                if (r == null) return;
                //a warm phone: no hearing mid-speech, as no hearing ahead (device magi.638: 6 hearings at thermal status 1)
                if (!isMicAutomatic && speechRecognizer != null && hearsJapaneseNow() && screenIsOn()
                        && !nie.translator.rtranslator.tools.ThermalControl.easing()) {
                    final int utterance = utterances.openId();
                    speechRecognizer.hearMid(data, token, r::midToken, r::midHeard, clauseDraftOn() ? text -> clauseHeard(text, utterance) : null);
                }
                else r.midHeard(token, -1);
            }

            @Override
            public void onSpeculate(@NonNull float[] data, long token) {   //magi.409
                Recorder r = mVoiceRecorder;
                if (isMicAutomatic && speechRecognizer != null && r != null)
                    speechRecognizer.speculate(data, token, r::voiceToken, firstLanguage.getCode(), secondLanguage.getCode(),
                            () -> nie.translator.rtranslator.tools.ThermalControl.easing() ? "warm phone"   //thermalProfile
                                    : nie.translator.rtranslator.tools.NoiseGuard.why(nie.translator.rtranslator.tools.HearBrake.why(translationsWaiting(), data.length * 1000L / Recorder.SAMPLE_RATE_CANDIDATES[0], screenIsOn())));
                else if (!isMicAutomatic && speechRecognizer != null && r != null && hearsJapaneseNow() && screenIsOn()
                        && (!nie.translator.rtranslator.tools.ThermalControl.easing() || speechRecognizer.aheadWhileWarm(data.length)) && !nie.translator.rtranslator.tools.NoiseGuard.othersRest())
                    speechRecognizer.hearAhead(data, token, r::speechToken);   //conversation mode: a Japanese button
            }

            @Override
            public void onSoFar(@NonNull float[] data) {
                boolean first = !manualRecognizingSecondLanguage && "ja".equals(firstLanguage.getCode());
                boolean second = !manualRecognizingFirstLanguage && "ja".equals(secondLanguage.getCode());
                if (first || second) nie.translator.rtranslator.voice_translation.neural_networks.voice.NoiseReducer.feed(WalkieTalkieService.this, data);
            }

            @Override
            public void onPhrase(@NonNull float[] data, int size, boolean atCap) {
                //simultaneous translation: a part of a manual recording that goes on; recognised and translated now
                if (manualRecognizingFirstLanguage) {
                    int said = instantHanded();   //magi.414
                    handedParts.handed(said, -manualRecordingId, atCap, nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.takeLeadSpoken(data));   //the result is matched to this recording
                    partStarted();
                    recognitionStarted();
                    speechRecognizer.recognize(data, SPEECH_BEAM_SIZE, firstLanguage.getCode(), manualRecordingId, said);   //earlier parts: the prompt
                    tellPerson(said, data);
                } else if (manualRecognizingSecondLanguage) {
                    int said = instantHanded();   //magi.414
                    handedParts.handed(said, -manualRecordingId, atCap, nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.takeLeadSpoken(data));   //the result is matched to this recording
                    partStarted();
                    recognitionStarted();
                    speechRecognizer.recognize(data, SPEECH_BEAM_SIZE, secondLanguage.getCode(), manualRecordingId, said);   //earlier parts: the prompt
                    tellPerson(said, data);
                }
            }

            @Override
            public void onVoice(@NonNull float[] data, int size) {
                super.onVoice(data,size);
                if (size == 0) {
                    //the recording ended in silence after its last part: nothing more to recognise, and no result
                    //will come to end it; a part held for the next one goes on its own once the parts before it are
                    //translated (pending results come first: the recogniser answers in order)
                    manualRecognizingFirstLanguage = false;
                    manualRecognizingSecondLanguage = false;
                    utterances.voiceDiscarded(instantNow(), "silence");   //magi.414 (the row goes at onVoiceEnd)
                    if (handedParts.isEmpty()) mainHandler.post(WalkieTalkieService.this::flushHeld);
                    return;
                }
                if(manualRecognizingFirstLanguage){
                    // we start the speech recognition in only the first language
                    int said = instantHanded();   //magi.414
                    handedParts.handed(said, manualRecordingId, false, nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.takeLeadSpoken(data));   //the result is matched to this recording
                    partStarted();
                    recognitionStarted();
                    speechRecognizer.recognize(data, SPEECH_BEAM_SIZE, firstLanguage.getCode(), manualRecordingId, said);   //earlier parts: the prompt
                    tellPerson(said, data);

                } else if (manualRecognizingSecondLanguage) {
                    // we start the speech recognition in only the second language
                    int said = instantHanded();   //magi.414
                    handedParts.handed(said, manualRecordingId, false, nie.translator.rtranslator.voice_translation.neural_networks.voice.PhraseSplit.takeLeadSpoken(data));   //the result is matched to this recording
                    partStarted();
                    recognitionStarted();
                    speechRecognizer.recognize(data, SPEECH_BEAM_SIZE, secondLanguage.getCode(), manualRecordingId, said);   //earlier parts: the prompt
                    tellPerson(said, data);

                }else if(manualRecognizingAutoLanguage){
                    // we start the speech recognition in both languages
                    recognitionStarted();
                    int said = instantHanded();   //magi.414
                    speechRecognizer.recognize(data, SPEECH_BEAM_SIZE, firstLanguage.getCode(), secondLanguage.getCode(), false, said);
                    tellPerson(said, data);

                }else if(isMicAutomatic) {
                    // we start the speech recognition in both languages (magi.217: answered with nothing when the
                    // recorder heard almost no voiced speech)
                    recognitionStarted();
                    int said = instantHanded();   //magi.414
                    boolean unvoiced = mVoiceRecorder != null && mVoiceRecorder.lastVoiceUnvoiced();
                    //the answers are told apart by their order: with a recording still looked at for another speaker, one without
                    //voice waits behind it too (it was answered first, in the other one's place)
                    boolean bySpeaker = unvoiced ? speakerQueue.get() > 0 : SpeakerSplit.enabled(WalkieTalkieService.this);
                    if (!bySpeaker || !recogniseBySpeaker(speechRecognizer, data, firstLanguage.getCode(), secondLanguage.getCode(), said, unvoiced)) {
                        speechRecognizer.recognize(data, SPEECH_BEAM_SIZE, firstLanguage.getCode(), secondLanguage.getCode(), unvoiced, said);
                        if (!unvoiced) tellPerson(said, data);
                    }
                }
            }

            @Override
            public void onPartSpeech(boolean on) {
                heldVoice(on);   //magi.239: a held part waits while the next part is spoken only
                //magi.414: with a language button, the first speech of a part is the start of the voice
                if (on) instantVoiceStarted(); else instantVoiceEnded("no_recognition");
            }

            @Override
            public void onVoiceEnd() {
                super.onVoiceEnd();
                heldVoice(false);
                instantVoiceEnded("no_recognition");   //magi.414: nothing handed on (dropped, stopped): the row goes
                // we notify the client
                WalkieTalkieService.super.notifyVoiceEnd();
                final int next = handOverTo;
                if (next != 0) {
                    //conversation hand-over: the last part of the other recording has been handed on (onVoice comes
                    //before this); the other language's flag is cleared now (its result belongs to an older recording
                    //id) so the new recording's parts are recognised in the new language
                    handOverTo = 0;
                    mainHandler.post(() -> {
                        if (isMicAutomatic) return;
                        manualRecognizingFirstLanguage = false;
                        manualRecognizingSecondLanguage = false;
                        startManualRecording(next == 1);
                    });
                }
                // we resume tts after a delay, in case the user has not done speaking
                mainTTSHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if(ttsEngine != null) ttsEngine.resume();
                    }
                }, TIME_BEFORE_REACTIVATING_TTS_AFTER_VOICE_END);
            }

            @Override
            public void onVolumeLevel(float volumeLevel) {
                super.onVolumeLevel(volumeLevel);
                // we notify the client
                WalkieTalkieService.super.notifyVolumeLevel(volumeLevel);
            }
        };
        speechRecognizerCallback = new RecognizerMultiListener() {
            @Override
            public void onSpeechRecognizedResult(String text1, String languageCode1, double confidenceScore1, String text2, String languageCode2, double confidenceScore2) {
                recognitionDone();   //magi.197: status for the operator
                instantAnswered();   //magi.414
                people.recognised(utterances.recognised(instantNow(), answeredUtterance(), answerEngine(), notMeta(text1), notMeta(text2)), notMeta(text1), notMeta(text2));
                tellUnheard();
                NeuralNetworkApiResult firstResult = new NeuralNetworkApiResult(text1, confidenceScore1, true);
                NeuralNetworkApiResult secondResult = new NeuralNetworkApiResult(text2, confidenceScore2, true);
                manualRecognizingAutoLanguage = false;
                //the result is in the languages the audio was recognised in; they may have been changed or swapped
                //since (compareResults reads the current ones): map it back, or drop it when it is in neither
                CustomLocale language1 = currentLanguageFor(languageCode1), language2 = currentLanguageFor(languageCode2);
                if (language1 == null || language2 == null) {
                    Log.i("walkieTalkie", "dropped a result recognised in languages no longer selected: " + languageCode1 + ", " + languageCode2);
                    utterances.notTranslated(text1, instantNow(), "language");
                    utterances.notTranslated(text2, instantNow(), "language");
                    skipResult();
                } else if (language1 == secondLanguage && language2 == firstLanguage && language1 != language2) {
                    compareResults(secondResult, firstResult);   //the languages were swapped meanwhile
                } else {
                    compareResults(firstResult, secondResult);
                }
            }

            @Override
            public void onError(int[] reasons, long value) {
                recognitionDone();
                //magi.414: the recogniser reports one error to both listeners: the utterance is ended here only
                utterances.recognitionFailed(instantNow(), answeredUtterance());
                instantAnswered();
                instantDropped("asr_error");
                manualRecognizingAutoLanguage = false;
                //we restart the mic here
                startVoiceRecorder();
                notifyMicActivated();
            }
        };
        speechRecognizerSingleCallback = new RecognizerListener() {
            @Override
            public void onSpeechRecognizedResult(String text, String languageCode, double confidenceScore, boolean isFinal) {
                recognitionDone();   //magi.197: status for the operator
                instantAnswered();   //magi.414
                people.recognised(utterances.recognised(instantNow(), answeredUtterance(), answerEngine(), notMeta(text)), notMeta(text));
                tellUnheard();
                //this result belongs to the recording its number was handed on with. Only the result of the current
                //recording clears its flag: the result of an earlier one (A) arriving
                //while the same button records B used to clear B's flag, and B was then never recognised
                final nie.translator.rtranslator.tools.HandedParts.Part part = answeredPart();
                Integer recording = part == null ? null : part.recording;
                if(recording != null){
                    //translated from the language it was recognised in, which may no longer be the button's
                    //(the languages changed or were swapped meanwhile); dropped when it is in neither language now
                    CustomLocale language = currentLanguageFor(languageCode);
                    if (language == null) {
                        Log.i("walkieTalkie", "dropped a result recognised in a language no longer selected: " + languageCode);
                        partDone();
                        utterances.notTranslated(text, instantNow(), "language");
                        skipResult();
                    } else {
                        //magi.319 (device 12-14 14:48:59): an unsure result (score -1.11, words that make no sense)
                        //went in with the history and took 11.2 s (prompt 478 read again); unsure: no history
                        if (confidenceScore < NO_HISTORY_SCORE) translator.noHistoryFor(text);
                        translateRecognized(text, language, recording, part.capCut, part.leadSpoken);
                    }
                } else {
                    instantDropped("no_recording");   //magi.414: an answer for no recording goes nowhere
                }
                if (part == null ? answeredUtterance() == 0 : recording == manualRecordingId) {   //a part (-id) or a second answer does not end its recording
                    manualRecognizingFirstLanguage = false;
                    manualRecognizingSecondLanguage = false;
                }
            }

            @Override
            public void onError(int[] reasons, long value) {
                recognitionDone();
                final nie.translator.rtranslator.tools.HandedParts.Part part = answeredPart();
                Integer recording = part == null ? null : part.recording;
                if (recording != null) partDone();
                if (part == null ? answeredUtterance() == 0 : recording == manualRecordingId) {   //a second answer ends nothing
                    manualRecognizingFirstLanguage = false;
                    manualRecognizingSecondLanguage = false;
                }
                notifyMicActivated();
            }
        };
        firstResultTranslateListener = new Translator.TranslateListener() {
            @Override
            public void onTranslatedText(String textToTranslate, String translatedText, String[] synonyms, long resultID, boolean isFinal, ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage) {
                final int said = utteranceDelivered;
                if (isFinal) partDone();
                if (isFinal && (translatedText == null || translatedText.trim().isEmpty())) {
                    //nothing to say (e.g. the utterance was only fillers like "えっと"): no empty bubble and no
                    //empty TTS utterance; listen again exactly like the existing "no TTS" path below
                    startVoiceRecorder();
                    notifyMicActivated();
                    return;
                }
                final boolean dropped = nie.translator.rtranslator.tools.StaleQueueDrop.isMark(translatedText);   //shown, not read out
                if (isFinal && !dropped) nie.translator.rtranslator.tools.Haptics.translationReady(WalkieTalkieService.this);  //Android 16 envelope haptics
                ((Global) getApplication()).getTTSLanguages(true, new Global.GetLocalesListListener() {
                    @Override
                    public void onSuccess(ArrayList<CustomLocale> ttsLanguages) {
                        GuiMessage message = withPerson(new GuiMessage(new Message(textToTranslate, WalkieTalkieService.this, translatedText), inputLanguage, outputLanguage, resultID, true, isFinal), said);
                        if(isFinal && !dropped && CustomLocale.containsLanguage(ttsLanguages, outputLanguage) && !isAudioMute) { // check if the text can be spoken
                            speak(message, outputLanguage);
                        }
                        if(isFinal) ((Global) getApplication()).notifyTtsUnavailableOnce(outputLanguage, ttsLanguages);  //SPEC 12
                        WalkieTalkieService.super.notifyMessage(message);
                        // we save every new message in the exchanged messages so that the fragment can restore them
                        WalkieTalkieService.super.addOrUpdateMessage(message);
                        //if the tts is not active we restart the mic here
                        if(isFinal && (dropped || ttsEngine == null || !CustomLocale.containsLanguage(ttsLanguages, outputLanguage) || !ttsEngine.isActive() || isAudioMute)){
                            startVoiceRecorder();
                            notifyMicActivated();
                        }
                    }

                    @Override
                    public void onFailure(int[] reasons, long value) {
                        GuiMessage message = withPerson(new GuiMessage(new Message(textToTranslate, WalkieTalkieService.this, translatedText), inputLanguage, outputLanguage, resultID, true, isFinal), said);
                        WalkieTalkieService.super.notifyMessage(message);
                        // we save every new message in the exchanged messages so that the fragment can restore them
                        WalkieTalkieService.super.addOrUpdateMessage(message);
                        //we restart the mic here (magi.212: for the final text only, as onSuccess: a draft does not)
                        if (isFinal) {
                            startVoiceRecorder();
                            notifyMicActivated();
                        }
                    }
                });
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                partDone();
                WalkieTalkieService.super.notifyError(reasons,value);
                //a failed translation is never spoken, so the end of TTS will not restart the mic: restart it here always
                //(it was restarted only when TTS was off, and stayed off after a failure with TTS on)
                startVoiceRecorder();
                notifyMicActivated();
            }
        };
        secondResultTranslateListener = new Translator.TranslateListener() {
            @Override
            public void onTranslatedText(String textToTranslate, String translatedText, String[] synonyms, long resultID, boolean isFinal, ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage) {
                final int said = utteranceDelivered;
                if (isFinal) partDone();
                if (isFinal && (translatedText == null || translatedText.trim().isEmpty())) {
                    //nothing to say (e.g. the utterance was only fillers like "えっと"): no empty bubble and no
                    //empty TTS utterance; listen again exactly like the existing "no TTS" path below
                    startVoiceRecorder();
                    notifyMicActivated();
                    return;
                }
                final boolean dropped = nie.translator.rtranslator.tools.StaleQueueDrop.isMark(translatedText);   //shown, not read out
                if (isFinal && !dropped) nie.translator.rtranslator.tools.Haptics.translationReady(WalkieTalkieService.this);  //Android 16 envelope haptics
                ((Global) getApplication()).getTTSLanguages(true, new Global.GetLocalesListListener() {
                    @Override
                    public void onSuccess(ArrayList<CustomLocale> ttsLanguages) {
                        GuiMessage message = withPerson(new GuiMessage(new Message(textToTranslate, WalkieTalkieService.this, translatedText), inputLanguage, outputLanguage, resultID, false, isFinal), said);
                        if(isFinal && !dropped && CustomLocale.containsLanguage(ttsLanguages, outputLanguage) && !isAudioMute) { // check if the text can be spoken
                            speak(message, outputLanguage);
                        }
                        if(isFinal) ((Global) getApplication()).notifyTtsUnavailableOnce(outputLanguage, ttsLanguages);  //SPEC 12
                        WalkieTalkieService.super.notifyMessage(message);
                        // we save every new message in the exchanged messages so that the fragment can restore them
                        WalkieTalkieService.super.addOrUpdateMessage(message);
                        //if the tts is not active we restart the mic here
                        if(isFinal && (dropped || ttsEngine == null || !CustomLocale.containsLanguage(ttsLanguages, outputLanguage) || !ttsEngine.isActive() || isAudioMute)){
                            startVoiceRecorder();
                            notifyMicActivated();
                        }
                    }

                    @Override
                    public void onFailure(int[] reasons, long value) {
                        GuiMessage message = withPerson(new GuiMessage(new Message(textToTranslate, WalkieTalkieService.this, translatedText), inputLanguage, outputLanguage, resultID, false, isFinal), said);  //magi.178: was firstLanguage (the speaker's language swapped when the TTS list failed)
                        WalkieTalkieService.super.notifyMessage(message);
                        // we save every new message in the exchanged messages so that the fragment can restore them
                        WalkieTalkieService.super.addOrUpdateMessage(message);
                        //we restart the mic here (magi.212: for the final text only, as onSuccess: a draft does not)
                        if (isFinal) {
                            startVoiceRecorder();
                            notifyMicActivated();
                        }
                    }
                });
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                partDone();
                WalkieTalkieService.super.notifyError(reasons,value);
                //a failed translation is never spoken, so the end of TTS will not restart the mic: restart it here always
                //(it was restarted only when TTS was off, and stayed off after a failure with TTS on)
                startVoiceRecorder();
                notifyMicActivated();
            }
        };
        //voice recorder initialization
        initializeVoiceRecorder();
    }

    public void initializeVoiceRecorder(){
        if (Tools.hasPermissions(this, Global.REQUIRED_PERMISSIONS_VOICE)) {
            //voice recorder initialization
            Global global = (Global) getApplication();
            super.mVoiceRecorder = new Recorder(global, false, mVoiceCallback, null, global.getVad());
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            //restarted by Android after its process was killed: the parent stops the service; there are no languages
            //to read (reading them threw a NullPointerException)
            return super.onStartCommand(null, flags, startId);
        }
        int startType = super.onStartCommand(intent, flags, startId);
        final CustomLocale finalFirstLanguage = this.firstLanguage;
        final CustomLocale finalSecondLanguage = this.secondLanguage;

        //getGroup the languages
        firstLanguage = intent.getSerializableExtra("firstLanguage", CustomLocale.class);
        secondLanguage = intent.getSerializableExtra("secondLanguage", CustomLocale.class);

        //magi.214: the recognizer made again while this service lived (a settings change): the callbacks follow it;
        //they stayed on the old one and nothing heard reached this service
        Recognizer current = ((Global) getApplication()).getSpeechRecognizer();
        boolean attach = finalFirstLanguage == null || finalSecondLanguage == null;
        if (current != null && current != speechRecognizer) {
            if (speechRecognizer != null) {
                speechRecognizer.clearHeardAheadListener(heardAheadListener);   //magi.414
                speechRecognizer.clearVoiceLanguage(voiceLanguage);
                speechRecognizer.removeMultiCallback(speechRecognizerCallback);
                speechRecognizer.removeCallback(speechRecognizerSingleCallback);
                attach = true;
            }
            speechRecognizer = current;
        }
        if (translator == null) translator = ((Global) getApplication()).getTranslator();
        if (speechRecognizer == null) {
            //no model loaded (the app was recreated by Android without the loading screen): nothing can be heard here
            android.util.Log.w("walkieTalkie", "no speech recognizer: service stopped");
            stopSelf();
            return START_NOT_STICKY;
        }
        if(attach) {  //se è il primo avvio (or a new recognizer)
            //we attach the speech recognition callbacks
            speechRecognizer.addMultiCallback(speechRecognizerCallback);
            speechRecognizer.addCallback(speechRecognizerSingleCallback);
        }
        speechRecognizer.setHeardAheadListener(heardAheadListener);   //magi.414 (the current recognizer; set again is the same)
        speechRecognizer.setVoiceLanguage(voiceLanguage);
        speechRecognizer.setLostListener(lostListener);
        if (!keeping) {
            keeping = true;
            nie.translator.rtranslator.tools.ScreenOffKeeper.Saved saved = nie.translator.rtranslator.tools.ScreenOffKeeper.takeSaved(this);
            nie.translator.rtranslator.tools.ScreenOffKeeper.begin(this, this::rowsToKeep);
            nie.translator.rtranslator.tools.TalkHistory.begin(this, this::rowsToKeep);
            if (saved != null) goOn(saved);
        }
        return startType;
    }

    /** this service keeps its conversation while the screen is off (ScreenOffKeeper) */
    private boolean keeping = false;
    /** IDs of rows read back or without a translation: far below the early bubbles', never a translation's */
    private long nextOwnRowId = Long.MIN_VALUE / 2;
    /** the recording IDs of the parts read back: none that a language button gives */
    private static final int READ_BACK_RECORDING = 1_000_000_000;

    /**
     * Main thread: the app ended (the system, a fault) while the screen was off: its rows are shown again, the sentences
     * without a translation are translated and the sound not heard yet is recognised, in the order they were said.
     */
    private void goOn(nie.translator.rtranslator.tools.ScreenOffKeeper.Saved saved) {
        java.util.List<nie.translator.rtranslator.tools.ScreenOffStore.Row> open = new java.util.ArrayList<>();
        for (nie.translator.rtranslator.tools.ScreenOffStore.Row r : saved.rows) {
            CustomLocale from = CustomLocale.getInstance(r.from), to = CustomLocale.getInstance(r.to);
            if (from == null || to == null) continue;
            if (!r.done) { if (r.source != null) open.add(r); continue; }
            GuiMessage row = new GuiMessage(new Message(r.source, this, r.text), from, to, nextOwnRowId++, r.mine, true).madeAt(r.time);
            notifyMessage(row);
            addOrUpdateMessage(row);
        }
        for (nie.translator.rtranslator.tools.ScreenOffStore.Row r : open) {
            CustomLocale from = CustomLocale.getInstance(r.from), to = CustomLocale.getInstance(r.to);
            translateAuto(r.source, from, to, TRANSLATOR_BEAM_SIZE, false, r.mine ? firstResultTranslateListener : secondResultTranslateListener);
        }
        double unheard = 0;
        for (nie.translator.rtranslator.tools.HeardPart p : saved.parts) {
            if (currentLanguageFor(p.language1) == null || (p.language2 != null && currentLanguageFor(p.language2) == null)) {
                unheard += p.samples / 16000.0;   //the languages were changed since: its result would be thrown away
                continue;
            }
            recognitionStarted();
            int said = utterances.handedPart(instantNow());
            if (p.language2 == null) {
                int recording = READ_BACK_RECORDING + p.contextKey;
                handedParts.handed(said, -recording, false, false);
                partStarted();
                speechRecognizer.recognize(p.sound(), SPEECH_BEAM_SIZE, p.language1, recording, said);
            } else {
                speechRecognizer.recognize(p.sound(), SPEECH_BEAM_SIZE, p.language1, p.language2, false, said);
            }
        }
        if (unheard > 0) showLost(unheard);
        Log.i("walkieTalkie", "conversation read back: " + saved.rows.size() + " rows (" + open.size() + " to translate), " + saved.parts.size() + " parts to hear");
    }

    private final java.util.function.DoubleConsumer lostListener = seconds -> mainHandler.post(() -> showLost(seconds));
    private long lostRowId = 0;
    private double lostSeconds = 0;

    /** main thread: speech that was never recognised is told in the conversation; one row while nothing comes between */
    private void showLost(double seconds) {
        CustomLocale a = firstLanguage, b = secondLanguage;
        if (destroyed || a == null || b == null) return;
        if (lostRowId == 0 || !isLastRow(lostRowId)) { lostRowId = nextOwnRowId++; lostSeconds = 0; }
        lostSeconds += seconds;
        GuiMessage row = new GuiMessage(new Message(null, this, getString(nie.translator.rtranslator.R.string.speech_not_heard,
                Math.max(1, Math.round(lostSeconds)))), a, b, lostRowId, true, true);
        notifyMessage(row);
        addOrUpdateMessage(row);
    }

    @Override
    public void onDestroy() {
        Log.i("walkieTalkie", "WalkieTalkie service destroyed");
        if (keeping) {   //the user ended the conversation
            nie.translator.rtranslator.tools.ScreenOffKeeper.end(this);
            nie.translator.rtranslator.tools.TalkHistory.end();
        }
        //disconnect speechRecognizerCallback. The recognizer can already be gone (released when the model
        //settings changed, or never loaded): leaving the screen then crashed here (NullPointerException, 2026-11-30)
        //magi.414: the listening row is taken away while the screen can still be told (the handler is emptied below)
        utterances.resetAll(instantNow(), "service_stopped");   //also what is in translation: nothing is delivered after this
        applyInstant(instantRow.reset(), "service_stopped");
        Recognizer recognizer = speechRecognizer;
        if (recognizer != null) {
            recognizer.clearHeardAheadListener(heardAheadListener);
            recognizer.clearVoiceLanguage(voiceLanguage);
            recognizer.setLostListener(null);
            recognizer.removeMultiCallback(speechRecognizerCallback);
            recognizer.removeCallback(speechRecognizerSingleCallback);
            recognizer.stop();
        }
        speakerThread.execute(() -> { people.forget(); SpeakerSplit.close(); });
        speakerThread.shutdown();
        clauseThread.shutdown();
        if (translator != null) {
            //leaving the walkie talkie: queued/running translations of this mode are dropped, not delivered
            translator.cancelTranslations(Global.RTranslatorMode.WALKIE_TALKIE_MODE);
            translator.resetConversationMemory();
        }
        super.onDestroy();
    }

    /**
     * The selected language (the current first or second, as an object) that a recognition result's code names, or
     * null when it names neither. The recogniser reports the code it was given, or "ne" when the Nepali model
     * transcribed again, so the language is compared too, not only the exact code.
     */
    @androidx.annotation.Nullable
    private CustomLocale currentLanguageFor(@androidx.annotation.Nullable String code) {
        CustomLocale first = firstLanguage, second = secondLanguage;
        if (code == null) return null;
        if (first != null && code.equals(first.getCode())) return first;
        if (second != null && code.equals(second.getCode())) return second;
        CustomLocale detected;
        try { detected = CustomLocale.getInstance(code); } catch (Exception e) { return null; }
        if (detected == null) return null;
        if (first != null && detected.equalsLanguage(first)) return first;
        if (second != null && detected.equalsLanguage(second)) return second;
        return null;
    }

    /** a result that is not translated: the mic listens again, as for meta text */
    private void skipResult() {
        instantDropped("not_translated");   //magi.414: no bubble will come for this answer
        startVoiceRecorder();
        notifyMicActivated();
    }

    /** magi.179: the one row left when the other was dropped ([(und)]: silence, wrong script) is translated only when
     *  Whisper was not very unsure of it (average log probability); a provisional value, see the "score" log lines */
    private static final double ONE_ROW_MIN_SCORE = -1.5;
    /** magi.180: a Nepali row the language detector puts in a neighbouring Devanagari language (Hindi-like text on
     *  noise) is kept from this score up */
    private static final double ONE_ROW_THIRD_LANGUAGE_SCORE = -1.0;

    private void compareResults(NeuralNetworkApiResult firstResult, NeuralNetworkApiResult secondResult) {
        if(isMetaText(firstResult.getText()) && !isMetaText(secondResult.getText())){
            translateOneRow(secondResult, secondLanguage, firstLanguage, secondResultTranslateListener);
            return;
        }
        if(isMetaText(secondResult.getText()) && !isMetaText(firstResult.getText())){
            translateOneRow(firstResult, firstLanguage, secondLanguage, firstResultTranslateListener);
            return;
        }
        translator.detectLanguage(firstResult, secondResult, false, new CustomLocale[]{firstLanguage, secondLanguage}, new Translator.DetectMultiLanguageListener() {
            @Override
            public void onDetectedText(NeuralNetworkApiResult firstResult, NeuralNetworkApiResult secondResult, int message) {
                if (message == ErrorCodes.BOTH_RESULTS_SUCCESS){  // if both results languages were found
                    if (firstResult.getLanguage().equalsLanguage(firstLanguage)) {
                        if (secondResult.getLanguage().equalsLanguage(secondLanguage)) {  // if both have recognized their respective language
                            compareResultsConfidence(firstResult, secondResult);
                        } else {  // if only the first result language is recognized
                            translateAuto(firstResult.getText(), firstLanguage, secondLanguage, TRANSLATOR_BEAM_SIZE, false, firstResultTranslateListener);
                        }
                    } else {
                        if (secondResult.getLanguage().equalsLanguage(secondLanguage)) {  // if only the second result language is recognized

                            translateAuto(secondResult.getText(), secondLanguage, firstLanguage, TRANSLATOR_BEAM_SIZE, false, secondResultTranslateListener);
                        } else {  // if neither of them recognized his language but another (or none)
                            compareResultsConfidence(firstResult, secondResult);
                        }
                    }
                }else if(message == ErrorCodes.SECOND_RESULT_FAIL){  // if only the first result language was found
                    translateAuto(firstResult.getText(), firstLanguage, secondLanguage, TRANSLATOR_BEAM_SIZE, false, firstResultTranslateListener);
                }else if(message == ErrorCodes.FIRST_RESULT_FAIL){   // if only the second result language was found
                    translateAuto(secondResult.getText(), secondLanguage, firstLanguage, TRANSLATOR_BEAM_SIZE, false, secondResultTranslateListener);
                }else{
                    //magi.214: any other status: chosen by confidence (nothing was translated and the mic stayed off)
                    compareResultsConfidence(firstResult, secondResult);
                }
                // if both results languages were not found the onFailure method is called
            }

            @Override
            public void onFailure(int[] reasons, long value) {  // if both results languages were not found
                compareResultsConfidence(firstResult, secondResult);
            }
        });
    }

    /** §89: a result of the automatic mode (centre microphone) going to translation is counted like a manual part,
     *  so the status shows 翻訳中 and the stuck warning works there too; the translate listeners end the count
     *  (partDone on the final translation or a failure, as for manual parts) */
    private void translateAuto(final String textToTranslate, final CustomLocale languageInput, final CustomLocale languageOutput, int beamSize, boolean saveResults, final Translator.TranslateListener responseListener) {
        if (!isMetaText(textToTranslate)) partStarted();
        translate(textToTranslate, languageInput, languageOutput, beamSize, saveResults, responseListener);
    }

    private void translate(final String textToTranslate, final CustomLocale languageInput, final CustomLocale languageOutput, int beamSize, boolean saveResults, final Translator.TranslateListener responseListener){
        if(!isMetaText(textToTranslate)) {
            //magi.176: ja->ne with setting jaFixDraft: a draft now, the proofread sentence later (ordinary translate otherwise)
            //magi.414: the utterance this text was recognised from, for its "timeline" line
            final int utterance = utterances.translationStarts(textToTranslate, languageInput.getCode() + "-" + languageOutput.getCode(), instantNow());
            final int said = people.utteranceOf(utterance, textToTranslate);
            people.spoke(said, languageInput.getLanguage());
            final Translator.TranslateListener listener = timed(textToTranslate, utterance, earlyBubble(textToTranslate, languageInput, languageOutput, responseListener, said));
            translator.translateDraftFirst(textToTranslate, languageInput, languageOutput, beamSize, saveResults, Global.RTranslatorMode.WALKIE_TALKIE_MODE, listener);
        }else{
            Log.i("walkieTalkie", "skipped translation of: "+nie.translator.rtranslator.tools.PrivacyLog.text(textToTranslate)+" because it is meta text");
            partDone();
            instantDropped("meta_text");   //magi.414
            //we restart the mic here
            startVoiceRecorder();
            notifyMicActivated();
        }
    }

    /** the results pass with the utterance they were said in (utteranceDelivered) */
    private Translator.TranslateListener delivering(final int said, final Translator.TranslateListener target) {
        return new Translator.TranslateListener() {
            @Override
            public void onTranslatedText(String textToTranslate, String translatedText, String[] synonyms, long resultID, boolean isFinal, ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage) {
                utteranceDelivered = said;
                target.onTranslatedText(textToTranslate, translatedText, synonyms, resultID, isFinal, resultType, inputLanguage, outputLanguage);
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                target.onFailure(reasons, value);
            }
        };
    }

    /** magi.220: a log line with the sentence's timeline (speech start, cut, recognised, translation start and end) */
    private Translator.TranslateListener timed(final String text, final int utterance, final Translator.TranslateListener target) {
        final long start = System.currentTimeMillis();
        final java.util.List<nie.translator.rtranslator.tools.Timeline.Entry> parts = nie.translator.rtranslator.tools.Timeline.take(text, start);
        final boolean[] logged = {false};
        return new Translator.TranslateListener() {
            @Override
            public void onTranslatedText(String textToTranslate, String translatedText, String[] synonyms, long resultID, boolean isFinal, ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage) {
                //magi.318: a final translation of only punctuation is nothing to say (no bubble, not read out)
                if (isFinal && nie.translator.rtranslator.jane.PlamoTranslator.punctOnly(translatedText)) {
                    Log.i("walkieTalkie", "translation was only punctuation: not shown");
                    translatedText = "";
                }
                //magi.414: the utterance's line (tag "timeline"): first draft, a draft taken back, the final text
                if (!isFinal && EARLY_BUBBLE_TEXT.equals(translatedText)) utterances.draftWithdrawn(utterance);
                else if (!isFinal && translatedText != null && !translatedText.trim().isEmpty()) utterances.draftShown(utterance, instantNow());
                if (isFinal) {
                    Translator tr = translator;
                    utterances.translated(utterance, instantNow(), translatedText == null || translatedText.trim().isEmpty() || nie.translator.rtranslator.tools.StaleQueueDrop.isMark(translatedText),
                            tr != null && tr.wasFallback(resultID));
                }
                if (isFinal && !logged[0]) {
                    logged[0] = true;
                    //"translation start" is when it was asked for: the wait for the worker is named apart (device log
                    //magi.638: 3.8 s of a sentence's "translation" was the wait behind the one before it)
                    Translator timedBy = translator;
                    long waited = timedBy == null ? -1 : timedBy.waitedMs(resultID);
                    Log.i("metrics", nie.translator.rtranslator.tools.Timeline.line(parts, start, System.currentTimeMillis()) + (waited >= 0 ? " waitedMs=" + waited : "") + " id=" + nie.translator.rtranslator.tools.PrivacyLog.id(text));
                }
                target.onTranslatedText(textToTranslate, translatedText, synonyms, resultID, isFinal, resultType, inputLanguage, outputLanguage);
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                utterances.translationFailed(utterance, instantNow());   //magi.414
                target.onFailure(reasons, value);
            }
        };
    }

    // ---- magi.414: a row from the start of the voice, and one log line per utterance ----
    /** setting instantRow (on by default): a "listening" row from the start of a voice; off: as magi.413 */
    public static final String KEY_INSTANT_ROW = "instantRow";
    /** setting instantRowText (on by default): text heard ahead of the end of speech (setting speculateAsr) is shown
     *  in that row, dimmed; without speculateAsr there is no such text and this changes nothing */
    public static final String KEY_INSTANT_ROW_TEXT = "instantRowText";
    private static final long INSTANT_TICK_MS = 500;
    private static final Object INSTANT_TICK = new Object();
    /** the one listening row (tools.InstantRow; its row is made and removed on the main thread only, its counters
     *  are fed on the recorder's and recogniser's threads). Its IDs come from the early bubbles'
     *  counter, so the sentence's bubble takes the row over by using its ID: one utterance, one row */
    private final nie.translator.rtranslator.tools.InstantRow instantRow = new nie.translator.rtranslator.tools.InstantRow(() -> this.nextEarlyBubbleId--);
    /** tag "timeline": one line per utterance when its row is final or it is dropped; numbers and codes only */
    private final nie.translator.rtranslator.tools.UtteranceTimeline utterances =
            new nie.translator.rtranslator.tools.UtteranceTimeline(line -> Log.i("timeline", line));

    private boolean instantRowEnabled() {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getBoolean(KEY_INSTANT_ROW, true);
    }

    private static long instantNow() {
        return android.os.SystemClock.elapsedRealtime();
    }

    /** main thread: what tools.InstantRow asks of the screen */
    private void applyInstant(nie.translator.rtranslator.tools.InstantRow.Change c, String why) {
        if (c.remove != 0) {
            notifyMessageRemoved(c.remove);
            Log.i("instant_row", "removed id=" + c.remove + " why=" + why);
        }
        if (c.show != 0) showListeningRow(c.show, c.again);
        if (instantRow.id() == 0) mainHandler.removeCallbacksAndMessages(INSTANT_TICK);
    }

    /** main thread: the listening row, on the speaker's side when a language button records, else in the middle */
    private void showListeningRow(long id, boolean again) {
        CustomLocale a = firstLanguage, b = secondLanguage;
        if (a == null || b == null) {
            nie.translator.rtranslator.tools.InstantRow.Change gone = instantRow.removeOnly();
            if (again && gone.remove != 0) notifyMessageRemoved(gone.remove);   //it is on screen: taken away there too
            return;
        }
        boolean first = manualRecognizingFirstLanguage, second = !first && manualRecognizingSecondLanguage;
        GuiMessage row = new GuiMessage(new Message(null, WalkieTalkieService.this, getString(nie.translator.rtranslator.R.string.instant_row_listening)),
                second ? b : a, second ? a : b, id, !second, false).asInstant(GuiMessage.STATE_LISTENING, !first && !second);
        notifyMessage(row);
        addOrUpdateMessage(row);
        //again: the same row, its text heard ahead taken out (not counted as shown: shown = taken over + removed)
        Log.i("instant_row", (again ? "back to listening id=" : "shown id=") + id + " side=" + (first ? "first" : second ? "second" : "unknown"));
        mainHandler.removeCallbacksAndMessages(INSTANT_TICK);
        mainHandler.postDelayed(instantTick, INSTANT_TICK, INSTANT_TICK_MS);
    }

    /** while there is a listening row: taken away as soon as nothing is expected any more (a lost callback, the
     *  recorder dropping the voice, the setting turned off), see tools.InstantRow */
    private final Runnable instantTick = new Runnable() {
        @Override
        public void run() {
            if (instantRow.id() == 0) return;
            if (!instantRowEnabled()) { applyInstant(instantRow.reset(), "switched_off"); return; }
            Recorder r = mVoiceRecorder;
            applyInstant(instantRow.tick(instantNow(), r != null && r.heardSpeechLately()), "nothing_expected");
            if (instantRow.id() != 0) mainHandler.postDelayed(this, INSTANT_TICK, INSTANT_TICK_MS);
        }
    };

    /** recorder thread: a voice started (automatic mode: the recording; a language button: the first speech of a part) */
    private void instantVoiceStarted() {
        utterances.voiceStart(instantNow());
        if (!instantRowEnabled()) return;
        mainHandler.post(() -> {
            applyInstant(instantRow.voiceStarted(instantNow()), "");
            if (instantRow.id() != 0) utterances.rowShown(instantNow());   //a row stands for this voice from now
        });
    }

    /** recorder thread: the voice ended; what was handed to the recogniser (instantHanded) is still expected */
    private void instantVoiceEnded(String reasonWhenNothingHanded) {
        utterances.voiceDiscarded(instantNow(), reasonWhenNothingHanded);
        if (!instantRowEnabled()) return;
        mainHandler.post(() -> applyInstant(instantRow.voiceEnded(instantNow()), "voice_ended"));
    }

    /** recorder thread: the audio was handed to the recogniser (one answer comes for it, in order) */
    private int instantHanded() {
        int utterance = utterances.handedToRecogniser(instantNow());
        //counted here, not posted: the tick (main thread) may run between the end of the recording and a posted count,
        //and took the row away with nothing counted yet. Counted with the setting off too (nothing shows a row then)
        instantRow.handed(instantNow());
        return utterance;
    }

    private final Recognizer.HeardAheadListener heardAheadListener = this::instantHeardAhead;

    /** recogniser thread: an answer came (before it is known what becomes of it) */
    private void instantAnswered() {
        instantRow.answered(instantNow());   //counted here, not posted (see instantHanded)
    }

    /** any thread: an answer came to nothing (not translated): the row goes unless more speech is on its way */
    private void instantDropped(String why) {
        if (!instantRowEnabled()) return;
        mainHandler.post(() -> applyInstant(instantRow.dropped(instantNow()), why));
    }

    /** any thread: nothing is expected any more (recording cancelled, service stopped) */
    private void instantReset(String why) {
        utterances.reset(instantNow(), why);
        mainHandler.post(() -> applyInstant(instantRow.reset(), why));
    }

    /** the recogniser's name for the answer it is giving now (called inside its callback) */
    private String answerEngine() {
        Recognizer r = speechRecognizer;
        return r == null ? "-" : r.lastAnswerEngine();
    }

    /** at most one notice in this time (somebody far away who speaks on is not told again and again) */
    private static final long UNHEARD_EVERY_MS = 10_000;
    private volatile long unheardToldAt = -UNHEARD_EVERY_MS;

    /** inside a result callback: somebody who spoke and was not understood is told so, and can say it again */
    private void tellUnheard() {
        Recognizer r = speechRecognizer;
        String languages = r == null ? null : r.unheardIn();
        if (languages == null || instantNow() - unheardToldAt < UNHEARD_EVERY_MS) return;
        unheardToldAt = instantNow();
        StringBuilder told = new StringBuilder(getString(nie.translator.rtranslator.R.string.unheard));
        if (languages.contains("ne")) told.append('\n').append(getString(nie.translator.rtranslator.R.string.unheard_ne));
        if (languages.contains("vi")) told.append('\n').append(getString(nie.translator.rtranslator.R.string.unheard_vi));
        mainHandler.post(() -> android.widget.Toast.makeText(this, told, android.widget.Toast.LENGTH_LONG).show());
    }

    private String notMeta(String text) {
        return isMetaText(text) ? null : text;
    }

    /** a language button records Japanese now (conversation mode) */
    private boolean hearsJapaneseNow() {
        CustomLocale a = firstLanguage, b = secondLanguage;
        return (manualRecognizingFirstLanguage && a != null && "ja".equals(a.getLanguage()))
                || (manualRecognizingSecondLanguage && b != null && "ja".equals(b.getLanguage()));
    }

    private int translationsWaiting() {
        Translator t = translator;
        return t == null ? 0 : t.waiting();
    }

    /** nothing is heard ahead while the screen is off (battery; hearing what was said comes first then) */
    private boolean screenIsOn() {
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        return pm == null || pm.isInteractive();
    }

    /**
     * Recogniser thread (setting speculateAsr): Japanese heard by Parakeet while the recorder still waits for the end
     * of the speech. Shown in the listening row as not confirmed (setting instantRowText), only while that voice is
     * still the one going on; the recognised sentence replaces it through the usual path. The text is never logged.
     */
    private void instantHeardAhead(final String text, final long token) {
        Recorder listening = mVoiceRecorder;
        if (listening != null && (isMicAutomatic || (token != 0 && listening.speechToken() == token)) && listening.endsAtSentence()
                && nie.translator.rtranslator.jane.SentenceEnd.complete(text, "ja")) listening.endAfterSentence(token);
        if (text == null || text.trim().isEmpty() || !instantRowEnabled()
                || !androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getBoolean(KEY_INSTANT_ROW_TEXT, true)) return;
        mainHandler.post(() -> {
            Recorder r = mVoiceRecorder;
            CustomLocale a = firstLanguage, b = secondLanguage;
            if (r == null || (r.voiceToken() != token && r.speechToken() != token) || a == null || b == null) return;   //voice came after it, or it ended
            long id = instantRow.id();
            if (id == 0 || !instantRow.provisionalText(instantNow())) return;
            boolean jaFirst = "ja".equals(a.getLanguage());
            GuiMessage row = new GuiMessage(new Message(text, WalkieTalkieService.this, clause.lineFor(id, text, EARLY_BUBBLE_TEXT)), jaFirst ? a : b, jaFirst ? b : a, id, jaFirst, false)
                    .asInstant(GuiMessage.STATE_HEARD, true);
            notifyMessage(row);
            addOrUpdateMessage(row);
            utterances.provisionalText(instantNow());
            Log.i("instant_row", "text heard ahead shown id=" + id + " chars=" + text.length());
        });
    }

    // ---- setting clauseDraft: the first clause of a sentence still being said, translated ahead ----
    /** main thread: the draft on the screen */
    private final nie.translator.rtranslator.jane.ClauseDraft clause = new nie.translator.rtranslator.jane.ClauseDraft();
    private final java.util.concurrent.atomic.AtomicBoolean clauseRuns = new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.ExecutorService clauseThread = java.util.concurrent.Executors.newSingleThreadExecutor();

    private boolean clauseDraftOn() {
        return instantRowEnabled() && androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean(nie.translator.rtranslator.jane.ClauseDraft.KEY, false);
    }

    /**
     * Recogniser thread: Japanese heard while the speaker goes on, with no sentence end in it. Its first clause is
     * translated beside everything else, only while the phone has nothing to do, and shown only while that same
     * utterance is still being said. The texts are never logged.
     */
    private void clauseHeard(String text, final int utterance) {
        final Translator t = translator;
        final CustomLocale a = firstLanguage, b = secondLanguage;
        final String first = nie.translator.rtranslator.jane.ClauseDraft.first(text, nie.translator.rtranslator.tools.StaleQueueDrop::keep);
        if (first == null || utterance == 0 || t == null || a == null || b == null || destroyed) return;
        if (t.isTranslating() || !screenIsOn() || nie.translator.rtranslator.tools.ThermalControl.easing() || nie.translator.rtranslator.tools.NoiseGuard.othersRest()) return;
        final boolean jaFirst = "ja".equals(a.getLanguage());
        final CustomLocale in = jaFirst ? a : b, out = jaFirst ? b : a;
        if (!clauseRuns.compareAndSet(false, true)) return;   //the one before is not done
        final long start = instantNow();
        try {
            clauseThread.execute(() -> {
                try {
                    final String draft = t.clauseDraft(first, out.getLanguage(), () -> destroyed || utterances.openId() != utterance);
                    Log.i("clause_draft", "u=" + utterance + " " + (draft == null ? "none" : draft.length() + " chars") + " from " + first.length() + " in " + (instantNow() - start) + " ms");
                    if (draft != null) mainHandler.post(() -> showClause(utterance, first, draft, in, out));
                } finally {
                    clauseRuns.set(false);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            clauseRuns.set(false);   //the service is ending
        }
    }

    private void showClause(int utterance, String first, String draft, CustomLocale in, CustomLocale out) {
        CustomLocale a = firstLanguage;
        if (destroyed || utterances.openId() != utterance || a == null || !(in.equals(a) || out.equals(a))) return;
        long id = instantRow.id();
        if (id == 0 || !instantRow.provisionalText(instantNow())) return;   //the row stands for something else too
        clause.shown(id, first, draft);
        GuiMessage row = new GuiMessage(new Message(first, this, clause.lineFor(id, first, EARLY_BUBBLE_TEXT)), in, out, id, in.equals(a), false)
                .asInstant(GuiMessage.STATE_HEARD, false);
        notifyMessage(row);
        addOrUpdateMessage(row);
        Log.i("clause_draft", "shown u=" + utterance + " id=" + id);
    }

    // ---- magi.191: the recognised sentence shown at once ----
    public static final String KEY_EARLY_BUBBLE = "earlySourceBubble";
    /** an early bubble that no result reached in this time is taken away (translation cancelled or lost) */
    private static final long EARLY_BUBBLE_TIMEOUT_MS = 60_000;
    private static final String EARLY_BUBBLE_TEXT = "…";
    /** IDs of early bubbles: negative (translator result IDs count up from 0; -1 means "no ID") */
    private long nextEarlyBubbleId = -2;

    /**
     * magi.191: before the translation starts, the recognised sentence is shown in a bubble of its own with "…" for
     * the translation, so the speaker sees at once what was heard (and can say it again before showing the screen).
     * The returned listener passes every result to the original one under the early bubble's ID, so the drafts and
     * the final translation fill that same bubble (one utterance, one bubble). Only the first result ID of this
     * translation is mapped; another one (not expected) keeps its own. A final result with nothing to say, a
     * failure, or no result in time: the early bubble is taken away. Setting earlySourceBubble (on by default).
     */
    private Translator.TranslateListener earlyBubble(final String text, final CustomLocale in, final CustomLocale out, final Translator.TranslateListener target, final int said) {
        if (text == null || text.trim().isEmpty()
                || !androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getBoolean(KEY_EARLY_BUBBLE, true)) {
            //magi.414: no early bubble to take the listening row over: the row goes, the result comes in its own row
            instantDropped("no_early_bubble");
            return delivering(said, target);
        }
        final boolean mine = target == firstResultTranslateListener;
        final long[] bubble = {0};      //main thread only
        final long[] mapped = {Long.MIN_VALUE};
        final boolean[] ended = {false};
        final Runnable[] expireRef = new Runnable[1];
        final Runnable expire = () -> {
            if (ended[0] || mapped[0] != Long.MIN_VALUE || bubble[0] == 0) return;
            //magi.198: still waiting in the translation queue (device 12-08 08:44: up to 60 s behind PLaMo on news
            //speech): the bubble stays; it used to be taken away and the translation came later in a new bubble
            if (partsInFlight.get() > 0) { mainHandler.postDelayed(expireRef[0], EARLY_BUBBLE_TIMEOUT_MS); return; }
            ended[0] = true;
            Log.i("walkieTalkie", "early bubble " + bubble[0] + " taken away: no translation came");
            notifyMessageRemoved(bubble[0]);
        };
        expireRef[0] = expire;
        mainHandler.post(() -> {
            //magi.414: the listening row (setting instantRow) becomes this sentence's bubble: the same ID, so the same
            //row is filled; and a new listening row when more speech is on its way
            final boolean instant = instantRowEnabled();
            final long taken = instant ? instantRow.takeOver(instantNow()) : 0;
            bubble[0] = taken != 0 ? taken : nextEarlyBubbleId--;
            if (taken != 0) Log.i("instant_row", "taken over id=" + taken);
            String line = clause.lineFor(taken, text, EARLY_BUBBLE_TEXT);   //the draft of its first clause stays until its own comes
            if (taken != 0) clause.clear();
            GuiMessage early = withPerson(new GuiMessage(new Message(text, WalkieTalkieService.this, line), in, out, bubble[0], mine, false), said);
            notifyMessage(early);
            addOrUpdateMessage(early);
            mainHandler.postDelayed(expire, EARLY_BUBBLE_TIMEOUT_MS);
            Log.i("metrics", "early_bubble id=" + bubble[0]);
            if (instant) {
                applyInstant(instantRow.afterTakeOver(instantNow()), "");
                if (instantRow.id() != 0) utterances.rowShown(instantNow());
            }
        });
        return new Translator.TranslateListener() {
            @Override
            public void onTranslatedText(String textToTranslate, String translatedText, String[] synonyms, long resultID, boolean isFinal, ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage) {
                //delivered on the main thread, after the post above (queued before the translation started)
                long id = resultID;
                if (!ended[0] && bubble[0] != 0 && (mapped[0] == Long.MIN_VALUE || mapped[0] == resultID)) {
                    mapped[0] = resultID;
                    id = bubble[0];
                    mainHandler.removeCallbacks(expire);
                    if (isFinal) {
                        ended[0] = true;
                        if (translatedText == null || translatedText.trim().isEmpty()) notifyMessageRemoved(id);
                    }
                }
                utteranceDelivered = said;
                target.onTranslatedText(textToTranslate, translatedText, synonyms, id, isFinal, resultType, inputLanguage, outputLanguage);
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                mainHandler.post(() -> {
                    if (!ended[0] && bubble[0] != 0) {
                        ended[0] = true;
                        mainHandler.removeCallbacks(expire);
                        notifyMessageRemoved(bubble[0]);
                    }
                });
                target.onFailure(reasons, value);
            }
        };
    }

    /**
     * magi.180: the one row left (the other was dropped) goes through the language detector as two rows do. Its own
     * language: translated. The other selected language: not translated (Whisper wrote it under the wrong row). A
     * Nepali row read as Hindi, Marathi... (Hindi-like text on noise): translated only when Whisper was fairly sure
     * of it. Any other third language or not identified: the score rule of magi.179 (desk check: a kanji-only
     * Japanese row can come back as Chinese; the stricter rule dropped it where magi.179 kept it).
     */
    private void translateOneRow(NeuralNetworkApiResult row, CustomLocale rowLanguage, CustomLocale otherLanguage, Translator.TranslateListener listener) {
        final double score = row.getConfidenceScore();
        final String text = row.getText();
        //magi.205: a Japanese row in Japanese script only (kana, kanji) is Japanese when the other language is not
        //written in kanji (Nepali, Vietnamese): the language detector is not asked. Device 12-08 18:38:12, ja+vi:
        //「全日本」 (-0.91) was read as Vietnamese and not translated (kanji-only short texts are often misread)
        if ("ja".equals(rowLanguage.getCode()) && !"zh".equals(otherLanguage.getCode()) && japaneseScriptOnly(text)) {
            translateAuto(text, rowLanguage, otherLanguage, TRANSLATOR_BEAM_SIZE, false, listener);
            return;
        }
        translator.detectLanguage(new NeuralNetworkApiResult(text), false, null, new Translator.DetectLanguageListener() {
            @Override
            public void onDetectedText(NeuralNetworkApiResult result) {
                CustomLocale detected = result.getLanguage();
                if (detected != null && detected.equalsLanguage(rowLanguage)) {
                    translateAuto(text, rowLanguage, otherLanguage, TRANSLATOR_BEAM_SIZE, false, listener);
                } else if (detected != null && detected.equalsLanguage(otherLanguage)) {
                    Log.i("walkieTalkie", "one row left, detected as the other language (" + detected.getCode() + "): not translated");
                    utterances.notTranslated(text, instantNow(), "other_language");   //magi.414
                    skipResult();
                } else {
                    double min = "ne".equals(rowLanguage.getCode()) && isDevanagariNeighbour(detected) ? ONE_ROW_THIRD_LANGUAGE_SCORE : ONE_ROW_MIN_SCORE;
                    if (score >= min) {
                        if ("ne".equals(rowLanguage.getCode())) translator.noHistoryFor(text);   //magi.319
                        translateAuto(text, rowLanguage, otherLanguage, TRANSLATOR_BEAM_SIZE, false, listener);
                    } else {
                        Log.i("walkieTalkie", "one row left, detected as " + (detected == null ? "?" : detected.getCode()) + " with score " + score + ": not translated");
                        utterances.notTranslated(text, instantNow(), "unsure");   //magi.414
                        skipResult();
                    }
                }
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                if (score >= ONE_ROW_MIN_SCORE) {
                    if ("ne".equals(rowLanguage.getCode())) translator.noHistoryFor(text);   //magi.319
                    translateAuto(text, rowLanguage, otherLanguage, TRANSLATOR_BEAM_SIZE, false, listener);
                } else {
                    Log.i("walkieTalkie", "one row left, too unsure (" + score + "): not translated");
                    utterances.notTranslated(text, instantNow(), "unsure");   //magi.414
                    skipResult();
                }
            }
        });
    }

    /** magi.205: letters only from kana and CJK ideographs (at least one), nothing Latin, Devanagari or other */
    static boolean japaneseScriptOnly(String text) {
        if (text == null) return false;
        int letters = 0;
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            i += Character.charCount(c);
            if (!Character.isLetter(c)) continue;
            Character.UnicodeScript s = Character.UnicodeScript.of(c);
            //desk check magi.205: ー (the long vowel mark) is a letter of no script (COMMON): it neither proves nor
            //disproves Japanese (「スピードのあるジャブ」 fell to the detector)
            if (s == Character.UnicodeScript.COMMON || s == Character.UnicodeScript.INHERITED) continue;
            if (s != Character.UnicodeScript.HIRAGANA && s != Character.UnicodeScript.KATAKANA && s != Character.UnicodeScript.HAN) return false;
            letters++;
        }
        return letters > 0;
    }

    /** Hindi, Marathi, Sanskrit, Bhojpuri, Maithili, Newari: what a Devanagari hallucination is usually read as */
    private static boolean isDevanagariNeighbour(CustomLocale l) {
        if (l == null) return false;
        String c = l.getCode();
        if (c != null && java.util.Arrays.asList("hi", "mr", "sa", "bh", "bho", "mai", "new").contains(c)) return true;
        try {
            return java.util.Arrays.asList("hin", "mar", "san", "bho", "mai", "new").contains(l.getISO3Language());
        } catch (java.util.MissingResourceException e) {
            return false;
        }
    }

    private void compareResultsConfidence(NeuralNetworkApiResult firstResult, NeuralNetworkApiResult secondResult) {
        if (firstResult.getConfidenceScore() >= secondResult.getConfidenceScore()) {
            translateAuto(firstResult.getText(), firstLanguage, secondLanguage, TRANSLATOR_BEAM_SIZE, false, firstResultTranslateListener);
        } else {
            translateAuto(secondResult.getText(), secondLanguage, firstLanguage, TRANSLATOR_BEAM_SIZE, false, secondResultTranslateListener);
        }
    }

    public static class WalkieTalkieServiceCommunicator extends VoiceTranslationServiceCommunicator {
        private ArrayList<LanguageListener> firstLanguageListeners = new ArrayList<>();
        private ArrayList<LanguageListener> secondLanguageListeners = new ArrayList<>();

        public WalkieTalkieServiceCommunicator(int id) {
            super(id);
            super.serviceHandler = new Handler(Looper.myLooper(), new Handler.Callback() {
                @Override
                public boolean handleMessage(@NonNull android.os.Message msg) {
                    msg.getData().setClassLoader(GuiMessage.class.getClassLoader());
                    int callbackMessage = msg.getData().getInt("callback", -1);
                    Bundle data= msg.getData();
                    if(!executeCallback(callbackMessage,data)){
                        switch (callbackMessage){
                            case ON_FIRST_LANGUAGE:{
                                CustomLocale language = data.getSerializable("language", CustomLocale.class);
                                while (!firstLanguageListeners.isEmpty()) {
                                    firstLanguageListeners.remove(0).onLanguage(language);
                                }
                                break;
                            }
                            case ON_SECOND_LANGUAGE:{
                                CustomLocale language = data.getSerializable("language", CustomLocale.class);
                                while (!secondLanguageListeners.isEmpty()) {
                                    secondLanguageListeners.remove(0).onLanguage(language);
                                }
                                break;
                            }
                        }
                    }
                    return true;
                }
            });
        }

        public void getFirstLanguage(LanguageListener responseListener){
            firstLanguageListeners.add(responseListener);
            if (firstLanguageListeners.size() == 1) {
                Bundle bundle = new Bundle();
                bundle.putInt("command", GET_FIRST_LANGUAGE);
                super.sendToService(bundle);
            }
        }

        public void getSecondLanguage(LanguageListener responseListener){
            secondLanguageListeners.add(responseListener);
            if (secondLanguageListeners.size() == 1) {
                Bundle bundle = new Bundle();
                bundle.putInt("command", GET_SECOND_LANGUAGE);
                super.sendToService(bundle);
            }
        }

        public void changeFirstLanguage(CustomLocale language) {
            Bundle bundle = new Bundle();
            bundle.putInt("command", WalkieTalkieService.CHANGE_FIRST_LANGUAGE);
            bundle.putSerializable("language", language);
            super.sendToService(bundle);
        }

        public void changeSecondLanguage(CustomLocale language) {
            Bundle bundle = new Bundle();
            bundle.putInt("command", WalkieTalkieService.CHANGE_SECOND_LANGUAGE);
            bundle.putSerializable("language", language);
            super.sendToService(bundle);
        }

        public void startManualRecognition() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", START_MANUAL_RECOGNITION);
            super.sendToService(bundle);
        }

        public void stopManualRecognition() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", STOP_MANUAL_RECOGNITION);
            super.sendToService(bundle);
        }

        public void startRecognizingFirstLanguage() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", START_RECOGNIZING_FIRST_LANGUAGE);
            super.sendToService(bundle);
        }

        public void stopRecognizingFirstLanguage() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", STOP_RECOGNIZING_FIRST_LANGUAGE);
            super.sendToService(bundle);
        }

        public void startRecognizingSecondLanguage() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", START_RECOGNIZING_SECOND_LANGUAGE);
            super.sendToService(bundle);
        }

        public void stopRecognizingSecondLanguage() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", STOP_RECOGNIZING_SECOND_LANGUAGE);
            super.sendToService(bundle);
        }

        public void startRecognizingAutoLanguage() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", START_RECOGNIZING_AUTO_LANGUAGE);
            super.sendToService(bundle);
        }

        public void stopRecognizingAutoLanguage() {
            Bundle bundle = new Bundle();
            bundle.putInt("command", STOP_RECOGNIZING_AUTO_LANGUAGE);
            super.sendToService(bundle);
        }

        /** Drops a manual recording without recognising it (the screen is going away).
         *  @param unlessOtherApp it goes on when no screen of this app came instead */
        public void cancelManualListening(boolean unlessOtherApp) {
            Bundle bundle = new Bundle();
            bundle.putInt("command", CANCEL_MANUAL_LISTENING);
            bundle.putBoolean("unlessOtherApp", unlessOtherApp);
            super.sendToService(bundle);
        }
    }

    public interface LanguageListener{
        void onLanguage(CustomLocale language);
    }
}