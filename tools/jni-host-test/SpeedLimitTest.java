// The speed limit on a desktop JVM: how a road's tags are read (the car's own tag, the
// direction driven, none, values that are no limit), the number shown in the driver's unit,
// every margin at its boundary, the limit kept through everything that makes one route from
// another and through the route file, when the follower gives one, and on the dashboard the
// badge and the tint, the setting that turns both off, a touch on the badge, what moves with
// the map (alternatives, voice pins, places) kept from under it, and the badge
// clear of everything drawn over the map at 1080p, 726x480 and 800x480 both ways round. Text
// widths are DashboardLayout.EM_PER_CHARACTER's estimate; the drawing itself is not run here.
// OsmAndRoutingTest reads the limits off a route over a synthetic map.
import java.io.File;
import java.nio.file.Files;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import com.jw6ventures.headlink.AlternativeMark;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.Dashboard;
import com.jw6ventures.headlink.DashboardChoices;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.FollowState;
import com.jw6ventures.headlink.FollowResult;
import com.jw6ventures.headlink.LiveAlternative;
import com.jw6ventures.headlink.Maneuvers;
import com.jw6ventures.headlink.MapCamera;
import com.jw6ventures.headlink.MapControl;
import com.jw6ventures.headlink.ObfPoi;
import com.jw6ventures.headlink.OfferLayout;
import com.jw6ventures.headlink.OsmAndSpeedLimit;
import com.jw6ventures.headlink.PhoneSnapshot;
import com.jw6ventures.headlink.PoiKind;
import com.jw6ventures.headlink.Route;
import com.jw6ventures.headlink.RouteFollower;
import com.jw6ventures.headlink.RouteLimits;
import com.jw6ventures.headlink.RoutePreview;
import com.jw6ventures.headlink.SpeedLimit;
import com.jw6ventures.headlink.SpeedLimitMargin;
import com.jw6ventures.headlink.SpeedLimitSettings;
import com.jw6ventures.headlink.SpeedLimitSign;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.TollCheck;
import com.jw6ventures.headlink.UpcomingTurn;
import com.jw6ventures.headlink.VoicePanelContent;
import com.jw6ventures.headlink.VoicePin;
import com.jw6ventures.headlink.VoiceRow;
import net.osmand.binary.BinaryMapRouteReaderAdapter.RouteRegion;
import net.osmand.binary.RouteDataObject;

public final class SpeedLimitTest {
    private static int passed;
    private static final SpeedUnit MPH = SpeedUnit.MPH, KMH = SpeedUnit.KMH;

    public static void main(String[] args) throws Exception {
        aRoadsTagsAreReadAsSigned();
        theNumberIsInTheDriversUnit();
        everyMarginAtItsBoundary();
        aRouteKeepsItsLimits();
        theRouteFileCarriesThem();
        theFollowerGivesOneOnlyOnTheRoute();
        theDashboardShowsAndTints();
        offRemovesBoth();
        aTouchOnTheBadgeIsOnTheMap();
        for (OfferLayout offer : OfferLayout.values()) {
            for (boolean left : new boolean[] {true, false}) {
                theBadgeIsClearOfEverything(new DashboardLayout(0, 0, 1920, 1080, left, offer));
                theBadgeIsClearOfEverything(new DashboardLayout(74, 0, 726, 480, left, offer));
                theBadgeIsClearOfEverything(new DashboardLayout(0, 0, 800, 480, left, offer));
            }
        }
        for (boolean left : new boolean[] {true, false}) {
            for (SpeedUnit unit : SpeedUnit.values()) {
                nothingOnTheMapIsUnderTheBadge(new DashboardLayout(0, 0, 1920, 1080, left), unit);
                nothingOnTheMapIsUnderTheBadge(new DashboardLayout(74, 0, 726, 480, left), unit);
                nothingOnTheMapIsUnderTheBadge(new DashboardLayout(0, 0, 800, 480, left), unit);
            }
        }
        System.out.println("jni-host-test: ok " + passed + " speed limit checks");
    }

    // --- reading ---------------------------------------------------------------------

    private static SpeedLimit read(boolean forward, String... tags) {
        RouteRegion region = new RouteRegion();
        region.initRouteEncodingRule(0, "highway", "primary");
        RouteDataObject road = new RouteDataObject(region);
        road.types = new int[1 + tags.length / 2];
        for (int i = 0; i < tags.length; i += 2) {
            region.initRouteEncodingRule(1 + i / 2, tags[i], tags[i + 1]);
            road.types[1 + i / 2] = 1 + i / 2;
        }
        return OsmAndSpeedLimit.INSTANCE.of(road, forward);
    }

    private static void aRoadsTagsAreReadAsSigned() {
        check(limit(65, MPH).equals(read(true, "maxspeed", "65 mph")), "65 mph");
        check(limit(65, MPH).equals(read(true, "maxspeed", "65mph")), "65mph, written without the space");
        check(limit(100, KMH).equals(read(true, "maxspeed", "100")), "a bare number is km/h");
        check(limit(50, MPH).equals(read(true, "maxspeed:forward", "50 mph", "maxspeed:backward", "40 mph")), "forward");
        check(limit(40, MPH).equals(read(false, "maxspeed:forward", "50 mph", "maxspeed:backward", "40 mph")), "backward");
        check(read(false, "maxspeed:forward", "50 mph") == null, "a limit for the other way is not this way's");
        for (String[] order : new String[][] {{"maxspeed:forward", "70", "maxspeed", "50"}, {"maxspeed", "50", "maxspeed:forward", "70"}}) {
            check(limit(70, KMH).equals(read(true, order)) && limit(50, KMH).equals(read(false, order)),
                "the driven direction's own tag before the one for both, in either order");
        }
        check(limit(80, KMH).equals(read(true, "maxspeed:motorcar", "80", "maxspeed", "100")), "the car's own tag first");
        check(limit(100, KMH).equals(read(true, "maxspeed", "100", "maxspeed:hgv", "80")), "a truck's limit is not a car's");
        check(read(true) == null, "untagged");
        check(read(true, "maxspeed", "none") == null, "none is no limit");
        check(read(true, "maxspeed:motorcar", "none", "maxspeed", "100") == null, "none for cars is no limit either");
        // Both 40 m/s in OsmAnd's reader, which is its marker for none.
        check(limit(90, MPH).equals(read(true, "maxspeed", "90 mph")) && limit(144, KMH).equals(read(true, "maxspeed", "144")),
            "a signed limit as fast as the reader's marker for none is still a limit");
        check(read(true, "maxspeed", "walk") == null && read(true, "maxspeed", "RU:urban") == null, "words are no number");
        check(read(true, "maxspeed", "0") == null && read(true, "maxspeed", "9999") == null, "nor is a number no sign says");
        check(read(true, "maxspeed:conditional", "30 mph @ (07:00-09:00)") == null, "a conditional limit is not read");
    }

    // --- the number and the margin ------------------------------------------------------

    private static void theNumberIsInTheDriversUnit() {
        for (int mph : new int[] {25, 30, 35, 45, 55, 65, 70, 75, 80, 85}) {
            check(read(true, "maxspeed", mph + " mph").shownIn(MPH) == mph, mph + " mph shows as signed");
        }
        check(read(true, "maxspeed", "100").shownIn(MPH) == 62, "100 km/h is 62 mph");
        check(read(true, "maxspeed", "50").shownIn(KMH) == 50, "50 km/h shows as signed");
        check(read(true, "maxspeed", "65 mph").shownIn(KMH) == 105, "65 mph is 105 km/h");
        // OsmAnd's reader gives these two the same metres per second.
        check(read(true, "maxspeed", "120").shownIn(KMH) == 120 && read(true, "maxspeed", "75 mph").shownIn(KMH) == 121,
            "120 km/h shows as signed, and 75 mph is 121");
        check(limit(300, MPH).shownIn(KMH) < 1000, "never more than three digits");
    }

    private static void everyMarginAtItsBoundary() {
        boundary(SpeedLimitMargin.FIXED_0, 65, 65);
        boundary(SpeedLimitMargin.FIXED_5, 65, 70);
        boundary(SpeedLimitMargin.FIXED_10, 65, 75);
        boundary(SpeedLimitMargin.PERCENT_5, 60, 63);
        boundary(SpeedLimitMargin.PERCENT_5, 65, 68);
        boundary(SpeedLimitMargin.PERCENT_10, 30, 33);
        boundary(SpeedLimitMargin.PERCENT_10, 65, 71);
        boundary(SpeedLimitMargin.PERCENT_15, 20, 23);
        boundary(SpeedLimitMargin.PERCENT_15, 65, 74);
        List<String> mph = new ArrayList<>(), kmh = new ArrayList<>();
        for (SpeedLimitMargin m : SpeedLimitMargin.values()) {
            mph.add(m.label(MPH));
            kmh.add(m.label(KMH));
            check(SpeedLimitMargin.Companion.of(m.getKey()) == m, "the key round-trips: " + m);
        }
        check(mph.equals(List.of("0 mph", "5 mph", "10 mph", "5%", "10%", "15%")), "the choices in mph: " + mph);
        check(kmh.equals(List.of("0 km/h", "5 km/h", "10 km/h", "5%", "10%", "15%")), "and in km/h: " + kmh);
        check(SpeedLimitMargin.Companion.of(null) == SpeedLimitMargin.PERCENT_10, "10% unless chosen");
    }

    /** [last] is the fastest speed not over [limit]. */
    private static void boundary(SpeedLimitMargin margin, int limit, int last) {
        check(!margin.isOver(last, limit), margin + ": " + last + " in a " + limit + " is not over");
        check(margin.isOver(last + 1, limit), margin + ": " + (last + 1) + " in a " + limit + " is");
    }

    // --- the route ---------------------------------------------------------------------

    private static final double LAT = 30.0, LON = -97.0;

    /** Eleven points 111 m apart, north: 45 mph, no limit from point 4, 100 km/h from point 7. */
    private static Route limited() {
        double[] lats = new double[11], lons = new double[11];
        float[] seconds = new float[11];
        for (int i = 0; i < 11; i++) {
            lats[i] = LAT + 0.001 * i;
            lons[i] = LON;
            seconds[i] = 5f * i;
        }
        Route bare = new Route(lats, lons, 1112, 50, new int[0], new int[0], new int[0], seconds);
        return new Route(lats, lons, 1112, 50, new int[0], new int[0], new int[0], seconds, new int[0], new String[0], 121, null, 0,
            false, bare.getExitSigns(), bare.getPaceClasses(), 1.0, List.of(), 50.0, null,
            new RouteLimits(new int[] {0, 4, 7}, new SpeedLimit[] {limit(45, MPH), null, limit(100, KMH)}));
    }

    private static void sameLimits(Route route, int dropped, String what) {
        for (int i = dropped; i < 11; i++) {
            SpeedLimit expected = i < 4 ? limit(45, MPH) : i < 7 ? null : limit(100, KMH);
            SpeedLimit actual = route.getSpeedLimits().at(i - dropped);
            check(java.util.Objects.equals(expected, actual), what + ", point " + i + ": " + actual);
        }
    }

    private static void aRouteKeepsItsLimits() {
        Route route = limited();
        sameLimits(route, 0, "as built");
        check(route.getSpeedLimits().getKnown() == 2, "two of three stretches have one");
        sameLimits(route.withTimeScale(1.2), 0, "scaled");
        sameLimits(route.withNogos(3, false), 0, "shaped by traffic");
        sameLimits(route.withTollCheck(new TollCheck(TollCheck.Kind.KEPT, 20, 25.0), 1.0), 0, "toll checked");
        for (int from : new int[] {2, 4, 5, 8}) sameLimits(route.remainder(from), from, "the rest from " + from);
        Route best = new Route(new double[] {LAT, LAT + 0.005, LAT + 0.010}, new double[] {LON, LON + 0.05, LON}, 9000, 400,
            new int[0], new int[0], new int[0]);
        Route through = LiveAlternative.Companion.throughOwn(best, route);
        check(through != route && through.getVia() != null, "the alternative has a stretch of its own to go through");
        sameLimits(through, 0, "taken as an alternative");
        sameLimits(through.withoutVia(), 0, "and without its via point");
        check(RouteLimits.Companion.getNONE().at(3) == null, "a route with none known has none");
    }

    private static void theRouteFileCarriesThem() throws Exception {
        File dir = Files.createTempDirectory("limits").toFile();
        try {
            File file = RoutePreview.INSTANCE.choiceFile(dir);
            RoutePreview.INSTANCE.writeChoice(file, 1L, limited());
            sameLimits(RoutePreview.INSTANCE.readChoice(file).getSecond(), 0, "read back");
            // A version 7 file is the same bytes less the limits: a count, three starts and
            // numbers, and a unit for each of the two that have one.
            byte[] bytes = Files.readAllBytes(file.toPath());
            byte[] old = Arrays.copyOf(bytes, bytes.length - (4 + 3 * 8 + 2));
            old[3] = 7;
            Files.write(file.toPath(), old);
            Route restored = RoutePreview.INSTANCE.readChoice(file).getSecond();
            check(restored.getPoints() == 11 && restored.getSpeedLimits().at(0) == null, "a route saved before reads back with none");
            byte[] odd = bytes.clone();
            odd[bytes.length - (3 * 8 + 2) + 6] = 100;
            Files.write(file.toPath(), odd);
            try {
                RoutePreview.INSTANCE.readChoice(file);
                check(false, "a limit no sign says is refused");
            } catch (java.io.IOException expected) {
                check(true, "a limit no sign says is refused");
            }
        } finally {
            for (File f : dir.listFiles()) f.delete();
            dir.delete();
        }
    }

    private static void theFollowerGivesOneOnlyOnTheRoute() {
        RouteFollower f = new RouteFollower(limited(), 1);
        FollowResult r = f.update(LAT - 0.001, LON, 0);
        check(r.getState() == FollowState.JOINING && r.getStep().getLimit() == null, "joining: none");
        check(limit(45, MPH).equals(f.update(LAT + 0.0035, LON, 1000).getStep().getLimit()), "the first stretch's");
        check(f.update(LAT + 0.0045, LON, 2000).getStep().getLimit() == null, "none past its end");
        check(limit(100, KMH).equals(f.update(LAT + 0.0075, LON, 3000).getStep().getLimit()), "then the third's");
        for (int i = 0; i < 6; i++) r = f.update(LAT + 0.0075, LON + 0.002, 4000 + 1000 * i);
        check(r.getState() == FollowState.OFF_ROUTE && r.getStep().getLimit() == null, "off the route: none");
        f.update(LAT + 0.0085, LON, 20_000);
        r = f.update(LAT + 0.010, LON, 21_000);
        check(r.getState() == FollowState.ARRIVED && r.getStep() == null, "arrived: no step to carry one");
    }

    // --- the dashboard -------------------------------------------------------------------

    private static Dashboard dashboard(DashboardLayout layout, SpeedUnit unit, SpeedLimitSettings settings) {
        DashboardChoices d = new DashboardChoices();
        DashboardChoices choices = d.copy(d.getMarkerColour(), d.getDayNight(), d.getDiagnostics(), d.getNotificationsPaused(),
            d.getRememberedNight(), d.getVoiceGuidance(), d.getWeather(), d.getAlertLevel(), d.getClockFormat(), d.getHomeAssistant(),
            d.getAdaptiveZoom(), d.getVoiceInput(), settings);
        return new Dashboard(layout, "t", ZoneId.of("UTC"), unit, com.jw6ventures.headlink.MapOrientation.NORTH_UP,
            o -> kotlin.Unit.INSTANCE, choices);
    }

    private static UpcomingTurn driving(SpeedLimit limit) {
        return new UpcomingTurn("Turn right onto Main Street", 480.0, Maneuvers.TURN_NORMAL_RIGHT, 0, "Main Street", 4023.0, 600,
            List.of(), limit);
    }

    /** A frame at [shown] in the dashboard's unit, or with no speed reading. */
    private static Dashboard.Snapshot at(Dashboard d, Integer shown, SpeedUnit unit) {
        Double speed = shown == null ? null : shown / unit.getPerMetrePerSecond();
        d.phone(new PhoneSnapshot(-1, false, -1, "-", LAT, LON, 0.0, speed));
        return d.nextFrame(0);
    }

    private static void theDashboardShowsAndTints() {
        DashboardLayout layout = new DashboardLayout(74, 0, 726, 480, true);
        Dashboard d = dashboard(layout, MPH, new SpeedLimitSettings());
        check(at(d, 90, MPH).getSpeedLimit() == null && !at(d, 90, MPH).getOverLimit(), "no route: neither");
        d.upcomingTurn(driving(limit(30, MPH)));
        Dashboard.Snapshot s = at(d, 33, MPH);
        check(s.getSpeedLimit().getLimit() == 30 && s.getSpeedLimit().getUnit() == MPH && !s.getOverLimit(), "33 in a 30: not tinted");
        check(at(d, 34, MPH).getOverLimit(), "34 in a 30: tinted");
        // The numbers on screen decide: 33.4 mph is drawn as 33.
        d.phone(new PhoneSnapshot(-1, false, -1, "-", LAT, LON, 0.0, 33.4 / MPH.getPerMetrePerSecond()));
        check(!d.nextFrame(0).getOverLimit(), "33.4 is drawn as 33, and is not tinted");
        d.upcomingTurn(driving(limit(65, MPH)));
        check(!at(d, 71, MPH).getOverLimit() && at(d, 72, MPH).getOverLimit(), "a new stretch's limit is taken at once");
        s = at(d, null, MPH);
        check(s.getSpeedLimit() != null && !s.getOverLimit(), "no speed reading: the badge and no tint");
        d.upcomingTurn(driving(null));
        s = at(d, 90, MPH);
        check(s.getSpeedLimit() == null && !s.getOverLimit(), "a stretch with no limit: neither");
        for (String text : List.of(UpcomingTurn.REROUTING, UpcomingTurn.ARRIVED, UpcomingTurn.WAITING, UpcomingTurn.NO_MAP)) {
            d.upcomingTurn(driving(limit(30, MPH)));
            d.upcomingTurn(new UpcomingTurn(text, null));
            s = at(d, 90, MPH);
            check(s.getSpeedLimit() == null && !s.getOverLimit(), "neither with \"" + text + "\"");
        }
        Dashboard metric = dashboard(layout, KMH, new SpeedLimitSettings(true, SpeedLimitMargin.FIXED_5));
        metric.upcomingTurn(driving(limit(65, MPH)));
        s = at(metric, 110, KMH);
        check(s.getSpeedLimit().getLimit() == 105 && s.getSpeedLimit().getUnit() == KMH && !s.getOverLimit(), "110 in a 105 with 5 km/h");
        check(at(metric, 111, KMH).getOverLimit(), "111 is over");
        String report = metric.report();
        check(!report.contains("limit") && !report.contains("105") && !report.contains("111"), "nothing of it in the report");
    }

    private static void offRemovesBoth() {
        Dashboard d = dashboard(new DashboardLayout(0, 0, 800, 480, true), MPH, new SpeedLimitSettings(false, SpeedLimitMargin.FIXED_0));
        d.upcomingTurn(driving(limit(30, MPH)));
        Dashboard.Snapshot s = at(d, 90, MPH);
        check(s.getSpeedLimit() == null && !s.getOverLimit(), "off: no badge and no tint");
    }

    private static void aTouchOnTheBadgeIsOnTheMap() {
        Dashboard d = dashboard(new DashboardLayout(74, 0, 726, 480, true), MPH, new SpeedLimitSettings());
        d.upcomingTurn(driving(limit(30, MPH)));
        at(d, 30, MPH);
        d.mapCamera(0);
        Box badge = at(d, 30, MPH).getSpeedLimit().getBox();
        check(d.nextFrame(0).getMapFollowing(), "following");
        d.touch("down", badge.getCenterX(), badge.getCenterY(), 0);
        d.touch("move", badge.getCenterX() - 60, badge.getCenterY() + 60, 50);
        d.touch("up", badge.getCenterX() - 60, badge.getCenterY() + 60, 100);
        check(!d.nextFrame(0).getMapFollowing(), "a drag begun on the badge pans the map under it");
    }

    /**
     * An alternative, a voice pin and a place's marker, each put by the map under the badge:
     * the first two are drawn and pressed beside it, and a tap on the badge takes none of them.
     */
    private static void nothingOnTheMapIsUnderTheBadge(DashboardLayout l, SpeedUnit unit) {
        String at = l.getWidth() + "x" + l.getHeight() + (l.getMapOnLeft() ? "L " : "R ") + unit + ": ";
        Dashboard d = dashboard(l, unit, new SpeedLimitSettings());
        d.upcomingTurn(driving(limit(30, MPH)));
        at(d, 30, unit);
        MapCamera camera = d.mapCamera(0);
        Box badge = d.nextFrame(0).getSpeedLimit().getBox();
        double[] under = placeAt(camera, l.getMap(), badge.getCenterX(), badge.getCenterY());

        d.pois(List.of(new ObfPoi(1, under[0], under[1], "Shell", null, "transportation", "fuel", PoiKind.GAS, null, null, "f.obf")));
        tap(d, badge.getCenterX(), badge.getCenterY());
        check(d.poiCard() == null, at + "a tap on the badge opens no hidden marker");

        d.alternatives(List.of(new AlternativeMark(7L, under[0], under[1], "+6 min")));
        Box bubble = d.nextFrame(0).getAlternativeBubbles().get(0).getBox();
        besideTheBadge(l, bubble, badge, at + "alternative");
        tap(d, badge.getCenterX(), badge.getCenterY());
        check(d.takeAlternativePick() == null, at + "a tap on the badge takes no alternative");
        tap(d, bubble.getCenterX(), bubble.getCenterY());
        check(Long.valueOf(7L).equals(d.takeAlternativePick()), at + "a tap on the bubble where it is drawn does");
        d.alternatives(List.of());

        // The panel frames the map on its pins, so the pin goes under the badge by a pan after.
        d.voicePanel(new VoicePanelContent("Go to Walmart?", null, null, List.of(new VoiceRow("Walmart", "Rockdale")), "Go",
            List.of(new VoicePin(LAT, LON, "1"))));
        d.mapCamera(0);
        Box pin = d.nextFrame(0).getVoicePins().get(0).getBox();
        int startX = l.getMap().getCenterX(), startY = l.getMap().getCenterY() + pin.getHeight() * 2;
        d.touch("down", startX, startY, 0);
        d.touch("move", startX + badge.getCenterX() - pin.getCenterX(), startY + badge.getCenterY() - pin.getCenterY(), 50);
        d.touch("up", startX + badge.getCenterX() - pin.getCenterX(), startY + badge.getCenterY() - pin.getCenterY(), 100);
        d.mapCamera(100);
        pin = d.nextFrame(100).getVoicePins().get(0).getBox();
        besideTheBadge(l, pin, badge, at + "voice pin");
        d.takeVoicePanelAction();
        tap(d, badge.getCenterX(), badge.getCenterY());
        check(d.takeVoicePanelAction() == null, at + "a tap on the badge takes no pin");
        tap(d, pin.getCenterX(), pin.getCenterY());
        check(d.takeVoicePanelAction() != null, at + "a tap on the pin where it is drawn does");
    }

    /** Moved exactly beside it, so the place really was under the badge, and under no POI button there. */
    private static void besideTheBadge(DashboardLayout l, Box bubble, Box badge, String what) {
        check(bubble.getRight() == badge.getX() - l.getMargin() && bubble.getX() >= l.getMap().getX(), what + " " + bubble + " beside " + badge);
        for (int i = 0; i < 3; i++) check(!overlaps(bubble, l.poiButton(i, badge.getY())), what + " " + bubble + " clear of POI button " + i);
    }

    /** The latitude and longitude the north-up [camera] draws at ([x], [y]). */
    private static double[] placeAt(MapCamera camera, Box pane, int x, int y) {
        double world = camera.getScale() * MapControl.DEFAULT_TILE_SIZE;
        double mercator = Math.log(Math.tan(Math.PI / 4 + Math.toRadians(camera.getLatitude()) / 2)) - 2 * Math.PI * (y - pane.getCenterY()) / world;
        return new double[] {Math.toDegrees(2 * Math.atan(Math.exp(mercator)) - Math.PI / 2),
            camera.getLongitude() + 360 * (x - pane.getCenterX()) / world};
    }

    private static void tap(Dashboard d, int x, int y) {
        d.touch("down", x, y, 1_000);
        d.touch("up", x, y, 1_050);
    }

    // --- fit -------------------------------------------------------------------------

    private static void theBadgeIsClearOfEverything(DashboardLayout l) {
        String size = l.getWidth() + "x" + l.getHeight() + (l.getMapOnLeft() ? "L " : "R ") + l.getOfferLayout().getKey();
        for (boolean card : new boolean[] {false, true}) {
            for (boolean offer : new boolean[] {false, true}) {
                int top = l.poiButtonsTop(card, offer);
                String at = size + (card ? " card" : "") + (offer ? " offer" : "") + ": ";
                List<Box> others = new ArrayList<>();
                if (card) others.add(l.getTurnCard());
                if (offer) others.add(l.getOfferCard());
                for (int i = 0; i < 3; i++) others.add(l.poiButton(i, top));
                for (int i = 0; i < 2; i++) others.add(l.zoomBubble(i));
                for (int i = 0; i < 2; i++) others.add(l.mapBubble(i));
                others.add(l.getVoiceBubble());
                others.add(l.getHomeAssistantBubble());
                others.add(l.getTrafficAttribution());
                others.add(new Box(l.getMap().getX(), l.getAttributionTop(), l.getMap().getWidth(), l.getMap().getBottom() - l.getAttributionTop()));
                for (SpeedUnit unit : SpeedUnit.values()) {
                    for (int limit : new int[] {5, 65, 88, 120, 483}) {
                        SpeedLimitSign sign = SpeedLimitSign.Companion.of(l, limit, unit, top);
                        Box box = sign.getBox();
                        Box map = l.getMap();
                        check(box.getX() >= map.getX() && box.getRight() == map.getRight() - l.getMargin() && box.getY() == top
                            && box.getBottom() <= map.getBottom(), at + "in the pane's top right");
                        for (Box other : others) check(!overlaps(box, other), at + unit + " " + box + " clear of " + other);
                        theNumberFits(sign, at + unit + " " + limit);
                    }
                }
            }
        }
    }

    private static void theNumberFits(SpeedLimitSign sign, String what) {
        double width = DashboardLayout.EM_PER_CHARACTER * sign.getTextSize() * String.valueOf(sign.getLimit()).length();
        double height = SpeedLimitSign.DIGIT_HEIGHT * sign.getTextSize();
        int inner = sign.getBox().getWidth() - 2 * sign.getBorder();
        if (sign.getUnit() == MPH) {
            check(width <= inner && height <= sign.getBox().getHeight() - 2 * sign.getBorder(), what + " fits inside the border");
        } else {
            check(sign.getBox().getWidth() == sign.getBox().getHeight(), what + " is on a disc");
            check(Math.hypot(width, height) <= inner + 0.01, what + " fits inside the ring");
        }
        check(sign.getTextSize() >= 20, what + " is at least 20 px: " + sign.getTextSize());
    }

    private static SpeedLimit limit(int value, SpeedUnit unit) { return new SpeedLimit(value, unit); }

    private static boolean overlaps(Box a, Box b) {
        return a.getX() < b.getRight() && b.getX() < a.getRight() && a.getY() < b.getBottom() && b.getY() < a.getBottom();
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
