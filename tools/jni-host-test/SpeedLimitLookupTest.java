// The limit of the road under the vehicle with no route to name it, on a desktop JVM: made
// drives over synthetic maps (SyntheticObf.taggedRoads) through the app's own lookup, one fix
// a second unless a check says otherwise. A motorway beside a frontage road, both carriageways
// of a divided road, streets and service roads, limits by direction, a turn, a road in many
// pieces, a junction, lost and repeated fixes, maps missing, failing and replaced, the cap on
// the tiles kept over 110 km, and the lookup's thread beside a route search that never ends.
// What the dashboard makes of the answer is SpeedLimitTest's.
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import com.jw6ventures.headlink.NearbyRoads;
import com.jw6ventures.headlink.OsmAndRouter;
import com.jw6ventures.headlink.RouteRequest;
import com.jw6ventures.headlink.RoutingException;
import com.jw6ventures.headlink.SpeedLimit;
import com.jw6ventures.headlink.SpeedLimitLookup;
import com.jw6ventures.headlink.SpeedUnit;

public final class SpeedLimitLookupTest {
    private static int passed;
    private static final double LAT = 30.0, LON = -97.0;
    private static final double LAT_M = 1 / 111_194.9, LON_M = LAT_M / Math.cos(Math.toRadians(LAT));

    public static void main(String[] args) throws Exception {
        besideAFrontageRoad();
        theOtherCarriagewayIsNeverChosen();
        streetsCountAndServiceRoadsDoNot();
        theLimitIsForTheWayDriven();
        aTurnChangesTheLimitWithinTwoSeconds();
        aRoadInPiecesNeverBlinks();
        aCrossingRoadNeverShows();
        norDoesItToAVehicleWaitingBesideIt();
        aLostPositionTakesTheLimitAway();
        aPositionSaidAgainIsNoFix();
        onlyTheNewestFixWaits();
        aMapThatFailsCostsOnlyTheLimit();
        aReplacedMapIsReadAfresh();
        theTilesKeptAreCapped();
        aSearchDoesNotHoldItUp();
        System.out.println("jni-host-test: ok " + passed + " speed limit lookup checks");
    }

    // --- the roads ---------------------------------------------------------------------

    /** The point [north] and [east] metres from the origin. */
    private static double[] at(double north, double east) {
        return new double[] {LAT + north * LAT_M, LON + east * LON_M};
    }

    private static SyntheticObf.TaggedRoad road(double[] from, double[] to, String... tags) {
        return new SyntheticObf.TaggedRoad(new double[][] {from, to}, tags);
    }

    private static void besideAFrontageRoad() throws Exception {
        for (String frontage : new String[] {"45 mph", "none"}) {
            String[] tags = {"highway", "secondary", "oneway", "yes", "maxspeed", frontage};
            SpeedLimit beside = frontage.equals("none") ? null : mph(45);
            Supplier<Drive> pair = () -> new Drive(
                road(at(0, 0), at(4000, 0), "highway", "motorway", "oneway", "yes", "maxspeed", "70 mph"),
                road(at(0, 20), at(4000, 20), tags));
            try (Drive d = pair.get()) {
                shownFrom(d, 0, 0, mph(70), "along the motorway");
                // Up to 7 m either side of the centreline, as fixes stray.
                double[] stray = {3, -5, 7, 7, -2, 6, 0, -7, 7, 1};
                for (int i = 0; i < 40; i++) {
                    check(mph(70).equals(d.fix(400 + 30 * i, stray[i % stray.length])), "the motorway's throughout, fix " + i);
                }
                check(d.fix(1630, 10) == null, "midway, the motorway's goes");
                for (int i = 0; i < 10; i++) check(d.fix(1660 + 30 * i, 10) == null, "midway, nothing");
            }
            try (Drive d = pair.get()) {
                for (int i = 0; i < 20; i++) check(d.fix(30 * i, 10) == null, "midway from the start, nothing");
            }
            try (Drive d = pair.get()) {
                shownFrom(d, 0, 0, mph(70), "before moving over");
                SpeedLimit now = null;
                for (int east = 1; east <= 20; east++) {
                    now = d.fix(400 + 25 * east, east);
                    check(east <= 10 || !mph(70).equals(now), "nearer the frontage road the motorway's is gone");
                }
                for (int i = 0; i < 3; i++) now = d.fix(1000 + 25 * i, 20);
                check(Objects.equals(beside, now), "then the frontage road's own: " + now);
            }
        }
        try (Drive d = new Drive(
            road(at(0, 0), at(4000, 0), "highway", "motorway", "oneway", "yes", "maxspeed", "70 mph"),
            road(at(0, 20), at(4000, 20), "highway", "secondary", "oneway", "yes", "maxspeed", "70 mph"))) {
            shownFrom(d, 0, 10, mph(70), "midway between equal limits");
            for (int east = 0; east <= 20; east++) check(mph(70).equals(d.fix(400 + 25 * east, east)), "equal limits show anywhere between");
        }
    }

    private static void theOtherCarriagewayIsNeverChosen() throws Exception {
        for (double east : new double[] {0, 6, 12}) {
            try (Drive d = new Drive(
                road(at(0, 0), at(3000, 0), "highway", "trunk", "oneway", "yes", "maxspeed", "60 mph"),
                road(at(3000, 12), at(0, 12), "highway", "trunk", "oneway", "yes", "maxspeed", "50 mph"))) {
                shownFrom(d, 0, east, mph(60), "north, " + east + " m towards the other carriageway");
                for (int i = 0; i < 20; i++) check(mph(60).equals(d.fix(400 + 25 * i, east)), "still its own");
            }
        }
    }

    private static void streetsCountAndServiceRoadsDoNot() throws Exception {
        try (Drive d = new Drive(road(at(0, 0), at(1000, 0), "highway", "residential", "maxspeed", "30 mph"))) {
            shownFrom(d, 0, 2, mph(30), "a street");
        }
        try (Drive d = new Drive(road(at(0, 0), at(1000, 0), "highway", "service", "maxspeed", "10 mph"))) {
            for (int i = 0; i < 20; i++) check(d.fix(10 * i, 0) == null, "a service road shows nothing");
        }
        try (Drive d = new Drive(
            road(at(0, 0), at(1000, 0), "highway", "residential", "maxspeed", "30 mph"),
            road(at(0, 8), at(1000, 8), "highway", "service", "maxspeed", "10 mph"))) {
            shownFrom(d, 0, 6, mph(30), "a street, its service road nearer");
        }
        try (Drive d = new Drive(road(at(0, 0), at(1000, 0), "highway", "residential", "maxspeed", "30 mph"))) {
            for (int i = 0; i < 20; i++) check(d.fix(10 * i, 35) == null, "35 m from a road is not on it");
        }
        try (Drive d = new Drive(road(at(0, 0), at(1000, 0), "highway", "footway", "maxspeed", "30 mph"))) {
            for (int i = 0; i < 20; i++) check(d.fix(10 * i, 0) == null, "nor is a way no car may drive a road");
        }
    }

    private static void theLimitIsForTheWayDriven() throws Exception {
        String[] tags = {"highway", "primary", "maxspeed:forward", "50 mph", "maxspeed:backward", "40 mph"};
        try (Drive d = new Drive(road(at(0, 0), at(2000, 0), tags))) {
            check(d.fix(0, 0) == null && d.fix(10, 0) == null, "nothing before it is known which way the vehicle goes");
            shownFrom(d, 20, 0, mph(50), "the way the road is stored");
        }
        try (Drive d = new Drive(road(at(0, 0), at(2000, 0), tags))) {
            SpeedLimit now = null;
            for (int i = 0; i < 6; i++) now = d.fix(1500 - 20 * i, 0);
            check(mph(40).equals(now), "and against it: " + now);
        }
    }

    // --- changing road -------------------------------------------------------------------

    /** North on a 45 road that goes on past the junction, then east on a 30 road, at speeds a car turns at and drives off at. */
    private static void aTurnChangesTheLimitWithinTwoSeconds() throws Exception {
        for (double speed : new double[] {6, 8, 10, 13}) {
            for (double phase = 0; phase < 1; phase += 0.1) {
                try (Drive d = new Drive(
                    road(at(0, 0), at(1000, 0), "highway", "secondary", "maxspeed", "45 mph"),
                    road(at(1000, 0), at(2000, 0), "highway", "secondary", "maxspeed", "45 mph"),
                    road(at(1000, 0), at(1000, 1000), "highway", "residential", "maxspeed", "30 mph"))) {
                    String what = speed + " m/s, " + String.format("%.1f", phase) + " in: ";
                    double along = 1000 - speed * (20 + phase);
                    for (; along <= 1000; along += speed) d.fix(along, 0);
                    check(mph(45).equals(d.shown()), what + "45 up to the turn");
                    int seconds = 0;
                    SpeedLimit now = d.fix(1000, along - 1000);
                    while (!mph(30).equals(now) && seconds < 10) {
                        check(now == null || mph(45).equals(now), what + "nothing else between");
                        seconds++;
                        along += speed;
                        now = d.fix(1000, along - 1000);
                    }
                    check(seconds <= 2, what + "30 is shown " + seconds + " s after the first fix on the new road");
                }
            }
        }
    }

    private static void aRoadInPiecesNeverBlinks() throws Exception {
        SyntheticObf.TaggedRoad[] pieces = new SyntheticObf.TaggedRoad[60];
        for (int i = 0; i < pieces.length; i++) {
            // Every other piece stored the other way round, and one end joined to the next.
            double[] south = at(50 * i, 0), north = at(50 * (i + 1), 0);
            pieces[i] = i % 2 == 0 ? road(south, north, "highway", "primary", "maxspeed", "55 mph")
                : road(north, south, "highway", "primary", "maxspeed", "55 mph");
        }
        try (Drive d = new Drive(pieces)) {
            shownFrom(d, 0, 0, mph(55), "a road in pieces");
            for (int i = 0; i < 120; i++) check(mph(55).equals(d.fix(400 + 17 * i, i % 3)), "no blink at " + (400 + 17 * i) + " m");
        }
    }

    private static void aCrossingRoadNeverShows() throws Exception {
        for (double speed : new double[] {3, 9, 17}) {
            try (Drive d = new Drive(
                road(at(0, 0), at(500, 0), "highway", "primary", "maxspeed", "45 mph"),
                road(at(500, 0), at(1000, 0), "highway", "primary", "maxspeed", "45 mph"),
                road(at(500, -500), at(500, 0), "highway", "residential", "maxspeed", "25 mph"),
                road(at(500, 0), at(500, 500), "highway", "residential", "maxspeed", "25 mph"))) {
                shownFrom(d, 200, 0, mph(45), "before the junction");
                for (double north = 400; north < 600; north += speed) {
                    check(mph(45).equals(d.fix(north, 1)), "straight on at " + speed + " m/s, " + north + " m");
                }
            }
        }
    }

    /** Stopped 6 m short of a junction for ten minutes, its fixes wandering some 3 m each way as a parked receiver's do. */
    private static void norDoesItToAVehicleWaitingBesideIt() throws Exception {
        java.util.Random random = new java.util.Random(54);
        for (int stop = 0; stop < 10; stop++) {
            try (Drive d = new Drive(
                road(at(0, 0), at(1000, 0), "highway", "primary", "maxspeed", "45 mph"),
                road(at(500, -500), at(500, 500), "highway", "residential", "maxspeed", "25 mph"))) {
                for (double north = 300; north < 494; north += 10) d.fix(north, 0);
                double memory = Math.exp(-1 / 20.0), fresh = 3 * Math.sqrt(1 - memory * memory), north = 0, east = 0;
                for (int s = 0; s < 600; s++) {
                    north = memory * north + fresh * random.nextGaussian();
                    east = memory * east + fresh * random.nextGaussian();
                    check(mph(45).equals(d.fix(494 + north, east)), "stop " + stop + ", waiting " + s + " s: " + d.shown());
                }
            }
        }
    }

    // --- losing the position -----------------------------------------------------------------

    private static Drive street() {
        return new Drive(road(at(0, 0), at(5000, 0), "highway", "secondary", "maxspeed", "45 mph"));
    }

    private static void aLostPositionTakesTheLimitAway() throws Exception {
        try (Drive d = street()) {
            shownFrom(d, 0, 0, mph(45), "before");
            d.fix(400, 0);
            for (int s = 1; s <= 8; s++) {
                d.now += 1000;
                check(mph(45).equals(d.shown()), s + " s without a fix");
            }
            check(mph(45).equals(d.fix(600, 0)), "a fix on the same road after 9 s: it never went");
            d.now += 9_999;
            check(mph(45).equals(d.shown()), "still there just short of 10 s");
            d.now += 1;
            check(d.shown() == null, "gone by 10 s");
            check(d.fix(1000, 0) == null, "one fix after a gap is not enough");
            shownFrom(d, 1020, 0, mph(45), "and it comes back once sure");
        }
        // Lost going north, found again going east, where the road north still lies within reach.
        try (Drive d = new Drive(
            road(at(0, 0), at(1000, 0), "highway", "secondary", "maxspeed", "45 mph"),
            road(at(1000, 0), at(1000, 1000), "highway", "residential", "maxspeed", "30 mph"))) {
            shownFrom(d, 700, 0, mph(45), "before");
            d.now += 15_000;
            for (int i = 0; i < 6; i++) check(!mph(45).equals(d.fix(1000, 5 + 20 * i)), "the way it went before the gap is forgotten");
            check(mph(30).equals(d.shown()), "and the road it is on now is found: " + d.shown());
        }
    }

    /** The car's events carry its last position with every change of speed: in a tunnel, no position is arriving. */
    private static void aPositionSaidAgainIsNoFix() throws Exception {
        try (Drive d = street()) {
            shownFrom(d, 0, 0, mph(45), "before");
            d.fix(400, 0);
            String before = d.lookup.report();
            for (int s = 0; s < 9; s++) check(mph(45).equals(d.fix(400, 0)), "the same position, " + (s + 1) + " s");
            check(d.fix(400, 0) == null, "gone by 10 s though the position is still being said");
            check(d.lookup.report().equals(before), "and nothing was looked up for it");
        }
    }

    private static void onlyTheNewestFixWaits() throws Exception {
        Drive d = street();
        shownFrom(d, 0, 0, mph(45), "before");
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        d.executor.run = queue::add;
        d.fix(400, 0);
        d.fix(420, 0);
        d.fix(440, 0);
        check(queue.size() == 1, "three fixes while busy, one waiting: " + queue.size());
        int lookups = d.count("limit_lookups");
        queue.remove().run();
        check(d.count("limit_lookups") == lookups + 1, "the newest looked up once");
        d.now += 9_500;
        check(mph(45).equals(d.shown()), "the answer is the newest fix's, not the first's");
        d.executor.run = Runnable::run;
        d.close();
        check(d.shown() == null, "nothing after it is stopped");
        d.fix(460, 0);
        check(d.count("limit_lookups") == lookups + 1, "and no more lookups");
    }

    // --- the maps -----------------------------------------------------------------------------

    /** A file whose reads can be made to fail, and that says when it is closed. */
    private static final class Flaky extends RandomAccessFile {
        final AtomicBoolean failing;
        final AtomicInteger open;

        Flaky(File file, AtomicBoolean failing, AtomicInteger open) throws IOException {
            super(file, "r");
            this.failing = failing;
            this.open = open;
            open.incrementAndGet();
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (failing.get()) throw new IOException("unreadable");
            return super.read(b, off, len);
        }

        @Override public void close() throws IOException {
            open.decrementAndGet();
            super.close();
        }
    }

    private static void aMapThatFailsCostsOnlyTheLimit() throws Exception {
        try (Drive d = new Drive(List.of())) {
            for (int i = 0; i < 5; i++) check(d.fix(25 * i, 0) == null, "no map, no limit");
            check(d.count("limit_lookup_failures") == 0, "and no failure");
        }
        try (Drive d = street()) {
            for (int i = 0; i < 5; i++) check(d.fix(-9000 + 25 * i, 0) == null, "off the map, no limit");
        }
        Path file = Files.createTempFile("limit-flaky", ".obf");
        try {
            Files.write(file, SyntheticObf.taggedRoads(road(at(0, 0), at(5000, 0), "highway", "secondary", "maxspeed", "45 mph")));
            AtomicBoolean failing = new AtomicBoolean();
            AtomicInteger open = new AtomicInteger();
            Drive d = new Drive(List.of(new OsmAndRouter.MapFile("flaky", "flaky.obf", file.toString(), () -> {
                try {
                    return new Flaky(file.toFile(), failing, open);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            })));
            shownFrom(d, 0, 0, mph(45), "while it reads");
            failing.set(true);
            for (int i = 0; i < 4; i++) check(d.fix(1500 + 25 * i, 0) == null, "a tile that will not read: no limit");
            check(d.count("limit_lookup_failures") >= 1, "counted: " + d.lookup.report());
            failing.set(false);
            shownFrom(d, 1700, 0, mph(45), "the next fixes read it again");
            check(open.get() == 1, "one handle held: " + open.get());
            d.close();
            check(open.get() == 0, "none once stopped");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void aReplacedMapIsReadAfresh() throws Exception {
        Path file = Files.createTempFile("limit-replaced", ".obf");
        try {
            Files.write(file, SyntheticObf.taggedRoads(road(at(0, 0), at(5000, 0), "highway", "secondary", "maxspeed", "45 mph")));
            List<OsmAndRouter.MapFile> maps = new ArrayList<>(List.of(OsmAndRouter.MapFile.of(file.toFile())));
            try (Drive d = new Drive(maps)) {
                shownFrom(d, 0, 0, mph(45), "the first map");
                // A new file in the old one's place, as OsmAnd's update leaves it: the old handle reads the old bytes.
                Path next = Files.createTempFile("limit-next", ".obf");
                Files.write(next, SyntheticObf.taggedRoads(road(at(0, 0), at(5000, 0), "highway", "secondary", "maxspeed", "100")));
                Files.move(next, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                maps.set(0, OsmAndRouter.MapFile.of(file.toFile()));
                check(!mph(45).equals(d.fix(300, 0)), "the old map's limit goes, in the same tile");
                shownFrom(d, 320, 0, new SpeedLimit(100, SpeedUnit.KMH), "the new map's");
                maps.clear();
                check(d.fix(600, 0) == null, "and none with the map taken away");
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void theTilesKeptAreCapped() throws Exception {
        double[][] line = new double[1101][];
        for (int i = 0; i < line.length; i++) line[i] = at(100 * i, 0);
        try (Drive d = new Drive(new SyntheticObf.TaggedRoad(line, "highway", "motorway", "maxspeed", "70 mph"))) {
            int most = 0, shown = 0, fixes = 0;
            for (double i = 0; i < 1100; i += 0.25) {
                if (d.fix(100 * i, 0) != null) shown++;
                most = Math.max(most, d.roads.getTilesKept());
                fixes++;
            }
            check(most == NearbyRoads.BLOCK_TILES, "110 km, at most nine tiles kept: " + most);
            check(shown >= fixes - 3, "the limit shown all the way: " + shown + " of " + fixes);
            check(d.roads.getTilesRead() < fixes / 4, "tiles are read on entering one: " + d.roads.getTilesRead());
        }
    }

    // --- its thread ------------------------------------------------------------------------------

    private static void aSearchDoesNotHoldItUp() throws Exception {
        Path file = Files.createTempFile("limit-thread", ".obf");
        ExecutorService lookups = Executors.newSingleThreadExecutor(r -> new Thread(r, "limit"));
        CountDownLatch searching = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            Files.write(file, SyntheticObf.taggedRoads(
                road(at(0, 0), at(1000, 0), "highway", "secondary", "maxspeed", "45 mph"),
                road(at(1000, 0), at(5000, 0), "highway", "secondary", "maxspeed", "30 mph")));
            List<OsmAndRouter.MapFile> maps = List.of(OsmAndRouter.MapFile.of(file.toFile()));
            OsmAndRouter router = new OsmAndRouter(() -> maps);
            Thread search = new Thread(() -> {
                try {
                    router.compute(new RouteRequest(at(100, 0)[0], LON, at(4000, 0)[0], LON), 60_000, handle -> {
                        searching.countDown();
                        try {
                            release.await();
                        } catch (InterruptedException e) {
                            throw new IllegalStateException(e);
                        }
                        return kotlin.Unit.INSTANCE;
                    });
                } catch (RoutingException e) {
                    throw new IllegalStateException(e);
                }
            }, "routing");
            search.start();
            check(searching.await(30, TimeUnit.SECONDS), "a search is under way");
            java.util.concurrent.atomic.AtomicReference<Thread> asked = new java.util.concurrent.atomic.AtomicReference<>();
            SpeedLimitLookup lookup = new SpeedLimitLookup(new NearbyRoads(() -> {
                asked.set(Thread.currentThread());
                return maps;
            }), lookups, () -> System.nanoTime() / 1_000_000 * 100);    // a hundred times life, so nothing here waits long
            check(mph(45).equals(until(lookup, mph(45), 500)), "the limit is found while the search holds its thread");
            check(mph(30).equals(until(lookup, mph(30), 2000)), "and changes");
            check(asked.get().getName().equals("limit") && search.isAlive(), "on the lookup's own thread");
            lookup.stop();
            check(lookups.awaitTermination(10, TimeUnit.SECONDS), "and its thread ends when it is stopped");
            release.countDown();
            search.join(60_000);
            check(!search.isAlive(), "the search finishes");
            router.close();
        } finally {
            release.countDown();
            lookups.shutdownNow();
            Files.deleteIfExists(file);
        }
    }

    /** Drives north from [from] until [limit] is shown, or for 200 fixes. */
    private static SpeedLimit until(SpeedLimitLookup lookup, SpeedLimit limit, double from) throws Exception {
        for (int i = 0; i < 200 && !limit.equals(lookup.limit()); i++) {
            double[] p = at(from + 5 * i, 0);
            lookup.onFix(p[0], p[1]);
            Thread.sleep(10);
        }
        return lookup.limit();
    }

    // --- the drive ---------------------------------------------------------------------------------

    /** Runs what it is given at once, or hands it to [run] when a check wants to hold it. */
    private static final class Inline extends AbstractExecutorService {
        java.util.function.Consumer<Runnable> run = Runnable::run;
        private boolean down;

        @Override public void execute(Runnable r) { run.accept(r); }
        @Override public void shutdown() { down = true; }
        @Override public List<Runnable> shutdownNow() { down = true; return List.of(); }
        @Override public boolean isShutdown() { return down; }
        @Override public boolean isTerminated() { return down; }
        @Override public boolean awaitTermination(long t, TimeUnit u) { return down; }
    }

    /** A drive over a map: fixes a second apart, each answered before the next. */
    private static final class Drive implements AutoCloseable {
        private final Path file;
        final Inline executor = new Inline();
        final NearbyRoads roads;
        final SpeedLimitLookup lookup;
        long now = 1_000_000;

        Drive(SyntheticObf.TaggedRoad... roads) {
            try {
                file = Files.createTempFile("limit-roads", ".obf");
                Files.write(file, SyntheticObf.taggedRoads(roads));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            this.roads = new NearbyRoads(() -> List.of(OsmAndRouter.MapFile.of(file.toFile())));
            lookup = new SpeedLimitLookup(this.roads, executor, () -> now);
        }

        Drive(List<OsmAndRouter.MapFile> maps) {
            file = null;
            roads = new NearbyRoads(() -> maps);
            lookup = new SpeedLimitLookup(roads, executor, () -> now);
        }

        /** A second later, the vehicle [north] and [east] metres from the origin: what is shown then. */
        SpeedLimit fix(double north, double east) {
            now += 1000;
            double[] p = at(north, east);
            lookup.onFix(p[0], p[1]);
            return shown();
        }

        SpeedLimit shown() { return lookup.limit(); }

        int count(String key) {
            for (String pair : lookup.report().split("\\s+")) if (pair.startsWith(key + "=")) return Integer.parseInt(pair.substring(key.length() + 1));
            throw new AssertionError("no " + key);
        }

        @Override public void close() throws IOException {
            lookup.stop();
            if (file != null) Files.deleteIfExists(file);
        }
    }

    /** Five fixes north from ([north], [east]), 20 m apart: by the last, [limit] is shown. */
    private static void shownFrom(Drive d, double north, double east, SpeedLimit limit, String what) {
        SpeedLimit now = null;
        for (int i = 0; i < 5; i++) now = d.fix(north + 20 * i, east);
        check(limit.equals(now), what + ": " + now + ", expected " + limit);
    }

    private static SpeedLimit mph(int value) { return new SpeedLimit(value, SpeedUnit.MPH); }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        passed++;
    }
}
