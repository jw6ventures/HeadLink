// The route preview on a desktop JVM: the files that carry a route between the app's two
// processes (request and choice, round trip, refusals), how an option is described (its
// main road), when two routes are the same way, the box the map fits, the requests a trip
// makes, the finder's fan (across the antimeridian too), which of its candidates are offered
// and that a corridor sharing most of the route's points still reaches the preview and the
// car screen's search, and the route grid behind anchoring (a scan's answers, quick on long
// routes, stopped part way); a road lookup that throws costing its own candidate only, and
// a close during a lookup starting no search. RoutePreview is pure Kotlin;
// PreviewActivity's map, its process and the choice coming back to Routing need a device.
//
// With a directory of OsmAnd maps as the first argument (OBF_DIR) holding
// Us_texas_austin_northamerica.obf it also runs the finder from Austin to Round Rock, with
// Us_texas_waco_northamerica.obf too to Temple, and with the San Antonio and Victoria maps
// as well from Rockdale to Schertz, where one alternative must take MoPac.
import java.io.File;
import com.jw6ventures.headlink.Nogo;
import com.jw6ventures.headlink.RouteFollower;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import kotlin.Pair;
import java.util.ArrayList;
import java.util.Random;
import kotlin.jvm.functions.Function1;
import com.jw6ventures.headlink.AlternativeFinder;
import com.jw6ventures.headlink.AlternativeSearch;
import com.jw6ventures.headlink.Destination;
import com.jw6ventures.headlink.ExitSign;
import com.jw6ventures.headlink.DestinationSource;
import com.jw6ventures.headlink.LiveAlternative;
import com.jw6ventures.headlink.NavigationFile;
import com.jw6ventures.headlink.OsmAndRouter;
import com.jw6ventures.headlink.PreviewRequest;
import com.jw6ventures.headlink.PaceRoad;
import com.jw6ventures.headlink.Route;
import com.jw6ventures.headlink.RouteEngine;
import com.jw6ventures.headlink.RouteGrid;
import com.jw6ventures.headlink.RouteOptions;
import com.jw6ventures.headlink.RoutePlanner;
import com.jw6ventures.headlink.RoutePreview;
import com.jw6ventures.headlink.RouteRequest;
import com.jw6ventures.headlink.SearchHandle;

public final class RoutePreviewTest {
    private static int passed;
    private static final RoutePreview P = RoutePreview.INSTANCE;

    public static void main(String[] args) throws Exception {
        File work = Files.createTempDirectory("route-preview-test").toFile();
        aRequestReadsBackWhole(work);
        aChoiceReadsBackWhole(work);
        aStrangeFileIsRefused(work);
        anOptionIsNamedForItsLongestRoad();
        theSameRoadsAreTheSameRoute();
        theBoxHoldsEveryRoute();
        aTripAsksForItsOwnTrip();
        theFanReachesBothSides();
        theFanCrossesTheAntimeridian();
        aDifferentCorridorIsOfferedAndARepeatIsNot();
        aCorridorSharingMostPointsReachesBothScreens();
        aLookupThatThrowsKeepsTheCandidatesFound();
        aCancelDuringALookupStartsNoSearch();
        theGridAnswersAsAScanWould();
        anchoringALongRouteIsQuickAndStops();
        aTurnBackIsSeenAndAStraightIsNot();
        aViaPointCrossesTheFile(work);
        theNavigationIsSavedAndReadBack(work);
        theRestOfARouteIsARouteOfItsOwn();
        anAlternativeSaysHowMuchLonger();
        String real = "real alternatives skipped (need OBF_DIR with Us_texas_austin_northamerica.obf)";
        File austin = args.length > 0 ? new File(args[0], "Us_texas_austin_northamerica.obf") : null;
        if (austin != null && austin.isFile()) {
            realAlternativesAreOtherRoads(work, austin);
            real = "real alternatives over the Austin map";
            File waco = new File(args[0], "Us_texas_waco_northamerica.obf");
            if (waco.isFile()) {
                alternativesLeaveTheRoute(austin, waco);
                real += " and to Temple over Waco's";
            } else {
                real += " (Temple skipped: no Us_texas_waco_northamerica.obf)";
            }
            File sanAntonio = new File(args[0], "Us_texas_san-antonio_northamerica.obf");
            File victoria = new File(args[0], "Us_texas_victoria_northamerica.obf");
            if (waco.isFile() && sanAntonio.isFile() && victoria.isFile()) {
                rockdaleToSchertzOffersMoPac(austin, waco, sanAntonio, victoria);
                real += ", Rockdale to Schertz";
            } else {
                real += " (Rockdale to Schertz skipped: needs the Waco, San Antonio and Victoria maps)";
            }
        }
        System.out.println("jni-host-test: ok " + passed + " route preview checks; " + real);
    }

    /** Three points north along a meridian, a turn at the middle, two named stretches. */
    private static Route sample() {
        return new Route(new double[] {30.0, 30.01, 30.02}, new double[] {-97.0, -97.0, -97.0}, 2224, 120,
                new int[] {1}, new int[] {2}, new int[] {5}, new float[] {0f, 60.5f, 120f},
                new int[] {0, 1}, new String[] {"Main Street", null}, 105);
    }

    private static void sameRoute(Route a, Route b, String what) {
        check(Arrays.equals(a.getLatitudes(), b.getLatitudes()) && Arrays.equals(a.getLongitudes(), b.getLongitudes())
                && a.getDistanceM() == b.getDistanceM() && a.getSeconds() == b.getSeconds()
                && Arrays.equals(a.getManeuverIndices(), b.getManeuverIndices())
                && Arrays.equals(a.getExitNumbers(), b.getExitNumbers()) && Arrays.equals(a.getCommands(), b.getCommands())
                && Arrays.equals(a.getPointSeconds(), b.getPointSeconds()) && Arrays.equals(a.getRoadStarts(), b.getRoadStarts())
                && Arrays.equals(a.getRoadNames(), b.getRoadNames()) && a.getTopSpeedKmh() == b.getTopSpeedKmh(), what);
    }

    private static void aRequestReadsBackWhole(File work) throws IOException {
        RouteOptions options = new RouteOptions(true, false, true, false, true, 105, 10, false, false, 25);
        PreviewRequest request = new PreviewRequest(42L, 30.0, -97.0, 31.0, -97.5, 123.0, options, sample());
        File file = P.requestFile(work);
        P.writeRequest(file, request);
        check(!new File(file.getPath() + ".part").exists(), "no staging file is left behind");
        PreviewRequest back = P.readRequest(file);
        check(back.getToken() == 42L && back.getFromLat() == 30.0 && back.getFromLon() == -97.0 && back.getToLat() == 31.0
                && back.getToLon() == -97.5, "the token and both ends read back");
        check(back.getStartBearing() != null && back.getStartBearing() == 123.0, "and the bearing");
        check(back.getOptions().equals(options), "and every routing option: " + back.getOptions());
        sameRoute(back.getRoute(), request.getRoute(), "and the route, names and timings included");
        PreviewRequest noBearing = new PreviewRequest(1L, 30.0, -97.0, 31.0, -97.5, null, new RouteOptions(), sample());
        P.writeRequest(file, noBearing);
        check(P.readRequest(file).getStartBearing() == null, "no bearing reads back as none");
        // Since version 7: seven flags, then the top speed, the time adjustment and the toll saving.
        P.writeRequest(file, request);
        byte[] bytes = Files.readAllBytes(file.toPath());
        java.nio.ByteBuffer raw = java.nio.ByteBuffer.wrap(bytes);
        check(raw.getInt(0) == 9, "a request is version 9: " + raw.getInt(0));
        byte[] flags = Arrays.copyOfRange(bytes, 4 + 8 + 5 * 8, 4 + 8 + 5 * 8 + 7);
        check(Arrays.equals(flags, new byte[] {1, 0, 1, 0, 1, 0, 0}) && raw.getInt(4 + 8 + 5 * 8 + 7) == 105
                && raw.getInt(4 + 8 + 5 * 8 + 11) == 10 && raw.getInt(4 + 8 + 5 * 8 + 15) == 25,
                "with seven flags before the speed, percentage and toll saving: " + Arrays.toString(flags));
        bytes[3] = 6;
        Files.write(file.toPath(), bytes);
        try {
            P.readRequest(file);
            check(false, "a version 6 request, with no toll saving, is not misread");
        } catch (IOException expected) {
            check(true, "a version 6 request is refused");
        }
    }

    private static void aChoiceReadsBackWhole(File work) throws IOException {
        File file = P.choiceFile(work);
        P.writeChoice(file, 7L, sample());
        Pair<Long, Route> back = P.readChoice(file);
        check(back.getFirst() == 7L, "the choice names its token");
        sameRoute(back.getSecond(), sample(), "and carries the route whole");
        Route untimed = new Route(new double[] {30.0, 30.01}, new double[] {-97.0, -97.0}, 1112, 60,
                new int[0], new int[0], new int[0]);
        P.writeChoice(file, 8L, untimed);
        check(P.readChoice(file).getSecond().getPointSeconds().length == 0, "a route with no point times reads back with none");
        // 0.11: each stretch's kind of road and the time adjustment cross the file, for the learned pace.
        Route kinds = new Route(new double[] {30.0, 30.01}, new double[] {-97.0, -97.0}, 1112, 66, new int[0], new int[0],
                new int[0], new float[] {0f, 66f}, new int[0], new String[0], 121, null, 0, false, new ExitSign[0],
                new byte[] {13, 0}, 1.1);
        P.writeChoice(file, 10L, kinds);
        Route kindsBack = P.readChoice(file).getSecond();
        check(Arrays.equals(kindsBack.getPaceClasses(), new byte[] {13, 0}) && Math.abs(kindsBack.getTimeScale() - 1.1) < 1e-12,
                "a route's kinds of road and time adjustment read back");
        check(P.readChoice(writeAndRead(file, untimed)).getSecond().getPaceClasses().length == 0, "a route with none reads back with none");
    }

    private static void aStrangeFileIsRefused(File work) throws IOException {
        File file = new File(work, "strange.bin");
        Files.write(file.toPath(), new byte[] {0, 0, 0, 9, 1, 2, 3});
        check(refused(file), "another version is refused, not misread");
        P.writeChoice(file, 1L, sample());
        byte[] bytes = Files.readAllBytes(file.toPath());
        Files.write(file.toPath(), Arrays.copyOf(bytes, bytes.length / 2));
        check(refused(file), "a file cut short is refused");
        // A count that says two billion points.
        byte[] huge = Arrays.copyOf(bytes, bytes.length);
        huge[12] = 0x7F;
        Files.write(file.toPath(), huge);
        check(refused(file), "an impossible count is refused before anything is allocated");
    }

    private static boolean refused(File file) {
        try {
            P.readChoice(file);
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    private static void anOptionIsNamedForItsLongestRoad() {
        check("Main Street".equals(P.via(sample())), "the one named stretch names it");
        // Short named start, long named middle: the long one wins.
        Route route = new Route(new double[] {30.0, 30.001, 30.05, 30.051}, new double[] {-97, -97, -97, -97}, 5700, 300,
                new int[] {1, 2}, new int[] {0, 0}, new int[] {2, 5}, new float[0],
                new int[] {0, 1, 2}, new String[] {"Driveway Lane", "I 35", "Driveway Lane"}, 121);
        check("I 35".equals(P.via(route)), "the road driven furthest names the route: " + P.via(route));
        Route mainRoute = new Route(new double[] {30.0, 30.05}, new double[] {-97, -97}, 5600, 300,
                new int[0], new int[0], new int[0], new float[0], new int[] {0}, new String[] {"I 35"}, 121);
        check("Driveway Lane".equals(P.via(route, List.of(mainRoute))), "an alternative is named for the road the others do not use");
        check("I 35".equals(P.via(mainRoute, List.of(route))), "and falls back to its longest road when all are shared");
        Route unnamed = new Route(new double[] {30.0, 30.01}, new double[] {-97.0, -97.0}, 1112, 60, new int[0], new int[0], new int[0]);
        check(P.via(unnamed) == null, "a route the map names nothing of has no via");
    }

    private static void theSameRoadsAreTheSameRoute() {
        Route a = sample();
        Route shifted = new Route(new double[] {30.0, 30.01, 30.02}, new double[] {-97.001, -97.001, -97.001}, 2224, 120,
                new int[0], new int[0], new int[0]);
        check(P.shared(a, a) == 1.0 && P.duplicate(a, List.of(a)), "a route is a duplicate of itself");
        check(P.shared(shifted, a) == 0.0 && !P.duplicate(shifted, List.of(a)), "a parallel road is not");
        check(!P.duplicate(a, List.of()), "nothing offered, nothing duplicated");
    }

    private static void theBoxHoldsEveryRoute() {
        Route east = new Route(new double[] {29.5, 30.5}, new double[] {-96.0, -95.5}, 1, 1, new int[0], new int[0], new int[0]);
        double[] box = P.bounds(List.of(sample(), east));
        check(box[0] == 29.5 && box[1] == -97.0 && box[2] == 30.5 && box[3] == -95.5, "south, west, north, east: " + Arrays.toString(box));
    }

    private static void aTripAsksForItsOwnTrip() {
        List<Nogo> points = List.of(new Nogo(30.5, -97.2, 8.0, 0.5));
        PreviewRequest request = new PreviewRequest(1L, 30.0, -97.0, 31.0, -97.5, 90.0, new RouteOptions(), sample(), points);
        RouteRequest best = request.best();
        check(best.getFromLat() == 30.0 && best.getToLat() == 31.0 && best.getStartBearing() == 90.0 && best.getViaLat() == null
                && best.getOptions().equals(new RouteOptions()) && best.getNogos().equals(points), "the best route over the same trip");
        RouteRequest through = request.through(30.5, -97.2);
        check(through.getViaLat() == 30.5 && through.getViaLon() == -97.2 && through.getStartBearing() == 90.0
                && through.getNogos().equals(points), "and through a point, the same trip besides");
    }

    /** A trip due north: the fan's points lie west and east of the line, at each fraction along it. */
    private static void theFanReachesBothSides() {
        PreviewRequest north = new PreviewRequest(1L, 30.0, -97.0, 31.0, -97.0, null, new RouteOptions(), sample());
        List<double[]> fan = AlternativeFinder.Companion.fan(north);
        check(fan.size() == AlternativeFinder.Companion.getFAN_FRACTIONS().size() * AlternativeFinder.Companion.getFAN_OFFSETS().size(),
                "one point per fraction and offset: " + fan.size());
        long west = fan.stream().filter(p -> p[1] < -97.0).count();
        long east = fan.stream().filter(p -> p[1] > -97.0).count();
        check(west == east && west == fan.size() / 2, "as many west of the line as east: " + west + "/" + east);
        double furthest = fan.stream().mapToDouble(p -> Math.abs(p[1] + 97.0)).max().orElse(0);
        // A quarter of 111 km is about 28 km: 0.29° of longitude at 30.5° north.
        check(Math.abs(furthest - 0.289) < 0.01, "the furthest a quarter of the trip's length aside: " + furthest);
        check(fan.stream().allMatch(p -> p[0] > 30.3 && p[0] < 30.7), "and all between 35% and 65% of the way");
    }

    /**
     * A trip of 22 km across the antimeridian, east and then west: the fan lies about the
     * short way between them, not round the world, a quarter of the trip aside at most, and
     * each point on its own side, right of the way east being south.
     */
    private static void theFanCrossesTheAntimeridian() {
        double length = RouteFollower.Companion.distance(10.0, 0.0, 10.0, 0.2);
        List<Double> offsets = AlternativeFinder.Companion.getFAN_OFFSETS();
        for (double[] ends : new double[][] {{179.9, -179.9}, {-179.9, 179.9}}) {
            boolean east = ends[0] > 0;
            PreviewRequest trip = new PreviewRequest(1L, 10.0, ends[0], 10.0, ends[1], null, new RouteOptions(), sample());
            List<double[]> fan = AlternativeFinder.Companion.fan(trip);
            double furthest = 0;
            boolean sides = true;
            for (int k = 0; k < fan.size(); k++) {
                double[] p = fan.get(k);
                double fromMiddle = RouteFollower.Companion.distance(10.0, 180.0, p[0], 180.0 + RouteGrid.Companion.longitudeDifference(180.0, p[1]));
                furthest = Math.max(furthest, p[1] < -180.0 || p[1] > 180.0 ? Double.POSITIVE_INFINITY : fromMiddle);
                boolean right = east ? p[0] < 10.0 : p[0] > 10.0;
                sides &= right == offsets.get(k % offsets.size()) > 0;
            }
            String way = east ? "east" : "west";
            check(furthest < length / 2, "going " + way + ", every point near the middle of the short way: " + furthest + " m of a " + length + " m trip");
            check(sides, "and each on its own side of the way " + way);
        }
    }

    /**
     * About 102 km due north, and an alternative that swaps one 4.4 km stretch for a corridor
     * 4 km east: 12% of the trip on road of its own, though 88% of its points are the best
     * route's, which a rule of 80% shared took for the same route. The finder's answer is all
     * the preview shows, and the car screen's search must give it too, beside traffic's way
     * round, which shares as much; a corridor the way round already drives is not a bubble.
     */
    private static void aCorridorSharingMostPointsReachesBothScreens() {
        double[][] way = new double[24][];
        for (int i = 0; i < way.length; i++) way[i] = new double[] {30.0 + i * 0.04, -97.0};
        Route best = line(way, 4000);
        Route corridor = line(swap(way, 11, -96.9583), 4300);
        Route aroundWest = line(swap(way, 17, -97.0417), 4200);
        double own = P.ownMetres(corridor, List.of(best)) / best.getDistanceM();
        check(P.shared(corridor, best) > RoutePreview.DUPLICATE_SHARE && own > 0.11 && own < 0.13,
                "88% of its points the best route's, 12% of the trip its own: " + P.shared(corridor, best) + ", " + own);
        PreviewRequest trip = new PreviewRequest(1L, 30.0, -97.0, way[23][0], -97.0, null, new RouteOptions(), best);

        List<Route> previewed = new ArrayList<>();
        String failure = new AlternativeFinder(new TwoAnswers(best, corridor), trip, RoutePlanner.MAX_RUNNING_MS, e -> kotlin.Unit.INSTANCE, () -> false)
                .find(r -> { previewed.add(r); return kotlin.Unit.INSTANCE; });
        check(failure == null && previewed.size() == 1 && previewed.get(0) == corridor, "the preview is given it: " + previewed.size());

        List<Route> rounds = new ArrayList<>();
        List<Route> bubbles = new ArrayList<>();
        search(new TwoAnswers(best, corridor), trip, false, rounds, bubbles);
        check(rounds.isEmpty() && bubbles.size() == 1 && bubbles.get(0) == corridor, "and so is the car screen: " + bubbles.size());

        PreviewRequest jammed = new PreviewRequest(1L, 30.0, -97.0, way[23][0], -97.0, null, new RouteOptions(), best,
                List.of(new Nogo(30.7, -97.0, 8.0, 0.5)));
        search(new TwoAnswers(aroundWest, corridor), jammed, true, rounds, bubbles);
        check(P.shared(aroundWest, best) > RoutePreview.DUPLICATE_SHARE && rounds.size() == 1
                && Arrays.equals(rounds.get(0).getLongitudes(), aroundWest.getLongitudes()) && rounds.get(0).getVia() != null,
                "traffic's way round, as much the best route's, is given, through a point of its own: " + rounds.size());
        check(bubbles.size() == 1 && bubbles.get(0) == corridor, "and the corridor beside it: " + bubbles.size());

        search(new TwoAnswers(corridor, corridor), jammed, true, rounds, bubbles);
        check(rounds.size() == 1 && bubbles.isEmpty(), "a corridor the way round drives is not a bubble as well: " + bubbles.size());
    }

    /** About 102 km due north, and a corridor 4 km east of one 4.4 km stretch: [best, corridor]. */
    private static Route[] northAndACorridor() {
        double[][] way = new double[24][];
        for (int i = 0; i < way.length; i++) way[i] = new double[] {30.0 + i * 0.04, -97.0};
        return new Route[] {line(way, 4000), line(swap(way, 11, -96.9583), 4300)};
    }

    /**
     * A road lookup that throws, as OsmAnd does on a map tile that will not read, costs its
     * own fan point only: the corridor found through the point before it is still offered,
     * every later point is still tried, and the failure is said.
     */
    private static void aLookupThatThrowsKeepsTheCandidatesFound() {
        Route[] routes = northAndACorridor();
        Route best = routes[0];
        Route corridor = routes[1];
        PreviewRequest trip = new PreviewRequest(1L, 30.0, -97.0, best.getLatitudes()[best.getPoints() - 1], -97.0, null,
                new RouteOptions(), best);
        int[] lookups = {0};
        RouteEngine flaky = new RouteEngine() {
            @Override
            public Route compute(RouteRequest request, long maxRunningMs, Function1<? super SearchHandle, kotlin.Unit> started) {
                return request.getViaLat() == null ? best : corridor;
            }

            @Override
            public double[] majorRoadNear(double lat, double lon) {
                if (++lookups[0] > 1) throw new IllegalStateException("a map tile would not read");
                return new double[] {lat, lon};
            }
        };
        List<Route> previewed = new ArrayList<>();
        String failure = new AlternativeFinder(flaky, trip, RoutePlanner.MAX_RUNNING_MS, e -> kotlin.Unit.INSTANCE, () -> false)
                .find(r -> { previewed.add(r); return kotlin.Unit.INSTANCE; });
        check(previewed.size() == 1 && previewed.get(0) == corridor, "the corridor found before the throw is still offered: " + previewed.size());
        check(lookups[0] == AlternativeFinder.Companion.fan(trip).size(), "every later fan point still tried: " + lookups[0]);
        check(failure != null && failure.contains("a map tile would not read"), "and the failure said: " + failure);
    }

    /**
     * The preview closing while a road lookup reads its tiles: no search starts after it.
     * Closing after the last check but before the engine hands out its search: that search
     * is stopped as it arrives, as the routing thread stops one a newer request supersedes.
     */
    private static void aCancelDuringALookupStartsNoSearch() {
        Route[] routes = northAndACorridor();
        Route best = routes[0];
        Route corridor = routes[1];
        PreviewRequest trip = new PreviewRequest(1L, 30.0, -97.0, best.getLatitudes()[best.getPoints() - 1], -97.0, null,
                new RouteOptions(), best);
        boolean[] closed = {false};
        int[] searches = {0};
        RouteEngine closing = new RouteEngine() {
            @Override
            public Route compute(RouteRequest request, long maxRunningMs, Function1<? super SearchHandle, kotlin.Unit> started) {
                searches[0]++;
                return corridor;
            }

            @Override
            public double[] majorRoadNear(double lat, double lon) {
                closed[0] = true;
                return new double[] {lat, lon};
            }
        };
        List<Route> previewed = new ArrayList<>();
        String failure = new AlternativeFinder(closing, trip, RoutePlanner.MAX_RUNNING_MS, e -> kotlin.Unit.INSTANCE, () -> closed[0])
                .find(r -> { previewed.add(r); return kotlin.Unit.INSTANCE; });
        check(searches[0] == 0 && previewed.isEmpty() && failure == null, "closed during the lookup, no search after it: " + searches[0]);

        boolean[] gone = {false};
        boolean[] stopped = {false};
        List<SearchHandle> handed = new ArrayList<>();
        RouteEngine late = new RouteEngine() {
            @Override
            public Route compute(RouteRequest request, long maxRunningMs, Function1<? super SearchHandle, kotlin.Unit> started) {
                searches[0]++;
                gone[0] = true;
                started.invoke((SearchHandle) () -> stopped[0] = true);
                return corridor;
            }
        };
        new AlternativeFinder(late, trip, RoutePlanner.MAX_RUNNING_MS, h -> { handed.add(h); return kotlin.Unit.INSTANCE; }, () -> gone[0])
                .find(r -> { previewed.add(r); return kotlin.Unit.INSTANCE; });
        check(searches[0] == 1 && handed.size() == 1 && stopped[0], "a search handed out after the close is stopped at once");
        check(previewed.isEmpty(), "and nothing is offered");
    }

    /** [AlternativeSearch.find] over [engine], its way round into [rounds] and its bubbles into [bubbles], both emptied first. */
    private static void search(RouteEngine engine, PreviewRequest trip, boolean aroundTraffic, List<Route> rounds, List<Route> bubbles) {
        rounds.clear();
        bubbles.clear();
        String failure = AlternativeSearch.INSTANCE.find(engine, trip, aroundTraffic, RoutePlanner.MAX_RUNNING_MS, e -> kotlin.Unit.INSTANCE,
                () -> false, r -> { rounds.add(r); return kotlin.Unit.INSTANCE; }, r -> { bubbles.add(r); return kotlin.Unit.INSTANCE; });
        check(failure == null, "no search failed: " + failure);
    }

    /** [way] with its leg from [at] to the next replaced by three: out to longitude [lon], along, and back. */
    private static double[][] swap(double[][] way, int at, double lon) {
        List<double[]> points = new ArrayList<>();
        for (int i = 0; i < way.length; i++) {
            points.add(way[i]);
            if (i == at) {
                points.add(new double[] {way[at][0], lon});
                points.add(new double[] {way[at + 1][0], lon});
            }
        }
        return points.toArray(new double[0][]);
    }

    /** A stand-in engine: [plain] for the best route over the trip, [through] for any route through a point. */
    private static final class TwoAnswers implements RouteEngine {
        private final Route plain;
        private final Route through;

        TwoAnswers(Route plain, Route through) {
            this.plain = plain;
            this.through = through;
        }

        @Override
        public Route compute(RouteRequest request, long maxRunningMs, Function1<? super SearchHandle, kotlin.Unit> started) {
            return request.getViaLat() == null ? plain : through;
        }
    }

    /**
     * The grid against a scan of every point, at places about a route that crosses the
     * antimeridian and comes back, with radii under and over its cell: the same nearest
     * distance every time, and "near" exactly when the scan has a point under the radius.
     */
    private static void theGridAnswersAsAScanWould() {
        int n = 2_000;
        double[] lats = new double[n];
        double[] lons = new double[n];
        for (int i = 0; i < n; i++) {
            lats[i] = 60.0 + 0.5 * Math.sin(i / 100.0);
            double lon = 179.0 + i * 0.001;
            lons[i] = lon > 180.0 ? lon - 360.0 : lon;
        }
        Route route = new Route(lats, lons, 1, 1, new int[0], new int[0], new int[0]);
        RouteGrid grid = new RouteGrid(route, 1_000.0);
        Random random = new Random(7);
        int wrong = 0;
        int hits = 0;
        for (int q = 0; q < 2_000; q++) {
            int k = random.nextInt(n);
            double lat = lats[k] + (random.nextDouble() - 0.5) * 0.06;
            double lon = lons[k] + (random.nextDouble() - 0.5) * 0.12;
            lon = lon > 180.0 ? lon - 360.0 : lon < -180.0 ? lon + 360.0 : lon;
            double radius = 100.0 + random.nextDouble() * 2_900.0;
            double scan = Double.POSITIVE_INFINITY;
            for (int i = 0; i < n; i++) {
                scan = Math.min(scan, RouteFollower.Companion.distance(lat, lon, lats[i], lon + RouteGrid.Companion.longitudeDifference(lon, lons[i])));
            }
            if (scan < radius) hits++;
            if (grid.nearest(lat, lon, radius) != (scan < radius ? scan : Double.POSITIVE_INFINITY) || grid.near(lat, lon, radius) != scan < radius) wrong++;
        }
        check(wrong == 0 && hits > 200 && hits < 1_800, "the grid answers as the scan does: " + wrong + " wrong, " + hits + " near");
        check(grid.near(lats[1_000], -179.9999, 100.0), "a place just east of the antimeridian is near the route's point just west of it");
    }

    /**
     * Anchoring on two 20,000-point routes 200 km long that share all but a stretch: the
     * route on show asked through its grid, not 400 million distances, so quick; and a cancel
     * part way gives nothing and stops there, before or after a point is found.
     */
    private static void anchoringALongRouteIsQuickAndStops() {
        int n = 20_000;
        double[] lats = new double[n];
        double[] lons = new double[n];
        double[] detourLons = new double[n];
        for (int i = 0; i < n; i++) {
            lats[i] = 30.0 + i * 0.00009;
            lons[i] = -97.0;
            // 100 points, about 900 m, 5.7 km east of the rest.
            detourLons[i] = i >= 9_950 && i < 10_050 ? -96.94 : -97.0;
        }
        byte[] classes = new byte[n];
        Arrays.fill(classes, PaceRoad.INSTANCE.code(PaceRoad.MAJOR, PaceRoad.RURAL));
        Route best = new Route(lats, lons, 200_000, 7_200, new int[0], new int[0], new int[0]);
        Route same = new Route(lats, lons, 200_000, 7_200, new int[0], new int[0], new int[0], new float[0], new int[0], new String[0],
                121, null, 0, false, new ExitSign[0], classes, 1.0);
        Route detour = new Route(lats, detourLons, 200_000, 7_300, new int[0], new int[0], new int[0], new float[0], new int[0], new String[0],
                121, null, 0, false, new ExitSign[0], classes, 1.0);
        double minimum = AlternativeFinder.Companion.minimumDeviation(best);
        double[] near = {lats[10_000], -96.9};
        long start = System.nanoTime();
        RouteGrid grid = new RouteGrid(best, minimum);
        double[] none = AlternativeFinder.Companion.anchor(same, grid, near, minimum);
        double[] at = AlternativeFinder.Companion.anchor(detour, grid, near, minimum);
        long ms = (System.nanoTime() - start) / 1_000_000L;
        check(none == null, "a route on the one on show throughout has no corridor of its own");
        check(at != null && at[0] == lats[10_000] && at[1] == -96.94, "the detour's point nearest the fan point is the anchor");
        check(ms < 2_000, "both quickly, where a scan of every point took seconds: " + ms + " ms");
        int[] asked = {0};
        check(AlternativeFinder.Companion.anchor(detour, grid, near, minimum, () -> ++asked[0] > 5) == null && asked[0] == 6,
                "cancelled before the detour, nothing, and no more asked: " + asked[0]);
        int[] late = {0};
        check(AlternativeFinder.Companion.anchor(detour, grid, near, minimum, () -> ++late[0] > 10) == null
                && late[0] == 11 && 10 * AlternativeFinder.CANCEL_STRIDE > 10_050, "cancelled after it, nothing either: " + late[0]);
    }

    /**
     * A route through [waypoints], timed at [seconds], with a point every 1/50 of each leg:
     * two routes over the same leg share every point of it, as two routes over one road do.
     * Named [name] from the end of its first leg on, when one is given.
     */
    private static Route line(double[][] waypoints, int seconds, String... name) {
        List<double[]> points = new ArrayList<>();
        for (int w = 0; w + 1 < waypoints.length; w++) {
            for (int k = 0; k < 50; k++) {
                double t = k / 50.0;
                points.add(new double[] {
                    waypoints[w][0] + (waypoints[w + 1][0] - waypoints[w][0]) * t,
                    waypoints[w][1] + (waypoints[w + 1][1] - waypoints[w][1]) * t,
                });
            }
        }
        points.add(waypoints[waypoints.length - 1]);
        double[] lats = new double[points.size()];
        double[] lons = new double[points.size()];
        double metres = 0;
        for (int i = 0; i < points.size(); i++) {
            lats[i] = points.get(i)[0];
            lons[i] = points.get(i)[1];
            if (i > 0) metres += RouteFollower.Companion.distance(lats[i - 1], lons[i - 1], lats[i], lons[i]);
        }
        if (name.length == 0) return new Route(lats, lons, (int) metres, seconds, new int[0], new int[0], new int[0]);
        return new Route(lats, lons, (int) metres, seconds, new int[0], new int[0], new int[0], new float[0],
                new int[] {0, 50}, new String[] {null, name[0]}, 121);
    }

    /**
     * Ways north out of one town, all on the same first 10 km: the best, one through a
     * corridor 20 km east and one 20 km west; and four not to offer: the east corridor
     * again with a kilometre's bend, the best route with one, one far too slow, and one by
     * the east corridor's road that leaves it for another way to the end.
     */
    private static void aDifferentCorridorIsOfferedAndARepeatIsNot() {
        double[] start = {30.0, -97.0};
        double[] out = {30.09, -97.0};
        double[] end = {31.0, -97.0};
        Route best = line(new double[][] {start, out, {30.5, -97.0}, {30.51, -97.0}, {30.9, -97.0}, end}, 3600);
        Route east = line(new double[][] {start, out, {30.5, -96.8}, {30.51, -96.8}, {30.9, -97.0}, end}, 3900, "East Road");
        Route west = line(new double[][] {start, out, {30.5, -97.2}, {30.9, -97.0}, end}, 4000, "West Road");
        Route eastAgain = line(new double[][] {start, out, {30.5, -96.8}, {30.505, -96.81}, {30.51, -96.8}, {30.9, -97.0}, end}, 3950);
        Route bend = line(new double[][] {start, out, {30.5, -97.0}, {30.505, -97.01}, {30.51, -97.0}, {30.9, -97.0}, end}, 3700);
        Route slow = line(new double[][] {start, out, {30.5, -97.5}, {30.9, -97.0}, end}, 3600 + 1800);
        Route eastThenOff = line(new double[][] {start, out, {30.5, -96.8}, {30.51, -96.8}, {30.95, -96.7}, end}, 3920, "East Road");
        List<Route> chosen = AlternativeFinder.Companion.choose(best, List.of(slow, west, bend, eastAgain, eastThenOff, east));
        check(chosen.size() == 2 && chosen.get(0) == east && chosen.get(1) == west,
                "the east and the west corridor, fastest first, although both share the way out: " + chosen.size());
        check(!chosen.contains(eastAgain), "a corridor already offered is not offered twice");
        check(!chosen.contains(bend), "nor is the best route with a bend in it");
        check(!chosen.contains(slow), "nor a way half an hour slower on an hour's trip");
        check(!chosen.contains(eastThenOff), "nor another way by the same main road, though it ends on roads of its own");
    }

    private static void aTurnBackIsSeenAndAStraightIsNot() {
        // North 1 km along a meridian, then back south: the via point at the far end.
        double[] lats = new double[21];
        double[] lons = new double[21];
        for (int i = 0; i <= 10; i++) lats[i] = 30.0 + i * 0.0009;
        for (int i = 11; i <= 20; i++) lats[i] = 30.009 - (i - 10) * 0.0009;
        Arrays.fill(lons, -97.0);
        Route outAndBack = new Route(lats, lons, 2000, 100, new int[0], new int[0], new int[0]);
        check(AlternativeFinder.Companion.uTurnAt(outAndBack, 30.009, -97.0), "driving in and back out is a U-turn");
        double[] north = new double[21];
        for (int i = 0; i <= 20; i++) north[i] = 30.0 + i * 0.0009;
        Route straight = new Route(north, lons.clone(), 2000, 100, new int[0], new int[0], new int[0]);
        check(!AlternativeFinder.Companion.uTurnAt(straight, 30.009, -97.0), "passing straight through is not");
        // A right-angle turn at the via point is an ordinary turn.
        double[] cornerLats = new double[21];
        double[] cornerLons = new double[21];
        for (int i = 0; i <= 10; i++) { cornerLats[i] = 30.0 + i * 0.0009; cornerLons[i] = -97.0; }
        for (int i = 11; i <= 20; i++) { cornerLats[i] = 30.009; cornerLons[i] = -97.0 + (i - 10) * 0.00104; }
        Route corner = new Route(cornerLats, cornerLons, 2000, 100, new int[0], new int[0], new int[0]);
        check(!AlternativeFinder.Companion.uTurnAt(corner, 30.009, -97.0), "a right-angle turn is not");
        RouteGrid straightGrid = new RouteGrid(straight, 1_000.0);
        check(Math.abs(straightGrid.nearest(30.009, -96.99, 2_000.0) - 961) < 15,
                "the grid's nearest is the distance to the nearest point: " + straightGrid.nearest(30.009, -96.99, 2_000.0));
        check(straightGrid.nearest(30.009, -96.99, 900.0) == Double.POSITIVE_INFINITY && !straightGrid.near(30.009, -96.99, 900.0),
                "and there is none nearer than that");
        check(AlternativeFinder.Companion.minimumDeviation(sample()) == 1000.0, "a short trip still needs a kilometre off");
        Route far = new Route(new double[] {30, 31}, new double[] {-97, -97}, 300_000, 1, new int[0], new int[0], new int[0]);
        check(AlternativeFinder.Companion.minimumDeviation(far) == 6000.0, "a long one 2% of it");
        check(new RouteRequest(30.0, -97.0, 31.0, -97.5, null, new RouteOptions(), 30.5, -97.2).getViaLat() == 30.5,
                "a request carries its via point");
        try {
            new RouteRequest(30.0, -97.0, 31.0, -97.5, null, new RouteOptions(), 30.5, null);
            check(false, "half a via point is refused");
        } catch (IllegalArgumentException expected) {
            check(true, "half a via point is refused");
        }
    }

    private static void aViaPointCrossesTheFile(File work) throws IOException {
        Route viaRoute = new Route(new double[] {30.0, 30.01}, new double[] {-97.0, -97.0}, 1112, 60, new int[0], new int[0],
                new int[0], new float[] {0f, 60f}, new int[0], new String[0], 121, new double[] {30.005, -97.001});
        File file = P.choiceFile(work);
        P.writeChoice(file, 9L, viaRoute);
        Route back = P.readChoice(file).getSecond();
        check(back.getVia() != null && back.getVia()[0] == 30.005 && back.getVia()[1] == -97.001, "the via point crosses the file");
        check(viaRoute.withTimeScale(1.1).getVia() == viaRoute.getVia(), "and survives scaling");
        P.writeChoice(file, 9L, sample());
        check(P.readChoice(file).getSecond().getVia() == null, "a route with none reads back with none");

        // P9 (review): whether traffic shaped a route, and whether it goes through a closure,
        // cross the file, so "Traffic © HERE" is still owed after a restart.
        Route shaped = new Route(new double[] {30.0, 30.01}, new double[] {-97.0, -97.0}, 1112, 60, new int[0], new int[0],
                new int[0], new float[] {0f, 60f}, new int[0], new String[0], 121, null, 12, true);
        P.writeChoice(file, 9L, shaped);
        Route shapedBack = P.readChoice(file).getSecond();
        check(shapedBack.getTrafficShaped() && shapedBack.getClosuresOpened(), "a traffic-shaped route through a closure reads back as one");
        check(!P.readChoice(writeAndRead(file, sample())).getSecond().getTrafficShaped(), "one without reads back without");
        // A version 2 file, written before P9 (the same bytes less the two flags, and less
        // version 5's road classes flag and time scale, version 8's count of speed limits and
        // version 9's lanes flag), is still read.
        P.writeChoice(file, 9L, shaped);
        byte[] bytes = Files.readAllBytes(file.toPath());
        byte[] old = Arrays.copyOf(bytes, bytes.length - 2 - 1 - 8 - 4 - 1);
        old[3] = 2;
        Files.write(file.toPath(), old);
        Route oldBack = P.readChoice(file).getSecond();
        check(!oldBack.getTrafficShaped() && !oldBack.getClosuresOpened() && oldBack.getDistanceM() == 1112,
                "a version 2 file reads back, without the flags it never had");
    }

    private static File writeAndRead(File file, Route route) throws IOException {
        P.writeChoice(file, 9L, route);
        return file;
    }

    /**
     * NavigationFile: the destination, its label and source, the via point and the route
     * read back whole; with no route, just the destination; a strange file is refused.
     */
    private static void theNavigationIsSavedAndReadBack(File work) throws IOException {
        File file = NavigationFile.INSTANCE.file(work);
        NavigationFile.Saved saved = new NavigationFile.Saved(1234L, new Destination(30.5, -97.6, "Home"),
                DestinationSource.FAVORITE, new double[] {30.3, -97.65}, sample());
        NavigationFile.INSTANCE.write(file, saved);
        NavigationFile.Saved back = NavigationFile.INSTANCE.read(file);
        check(back.getSavedAtMillis() == 1234L && back.getDestination().getLatitude() == 30.5
                && back.getDestination().getLongitude() == -97.6 && "Home".equals(back.getDestination().getLabel()),
                "the destination and its label read back");
        check(back.getSource() == DestinationSource.FAVORITE, "and where it came from");
        check(back.getVia() != null && back.getVia()[0] == 30.3, "and the via point");
        check(back.getRoute() != null, "and the route");
        sameRoute(back.getRoute(), sample(), "whole");
        NavigationFile.INSTANCE.write(file, new NavigationFile.Saved(5L, new Destination(30.5, -97.6, null),
                DestinationSource.TYPED, null, null));
        NavigationFile.Saved bare = NavigationFile.INSTANCE.read(file);
        check(bare.getRoute() == null && bare.getVia() == null && bare.getDestination().getLabel() == null,
                "a destination waiting for a route saves on its own");
        Files.write(file.toPath(), new byte[] {0, 0, 0, 1, 0, 0});
        try {
            NavigationFile.INSTANCE.read(file);
            check(false, "an old or broken file is refused");
        } catch (IOException expected) {
            check(true, "an old or broken file is refused");
        }
    }

    private static void theRestOfARouteIsARouteOfItsOwn() {
        // Four points north, 60 s apart, a maneuver at 1 and at 3, roads from 0 and 2.
        Route route = new Route(new double[] {30.0, 30.01, 30.02, 30.03}, new double[] {-97, -97, -97, -97}, 3336, 180,
                new int[] {1, 3}, new int[] {0, 2}, new int[] {2, 5}, new float[] {0f, 60f, 120f, 180f},
                new int[] {0, 2}, new String[] {"A Street", "B Road"}, 121, new double[] {30.02, -97.0});
        Route rest = route.remainder(2);
        check(rest.getPoints() == 2 && rest.getLatitudes()[0] == 30.02, "it starts at the point given");
        check(rest.getSeconds() == 60 && rest.getPointSeconds()[0] == 0f && rest.getPointSeconds()[1] == 60f,
                "with times counted from there");
        check(Math.abs(rest.getDistanceM() - 1112) <= 2, "and its own length: " + rest.getDistanceM());
        check(rest.getManeuverIndices().length == 1 && rest.getManeuverIndices()[0] == 1 && rest.getExitNumbers()[0] == 2,
                "keeping only the maneuvers ahead, renumbered");
        check(rest.getRoadStarts().length == 1 && rest.getRoadStarts()[0] == 0 && "B Road".equals(rest.getRoadNames()[0]),
                "and the road it is on");
        check(rest.getVia() != null, "and its via point");
        check(route.remainder(0) == route, "from the start it is the route itself");
        check(route.remainder(10).getPoints() == 2, "past the end it is the last segment");
    }

    private static void anAlternativeSaysHowMuchLonger() {
        Route ahead = new Route(new double[] {30.0, 30.01, 30.02, 30.03}, new double[] {-97, -97, -97, -97}, 3336, 600,
                new int[0], new int[0], new int[0]);
        // Shares the first point, leaves to the east, comes back at the last.
        Route other = new Route(new double[] {30.0, 30.01, 30.02, 30.03}, new double[] {-97, -96.99, -96.99, -97}, 3600, 960,
                new int[0], new int[0], new int[0]);
        LiveAlternative a = LiveAlternative.Companion.of(1L, ahead, other);
        check(a != null && a.getDeltaSeconds() == 360 && "+6 min".equals(a.getLabel()), "six minutes longer says +6 min");
        check(a.getSplitLat() == 30.0 && a.getSplitLon() == -97.0, "it splits at the last point it shares");
        check(a.getLabelLon() == -96.99 && a.getLabelLat() == 30.02,
                "and its bubble sits a little way into the part it does not share: " + a.getLabelLat());
        check(LiveAlternative.Companion.of(2L, ahead, ahead) == null, "the same route is not an alternative");
        Route slow = new Route(other.getLatitudes(), other.getLongitudes(), 3600, 600 + 601, new int[0], new int[0], new int[0]);
        check(LiveAlternative.Companion.of(3L, ahead, slow) == null, "over ten minutes longer on a short trip is not shown");
        Route faster = new Route(other.getLatitudes(), other.getLongitudes(), 3600, 480, new int[0], new int[0], new int[0]);
        check("\u22122 min".equals(LiveAlternative.Companion.of(4L, ahead, faster).getLabel()), "a faster one says so");
        Route even = new Route(other.getLatitudes(), other.getLongitudes(), 3600, 620, new int[0], new int[0], new int[0]);
        check("same".equals(LiveAlternative.Companion.of(5L, ahead, even).getLabel()), "within half a minute is the same");
        check(LiveAlternative.Companion.worthShowing(3000, 14400), "on a four-hour trip up to an hour is shown");
        // A router's snapped start is between two nodes, so never a point of the other route:
        // it must not count as where the alternative leaves.
        Route snapped = new Route(new double[] {29.99995, 30.0, 30.01, 30.02, 30.03}, new double[] {-97, -97, -97, -96.99, -97},
                3336, 700, new int[0], new int[0], new int[0]);
        LiveAlternative s = LiveAlternative.Companion.of(6L, ahead, snapped);
        check(s != null && s.getSplitLat() == 30.01, "a snapped start is not the split; the last shared node is: " + (s == null ? null : s.getSplitLat()));
        check(s.getLabelLon() == -96.99, "and the bubble is on the road it does not share");
    }

    /**
     * Austin to Temple: the finder's alternatives each have road of their own, enough to be
     * another way, and none repeats an option or the best route.
     */
    private static void alternativesLeaveTheRoute(File austin, File waco) throws Exception {
        OsmAndRouter router = new OsmAndRouter(() -> List.of(OsmAndRouter.MapFile.of(austin), OsmAndRouter.MapFile.of(waco)));
        try {
            List<Route> found = new ArrayList<>();
            Route best = alternatives(router, 30.2672, -97.7431, 31.0982, -97.3428, found, "temple");
            check(found.size() >= 2 && found.size() <= RoutePreview.ALTERNATIVES, "two to four alternatives: " + found.size());
            List<Route> offered = new ArrayList<>(List.of(best));
            for (Route r : found) {
                check(P.ownMetres(r, offered) >= AlternativeFinder.Companion.novelMetres(best), "each another way: " + P.ownMetres(r, offered));
                check(r.getVia() != null, "through a via point, as a choice must be");
                check(r.getSeconds() <= best.getSeconds() + AlternativeFinder.Companion.maxExtraSeconds(best), "and not far slower");
                offered.add(r);
            }
        } finally {
            router.close();
        }
    }

    /** The route the router finds, then the finder's alternatives to it, timed and printed as one line. */
    private static Route alternatives(OsmAndRouter router, double fromLat, double fromLon, double toLat, double toLon,
            List<Route> found, String label) throws Exception {
        PreviewRequest shape = new PreviewRequest(1L, fromLat, fromLon, toLat, toLon, null, new RouteOptions(), sample());
        Route best = router.compute(shape.best(), RoutePlanner.MAX_RUNNING_MS, e -> kotlin.Unit.INSTANCE);
        PreviewRequest trip = new PreviewRequest(1L, fromLat, fromLon, toLat, toLon, null, new RouteOptions(), best);
        long start = System.nanoTime();
        String failure = new AlternativeFinder(router, trip, RoutePlanner.MAX_RUNNING_MS, e -> kotlin.Unit.INSTANCE, () -> false)
                .find(r -> { found.add(r); return kotlin.Unit.INSTANCE; });
        long ms = (System.nanoTime() - start) / 1_000_000L;
        check(failure == null, "no search failed: " + failure);
        StringBuilder line = new StringBuilder();
        for (Route r : found) line.append(" +").append((r.getSeconds() - best.getSeconds()) / 60).append("min/").append(P.via(r, List.of(best)));
        System.out.println("route-preview-test: " + label + " best=" + best.getSeconds() / 60 + "min found=" + line + " find_ms=" + ms);
        return best;
    }

    /** Austin to Round Rock: alternatives on the Austin map alone, and one crossing the choice file whole. */
    private static void realAlternativesAreOtherRoads(File work, File austin) throws Exception {
        OsmAndRouter router = new OsmAndRouter(() -> List.of(OsmAndRouter.MapFile.of(austin)));
        try {
            List<Route> found = new ArrayList<>();
            Route best = alternatives(router, 30.2672, -97.7431, 30.5083, -97.6789, found, "round-rock");
            check(!found.isEmpty(), "Round Rock has another way");
            check(found.stream().allMatch(r -> r.getSeconds() >= best.getSeconds()), "none faster than the best");
            Route last = found.get(found.size() - 1);
            check(last.getTopSpeedKmh() == 121 && last.getPoints() > 1, "timed at the chosen top speed");
            File file = P.choiceFile(work);
            P.writeChoice(file, 3L, last);
            sameRoute(P.readChoice(file).getSecond(), last, "a real alternative crosses the file whole");
        } finally {
            router.close();
        }
    }

    /**
     * Rockdale to Schertz, the trip that asked for this: the best route keeps to SH 130 and
     * I 35, and the alternatives must include MoPac rather than only roads east of Austin.
     */
    private static void rockdaleToSchertzOffersMoPac(File... maps) throws Exception {
        List<OsmAndRouter.MapFile> files = new ArrayList<>();
        for (File f : maps) files.add(OsmAndRouter.MapFile.of(f));
        OsmAndRouter router = new OsmAndRouter(() -> files);
        try {
            List<Route> found = new ArrayList<>();
            alternatives(router, 30.6555, -97.0014, 29.5522, -98.2697, found, "schertz");
            check(found.size() == RoutePreview.ALTERNATIVES, "four alternatives: " + found.size());
            check(found.stream().anyMatch(r -> Arrays.stream(r.getRoadNames()).anyMatch(n -> n != null && n.contains("Mopac"))),
                    "one of them by MoPac");
        } finally {
            router.close();
        }
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
