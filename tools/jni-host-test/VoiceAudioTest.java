// The voice assistant over real speech audio on a desktop JVM (docs/audio-and-speech.md):
// the eSpeak NG clips tools/voice-clips.sh writes from tools/voice-clips/phrases.tsv, each
// taken the way VoiceAssistant takes one turn. The clip is fed frame by frame to the
// UtteranceDetector, which must end it after the speech and never cut it short; the audio
// up to that end goes to the release Kotlin WhisperEngine (a host x86_64 build of
// libwhisper_jni, tools/whisper-build.sh) with the prompt VoiceListenPrompt builds for the
// question it answers; and the transcript is read by VoiceCommands or VoiceAnswers and
// compared with the row's expect column. Every clean clip must be understood.
//
// The same clips are then mixed with synthetic brown noise at 15 dB and 5 dB SNR and
// counted, not asserted: synthetic noise is not a car cabin, eSpeak is not a driver, and
// a host CPU is not the phone. Transcripts are printed: these are synthetic test phrases,
// never anyone's speech.
//
// Needs WHISPER_MODEL (the clips are judged with ggml-tiny.en.bin) and VOICE_CLIPS (the
// directory voice-clips.sh wrote, with its copy of phrases.tsv); without either the
// summary line says what was skipped.
import com.jw6ventures.headlink.Contact;
import com.jw6ventures.headlink.ContactMatch;
import com.jw6ventures.headlink.ContactNumber;
import com.jw6ventures.headlink.ListenKind;
import com.jw6ventures.headlink.MicEnd;
import com.jw6ventures.headlink.MicRules;
import com.jw6ventures.headlink.NumberKind;
import com.jw6ventures.headlink.PartState;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.Transcript;
import com.jw6ventures.headlink.Turn;
import com.jw6ventures.headlink.UtteranceDetector;
import com.jw6ventures.headlink.UtteranceTuning;
import com.jw6ventures.headlink.VoiceAnswer;
import com.jw6ventures.headlink.VoiceAnswers;
import com.jw6ventures.headlink.VoiceCommand;
import com.jw6ventures.headlink.VoiceCommands;
import com.jw6ventures.headlink.VoiceDialog;
import com.jw6ventures.headlink.VoiceListenPrompt;
import com.jw6ventures.headlink.VoiceParts;
import com.jw6ventures.headlink.VoiceTally;
import com.jw6ventures.headlink.VoiceText;
import com.jw6ventures.headlink.VoiceWords;
import com.jw6ventures.headlink.VoiceWorld;
import com.jw6ventures.headlink.WhisperEngine;
import com.jw6ventures.headlink.WhisperNative;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class VoiceAudioTest {
    private static int passed;

    private static final VoiceCommands COMMANDS = VoiceCommands.INSTANCE;
    private static final VoiceAnswers ANSWERS = VoiceAnswers.INSTANCE;
    private static final ContactMatch MATCH = ContactMatch.INSTANCE;
    private static final MicRules RULES = MicRules.INSTANCE;
    private static final int FRAME = MicRules.FRAME_SAMPLES;
    private static final int LEAD_SAMPLES = MicRules.SAMPLE_RATE * 600 / 1000;
    private static final int TAIL_SAMPLES = MicRules.SAMPLE_RATE * 1500 / 1000;
    private static final double SPEECH_FLOOR_DB = new UtteranceTuning().getSpeechFloorDb();
    private static final int[] NOISE_SNR_DB = {15, 5};

    // The ids other parts of the lab depend on (docs/verification.md, the assistant script).
    private static final List<String> IDS = List.of(
            "nav-walmart-rockdale", "nav-walmart-rockdale-town", "nav-walmart-round-rock", "nav-capitol", "text-john",
            "call-mom-mobile", "call-mom-home",
            "reply-late", "media-next", "media-pause", "play-taylor", "cancel", "unknown-weather", "ans-yes",
            "ans-yes-plain", "ans-change", "ans-second", "ans-two", "ans-mobile", "dictate-late");

    // The emulator lab's contacts: what the command prompt names and the names are matched against.
    private static final List<Contact> CONTACTS = List.of(
            new Contact("John Smith", List.of(new ContactNumber("+15125550100", NumberKind.MOBILE, false)), false),
            new Contact("Mom", List.of(
                    new ContactNumber("+15125550111", NumberKind.MOBILE, false),
                    new ContactNumber("+15125550122", NumberKind.HOME, false)), false));

    /** Every voice part on, for the dialog's reading of a text. */
    private static final VoiceParts ALL_ON = new VoiceParts(PartState.ON, PartState.ON, PartState.ON, PartState.ON, PartState.ON);

    // What the dialog lists for a pick (place labels; Round Rock's Walmarts) and for
    // Mom's numbers: the extra words VoiceListenPrompt adds to an answer's prompt.
    private static final List<String> PLACES = List.of("Walmart Supercenter", "Walmart", "Walmart Garden Center");
    private static final List<String> NUMBER_WORDS = List.of("mobile", "home");

    private static final Map<String, Integer> FIELDS = Map.ofEntries(
            Map.entry("navigate", 3), Map.entry("text", 2), Map.entry("call", 2), Map.entry("reply", 1),
            Map.entry("media", 1), Map.entry("play", 1), Map.entry("cancel", 0), Map.entry("unknown", 0),
            Map.entry("yes", 0), Map.entry("change", 0), Map.entry("pick", 1), Map.entry("number", 1),
            Map.entry("dictate", 1));

    private static final List<String> NUMERALS = List.of(
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
            "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty");

    /** One row of phrases.tsv and its clip. */
    private static final class Clip {
        final String id;
        final String kind;
        final String[] fields;
        final short[] pcm;
        /** Why this row is a known miss, not asserted; null for an asserted row. */
        final String knownMiss;
        int firstLoud = -1;
        int lastLoud = -1;

        Clip(String id, String expect, String knownMiss, short[] pcm) {
            this.id = id;
            int colon = expect.indexOf(':');
            this.kind = colon < 0 ? expect : expect.substring(0, colon);
            this.fields = colon < 0 ? new String[0] : expect.substring(colon + 1).split("\\|", -1);
            this.knownMiss = knownMiss;
            this.pcm = pcm;
        }

        ListenKind listen() {
            switch (kind) {
                case "yes":
                case "change":
                case "pick":
                case "number":
                    return ListenKind.ANSWER;
                case "dictate":
                    return ListenKind.DICTATION;
                default:
                    return ListenKind.COMMAND;
            }
        }

        /** The extra words the dialog's question adds to an answer's prompt. */
        List<String> extra() {
            switch (kind) {
                case "pick":
                    return PLACES;
                case "number":
                    return NUMBER_WORDS;
                default:
                    return List.of();
            }
        }
    }

    /** Where the detector ended a clip: its end (null at the clip's end) after [frames] frames. */
    private static final class Endpoint {
        final MicEnd end;
        final int frames;

        Endpoint(MicEnd end, int frames) {
            this.end = end;
            this.frames = frames;
        }
    }

    /** One turn's outcome: null [problem] when understood. */
    private static final class Heard {
        final String text;
        final String problem;
        final long audioMs;
        final long recogniseMs;

        Heard(String text, String problem, long audioMs, long recogniseMs) {
            this.text = text;
            this.problem = problem;
            this.audioMs = audioMs;
            this.recogniseMs = recogniseMs;
        }
    }

    public static void main(String[] args) throws Exception {
        String model = args.length > 0 ? args[0] : "";
        String clips = args.length > 1 ? args[1] : "";
        if (model.isEmpty() || clips.isEmpty()) {
            String missing = model.isEmpty() && clips.isEmpty() ? "WHISPER_MODEL and VOICE_CLIPS"
                    : model.isEmpty() ? "WHISPER_MODEL" : "VOICE_CLIPS";
            System.out.println("jni-host-test: voice audio skipped (set " + missing + ")");
            return;
        }
        String loadError = WhisperNative.INSTANCE.getLoadError();
        check(loadError == null, "libwhisper_jni loads: " + loadError);
        List<Clip> rows = readClips(new File(clips));
        for (String id : IDS) check(rows.stream().anyMatch(c -> c.id.equals(id)), "phrases.tsv has the clip " + id);
        for (Clip clip : rows) theClipIsShaped(clip);

        int threads = WhisperEngine.Companion.defaultThreads(Runtime.getRuntime().availableProcessors());
        WhisperEngine engine = WhisperEngine.Companion.load(descriptor(new File(model)), threads, System::currentTimeMillis);
        check(engine != null, "WHISPER_MODEL loads");
        String modelKey = engine.getModel().getKey();
        List<String> names = MATCH.names(CONTACTS);

        List<String> failed = new ArrayList<>();
        List<String> missed = new ArrayList<>();
        List<String> missesPassed = new ArrayList<>();
        long slowest = 0;
        for (Clip clip : rows) {
            Endpoint at = detect(clip.pcm);
            long speechEndMs = (clip.lastLoud + 1) * MicRules.FRAME_MS;
            long endMs = at.frames * MicRules.FRAME_MS;
            String endProblem = null;
            if (at.end != MicEnd.UTTERANCE_END) {
                endProblem = "the detector did not end the utterance: " + (at.end == null ? "none" : at.end) + " at " + endMs + " ms";
            } else if (at.frames <= clip.lastLoud + 1) {
                endProblem = "cut early at " + endMs + " ms, speech runs to " + speechEndMs + " ms";
            }
            Heard heard = turn(engine, clip, clip.pcm, heardCount(at, clip.pcm.length), names);
            String problem = endProblem != null ? endProblem : heard.problem;
            String verdict;
            if (problem == null) {
                passed++;
                verdict = "pass";
                if (clip.knownMiss != null) {
                    missesPassed.add(clip.id);
                    verdict = "pass (a known miss for tiny.en)";
                }
            } else if (clip.knownMiss != null) {
                missed.add(clip.id);
                verdict = "known miss, not asserted (" + problem + "; " + clip.knownMiss + ")";
            } else {
                failed.add(clip.id);
                verdict = "FAIL (" + problem + ")";
            }
            slowest = Math.max(slowest, heard.recogniseMs);
            System.out.println("voice-audio: " + clip.id + " " + verdict
                    + " \"" + heard.text + "\" audio " + heard.audioMs + " ms, recognised in " + heard.recogniseMs
                    + " ms; end at " + endMs + " ms, speech to " + speechEndMs + " ms");
        }

        System.out.println("voice-audio: the same clips under synthetic brown noise; synthetic noise is not car evidence "
                + "(no cabin, car microphone or Bluetooth codec), and these counts are not asserted");
        StringBuilder noise = new StringBuilder();
        for (int snr : NOISE_SNR_DB) {
            int understood = 0;
            int ended = 0;
            for (Clip clip : rows) {
                short[] mixed = noisy(clip, snr, 0x6E6F697365L ^ (31L * clip.id.hashCode() + snr));
                Endpoint at = detect(mixed);
                boolean endOk = at.end == MicEnd.UTTERANCE_END && at.frames > clip.lastLoud + 1;
                if (endOk) ended++;
                Heard heard = turn(engine, clip, mixed, heardCount(at, mixed.length), names);
                if (heard.problem == null) understood++;
                System.out.println("voice-audio: noise " + snr + " dB " + clip.id + " "
                        + (heard.problem == null ? "pass" : "fail (" + heard.problem + ")") + " \"" + heard.text + "\" detector "
                        + (endOk ? "ended after the speech" : "gave " + (at.end == null ? "none" : at.end) + " at "
                                + at.frames * MicRules.FRAME_MS + " ms"));
            }
            noise.append(noise.length() == 0 ? "" : ", ").append(snr).append(" dB ").append(understood).append('/').append(rows.size())
                    .append(" (detector ended after the speech in ").append(ended).append(')');
        }
        engine.close();

        check(failed.isEmpty(), "every asserted clean clip is understood; not: " + failed);
        int understood = rows.size() - missed.size();
        System.out.println("jni-host-test: ok " + passed + " voice audio checks; " + understood + "/" + rows.size()
                + " eSpeak clips understood by " + modelKey + " on the host (" + threads + " threads, slowest "
                + slowest + " ms); known misses " + (missed.isEmpty() ? "none" : String.join(",", missed))
                + (missesPassed.isEmpty() ? "" : ", known misses that passed " + String.join(",", missesPassed))
                + "; synthetic brown noise, not asserted and not car evidence: " + noise);
    }

    private static List<Clip> readClips(File dir) throws IOException {
        File table = new File(dir, "phrases.tsv");
        check(table.isFile(), "VOICE_CLIPS holds phrases.tsv (run tools/voice-clips.sh): " + table);
        List<Clip> rows = new ArrayList<>();
        for (String line : Files.readAllLines(table.toPath(), StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] cols = line.split("\t", -1);
            check((cols.length == 3 || cols.length == 4) && cols[0].matches("[a-z0-9-]+"),
                    "a row is id<TAB>text<TAB>expect[<TAB>known miss]: " + line);
            File pcm = new File(dir, cols[0] + ".pcm");
            check(pcm.isFile(), "the clip is there: " + pcm);
            byte[] bytes = Files.readAllBytes(pcm.toPath());
            check(bytes.length % 2 == 0, cols[0] + " is whole 16-bit samples");
            short[] samples = new short[bytes.length / 2];
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
            Clip clip = new Clip(cols[0], cols[2], cols.length == 4 && !cols[3].isBlank() ? cols[3] : null, samples);
            Integer fields = FIELDS.get(clip.kind);
            check(fields != null && fields == clip.fields.length, cols[0] + " has a known expect: " + cols[2]);
            rows.add(clip);
        }
        return rows;
    }

    /** The clip format the lab relies on: low dither before and after the speech, never digital zero. */
    private static void theClipIsShaped(Clip clip) {
        int length = clip.pcm.length;
        int frames = length / FRAME;
        check(length <= MicRules.MAX_SAMPLES, clip.id + " fits the 30 s cap");
        check(length > LEAD_SAMPLES + TAIL_SAMPLES + FRAME, clip.id + " is longer than its lead and tail");
        double quietest = 0;
        double loudest = MicRules.SILENCE_DB;
        double anyQuietest = 0;
        for (int i = 0; i < frames; i++) {
            double db = RULES.dbfs(clip.pcm, i * FRAME, FRAME);
            anyQuietest = Math.min(anyQuietest, db);
            if (db > SPEECH_FLOOR_DB) {
                if (clip.firstLoud < 0) clip.firstLoud = i;
                clip.lastLoud = i;
            }
            if ((i + 1) * FRAME <= LEAD_SAMPLES || i * FRAME >= length - TAIL_SAMPLES) {
                quietest = Math.min(quietest, db);
                loudest = Math.max(loudest, db);
            }
        }
        check(clip.firstLoud >= 0, clip.id + " has speech above " + SPEECH_FLOOR_DB + " dBFS");
        check(quietest >= -72 && loudest <= -60,
                clip.id + "'s 600 ms lead and 1.5 s tail are low dither: " + quietest + " to " + loudest + " dBFS");
        check(anyQuietest > MicRules.SILENCE_DB, clip.id + " is never digital zero");
    }

    private static Endpoint detect(short[] pcm) {
        UtteranceDetector detector = new UtteranceDetector(new UtteranceTuning());
        int frames = pcm.length / FRAME;
        for (int i = 0; i < frames; i++) {
            MicEnd end = detector.feed(RULES.dbfs(pcm, i * FRAME, FRAME));
            if (end != null) return new Endpoint(end, i + 1);
        }
        return new Endpoint(null, frames);
    }

    /**
     * The samples the assistant transcribes, as the lab's clip player hands them over: up
     * to the detector's end of the utterance, else the whole clip (the app itself would
     * say it heard nothing on NO_SPEECH; transcribing it anyway shows what was missed).
     */
    private static int heardCount(Endpoint at, int length) {
        return at.end == MicEnd.UTTERANCE_END ? at.frames * FRAME : length;
    }

    /** One turn: [count] samples transcribed with the clip's question's prompt, then read. */
    private static Heard turn(WhisperEngine engine, Clip clip, short[] samples, int count, List<String> names) {
        String prompt = VoiceListenPrompt.INSTANCE.build(clip.listen(), clip.extra(), names);
        Transcript t = engine.transcribe(samples, count, prompt);
        if (t instanceof Transcript.Text) {
            Transcript.Text text = (Transcript.Text) t;
            return new Heard(text.getText(), judge(clip, text.getText()), text.getAudioMs(), text.getElapsedMs());
        }
        if (t instanceof Transcript.Silence) {
            Transcript.Silence silence = (Transcript.Silence) t;
            return new Heard("", "heard nothing", silence.getAudioMs(), silence.getElapsedMs());
        }
        return new Heard("", "recognizer " + t, count * 1000L / MicRules.SAMPLE_RATE, -1);
    }

    /** Null when [said] means what the clip's expect says, else what it was read as. */
    private static String judge(Clip clip, String said) {
        String[] f = clip.fields;
        switch (clip.kind) {
            case "navigate": {
                VoiceCommand c = COMMANDS.parse(said);
                if (!(c instanceof VoiceCommand.Navigate)) return "read as " + c.getKey();
                VoiceCommand.Navigate n = (VoiceCommand.Navigate) c;
                return same(n.getWhat(), f[0]) && same(n.getRoad(), f[1]) && same(n.getTown(), f[2]) ? null
                        : "navigate to '" + n.getWhat() + "' on '" + n.getRoad() + "' in '" + n.getTown() + "'";
            }
            case "text": {
                // Through the dialog, as the app reads it (including "text" heard as "next"):
                // the contact, then the read-back of the message.
                VoiceDialog dialog = new VoiceDialog(ALL_ON, SpeedUnit.MPH, new VoiceTally());
                dialog.start();
                Turn turn = dialog.heard(said, new VoiceWorld(CONTACTS, List.of(), List.of()));
                String say = turn.getSay() == null ? "" : turn.getSay();
                String prefix = "I heard: ";
                String suffix = ". Ready to send to " + f[0] + "?";
                if (!say.startsWith(prefix) || !say.endsWith(suffix)) return "dialog " + dialog.getStepName() + " " + dialog.getLastCommand();
                String message = say.substring(prefix.length(), say.length() - suffix.length());
                return sameMessage(message, f[1]) ? null : "message '" + message + "'";
            }
            case "call": {
                VoiceCommand c = COMMANDS.parse(said);
                if (!(c instanceof VoiceCommand.Call)) return "read as " + c.getKey();
                VoiceCommand.Call call = (VoiceCommand.Call) c;
                String who = contact(MATCH.split(call.getWords(), call.getFrom(), CONTACTS), f[0]);
                if (who != null) return who;
                String kind = call.getKind() == null ? "-" : call.getKind().getWord();
                return kind.equals(f[1]) ? null : "number kind " + kind;
            }
            case "reply": {
                VoiceCommand c = COMMANDS.parse(said);
                if (!(c instanceof VoiceCommand.Reply)) return "read as " + c.getKey();
                VoiceCommand.Reply r = (VoiceCommand.Reply) c;
                String message = r.getWords().tail(r.getFrom());
                return sameMessage(message, f[0]) ? null : "message '" + message + "'";
            }
            case "media": {
                VoiceCommand c = COMMANDS.parse(said);
                return c.equals(new VoiceCommand.Media(f[0])) ? null : "read as " + c;
            }
            case "play": {
                VoiceCommand c = COMMANDS.parse(said);
                if (!(c instanceof VoiceCommand.PlaySearch)) return "read as " + c.getKey();
                String query = ((VoiceCommand.PlaySearch) c).getQuery();
                return same(query, f[0]) ? null : "play '" + query + "'";
            }
            case "cancel": {
                VoiceCommand c = COMMANDS.parse(said);
                return c == VoiceCommand.Cancel.INSTANCE ? null : "read as " + c.getKey();
            }
            case "unknown": {
                VoiceCommand c = COMMANDS.parse(said);
                return c == VoiceCommand.Unknown.INSTANCE ? null : "read as " + c.getKey();
            }
            case "yes": {
                VoiceAnswer a = ANSWERS.parse(said);
                return a == VoiceAnswer.Yes.INSTANCE ? null : "answer " + a;
            }
            case "change": {
                VoiceAnswer a = ANSWERS.parse(said);
                return a == VoiceAnswer.Change.INSTANCE ? null : "answer " + a;
            }
            case "pick": {
                VoiceAnswer a = ANSWERS.parse(said);
                return a.equals(new VoiceAnswer.Pick(Integer.parseInt(f[0]))) ? null : "answer " + a;
            }
            case "number": {
                // As the dialog's number question reads it: one word, after fillers and a trailing please, naming a kind.
                VoiceAnswer a = ANSWERS.parse(said);
                if (!(a instanceof VoiceAnswer.Words)) return "answer " + a;
                VoiceWords words = ((VoiceAnswer.Words) a).getWords();
                int from = VoiceText.INSTANCE.stripFillers(words);
                int end = words.getSize() - from >= 2 && words.getNorm().get(words.getSize() - 1).equals("please")
                        ? words.getSize() - 1 : words.getSize();
                if (end - from != 1) return "answer of " + (end - from) + " words";
                String word = words.getNorm().get(from);
                NumberKind kind = COMMANDS.getKIND_WORDS().get(word);
                if (kind == null) {
                    for (NumberKind k : NumberKind.values()) if (k.getWord().equals(word)) kind = k;
                }
                return kind != null && kind.getWord().equals(f[0]) ? null : "number kind " + (kind == null ? "-" : kind.getWord());
            }
            case "dictate": {
                if (ANSWERS.parse(said) == VoiceAnswer.Cancel.INSTANCE) return "read as cancel";
                return sameMessage(said, f[0]) ? null : "message '" + said + "'";
            }
            default:
                throw new IllegalArgumentException(clip.kind);
        }
    }

    /** Null when [split] found exactly the contact named [expected]. */
    private static String contact(ContactMatch.Split split, String expected) {
        List<String> found = new ArrayList<>();
        for (Contact c : split.getMatches()) found.add(c.getName());
        return found.equals(List.of(expected)) ? null : "contact " + found;
    }

    /** The same words as VoiceWords normalizes them; "-" expects none. */
    private static boolean same(String actual, String expected) {
        if (expected.equals("-")) return actual == null;
        return actual != null && new VoiceWords(actual).getNorm().equals(new VoiceWords(expected).getNorm());
    }

    /** The same message: the same words, a number word and its digits alike. */
    private static boolean sameMessage(String actual, String expected) {
        return numerals(actual).equals(numerals(expected));
    }

    private static List<String> numerals(String text) {
        List<String> out = new ArrayList<>();
        for (String w : new VoiceWords(text).getNorm()) {
            int n = NUMERALS.indexOf(w);
            out.add(n < 0 ? w : Integer.toString(n));
        }
        return out;
    }

    /**
     * The clip with brown noise (a leaky integral of Gaussian noise, so 1/f^2 above about
     * 13 Hz, the low rumble road noise is heavy in) at [snrDb] below the speech's RMS from
     * its first to its last loud frame. java.util.Random is specified exactly, so a seed
     * always gives the same noise.
     */
    private static short[] noisy(Clip clip, int snrDb, long seed) {
        short[] pcm = clip.pcm;
        double speech = 0;
        int from = clip.firstLoud * FRAME;
        int to = (clip.lastLoud + 1) * FRAME;
        for (int i = from; i < to; i++) speech += (double) pcm[i] * pcm[i];
        speech = Math.sqrt(speech / (to - from));
        Random random = new Random(seed);
        double b = 0;
        for (int i = 0; i < 4000; i++) b = 0.995 * b + random.nextGaussian();
        double[] noise = new double[pcm.length];
        double power = 0;
        for (int i = 0; i < pcm.length; i++) {
            b = 0.995 * b + random.nextGaussian();
            noise[i] = b;
            power += b * b;
        }
        double scale = speech / Math.pow(10, snrDb / 20.0) / Math.sqrt(power / pcm.length);
        short[] out = new short[pcm.length];
        for (int i = 0; i < pcm.length; i++) {
            long v = Math.round(pcm[i] + noise[i] * scale);
            out[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, v));
        }
        return out;
    }

    // The descriptor's number, as Android's ParcelFileDescriptor.getFd() gives it (as in
    // RecognizerTest). The stream stays open for the test's life; the loader never closes it.
    private static int descriptor(File file) throws IOException {
        FileInputStream in = new FileInputStream(file);
        OPEN.add(in);
        try {
            Field fd = FileDescriptor.class.getDeclaredField("fd");
            fd.setAccessible(true);
            return fd.getInt(in.getFD());
        } catch (ReflectiveOperationException e) {
            throw new IOException(e);
        }
    }

    private static final List<FileInputStream> OPEN = new ArrayList<>();

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
