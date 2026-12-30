// The display settings changed on the phone while a dashboard projects (docs/phone-app.md,
// "Settings"), on a desktop JVM: that a save becomes a change of just what differs, that the
// next frame has it, that what moves the layout waits for the finger and outlives a relayout,
// that a zoom the driver holds is theirs, and that day/night is as its button leaves it. The
// settings screen, the service between and the speech engine need a device.
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import com.jw6ventures.headlink.AdaptiveZoomSettings;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.ClockFormat;
import com.jw6ventures.headlink.Dashboard;
import com.jw6ventures.headlink.DashboardChoices;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.DashboardSaves;
import com.jw6ventures.headlink.DayNightMode;
import com.jw6ventures.headlink.DisplayChange;
import com.jw6ventures.headlink.Lane;
import com.jw6ventures.headlink.LaneDirection;
import com.jw6ventures.headlink.LiveDisplay;
import com.jw6ventures.headlink.Maneuvers;
import com.jw6ventures.headlink.MapCamera;
import com.jw6ventures.headlink.MapOrientation;
import com.jw6ventures.headlink.MarkerColour;
import com.jw6ventures.headlink.PaneRules;
import com.jw6ventures.headlink.PaneSettings;
import com.jw6ventures.headlink.PhoneSnapshot;
import com.jw6ventures.headlink.PoiCardContent;
import com.jw6ventures.headlink.PoiPrimary;
import com.jw6ventures.headlink.SavedSettings;
import com.jw6ventures.headlink.SpeedLimit;
import com.jw6ventures.headlink.SpeedLimitMargin;
import com.jw6ventures.headlink.SpeedLimitSettings;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.TextFloor;
import com.jw6ventures.headlink.TileContent;
import com.jw6ventures.headlink.MapShare;
import com.jw6ventures.headlink.UpcomingTurn;

public final class LiveDisplayTest {
    private static int passed;

    private static final long NOON = Instant.parse("2026-12-24T18:05:00Z").toEpochMilli();
    private static final double LAT = 30.27, LON = -97.74;
    private static final double MPH = 0.44704;

    /** Past [PaneRules.PRESS_GUARD_MS]. */
    private static final long SEEN = 1_000;

    private static final List<Lane> LANES = List.of(
        new Lane(List.of(LaneDirection.LEFT), LaneDirection.LEFT), new Lane(List.of(LaneDirection.STRAIGHT), null));

    private static final List<DayNightMode> SAVED_MODES = new ArrayList<>();

    public static void main(String[] args) {
        aSaveIsAChangeOfWhatDiffers();
        nothingIsAppliedWithNoDashboard();
        theSpeedUnitChangesEveryDistance();
        theClockAndTheMarkerChange();
        theMapChangesSidesAndNothingElse();
        theSideWaitsForTheFinger();
        theSideOutlivesARelayout();
        aPannedMapStaysWhereItIs();
        theLaneRowGoesAndComesBack();
        theLaneRowWaitsForTheFinger();
        theTextSizeChangesOnTheNextFrame();
        theTextSizeWaitsForTheFinger();
        theLimitAndItsMarginAreTakenAtOnce();
        aNewLevelIsGlidedTo();
        zoomSwitchedOffStaysWhereItIs();
        zoomSwitchedOnTakesTheSpeedNow();
        aHeldZoomIsTheDrivers();
        dayAndNightAreAsTheButtonLeavesThem();
        System.out.println("jni-host-test: ok " + passed + " live display checks");
    }

    // --- the change -----------------------------------------------------------------------

    private static SavedSettings saved(Object... pairs) {
        java.util.Map<String, Object> map = new java.util.HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], pairs[i + 1]);
        return SavedSettings.Companion.fromStored(map);
    }

    private static DisplayChange between(SavedSettings before, SavedSettings after) {
        return DisplayChange.Companion.between(before, after);
    }

    private static void aSaveIsAChangeOfWhatDiffers() {
        SavedSettings d = saved();
        check(between(d, d) == null, "a save of what was there is no change");
        check(between(d, saved("map_share", "third", "tile_left", "drive", "read_aloud", false)) == null,
            "nor is one of what waits for the next projection");
        // One at a time, so a lab attempt keeps its own unit and side when something else is saved.
        check(between(d, saved("speed_unit", SpeedUnit.KMH.getLabel())).equals(unit(SpeedUnit.KMH)), "the unit alone");
        check(between(d, saved("map_on_left", false)).equals(side(false)), "the side alone");
        check(between(d, saved("lane_guidance", false)).equals(lanes(false)), "the lanes alone");
        check(between(d, saved("day_night", "day")).equals(mode(DayNightMode.DAY)), "day/night alone");
        check(between(d, saved("minimum_text_size", "large")).equals(text(TextFloor.LARGE)), "the text size alone");
        DisplayChange clock = between(d, saved("clock_format", ClockFormat.values()[1].getKey()));
        check(clock.getClockFormat() == ClockFormat.values()[1] && clock.getSpeedUnit() == null && clock.getMapOnLeft() == null,
            "the clock, with neither unit nor side: " + clock);
        check(between(d, saved("marker_colour", "red")).getMarkerColour() == MarkerColour.RED, "the marker");
        check(!between(d, saved("adaptive_zoom", false)).getAdaptiveZoom().getEnabled(), "the zoom");
    }

    private static void nothingIsAppliedWithNoDashboard() {
        List<DisplayChange> taken = new ArrayList<>();
        LiveDisplay live = LiveDisplay.INSTANCE;
        live.saved(saved(), saved("map_on_left", false));
        check(!live.getRunning(), "nothing runs, and a save goes nowhere");
        live.setListener(change -> { taken.add(change); return kotlin.Unit.INSTANCE; });
        live.saved(saved(), saved());
        check(live.getRunning() && taken.isEmpty(), "a spinner reporting what it already showed changes nothing");
        live.saved(saved(), saved("map_on_left", false));
        check(taken.equals(List.of(side(false))), "a change is handed on once");
        live.setListener(null);
        live.saved(saved(), saved("map_on_left", false));
        check(taken.size() == 1 && !live.getRunning(), "and none after the projection");
    }

    // --- what is drawn --------------------------------------------------------------------

    private static void theSpeedUnitChangesEveryDistance() {
        Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
        d.upcomingTurn(turn(null));
        speed(d, 34 * MPH);
        d.showPoiCard(new PoiCardContent("gas ahead", List.of(), PoiPrimary.GO, "ahead", unit -> "None in the next " + unit.distance(80_000, Wording.WORDS)), NOON);
        Dashboard.Snapshot s = at(d, NOON);
        check(s.getSpeedUnit() == SpeedUnit.MPH && s.getTurnCard().getDistance().equals(SpeedUnit.MPH.distance(480, Wording.WORDS)) && s.getOverLimit(), "miles");
        d.displayChanged(unit(SpeedUnit.KMH));
        s = at(d, NOON + 33);
        check(s.getSpeedUnit() == SpeedUnit.KMH, "the header");
        check(s.getTurnCard().getDistance().equals(SpeedUnit.KMH.distance(480, Wording.WORDS)), "the turn: " + s.getTurnCard().getDistance());
        check(s.getTrip().getDistance().equals(SpeedUnit.KMH.distance(12_000, Wording.WORDS)), "the trip: " + s.getTrip().getDistance());
        check(s.getSpeedLimit().getUnit() == SpeedUnit.KMH && s.getSpeedLimit().getLimit() == 48, "the sign, and its number");
        check(s.getOverLimit(), "55 in a 48 is over, as 34 in a 30 is");
        check(s.getPoiCard().getMessage().equals("None in the next 80 km"), "what search ahead already put up: " + s.getPoiCard().getMessage());
        check(d.report().contains("dashboard_speed_unit=" + SpeedUnit.KMH.getLabel() + " "), "and the report");
        // 53 km/h is 10.4% over 48; the same speed, 33 mph, is not over 30 by more than 10%.
        speed(d, 53 / 3.6);
        check(at(d, NOON + 66).getOverLimit(), "the tint is worked out in the new unit");
        d.displayChanged(unit(SpeedUnit.MPH));
        check(!at(d, NOON + 99).getOverLimit(), "and back in the old one");
    }

    private static void theClockAndTheMarkerChange() {
        Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
        d.upcomingTurn(turn(null));
        Dashboard.Snapshot s = at(d, NOON);
        check(s.getClock().equals("18:05") && s.getTrip().getArrival().equals("18:20") && s.getMarkerColour() == MarkerColour.BLUE, "as it started");
        d.displayChanged(new DisplayChange(null, ClockFormat.values()[1], null, MarkerColour.RED, null, null, null, null));
        s = at(d, NOON);
        check(s.getClock().equals("6:05"), "the header clock: " + s.getClock());
        check(s.getTrip().getArrival().startsWith("6:20"), "the arrival: " + s.getTrip().getArrival());
        check(s.getMarkerColour() == MarkerColour.RED, "the marker");
        check(d.report().contains("dashboard_marker=red dashboard_clock=" + ClockFormat.values()[1].getKey() + " "), "the report has what is in force");
    }

    // --- the map's side -------------------------------------------------------------------

    private static void theMapChangesSidesAndNothingElse() {
        Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
        d.upcomingTurn(turn(LANES));
        Dashboard.Snapshot before = at(d, NOON);
        MapCamera camera = d.mapCamera(NOON);
        d.displayChanged(side(false));
        Dashboard.Snapshot after = at(d, NOON + SEEN);
        DashboardLayout was = before.getLayout();
        DashboardLayout now = after.getLayout();
        check(was.getMapOnLeft() && !now.getMapOnLeft() && now.getMap().getX() > now.getMedia().getX(), "the map is on the right");
        check(now.getArrangement().equals(was.getArrangement()) && now.getLaneRow() && was.getLaneRow(), "with the same panes and lane row");
        // PaneLayoutTest holds every arrangement on either side to no overlap at 726x480.
        check(now.toString().equals(new DashboardLayout(74, 0, 726, 480, false).arranged(was.getArrangement()).withLaneRow(true).toString()),
            "where a session started on that side has them: " + now);
        check(camera.equals(d.mapCamera(NOON + SEEN)), "looking at the same place, as near and the same way up");
        check(d.report().contains("map_on_left=false"), "the report has the side on show");
        // What has just moved takes no press at first.
        Box expand = now.getMapExpand();
        tap(d, expand, NOON + SEEN + 1);
        check(at(d, NOON + SEEN + 2).getLayout().getArrangement().getExpanded() == null, "a button that has just moved is not pressed");
        tap(d, expand, NOON + 3 * SEEN);
        check(at(d, NOON + 3 * SEEN).getLayout().getArrangement().getExpanded() != null, "and is soon after");
    }

    private static void theSideWaitsForTheFinger() {
        Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
        Box tile = at(d, NOON).getLayout().getMedia();
        d.touch("down", tile.getCenterX(), tile.getCenterY(), NOON + SEEN);
        d.displayChanged(side(false));
        check(at(d, NOON + SEEN + 100).getLayout().getMapOnLeft(), "nothing moves under a finger");
        d.relayout(74, 0, 726, 470);
        check(at(d, NOON + SEEN + 200).getLayout().getMapOnLeft(), "nor changes side when the head unit moves the rectangle");
        d.touch("up", tile.getCenterX(), tile.getCenterY(), NOON + SEEN + 300);
        DashboardLayout l = at(d, NOON + SEEN + 301).getLayout();
        check(!l.getMapOnLeft() && l.getHeight() == 470, "it changes when the finger lifts");
    }

    private static void theSideOutlivesARelayout() {
        Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
        at(d, NOON);
        d.displayChanged(side(false));
        at(d, NOON + 33);
        d.relayout(0, 0, 800, 480);
        check(!d.getLayout().getMapOnLeft() && d.getLayout().getWidth() == 800, "the new rectangle has the new side at once");
        check(!at(d, NOON + 66).getLayout().getMapOnLeft(), "and keeps it");
    }

    private static void aPannedMapStaysWhereItIs() {
        Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
        Box map = at(d, NOON).getLayout().getMap();
        d.touch("down", map.getCenterX(), map.getCenterY(), NOON + SEEN);
        d.touch("move", map.getCenterX() + 90, map.getCenterY() + 40, NOON + SEEN + 10);
        d.touch("up", map.getCenterX() + 90, map.getCenterY() + 40, NOON + SEEN + 20);
        MapCamera panned = d.mapCamera(NOON + SEEN + 30);
        d.displayChanged(side(false));
        check(panned.equals(d.mapCamera(NOON + SEEN + 60)) && !d.nextFrame(NOON + SEEN + 60).getMapFollowing(), "a map the driver moved is not moved again");
    }

    // --- the lane row ---------------------------------------------------------------------

    private static void theLaneRowGoesAndComesBack() {
        Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
        d.upcomingTurn(turn(LANES));
        check(at(d, NOON).getTurnCard().getLanes() != null, "lanes on the card");
        d.displayChanged(lanes(false));
        Dashboard.Snapshot s = at(d, NOON + 33);
        check(!s.getLayout().getLaneRow() && s.getTurnCard().getLanes() == null, "off: the row goes at once");
        d.displayChanged(lanes(true));
        s = at(d, NOON + 66);
        check(s.getLayout().getLaneRow() && s.getTurnCard().getLanes() != null, "on: it is back");
    }

    private static void theLaneRowWaitsForTheFinger() {
        Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
        d.upcomingTurn(turn(LANES));
        Box map = at(d, NOON).getLayout().getMap();
        d.touch("down", map.getCenterX(), map.getCenterY(), NOON + SEEN);
        d.displayChanged(lanes(false));
        Dashboard.Snapshot s = at(d, NOON + SEEN + 33);
        check(s.getLayout().getLaneRow() && s.getTurnCard().getLanes() != null, "the row stays, with its lanes, under a finger");
        d.touch("up", map.getCenterX(), map.getCenterY(), NOON + SEEN + 66);
        s = at(d, NOON + SEEN + 99);
        check(!s.getLayout().getLaneRow() && s.getTurnCard().getLanes() == null, "and goes when it lifts");
    }

    // --- the text size --------------------------------------------------------------------

    private static void theTextSizeChangesOnTheNextFrame() {
        Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
        d.upcomingTurn(turn(LANES));
        DashboardLayout was = at(d, NOON).getLayout();
        check(was.getTextFloor() == TextFloor.STANDARD && d.report().contains("dashboard_text=standard "), "as it started");
        d.displayChanged(text(TextFloor.LARGER));
        DashboardLayout now = at(d, NOON + 33).getLayout();
        check(now.getTextFloor() == TextFloor.LARGER && now.getText().getLeast() == 480f / 26, "larger on the next frame");
        check(now.toString().equals(was.toString()), "with every pane where it was: " + now);
        check(d.report().contains("dashboard_text=larger "), "and the report has it");
        d.relayout(0, 0, 800, 470);
        check(at(d, NOON + 66).getLayout().getTextFloor() == TextFloor.LARGER, "it outlives a relayout");
        d.displayChanged(lanes(false));
        check(at(d, NOON + 99).getLayout().getTextFloor() == TextFloor.LARGER, "and another setting's change");
    }

    private static void theTextSizeWaitsForTheFinger() {
        Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
        Box tile = at(d, NOON).getLayout().getMedia();
        d.touch("down", tile.getCenterX(), tile.getCenterY(), NOON + SEEN);
        d.displayChanged(text(TextFloor.LARGE));
        check(at(d, NOON + SEEN + 33).getLayout().getTextFloor() == TextFloor.STANDARD, "a list's rows do not change under a finger");
        d.touch("up", tile.getCenterX(), tile.getCenterY(), NOON + SEEN + 66);
        check(at(d, NOON + SEEN + 99).getLayout().getTextFloor() == TextFloor.LARGE, "they do when it lifts");
    }

    // --- the speed limit ------------------------------------------------------------------

    private static void theLimitAndItsMarginAreTakenAtOnce() {
        Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
        d.upcomingTurn(turn(null));
        speed(d, 34 * MPH);
        check(at(d, NOON).getSpeedLimit() != null && at(d, NOON).getOverLimit(), "34 in a 30, at 10%");
        d.displayChanged(limit(true, SpeedLimitMargin.FIXED_5));
        check(!at(d, NOON).getOverLimit() && at(d, NOON).getSpeedLimit() != null, "not by more than 5");
        d.displayChanged(limit(true, SpeedLimitMargin.FIXED_0));
        check(at(d, NOON).getOverLimit(), "and over by more than 0");
        d.displayChanged(limit(false, SpeedLimitMargin.FIXED_0));
        check(at(d, NOON).getSpeedLimit() == null && !at(d, NOON).getOverLimit(), "off: neither badge nor tint");
        d.displayChanged(limit(true, SpeedLimitMargin.FIXED_0));
        check(at(d, NOON).getSpeedLimit() != null && at(d, NOON).getOverLimit(), "on: both");
    }

    // --- the zoom -------------------------------------------------------------------------

    private static AdaptiveZoomSettings zoom(boolean on, int highway) {
        return new AdaptiveZoomSettings(on, List.of(17, 16, 15, highway), 3, 6, 1000);
    }

    /** On the highway, the glide to its level 14 over. */
    private static Dashboard highway() {
        Dashboard d = car(zoom(true, 14), true);
        speed(d, 70 * MPH);
        level(d, NOON);
        check(level(d, NOON + 1_000) == 14, "the highway's level");
        return d;
    }

    private static void aNewLevelIsGlidedTo() {
        Dashboard d = highway();
        d.displayChanged(zoomed(zoom(true, 12)));
        level(d, NOON + 2_000);
        double half = level(d, NOON + 2_500);
        check(Math.abs(half - 13) < 1e-6, "half way there in half the glide, with no wait: " + half);
        check(level(d, NOON + 3_000) == 12, "and there at its end");
        check(d.report().contains("dashboard_adaptive_zoom_levels=17,16,15,12 "), "the report has the levels in force");
    }

    private static void zoomSwitchedOffStaysWhereItIs() {
        Dashboard d = highway();
        d.displayChanged(zoomed(zoom(false, 14)));
        check(level(d, NOON + 2_000) == 14, "the level on show stays");
        speed(d, 5 * MPH);
        level(d, NOON + 3_000);
        check(level(d, NOON + 60_000) == 14, "whatever the speed does then");
        Box plus = d.getLayout().zoomBubble(0);
        tap(d, plus, NOON + 61_000);
        check(level(d, NOON + 61_100) != 14, "until the driver zooms");
    }

    private static void zoomSwitchedOnTakesTheSpeedNow() {
        Dashboard d = car(zoom(false, 14), true);
        speed(d, 70 * MPH);
        check(level(d, NOON) == 16, "off: the fixed view");
        d.displayChanged(zoomed(zoom(true, 14)));
        level(d, NOON + 100);
        check(level(d, NOON + 1_100) == 14, "on: the speed's band with no wait, glided to");
    }

    private static void aHeldZoomIsTheDrivers() {
        Dashboard d = highway();
        tap(d, d.getLayout().zoomBubble(1), NOON + 2_000);
        double held = level(d, NOON + 2_100);
        check(held != 14, "the driver's own zoom: " + held);
        for (AdaptiveZoomSettings next : List.of(zoom(true, 12), zoom(false, 12), zoom(true, 13))) {
            d.displayChanged(zoomed(next));
            level(d, NOON + 3_000);
            check(level(d, NOON + 10_000) == held, "no change on the phone moves it: " + next);
        }
        tap(d, d.getLayout().mapBubble(0), NOON + 11_000);
        level(d, NOON + 11_100);
        check(level(d, NOON + 13_000) == 13, "until recentre, and then it is the new level");
    }

    // --- day and night --------------------------------------------------------------------

    private static void dayAndNightAreAsTheButtonLeavesThem() {
        for (DayNightMode wanted : List.of(DayNightMode.DAY, DayNightMode.NIGHT)) {
            Dashboard pressed = car(AdaptiveZoomSettings.Companion.getOFF(), true);
            pressed.restriction("0", "true");
            at(pressed, NOON);
            long now = NOON + SEEN;
            while (at(pressed, now).getDayNight() != wanted) tap(pressed, pressed.getLayout().headerIcon(1), now += SEEN);
            Dashboard.Snapshot button = at(pressed, now);

            SAVED_MODES.clear();
            Dashboard d = car(AdaptiveZoomSettings.Companion.getOFF(), true);
            d.restriction("0", "true");
            at(d, NOON);
            d.displayChanged(mode(wanted));
            Dashboard.Snapshot phone = at(d, NOON + SEEN);
            check(phone.getDayNight() == wanted && phone.getNight() == button.getNight() && d.isNight() == (wanted == DayNightMode.NIGHT),
                "the same palette from the phone: " + wanted);
            check(d.report().contains("dashboard_day_night_presses=0"), "which is no press");
            check(SAVED_MODES.isEmpty(), "and is not saved a second time");
            tap(d, d.getLayout().headerIcon(1), NOON + 2 * SEEN);
            check(SAVED_MODES.equals(List.of(wanted.next())), "the button goes on from there");
        }
    }

    // --- helpers --------------------------------------------------------------------------

    private static DisplayChange unit(SpeedUnit unit) { return new DisplayChange(unit, null, null, null, null, null, null, null); }

    private static DisplayChange side(boolean left) { return new DisplayChange(null, null, left, null, null, null, null, null); }

    private static DisplayChange zoomed(AdaptiveZoomSettings zoom) { return new DisplayChange(null, null, null, null, zoom, null, null, null); }

    private static DisplayChange limit(boolean shown, SpeedLimitMargin margin) {
        return new DisplayChange(null, null, null, null, null, new SpeedLimitSettings(shown, margin), null, null);
    }

    private static DisplayChange lanes(boolean on) { return new DisplayChange(null, null, null, null, null, null, on, null); }

    private static DisplayChange text(TextFloor floor) { return new DisplayChange(null, null, null, null, null, null, null, null, floor); }

    private static DisplayChange mode(DayNightMode mode) { return new DisplayChange(null, null, null, null, null, null, null, mode); }

    /** Ford's 726x480, as the service builds it: the map on the left, mph, and the press guard on. */
    private static Dashboard car(AdaptiveZoomSettings zoom, boolean lanes) {
        DashboardChoices c = new DashboardChoices();
        PaneSettings panes = new PaneSettings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.HALF, false, false, false, false);
        DashboardChoices choices = c.copy(c.getMarkerColour(), c.getDayNight(), c.getDiagnostics(), c.getNotificationsPaused(),
            c.getRememberedNight(), c.getVoiceGuidance(), c.getWeather(), c.getAlertLevel(), c.getClockFormat(), c.getHomeAssistant(),
            zoom, c.getVoiceInput(), c.getSpeedLimit(), panes, PaneRules.PRESS_GUARD_MS, lanes, c.getTextFloor());
        Dashboard d = new Dashboard(new DashboardLayout(74, 0, 726, 480, true), "t", ZoneId.of("UTC"), Wording.WORDS, SpeedUnit.MPH,
            MapOrientation.NORTH_UP, o -> kotlin.Unit.INSTANCE, choices,
            new DashboardSaves(mode -> { SAVED_MODES.add(mode); return kotlin.Unit.INSTANCE; }));
        speed(d, 0);
        return d;
    }

    private static void speed(Dashboard d, double metresPerSecond) {
        d.phone(new PhoneSnapshot(-1, false, -1, "-", LAT, LON, 0.0, metresPerSecond));
    }

    /** On a 30 mph road, 480 m from a turn and 12 km and 15 minutes from the end. */
    private static UpcomingTurn turn(List<Lane> lanes) {
        return new UpcomingTurn("Turn right onto Main Street", 480.0, Maneuvers.TURN_NORMAL_RIGHT, 0, "Main Street", 12_000.0, 900,
            List.of(), new SpeedLimit(30, SpeedUnit.MPH), lanes, true);
    }

    private static Dashboard.Snapshot at(Dashboard d, long now) {
        d.mapCamera(now);
        return d.nextFrame(now);
    }

    private static double level(Dashboard d, long now) {
        return Math.round(Math.log(d.mapCamera(now).getScale()) / Math.log(2) * 1e9) / 1e9;
    }

    private static void tap(Dashboard d, Box box, long now) {
        d.touch("down", box.getCenterX(), box.getCenterY(), now);
        d.touch("up", box.getCenterX(), box.getCenterY(), now);
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
