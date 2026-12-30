// Lane guidance on a desktop JVM: what a lane can be, the lanes kept through everything that
// makes one route from another and through the route file, a file from before them read with
// none and a malformed one refused, the bytes the cluster's lanes cross the JNI bridge as, when
// the follower says they are near enough to show on a motorway and on a street, and on the
// dashboard the row and what makes it go: distance, every state with no maneuver, the setting,
// too many lanes, an offer too narrow for them, and a finger on the glass.
// OsmAndRoutingTest reads lanes off a route over a synthetic map; PaneLayoutTest places the row.
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.ClusterLanes;
import com.jw6ventures.headlink.Dashboard;
import com.jw6ventures.headlink.DashboardChoices;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.FollowResult;
import com.jw6ventures.headlink.FollowState;
import com.jw6ventures.headlink.Lane;
import com.jw6ventures.headlink.LaneDirection;
import com.jw6ventures.headlink.LiveAlternative;
import com.jw6ventures.headlink.Maneuvers;
import com.jw6ventures.headlink.MapShare;
import com.jw6ventures.headlink.NextStep;
import com.jw6ventures.headlink.OfferCause;
import com.jw6ventures.headlink.OfferLayout;
import com.jw6ventures.headlink.OfferReason;
import com.jw6ventures.headlink.PaneSettings;
import com.jw6ventures.headlink.PhoneSnapshot;
import com.jw6ventures.headlink.Route;
import com.jw6ventures.headlink.RouteFollower;
import com.jw6ventures.headlink.RouteLanes;
import com.jw6ventures.headlink.RouteLimits;
import com.jw6ventures.headlink.RoutePreview;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.TileContent;
import com.jw6ventures.headlink.TollCheck;
import com.jw6ventures.headlink.TrafficDisplay;
import com.jw6ventures.headlink.TrafficOffer;
import com.jw6ventures.headlink.TurnCommand;
import com.jw6ventures.headlink.TurnState;
import com.jw6ventures.headlink.UpcomingTurn;

public final class LaneGuidanceTest {
    private static final double LAT = 30.0, LON = -97.0;
    private static final LaneDirection LEFT = LaneDirection.LEFT, THROUGH = LaneDirection.STRAIGHT, RIGHT = LaneDirection.RIGHT,
        SLIGHT_RIGHT = LaneDirection.SLIGHT_RIGHT;
    /** The exit from the motorway, and the turn off the street after it. */
    private static final List<Lane> EXIT = List.of(lane(null, THROUGH), lane(SLIGHT_RIGHT, THROUGH, SLIGHT_RIGHT));
    private static final List<Lane> TURN = List.of(lane(LEFT, LEFT), lane(null, THROUGH), lane(null, THROUGH, RIGHT));
    private static int passed;

    public static void main(String[] args) throws Exception {
        aLaneHasOneToThreeDirectionsFromTheLeft();
        aRouteKeepsItsLanes();
        theRouteFileCarriesThem();
        aMalformedFileIsRefused();
        theClusterGetsAByteForEachDirection();
        theFollowerSaysWhenTheyAreNear();
        for (OfferLayout offer : OfferLayout.values()) {
            for (int[] size : new int[][] {{0, 0, 1920, 1080}, {74, 0, 726, 480}, {0, 0, 800, 480}}) {
                DashboardLayout layout = new DashboardLayout(size[0], size[1], size[2], size[3], true, offer);
                theCardHasTheRowOnlyWithLanes(layout);
                tooManyLanesGetNoRow(layout);
                theyStayDuringAnOffer(layout);
                aFingerOnTheGlassHoldsTheRow(layout);
                for (MapShare share : MapShare.values()) {
                    anOfferLeavesTheLanes(layout, share);
                    anOfferUnderAFingerWaits(layout, share);
                    withNoRowAnOfferDoesNotWait(layout, share);
                }
            }
        }
        theSettingRemovesTheRow();
        System.out.println("jni-host-test: ok " + passed + " lane guidance checks");
    }

    private static Lane lane(LaneDirection taken, LaneDirection... directions) { return new Lane(List.of(directions), taken); }

    /** The first [count] lanes of a road that wide, the last for the route. */
    private static List<Lane> wide(int count) {
        List<Lane> lanes = new ArrayList<>();
        for (int i = 1; i < count; i++) lanes.add(lane(null, THROUGH));
        lanes.add(lane(RIGHT, RIGHT));
        return lanes;
    }

    // --- the model -------------------------------------------------------------------

    private static void aLaneHasOneToThreeDirectionsFromTheLeft() {
        check(!lane(null, THROUGH).getUsed() && lane(LEFT, LEFT, THROUGH).getUsed(), "used when the route takes a way out of it");
        refused(() -> lane(null), "no direction");
        refused(() -> lane(null, LaneDirection.SHARP_LEFT, LEFT, THROUGH, RIGHT), "four directions");
        refused(() -> lane(null, THROUGH, LEFT), "directions out of order");
        refused(() -> lane(null, LEFT, LEFT), "a direction twice");
        refused(() -> lane(RIGHT, LEFT, THROUGH), "a way taken that the lane does not go");
        check(RouteLanes.Companion.valid(wide(16)) && !RouteLanes.Companion.valid(wide(17)), "16 lanes at most");
        check(!RouteLanes.Companion.valid(List.of()) && !RouteLanes.Companion.valid(List.of(lane(null, THROUGH))), "and one the route uses");
        for (LaneDirection d : LaneDirection.values()) check(LaneDirection.Companion.of(d.getCode()) == d, "a code each: " + d);
    }

    private static void refused(Runnable build, String what) {
        try {
            build.run();
        } catch (IllegalArgumentException expected) {
            check(true, what);
            return;
        }
        check(false, what + " is refused");
    }

    /**
     * 41 points 111 m apart, north: a motorway to point 20, where the exit is, then a street
     * with a turn that has no lanes at point 25 and one that has at 35.
     */
    private static Route laned() {
        int n = 41;
        double[] lats = new double[n], lons = new double[n];
        float[] seconds = new float[n];
        boolean[] fast = new boolean[n];
        for (int i = 0; i < n; i++) {
            lats[i] = LAT + 0.001 * i;
            lons[i] = LON;
            seconds[i] = 5f * i;
            fast[i] = i < 20;
        }
        int[] at = {20, 25, 35}, commands = {TurnCommand.EXIT_RIGHT, TurnCommand.TURN_RIGHT, TurnCommand.TURN_LEFT};
        Route bare = new Route(lats, lons, 4448, 200, at, new int[3], commands, seconds);
        List<List<Lane>> lanes = Arrays.asList(EXIT, null, TURN);
        return new Route(lats, lons, 4448, 200, at, new int[3], commands, seconds, new int[0], new String[0], 121, null, 0,
            false, bare.getExitSigns(), bare.getPaceClasses(), 1.0, List.of(), 200.0, null, RouteLimits.Companion.getNONE(),
            new RouteLanes(lanes, fast));
    }

    /** [route] has the lanes of [laned] from its point [dropped] on, for the maneuvers from there. */
    private static void sameLanes(Route route, int dropped, String what) {
        int[] at = route.getManeuverIndices();
        check(route.getLanes().getManeuvers().size() == at.length, what + ": lanes or none for every maneuver");
        for (int k = 0; k < at.length; k++) {
            int point = at[k] + dropped;
            List<Lane> expected = point == 20 ? EXIT : point == 35 ? TURN : null;
            check(java.util.Objects.equals(expected, route.getLanes().at(k)), what + ", maneuver at " + point + ": " + route.getLanes().at(k));
        }
        for (int i = 0; i < route.getPoints(); i++) {
            check(route.getLanes().shownWithinM(i) == (i + dropped < 20 ? 1609.0 : 402.0), what + ": the distance at " + (i + dropped));
        }
    }

    private static void aRouteKeepsItsLanes() {
        Route route = laned();
        sameLanes(route, 0, "as built");
        check(route.getLanes().getKnown() == 2, "two of three maneuvers have them");
        sameLanes(route.withTimeScale(1.2), 0, "scaled");
        sameLanes(route.withNogos(3, false), 0, "shaped by traffic");
        sameLanes(route.withTollCheck(new TollCheck(TollCheck.Kind.KEPT, 20, 25.0), 1.0), 0, "toll checked");
        for (int from : new int[] {2, 20, 21, 30, 36}) sameLanes(route.remainder(from), from, "the rest from " + from);
        Route best = new Route(new double[] {LAT, LAT + 0.02, LAT + 0.040}, new double[] {LON, LON + 0.05, LON}, 11000, 500,
            new int[0], new int[0], new int[0]);
        Route through = LiveAlternative.Companion.throughOwn(best, route);
        check(through != route && through.getVia() != null, "the alternative has a stretch of its own to go through");
        sameLanes(through, 0, "taken as an alternative");
        sameLanes(through.withoutVia(), 0, "and without its via point");
        RouteLanes none = RouteLanes.Companion.getNONE();
        check(none.at(0) == null && none.from(3, List.of(1)).at(0) == null && none.shownWithinM(0) == 402.0, "a route with none known has none");
    }

    // --- the route file ----------------------------------------------------------------

    private interface FileTest { void run(File file) throws Exception; }

    private static void withFile(FileTest test) throws Exception {
        File dir = Files.createTempDirectory("lanes").toFile();
        try {
            File file = RoutePreview.INSTANCE.choiceFile(dir);
            RoutePreview.INSTANCE.writeChoice(file, 1L, laned());
            test.run(file);
        } finally {
            for (File f : dir.listFiles()) f.delete();
            dir.delete();
        }
    }

    /** Version 9's block: a flag; two lanes (1+1+1, 1+2+1) and a count; none; three lanes (3, 3, 4) and a count; a flag a point. */
    private static final int BLOCK = 1 + (1 + 3 + 4) + 1 + (1 + 3 + 3 + 4) + 41;

    private static void theRouteFileCarriesThem() throws Exception {
        withFile(file -> {
            sameLanes(RoutePreview.INSTANCE.readChoice(file).getSecond(), 0, "read back");
            byte[] bytes = Files.readAllBytes(file.toPath());
            byte[] old = Arrays.copyOf(bytes, bytes.length - BLOCK);
            old[3] = 8;
            Files.write(file.toPath(), old);
            Route restored = RoutePreview.INSTANCE.readChoice(file).getSecond();
            check(restored.getPoints() == 41 && restored.getManeuverIndices().length == 3 && restored.getLanes().getKnown() == 0,
                "a version 8 file reads back with no lanes");
        });
    }

    private static void aMalformedFileIsRefused() throws Exception {
        withFile(file -> {
            byte[] bytes = Files.readAllBytes(file.toPath());
            int block = bytes.length - BLOCK;
            check(bytes[block] == 1 && bytes[block + 1] == 2 && bytes[block + 2] == 1, "the block is where it is thought to be");
            // The first lane is its number of directions, one, that direction's code, and none taken.
            Object[][] damage = {{1, 17, "17 lanes"}, {1, 255, "255 lanes"}, {2, 0, "a lane with no direction"}, {2, 4, "a lane with four"},
                {3, 0, "direction 0"}, {3, 12, "direction 12"}, {4, 12, "direction 12 taken"}, {4, 3, "a direction taken that the lane has not"}};
            for (Object[] d : damage) {
                byte[] odd = bytes.clone();
                odd[block + (Integer) d[0]] = (byte) (int) (Integer) d[1];
                refusedFile(file, odd, (String) d[2]);
            }
            byte[] unused = bytes.clone();
            unused[block + 8] = 0;
            refusedFile(file, unused, "lanes of which the route uses none");
            refusedFile(file, Arrays.copyOf(bytes, bytes.length - 1), "a file cut short");
        });
    }

    private static void refusedFile(File file, byte[] bytes, String what) throws IOException {
        Files.write(file.toPath(), bytes);
        try {
            RoutePreview.INSTANCE.readChoice(file);
        } catch (IOException expected) {
            check(true, what);
            return;
        }
        check(false, what + " is refused");
    }

    // --- the cluster --------------------------------------------------------------------

    private static void theClusterGetsAByteForEachDirection() {
        check(ClusterLanes.INSTANCE.packed(null).length == 0, "no lanes, no bytes");
        byte[] turn = ClusterLanes.INSTANCE.packed(TURN);
        check(Arrays.equals(turn, new byte[] {0x34, 0x21, 0x21, 0x05}), "left taken, through, through or right: " + Arrays.toString(turn));
        // LaneShape, by the order LaneDirection is declared in; a keep goes out as a slight turn.
        int[] shapes = {8, 6, 4, 2, 2, 1, 3, 3, 5, 7, 9};
        for (LaneDirection d : LaneDirection.values()) {
            check(ClusterLanes.INSTANCE.packed(List.of(lane(null, d)))[0] == (byte) (0x20 | shapes[d.ordinal()]), "the shape of " + d);
        }
    }

    // --- when they are near --------------------------------------------------------------

    /** Point [i] of [laned], and [metres] back along it. */
    private static double before(int i, double metres) { return LAT + 0.001 * i - metres / 111_195.0; }

    private static void theFollowerSaysWhenTheyAreNear() {
        RouteFollower f = new RouteFollower(laned(), 1);
        NextStep step = f.update(LAT - 0.001, LON, 0).getStep();
        check(step.getLanes() == EXIT && step.getLanesNear() == null, "joining: the maneuver has them, and none are shown");
        step = f.update(before(20, 1620), LON, 1000).getStep();
        check(step.getLanes() == EXIT && step.getLanesNear() == null, "more than a mile from the exit: not yet");
        FollowResult near = f.update(before(20, 1600), LON, 2000);
        check(near.getStep().getLanesNear() == EXIT, "within a mile on a motorway");
        check(UpcomingTurn.guiding(near.getState(), near.getStep(), 60).getLanes() == EXIT, "and the turn card is given them");
        check(f.update(before(20, 5), LON, 3000).getStep().getLanesNear() == EXIT, "and up to the exit");
        step = f.update(before(25, 100), LON, 4000).getStep();
        check(step.getLanes() == null && step.getLanesNear() == null, "a turn with no lanes has none, however near");
        step = f.update(before(35, 410), LON, 5000).getStep();
        check(step.getLanes() == TURN && step.getLanesNear() == null, "more than a quarter of a mile from a street's turn: not yet");
        check(f.update(before(35, 395), LON, 6000).getStep().getLanesNear() == TURN, "within it");
        FollowResult r = null;
        for (int i = 0; i < 6; i++) r = f.update(before(35, 300), LON + 0.002, 7000 + 1000 * i);
        check(r.getState() == FollowState.OFF_ROUTE && r.getStep().getLanesNear() == null, "off the route: none");
        check(f.update(before(35, 300), LON, 20_000).getStep().getLanesNear() == TURN, "back on it: again");
        step = f.update(before(40, 200), LON, 21_000).getStep();
        check(step.getManeuver().getType() == Maneuvers.DESTINATION && step.getLanes() == null, "the destination has none");
        check(f.update(before(40, 0), LON, 22_000).getStep() == null, "arrived: no step to carry any");
    }

    // --- the dashboard -------------------------------------------------------------------

    private static Dashboard dashboard(DashboardLayout layout, boolean shown) {
        return dashboard(layout, shown, new DashboardChoices().getPanes());
    }

    private static Dashboard dashboard(DashboardLayout layout, boolean shown, PaneSettings panes) {
        DashboardChoices d = new DashboardChoices();
        DashboardChoices choices = d.copy(d.getMarkerColour(), d.getDayNight(), d.getDiagnostics(), d.getNotificationsPaused(),
            d.getRememberedNight(), d.getVoiceGuidance(), d.getWeather(), d.getAlertLevel(), d.getClockFormat(), d.getHomeAssistant(),
            d.getAdaptiveZoom(), d.getVoiceInput(), d.getSpeedLimit(), panes, d.getPressGuardMillis(), shown, d.getTextFloor());
        Dashboard dashboard = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS, SpeedUnit.MPH, com.jw6ventures.headlink.MapOrientation.NORTH_UP,
            o -> kotlin.Unit.INSTANCE, choices);
        dashboard.phone(new PhoneSnapshot(-1, false, -1, "-", LAT, LON, 0.0, 10.0));
        return dashboard;
    }

    private static UpcomingTurn turn(List<Lane> lanes) {
        return new UpcomingTurn("Turn right onto Main Street", 300.0, Maneuvers.TURN_NORMAL_RIGHT, 0, "Main Street", 4023.0, 600,
            List.of(), null, lanes);
    }

    /** The frame after guidance says [turn]. */
    private static Dashboard.Snapshot frame(Dashboard d, UpcomingTurn turn) {
        d.upcomingTurn(turn);
        d.mapCamera(0);
        return d.nextFrame(0);
    }

    private static String at(DashboardLayout l) { return l.getWidth() + "x" + l.getHeight() + " " + l.getOfferLayout().getKey() + ": "; }

    private static void theCardHasTheRowOnlyWithLanes(DashboardLayout layout) {
        String at = at(layout);
        Dashboard d = dashboard(layout, true);
        Dashboard.Snapshot without = frame(d, turn(null));
        Box bare = without.getLayout().getTurnCard();
        check(!without.getLayout().getLaneRow() && bare.equals(layout.getTurnCard()) && without.getTurnCard().getLanes() == null, at + "none: the card as ever");
        int marker = without.getMapMarker().getSecond();
        Dashboard.Snapshot with = frame(d, turn(TURN));
        check(with.getLayout().getLaneRow() && with.getTurnCard().getLanes() == TURN, at + "lanes near: a row with them");
        check(with.getLayout().getTurnCard().getHeight() > bare.getHeight() && with.getTurnCard().getLine().equals("Main Street"),
            at + "a taller card, the street still on it");
        check(with.getMapMarker().getSecond() > marker, at + "the vehicle is drawn lower, under it");
        check(with.getPoiButtons().getTop() == with.getLayout().getTurnCard().getBottom() + layout.getMargin(), at + "and the place buttons");
        for (TurnState state : List.of(TurnState.REROUTING, TurnState.ARRIVED, TurnState.WAITING, TurnState.FINDING,
                TurnState.NO_ROUTE, TurnState.NO_MAP, TurnState.TRACK_ONLY)) {
            frame(d, turn(TURN));
            Dashboard.Snapshot s = frame(d, new UpcomingTurn(state));
            check(!s.getLayout().getLaneRow() && s.getLayout().getTurnCard().equals(bare), at + "no row with \"" + state + "\"");
        }
        frame(d, turn(TURN));
        check(!frame(d, null).getLayout().getLaneRow(), at + "nor with no route");
        String report = d.report();
        check(!report.contains("LEFT") && !report.contains("STRAIGHT"), at + "nothing of them in the report");
    }

    private static void tooManyLanesGetNoRow(DashboardLayout layout) {
        String at = at(layout);
        Dashboard d = dashboard(layout, true);
        check(frame(d, turn(wide(6))).getTurnCard().getLanes().size() == 6, at + "six fit");
        int most = 1;
        while (layout.laneRowFits(most + 1, false)) most++;
        check(frame(d, turn(wide(most))).getLayout().getLaneRow(), at + "as many as fit: " + most);
        Dashboard.Snapshot s = frame(d, turn(wide(most + 1)));
        check(!s.getLayout().getLaneRow() && s.getTurnCard().getLanes() == null && s.getLayout().getTurnCard().equals(layout.getTurnCard()),
            at + "one more: no row, and the normal height");
    }

    private static TrafficDisplay offered() {
        return new TrafficDisplay(null, 420, new TrafficOffer(1, laned(), 420, new OfferReason(OfferCause.QUEUE, "I-35E"), LAT, LON));
    }

    private static void theyStayDuringAnOffer(DashboardLayout layout) {
        String at = at(layout);
        Dashboard d = dashboard(layout, true);
        frame(d, turn(TURN));
        d.traffic(offered());
        Dashboard.Snapshot s = frame(d, turn(TURN));
        check(s.getOffer() != null && s.getLayout().getLaneRow() && s.getTurnCard().getLanes() == TURN, at + "three lanes stay beside an offer");
        Box take = s.getLayout().offerButton(0);
        check(take.getWidth() == layout.offerButton(0).getWidth() && take.getHeight() == layout.offerButton(0).getHeight(), at + "Take keeps its size");
        d.touch("down", take.getCenterX(), take.getCenterY(), 0);
        d.touch("up", take.getCenterX(), take.getCenterY(), 0);
        check(d.takeOfferAnswer() != null, at + "and is pressed where it is drawn");
        if (layout.getOfferLayout() == OfferLayout.SIDE_BY_SIDE) {
            Dashboard wide = dashboard(layout, true);
            check(frame(wide, turn(wide(8))).getLayout().getLaneRow(), at + "eight lanes fit the whole card");
            wide.traffic(offered());
            s = frame(wide, turn(wide(8)));
            check(!s.getLayout().getLaneRow() && s.getTurnCard().getLanes() == null, at + "and not its two fifths");
        }
    }

    private static void aFingerOnTheGlassHoldsTheRow(DashboardLayout layout) {
        String at = at(layout);
        Dashboard d = dashboard(layout, true);
        frame(d, turn(null));
        Box map = layout.getMap();
        d.touch("down", map.getCenterX(), map.getCenterY(), 0);
        Dashboard.Snapshot s = frame(d, turn(TURN));
        check(!s.getLayout().getLaneRow() && s.getTurnCard().getLanes() == null, at + "nothing moves under a finger, and no lane is drawn outside a row");
        d.touch("up", map.getCenterX(), map.getCenterY(), 0);
        check(frame(d, turn(TURN)).getLayout().getLaneRow(), at + "the row comes when it lifts");
    }

    /** A dashboard whose map takes [share] of the width, on a route with a turn coming. */
    private static Dashboard sharing(DashboardLayout layout, MapShare share) {
        return sharing(layout, share, true);
    }

    private static Dashboard sharing(DashboardLayout layout, MapShare share, boolean shown) {
        return dashboard(layout, shown, new PaneSettings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, share, false, false, false, false));
    }

    /** The row, its lanes and everything pressed under it, before an offer, while it is up and after it goes. */
    private static void anOfferLeavesTheLanes(DashboardLayout layout, MapShare share) {
        String at = at(layout) + share + ": ";
        List<Lane> two = wide(2);
        Dashboard d = sharing(layout, share);
        Dashboard.Snapshot before = frame(d, turn(two));
        check(before.getLayout().getArrangement().getShare() == share, at + "the share asked for");
        Box take = before.getLayout().withLaneRow(false).offerButton(0), keep = before.getLayout().withLaneRow(false).offerButton(1);
        laned(before, two, false, at + "before an offer");
        d.traffic(offered());
        Dashboard.Snapshot during = frame(d, turn(two));
        laned(during, two, true, at + "during an offer");
        sameSize(during.getLayout().offerButton(0), take, at + "Take");
        sameSize(during.getLayout().offerButton(1), keep, at + "Keep");
        d.traffic(TrafficDisplay.Companion.getEMPTY());
        Dashboard.Snapshot after = frame(d, turn(two));
        laned(after, two, false, at + "after an offer");
        check(after.getPoiButtons().equals(before.getPoiButtons()), at + "and the place buttons are back");
    }

    /** The lanes are drawn inside the card, and the card and the map's controls under it are apart. */
    private static void laned(Dashboard.Snapshot s, List<Lane> lanes, boolean offer, String at) {
        DashboardLayout l = s.getLayout();
        check((s.getOffer() != null) == offer && l.getLaneRow() && s.getTurnCard().getLanes() == lanes, at + ": the lanes are shown");
        Box card = offer ? l.getOfferCard() : l.getTurnCard();
        for (int i = 0; i < lanes.size(); i++) check(within(l.laneCell(i, lanes.size(), offer), card), at + ": lane " + i + " is on the card");
        apart(l, card, offer, at);
    }

    private static void apart(DashboardLayout l, Box card, boolean offer, String at) {
        List<Box> controls = new ArrayList<>(List.of(card, l.getVoiceBubble(), l.getMapExpand()));
        for (int i = 0; i < 2; i++) controls.addAll(List.of(l.mapBubble(i), l.zoomBubble(i)));
        for (int i = 0; i < 3; i++) controls.add(l.poiButton(i, l.poiButtonsTop(true, offer)));
        for (int i = 0; i < controls.size(); i++) {
            check(within(controls.get(i), l.getMap()), at + ": on the map: " + controls.get(i));
            for (int j = 0; j < i; j++) check(!controls.get(i).overlaps(controls.get(j)), at + ": apart: " + controls.get(i) + " and " + controls.get(j));
        }
    }

    private static boolean within(Box box, Box outer) {
        return box.getX() >= outer.getX() && box.getY() >= outer.getY() && box.getRight() <= outer.getRight() && box.getBottom() <= outer.getBottom();
    }

    private static void sameSize(Box now, Box was, String what) {
        check(now.getWidth() == was.getWidth() && now.getHeight() == was.getHeight(), what + " keeps its size: " + now + ", was " + was);
    }

    /** With the setting off, or no lanes in the map, an offer divides the card and frames both routes at once, finger or not. */
    private static void withNoRowAnOfferDoesNotWait(DashboardLayout layout, MapShare share) {
        for (boolean shown : new boolean[] {false, true}) {
            List<Lane> lanes = shown ? null : TURN;
            String at = at(layout) + share + (shown ? ", no lanes in the map: " : ", the setting off: ");
            Dashboard d = sharing(layout, share, shown);
            Dashboard.Snapshot before = frame(d, turn(lanes));
            check(!before.getLayout().getLaneRow() && before.getMapFollowing(), at + "no row, and a map that follows");
            Box map = before.getLayout().getMap();
            d.touch("down", map.getCenterX(), map.getBottom() - map.getHeight() / 4, 0);
            d.traffic(offered());
            Dashboard.Snapshot held = frame(d, turn(lanes));
            check(held.getOffer() != null && d.shownOffer() != null, at + "the offer is up under the finger");
            check(!held.getMapFollowing(), at + "with both routes in view");
            d.traffic(TrafficDisplay.Companion.getEMPTY());
            Dashboard.Snapshot gone = frame(d, turn(lanes));
            check(gone.getOffer() == null && gone.getMapFollowing(), at + "and withdrawn under it");
        }
    }

    /** With a lane row up, an offer that comes while a finger is down is put up with the layout made for it, once the finger lifts. */
    private static void anOfferUnderAFingerWaits(DashboardLayout layout, MapShare share) {
        for (int count : new int[] {2, 6, 8}) {
            String at = at(layout) + share + ", " + count + " lanes: ";
            Dashboard d = sharing(layout, share);
            Dashboard.Snapshot before = frame(d, turn(wide(count)));
            check(before.getLayout().getLaneRow(), at + "a row before");
            Box map = before.getLayout().getMap();
            d.touch("down", map.getCenterX(), map.getBottom() - map.getHeight() / 4, 0);
            d.traffic(offered());
            Dashboard.Snapshot held = frame(d, turn(wide(count)));
            check(held.getOffer() == null && d.shownOffer() == null, at + "no offer under a finger");
            check(held.getLayout().getLaneRow() && held.getTurnCard().getLanes() != null, at + "and no row without its lanes");
            check(held.getPoiButtons().equals(before.getPoiButtons()), at + "nothing has moved");
            apart(held.getLayout(), held.getLayout().getTurnCard(), false, at + "held");
            d.touch("up", map.getCenterX(), map.getBottom() - map.getHeight() / 4, 0);
            Dashboard.Snapshot lifted = frame(d, turn(wide(count)));
            check(lifted.getOffer() != null && !lifted.getMapFollowing(), at + "it comes when the finger lifts, with both routes in view");
            check(lifted.getLayout().getLaneRow() == (lifted.getTurnCard().getLanes() != null), at + "a row only with lanes in it");
            apart(lifted.getLayout(), lifted.getLayout().getOfferCard(), true, at + "lifted");

            Dashboard gone = sharing(layout, share);
            frame(gone, turn(wide(count)));
            gone.touch("down", map.getCenterX(), map.getBottom() - map.getHeight() / 4, 0);
            gone.traffic(offered());
            gone.traffic(TrafficDisplay.Companion.getEMPTY());
            gone.touch("up", map.getCenterX(), map.getBottom() - map.getHeight() / 4, 0);
            check(frame(gone, turn(wide(count))).getOffer() == null, at + "one withdrawn meanwhile never comes");
        }
    }

    private static void theSettingRemovesTheRow() {
        DashboardLayout layout = new DashboardLayout(0, 0, 800, 480, true);
        Dashboard.Snapshot s = frame(dashboard(layout, false), turn(TURN));
        check(!s.getLayout().getLaneRow() && s.getTurnCard().getLanes() == null && s.getLayout().getTurnCard().equals(layout.getTurnCard()),
            "off: the card as it was");
        check(new DashboardChoices().getLaneGuidance(), "on unless the driver turns it off");
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
