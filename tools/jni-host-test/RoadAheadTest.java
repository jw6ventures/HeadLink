// The re-route guard (docs/navigation.md, "Re-route guard"): a re-route while moving also
// routes through a point ahead on the road the vehicle is on, and the route the engine
// weighs as better (Route.searchCost, not free-flow seconds) is the one followed.
// RoadAhead and RoutePlanner are the classes the app runs; the engine is a stand-in whose
// two routes are timed and weighed as each check needs, so none of this needs a map.
//
// With a directory of OsmAnd's Texas maps as the argument (OBF_DIR) holding
// Us_texas_austin_northamerica.obf (and the San Antonio, Waco and Victoria maps if there),
// it also walks real roads with OsmAndRouter.roadAhead: SH 130 and I-35 southbound, each
// point driven to in about 5 km, and nothing from a slip road; with the San Antonio map,
// runs the guard over the SH 130 re-route to Schertz where the plain search took the
// longer way; and over a re-route on SH 130 to Mustang Ridge with a jam and then a closure
// on SH 130 between the vehicle and the point ahead, with toll roads avoided (SH 130 is
// tolled and faster in free flow) and with towns gone round: the guarded route is never
// weighed dearer than the engine's own, and never opens a closure the engine's own route
// keeps out of. A closure over the point ahead itself: the route through it opens the
// closure (or fails) rather than joining two legs on either side. And going round towns,
// the route through the guard's point, inside Round Rock, still pays for Round Rock as the
// engine's own route would, where a stop there would not.
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import com.jw6ventures.headlink.ExitSign;
import com.jw6ventures.headlink.Nogo;
import com.jw6ventures.headlink.OsmAndRouter;
import com.jw6ventures.headlink.RoadAhead;
import com.jw6ventures.headlink.Route;
import com.jw6ventures.headlink.RouteEngine;
import com.jw6ventures.headlink.RouteOptions;
import com.jw6ventures.headlink.RoutePlanner;
import com.jw6ventures.headlink.RouteRequest;
import com.jw6ventures.headlink.RouteResult;
import com.jw6ventures.headlink.RoutingException;
import com.jw6ventures.headlink.SearchHandle;
import kotlin.Unit;
import kotlin.jvm.functions.Function1;

public final class RoadAheadTest {
    private static int passed;

    /** A start, a destination 60 km south, and the point 5 km ahead the stand-in road gives. */
    private static final double FROM_LAT = 30.40;
    private static final double FROM_LON = -97.60;
    private static final double TO_LAT = 29.86;
    private static final double TO_LON = -97.60;
    private static final double[] AHEAD = {30.355, -97.60};

    public static void main(String[] args) throws Exception {
        theFasterRouteAlongTheRoadIsTaken();
        aSlowerRouteAlongTheRoadIsNot();
        aRouteAlreadyOnTheRoadCostsNoSecondSearch();
        onlyAMovingReRouteWithNoPointToKeepToIsGuarded();
        aFailedSecondSearchKeepsTheFirstRoute();
        aFailingLookupOrSearchOfAnyKindKeepsTheFirstRoute();
        aRouteFasterOnlyInFreeFlowIsNotTaken();
        aRouteOnlyThroughAClosureNeverReplacesOneOutOfThem();
        aPlainRequestIsNotGuarded();
        String dir = args.length > 0 ? args[0] : "";
        File austin = dir.isEmpty() ? null : Path.of(dir, "Us_texas_austin_northamerica.obf").toFile();
        String real;
        if (austin != null && austin.isFile()) {
            List<File> maps = new ArrayList<>(List.of(austin));
            for (String region : List.of("san-antonio", "waco", "victoria")) {
                File f = Path.of(dir, "Us_texas_" + region + "_northamerica.obf").toFile();
                if (f.isFile()) maps.add(f);
            }
            // Schertz, the drive's destination, is on the San Antonio map.
            boolean schertz = Path.of(dir, "Us_texas_san-antonio_northamerica.obf").toFile().isFile();
            OsmAndRouter router = router(maps);
            try {
                theRoadAheadFollowsTheRoadUnderTheVehicle(router);
                if (schertz) theGuardDoesNoWorseThanThePlainSearch(router);
                theGuardKeepsTheRequestsPricesAndClosures(router);
                aClosureOverThePointAheadIsNeverJumped(router);
                aTownRoundThePointAheadIsStillPriced(router);
            } finally {
                router.close();
            }
            real = "; real: roads walked ahead and priced re-routes over the Austin map"
                + (schertz ? ", the re-route to Schertz" : "; the re-route to Schertz skipped (needs Us_texas_san-antonio_northamerica.obf)");
        } else {
            real = "; skipped (OBF_DIR): the real roads need Us_texas_austin_northamerica.obf";
        }
        System.out.println("jni-host-test: ok " + passed + " re-route guard checks" + real);
    }

    /**
     * A stand-in: a straight route, [plain] seconds, or [through] seconds through a via
     * point. Each route is weighed at its seconds unless [plainCost] or [throughCost] say
     * otherwise (the request's prices, as OsmAnd's own cost has them).
     */
    private static final class Engine implements RouteEngine {
        final int plain;
        final int through;
        final double[] ahead;
        final boolean onTheRoad;
        final boolean failThrough;
        final List<RouteRequest> asked = new ArrayList<>();
        int aheadAsked;
        double plainCost = Double.NaN;
        double throughCost = Double.NaN;
        boolean plainOpens;
        boolean throughOpens;
        RuntimeException aheadThrows;
        RuntimeException throughThrows;

        Engine(int plain, int through, double[] ahead, boolean onTheRoad, boolean failThrough) {
            this.plain = plain;
            this.through = through;
            this.ahead = ahead;
            this.onTheRoad = onTheRoad;
            this.failThrough = failThrough;
        }

        @Override
        public Route compute(RouteRequest r, long maxRunningMs, Function1<? super SearchHandle, Unit> started)
            throws RoutingException {
            started.invoke((SearchHandle) () -> {});
            asked.add(r);
            boolean via = r.getViaLat() != null;
            if (via && failThrough) throw new RoutingException("out of routing memory");
            if (via && throughThrows != null) throw throughThrows;
            double[] lats = onTheRoad || via
                ? new double[] {r.getFromLat(), AHEAD[0], r.getToLat()} : new double[] {r.getFromLat(), r.getToLat()};
            double[] lons = onTheRoad || via
                ? new double[] {r.getFromLon(), AHEAD[1], r.getToLon()} : new double[] {r.getFromLon(), r.getToLon()};
            double[] viaPoint = via ? new double[] {r.getViaLat(), r.getViaLon()} : null;
            int seconds = via ? through : plain;
            double cost = via ? throughCost : plainCost;
            return new Route(lats, lons, 60_000, seconds, new int[0], new int[0], new int[0],
                new float[0], new int[0], new String[0], 0, viaPoint, r.getNogos().size(), via ? throughOpens : plainOpens,
                new ExitSign[0], new byte[0], 1.0, List.of(), Double.isNaN(cost) ? seconds : cost);
        }

        @Override
        public double[] roadAhead(double lat, double lon, double bearing, double metres) {
            aheadAsked++;
            if (aheadThrows != null) throw aheadThrows;
            return ahead;
        }
    }

    private static RouteRequest reroute(Double bearing, Double viaLat, Double viaLon) {
        List<Nogo> nogos = List.of(new Nogo(30.2, -97.6, 8.0, null));
        return new RouteRequest(FROM_LAT, FROM_LON, TO_LAT, TO_LON, bearing, new RouteOptions(), viaLat, viaLon, nogos);
    }

    private static void theFasterRouteAlongTheRoadIsTaken() throws Exception {
        Engine engine = new Engine(3600, 3000, AHEAD, false, false);
        RouteResult result = plan(engine, reroute(180.0, null, null), true);
        check(result.getRoute() != null && result.getRoute().getSeconds() == 3000, "the faster route is followed");
        check(result.getRoute().getVia() == null, "as the plain best route, not a chosen one with a point to keep to");
        check(result.getAhead().getKind() == RoadAhead.Kind.FASTER && result.getAhead().getSeconds() == 600,
            "and the guard says by how much: " + result.getAhead());
        check(engine.asked.size() == 2, "two searches");
        RouteRequest second = engine.asked.get(1);
        check(second.getViaLat() == AHEAD[0] && second.getViaLon() == AHEAD[1], "the second through the point ahead");
        check(second.getStartBearing() == 180.0 && second.getNogos().equals(engine.asked.get(0).getNogos()),
            "with the same heading and the same traffic");
        check(!second.getViaStop(), "and the point as the guard's own, no stop");
        check(!result.getAhead().toString().matches(".*\\d+\\.\\d{3,}.*"), "the outcome names no place");
    }

    private static void aSlowerRouteAlongTheRoadIsNot() throws Exception {
        RouteResult result = plan(new Engine(3600, 3600, AHEAD, false, false), reroute(180.0, null, null), true);
        check(result.getRoute().getSeconds() == 3600 && result.getAhead().getKind() == RoadAhead.Kind.SLOWER,
            "a tie keeps the engine's own route");
        result = plan(new Engine(3600, 3900, AHEAD, false, false), reroute(180.0, null, null), true);
        check(result.getRoute().getSeconds() == 3600 && result.getAhead().getKind() == RoadAhead.Kind.SLOWER
            && result.getAhead().getSeconds() == 300, "and so does a slower one");
    }

    private static void aRouteAlreadyOnTheRoadCostsNoSecondSearch() throws Exception {
        Engine engine = new Engine(3600, 3000, AHEAD, true, false);
        RouteResult result = plan(engine, reroute(180.0, null, null), true);
        check(result.getAhead().getKind() == RoadAhead.Kind.ON_ROUTE && engine.asked.size() == 1,
            "a route through the point ahead already: one search");
        engine = new Engine(3600, 3000, null, false, false);
        result = plan(engine, reroute(180.0, null, null), true);
        check(result.getAhead().getKind() == RoadAhead.Kind.NO_ROAD && engine.asked.size() == 1, "no major road: one search");
    }

    private static void onlyAMovingReRouteWithNoPointToKeepToIsGuarded() throws Exception {
        Engine engine = new Engine(3600, 3000, AHEAD, false, false);
        RouteResult result = plan(engine, reroute(null, null, null), true);
        check(result.getAhead().getKind() == RoadAhead.Kind.NOT_ASKED && engine.asked.size() == 1 && engine.aheadAsked == 0,
            "no heading: the engine's route alone");
        engine = new Engine(3600, 3000, AHEAD, false, false);
        result = plan(engine, reroute(180.0, 30.0, -97.7), true);
        check(result.getAhead().getKind() == RoadAhead.Kind.NOT_ASKED && engine.asked.size() == 1,
            "a chosen route's point to keep to: the engine's route alone");
        engine = new Engine(3600, 3000, AHEAD, false, false);
        RouteRequest near = new RouteRequest(FROM_LAT, FROM_LON, FROM_LAT - 0.08, FROM_LON, 180.0, new RouteOptions());
        result = plan(engine, near, true);
        check(result.getAhead().getKind() == RoadAhead.Kind.NEAR && engine.aheadAsked == 0,
            "a destination 9 km off: no point ahead is looked for");
    }

    private static void aFailedSecondSearchKeepsTheFirstRoute() throws Exception {
        RouteResult result = plan(new Engine(3600, 3000, AHEAD, false, true), reroute(180.0, null, null), true);
        check(result.getRoute() != null && result.getRoute().getSeconds() == 3600 && result.getError() == null
            && result.getAhead().getKind() == RoadAhead.Kind.FAILED, "the second search failing keeps the first route");
    }

    /**
     * Anything going wrong after the engine's own route is the guard's failure, never the
     * request's: OsmAnd wraps a map tile that will not read in a RuntimeException, from the
     * lookup of the road ahead as from the second search.
     */
    private static void aFailingLookupOrSearchOfAnyKindKeepsTheFirstRoute() throws Exception {
        Engine engine = new Engine(3600, 3000, AHEAD, false, false);
        engine.aheadThrows = new RuntimeException("tile read failed");
        RouteResult result = plan(engine, reroute(180.0, null, null), true);
        check(result.getRoute() != null && result.getRoute().getSeconds() == 3600 && result.getError() == null
            && result.getAhead().getKind() == RoadAhead.Kind.FAILED, "the road's lookup failing keeps the first route");
        engine = new Engine(3600, 3000, AHEAD, false, false);
        engine.throughThrows = new IllegalStateException("tile read failed");
        result = plan(engine, reroute(180.0, null, null), true);
        check(result.getRoute() != null && result.getRoute().getSeconds() == 3600 && result.getError() == null
            && result.getAhead().getKind() == RoadAhead.Kind.FAILED && result.getAhead().getSearched(),
            "and so does the second search throwing something other than a RoutingException");
    }

    /**
     * The route through the point ahead is 10 minutes faster in free flow but crosses what
     * the request priced: a jam, a town gone round, an avoided toll road. The engine weighed
     * it dearer, and so does the guard.
     */
    private static void aRouteFasterOnlyInFreeFlowIsNotTaken() throws Exception {
        Engine engine = new Engine(3600, 3000, AHEAD, false, false);
        engine.plainCost = 3900;
        engine.throughCost = 5400;
        RouteResult result = plan(engine, reroute(180.0, null, null), true);
        check(result.getRoute().getSeconds() == 3600 && result.getRoute().getVia() == null
            && result.getAhead().getKind() == RoadAhead.Kind.SLOWER && result.getAhead().getSeconds() == 1500,
            "a route faster only in free flow is not taken: " + result.getAhead());
        engine = new Engine(3600, 3700, AHEAD, false, false);
        engine.plainCost = 5000;
        engine.throughCost = 4000;
        result = plan(engine, reroute(180.0, null, null), true);
        check(result.getRoute().getSeconds() == 3700 && result.getAhead().getKind() == RoadAhead.Kind.FASTER
            && result.getAhead().getSeconds() == 1000, "and one slower in free flow but weighed less is: " + result.getAhead());
    }

    /**
     * A route through the point that had to open a closure loses to one that keeps out of
     * every closure, however it is weighed: a route that opened closures is never re-routed
     * round them again. When the engine's own route opened them too, the weights decide.
     */
    private static void aRouteOnlyThroughAClosureNeverReplacesOneOutOfThem() throws Exception {
        Engine engine = new Engine(3600, 3000, AHEAD, false, false);
        engine.throughOpens = true;
        RouteResult result = plan(engine, reroute(180.0, null, null), true);
        check(result.getRoute().getSeconds() == 3600 && !result.getRoute().getClosuresOpened()
            && result.getAhead().getKind() == RoadAhead.Kind.CLOSED, "a closure opened only for the road ahead: route kept");
        check(!result.getAhead().toString().matches(".*\\d+\\.\\d{3,}.*"), "the outcome names no place");
        engine = new Engine(3600, 3000, AHEAD, false, false);
        engine.plainOpens = true;
        engine.throughOpens = true;
        result = plan(engine, reroute(180.0, null, null), true);
        check(result.getRoute().getSeconds() == 3000 && result.getAhead().getKind() == RoadAhead.Kind.FASTER,
            "both through closures: the lighter is taken");
    }

    private static void aPlainRequestIsNotGuarded() throws Exception {
        Engine engine = new Engine(3600, 3000, AHEAD, false, false);
        RouteResult result = plan(engine, reroute(180.0, null, null), false);
        check(result.getAhead() == null && engine.asked.size() == 1 && result.getRoute().getSeconds() == 3600,
            "without the guard: one search, and nothing said of it");
    }

    private static RouteResult plan(RouteEngine engine, RouteRequest request, boolean ahead) throws Exception {
        LinkedBlockingQueue<RouteResult> results = new LinkedBlockingQueue<>();
        try (RoutePlanner planner = new RoutePlanner(() -> engine)) {
            planner.request(request, ahead, result -> {
                results.add(result);
                return Unit.INSTANCE;
            });
            RouteResult result = results.poll(30, TimeUnit.SECONDS);
            check(result != null, "the planner answers");
            return result;
        }
    }

    private static OsmAndRouter router(List<File> maps) {
        List<OsmAndRouter.MapFile> files = new ArrayList<>();
        for (File f : maps) files.add(OsmAndRouter.MapFile.of(f));
        return new OsmAndRouter(() -> files);
    }

    /**
     * Real roads: the point ahead is along the road under the vehicle, the way it heads.
     * Proved by driving there: from the start, heading as given, the route to the point is
     * about 5 km. A point behind, or across on the other carriageway, would need a turn
     * back and be far longer.
     */
    private static void theRoadAheadFollowsTheRoadUnderTheVehicle(OsmAndRouter router) throws Exception {
        // SH 130 southbound near Pflugerville; I-35 southbound through Buda.
        double[][] starts = {{30.40458, -97.58338, 165.0}, {30.14873, -97.79308, 198.0}};
        for (double[] s : starts) {
            double[] ahead = router.roadAhead(s[0], s[1], s[2], 5_000.0);
            check(ahead != null, "a point ahead on the motorway");
            Route there = router.compute(new RouteRequest(s[0], s[1], ahead[0], ahead[1], s[2], new RouteOptions()),
                RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
            check(there.getDistanceM() >= 4_500 && there.getDistanceM() <= 5_600,
                "5 km on along the road, as driven: " + there.getDistanceM() + " m");
            check(ahead[0] < s[0], "and south, the way the vehicle heads");
        }
        // On a slip road, which is no major road: nothing.
        check(router.roadAhead(30.37899, -97.73911, 176.0, 5_000.0) == null, "nothing from a slip road");
    }

    /**
     * The re-route where the plain search lost (docs/navigation.md, "Re-route guard"): on
     * SH 130 southbound at Wells Branch with Schertz as the destination. Whatever each
     * search finds, the guard's route is never slower than the engine's own.
     */
    private static void theGuardDoesNoWorseThanThePlainSearch(OsmAndRouter router) throws Exception {
        RouteOptions eighty = new RouteOptions(false, false, false, false, false, 129, 0, true, true);
        RouteRequest request = new RouteRequest(30.3499, -97.5938, 29.5522, -98.2697, 192.0, eighty);
        Route plain = router.compute(request, RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
        RouteResult guarded = plan(router, request, true);
        check(guarded.getRoute() != null && guarded.getRoute().getSeconds() <= plain.getSeconds(),
            "the guarded re-route is no slower: " + guarded.getRoute().getSeconds() + " s against " + plain.getSeconds()
                + " s; " + guarded.getAhead());
    }

    /**
     * A re-route on SH 130 southbound at Wells Branch to Mustang Ridge (on the Austin map),
     * with what a request prices: a jam a driver would sit in for 15 minutes, then a
     * closure, on SH 130 between the vehicle and the point ahead; toll roads avoided
     * (SH 130 is tolled, and the free way is I 35 to the west); towns gone round. The route
     * through the point is weighed with those prices (a jam's 900 s are in its
     * Route.searchCost and not in its seconds; an avoided toll road weighs many times its
     * time), and the guard never follows a route weighed dearer than the engine's own, nor
     * one through a closure the engine's own route keeps out of, however much faster it is
     * in free flow.
     */
    private static void theGuardKeepsTheRequestsPricesAndClosures(OsmAndRouter router) throws Exception {
        double lat = 30.3499;
        double lon = -97.5938;
        double bearing = 192.0;
        double[] onRoad = router.roadAhead(lat, lon, bearing, 2_500.0);
        double[] ahead = router.roadAhead(lat, lon, bearing, RoadAhead.AHEAD_M);
        check(onRoad != null && ahead != null, "points on SH 130 2.5 and 5 km ahead");
        RouteOptions eighty = new RouteOptions(false, false, false, false, false, 129, 0, true, true);
        RouteOptions noTolls = new RouteOptions(false, true, false, false, false, 129, 0, true, true);
        RouteOptions noTowns = new RouteOptions(false, false, false, true, false, 129, 0, true, true);
        // 200 m round a point of the road, frontage roads and all: 400 m inside, at 2.25 s a metre.
        Nogo jam = new Nogo(onRoad[0], onRoad[1], 200.0, 2.25);
        Nogo closure = new Nogo(onRoad[0], onRoad[1], 200.0, null);

        Route freeThrough = router.compute(trip(lat, lon, bearing, eighty, ahead, List.of()), RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
        Route jamThrough = router.compute(trip(lat, lon, bearing, eighty, ahead, List.of(jam)), RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
        check(jamThrough.getSearchCost() - freeThrough.getSearchCost() >= 600
                && Math.abs(jamThrough.getSeconds() - freeThrough.getSeconds()) < 120,
            "the jam is weighed in the route through it and not timed: weighed " + Math.round(freeThrough.getSearchCost())
                + " then " + Math.round(jamThrough.getSearchCost()) + ", " + freeThrough.getSeconds() + " then "
                + jamThrough.getSeconds() + " s");
        Route tollThrough = router.compute(trip(lat, lon, bearing, noTolls, ahead, List.of()), RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
        check(tollThrough.getSearchCost() > freeThrough.getSearchCost() + 600,
            "SH 130 weighed dearer with toll roads avoided: " + Math.round(freeThrough.getSearchCost()) + " then "
                + Math.round(tollThrough.getSearchCost()));

        guardKeeps(router, "a jam on SH 130", trip(lat, lon, bearing, eighty, null, List.of(jam)));
        RouteResult closed = guardKeeps(router, "a closure on SH 130", trip(lat, lon, bearing, eighty, null, List.of(closure)));
        Route closedThrough = router.compute(trip(lat, lon, bearing, eighty, ahead, List.of(closure)), RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
        System.out.println("road-ahead-test: through the closure: " + closedThrough.getSeconds() + " s weighed "
            + Math.round(closedThrough.getSearchCost()) + (closedThrough.getClosuresOpened() ? ", closures opened" : ""));
        check(closed.getAhead().getKind() != RoadAhead.Kind.FASTER, "the road ahead through a closure is not taken");
        RouteResult tolls = guardKeeps(router, "toll roads avoided", trip(lat, lon, bearing, noTolls, null, List.of()));
        // The case seconds alone got wrong: SH 130 is the faster way, but tolls are avoided.
        check(tollThrough.getSeconds() < tolls.getRoute().getSeconds() && tolls.getAhead().getKind() == RoadAhead.Kind.SLOWER,
            "SH 130 faster in free flow (" + tollThrough.getSeconds() + " s against " + tolls.getRoute().getSeconds()
                + " s) and still not taken with toll roads avoided: " + tolls.getAhead());
        guardKeeps(router, "towns gone round", trip(lat, lon, bearing, noTowns, null, List.of()));
    }

    /**
     * A closure over the point ahead itself, on SH 130 southbound at Wells Branch: OsmAnd
     * cannot reach the point, and moves a leg's end to a road beside it. The route through it
     * either opens the closure or is no route; never two legs either side of it, which
     * would look like a route that kept out of every closure. The guard keeps the engine's own.
     */
    private static void aClosureOverThePointAheadIsNeverJumped(OsmAndRouter router) throws Exception {
        double lat = 30.3499;
        double lon = -97.5938;
        double bearing = 192.0;
        double[] ahead = router.roadAhead(lat, lon, bearing, RoadAhead.AHEAD_M);
        check(ahead != null, "a point on SH 130 5 km ahead");
        RouteOptions eighty = new RouteOptions(false, false, false, false, false, 129, 0, true, true);
        Nogo closure = new Nogo(ahead[0], ahead[1], 100.0, null);
        RouteRequest through = new RouteRequest(lat, lon, 30.0600, -97.7000, bearing, eighty, ahead[0], ahead[1],
            List.of(closure), false);
        String what;
        try {
            Route route = router.compute(through, RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
            check(route.getClosuresOpened(), "a route through a closed point ahead opens the closure");
            what = route.getSeconds() + " s, closure opened";
        } catch (RoutingException e) {
            what = "no route: " + e.getMessage();
        }
        System.out.println("road-ahead-test: through a closed point ahead: " + what);
        RouteResult guarded = guardKeeps(router, "a closure over the point ahead", trip(lat, lon, bearing, eighty, null, List.of(closure)));
        check(guarded.getAhead().getKind() != RoadAhead.Kind.FASTER, "the road ahead through its closure is not taken");
    }

    /**
     * Going round towns, I-35 north from north Austin toward Georgetown: the guard's point
     * on I-35 in Round Rock lies in the city's circle, which a stop there would leave
     * unpriced, as the trip's own ends are. The guard's route through it pays for Round Rock
     * as the engine's own route would, so the two are weighed alike; as a stop, it would come
     * thousands of seconds lighter and beat a route that went round the city.
     */
    private static void aTownRoundThePointAheadIsStillPriced(OsmAndRouter router) throws Exception {
        RouteOptions noTowns = new RouteOptions(false, false, false, true, false, 129, 0, true, true);
        double[] from = router.majorRoadNear(30.400, -97.675);
        double[] via = router.majorRoadNear(30.490, -97.680);
        check(from != null && via != null, "points on I-35 in north Austin and in Round Rock");
        Route asStop = router.compute(new RouteRequest(from[0], from[1], 30.700, -97.660, null, noTowns, via[0], via[1],
            List.of(), true), RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
        Route asGuard = router.compute(new RouteRequest(from[0], from[1], 30.700, -97.660, null, noTowns, via[0], via[1],
            List.of(), false), RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
        check(asGuard.getSearchCost() > asStop.getSearchCost() + 1_800,
            "the town round the guard's point is priced: weighed " + Math.round(asGuard.getSearchCost()) + " against "
                + Math.round(asStop.getSearchCost()) + " through a stop there");
        System.out.println("road-ahead-test: through Round Rock going round towns: as a stop weighed "
            + Math.round(asStop.getSearchCost()) + ", as the guard's point " + Math.round(asGuard.getSearchCost()));
    }

    /** To Mustang Ridge with [options] and [nogos], made to pass [via] when it is not null. */
    private static RouteRequest trip(double lat, double lon, double bearing, RouteOptions options, double[] via, List<Nogo> nogos) {
        return new RouteRequest(lat, lon, 30.0600, -97.7000, bearing, options,
            via == null ? null : via[0], via == null ? null : via[1], nogos);
    }

    private static RouteResult guardKeeps(OsmAndRouter router, String what, RouteRequest request) throws Exception {
        Route plain = router.compute(request, RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
        RouteResult guarded = plan(router, request, true);
        Route route = guarded.getRoute();
        check(route != null && route.getSearchCost() <= plain.getSearchCost(),
            what + ": the guarded route is weighed no dearer than the engine's own; " + guarded.getAhead());
        check(!route.getClosuresOpened() || plain.getClosuresOpened(),
            what + ": and opens no closure the engine's own keeps out of; " + guarded.getAhead());
        System.out.println("road-ahead-test: " + what + ": engine " + plain.getSeconds() + " s weighed "
            + Math.round(plain.getSearchCost()) + ", followed " + route.getSeconds() + " s weighed "
            + Math.round(route.getSearchCost()) + "; " + guarded.getAhead());
        return guarded;
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError("re-route guard: " + what);
        passed++;
    }
}
