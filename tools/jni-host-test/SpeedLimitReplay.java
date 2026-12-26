// Drives the off-route speed limit lookup (docs/navigation.md, "Speed limits") along real
// roads on a desktop and scores it: routes between random places on a map in OBF_DIR, driven
// at the roads' own speeds, slowing for turns and stopping before every other one, with the
// lookup told the speed but nothing of the route. The route's own limits say what should have been shown. Run by hand, not by
// jni-host-test.sh:
//
//   java -Xmx2g -cp <the test classpath> SpeedLimitReplay <map.obf> <routes> <noise m> <ms between fixes> <s stopped>
//
// Noise is GPS error that wanders, with that standard deviation on each axis and a memory of
// about 20 s, on top of driving 2 m right of the mapped line, and it goes on while stopped.
// 0 s stopped is no stops. Prints totals and times only, the stops apart from the driving.
import java.io.File;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import com.jw6ventures.headlink.NearbyRoads;
import com.jw6ventures.headlink.OsmAndRouter;
import com.jw6ventures.headlink.Route;
import com.jw6ventures.headlink.RouteFollower;
import com.jw6ventures.headlink.RouteRequest;
import com.jw6ventures.headlink.RoutingException;
import com.jw6ventures.headlink.SpeedLimit;
import com.jw6ventures.headlink.SpeedLimitLookup;
import kotlin.Unit;

public final class SpeedLimitReplay {
    private static final double DEG_M = 111_194.9;
    /** Metres a second round a turn, and gained or lost in a second. */
    private static final double TURN_MPS = 6, ACCELERATION = 2;
    /** How far short of a turn a stop is made, metres. */
    private static final double STOP_SHORT_M = 8;

    /** What the lookup showed over a drive, fix by fix, against the route. */
    private static final class Score {
        int fixes, tagged, right, late, missing, wrong, rightlyNone, noneButShown, changes, changesIn2, mostTiles;
        double metres;

        void add(SpeedLimit shown, SpeedLimit truth, boolean settled) {
            fixes++;
            if (truth != null) tagged++;
            if (Objects.equals(shown, truth)) {
                if (truth == null) rightlyNone++; else right++;
            } else if (!settled) {
                late++;
            } else if (shown == null) {
                missing++;
            } else if (truth == null) {
                noneButShown++;
            } else {
                wrong++;
            }
        }

        @Override public String toString() {
            return String.format("fixes=%d km=%.0f tagged=%.1f%% right=%.1f%%_of_tagged missing=%.1f%% wrong=%.2f%% shown_where_none=%.2f%% "
                + "within_3s_of_a_change=%.1f%% changes=%d shown_in_2s=%.1f%% most_tiles=%d", fixes, metres / 1000, 100.0 * tagged / fixes,
                100.0 * right / tagged, 100.0 * missing / fixes, 100.0 * wrong / fixes, 100.0 * noneButShown / fixes, 100.0 * late / fixes,
                changes, 100.0 * changesIn2 / Math.max(1, changes), mostTiles);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 5) {
            System.err.println("usage: SpeedLimitReplay <map.obf> <routes> <noise m> <ms between fixes> <s stopped>");
            System.exit(2);
        }
        File map = new File(args[0]);
        int routes = Integer.parseInt(args[1]);
        double noise = Double.parseDouble(args[2]);
        int every = Integer.parseInt(args[3]), stopMs = 1000 * Integer.parseInt(args[4]);
        double[] box = map.getName().contains("dallas") ? new double[] {32.65, 33.05, -97.05, -96.60} : new double[] {30.15, 30.50, -97.90, -97.60};
        List<OsmAndRouter.MapFile> maps = List.of(OsmAndRouter.MapFile.of(map));
        // Apart, so the same routes are driven whatever the noise and the rate.
        Random places = new Random(54), random = new Random(54);
        Score score = new Score(), stopped = new Score();
        long[] now = {1_000_000};
        NearbyRoads roads = new NearbyRoads(() -> maps);
        ExecutorService inline = new Inline();
        SpeedLimitLookup lookup = new SpeedLimitLookup(roads, inline, () -> now[0]);
        OsmAndRouter router = new OsmAndRouter(() -> maps);
        for (int done = 0, tries = 0; done < routes && tries < 4 * routes; tries++) {
            Route route;
            try {
                route = router.compute(new RouteRequest(within(places, box[0], box[1]), within(places, box[2], box[3]),
                    within(places, box[0], box[1]), within(places, box[2], box[3])), 30_000, h -> Unit.INSTANCE);
            } catch (RoutingException e) {
                continue;
            }
            drive(route, lookup, roads, now, noise, every, stopMs, random, score, stopped);
            now[0] += 60_000;
            done++;
        }
        router.close();
        System.out.println(map.getName() + " noise=" + noise + " every=" + every + "ms " + score);
        if (stopMs > 0) System.out.println("  stopped: " + stopped);
        System.out.print(lookup.report());
        lookup.stop();
    }

    private static double within(Random random, double low, double high) {
        return low + random.nextDouble() * (high - low);
    }

    private static void drive(Route route, SpeedLimitLookup lookup, NearbyRoads roads, long[] now, double noise, int every, int stopMs,
                              Random random, Score score, Score stopped) {
        double[] lats = route.getLatitudes(), lons = route.getLongitudes();
        int n = lats.length;
        double[] step = new double[n], speed = new double[n];
        boolean[] stopBefore = new boolean[n];
        int turns = 0;
        for (int i = 0; i + 1 < n; i++) {
            step[i] = RouteFollower.Companion.distance(lats[i], lons[i], lats[i + 1], lons[i + 1]);
            double seconds = route.getPointSeconds()[i + 1] - route.getPointSeconds()[i];
            speed[i] = seconds > 0 ? Math.min(36, Math.max(TURN_MPS, step[i] / seconds)) : TURN_MPS;
            score.metres += step[i];
        }
        for (int i = 1; i + 1 < n; i++) {
            double in = RouteFollower.Companion.bearing(lats[i - 1], lons[i - 1], lats[i], lons[i]);
            double out = RouteFollower.Companion.bearing(lats[i], lons[i], lats[i + 1], lons[i + 1]);
            if (step[i - 1] > 1 && step[i] > 1 && Math.abs((in - out + 540) % 360 - 180) > 40) {
                speed[i] = TURN_MPS;
                stopBefore[i] = stopMs > 0 && turns++ % 2 == 0;
            }
        }
        for (int i = n - 2; i > 0; i--) speed[i - 1] = Math.min(speed[i - 1], Math.sqrt(speed[i] * speed[i] + 2 * ACCELERATION * step[i - 1]));

        double memory = Math.exp(-every / 20_000.0), fresh = noise * Math.sqrt(1 - memory * memory);
        double east = noise * random.nextGaussian(), north = noise * random.nextGaussian();
        double pace = TURN_MPS, into = 0;
        SpeedLimit truth = null;
        int sinceChangeMs = 100_000, waitMs = 0;
        boolean counted = true;
        for (int i = 0; i + 1 < n;) {
            double a = Math.toRadians(RouteFollower.Companion.bearing(lats[i], lons[i], lats[i + 1], lons[i + 1]));
            double f = step[i] > 0 ? into / step[i] : 0;
            double scale = DEG_M * Math.cos(Math.toRadians(lats[i]));
            east = memory * east + fresh * random.nextGaussian();
            north = memory * north + fresh * random.nextGaussian();
            if (stopBefore[i + 1] && waitMs == 0 && step[i] - into < STOP_SHORT_M + pace * every / 1000) {
                stopBefore[i + 1] = false;
                waitMs = stopMs;
                pace = 0;
            }
            now[0] += every;
            lookup.onFix(lats[i] + f * (lats[i + 1] - lats[i]) + (north - 2 * Math.sin(a)) / DEG_M,
                lons[i] + f * (lons[i + 1] - lons[i]) + (east + 2 * Math.cos(a)) / scale, pace);
            score.mostTiles = Math.max(score.mostTiles, roads.getTilesKept());
            SpeedLimit is = route.getSpeedLimits().at(i);
            if (Objects.equals(is, truth)) {
                sinceChangeMs += every;
            } else {
                truth = is;
                sinceChangeMs = 0;
                counted = is == null;
                if (is != null) score.changes++;
            }
            SpeedLimit shown = lookup.limit();
            if (!counted && Objects.equals(shown, truth)) {
                if (sinceChangeMs <= 2000) score.changesIn2++;
                counted = true;
            }
            (waitMs > 0 ? stopped : score).add(shown, truth, sinceChangeMs > 3000);
            if (waitMs > 0) {
                waitMs = Math.max(0, waitMs - every);
                continue;
            }
            pace = Math.min(speed[i], pace + ACCELERATION * every / 1000);
            into += pace * every / 1000;
            while (i + 1 < n && into >= step[i]) into -= step[i++];
        }
    }

    /** Runs each task at once, on the caller's thread. */
    private static final class Inline extends java.util.concurrent.AbstractExecutorService {
        private boolean down;

        @Override public void execute(Runnable r) { r.run(); }
        @Override public void shutdown() { down = true; }
        @Override public List<Runnable> shutdownNow() { down = true; return List.of(); }
        @Override public boolean isShutdown() { return down; }
        @Override public boolean isTerminated() { return down; }
        @Override public boolean awaitTermination(long t, java.util.concurrent.TimeUnit u) { return down; }
    }
}
