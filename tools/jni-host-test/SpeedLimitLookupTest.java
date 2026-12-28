// The limit of the road under the vehicle with no route to name it, on a desktop JVM: made
// drives over synthetic maps (SyntheticObf.taggedRoads) through the app's own lookup, one fix
// a second unless a check says otherwise, and the truck's five where the rate matters. A
// motorway beside a frontage road, both carriageways of a divided road, streets and service
// roads, limits by direction, a turn, a crawl round one, a road in many pieces, a junction,
// queues over it and stops beside it, a red light, lost and repeated fixes, maps missing, failing and
// replaced, the cap on the tiles kept over 110 km, and the lookup's thread beside a route
// search that never ends.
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
import java.util.Random;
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
import com.jw6ventures.headlink.RoadLimits;
import com.jw6ventures.headlink.RouteRequest;
import com.jw6ventures.headlink.RoutingException;
import com.jw6ventures.headlink.SpeedLimit;
import com.jw6ventures.headlink.SpeedLimitLookup;
import com.jw6ventures.headlink.SpeedUnit;

public final class SpeedLimitLookupTest {
    private static int passed;
    /** Milliseconds between fixes: a phone's, and the truck's as it was measured. */
    private static final int[] FIX_MS = {1000, 200};
    private static final double LAT = 30.0, LON = -97.0;
    private static final double LAT_M = 1 / 111_194.9, LON_M = LAT_M / Math.cos(Math.toRadians(LAT));

    public static void main(String[] args) throws Exception {
        besideAFrontageRoad();
        aRoadOutOfReachStillCounts();
        theOtherCarriagewayIsNeverChosen();
        streetsCountAndServiceRoadsDoNot();
        theLimitIsForTheWayDriven();
        aTurnChangesTheLimitWithinTwoSeconds();
        aSlowerKindOfTurnKeepsToTheTimeAgreed();
        aCrawlRoundATurnChangesItToo();
        norDoesTheOldLimitComeBackWithNoise();
        aRoadInPiecesNeverBlinks();
        aCrossingRoadNeverShows();
        norDoesItOffTheMappedLine();
        norDoesItToASlowVehicleDrivingOver();
        norDoesItToAVehicleCrawlingOverIt();
        norDoesItToAVehicleWaitingBesideIt();
        norWhenItsSpeedLagsAsItBrakes();
        norToAVehicleThatHasNotDrivenYet();
        aLostPositionTakesTheLimitAway();
        aPositionSaidAgainIsNoFix();
        aStoppedVehicleKeepsItsLimit();
        butNotOnceItsPositionIsLost();
        aSpeedThatCameWithThePositionKeepsNothing();
        standingDoesNotStartTheTenSecondsAgain();
        aSpeedStuckAtNothingIsNotBelieved();
        aTurnInAQueueThatSendsNothingWhileItStands();
        onlyTheNewestFixWaits();
        aMapThatFailsCostsOnlyTheLimit();
        aReplacedMapIsReadAfresh();
        theTilesKeptAreCapped();
        aSearchDoesNotHoldItUp();
        switchedOffAndOnOnlyOneRuns();
        switchedDuringAReadOnlyOneReads();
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

    /** 60 m apart, the vehicle midway: the farther road is out of reach, but no less likely to be the one it is on. */
    private static void aRoadOutOfReachStillCounts() throws Exception {
        for (double east : new double[] {26, 29, 31, 34}) {
            try (Drive d = apart()) {
                for (int i = 0; i < 10; i++) check(d.fix(25 * i, east) == null, east + " m across, nothing");
            }
        }
        try (Drive d = apart()) {
            shownFrom(d, 0, 24, mph(70), "clearly nearer the motorway");
            check(d.fix(200, 29) == null, "and gone near the middle");
        }
        try (Drive d = apart()) {
            shownFrom(d, 0, 36, mph(45), "clearly nearer the frontage road");
        }
    }

    private static Drive apart() {
        return new Drive(
            road(at(0, 0), at(4000, 0), "highway", "motorway", "oneway", "yes", "maxspeed", "70 mph"),
            road(at(0, 60), at(4000, 60), "highway", "secondary", "oneway", "yes", "maxspeed", "45 mph"));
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

    private static SyntheticObf.TaggedRoad[] turnFrom45To30() {
        return new SyntheticObf.TaggedRoad[] {
            road(at(0, 0), at(1000, 0), "highway", "secondary", "maxspeed", "45 mph"),
            road(at(1000, 0), at(2000, 0), "highway", "secondary", "maxspeed", "45 mph"),
            road(at(1000, 0), at(1000, 1000), "highway", "residential", "maxspeed", "30 mph")};
    }

    /**
     * North on a 45 road that goes on past the junction, then east on a 30 road, from 8 mph up,
     * the corner falling anywhere between two fixes, the turn made at a steady speed, slowed down
     * for from 10 m/s, or sped up out of.
     */
    private static void aTurnChangesTheLimitWithinTwoSeconds() throws Exception {
        for (int every : FIX_MS) {
            for (double speed : new double[] {3.6, 4, 4.5, 5, 5.5, 6, 7, 8, 10, 13}) {
                for (int phase = 0; phase < 20; phase++) {
                    turnWithinTwoSeconds(every, speed, phase / 20.0, false, 0);
                    if (speed < 10) turnWithinTwoSeconds(every, speed, phase / 20.0, true, 0);
                    for (double pull = 0.5; pull <= 2.5; pull += 0.5) turnWithinTwoSeconds(every, speed, phase / 20.0, false, pull);
                }
            }
        }
    }

    /** One such turn, the last fix before the corner [phase] of a step short of it, speeding up from it by [pull] m/s a second. */
    private static void turnWithinTwoSeconds(int every, double speed, double phase, boolean slowing, double pull) throws Exception {
        String what = speed + " m/s" + (slowing ? ", slowing to it" : "") + (pull > 0 ? ", speeding up by " + pull : "") + ", a fix every " + every + " ms, " + phase + " of a step short: ";
        double seconds = every / 1000.0, step = speed * seconds;
        // Worked out backwards from the corner: how far north each fix is, and the speed there.
        ArrayDeque<double[]> before = new ArrayDeque<>();
        double north = 1000 - phase * step, at = speed;
        while (north > 850) {
            before.addFirst(new double[] {north, at});
            if (slowing) at = Math.min(10, at + 3 * seconds);
            north -= at * seconds;
        }
        try (Drive d = new Drive(turnFrom45To30())) {
            d.every = every;
            for (double[] fix : before) {
                d.speed = fix[1];
                d.fix(fix[0], 0);
            }
            check(mph(45).equals(d.shown()), what + "45 up to the turn");
            double pace = speed + pull * seconds;
            d.speed = pace;
            int ms = 0;
            double east = (1 - phase) * step;
            SpeedLimit now = d.fix(1000, east);
            while (!mph(30).equals(now) && ms < 10_000) {
                check(now == null || mph(45).equals(now), what + "nothing else between");
                ms += every;
                east += pace * seconds;
                pace += pull * seconds;
                d.speed = pace;
                now = d.fix(1000, east);
            }
            // Two seconds is asked for at one fix a second. At five, a few slow turns take one fix more.
            check(ms <= (every < 1000 && speed < 6 ? 2000 + every : 2000), what + "30 is shown " + ms + " ms after the first fix on the new road");
        }
    }

    /**
     * The turns from 8 mph up that may take longer than two seconds (James, 26 December 2026),
     * each within the time agreed: gentle ones, those braked past the corner and those made just
     * after standing. The truck's five fixes a second may take a little longer for any.
     */
    private static void aSlowerKindOfTurnKeepsToTheTimeAgreed() throws Exception {
        for (int every : FIX_MS) {
            boolean phone = every == 1000;
            for (double speed : new double[] {3.6, 4, 4.5, 5, 5.5, 6, 7, 8, 10, 13}) {
                for (int phase = 0; phase < 20; phase++) {
                    for (double degrees : new double[] {75, 80, 100, 120, 130}) shownAfter(every, degrees, braking(every, speed, phase / 20.0, 0), phone ? 2000 : 2800);
                    for (double degrees : new double[] {60, 65, 70}) shownAfter(every, degrees, braking(every, speed, phase / 20.0, 0), 3000);
                    for (double degrees : new double[] {45, 50, 55}) shownAfter(every, degrees, braking(every, speed, phase / 20.0, 0), 5000);
                    for (double brake : new double[] {1.5, 2, 3, 4}) shownAfter(every, 90, braking(every, speed, phase / 20.0, brake), phone ? 3000 : 2600);
                }
            }
            for (double before = 2; before <= 12; before++) {
                for (double pull = 1; pull <= 3; pull += 0.5) {
                    if (Math.sqrt(2 * pull * before) < 3.6) continue;
                    for (int phase = 0; phase < 10; phase++) shownAfter(every, 90, pullingAway(every, before, pull, phase / 10.0), phone ? 3000 : 2600);
                }
            }
        }
    }

    /** Fixes, each the metres past the corner and the speed, of a vehicle at [speed] at the corner, braking by [brake] m/s a second down to 8 mph. */
    private static List<double[]> braking(int every, double speed, double phase, double brake) {
        double seconds = every / 1000.0, pace = speed;
        ArrayDeque<double[]> fixes = new ArrayDeque<>();
        for (double on = -phase * speed * seconds; on > -150; on -= pace * seconds) {
            fixes.addFirst(new double[] {on, pace});
            pace = Math.min(13, pace + brake * seconds);
        }
        pace = speed;
        for (double on = (1 - phase) * speed * seconds; on < 150; on += pace * seconds) {
            pace = Math.max(3.6, pace - brake * seconds);
            fixes.addLast(new double[] {on, pace});
        }
        return new ArrayList<>(fixes);
    }

    /** The same of one that stands [before] metres short of the corner, then pulls away by [pull] m/s a second. */
    private static List<double[]> pullingAway(int every, double before, double pull, double phase) {
        List<double[]> fixes = new ArrayList<>();
        for (double on = -150; on < -before; on += 10.0 * every / 1000) fixes.add(new double[] {on, 10});
        // Standing, its fixes stray a little, or they would be no new positions.
        for (int i = 0; i < 5; i++) fixes.add(new double[] {-before + 0.01 * (i % 2), 0});
        for (int i = 1; fixes.get(fixes.size() - 1)[0] < 150; i++) {
            double t = (i - phase) * every / 1000;
            fixes.add(new double[] {-before + pull * t * t / 2, pull * t});
        }
        return fixes;
    }

    /** Along [fixes] from the 45 road onto a 30 road that leaves it at [degrees]: the 30 shows no later than [atMost] ms after the first past the corner, and nothing but the 45 before. */
    private static void shownAfter(int every, double degrees, List<double[]> fixes, int atMost) throws Exception {
        double north = Math.cos(Math.toRadians(degrees)), east = Math.sin(Math.toRadians(degrees));
        try (Drive d = new Drive(
            road(at(0, 0), at(1000, 0), "highway", "secondary", "maxspeed", "45 mph"),
            road(at(1000, 0), at(2000, 0), "highway", "secondary", "maxspeed", "45 mph"),
            road(at(1000, 0), at(1000 + 1000 * north, 1000 * east), "highway", "residential", "maxspeed", "30 mph"))) {
            d.every = every;
            int ms = -every;
            for (double[] fix : fixes) {
                double on = fix[0];
                d.speed = fix[1];
                SpeedLimit now = on <= 0 ? d.fix(1000 + on, 0) : d.fix(1000 + on * north, on * east);
                if (on <= 0) continue;
                ms += every;
                String what = degrees + "\u00b0, " + fix[1] + " m/s " + on + " m on, a fix every " + every + " ms, " + ms + " ms after the first: ";
                if (mph(30).equals(now)) {
                    check(ms <= atMost, what + "30 is shown, later than " + atMost);
                    return;
                }
                check(now == null || mph(45).equals(now), what + "nothing else between");
            }
            check(false, degrees + "\u00b0, a fix every " + every + " ms: 30 is never shown");
        }
    }

    /**
     * Straight on over a junction at the speeds where a second of driving can say that the
     * vehicle turned, its fixes wandering 3 m: the crossing road's limit is not taken for its
     * own, and its own hardly ever goes.
     */
    private static void norDoesItToASlowVehicleDrivingOver() throws Exception {
        Random random = new Random(543);
        for (int every : FIX_MS) {
            for (double speed : new double[] {3.6, 4, 5}) {
                int fixes = 0, gone = 0, wrong = 0;
                try (Drive d = new Drive(
                    road(at(0, 0), at(1000, 0), "highway", "primary", "maxspeed", "45 mph"),
                    road(at(500, -500), at(500, 500), "highway", "residential", "maxspeed", "25 mph"))) {
                    d.every = every;
                    d.speed = speed;
                    Wander wander = new Wander(random, 3, every);
                    for (int drive = 0; drive < 100; drive++) {
                        d.now += 60_000;
                        for (double north = 350; north < 600; north += speed * every / 1000) {
                            wander.on();
                            SpeedLimit now = d.fix(north + wander.north, wander.east);
                            if (north < 400) continue;
                            fixes++;
                            if (now == null) gone++;
                            else if (!mph(45).equals(now)) wrong++;
                        }
                    }
                }
                String what = "driving over at " + speed + " m/s, a fix every " + every + " ms: " + wrong + " wrong and " + gone + " without of " + fixes;
                check(wrong == 0 && gone <= 0.01 * fixes, what);
            }
        }
    }

    /**
     * The same turn below the speeds the two seconds are asked for, down to a walk, crawling on
     * without end or with a stop of 20 s every 5 m: the old limit goes and the new one comes
     * within a distance of the turn, not a time, and while the vehicle still crawls.
     */
    private static void aCrawlRoundATurnChangesItToo() throws Exception {
        for (int every : FIX_MS) {
            for (double speed : new double[] {0.6, 1, 1.5, 2, 3, 4}) {
                for (boolean stopping : new boolean[] {false, true}) {
                    try (Drive d = new Drive(turnFrom45To30())) {
                        d.every = every;
                        d.speed = 10.0;
                        for (double north = 900; north <= 1000; north += 10.0 * every / 1000) d.fix(north, 0);
                        check(mph(45).equals(d.shown()), "45 up to the turn");
                        String what = speed + " m/s" + (stopping ? " with stops" : "") + ", a fix every " + every + " ms: ";
                        double step = speed * every / 1000, sure = 8 + step;
                        // With a second between fixes, stopping every 5 m leaves few of them to measure by.
                        double acquired = stopping && every == 1000 ? 45 : 26 + speed + 3 * step;
                        double sinceStop = 0;
                        for (double east = step; east < 60; east += step) {
                            d.speed = speed;
                            SpeedLimit now = d.fix(1000, east);
                            check(now == null || mph(30).equals(now) || east <= sure && mph(45).equals(now), what + now + " " + east + " m on");
                            check(east < acquired || mph(30).equals(now), what + "30 by " + east + " m on: " + now);
                            sinceStop += step;
                            if (stopping && sinceStop >= 5) {
                                sinceStop = 0;
                                d.speed = 0.0;
                                // Standing, its fixes stray a little, or they would be no new positions.
                                for (int ms = 0; ms < 20_000; ms += every) d.fix(1000 + 0.1 * (ms / every % 2), east);
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * The same crawl with fixes that wander, forty turns of each kind: once gone, the old limit
     * stays gone, and it is never seen far down the new road. Not one turn in a hundred may
     * break that at 3 m of wandering, and none at 1 m.
     */
    private static void norDoesTheOldLimitComeBackWithNoise() throws Exception {
        double[][] allowed = {{1, 0, 15}, {3, 0.01, 25}, {5, 0.05, 40}};
        for (double[] of : allowed) {
            double noise = of[0], farthest = 0;
            int turns = 0, back = 0, found = 0;
            Random random = new Random(541);
            for (int every : FIX_MS) {
                for (double speed : new double[] {0.6, 1, 1.5, 2, 3, 4}) {
                    for (boolean stopping : new boolean[] {false, true}) {
                        try (Drive d = new Drive(turnFrom45To30())) {
                            d.every = every;
                            Wander wander = new Wander(random, noise, every);
                            for (int turn = 0; turn < 40; turn++, turns++) {
                                d.now += 60_000;
                                Crawl crawl = new Crawl(d, wander, speed, stopping);
                                if (crawl.cameBack) back++;
                                if (crawl.found) found++;
                                farthest = Math.max(farthest, crawl.oldLastAt);
                            }
                        }
                    }
                }
            }
            String what = noise + " m of wandering, " + turns + " turns: the old limit back in " + back + ", last seen " + Math.round(farthest)
                + " m on, the new one found in " + found;
            System.out.println("  " + what);
            check(back <= of[1] * turns && farthest <= of[2] && found >= 0.95 * turns, what);
        }
    }

    /** Up to the turn from 45 to 30 at 10 m/s, slowing, then 70 m on at [speed], standing 20 s every 5 m or not. */
    private static final class Crawl {
        boolean cameBack, found;
        double oldLastAt;
        private boolean gone;

        Crawl(Drive d, Wander wander, double speed, boolean stopping) {
            for (double north = 900; north < 1000; north += d.speed * d.every / 1000) {
                d.speed = north < 970 ? 10 : Math.max(speed, (1000 - north) / 3);
                wander.on();
                d.fix(north + wander.north, wander.east);
            }
            double step = speed * d.every / 1000, sinceStop = 0;
            for (double east = step; east < 70; east += step) {
                d.speed = speed;
                see(d, wander, east);
                sinceStop += step;
                if (!stopping || sinceStop < 5) continue;
                sinceStop = 0;
                d.speed = 0.0;
                for (int ms = 0; ms < 20_000; ms += d.every) see(d, wander, east);
            }
        }

        private void see(Drive d, Wander wander, double east) {
            wander.on();
            SpeedLimit now = d.fix(1000 + wander.north, east + wander.east);
            found |= mph(30).equals(now);
            if (!mph(45).equals(now)) {
                gone = true;
                return;
            }
            cameBack |= gone;
            oldLastAt = east;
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
        for (int every : FIX_MS) {
            for (double speed : new double[] {3, 9, 17}) {
                try (Drive d = new Drive(
                    road(at(0, 0), at(500, 0), "highway", "primary", "maxspeed", "45 mph"),
                    road(at(500, 0), at(1000, 0), "highway", "primary", "maxspeed", "45 mph"),
                    road(at(500, -500), at(500, 0), "highway", "residential", "maxspeed", "25 mph"),
                    road(at(500, 0), at(500, 500), "highway", "residential", "maxspeed", "25 mph"))) {
                    shownFrom(d, 200, 0, mph(45), "before the junction");
                    d.every = every;
                    d.speed = speed;
                    for (double north = 400; north < 600; north += speed * every / 1000) {
                        check(mph(45).equals(d.fix(north, 1)), "straight on at " + speed + " m/s, " + north + " m");
                    }
                }
            }
        }
    }

    /**
     * The same well off the mapped line, as on a wide road drawn as one: its own limit holds up
     * to 8 m off. Farther, the crossing road is the nearer one, so its own may go, but the
     * crossing road's still never shows.
     */
    private static void norDoesItOffTheMappedLine() throws Exception {
        for (int every : FIX_MS) {
            for (double east : new double[] {5, 8, 11, 14}) {
                try (Drive d = new Drive(
                    road(at(0, 0), at(1000, 0), "highway", "primary", "maxspeed", "45 mph"),
                    road(at(500, -500), at(500, 500), "highway", "residential", "maxspeed", "25 mph"))) {
                    d.every = every;
                    d.speed = 13.0;
                    for (double north = 200; north < 800; north += 13.0 * every / 1000) {
                        SpeedLimit now = d.fix(north, east);
                        if (north < 300) continue;
                        check(mph(45).equals(now) || now == null && east > 8, east + " m off the line, " + north + " m: " + now);
                    }
                    check(mph(45).equals(d.shown()), east + " m off the line, its own again after the junction");
                }
            }
        }
    }

    /** Straight on over the junction in a queue, a hundred times each: crawling 6 m, standing 10 s, its fixes wandering all the while: hardly ever with 5 m of it, never with 3. */
    private static void norDoesItToAVehicleCrawlingOverIt() throws Exception {
        Random random = new Random(54);
        for (double noise : new double[] {3, 5}) {
            int wrong = 0, queues = 0;
            for (int every : FIX_MS) for (double speed : new double[] {0.6, 1, 1.5, 3}) {
                try (Drive d = new Drive(
                    road(at(0, 0), at(1000, 0), "highway", "primary", "maxspeed", "45 mph"),
                    road(at(500, -500), at(500, 500), "highway", "residential", "maxspeed", "25 mph"))) {
                    d.every = every;
                    Wander wander = new Wander(random, noise, every);
                    for (int queue = 0; queue < 100; queue++, queues++) {
                        d.now += 60_000;
                        d.speed = 10.0;
                        for (double north = 350; north < 450; north += 10.0 * every / 1000) {
                            wander.on();
                            d.fix(north + wander.north, wander.east);
                        }
                        boolean crossing = false;
                        double sinceStop = 0;
                        for (double north = 450; north < 550; north += speed * every / 1000) {
                            d.speed = speed;
                            wander.on();
                            crossing |= mph(25).equals(d.fix(north + wander.north, wander.east));
                            sinceStop += speed * every / 1000;
                            if (sinceStop < 6) continue;
                            sinceStop = 0;
                            d.speed = 0.0;
                            for (int ms = 0; ms < 10_000; ms += every) {
                                wander.on();
                                crossing |= mph(25).equals(d.fix(north + wander.north, wander.east));
                            }
                        }
                        if (crossing) wrong++;
                    }
                }
            }
            String what = "the crossing road's shows in " + wrong + " of " + queues + " queues, " + noise + " m of wandering";
            System.out.println("  " + what);
            check(wrong <= (noise > 3 ? 0.02 * queues : 0), what);
        }
    }

    /**
     * Stopped 6 m short of a junction for two minutes, two hundred times over, its fixes
     * wandering as a standing receiver's do, then straight on over it: its own road's limit
     * throughout, never the crossing road's.
     */
    private static void norDoesItToAVehicleWaitingBesideIt() throws Exception {
        Random random = new Random(54);
        for (int every : FIX_MS) {
            for (double noise : new double[] {3, 5}) {
                int waiting = 0, driving = 0, stops = 200;
                try (Drive d = new Drive(
                    road(at(0, 0), at(1000, 0), "highway", "primary", "maxspeed", "45 mph"),
                    road(at(500, -500), at(500, 500), "highway", "residential", "maxspeed", "25 mph"))) {
                    d.every = every;
                    Wander wander = new Wander(random, noise, every);
                    for (int stop = 0; stop < stops; stop++) {
                        d.now += 60_000;
                        d.speed = 10.0;
                        for (double north = 300; north < 494; north += 10.0 * every / 1000) d.fix(north, 0);
                        d.speed = 0.0;
                        boolean left = false;
                        for (int ms = 0; ms < 120_000; ms += every) {
                            wander.on();
                            left |= !mph(45).equals(d.fix(494 + wander.north, wander.east));
                        }
                        if (left) waiting++;
                        left = false;
                        double pace = 0;
                        for (double north = 494; north < 560; north += pace * every / 1000) {
                            pace = Math.min(10, pace + 2.0 * every / 1000);
                            d.speed = pace;
                            wander.on();
                            left |= mph(25).equals(d.fix(north + wander.north, wander.east));
                        }
                        if (left) driving++;
                    }
                }
                String what = " of " + stops + " stops, " + noise + " m of wandering, a fix every " + every + " ms";
                check(waiting == 0, "its own limit is lost while it waits: " + waiting + what);
                check(driving == 0, "the crossing road's shows as it drives on: " + driving + what);
            }
        }
    }

    /**
     * Braking to a stop for a minute 2, 6 or 12 m short of the junction, its speed a second
     * old, then straight on: hardly ever the crossing road's limit with 5 m of wandering,
     * never with 3.
     */
    private static void norWhenItsSpeedLagsAsItBrakes() throws Exception {
        for (double noise : new double[] {3, 5}) {
            int crossing = 0, stops = 0;
            for (int every : FIX_MS) {
                for (double shortBy : new double[] {2, 6, 12}) {
                    for (int stop = 0; stop < 70; stop++, stops++) if (crossingShowsAtAStop(every, noise, shortBy, stop)) crossing++;
                }
            }
            String what = "the crossing road's shows in " + crossing + " of " + stops + " stops braked for, " + noise + " m of wandering";
            System.out.println("  " + what);
            check(crossing <= (noise > 3 ? 0.01 * stops : 0), what);
        }
    }

    private static boolean crossingShowsAtAStop(int every, double noise, double shortBy, int seed) throws Exception {
        double seconds = every / 1000.0, line = 500 - shortBy, north = line - 120, speed = 10, stood = 0;
        ArrayDeque<Double> said = new ArrayDeque<>();
        Wander wander = new Wander(new Random(542 + seed), noise, every);
        boolean crossing = false;
        try (Drive d = new Drive(
            road(at(0, 0), at(1000, 0), "highway", "primary", "maxspeed", "45 mph"),
            road(at(500, -500), at(500, 500), "highway", "residential", "maxspeed", "25 mph"))) {
            d.every = every;
            while (north < 560) {
                double left = line - north;
                if (stood >= 60) speed = Math.min(10, speed + 2 * seconds);
                else if (left > 0.05) speed = Math.min(10, Math.sqrt(4 * left));
                else speed = 0;
                if (speed == 0) stood += seconds;
                north += stood >= 60 ? speed * seconds : Math.min(Math.max(left, 0), speed * seconds);
                said.addLast(speed);
                d.speed = said.size() > 1000 / every ? said.removeFirst() : said.peekFirst();
                wander.on();
                crossing |= mph(25).equals(d.fix(north + wander.north, wander.east));
            }
        }
        return crossing;
    }

    /** Parked with nothing yet to say which way it goes: no road is chosen by its wandering. */
    private static void norToAVehicleThatHasNotDrivenYet() throws Exception {
        for (int every : FIX_MS) {
            try (Drive d = new Drive(road(at(0, 0), at(1000, 0), "highway", "primary", "maxspeed", "45 mph"))) {
                d.every = every;
                d.speed = 0.0;
                Wander wander = new Wander(new Random(54), 5, every);
                for (int ms = 0; ms < 600_000; ms += every) {
                    wander.on();
                    check(d.fix(494 + wander.north, wander.east) == null, "nothing before it moves, " + ms + " ms");
                }
                d.speed = 10.0;
                d.every = 1000;
                SpeedLimit now = null;
                for (int i = 0; i < 6; i++) now = d.fix(510 + 10 * i, 0);
                check(mph(45).equals(now), "and its road's once it does");
            }
        }
    }

    /** GPS error that wanders: [noise] m of standard deviation on each axis, remembered for some 20 s. */
    private static final class Wander {
        private final Random random;
        private final double memory, fresh;
        double north, east;

        Wander(Random random, double noise, int every) {
            this.random = random;
            memory = Math.exp(-every / 20_000.0);
            fresh = noise * Math.sqrt(1 - memory * memory);
        }

        void on() {
            north = memory * north + fresh * random.nextGaussian();
            east = memory * east + fresh * random.nextGaussian();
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

    /** At a red light the car may send nothing at all: its limit stays, and as it drives on. */
    private static void aStoppedVehicleKeepsItsLimit() throws Exception {
        for (int every : FIX_MS) {
            try (Drive d = street()) {
                d.every = every;
                d.speed = 10.0;
                for (double north = 0; north < 400; north += 10.0 * every / 1000) d.fix(north, 0);
                d.speed = 0.0;
                check(mph(45).equals(d.fix(400, 0)), "stopping");
                d.now += 300_000;
                check(mph(45).equals(d.shown()), "five minutes without a word");
                d.speed = 1.0;
                check(mph(45).equals(d.fix(400, 0)), "its speed changes before its position");
                for (double north = 400; north < 500; north += d.speed * every / 1000) {
                    d.speed = Math.min(10, d.speed + 2.0 * every / 1000);
                    check(mph(45).equals(d.fix(north + 0.1, 0)), "driving off, " + north + " m");
                }
                d.speed = 0.0;
                d.fix(500, 0);
                d.now += 300_000;
                d.speed = 5.0;
                check(mph(45).equals(d.fix(500, 0)), "and at the next light");
                // That fix, as those before a tunnel do, came [every] ms after the last new position.
                d.now += 9_999;
                check(mph(45).equals(d.shown()), "moving, still there just short of 10 s without a fix");
                d.now += 1;
                check(d.shown() == null, "and gone by 10 s");
            }
        }
    }

    private static void butNotOnceItsPositionIsLost() throws Exception {
        try (Drive d = street()) {
            d.speed = 20.0;
            shownFrom(d, 0, 0, mph(45), "before a tunnel");
            for (int s = 0; s < 11; s++) d.fix(80, 0);
            check(d.shown() == null, "gone in the tunnel");
            d.speed = 0.0;
            check(d.fix(80, 0) == null, "and stopping there does not bring it back");
            d.now += 60_000;
            check(d.shown() == null, "nor does waiting");
        }
        for (Double after : new Double[] {5.0, null}) {
            try (Drive d = street()) {
                d.speed = 20.0;
                shownFrom(d, 0, 0, mph(45), "before stopping");
                d.speed = 0.0;
                d.fix(80, 0);
                d.now += 60_000;
                check(mph(45).equals(d.shown()), "while it stands");
                // Readings with no position in them from here on. A second had passed before it stood.
                d.lookup.onCarSpeed(after);
                d.now += 8_999;
                check(mph(45).equals(d.shown()), "10 s of not standing, speed " + after);
                d.now += 1;
                check(d.shown() == null, "and then it goes, speed " + after);
            }
        }
    }

    /** The phone's speed, and the GPS's, stop with the position: a last 0 of theirs says nothing of what the car does then. */
    private static void aSpeedThatCameWithThePositionKeepsNothing() throws Exception {
        try (Drive d = street()) {
            d.carSays = false;
            d.speed = 10.0;
            for (double north = 0; north < 400; north += 10) d.fix(north, 0);
            d.speed = 0.0;
            for (int s = 0; s < 120; s++) check(mph(45).equals(d.fix(400 + 0.1 * (s % 2), 0)), "standing, its fixes still coming");
            d.now += 9_999;
            check(mph(45).equals(d.shown()), "just short of 10 s of silence");
            d.now += 1;
            check(d.shown() == null, "gone by 10 s");
        }
    }

    /** A queue through a tunnel, moving 8 s and standing 20 s: the seconds it moves add up. */
    private static void standingDoesNotStartTheTenSecondsAgain() throws Exception {
        try (Drive d = street()) {
            d.speed = 5.0;
            for (double north = 0; north < 100; north += 5) d.fix(north, 0);
            int movedMs = 0;
            for (int queue = 0; queue < 20; queue++) {
                for (int s = 0; s < 8; s++) {
                    d.speed = 5.0;
                    // The position is the last one still, said again with each change of speed.
                    SpeedLimit now = d.fix(95, 0);
                    movedMs += 1000;
                    check(movedMs < 10_000 ? mph(45).equals(now) : now == null, movedMs + " ms moved with no new position: " + now);
                }
                d.speed = 0.0;
                d.now -= 1000;    // the stop is said at once, not a second later
                d.fix(95, 0);
                SpeedLimit stopping = d.shown();
                d.now += 20_000;
                check(Objects.equals(stopping, d.shown()), "nothing changes while it stands");
                d.lookup.onCarSpeed(5.0);
            }
            d.speed = 10.0;
            for (double north = 900; north < 1000; north += 10) d.fix(north, 0);
            check(mph(45).equals(d.shown()), "and out of the tunnel it is found again");
        }
    }

    /** A head unit whose speed stays at 0 as it drives on: north on a 45 road, then east on a 30 road. */
    private static void aSpeedStuckAtNothingIsNotBelieved() throws Exception {
        for (int every : FIX_MS) {
            try (Drive d = new Drive(
                road(at(0, 0), at(1000, 0), "highway", "secondary", "maxspeed", "45 mph"),
                road(at(1000, 0), at(1000, 1000), "highway", "residential", "maxspeed", "30 mph"))) {
                d.every = every;
                d.speed = 10.0;
                for (double north = 800; north <= 1000; north += 10.0 * every / 1000) d.fix(north, 0);
                d.speed = 0.0;
                for (double east = 0; east < 300; east += 10.0 * every / 1000) {
                    SpeedLimit now = d.fix(1000, east);
                    check(east < 60 || mph(30).equals(now), "its fixes are believed by " + east + " m: " + now);
                }
                for (int s = 0; s < 10_000 / every + 1; s++) d.fix(1000, 300);
                d.now += 10_000;
                check(d.shown() == null, "and its standing is not, once they stop");
            }
        }
    }

    /** Round a turn at 1.5 m/s, stopping 20 s every 5 m, with not a word from the car while it stands. */
    private static void aTurnInAQueueThatSendsNothingWhileItStands() throws Exception {
        try (Drive d = new Drive(
            road(at(0, 0), at(1000, 0), "highway", "secondary", "maxspeed", "45 mph"),
            road(at(1000, 0), at(2000, 0), "highway", "secondary", "maxspeed", "45 mph"),
            road(at(1000, 0), at(1000, 1000), "highway", "residential", "maxspeed", "30 mph"))) {
            d.every = 200;
            d.speed = 10.0;
            for (double north = 900; north <= 1000; north += 2) d.fix(north, 0);
            double sinceStop = 0;
            for (double east = 0.3; east < 60; east += 0.3) {
                d.speed = 1.5;
                SpeedLimit now = d.fix(1000, east);
                check(east < 9 || !mph(45).equals(now), "the old limit " + east + " m on");
                check(east < 30 || mph(30).equals(now), "the new one by " + east + " m: " + now);
                sinceStop += 0.3;
                if (sinceStop < 5) continue;
                sinceStop = 0;
                d.speed = 0.0;
                now = d.shown();
                d.fix(1000, east);
                d.now += 20_000;
                check(Objects.equals(now, d.shown()), "nothing changes while it stands, " + east + " m on");
            }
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
            lookups.shutdown();
            check(lookups.awaitTermination(10, TimeUnit.SECONDS), "and it leaves its thread free to end when it is stopped");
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

    /** Show speed limit pressed off and on during a drive, on a real thread. */
    private static void switchedOffAndOnOnlyOneRuns() throws Exception {
        try (Toggled t = new Toggled()) {
            drive(t.limits, 0);
            check(t.made.get() == 0 && t.limits.limit() == null && t.limits.report().isEmpty(), "off from the start: no lookup");
            t.limits.show(true);
            t.limits.show(true);
            check(t.made.get() == 1, "on, said twice, is one lookup");
            check(mph(45).equals(drive(t.limits, 0)), "which finds the limit");
            for (int i = 0; i < 10; i++) {
                t.limits.show(false);
                check(t.limits.limit() == null, "off: the limit goes at once");
                t.limits.show(true);
                check(t.limits.limit() == null, "on: none until the road is known again");
            }
            check(t.made.get() == 11 && mph(45).equals(drive(t.limits, 1000)), "each time on is a new lookup, and the newest finds the limit");
            t.limits.end();
            check(t.thread.awaitTermination(10, TimeUnit.SECONDS) && t.limits.limit() == null, "none after the projection, nor its thread");
            t.limits.show(true);
            check(t.made.get() == 11 && t.limits.limit() == null, "nor from a change that comes after it");
        }
    }

    /** Switched while a map is being read, which cannot be interrupted: the next lookup waits, the caller does not. */
    private static void switchedDuringAReadOnlyOneReads() throws Exception {
        try (Toggled t = new Toggled()) {
            t.release = new CountDownLatch(1);
            t.limits.show(true);
            fixes(t.limits, 0);
            check(t.reading.await(10, TimeUnit.SECONDS), "a read is under way");
            for (int i = 0; i < 10; i++) {
                t.limits.show(false);
                t.limits.show(true);
                fixes(t.limits, 200 * i);
            }
            check(t.readsNow.get() == 1 && t.reads.get() == 1, "ten times off and on, and still only that read");
            check(t.limits.limit() == null, "which shows nothing");
            t.release.countDown();
            check(mph(45).equals(drive(t.limits, 1000)), "once it is done the newest lookup finds the limit");
            check(t.mostReads.get() == 1 && t.reads.get() == 2, "with never two reads at once, and none for those switched off meanwhile: " + t.reads);
        }
        try (Toggled t = new Toggled()) {
            t.release = new CountDownLatch(1);
            t.limits.show(true);
            fixes(t.limits, 0);
            check(t.reading.await(10, TimeUnit.SECONDS), "a read is under way");
            t.limits.end();
            check(!t.thread.isTerminated(), "the projection ends without waiting for it");
            t.release.countDown();
            check(t.thread.awaitTermination(10, TimeUnit.SECONDS), "and the thread ends after it");
        }
    }

    /** A projection's lookups over one 45 mph road, counting those made and the reads of its map. */
    private static final class Toggled implements AutoCloseable {
        final Path file = Files.createTempFile("limit-roads", ".obf");
        final ExecutorService thread = Executors.newSingleThreadExecutor();
        final AtomicInteger made = new AtomicInteger(), reads = new AtomicInteger(), readsNow = new AtomicInteger(), mostReads = new AtomicInteger();
        final CountDownLatch reading = new CountDownLatch(1);
        /** What a read waits for, or null. */
        volatile CountDownLatch release;
        final RoadLimits limits;

        Toggled() throws IOException {
            Files.write(file, SyntheticObf.taggedRoads(road(at(0, 0), at(4000, 0), "highway", "primary", "maxspeed", "45 mph")));
            List<OsmAndRouter.MapFile> maps = List.of(OsmAndRouter.MapFile.of(file.toFile()));
            limits = new RoadLimits(thread, on -> {
                made.incrementAndGet();
                AtomicBoolean opened = new AtomicBoolean();
                // A hundred times life, as above.
                return new SpeedLimitLookup(new NearbyRoads(() -> {
                    if (!opened.getAndSet(true)) read();
                    return maps;
                }), on, () -> System.nanoTime() / 1_000_000 * 100);
            });
        }

        /** A lookup's first look at the maps, held while [release] says so. */
        private void read() {
            reads.incrementAndGet();
            mostReads.accumulateAndGet(readsNow.incrementAndGet(), Math::max);
            reading.countDown();
            try {
                if (release != null) release.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            } finally {
                readsNow.decrementAndGet();
            }
        }

        @Override public void close() throws IOException {
            thread.shutdownNow();
            Files.deleteIfExists(file);
        }
    }

    /** Six fixes north from [north], enough to say which way the vehicle goes, which a lookup needs before it reads. */
    private static void fixes(RoadLimits limits, double north) throws Exception {
        for (int i = 0; i < 6; i++) {
            fix(limits, north + 20 * i);
            Thread.sleep(5);
        }
    }

    private static void fix(RoadLimits limits, double north) {
        double[] p = at(north, 0);
        limits.onCarSpeed(20.0);
        limits.onFix(p[0], p[1], 20.0);
    }

    /** Drives north from [from] until a limit is shown, or for 100 fixes: the limit then. */
    private static SpeedLimit drive(RoadLimits limits, double from) throws Exception {
        for (int i = 0; i < 100 && limits.limit() == null; i++) {
            fix(limits, from + 20 * i);
            Thread.sleep(5);
        }
        return limits.limit();
    }

    /** Drives north from [from] until [limit] is shown, or for 200 fixes. */
    private static SpeedLimit until(SpeedLimitLookup lookup, SpeedLimit limit, double from) throws Exception {
        for (int i = 0; i < 200 && !limit.equals(lookup.limit()); i++) {
            double[] p = at(from + 5 * i, 0);
            lookup.onFix(p[0], p[1], null);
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

    /** A drive over a map: fixes a second apart unless told otherwise, each answered before the next. */
    private static final class Drive implements AutoCloseable {
        private final Path file;
        final Inline executor = new Inline();
        final NearbyRoads roads;
        final SpeedLimitLookup lookup;
        long now = 1_000_000;
        int every = 1000;
        /** What the vehicle says its speed is, metres a second, or null when it does not. */
        Double speed;
        /** Whether that is the car's own, or came with the position from the phone or the GPS. */
        boolean carSays = true;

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

        /** The next fix, [every] ms later, the vehicle [north] and [east] metres from the origin: what is shown then. */
        SpeedLimit fix(double north, double east) {
            now += every;
            double[] p = at(north, east);
            if (carSays) lookup.onCarSpeed(speed);
            lookup.onFix(p[0], p[1], speed);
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
