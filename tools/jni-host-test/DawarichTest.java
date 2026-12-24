// Dawarich on a desktop JVM: the settings' cleaning, repair and stored form with the key hidden;
// the request's exact format; the queue's order, caps and file across restarts, a cut-short line
// and a failed write, a read or a deletion that fails at first; what each answer does to the queue, and the pause after a failure; nothing
// sent while off, not set up or refused; Check as one GET; which fix is recorded and when; a
// drive on its own threads against a server that does not answer; and a report of counts only.
// The clock is the test's own. The preferences file, the Keystore, Android's Location and the
// card need a phone.
import java.io.File;
import java.io.IOException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import com.jw6ventures.headlink.DawarichCheck;
import com.jw6ventures.headlink.DawarichClient;
import com.jw6ventures.headlink.DawarichClock;
import com.jw6ventures.headlink.DawarichDeletion;
import com.jw6ventures.headlink.DawarichDrive;
import com.jw6ventures.headlink.DawarichFix;
import com.jw6ventures.headlink.DawarichPoint;
import com.jw6ventures.headlink.DawarichQueue;
import com.jw6ventures.headlink.DawarichSampler;
import com.jw6ventures.headlink.DawarichSettings;
import com.jw6ventures.headlink.DawarichStatus;
import com.jw6ventures.headlink.DawarichUploader;
import com.jw6ventures.headlink.DawarichVerdict;
import com.jw6ventures.headlink.ServerHttp;
import com.jw6ventures.headlink.ServerReply;
import com.jw6ventures.headlink.VehicleReading;

public final class DawarichTest {
    private static int passed;
    private static final String KEY = "secret-key-0123456789abcdef";
    private static final String URL = "https://dawarich.example.com";
    private static final long START = 1_790_000_000_000L;
    private static final long DAY = 24L * 60 * 60 * 1000;

    private static final class Clock implements DawarichClock {
        volatile long now = START;

        @Override
        public long wall() {
            return now;
        }

        @Override
        public long elapsed() {
            return now - START;
        }
    }

    private record Sent(String method, String url, Map<String, String> headers, String body) { }

    /** A stand-in server answering [status], or not answering while it is 0. */
    private static final class Server implements ServerHttp {
        final List<Sent> sent = new ArrayList<>();
        int status = 200;
        String body = "{\"data\":[]}";
        Runnable during = () -> { };

        @Override
        public ServerReply send(String method, String url, Map<String, String> headers, byte[] payload) throws IOException {
            sent.add(new Sent(method, url, new HashMap<>(headers), payload == null ? null : new String(payload, StandardCharsets.UTF_8)));
            during.run();
            if (status == 0) throw new UnknownHostException("dawarich.example.com");
            return new ServerReply(status, body);
        }
    }

    /** The preferences file's part: what is stored outlives a restart, what could not be does not. */
    private static final class Deletion implements DawarichDeletion {
        boolean stored;
        boolean full;
        boolean pending;

        @Override
        public boolean getPending() {
            return pending;
        }

        @Override
        public boolean request() {
            pending = true;
            if (!full) stored = true;
            return !full;
        }

        @Override
        public void finished() {
            if (full) return;
            stored = false;
            pending = false;
        }
    }

    /** One phone: a queue file, settings, a server and the uploader and sampler over them. */
    private static final class Phone {
        final Clock clock = new Clock();
        final Server server = new Server();
        final Deletion deletion = new Deletion();
        final File file;
        DawarichSettings settings = on();
        DawarichStatus saved = new DawarichStatus();
        DawarichQueue queue;
        DawarichUploader uploader;
        DawarichSampler sampler;

        Phone() {
            try {
                file = new File(Files.createTempDirectory("dawarich").toFile(), "dawarich/queue");
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            restart();
        }

        void restart() {
            deletion.pending = deletion.stored;
            queue = new DawarichQueue(file, clock::wall, deletion);
            uploader = new DawarichUploader(() -> settings, queue, new DawarichClient(server), clock, saved, status -> {
                saved = status;
                return kotlin.Unit.INSTANCE;
            });
            sampler = new DawarichSampler(() -> settings, queue, clock);
        }

        void add(int points) {
            for (int i = 0; i < points; i++) queue.add(point(clock.now + i));
        }

        void drain() {
            uploader.drain(() -> true);
        }

        void wait(int seconds) {
            clock.now += seconds * 1000L;
        }

        /** Records if a point is due; whether one was. */
        boolean record() {
            long before = sampler.getRecorded();
            sampler.record();
            return sampler.getRecorded() > before;
        }

        String lines() {
            try {
                return file.exists() ? Files.readString(file.toPath()) : "";
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        cleaning();
        storedForm();
        thePayload();
        theQueueKeepsItsOrderAndFile();
        theQueuesCaps();
        aDamagedFile();
        aFailedWrite();
        aLeftoverRewrite();
        aFailedRead();
        aFailedDeletion();
        aDeletionNotStored();
        changesWhileChoosingPoints();
        whatRemovesAnAccount();
        sending();
        nothingSentUnlessUsable();
        noAnswer();
        theVerdicts();
        aRefusedKey();
        aRefusedBatch();
        changesDuringARequest();
        thePause();
        theCheck();
        theInterval();
        theSource();
        theCarsFix();
        aDrive();
        aSecondDrive();
        System.out.println("jni-host-test: ok " + passed + " dawarich checks");
    }

    private static DawarichSettings settings(boolean on, String url, String key, int interval) {
        return new DawarichSettings(on, url, key, "headlink", interval);
    }

    private static DawarichSettings on() {
        return settings(true, URL, KEY, 30);
    }

    private static DawarichFix fix(double latitude, long time) {
        return new DawarichFix(latitude, -97.5, time, null, null, null, null);
    }

    private static DawarichPoint point(long time) {
        return new DawarichPoint(fix(30.25, time), "headlink");
    }

    private static void cleaning() {
        DawarichSettings.Companion c = DawarichSettings.Companion;
        check(URL.equals(c.cleanUrl(" https://dawarich.example.com/ ")), "a trailing slash goes");
        check(URL.equals(c.cleanUrl("https://dawarich.example.com/api/v1/")), "and a pasted /api/v1");
        check(URL.equals(c.cleanUrl("dawarich.example.com")), "a bare host is https");
        check("https://example.com/dawarich".equals(c.cleanUrl("https://example.com/dawarich")), "a path is kept");
        for (String bad : List.of("http://dawarich.example.com", "https://u:p@example.com", "https://example.com/?a=1",
                "https://example.com/#a", "", "https://exa mple.com", "ftp://example.com")) {
            check(c.cleanUrl(bad) == null, "refused: " + bad);
        }
        check("My car".equals(c.cleanDeviceId(" My car ")), "a device id, trimmed");
        check(c.cleanDeviceId(" ") == null && c.cleanDeviceId("a\tb") == null && c.cleanDeviceId("x".repeat(65)) == null, "not a device id");
        check(c.cleanInterval("30") == 30 && c.cleanInterval(" 5 ") == 5 && c.cleanInterval("600") == 600, "an interval in range");
        check(c.cleanInterval("1") == 5 && c.cleanInterval("601") == 600 && c.cleanInterval("99999999999") == 600, "one outside is clamped");
        check(c.cleanInterval("") == null && c.cleanInterval("-5") == null && c.cleanInterval("1.5") == null, "not whole seconds");
    }

    private static void storedForm() {
        DawarichSettings d = new DawarichSettings();
        check(!d.getEnabled() && !d.getConfigured() && !d.getUsable(), "off and not set up by default");
        check(d.getIntervalSeconds() == 30 && d.getDeviceId().equals("headlink"), "30 s and headlink by default");
        check(!settings(true, URL, "", 30).repaired().getEnabled(), "off without a key");
        check(!settings(true, "", KEY, 30).repaired().getEnabled(), "off without an address");
        check(!settings(true, "http://dawarich.example.com", KEY, 30).repaired().getEnabled(), "off with a plain http address");
        check(settings(true, URL, KEY, 2).repaired().getIntervalSeconds() == 5, "a stored interval is clamped");
        Map<String, Object> stored = on().toStored();
        check(stored.keySet().equals(java.util.Set.of("dawarich_enabled", "dawarich_server_url", "dawarich_api_key",
            "dawarich_device_id", "dawarich_interval_seconds")), "stored keys");
        check(DawarichSettings.Companion.fromStored(stored).equals(on()), "round trip");
        Map<String, Object> wrong = new HashMap<>(stored);
        wrong.put("dawarich_enabled", "yes");
        wrong.put("dawarich_interval_seconds", "60");
        DawarichSettings read = DawarichSettings.Companion.fromStored(wrong);
        check(!read.getEnabled() && read.getIntervalSeconds() == 30, "a mistyped value reads as its default");
        check(!on().toString().contains(KEY) && on().toString().contains("apiKey=set"), "toString hides the key");
        check(!point(START).toString().contains("30.25"), "and a point's hides the place");
    }

    private static String payload(DawarichPoint... points) {
        return new String(DawarichClient.Companion.payload(List.of(points)), StandardCharsets.UTF_8);
    }

    private static void thePayload() {
        DawarichPoint full = new DawarichPoint(new DawarichFix(30.25, -97.5, 1_790_000_000_500L, 4.5, 13.25, 270.0, 150.0), "my \"car\" \\");
        check(payload(full).equals("{\"locations\":[{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[-97.5,30.25]},"
            + "\"properties\":{\"timestamp\":\"2026-09-21T14:13:20.500Z\",\"device_id\":\"my \\\"car\\\" \\\\\",\"horizontal_accuracy\":4.5,"
            + "\"altitude\":150.0,\"speed\":13.25,\"course\":270.0}}]}"), "every field, longitude first: " + payload(full));
        String two = payload(point(START), point(START + 1000));
        check(two.split("\"Feature\"", -1).length == 3 && !two.contains("altitude") && !two.contains("speed") && !two.contains("null"),
            "several points in one request, without what is not known");
    }

    private static void theQueueKeepsItsOrderAndFile() {
        Phone p = new Phone();
        DawarichPoint full = new DawarichPoint(new DawarichFix(30.25, -97.5, START, 4.5, 13.25, 270.0, 150.0), "My car");
        p.queue.add(full);
        p.queue.add(point(START + 1000));
        p.restart();
        p.queue.refresh();
        check(p.queue.getSize() == 2, "the queue survives a restart");
        DawarichQueue.Batch first = p.queue.batch(1);
        check(first.getPoints().equals(List.of(full)), "oldest first, every field kept");
        p.queue.add(point(START + 2000));
        p.queue.remove(first);
        p.restart();
        check(p.queue.batch(10).getPoints().equals(List.of(point(START + 1000), point(START + 2000))), "only what was sent goes");
        p.queue.clear();
        check(p.queue.getSize() == 0 && !p.file.exists() && p.queue.batch(10) == null, "clear deletes the file");
        p.restart();
        check(p.queue.batch(10) == null, "for good");
    }

    private static void theQueuesCaps() {
        Phone p = new Phone();
        p.queue = new DawarichQueue(p.file, p.clock::wall, p.deletion, 3, 7 * DAY);
        p.add(5);
        check(p.queue.getSize() == 3 && p.queue.getDropped() == 2, "never over the cap");
        check(p.queue.batch(1).getPoints().equals(List.of(point(START + 2))), "the oldest are dropped first");
        check(p.lines().split("\n").length == 3, "in the file too");
        check(DawarichQueue.MAX_POINTS == 10_000 && DawarichQueue.MAX_AGE_MILLIS == 7 * DAY, "10,000 points and 7 days");
        p.clock.now += 7 * DAY + 4;
        p.queue.add(point(p.clock.now));
        check(p.queue.getSize() == 2, "a point older than 7 days goes when one is added");
        p.clock.now += 5;
        p.restart();
        p.queue.refresh();
        check(p.queue.getSize() == 1 && p.lines().split("\n").length == 1, "and when the queue is read");

        Phone full = new Phone();
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 10_050; i++) many.append(START + i).append("\t30.25\t-97.5\t\t\t\t\theadlink\n");
        write(full.file, many.toString());
        full.queue.refresh();
        check(full.queue.getSize() == 10_000, "the real cap holds for a file over it");
        full.drain();
        check(full.server.sent.size() == 100 && full.queue.getSize() == 0, "a full queue goes in 100 requests");
    }

    private static void write(File file, String text) {
        try {
            Files.createDirectories(file.getParentFile().toPath());
            Files.writeString(file.toPath(), text);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static void aDamagedFile() {
        Phone p = new Phone();
        p.add(2);
        write(p.file, p.lines() + "garbage\n" + START + "\t95.0\t0.0\t\t\t\t\theadlink\n" + START + "\t30.2");
        p.restart();
        p.queue.refresh();
        check(p.queue.getSize() == 2, "unreadable lines are skipped");
        p.add(1);
        p.restart();
        p.queue.refresh();
        check(p.queue.getSize() == 3, "and one cut short does not spoil the next");
    }

    private static void aFailedWrite() {
        Phone p = new Phone();
        // A file where the directory should be: nothing can be written.
        write(new File(p.file.getParentFile().getParentFile(), "blocked/x"), "");
        File file = new File(p.file.getParentFile().getParentFile(), "blocked/x/queue");
        DawarichQueue queue = new DawarichQueue(file, p.clock::wall, p.deletion);
        queue.add(point(START));
        check(queue.getUnsaved() && queue.getSize() == 1, "a failed write is said, and the point kept in memory");
        check(new File(file.getParent()).delete(), "unblocked");
        queue.add(point(START + 1));
        check(!queue.getUnsaved(), "the next write succeeds");
        DawarichQueue again = new DawarichQueue(file, p.clock::wall, p.deletion);
        again.refresh();
        check(again.getSize() == 2, "and makes good the last");
    }

    private static void aLeftoverRewrite() {
        for (boolean clear : new boolean[] {true, false}) {
            Phone p = new Phone();
            p.add(1);
            File leftover = new File(p.file.getPath() + ".new");
            write(leftover, p.lines());
            if (clear) p.queue.clear(); else p.restart();
            p.queue.refresh();
            check(!leftover.exists() && p.file.exists() != clear, "a rewrite a crash cut short is deleted, clear=" + clear);
        }
    }

    private static void aFailedRead() {
        Phone p = new Phone();
        p.add(2);
        String saved = p.lines();
        // A directory in the file's place cannot be read as one.
        check(p.file.delete() && p.file.mkdir(), "unreadable");
        p.restart();
        p.queue.add(point(START + 5000));
        p.queue.add(point(START + 6000));
        check(p.queue.getUnsaved() && p.queue.getSize() == 2 && p.file.isDirectory(), "nothing is written over a queue that was not read");
        p.drain();
        check(p.server.sent.isEmpty() && p.queue.batch(1) == null, "and nothing newer is sent before it");
        check(p.file.delete(), "readable again");
        write(p.file, saved);
        List<DawarichPoint> all = List.of(point(START), point(START + 1), point(START + 5000), point(START + 6000));
        check(p.queue.batch(10).getPoints().equals(all) && !p.queue.getUnsaved(), "the saved points come back first");
        p.restart();
        check(p.queue.batch(10).getPoints().equals(all), "and all are in the file");
        p.drain();
        check(p.server.sent.size() == 1 && p.server.sent.get(0).body().equals(payload(all.toArray(new DawarichPoint[0]))), "all four go, oldest first");

        Phone c = new Phone();
        check(c.file.mkdirs(), "unreadable from the start");
        c.add(1);
        c.queue.clear();
        check(!c.file.exists() && c.queue.getSize() == 0 && !c.queue.getUnsaved(), "clear deletes a queue that cannot be read");
        c.add(1);
        check(c.lines().split("\n").length == 1, "and the next point is saved");
    }

    /** A directory with something in it cannot be deleted as a file: the rewrite's, so the queue's own stays readable. */
    private static File undeletable(Phone p) {
        File inside = new File(p.file.getPath() + ".new", "inside");
        write(inside, "");
        return inside;
    }

    private static void aFailedDeletion() {
        Phone p = new Phone();
        p.add(3);
        File inside = undeletable(p);
        // As the preferences do when the account is removed, before the queue is touched.
        p.deletion.request();
        p.settings = settings(false, URL, "", 30);
        p.queue.refresh();
        check(p.file.exists() && p.queue.getDeleting() && p.queue.getSize() == 0, "a deletion that fails is still to be done");

        p.restart();
        p.settings = settings(true, "https://other.example.com", "another-key", 30);
        p.uploader.accountSaved();
        p.queue.refresh();
        p.drain();
        check(p.queue.getDeleting() && p.server.sent.isEmpty(), "after a restart too, and no old point goes to the new account");
        p.sampler.onPhone(fix(31.0, START + 9000));
        p.record();
        p.drain();
        check(p.queue.getSize() == 0 && p.queue.getDropped() == 1 && p.server.sent.isEmpty(), "a point that would be deleted too is not taken, and is counted");

        check(inside.delete(), "deletable again");
        p.queue.refresh();
        check(!p.queue.getDeleting() && !p.deletion.stored, "the next call finishes it");
        check(!p.file.exists() && !inside.getParentFile().exists(), "both files are gone");
        p.queue.add(point(START + 10_000));
        p.drain();
        check(p.server.sent.size() == 1 && p.server.sent.get(0).body().equals(payload(point(START + 10_000))), "only the new account's point is sent to it");
        p.queue.add(point(START + 11_000));
        p.restart();
        p.queue.refresh();
        check(p.queue.getSize() == 1, "and a later restart deletes nothing more");

        Phone c = new Phone();
        c.add(2);
        File stuck = undeletable(c);
        c.queue.clear();
        c.restart();
        c.drain();
        check(c.queue.getDeleting() && c.server.sent.isEmpty(), "Clear is remembered the same way");
        check(stuck.delete(), "deletable again");
        c.queue.clear();
        check(!c.queue.getDeleting() && !c.file.exists(), "and can be tapped again");
    }

    private static void aDeletionNotStored() {
        Phone p = new Phone();
        p.add(2);
        p.queue.clear();
        p.add(1);
        p.deletion.stored = true;
        p.deletion.full = true;
        p.restart();
        p.queue.add(point(START + 1000));
        check(!p.file.exists() && p.queue.getDeleting() && p.queue.getSize() == 0, "deleted, but no point is taken while a restart would delete it");
        p.deletion.full = false;
        p.queue.add(point(START + 2000));
        check(!p.queue.getDeleting() && p.lines().split("\n").length == 1, "until that is stored");

        Phone q = new Phone();
        q.add(1);
        undeletable(q);
        q.deletion.full = true;
        q.queue.clear();
        q.deletion.full = false;
        q.queue.refresh();
        q.restart();
        q.drain();
        check(q.queue.getDeleting() && q.server.sent.isEmpty(), "one that could not be stored at first is stored by a later try");
    }

    /** [p]'s uploader, with [change] made just after it has read the settings for a request and before it takes the points. */
    private static DawarichUploader changedWhileChoosing(Phone p, Runnable change) {
        int[] reads = {0};
        return new DawarichUploader(() -> {
            DawarichSettings now = p.settings;
            // The first read is due()'s.
            if (++reads[0] == 2) change.run();
            return now;
        }, p.queue, new DawarichClient(p.server), p.clock, p.saved, status -> kotlin.Unit.INSTANCE);
    }

    private static void changesWhileChoosingPoints() {
        DawarichSettings other = settings(true, "https://other.example.com", "another-key", 30);
        DawarichPoint later = point(START + 5000);

        Phone removed = new Phone();
        removed.add(1);
        changedWhileChoosing(removed, () -> {
            removed.deletion.request();
            removed.settings = other;
        }).drain(() -> true);
        check(removed.server.sent.isEmpty() && !removed.file.exists(), "points of a removed account go nowhere");

        Phone recorded = new Phone();
        recorded.add(1);
        changedWhileChoosing(recorded, () -> {
            recorded.deletion.request();
            recorded.settings = other;
            recorded.queue.add(later);
        }).drain(() -> true);
        check(onlyTo(recorded, other, later), "a point recorded for the new account goes to it, once, and not to the old one");

        Phone replaced = new Phone();
        replaced.add(1);
        changedWhileChoosing(replaced, () -> {
            replaced.settings = other;
            replaced.queue.add(later);
        }).drain(() -> true);
        check(onlyTo(replaced, other, point(START), later), "nor when the address is replaced and the waiting points are kept");

        Phone off = new Phone();
        off.add(2);
        changedWhileChoosing(off, () -> off.settings = settings(false, URL, KEY, 30)).drain(() -> true);
        check(off.server.sent.isEmpty() && off.queue.getSize() == 2, "turned off: nothing is sent, and the points are kept");
    }

    /** Whether [p]'s server was sent [points] in one request with [account], nothing else, and none still waits. */
    private static boolean onlyTo(Phone p, DawarichSettings account, DawarichPoint... points) {
        if (p.server.sent.size() != 1 || p.queue.getSize() != 0) return false;
        Sent s = p.server.sent.get(0);
        return s.url().equals(account.getServerUrl() + "/api/v1/points")
            && s.headers().get("Authorization").equals("Bearer " + account.getApiKey()) && s.body().equals(payload(points));
    }

    private static void whatRemovesAnAccount() {
        check(settings(false, "", KEY, 30).removesAccountOf(on()) && settings(false, URL, "", 30).removesAccountOf(on()), "no address or no key");
        check(!settings(false, URL, KEY, 60).removesAccountOf(on()) && !settings(true, "https://other.example.com", "another", 30).removesAccountOf(on()),
            "turning off or changing them is no removal");
        check(!on().removesAccountOf(new DawarichSettings()), "nor is the first save");
    }

    private static void sending() {
        Phone p = new Phone();
        p.add(250);
        p.drain();
        check(p.server.sent.size() == 3 && p.queue.getSize() == 0, "250 points go in three requests");
        Sent s = p.server.sent.get(0);
        check(s.method().equals("POST") && s.url().equals(URL + "/api/v1/points"), "to the saved server");
        check(s.headers().get("Authorization").equals("Bearer " + KEY) && s.headers().get("Content-Type").equals("application/json"), "headers");
        check(!s.url().contains(KEY) && !s.body().contains(KEY), "the key is only in its header");
        check(p.saved.getLastSentMillis() == START && p.uploader.getCounts().getSent() == 250, "the time and the count are kept");
        p.server.status = 201;
        p.add(1);
        p.drain();
        check(p.queue.getSize() == 0, "any 2xx is an acceptance");
    }

    private static void nothingSentUnlessUsable() {
        Phone p = new Phone();
        p.add(1);
        for (DawarichSettings s : List.of(new DawarichSettings(), settings(false, URL, KEY, 30), settings(true, URL, "", 30), settings(true, "", KEY, 30))) {
            p.settings = s;
            p.drain();
            p.sampler.onPhone(fix(30, START));
            check(!p.record(), "nothing recorded: " + s);
        }
        p.settings = on();
        p.uploader.drain(() -> false);
        check(p.server.sent.isEmpty() && p.queue.getSize() == 1, "nothing sent while off, not set up or not projecting");
    }

    private static void noAnswer() {
        Phone p = new Phone();
        p.add(3);
        p.server.status = 0;
        p.drain();
        p.drain();
        check(p.server.sent.size() == 1 && p.queue.getSize() == 3, "no answer: the points stay, and it waits");
        check(p.saved.getLastError().equals("The server's address could not be found"), "in plain words");
        p.server.status = 503;
        p.wait(15);
        p.drain();
        check(p.server.sent.size() == 2 && p.queue.getSize() == 3, "5xx: tried after the pause, and kept");
        p.wait(15);
        p.drain();
        check(p.server.sent.size() == 2, "the second pause is longer");
        p.restart();
        p.server.status = 200;
        p.add(1);
        p.drain();
        String body = p.server.sent.get(2).body();
        check(p.server.sent.size() == 3 && p.queue.getSize() == 0 && body.split("\"Feature\"", -1).length == 5, "a later drive sends them, once");
        check(body.indexOf("14:13:20Z") < body.indexOf("14:13:20.001Z") && body.indexOf("14:13:20.002Z") < body.indexOf("14:13:50Z"), "in order");
        p.server.during = () -> { throw new SecurityException("no network permission"); };
        p.add(1);
        p.drain();
        check(p.queue.getSize() == 1 && p.saved.getLastError().contains("SecurityException"), "a withheld network permission is a failure too");
    }

    private static void theVerdicts() {
        DawarichClient.Companion c = DawarichClient.Companion;
        for (int s : new int[] {200, 201, 204}) check(c.verdict(s) == DawarichVerdict.SENT, s + " is sent");
        for (int s : new int[] {301, 302, 500, 502, 503}) check(c.verdict(s) == DawarichVerdict.RETRY, s + " is tried again");
        for (int s : new int[] {400, 402, 403, 404, 408, 413, 422, 429}) check(c.verdict(s) == DawarichVerdict.REJECTED, s + " drops the batch");
        check(c.verdict(401) == DawarichVerdict.KEY_REFUSED, "401 is the key");
    }

    private static void aRefusedKey() {
        Phone p = new Phone();
        p.add(2);
        p.server.status = 401;
        p.drain();
        p.clock.now += DAY;
        p.drain();
        p.uploader.driveStarted();
        p.drain();
        p.restart();
        p.drain();
        check(p.server.sent.size() == 1, "a refused key stops uploads, across drives and restarts");
        check(p.saved.getKeyRefused() && p.saved.getLastError().contains("refused the key") && !p.saved.getLastError().contains(KEY), "and is said");
        p.server.status = 200;
        p.uploader.accountSaved();
        p.drain();
        check(p.uploader.getCounts().getSent() == 2 && p.queue.getSize() == 0, "saving the key again resumes, with no point lost");
        check(!p.saved.getKeyRefused() && p.saved.getLastError().isEmpty(), "and clears the error");
    }

    private static void aRefusedBatch() {
        Phone p = new Phone();
        p.add(150);
        p.server.status = 422;
        p.drain();
        check(p.server.sent.size() == 1 && p.queue.getSize() == 50, "a refused batch is dropped, and only it");
        check(p.uploader.getCounts().getRejected() == 100 && p.saved.getLastError().contains("422 and 100 points"), "counted and said");
        p.server.status = 200;
        p.wait(15);
        p.drain();
        check(p.queue.getSize() == 0 && p.uploader.getCounts().getSent() == 50, "what was behind it goes");
        for (int status : new int[] {408, 429}) {
            Phone q = new Phone();
            q.add(101);
            q.server.status = status;
            q.drain();
            check(q.server.sent.size() == 1 && q.queue.getSize() == 1 && q.uploader.getCounts().getRejected() == 100, status + " does the same");
        }
    }

    private static void changesDuringARequest() {
        Phone p = new Phone();
        p.add(2);
        p.server.during = () -> {
            p.queue.clear();
            p.queue.add(point(START + 5000));
        };
        p.uploader.drain(() -> p.server.sent.isEmpty());
        check(p.queue.batch(10).getPoints().equals(List.of(point(START + 5000))), "a point added after a clear is not taken for one sent");

        Phone q = new Phone();
        q.add(1);
        q.server.status = 401;
        q.server.during = () -> q.settings = settings(true, URL, "another-key", 30);
        q.drain();
        check(!q.saved.getKeyRefused(), "a refusal of the old key does not stop the new one");

        Phone off = new Phone();
        off.add(150);
        off.server.during = () -> off.settings = settings(false, URL, KEY, 30);
        off.drain();
        check(off.server.sent.size() == 1 && off.queue.getSize() == 50, "turned off: no further request, and the queue is kept");
    }

    private static void thePause() {
        long last = 0;
        for (int n = 1; n < 100; n++) {
            long pause = DawarichUploader.Companion.pauseMillis(n);
            check(pause >= last && pause <= 300_000, "the pause grows, to a limit");
            last = pause;
        }
        check(DawarichUploader.Companion.pauseMillis(1) == 15_000 && last == 300_000, "from 15 s to 5 minutes");
        Phone p = new Phone();
        p.add(1);
        p.server.status = 500;
        p.drain();
        p.uploader.driveStarted();
        check(p.uploader.due(), "a new drive does not wait out the last one's pause");
    }

    private static void theCheck() {
        Server s = new Server();
        DawarichClient client = new DawarichClient(s);
        check(!client.check(new DawarichSettings()).getOk() && s.sent.isEmpty(), "not set up: nothing is asked");
        s.body = "{\"user\":{\"email\":\"someone@example.com\"}}";
        DawarichCheck works = client.check(settings(false, URL, KEY, 30));
        check(works.getOk() && !works.getMessage().contains("someone"), "it works, before the switch is on, and shows nothing of the account");
        Sent sent = s.sent.get(0);
        check(s.sent.size() == 1 && sent.method().equals("GET") && sent.body() == null && sent.url().equals(URL + "/api/v1/users/me"), "one GET");
        check(sent.headers().get("Authorization").equals("Bearer " + KEY), "with the key in its header");
        for (String other : List.of("<html>Sign in</html>", "", "{}", "[]", "{\"user\":null}", "{\"user\":false}", "{\"user\":true}", "{\"user\":{}}",
                "{\"user\":[]}", "{\"user\":\"someone@example.com\"}", "{\"user\":{\"email\":null}}", "{\"user\":{\"email\":1}}",
                "{\"user\":{\"email\":\"\"}}", "{\"email\":\"someone@example.com\"}", "{\"user\":{\"email\":\"someone@example.com\"")) {
            s.body = other;
            check(!client.check(on()).getOk(), "not a Dawarich account: " + other);
        }
        s.body = "{\"user\":{\"id\":1,\"email\":\"demo@dawarich.app\",\"theme\":\"dark\",\"settings\":{\"maps\":{}}}}";
        check(client.check(on()).getOk(), "one as Dawarich 1.26.1 answers");
        s.status = 401;
        String refused = client.check(on()).getMessage();
        check(refused.contains("server answers") && refused.contains("refused the key") && !refused.contains(KEY), "the key is what failed");
        s.status = 0;
        String gone = client.check(on()).getMessage();
        check(gone.contains("address could not be found") && !gone.contains("example.com"), "the server is what failed");
        s.status = 302;
        check(client.check(on()).getMessage().contains("redirected"), "a redirect is not followed, and is said");
    }

    private static void theInterval() {
        Phone p = new Phone();
        check(!p.record(), "no fix, no point");
        p.sampler.onPhone(fix(30.0, START));
        check(p.record(), "the first fix is recorded at once");
        p.sampler.onPhone(fix(30.1, START + 1000));
        p.wait(29);
        check(!p.record(), "nothing before the interval");
        p.wait(1);
        check(p.record(), "one at it");
        p.wait(300);
        check(!p.record(), "none while the fix is the same");
        p.sampler.onPhone(fix(30.2, p.clock.now));
        check(p.record() && !p.record(), "one as soon as there is a new fix, once");
        p.settings = settings(true, URL, KEY, 5);
        p.wait(5);
        p.sampler.onPhone(fix(30.3, p.clock.now));
        check(p.record(), "a changed interval applies at once");
        check(p.queue.getSize() == 4, "each is in the queue");
    }

    private static VehicleReading car(String fields) {
        Map<String, String> map = new HashMap<>();
        for (String field : fields.split(" ")) map.put(field.split("=")[0], field.split("=")[1]);
        return VehicleReading.Companion.parse(map);
    }

    private static DawarichFix last(Phone p) {
        List<DawarichPoint> points = p.queue.batch(100).getPoints();
        return points.get(points.size() - 1).getFix();
    }

    private static void theSource() {
        Phone p = new Phone();
        p.sampler.onPhone(fix(40.0, START + 1));
        p.sampler.onCar(car("latitude=302500000 longitude=-975000000"));
        p.record();
        check(last(p).getLatitude() == 30.25 && last(p).getLongitude() == -97.5, "the car's fix when it has one");
        p.wait(30);
        p.sampler.onCar(car("latitude=- longitude=- gear=101"));
        p.record();
        check(last(p).getLatitude() == 40.0, "else the phone's");
        Phone none = new Phone();
        none.sampler.onCar(car("latitude=0 longitude=0"));
        check(!none.record(), "an empty car fix is none");
    }

    private static void theCarsFix() {
        Phone p = new Phone();
        String gps = "latitude=302500000 longitude=-975000000 bearing=103553459 gps_speed=13250 accuracy=2421 altitude=11490";
        p.sampler.onCar(car(gps));
        p.record();
        DawarichFix f = last(p);
        check(f.getTimeMillis() == START && f.getSpeedMetresPerSecond() == 13.25, "stamped as it arrived, with its speed");
        check(Math.abs(f.getBearingDegrees() - 103.553459) < 1e-9, "and bearing");
        check(f.getAccuracyMetres() == null && f.getAltitudeMetres() == null, "without the two whose units are not known");
        p.wait(60);
        p.sampler.onCar(car(gps + " car_speed=9000 gear=100"));
        check(!p.record(), "a new speed or gear with the old position is not a new fix");
        p.sampler.onCar(car(gps.replace("302500000", "302500100")));
        check(p.record() && last(p).getTimeMillis() == START + 60_000, "a moved position is");
    }

    /** Real threads, against a server that holds the request: points go on being recorded, and stop() returns. */
    private static void aDrive() throws Exception {
        Phone p = new Phone();
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        CountDownLatch answered = new CountDownLatch(1);
        CountDownLatch secondRecorded = new CountDownLatch(2);
        p.server.during = () -> {
            asked.countDown();
            try {
                answer.await();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            answered.countDown();
        };
        DawarichSettings every = settings(true, URL, KEY, 5);
        DawarichQueue queue = p.queue;
        DawarichSampler sampler = new DawarichSampler(() -> {
            // Asked once a tick that has a new fix: each time, five more seconds have gone by.
            p.clock.now += 5000;
            secondRecorded.countDown();
            return every;
        }, queue, p.clock);
        sampler.onPhone(fix(30.0, START));
        DawarichDrive drive = new DawarichDrive(sampler, p.uploader, queue);
        drive.start();
        check(asked.await(20, TimeUnit.SECONDS), "a drive sends its first point");
        sampler.onPhone(fix(30.1, START + 1));
        check(secondRecorded.await(20, TimeUnit.SECONDS), "and records the next while the server is silent");
        drive.stop();
        answer.countDown();
        check(answered.await(20, TimeUnit.SECONDS), "a request already out is let finish");
        p.uploader.drain(() -> false);
        check(p.server.sent.size() == 1, "and no other is sent after the drive");
        String report = drive.report(true);
        check(report.contains("dawarich_on=true") && report.contains("dawarich_sent=1") && report.contains("dawarich_crashes=0"), report);
        check(!report.contains("30.") && !report.contains("97.5") && !report.contains("example") && !report.contains(KEY)
            && !report.contains("headlink"), "the report holds counts only");
    }

    private static void aSecondDrive() {
        Phone p = new Phone();
        p.sampler.onPhone(fix(30.0, START));
        DawarichDrive first = new DawarichDrive(p.sampler, p.uploader, p.queue);
        check(p.record() && first.report(true).contains("dawarich_recorded=1 "), "a drive counts its own points");
        first.stop();
        DawarichDrive second = new DawarichDrive(p.sampler, p.uploader, p.queue);
        check(second.report(true).contains("dawarich_recorded=0 "), "and not an earlier one's of the same session");
        second.stop();
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("dawarich: " + what);
        passed++;
    }
}
