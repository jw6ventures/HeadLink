// Voice input's microphone rules on a desktop JVM (spec.md 2.1 and 5.2 as amended;
// docs/audio-and-speech.md, "Voice input: the car's microphone"): the head unit's PCM
// turned into the 16 kHz mono clip the speech engine takes, levels in dBFS, the end of an
// utterance after speech and quiet, the no-speech timeout, road noise that never counts
// as speech, a report of counts and milliseconds only, and the emulator lab's clip played
// through the same end-of-speech logic; and when the assistant's microphone opens after the
// start tone (MicOpening): only once a turn prompt begun during the tone has ended or the
// listen's wait has run out, once, and never after a press or Done stopped it first; no
// tone while the listen's focus is lost (ListenFocus); the microphone reserved before the
// listen's focus and start tone and held through its stop tone, against the Settings test
// in either order (MicSlot, ListenOrder); and "One moment…" shown before the stop tone ends.
// MicRules, UtteranceDetector, UtteranceCapture, MicTally, MicLabClip, MicOpening,
// ListenFocus, MicSlot and ListenOrder are pure Kotlin; CarMic, the glue to the native
// session's microphone and the lab clip's queue and pacing, and ListenTones, which plays
// the tones, need a phone and a car.
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import kotlin.Pair;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import com.jw6ventures.headlink.ListenFocus;
import com.jw6ventures.headlink.ListenOrder;
import com.jw6ventures.headlink.MicEnd;
import com.jw6ventures.headlink.MicFailure;
import com.jw6ventures.headlink.MicLabClip;
import com.jw6ventures.headlink.MicOpening;
import com.jw6ventures.headlink.MicResult;
import com.jw6ventures.headlink.MicRules;
import com.jw6ventures.headlink.MicSlot;
import com.jw6ventures.headlink.MicStats;
import com.jw6ventures.headlink.MicTally;
import com.jw6ventures.headlink.UtteranceDetector;
import com.jw6ventures.headlink.UtteranceTuning;
import com.jw6ventures.headlink.VoiceClip;
import com.jw6ventures.headlink.VoiceSay;

public final class MicCaptureTest {
    private static int passed;
    private static final MicRules RULES = MicRules.INSTANCE;

    /** AudioManager's AUDIOFOCUS_ change values; android.jar is not on the host classpath. */
    private static final int GAIN = 1;
    private static final int LOSS = -1;
    private static final int LOSS_TRANSIENT = -2;
    private static final int LOSS_TRANSIENT_CAN_DUCK = -3;

    public static void main(String[] args) {
        theCarsFormatsBecomeSpeech();
        theClipIsWhatTheSpeechEngineTakes();
        levels();
        speechThenQuietEndsTheUtterance();
        shortBlipsAreNotSpeech();
        nothingSaidStopsWithNoSpeech();
        roadNoiseIsNotSpeech();
        speechOverRoadNoiseIsHeard();
        theReportHoldsCountsOnly();
        aLabClipEndsWhereTheDetectorEndsIt();
        aLabClipStopsLikeCapture();
        theMicrophoneWaitsForATurnPromptBegunDuringTheTone();
        aStopBeforeTheMicrophoneOpensMeansItNeverOpens();
        noToneWhileTheListensFocusIsLost();
        theAssistantAndTheSettingsTestNeverShareTheMicrophone();
        oneMomentShowsBeforeTheStopTonePlaysOut();
        System.out.println("jni-host-test: ok " + passed + " microphone checks");
    }

    private static void theCarsFormatsBecomeSpeech() {
        check(RULES.usable(16000, 16, 1), "Ford's 16000/16/1 is read as it is");
        check(RULES.usable(48000, 16, 2), "48 kHz stereo is averaged down");
        check(!RULES.usable(44100, 16, 2) && !RULES.usable(8000, 16, 1) && !RULES.usable(16000, 8, 1)
                && !RULES.usable(16000, 16, 6), "anything else is refused, never guessed at");

        short[] out = new short[8];
        byte[] mono = littleEndian(new short[] {100, -200, Short.MIN_VALUE});
        Pair<Integer, Integer> read = RULES.toSpeech(mono, 5, 16000, 1, out, 2);
        check(read.getFirst() == 4 && read.getSecond() == 2, "whole samples only; the odd byte waits, got " + read);
        check(out[2] == 100 && out[3] == -200, "16 kHz mono passes through at the offset");

        // 48 kHz stereo: one output sample from three frames of two channels.
        byte[] stereo = littleEndian(new short[] {300, 900, 600, 0, 0, 1200, 7, 7});
        read = RULES.toSpeech(stereo, stereo.length, 48000, 2, out, 0);
        check(read.getFirst() == 12 && read.getSecond() == 1, "a partial run waits for the next read, got " + read);
        check(out[0] == 500, "channels and frames averaged, got " + out[0]);

        short[] full = new short[1];
        read = RULES.toSpeech(mono, 6, 16000, 1, full, 0);
        check(read.getFirst() == 2 && read.getSecond() == 1, "never past the end of the clip");
    }

    private static void theClipIsWhatTheSpeechEngineTakes() {
        check(MicRules.SAMPLE_RATE == 16000, "16 kHz");
        check(MicRules.MAX_SAMPLES == 480000, "at most 30 s, the speech engine's own cap");
        check(MicRules.FRAME_SAMPLES == 320 && MicRules.FRAME_MS == 20, "20 ms frames");
        VoiceClip clip = new VoiceClip(new short[24000], MicRules.SAMPLE_RATE);
        check(clip.getDurationMs() == 1500, "1.5 s of samples is 1500 ms");
        check(clip.getSampleRate() == 16000, "the clip says its rate");
    }

    private static void levels() {
        check(RULES.dbfs(new short[320], 0, 320) == MicRules.SILENCE_DB, "digital silence");
        double full = RULES.dbfs(square(32767, 320), 0, 320);
        check(Math.abs(full) < 0.01, "a full-scale square is 0 dBFS, got " + full);
        double half = RULES.dbfs(square(16384, 320), 0, 320);
        check(Math.abs(half + 6.02) < 0.05, "half scale is -6 dBFS, got " + half);
        check(Math.abs(RULES.peakDbfs(square(16384, 320), 0, 320) + 6.02) < 0.05, "peak of half scale");
        short[] mixed = new short[640];
        System.arraycopy(square(32767, 320), 0, mixed, 320, 320);
        check(RULES.dbfs(mixed, 0, 320) == MicRules.SILENCE_DB, "an offset frame is read on its own");
        check(RULES.peakDbfs(new short[] {Short.MIN_VALUE}, 0, 1) == 0.0, "the most negative sample does not overflow");
    }

    private static short[] square(int amplitude, int n) {
        short[] out = new short[n];
        for (int i = 0; i < n; i++) out[i] = (short) (i % 2 == 0 ? amplitude : -amplitude);
        return out;
    }

    /** Feeds [frames] frames at [db]; returns the first end, or null. */
    private static MicEnd feed(UtteranceDetector detector, double db, int frames) {
        for (int i = 0; i < frames; i++) {
            MicEnd end = detector.feed(db);
            if (end != null) return end;
        }
        return null;
    }

    private static void speechThenQuietEndsTheUtterance() {
        UtteranceDetector detector = new UtteranceDetector(new UtteranceTuning());
        check(feed(detector, -70, 25) == null, "quiet before speech keeps listening");
        check(feed(detector, -25, 60) == null, "1.2 s of speech keeps listening");
        check(detector.getStarted(), "speech has started");
        check(feed(detector, -70, 40) == null, "800 ms of quiet is a pause, not the end");
        check(feed(detector, -25, 10) == null, "speech again");
        MicEnd end = feed(detector, -70, 44);
        check(end == null, "quiet restarts from the last speech");
        check(detector.feed(-70) == MicEnd.UTTERANCE_END, "900 ms of quiet ends it");
        check(detector.getSpeechFrames() == 70, "speech frames counted, got " + detector.getSpeechFrames());
    }

    private static void shortBlipsAreNotSpeech() {
        UtteranceDetector detector = new UtteranceDetector(new UtteranceTuning());
        feed(detector, -70, 10);
        for (int i = 0; i < 20; i++) {
            detector.feed(-25);
            detector.feed(-25);
            feed(detector, -70, 5);
        }
        check(!detector.getStarted(), "40 ms clicks are not speech");
    }

    private static void nothingSaidStopsWithNoSpeech() {
        UtteranceDetector detector = new UtteranceDetector(new UtteranceTuning());
        check(feed(detector, -70, 299) == null, "still waiting at 5.98 s");
        check(detector.feed(-70) == MicEnd.NO_SPEECH, "no speech by 6 s");
        UtteranceDetector shorter = new UtteranceDetector(new UtteranceTuning(10.0, -50.0, 3, 900, 2000));
        check(feed(shorter, -70, 100) == MicEnd.NO_SPEECH, "the timeout is tunable");
    }

    private static void roadNoiseIsNotSpeech() {
        // A loud cabin: steady -40 dBFS with a few dB of wander is above the -50 floor, but
        // the noise floor follows it, so it never reads as speech.
        UtteranceDetector detector = new UtteranceDetector(new UtteranceTuning());
        MicEnd end = null;
        for (int i = 0; i < 300 && end == null; i++) end = detector.feed(-40 + (i % 7) - 3);
        check(end == MicEnd.NO_SPEECH, "steady road noise ends with no speech, got " + end);
        check(Math.abs(detector.getNoiseDb() + 41) < 3, "the floor settles near the noise, got " + detector.getNoiseDb());
    }

    private static void speechOverRoadNoiseIsHeard() {
        UtteranceDetector detector = new UtteranceDetector(new UtteranceTuning());
        feed(detector, -40, 30);
        check(feed(detector, -22, 50) == null, "speech 18 dB over the road");
        check(detector.getStarted(), "is heard as speech");
        check(detector.getNoiseDb() < -36, "and barely lifts the floor, got " + detector.getNoiseDb());
        check(feed(detector, -40, 60) == MicEnd.UTTERANCE_END, "back to road noise ends it");
    }

    private static void theReportHoldsCountsOnly() {
        MicTally tally = new MicTally();
        String empty = tally.report();
        check(empty.contains("mic_captures=0") && empty.contains("mic_outcomes=-") && empty.contains("mic_open_ms_last=-"),
                "an empty report");
        check(empty.contains("mic_lab_clips=0"), "no lab clips in an empty report");
        MicStats stats = new MicStats(850, 2000, 1500, 40, -12.0, -48.0);
        tally.record(new MicResult.Heard(new VoiceClip(new short[32000], 16000), MicEnd.UTTERANCE_END, stats));
        tally.record(new MicResult.Failed(MicFailure.NO_CAR_MIC, null));
        MicStats slow = new MicStats(2400, 0, 0, -1, MicRules.SILENCE_DB, MicRules.SILENCE_DB);
        tally.record(new MicResult.Failed(MicFailure.LOST, slow));
        String report = tally.report();
        check(report.contains("mic_captures=3"), "three captures");
        check(report.contains("mic_outcomes=lost:1,no_car_mic:1,utterance_end:1"), "each outcome counted: " + report);
        check(report.contains("mic_open_ms_last=2400") && report.contains("mic_open_ms_max=2400"), "first-audio times");
        check(report.contains("mic_heard_ms_total=2000"), "heard time");
        for (String line : report.split("\n")) {
            check(line.startsWith("mic_"), "only mic_ lines: " + line);
        }
    }

    /**
     * A clip in the lab's format (tools/voice-clips.sh): [beforeMs] of low deterministic
     * dither (about -66 dBFS, never digital zero), a 440 Hz tone standing in for speech for
     * [speechMs], then [afterMs] of dither.
     */
    private static short[] labClip(int beforeMs, int speechMs, int afterMs) {
        int before = beforeMs * 16;
        int speech = speechMs * 16;
        short[] out = new short[before + speech + afterMs * 16];
        int seed = 12345;
        for (int i = 0; i < out.length; i++) {
            if (i >= before && i < before + speech) {
                out[i] = (short) Math.round(8000 * Math.sin(2 * Math.PI * 440 * i / 16000.0));
            } else {
                seed = seed * 1103515245 + 12345;
                out[i] = (short) (((seed >>> 16) % 57) - 28);
            }
        }
        return out;
    }

    private static byte[] littleEndian(short[] samples) {
        byte[] out = new byte[samples.length * 2];
        for (int i = 0; i < samples.length; i++) {
            out[2 * i] = (byte) samples[i];
            out[2 * i + 1] = (byte) (samples[i] >> 8);
        }
        return out;
    }

    private static void aLabClipEndsWhereTheDetectorEndsIt() {
        MicLabClip lab = MicLabClip.INSTANCE;
        short[] clip = labClip(600, 1200, 1500);
        short[] samples = lab.samples(littleEndian(clip));
        check(Arrays.equals(samples, clip), "the clip file is signed 16-bit little-endian");
        check(lab.samples(new byte[] {0x00, (byte) 0x80})[0] == Short.MIN_VALUE, "the high byte carries the sign");
        check(lab.samples(new byte[] {1, 2, 3}).length == 1, "an odd last byte is dropped");
        check(MicRules.INSTANCE.dbfs(clip, 0, 9600) < -60 && MicRules.INSTANCE.dbfs(clip, 0, 9600) > -72,
                "the lead-in is low dither, got " + MicRules.INSTANCE.dbfs(clip, 0, 9600));

        List<Integer> frames = new ArrayList<>();
        MicResult.Heard heard = lab.play(samples, new UtteranceTuning(), frame -> frames.add(frame));
        MicStats stats = heard.getStats();
        check(heard.getEnd() == MicEnd.UTTERANCE_END, "the detector ends it, got " + heard.getEnd());
        // 600 ms of dither, 1200 ms of speech, then 900 ms of quiet: 135 frames, short of the clip's 165.
        check(stats.getHeardMs() == 2700, "it ends 900 ms after the speech, got " + stats.getHeardMs());
        check(heard.getClip().getSamples().length == 2700 * 16, "the clip is cut where it ended");
        check(Arrays.equals(heard.getClip().getSamples(), Arrays.copyOf(clip, 2700 * 16)), "and is the clip's start");
        check(frames.size() == 135, "one pacing call per frame fed, got " + frames.size());
        for (int i = 0; i < frames.size(); i++) check(frames.get(i) == i, "frames paced in order");
        check(stats.getSpeechMs() == 1200, "the speech is counted, got " + stats.getSpeechMs());
        check(stats.getFirstSoundMs() == 0, "dither is never digital silence");
        check(stats.getNoiseDbfs() < -60 && stats.getNoiseDbfs() > -72, "the floor is the dither, got " + stats.getNoiseDbfs());
        check(stats.getPeakDbfs() > -13 && stats.getPeakDbfs() < -11, "the peak is the tone's, got " + stats.getPeakDbfs());
        check(stats.getOpenMs() == 0, "a lab clip has no car to wait for");

        MicTally tally = new MicTally();
        tally.record(heard, true);
        tally.record(new MicResult.Failed(MicFailure.NO_CAR_MIC, null));
        String report = tally.report();
        check(report.contains("mic_captures=2") && report.contains("mic_lab_clips=1"),
                "a lab clip counts as a capture and as a lab clip: " + report);
        check(report.contains("mic_outcomes=no_car_mic:1,utterance_end:1"), "both outcomes counted: " + report);
        check(report.contains("mic_open_ms_last=-"), "and is kept out of the car's timings: " + report);
    }

    private static void aLabClipStopsLikeCapture() {
        MicLabClip lab = MicLabClip.INSTANCE;
        short[] quiet = labClip(2000, 0, 0);
        MicResult.Heard whole = lab.play(quiet, new UtteranceTuning(), frame -> true);
        check(whole.getEnd() == MicEnd.FINISHED && whole.getStats().getHeardMs() == 2000,
                "a clip that ends first ends as finished, with all of it");
        MicResult.Heard stopped = lab.play(quiet, new UtteranceTuning(), frame -> frame < 10);
        check(stopped.getEnd() == MicEnd.FINISHED && stopped.getStats().getHeardMs() == 200,
                "stopping it keeps what was heard, got " + stopped.getStats().getHeardMs());
        MicResult.Heard nothing = lab.play(quiet, new UtteranceTuning(10.0, -50.0, 3, 900, 1000), frame -> true);
        check(nothing.getEnd() == MicEnd.NO_SPEECH && nothing.getClip().getSamples().length == 0,
                "no speech by the timeout gives an empty clip");
        short[] endless = labClip(600, 31_000, 0);
        MicResult.Heard capped = lab.play(endless, new UtteranceTuning(), frame -> true);
        check(capped.getEnd() == MicEnd.MAX_LENGTH && capped.getClip().getSamples().length == MicRules.MAX_SAMPLES,
                "speech past 30 s stops at the cap");
    }

    /**
     * The start tone ends at 1 s; a turn prompt began half-way through it and goes on to
     * 1.6 s. The microphone opens only after the prompt, once, and a prompt still going at
     * the listen's deadline (10 s) no longer holds it back.
     */
    private static void theMicrophoneWaitsForATurnPromptBegunDuringTheTone() {
        MicOpening opening = new MicOpening(10_000);
        check(opening.next(1_000, true) == MicOpening.Step.WAIT, "a prompt being said as the tone ends: the microphone waits");
        check(opening.next(1_250, true) == MicOpening.Step.WAIT, "and waits while it goes on");
        check(opening.next(1_750, false) == MicOpening.Step.OPEN, "and opens once it has ended");
        check(opening.next(2_000, false) == MicOpening.Step.NEVER, "once only");
        check(new MicOpening(10_000).next(1_000, false) == MicOpening.Step.OPEN, "no prompt: it opens as the tone ends");
        check(new MicOpening(10_000).next(10_000, true) == MicOpening.Step.OPEN,
            "a prompt still going at the deadline holds it back no longer");
    }

    /** A press or Done during the tone, or during a prompt after it: the microphone never opens. */
    private static void aStopBeforeTheMicrophoneOpensMeansItNeverOpens() {
        MicOpening duringTone = new MicOpening(10_000);
        check(duringTone.stop(), "stopped during the tone: nothing was heard");
        check(duringTone.next(1_000, false) == MicOpening.Step.NEVER, "and the tone's end opens nothing");
        check(!duringTone.stop(), "a second press is not a second stop");
        MicOpening duringPrompt = new MicOpening(10_000);
        check(duringPrompt.next(1_000, true) == MicOpening.Step.WAIT, "waiting on a prompt");
        check(duringPrompt.stop() && duringPrompt.next(1_250, false) == MicOpening.Step.NEVER,
            "stopped while waiting on it: still never opens");
        MicOpening open = new MicOpening(10_000);
        check(open.next(1_000, false) == MicOpening.Step.OPEN && !open.stop(),
            "once open, a stop is the capture's to finish");
    }

    /**
     * The listen's focus lost between the start and stop tones: a tone playing ends at once
     * and the stop tone is skipped while it is away; regained after a transient loss, the
     * stop tone plays.
     */
    private static void noToneWhileTheListensFocusIsLost() {
        check(!new ListenFocus().getHeld(), "a refused request plays neither tone");

        ListenFocus transientLoss = new ListenFocus();
        transientLoss.granted();
        check(transientLoss.getHeld(), "granted: the start tone plays");
        check(transientLoss.changed(LOSS_TRANSIENT), "lost for a while: the tone playing ends");
        check(!transientLoss.getHeld(), "and no stop tone while it is away");
        check(!transientLoss.changed(GAIN) && transientLoss.getHeld(), "regained: the stop tone plays");

        ListenFocus ducked = new ListenFocus();
        ducked.granted();
        check(ducked.changed(LOSS_TRANSIENT_CAN_DUCK) && !ducked.getHeld(), "a loss that would duck it is a loss too");

        ListenFocus permanent = new ListenFocus();
        permanent.granted();
        check(permanent.changed(LOSS) && !permanent.getHeld(), "lost for good: the tone ends and no stop tone plays");

        ListenFocus thenForGood = new ListenFocus();
        thenForGood.granted();
        check(thenForGood.changed(LOSS_TRANSIENT), "lost for a while");
        check(!thenForGood.changed(LOSS) && !thenForGood.getHeld(), "then for good: nothing more to end, still no stop tone");
    }

    /** A listen's parts over a shared microphone, with tones that end only at their playback marker ([marker]). */
    private static final class FakeListen implements ListenOrder.Parts {
        final MicSlot slot;
        final Object owner = new Object();
        final List<String> steps = new ArrayList<>();
        private Function0<Unit> toneEnd;

        FakeListen(MicSlot slot) {
            this.slot = slot;
        }

        @Override
        public boolean reserveMic() {
            boolean reserved = slot.reserve(owner);
            steps.add(reserved ? "reserve" : "busy");
            return reserved;
        }

        @Override
        public void releaseMic() {
            slot.release(owner);
            steps.add("release");
        }

        @Override
        public void startTone(Function0<Unit> then) {
            steps.add("focus and start tone");
            toneEnd = then;
        }

        @Override
        public void stopTone(Function0<Unit> then) {
            steps.add("stop tone");
            toneEnd = then;
        }

        @Override
        public void showStatus(String text) {
            steps.add("status " + text);
        }

        /** The tone playing reaches its last frame. */
        void marker() {
            Function0<Unit> end = toneEnd;
            toneEnd = null;
            end.invoke();
        }
    }

    private static Function0<Unit> nothing() {
        return () -> Unit.INSTANCE;
    }

    /**
     * The assistant's listen and the Settings microphone test, in both orders: whichever
     * comes second finds the microphone busy, and a busy listen takes no focus and plays
     * no tone. The listen holds it from before its start tone to after its stop tone.
     */
    private static void theAssistantAndTheSettingsTestNeverShareTheMicrophone() {
        MicSlot slot = new MicSlot();
        Object settings = new Object();
        FakeListen listen = new FakeListen(slot);
        ListenOrder order = new ListenOrder(listen);
        check(order.start(nothing()), "the listen starts");
        check(listen.steps.equals(Arrays.asList("reserve", "status " + VoiceSay.LISTENING_READY, "focus and start tone")),
            "the microphone reserved before the focus and the start tone: " + listen.steps);
        check(!slot.reserve(settings), "the Settings test during the start tone is busy");
        listen.marker();
        check(slot.open(listen.owner) && !slot.reserve(settings), "and during the capture");
        slot.closed(listen.owner);
        order.closed(nothing());
        check(!slot.reserve(settings), "and under the stop tone, after the capture closed");
        listen.marker();
        check(slot.reserve(settings), "free once the stop tone has played");

        MicSlot recording = new MicSlot();
        check(recording.reserve(settings) && recording.open(settings), "the Settings test records");
        FakeListen busy = new FakeListen(recording);
        check(!new ListenOrder(busy).start(nothing()), "a listen then is busy");
        check(busy.steps.equals(Arrays.asList("busy")), "with no focus, tone or status: " + busy.steps);
        recording.release(settings);
        check(!new ListenOrder(new FakeListen(recording)).start(nothing()),
            "a test stopped with its microphone still open keeps it");
        recording.closed(settings);
        FakeListen after = new FakeListen(recording);
        check(new ListenOrder(after).start(nothing()) && after.steps.contains("focus and start tone"),
            "and frees it once closed");

        MicSlot stopped = new MicSlot();
        Object early = new Object();
        check(stopped.reserve(early), "a listen reserves the microphone");
        stopped.release(early);
        check(!stopped.open(early), "given back before it opened (a press during the start tone), it never opens");
        check(stopped.reserve(settings), "and the microphone is free");
    }

    /**
     * The microphone closes and the stop tone's playback marker comes late: "One moment…"
     * is on the panel before it does, and what was heard goes on, with the microphone
     * given back, only after it.
     */
    private static void oneMomentShowsBeforeTheStopTonePlaysOut() {
        FakeListen listen = new FakeListen(new MicSlot());
        ListenOrder order = new ListenOrder(listen);
        order.start(nothing());
        listen.marker();
        listen.steps.clear();
        List<String> heard = new ArrayList<>();
        order.closed(() -> {
            heard.add("heard");
            return Unit.INSTANCE;
        });
        check(listen.steps.equals(Arrays.asList("status " + VoiceSay.WORKING, "stop tone")),
            "the status before the stop tone has played: " + listen.steps);
        check(heard.isEmpty(), "what was heard waits for the tone");
        listen.marker();
        check(heard.size() == 1 && listen.steps.get(listen.steps.size() - 1).equals("release"),
            "and goes on once it has played: " + listen.steps);
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
