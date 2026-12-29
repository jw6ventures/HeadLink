// Dashboard part 2a on a desktop JVM (P7.4, P7.5): the turn card over the map pane, the
// trip panel that takes the favourites tile during a trip, End route, the idle media pane's
// player rows with Resume, and the empty favourites text. Since P8.2 also the voice toggle
// beside End route: its box at every display both ways round, its press, and its state. Dashboard, DashboardLayout,
// MapControl and Maneuvers are pure Kotlin with no Android API, so these are the classes
// the app draws from. Text widths are estimated at DashboardLayout.EM_PER_CHARACTER (a
// generous 0.62 em a character), not measured by a real font: the frames are the check of
// the drawing itself.
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import com.jw6ventures.headlink.AlternativeBubble;
import com.jw6ventures.headlink.LiveAlternative;
import com.jw6ventures.headlink.AlternativeMark;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.Dashboard;
import com.jw6ventures.headlink.DashboardChoices;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.DashboardWord;
import com.jw6ventures.headlink.DayNightMode;
import com.jw6ventures.headlink.Favorite;
import com.jw6ventures.headlink.GlyphShape;
import com.jw6ventures.headlink.LaterStep;
import com.jw6ventures.headlink.Maneuver;
import com.jw6ventures.headlink.ManeuverGlyph;
import com.jw6ventures.headlink.Maneuvers;
import com.jw6ventures.headlink.TurnCommand;
import com.jw6ventures.headlink.MapCamera;
import com.jw6ventures.headlink.MapControl;
import com.jw6ventures.headlink.MapOrientation;
import com.jw6ventures.headlink.MarkerColour;
import com.jw6ventures.headlink.PhoneSnapshot;
import com.jw6ventures.headlink.Player;
import com.jw6ventures.headlink.ResumeResult;
import com.jw6ventures.headlink.Route;
import com.jw6ventures.headlink.RouteFollower;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.TripPanel;
import com.jw6ventures.headlink.TurnCard;
import com.jw6ventures.headlink.TurnState;
import com.jw6ventures.headlink.UpcomingTurn;

public final class DashboardTripTest {
    private static int passed;

    /** 2026-09-24 12:00:00 UTC, so arrival times are easy to read. */
    private static final long NOON = Instant.parse("2026-09-24T12:00:00Z").toEpochMilli();

    public static void main(String[] args) {
        for (DashboardLayout layout : layouts()) {
            theTurnCardSitsAcrossTheTopOfTheMap(layout);
            theTripPanelFillsTheFavouritesTile(layout);
            thePlayerRowsFillTheMediaPane(layout);
            theEmptyFavouritesTextFits(layout);
        }
        everyManeuverHasAGlyphOnTheRightSide();
        theCardAndPanelFollowGuidance();
        theArrivalTimeIsTheClockPlusTheRouteTime();
        endRouteIsAPressAndRelease();
        theFavouritesComeBackWhereTheyWere();
        theMarkerMovesDownUnderTheCard();
        aFingerOnTheCardDoesNotPanTheMap();
        anAlternativesBubbleIsATapAndNotAPan();
        twoAlternativesOffOneExitHaveBubblesApart();
        theIdlePaneListsPlayersAndResumes();
        aPausedSessionKeepsItsPane();
        theReportCountsAndNamesNothing();
        for (DashboardLayout layout : everyDisplay()) theVoiceToggleSitsBesideEndRoute(layout);
        theVoiceToggleIsAPressAndRelease();
        theVoiceToggleStartsAsSavedAndWarns();
        routesFramesTheAlternativesAndClosesOnAChoice();
        System.out.println("jni-host-test: ok " + passed + " dashboard trip, turn card and player checks");
    }

    /** 1080p both ways round, Ford's 726x480 content rectangle, and the 800x480 minimum. */
    private static List<DashboardLayout> layouts() {
        return EveryTextStep.of(
            new DashboardLayout(0, 0, 1920, 1080, true),
            new DashboardLayout(0, 0, 1920, 1080, false),
            new DashboardLayout(74, 0, 726, 480, true),
            new DashboardLayout(0, 0, 800, 480, true));
    }

    /**
     * P8.2: every display the project renders, both ways round: 1080p, Ford's 726x480
     * content rectangle and the 800x480 minimum, each with the map on the left and on
     * the right.
     */
    private static List<DashboardLayout> everyDisplay() {
        return EveryTextStep.of(
            new DashboardLayout(0, 0, 1920, 1080, true),
            new DashboardLayout(0, 0, 1920, 1080, false),
            new DashboardLayout(74, 0, 726, 480, true),
            new DashboardLayout(74, 0, 726, 480, false),
            new DashboardLayout(0, 0, 800, 480, true),
            new DashboardLayout(0, 0, 800, 480, false));
    }

    private static String size(DashboardLayout l) { return l.getWidth() + "x" + l.getHeight() + (l.getMapOnLeft() ? "L" : "R"); }

    // --- layout ----------------------------------------------------------------------

    private static void theTurnCardSitsAcrossTheTopOfTheMap(DashboardLayout l) {
        String at = size(l) + ": ";
        Box map = l.getMap();
        Box card = l.getTurnCard();
        int m = l.getMargin();
        check(card.getX() == map.getX() + m && card.getY() == map.getY() + m, at + "the card is inset a margin from the pane's top left");
        check(card.getRight() == map.getRight() - m, at + "the card runs the pane's width");
        check(card.getHeight() == map.getHeight() / 5, at + "the card is a fifth of the pane: " + card.getHeight());
        Box icon = l.getTurnIcon();
        check(icon.getWidth() == icon.getHeight() && inside(icon, card), at + "the icon is a square inside the card");
        // Distance in bold at 0.4 of the card, beside the icon: "0.3 mi" and "12 mi" fit.
        float distance = card.getHeight() * 0.4f;
        check(icon.getRight() + m + 7 * 0.65f * distance < card.getRight(), at + "a seven-character distance fits beside the icon");
        check(distance >= 18, at + "the distance is at least 18 px: " + distance);
        // Nothing floating over the map is under the card.
        for (int i = 0; i < DashboardLayout.Companion.getMAP_ACTIONS().size(); i++) {
            check(!overlaps(card, l.mapBubble(i)), at + "the card clears map bubble " + i);
        }
        for (int i = 0; i < DashboardLayout.Companion.getZOOM_ACTIONS().size(); i++) {
            check(!overlaps(card, l.zoomBubble(i)), at + "the card clears zoom bubble " + i);
        }
        // The marker moves down by half the card: under it, and above both stacks.
        int markerY = map.getCenterY() + l.getMarkerBelow();
        float arrow = map.getHeight() / 60f * 2.2f;
        check(l.getMarkerBelow() == (card.getBottom() - map.getY()) / 2, at + "half the card's height from the top");
        check(markerY - arrow > card.getBottom(), at + "the arrow's tip is below the card");
        check(markerY + arrow < l.zoomBubble(0).getY(), at + "and above the zoom stack's top");
        int uncoveredMiddle = (card.getBottom() + map.getBottom()) / 2;
        check(Math.abs(markerY - uncoveredMiddle) <= 1, at + "the marker is centred in the map left showing");
    }

    private static void theTripPanelFillsTheFavouritesTile(DashboardLayout l) {
        String at = size(l) + ": ";
        Box tile = l.getTiles().get(DashboardLayout.FAVORITES_TILE);
        Box end = l.getEndRoute();
        int m = l.getMargin();
        check(end.getHeight() == l.mediaButton(0).getHeight(), at + "End route is a media button tall: " + end.getHeight());
        Box routes = l.getRoutesButton();
        check(end.getX() == tile.getX() + m && end.getRight() == routes.getX() - m, at + "End route runs from the tile's left to a margin short of Routes");
        check(end.getBottom() == tile.getBottom() - m, at + "End route runs along the bottom");
        check(l.hitEndRoute(end.getCenterX(), end.getCenterY()), at + "End route's centre hits");
        check(l.hitEndRoute(end.getX(), end.getY()) && l.hitEndRoute(end.getRight() - 1, end.getBottom() - 1), at + "and its corners");
        check(!l.hitEndRoute(end.getCenterX(), end.getY() - 1), at + "above it misses");
        check(!l.hitEndRoute(l.getTiles().get(DashboardLayout.FLEX_TILE).getCenterX(), end.getCenterY()),
            at + "the flex tile beside it is not End route");
        Box summary = l.getTripSummary();
        check(inside(summary, tile) && summary.getBottom() <= end.getY() - m, at + "the summary is above End route");
        for (int i = 0; i < RouteFollower.LATER_STEPS; i++) {
            Box cell = l.tripLater(i);
            check(inside(cell, tile), at + "later maneuver " + i + " is in the tile");
            check(cell.getY() >= summary.getBottom() && cell.getBottom() <= end.getY() - m, at + "between the summary and End route");
            check(cell.getHeight() >= 20, at + "later maneuver " + i + " is at least 20 px tall: " + cell.getHeight());
            // The icon, then "0.8 mi" at 0.36 of the cell. Digits and "mi" come to about
            // 2.8 em in the platform's sans-serif; 3.2 is allowed.
            float text = cell.getHeight() * 0.36f;
            int icon = Math.min(cell.getHeight() * 3 / 4, cell.getWidth() / 3);
            check(icon + m / 2 + 3.2f * text <= cell.getWidth(),
                at + "an icon and \"0.8 mi\" fit in later cell " + i + ": " + (icon + m / 2 + 3.2f * text) + " of " + cell.getWidth());
        }
        check(!overlaps(l.tripLater(0), l.tripLater(1)), at + "the later maneuvers sit side by side");
        // "18:40" in bold at 0.52 of the summary and "12 min" at 0.3, on one row.
        float h = summary.getHeight();
        float row = 5 * 0.65f * 0.52f * h + m + 6 * DashboardLayout.EM_PER_CHARACTER * 0.3f * h;
        check(row <= summary.getWidth(), at + "the arrival time and the time remaining fit side by side: " + row + " of " + summary.getWidth());
        check(0.52f * h >= 20, at + "the arrival time is at least 20 px: " + 0.52f * h);
        // Since Routes took a share of the row, "End" over "route" where that reads larger:
        // "route" is about 2.9 em in bold, 3.2 allowed, with half a margin each side.
        float endText = l.getEndRouteTextSize();
        if (l.getEndRouteTwoLines()) {
            check(3.2f * endText <= end.getWidth() - m, at + "\"route\" fits its button");
            check(2.6f * endText <= end.getHeight(), at + "two lines fit its height");
        } else {
            check(5f * endText <= end.getWidth() - 2 * m, at + "\"End route\" fits its button");
        }
        check(endText >= 16f, at + "\"End route\" is at least 16 px: " + endText);
    }

    private static void thePlayerRowsFillTheMediaPane(DashboardLayout l) {
        String at = size(l) + ": ";
        Box media = l.getMedia();
        int button = l.mediaButton(0).getHeight();
        for (boolean hint : new boolean[] {false, true}) {
            String how = at + (hint ? "with the hint, " : "without it, ");
            for (int i = 0; i < DashboardLayout.PLAYER_ROWS; i++) {
                Box row = l.playerRow(i, hint);
                check(inside(row, media), how + "row " + i + " is in the pane");
                check(row.getHeight() * 100 >= button * 80, how + "row " + i + " is at least 80% of a media button: " + row.getHeight() + "/" + button);
                check(row.getHeight() >= l.getFavoriteRowHeight(), how + "and no smaller than a favourite's row");
                Box resume = l.resumeButton(row);
                check(inside(resume, row) && resume.getRight() == row.getRight(), how + "Resume sits at row " + i + "'s right");
                check(l.hitPlayer(row.getCenterX(), row.getCenterY(), 5, hint) == i, how + "row " + i + " hits");
                check(l.hitPlayer(row.getX(), row.getCenterY(), 5, hint) == i, how + "the name end of row " + i + " hits too");
                if (hint) check(row.getBottom() <= l.getPlayerHint().getY(), how + "row " + i + " is above the hint");
            }
            Box first = l.playerRow(0, hint);
            Box second = l.playerRow(1, hint);
            check(second.getY() - first.getBottom() == l.getMargin(), how + "the rows are a margin apart");
            check(l.hitPlayer(first.getCenterX(), first.getBottom() + l.getMargin() / 2, 5, hint) == -1, how + "the gap misses");
            check(l.hitPlayer(second.getCenterX(), second.getCenterY(), 1, hint) == -1, how + "a row with no player misses");
        }
        check(inside(l.getPlayerHint(), media), at + "the hint is in the pane");
        // "Resume" and its triangle at 0.24 of the button, in three eighths of the row.
        Box resume = l.resumeButton(l.playerRow(0, true));
        float text = resume.getHeight() * 0.24f;
        check(text * (6 * DashboardLayout.EM_PER_CHARACTER + 1) <= resume.getWidth() - 2 * l.getMargin(), at + "\"Resume\" fits its button");
    }

    /** What the turn card says for a state with no turn to show. */
    private static String words(TurnState state) {
        return Wording.WORDS.get(state.getWord());
    }

    private static void theEmptyFavouritesTextFits(DashboardLayout l) {
        String at = size(l) + ": ";
        Box list = l.getFavoritesList();
        float size = l.getEmptyFavoritesTextSize();
        List<String> lines = List.of(Wording.WORDS.get(DashboardWord.FAVORITES_EMPTY), Wording.WORDS.get(DashboardWord.FAVORITES_EMPTY_HINT));
        for (String line : lines) {
            check(line.length() * DashboardLayout.EM_PER_CHARACTER * size <= list.getWidth() + 0.5f,
                at + "\"" + line + "\" fits the list's width uncut at " + size + " px");
        }
        check(size * 1.3f + size <= list.getHeight(), at + "both lines fit its height");
        check(size >= 10, at + "and are at least 10 px: " + size);
        check(lines.equals(List.of("No favorites yet", "Add them on the phone")),
            "the wording in docs/dashboard.md");
    }

    // --- glyphs ----------------------------------------------------------------------

    private static void everyManeuverHasAGlyphOnTheRightSide() {
        int[] commands = {
            TurnCommand.CONTINUE, TurnCommand.TURN_LEFT, TurnCommand.TURN_SLIGHT_LEFT,
            TurnCommand.TURN_SHARP_LEFT, TurnCommand.TURN_RIGHT, TurnCommand.TURN_SLIGHT_RIGHT,
            TurnCommand.TURN_SHARP_RIGHT, TurnCommand.KEEP_LEFT, TurnCommand.KEEP_RIGHT,
            TurnCommand.U_TURN_LEFT, TurnCommand.U_TURN_180, TurnCommand.U_TURN_RIGHT,
            TurnCommand.EXIT_LEFT, TurnCommand.EXIT_RIGHT, TurnCommand.ROUNDABOUT,
            TurnCommand.ROUNDABOUT_LEFT, TurnCommand.END,
        };
        for (int command : commands) {
            Maneuver maneuver = Maneuvers.INSTANCE.of(command, 3);
            check(maneuver != null, "command " + command + " is a maneuver");
            ManeuverGlyph glyph = Maneuvers.INSTANCE.glyph(maneuver.getType(), maneuver.getExit());
            check(glyph.getShape() != GlyphShape.NONE, "maneuver " + maneuver.getType() + " has a glyph");
            String words = maneuver.getInstruction().toLowerCase();
            // The instruction the cluster gets and the icon the card draws agree on a side.
            if (glyph.getShape() != GlyphShape.ROUNDABOUT && glyph.getShape() != GlyphShape.U_TURN) {
                if (words.contains("left")) check(glyph.getDegrees() < 0, maneuver.getType() + " draws to the left");
                if (words.contains("right")) check(glyph.getDegrees() > 0, maneuver.getType() + " draws to the right");
            }
        }
        check(glyph(Maneuvers.STRAIGHT).getDegrees() == 0 && glyph(Maneuvers.STRAIGHT).getShape() == GlyphShape.TURN, "straight on is up");
        check(glyph(Maneuvers.TURN_NORMAL_LEFT).getDegrees() == -90 && glyph(Maneuvers.TURN_NORMAL_RIGHT).getDegrees() == 90, "a turn is square");
        check(Math.abs(glyph(Maneuvers.TURN_SLIGHT_RIGHT).getDegrees()) < 90 && Math.abs(glyph(Maneuvers.TURN_SHARP_RIGHT).getDegrees()) > 90,
            "slight is less than square, sharp more");
        check(glyph(Maneuvers.KEEP_LEFT).getShape() == GlyphShape.KEEP && glyph(Maneuvers.OFF_RAMP_SLIGHT_RIGHT).getShape() == GlyphShape.RAMP,
            "a fork and a ramp are their own shapes");
        check(glyph(Maneuvers.U_TURN_LEFT).getDegrees() < 0 && glyph(Maneuvers.U_TURN_RIGHT).getDegrees() > 0, "U-turns keep their side");
        ManeuverGlyph ccw = Maneuvers.INSTANCE.glyph(Maneuvers.ROUNDABOUT_ENTER_AND_EXIT_CCW, 2);
        check(ccw.getShape() == GlyphShape.ROUNDABOUT && ccw.getExit() == 2 && ccw.getDegrees() == -1,
            "the US roundabout is counter-clockwise and carries its exit");
        check(Maneuvers.INSTANCE.glyph(Maneuvers.ROUNDABOUT_ENTER_AND_EXIT_CW, 1).getDegrees() == 1, "the other way round is clockwise");
        check(glyph(Maneuvers.DESTINATION).getShape() == GlyphShape.DESTINATION, "the destination is a pin");
        check(glyph(Maneuvers.UNKNOWN).getShape() == GlyphShape.NONE && glyph(99).getShape() == GlyphShape.NONE,
            "a value nobody named is not guessed at");
    }

    private static ManeuverGlyph glyph(int type) { return Maneuvers.INSTANCE.glyph(type, 0); }

    // --- state -----------------------------------------------------------------------

    private static UpcomingTurn guiding(String street, double metres, int seconds) {
        List<LaterStep> later = List.of(
            new LaterStep(Maneuvers.INSTANCE.of(TurnCommand.TURN_LEFT, 0), 1300.0),
            new LaterStep(Maneuvers.INSTANCE.of(TurnCommand.ROUNDABOUT, 2), 2600.0));
        return new UpcomingTurn(street == null ? "Turn right" : "Turn right onto " + street, 480.0,
            Maneuvers.TURN_NORMAL_RIGHT, 0, street, metres, seconds, later);
    }

    private static void theCardAndPanelFollowGuidance() {
        Dashboard d = dashboard(1920, 1080);
        Dashboard.Snapshot s = d.nextFrame(NOON);
        check(s.getTurnCard() == null && s.getTrip() == null, "no route: no card, no trip");

        d.upcomingTurn(guiding("Main Street", 4023.0, 600));
        s = d.nextFrame(NOON);
        TurnCard card = s.getTurnCard();
        check(card != null && card.getManeuver() == Maneuvers.TURN_NORMAL_RIGHT, "the card draws the cluster's value");
        check("0.3 mi".equals(card.getDistance()), "the distance in the driver's unit: " + card.getDistance());
        check("Main Street".equals(card.getLine()), "the street on its own line: " + card.getLine());
        TripPanel trip = s.getTrip();
        check(trip != null && !trip.getArrived() && !trip.getRerouting(), "a trip");
        check("2.5 mi".equals(trip.getDistance()) && "10 min".equals(trip.getRemaining()), "distance and time remaining: " + trip.getDistance() + " " + trip.getRemaining());
        check(trip.getLater().size() == 2 && trip.getLater().get(0).getManeuver() == Maneuvers.TURN_NORMAL_LEFT
            && "0.8 mi".equals(trip.getLater().get(0).getDistance()), "the next two after it, with their distances");
        check(trip.getLater().get(1).getExit() == 2, "a later roundabout keeps its exit");

        d.upcomingTurn(guiding(null, 4023.0, 600));
        check("Turn right".equals(d.nextFrame(NOON).getTurnCard().getLine()), "no street: the instruction instead");

        d.upcomingTurn(new UpcomingTurn(TurnState.REROUTING));
        s = d.nextFrame(NOON);
        check(s.getTurnCard().getDistance() == null && "Rerouting\u2026".equals(s.getTurnCard().getLine())
            && s.getTurnCard().getRerouting(), "rerouting takes the line");
        check(s.getTrip().getRerouting() && s.getTrip().getArrival() == null && s.getTrip().getRemaining() == null
            && s.getTrip().getLater().isEmpty(), "and the panel has no stale figures");

        d.upcomingTurn(new UpcomingTurn(TurnState.ARRIVED, Maneuvers.DESTINATION, 0.0, 0));
        s = d.nextFrame(NOON);
        check("You have arrived".equals(s.getTurnCard().getLine()) && !s.getTurnCard().getRerouting() && s.getTurnCard().getManeuver() == Maneuvers.DESTINATION,
            "arrived takes the line, under the pin");
        check(s.getTrip().getArrived(), "the panel says arrived, with End route still there");

        d.upcomingTurn(new UpcomingTurn(TurnState.WAITING));
        s = d.nextFrame(NOON);
        check(s.getTurnCard() == null && s.getTrip() != null && s.getTrip().getArrival() == null,
            "a route with no fix yet: no card, but the panel and End route");

        // A destination with no route yet: being computed, none found from off road and
        // retrying, no map covering it, or only a track reaching it with Allow tracks off.
        // The card says so and the panel keeps End route, with no figures.
        for (TurnState searching : List.of(TurnState.FINDING, TurnState.NO_ROUTE, TurnState.NO_MAP, TurnState.TRACK_ONLY)) {
            d.upcomingTurn(new UpcomingTurn(searching));
            s = d.nextFrame(NOON);
            check(s.getTurnCard() != null && s.getTurnCard().getDistance() == null && words(searching).equals(s.getTurnCard().getLine()),
                "no route yet: the card says " + searching);
            check(s.getTrip() != null && s.getTrip().getSearching() && !s.getTrip().getRerouting()
                && s.getTrip().getArrival() == null && s.getTrip().getRemaining() == null && s.getTrip().getLater().isEmpty(),
                "and the panel keeps End route with no figures");
            check(s.getTrip().getNoMap() == (searching == TurnState.NO_MAP)
                && s.getTrip().getTrackOnly() == (searching == TurnState.TRACK_ONLY),
                "the panel tells no map and track only from a search still going on: " + searching);
        }
        check(words(TurnState.TRACK_ONLY).length() <= words(TurnState.NO_MAP).length(), "the track text is no longer than the no-map one the cards fit");
        check(TurnState.FINDING.getSearching() && TurnState.NO_ROUTE.getSearching()
            && TurnState.NO_MAP.getSearching() && TurnState.TRACK_ONLY.getSearching()
            && !TurnState.REROUTING.getSearching() && !TurnState.WAITING.getSearching(),
            "only the four no-route states are searching");

        d.upcomingTurn(null);
        s = d.nextFrame(NOON);
        check(s.getTurnCard() == null && s.getTrip() == null, "the card and the panel go with the route");

        Dashboard metric = new Dashboard(new DashboardLayout(0, 0, 1920, 1080, true), "t", ZoneId.of("UTC"), Wording.WORDS, SpeedUnit.KMH);
        metric.upcomingTurn(guiding("Main Street", 4023.0, 600));
        check("500 m".equals(metric.nextFrame(NOON).getTurnCard().getDistance()) && "4.0 km".equals(metric.nextFrame(NOON).getTrip().getDistance()),
            "in the driver's own units");
    }

    private static void theArrivalTimeIsTheClockPlusTheRouteTime() {
        Dashboard d = dashboard(1920, 1080);
        d.upcomingTurn(guiding("Main Street", 4023.0, 600));
        check("12:10".equals(d.nextFrame(NOON).getTrip().getArrival()), "noon plus ten minutes: " + d.nextFrame(NOON).getTrip().getArrival());
        // Parked, the route time stands still and the clock does not: arrival slips.
        check("12:15".equals(d.nextFrame(NOON + 5 * 60_000L).getTrip().getArrival()), "five minutes parked is five minutes later");
        // Rounded to the nearest minute, like "10 min": 12:10:31 reads 12:11.
        check("12:11".equals(d.nextFrame(NOON + 31_000L).getTrip().getArrival()), "arrival rounds to the nearest minute");
        // Within a minute and a few metres, nothing drawn changes, so the chrome is not repainted.
        Dashboard.Snapshot a = d.nextFrame(NOON + 1_000);
        d.upcomingTurn(guiding("Main Street", 4015.0, 599));
        Dashboard.Snapshot b = d.nextFrame(NOON + 2_000);
        check(a.getTrip().equals(b.getTrip()) && a.getTurnCard().equals(b.getTurnCard()), "a second later reads the same");
        check("under 1 min".equals(tripAt(d, 20).getRemaining()), "seconds from the end say so");
        check("1 h 5 min".equals(tripAt(d, 3900).getRemaining()), "hours and minutes");
    }

    private static TripPanel tripAt(Dashboard d, int seconds) {
        d.upcomingTurn(guiding("Main Street", 4023.0, seconds));
        return d.nextFrame(NOON).getTrip();
    }

    private static void endRouteIsAPressAndRelease() {
        for (DashboardLayout layout : layouts()) {
            String at = size(layout) + ": ";
            Dashboard d = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS);
            Box end = layout.getEndRoute();
            tap(d, end.getCenterX(), end.getCenterY());
            check(!d.takeEndRoute(), at + "no route, no End route");

            d.upcomingTurn(guiding("Main Street", 4023.0, 600));
            d.touch("down", end.getCenterX(), end.getCenterY());
            check(d.nextFrame(NOON).getTrip().getEndPressed(), at + "the button lights while pressed");
            check(!d.takeEndRoute(), at + "and does nothing until the release");
            d.touch("up", end.getCenterX(), end.getCenterY());
            check(!d.nextFrame(NOON).getTrip().getEndPressed(), at + "unlit after");
            check(d.takeEndRoute(), at + "a press and release ends the route");
            check(!d.takeEndRoute(), at + "once");

            d.touch("down", end.getCenterX(), end.getCenterY());
            d.touch("up", end.getCenterX(), end.getY() - layout.getMargin() * 2);
            check(!d.takeEndRoute(), at + "sliding off is not a press");
            d.touch("down", end.getCenterX(), end.getCenterY());
            d.touch("cancel", end.getCenterX(), end.getCenterY());
            check(!d.takeEndRoute(), at + "nor is a cancel");
            d.touch("down", layout.getMap().getCenterX(), layout.getMap().getCenterY());
            d.touch("up", end.getCenterX(), end.getCenterY());
            check(!d.takeEndRoute(), at + "nor a drag that ends on it");
            check(d.report().contains("dashboard_end_route_presses=1 "), at + "one press counted");
        }
    }

    private static void theFavouritesComeBackWhereTheyWere() {
        DashboardLayout layout = new DashboardLayout(0, 0, 1920, 1080, true);
        Dashboard d = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS);
        List<Favorite> places = new ArrayList<>();
        for (int i = 0; i < 8; i++) places.add(new Favorite("Place " + i, 30.2 + i * 0.01, -97.7));
        d.favorites(places);
        Box list = layout.getFavoritesList();
        // Scroll the list by a row and a half.
        int x = list.getCenterX();
        int y = list.getBottom() - 5;
        int by = layout.getFavoriteRowHeight() * 3 / 2;
        d.touch("down", x, y);
        d.touch("move", x, y - by);
        d.touch("up", x, y - by);
        int scrolled = d.nextFrame(NOON).getFavoritesScroll();
        check(scrolled == by, "scrolled by a row and a half: " + scrolled);

        // A finger resting on a favourite as the trip arrives does not become a tap on a place.
        d.touch("down", x, list.getY() + layout.getFavoriteRowHeight() / 2);
        d.upcomingTurn(guiding("Main Street", 4023.0, 600));
        d.touch("up", x, list.getY() + layout.getFavoriteRowHeight() / 2);
        check(d.takeFavoritePick() == null, "the trip took the tile out from under the finger");
        // During the trip the tile is the panel: a tap where a row was picks nothing.
        tap(d, x, layout.tripLater(0).getCenterY());
        check(d.takeFavoritePick() == null, "no favourite is picked during a trip");
        check(d.nextFrame(NOON).getTrip() != null, "the trip is drawn in their place");

        d.upcomingTurn(null);
        Dashboard.Snapshot s = d.nextFrame(NOON);
        check(s.getTrip() == null && s.getFavoritesScroll() == scrolled, "the favourites come back scrolled where they were");
        tap(d, x, list.getY() + layout.getFavoriteRowHeight() / 2);
        check(d.takeFavoritePick() != null, "and take taps again");
    }

    private static void theMarkerMovesDownUnderTheCard() {
        DashboardLayout layout = new DashboardLayout(0, 0, 1920, 1080, true);
        Box pane = layout.getMap();
        Dashboard d = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS);
        d.phone(new PhoneSnapshot(60, false, 3, "wifi", 30.27, -97.74, null, null, null, true));
        d.mapCamera();
        Dashboard.Snapshot s = d.nextFrame(NOON);
        check(s.getMapMarker().getFirst() == pane.getCenterX() && s.getMapMarker().getSecond() == pane.getCenterY(),
            "no card: the marker is the pane's centre");
        d.upcomingTurn(guiding("Main Street", 4023.0, 600));
        MapCamera camera = d.mapCamera();
        s = d.nextFrame(NOON);
        check(s.getMapMarker().getFirst() == pane.getCenterX()
            && Math.abs(s.getMapMarker().getSecond() - (pane.getCenterY() + layout.getMarkerBelow())) <= 1,
            "with the card, the marker is half a card lower: " + s.getMapMarker());
        check(camera.getLatitude() > 30.27, "so the camera looks north of the vehicle, north up");
        // A route with no fix yet has no card, so nothing moves.
        d.upcomingTurn(new UpcomingTurn(TurnState.WAITING));
        d.mapCamera();
        check(d.nextFrame(NOON).getMapMarker().getSecond() == pane.getCenterY(), "no card, no offset");

        // In travel-up with the vehicle heading east, "down the screen" is west of it.
        for (double bearing : new double[] {0, 90, 200, 333}) {
            MapControl control = new MapControl(MapOrientation.HEADING_UP);
            kotlin.Pair<Double, Double> at = new kotlin.Pair<>(42.4242, -71.2121);
            MapCamera c = control.camera(at, bearing, 150);
            kotlin.Pair<Integer, Integer> marker = control.marker(pane, at);
            check(marker != null && Math.abs(marker.getFirst() - pane.getCenterX()) <= 1
                && Math.abs(marker.getSecond() - (pane.getCenterY() + 150)) <= 1,
                "heading " + bearing + ": the marker is 150 px under the centre: " + marker);
            check(c.getLatitude() != 42.4242 || c.getLongitude() != -71.2121, "and the camera is ahead of the vehicle");
        }
        // A map the driver has moved is not moved again by the card.
        MapControl free = new MapControl(MapOrientation.NORTH_UP);
        kotlin.Pair<Double, Double> at = new kotlin.Pair<>(42.4242, -71.2121);
        free.camera(at, null, 0);
        free.touch("down", List.of(new com.jw6ventures.headlink.TouchPoint(0, 500, 500, 500, 500)), pane, 0);
        free.touch("move", List.of(new com.jw6ventures.headlink.TouchPoint(0, 400, 400, 400, 400)), pane, 10);
        free.touch("up", List.of(new com.jw6ventures.headlink.TouchPoint(0, 400, 400, 400, 400)), pane, 20);
        MapCamera before = free.camera(at, null, 0);
        MapCamera after = free.camera(at, null, 150);
        check(!free.getFollowing() && before.equals(after), "a panned map ignores the offset");
    }

    /**
     * The live alternatives' "+6 min" bubbles: drawn where the map puts their point, kept
     * inside the pane, a press and release picks that one, a finger on one does not pan the
     * map, and one whose point is off the pane is neither drawn nor pressed.
     */
    private static void anAlternativesBubbleIsATapAndNotAPan() {
        for (int[] size : new int[][] {{1920, 1080}, {726, 480}, {800, 480}}) {
            DashboardLayout layout = new DashboardLayout(0, 0, size[0], size[1], true);
            Box pane = layout.getMap();
            Dashboard d = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS);
            d.phone(new PhoneSnapshot(60, false, 3, "wifi", 30.27, -97.74, null, null, null, true));
            d.mapCamera();
            d.nextFrame(NOON);
            // 30.2715 rather than 30.272: at 726x480 the latter lies under the POI buttons'
            // row along the pane's top (P11.5), which is drawn over a bubble and wins its press.
            d.alternatives(List.of(
                new AlternativeMark(7L, 30.2715, -97.738, "+6 min"),
                new AlternativeMark(8L, 31.5, -97.74, "+2 min")));
            MapCamera before = d.mapCamera();
            Dashboard.Snapshot s = d.nextFrame(NOON);
            check(s.getAlternativeBubbles().size() == 1, size[0] + ": the one on the pane is drawn, the one off it is not");
            AlternativeBubble bubble = s.getAlternativeBubbles().get(0);
            check(bubble.getId() == 7L && "+6 min".equals(bubble.getLabel()) && inside(bubble.getBox(), pane),
                size[0] + ": inside the pane: " + bubble.getBox());
            check(bubble.getBox().getHeight() >= 24, size[0] + ": at least a finger tall");
            int x = bubble.getBox().getCenterX();
            int y = bubble.getBox().getCenterY();
            d.touch("down", x, y);
            check(d.nextFrame(NOON).getAlternativeBubbles().get(0).getPressed(), size[0] + ": lit while pressed");
            d.touch("move", x - 40, y - 40);
            d.touch("up", x, y);
            check(d.takeAlternativePick() == 7L, size[0] + ": press and release takes it");
            check(d.takeAlternativePick() == null, size[0] + ": once");
            check(d.mapCamera().equals(before), size[0] + ": and the map did not pan under the finger");
            // A press that ends off the bubble takes nothing.
            d.touch("down", x, y);
            d.touch("up", pane.getX() + 2, pane.getY() + 2);
            check(d.takeAlternativePick() == null, size[0] + ": a press dragged off it takes nothing");
            d.alternatives(List.of());
            check(d.nextFrame(NOON).getAlternativeBubbles().isEmpty(), size[0] + ": and they go when the list does");
        }
    }

    /**
     * Two alternatives off the same exit that share their first 384 m and then part, one
     * north and one on east: each bubble set against the followed route alone is at one
     * point, the one beneath never tappable. Laid out together, each sits on its own road
     * past where they part, both drawn apart, and a tap on each takes that one.
     */
    private static void twoAlternativesOffOneExitHaveBubblesApart() {
        Route ahead = line(30.270, -97.74, 30.271, -97.74, 30.28, -97.74, 30.29, -97.74, 30.30, -97.74);
        Route north = line(30.270, -97.74, 30.271, -97.74,
            30.271, -97.739, 30.271, -97.738, 30.271, -97.737, 30.271, -97.736, 30.271, -97.735,
            30.272, -97.735, 30.273, -97.735, 30.274, -97.735, 30.275, -97.735, 30.276, -97.735,
            30.29, -97.735, 30.30, -97.74);
        Route east = line(30.270, -97.74, 30.271, -97.74,
            30.271, -97.739, 30.271, -97.738, 30.271, -97.737, 30.271, -97.736, 30.271, -97.735,
            30.271, -97.734, 30.271, -97.733, 30.271, -97.732, 30.271, -97.731, 30.271, -97.730, 30.271, -97.729,
            30.29, -97.729, 30.30, -97.74);
        LiveAlternative alone1 = LiveAlternative.Companion.of(1L, ahead, north);
        LiveAlternative alone2 = LiveAlternative.Companion.of(2L, ahead, east);
        check(alone1.getLabelLat() == alone2.getLabelLat() && alone1.getLabelLon() == alone2.getLabelLon(),
            "against the followed route alone, both bubbles at one point: " + alone1.getLabelLat() + "," + alone1.getLabelLon());
        List<LiveAlternative> made = LiveAlternative.Companion.apart(List.of(alone1, alone2), ahead);
        LiveAlternative a = made.get(0);
        LiveAlternative b = made.get(1);
        check(a.getId() == 1L && a.getLabelLat() == 30.275 && a.getLabelLon() == -97.735,
            "the north one's bubble is on its own road past where they part: " + a.getLabelLat() + "," + a.getLabelLon());
        check(b.getId() == 2L && b.getLabelLat() == 30.271 && b.getLabelLon() == -97.730,
            "and the east one's on its own: " + b.getLabelLat() + "," + b.getLabelLon());
        check(a.getSplitLat() == 30.271 && a.getSplitLon() == -97.74 && b.getSplitLat() == 30.271 && b.getSplitLon() == -97.74,
            "both still leave the followed route at the exit");

        DashboardLayout layout = new DashboardLayout(0, 0, 1920, 1080, true);
        Dashboard d = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS);
        // The vehicle between the two bubbles, so both are on the pane at any tile size.
        d.phone(new PhoneSnapshot(60, false, 3, "wifi", 30.273, -97.7325, null, null, null, true));
        d.mapCamera();
        d.nextFrame(NOON);
        List<AlternativeMark> marks = new ArrayList<>();
        for (LiveAlternative m : made) marks.add(new AlternativeMark(m.getId(), m.getLabelLat(), m.getLabelLon(), m.getLabel(), m.getRoute()));
        d.alternatives(marks);
        List<AlternativeBubble> bubbles = d.nextFrame(NOON).getAlternativeBubbles();
        check(bubbles.size() == 2 && !overlaps(bubbles.get(0).getBox(), bubbles.get(1).getBox()),
            "both drawn, apart: " + bubbles);
        for (AlternativeBubble bubble : bubbles) {
            tap(d, bubble.getBox().getCenterX(), bubble.getBox().getCenterY());
            Long picked = d.takeAlternativePick();
            check(picked != null && picked == bubble.getId(), "a tap on " + bubble.getId() + "'s bubble takes it: " + picked);
        }
    }

    private static void aFingerOnTheCardDoesNotPanTheMap() {
        DashboardLayout layout = new DashboardLayout(0, 0, 1920, 1080, true);
        Dashboard d = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS);
        d.phone(new PhoneSnapshot(60, false, 3, "wifi", 30.27, -97.74, null, null, null, true));
        d.mapCamera();
        d.upcomingTurn(guiding("Main Street", 4023.0, 600));
        d.mapCamera();
        Box card = layout.getTurnCard();
        d.touch("down", card.getCenterX(), card.getCenterY());
        d.touch("move", card.getCenterX() + 200, card.getCenterY() + 200);
        d.touch("up", card.getCenterX() + 200, card.getCenterY() + 200);
        check(d.nextFrame(NOON).getMapFollowing(), "a drag from the card leaves the map following");
        // Without a card the same place is map, and the same drag pans it. Near the card's
        // bottom edge: its middle is the POI buttons' row once the card is gone (P11.5).
        d.upcomingTurn(null);
        d.mapCamera();
        int y = card.getBottom() - 5;
        d.touch("down", card.getCenterX(), y);
        d.touch("move", card.getCenterX() + 200, y + 200);
        d.touch("up", card.getCenterX() + 200, y + 200);
        check(!d.nextFrame(NOON).getMapFollowing(), "with no card it pans, as before");
    }

    private static List<Player> players(int count) {
        List<Player> list = new ArrayList<>();
        for (int i = 0; i < count; i++) list.add(new Player("com.example.player" + i, "Player Label " + i, i == 0, true, 100 - i));
        return list;
    }

    private static void theIdlePaneListsPlayersAndResumes() {
        DashboardLayout layout = new DashboardLayout(0, 0, 1920, 1080, true);
        Dashboard d = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS);
        d.players(players(3));
        Dashboard.Snapshot s = d.nextFrame(NOON);
        check(s.getMediaIdle(), "nothing ever played: the pane lists players");
        check(s.getPlayers().size() == 3, "all three are carried; the pane draws what fits");
        check(d.report().contains("dashboard_player_rows=2 "), "two rows fit");

        // The transport buttons are not drawn, so they are not pressed: the same spot is
        // the second player's row now.
        Box play = layout.mediaButton(1);
        d.touch("down", play.getCenterX(), play.getCenterY());
        check(d.touch("up", play.getCenterX(), play.getCenterY()) == null, "no transport action from an idle pane");
        Player under = d.takeResumePick();
        check(under != null && "com.example.player1".equals(under.getKey()), "the press went to the row drawn there");
        d.resumeResult("com.example.player1", ResumeResult.PLAYED_RECENT, NOON);

        Box row = layout.playerRow(1, false);
        d.touch("down", row.getCenterX(), row.getCenterY());
        check(d.nextFrame(NOON).getPressedPlayer() == 1, "the row lights while pressed");
        check(d.takeResumePick() == null, "nothing until the release");
        d.touch("up", row.getCenterX(), row.getCenterY());
        Player picked = d.takeResumePick();
        check(picked != null && "com.example.player1".equals(picked.getKey()), "a press and release picks that row's player");
        check(d.takeResumePick() == null, "once");
        check("com.example.player1".equals(d.nextFrame(NOON).getResumePending()), "and it is pending until answered");

        d.resumeResult("com.example.player1", ResumeResult.REFUSED, NOON);
        s = d.nextFrame(NOON + 1_000);
        check(s.getResumePending() == null && "com.example.player1".equals(s.getResumeFailed()), "a refusal says so on the row");
        check(d.nextFrame(NOON + Dashboard.RESUME_FAILED_MS + 1).getResumeFailed() == null, "for a few seconds");

        tap(d, layout.playerRow(0, false).getCenterX(), layout.playerRow(0, false).getCenterY());
        d.takeResumePick();
        d.resumeResult("com.example.player0", ResumeResult.PLAYED_SESSION, NOON);
        s = d.nextFrame(NOON);
        check(s.getResumePending() == null && s.getResumeFailed() == null, "a played one simply stops being pending");

        d.touch("down", row.getCenterX(), row.getCenterY());
        d.touch("up", row.getCenterX(), row.getY() - layout.getMargin());
        check(d.takeResumePick() == null, "sliding off a row is not a press");

        // No access: the hint takes the bottom, and the rows move up to make room.
        d.nowPlaying(false, "stopped", "", "", "");
        s = d.nextFrame(NOON);
        check(s.getMediaIdle() && !s.getMediaAccess(), "without access, still idle, with the hint");
        Box hinted = layout.playerRow(1, true);
        int gap = hinted.getY() + layout.getMargin() / 2;
        check(layout.hitPlayer(hinted.getCenterX(), gap, 3, false) == -1, "that point is between the rows without the hint");
        tap(d, hinted.getCenterX(), gap);
        Player second = d.takeResumePick();
        check(second != null && "com.example.player1".equals(second.getKey()), "the rows with the hint are the ones hit");

        // Something plays: the pane is now-playing again, and its buttons work.
        d.nowPlaying(true, "playing", "app", "A Title", "An Artist");
        s = d.nextFrame(NOON);
        check(!s.getMediaIdle(), "playing: not idle");
        tap(d, row.getCenterX(), row.getCenterY());
        check(d.takeResumePick() == null, "and the rows are gone");
        d.touch("down", play.getCenterX(), play.getCenterY());
        check("play-pause".equals(d.touch("up", play.getCenterX(), play.getCenterY())), "the transport buttons are back");
        d.nowPlaying(true, "stopped", "", "", "");
        check(d.nextFrame(NOON).getMediaIdle(), "stopped with nothing to show is idle again");
    }

    private static void aPausedSessionKeepsItsPane() {
        Dashboard d = dashboard(1920, 1080);
        d.players(players(2));
        d.nowPlaying(true, "paused", "app", "A Title", "");
        check(!d.nextFrame(NOON).getMediaIdle(), "paused with a title keeps now-playing");
        d.nowPlaying(true, "paused", "", "", "");
        check(!d.nextFrame(NOON).getMediaIdle(), "paused with nothing but its state still does");
    }

    private static void theReportCountsAndNamesNothing() {
        Dashboard d = dashboard(1920, 1080);
        d.players(players(3));
        d.upcomingTurn(guiding("Labmarker Street", 4023.0, 600));
        d.nextFrame(NOON);
        DashboardLayout layout = d.getLayout();
        tap(d, layout.getEndRoute().getCenterX(), layout.getEndRoute().getCenterY());
        tap(d, layout.playerRow(0, false).getCenterX(), layout.playerRow(0, false).getCenterY());
        d.resumeResult("com.example.player0", ResumeResult.TIMED_OUT, NOON);
        String report = d.report();
        for (String want : new String[] {
            "dashboard_trip=true ", "dashboard_trips=1 ", "dashboard_turn_card=true ", "dashboard_end_route_presses=1 ",
            "dashboard_media_idle=true ", "dashboard_player_rows=2 ", "dashboard_resume_presses=1 ",
            "dashboard_resume_played=0 ", "dashboard_resume_failures=1\n",
        }) {
            check(report.contains(want), "the report has " + want.trim());
        }
        for (String never : new String[] {"Labmarker", "Player Label", "com.example", "12:10", "0.3 mi", "Turn right"}) {
            check(!report.contains(never), "the report never carries " + never);
        }
    }

    // --- P8.2: the voice toggle ----------------------------------------------------------

    private static void theVoiceToggleSitsBesideEndRoute(DashboardLayout l) {
        String at = size(l) + ": ";
        Box tile = l.getTiles().get(DashboardLayout.FAVORITES_TILE);
        Box end = l.getEndRoute();
        Box routes = l.getRoutesButton();
        Box voice = l.getVoiceToggle();
        int m = l.getMargin();
        check(inside(voice, tile) && inside(routes, tile), at + "the toggle and Routes are in the tile");
        check(voice.getHeight() == end.getHeight() && voice.getY() == end.getY(), at + "End route's height, on its row");
        check(routes.getHeight() == end.getHeight() && routes.getY() == end.getY(), at + "Routes too");
        check(voice.getRight() == tile.getRight() - m, at + "the toggle at the row's right end");
        check(routes.getRight() == voice.getX() - m, at + "Routes a margin left of it");
        check(routes.getWidth() == voice.getWidth(), at + "the same width");
        check(voice.getWidth() <= voice.getHeight(), at + "no wider than they are tall");
        check(voice.getWidth() >= 40, at + "at least 40 px wide: " + voice.getWidth());
        check(end.getWidth() > voice.getWidth(), at + "End route is still the widest target: " + end.getWidth() + " > " + voice.getWidth());
        check(!overlaps(voice, end) && !overlaps(routes, end) && !overlaps(routes, voice), at + "the three never overlap");
        // A finger on one can never reach another: every column of the row belongs to at
        // most one, and the gaps to none.
        int y = end.getCenterY();
        for (int x = tile.getX(); x < tile.getRight(); x++) {
            int hits = (l.hitEndRoute(x, y) ? 1 : 0) + (l.hitRoutes(x, y) ? 1 : 0) + (l.hitVoiceToggle(x, y) ? 1 : 0);
            check(hits <= 1, at + "no point is two buttons, at x=" + x);
        }
        check(!l.hitEndRoute(end.getRight() + m / 2, y) && !l.hitRoutes(end.getRight() + m / 2, y), at + "the gap after End route is neither");
        check(l.hitVoiceToggle(voice.getCenterX(), voice.getCenterY()), at + "the toggle's centre hits");
        check(l.hitVoiceToggle(voice.getX(), voice.getY()) && l.hitVoiceToggle(voice.getRight() - 1, voice.getBottom() - 1),
            at + "and its corners");
        check(l.hitRoutes(routes.getCenterX(), routes.getCenterY()), at + "Routes' centre hits");
        check(!l.hitVoiceToggle(routes.getCenterX(), routes.getCenterY()) && !l.hitEndRoute(routes.getCenterX(), routes.getCenterY()),
            at + "Routes' centre is neither of the others");
        check(!l.hitVoiceToggle(voice.getRight() + 1, voice.getCenterY()), at + "right of the toggle misses");
        check(!l.hitVoiceToggle(voice.getCenterX(), voice.getY() - 1) && !l.hitRoutes(routes.getCenterX(), routes.getY() - 1),
            at + "above them misses");
        for (int i = 0; i < RouteFollower.LATER_STEPS; i++) {
            check(!overlaps(voice, l.tripLater(i)) && !overlaps(routes, l.tripLater(i)), at + "clear of later maneuver " + i);
        }
        check(!overlaps(voice, l.getTripSummary()) && !overlaps(routes, l.getTripSummary()), at + "and of the summary");
        check(!overlaps(voice, l.getTiles().get(DashboardLayout.FLEX_TILE)), at + "and of the flex tile beside it");
    }

    private static void theVoiceToggleIsAPressAndRelease() {
        for (DashboardLayout layout : everyDisplay()) {
            String at = size(layout) + ": ";
            Dashboard d = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS);
            Box voice = layout.getVoiceToggle();
            Box end = layout.getEndRoute();
            tap(d, voice.getCenterX(), voice.getCenterY());
            check(d.takeVoiceToggle() == null, at + "no route, no toggle");

            d.upcomingTurn(guiding("Main Street", 4023.0, 600));
            check(d.nextFrame(NOON).getTrip().getVoiceOn(), at + "on by default");
            d.touch("down", voice.getCenterX(), voice.getCenterY());
            check(d.nextFrame(NOON).getTrip().getVoicePressed(), at + "lit while pressed");
            check(d.takeVoiceToggle() == null, at + "and nothing until the release");
            d.touch("up", voice.getCenterX(), voice.getCenterY());
            TripPanel off = d.nextFrame(NOON).getTrip();
            check(!off.getVoicePressed() && !off.getVoiceOn(), at + "a press and release turns it off, drawn at once");
            check(Boolean.FALSE.equals(d.takeVoiceToggle()), at + "handed over as off");
            check(d.takeVoiceToggle() == null, at + "once");
            check(!d.takeEndRoute(), at + "and End route was not pressed");

            tap(d, voice.getCenterX(), voice.getCenterY());
            check(d.nextFrame(NOON).getTrip().getVoiceOn(), at + "a second press turns it back on");
            check(Boolean.TRUE.equals(d.takeVoiceToggle()), at + "handed over as on");

            d.touch("down", voice.getCenterX(), voice.getCenterY());
            d.touch("up", end.getCenterX(), end.getCenterY());
            check(d.takeVoiceToggle() == null && !d.takeEndRoute(), at + "sliding from the toggle onto End route is neither");
            d.touch("down", end.getCenterX(), end.getCenterY());
            d.touch("up", voice.getCenterX(), voice.getCenterY());
            check(d.takeVoiceToggle() == null && !d.takeEndRoute(), at + "nor from End route onto the toggle");
            d.touch("down", voice.getCenterX(), voice.getCenterY());
            d.touch("cancel", voice.getCenterX(), voice.getCenterY());
            check(d.takeVoiceToggle() == null && !d.nextFrame(NOON).getTrip().getVoicePressed(), at + "nor a cancel");

            tap(d, voice.getCenterX(), voice.getCenterY());
            tap(d, voice.getCenterX(), voice.getCenterY());
            tap(d, voice.getCenterX(), voice.getCenterY());
            check(Boolean.FALSE.equals(d.takeVoiceToggle()), at + "three presses between reads hand over the state they left");
            tap(d, end.getCenterX(), end.getCenterY());
            check(d.takeEndRoute() && d.takeVoiceToggle() == null, at + "End route still ends the route and leaves the toggle alone");
            check(d.report().contains("dashboard_voice_toggle_presses=5 dashboard_voice_guidance=off "),
                at + "presses and the final state counted: " + d.report());
            d.upcomingTurn(null);
            check(d.nextFrame(NOON).getTrip() == null, at + "the route gone, so is the panel");
            tap(d, voice.getCenterX(), voice.getCenterY());
            check(d.takeVoiceToggle() == null, at + "and the toggle with it");
        }
    }

    private static void theVoiceToggleStartsAsSavedAndWarns() {
        DashboardLayout layout = new DashboardLayout(0, 0, 1920, 1080, true);
        Dashboard muted = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS, SpeedUnit.MPH, MapOrientation.NORTH_UP, o -> kotlin.Unit.INSTANCE,
            new DashboardChoices(MarkerColour.BLUE, DayNightMode.AUTO, false, false, null, false));
        muted.upcomingTurn(guiding("Main Street", 4023.0, 600));
        check(!muted.nextFrame(NOON).getTrip().getVoiceOn(), "a route started muted stays muted");
        check(muted.report().contains("dashboard_voice_guidance=off "), "and the report says so");

        Dashboard d = dashboard(1920, 1080);
        d.upcomingTurn(guiding("Main Street", 4023.0, 600));
        check(d.nextFrame(NOON).getTrip().getVoiceWarning(), "until told otherwise, speech is not assumed: the warning shows");
        d.speechAvailable(true);
        check(!d.nextFrame(NOON).getTrip().getVoiceWarning(), "an engine and Bluetooth: no warning");
        Box voice = layout.getVoiceToggle();
        tap(d, voice.getCenterX(), voice.getCenterY());
        d.speechAvailable(false);
        TripPanel off = d.nextFrame(NOON).getTrip();
        check(off.getVoiceWarning() && !off.getVoiceOn(), "the warning shows whichever way it is set");
        check(d.nextFrame(NOON).getTrip().equals(off), "an unchanged panel compares equal, so the chrome is not repainted");

        // P8.3: the phone's switch, shown on the panel without being a press.
        d.takeVoiceToggle();
        d.voiceGuidance(true);
        check(d.nextFrame(NOON).getTrip().getVoiceOn(), "the phone turning guidance on lights the toggle");
        check(d.takeVoiceToggle() == null, "and hands nothing back: the phone saved it already");
        check(d.report().contains("dashboard_voice_toggle_presses=1 dashboard_voice_guidance=on "),
            "not counted as a press, and the final state reported: " + d.report());
        d.voiceGuidance(false);
        check(!d.nextFrame(NOON).getTrip().getVoiceOn(), "and off slashes it");
        tap(d, voice.getCenterX(), voice.getCenterY());
        check(Boolean.TRUE.equals(d.takeVoiceToggle()), "a press after it flips from what the phone set");
    }

    // --- Routes ----------------------------------------------------------------------------

    /**
     * Routes on the trip panel: a press and release opens it, asks the caller for the
     * alternatives once, and zooms the map out of following onto the rest of the route; the
     * alternatives framed as they come; "Finding routes…", "Tap a time to take it" and "No
     * other routes"; and it closes, the map back on the vehicle at its old zoom, on a second
     * press, a bubble tapped, recentre, a new route or the route ending. A map the driver
     * has moved is left where they put it.
     */
    private static void routesFramesTheAlternativesAndClosesOnAChoice() {
        for (DashboardLayout layout : layouts()) {
            String at = size(layout) + ": ";
            Dashboard d = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS);
            d.phone(new PhoneSnapshot(60, false, 3, "wifi", 30.27, -97.74, null, null, null, true));
            Box button = layout.getRoutesButton();
            tap(d, button.getCenterX(), button.getCenterY());
            check(d.takeRoutesRequest() == null && !d.routesOpen(), at + "no route, no Routes");

            // 14 km north, and a way round 23 km to the east that rejoins it: wider than the
            // route is tall in every view, so framing it zooms out further.
            Route route = line(30.27, -97.74, 30.33, -97.74, 30.40, -97.74);
            Route east = line(30.28, -97.74, 30.33, -97.50, 30.40, -97.74);
            d.upcomingTurn(guiding("Main Street", 14000.0, 900));
            d.followedRoute(route);
            MapCamera following = d.mapCamera();
            check(d.nextFrame(NOON).getTrip().getRoutesStatus() == null, at + "closed, the later maneuvers show");

            d.touch("down", button.getCenterX(), button.getCenterY());
            check(d.nextFrame(NOON).getTrip().getRoutesPressed(), at + "Routes lights while pressed");
            check(d.takeRoutesRequest() == null && !d.routesOpen(), at + "and does nothing until the release");
            d.touch("up", button.getCenterX(), button.getCenterY());
            check(d.routesOpen() && Boolean.TRUE.equals(d.takeRoutesRequest()), at + "a press and release opens it and asks");
            check(d.takeRoutesRequest() == null, at + "once");
            MapCamera framed = d.mapCamera();
            Dashboard.Snapshot s = d.nextFrame(NOON);
            check(!s.getMapFollowing() && framed.getScale() < following.getScale(), at + "the map zooms out of following: " + framed.getScale());
            check(s.getTrip().getRoutesOpen() && "Finding routes\u2026".equals(s.getTrip().getRoutesStatus()),
                at + "and says it is finding them at once");
            int[] end = mapPoint(d, 30.40, -97.74);
            check(onView(end, layout), at + "the route's far end is on the view under the turn card: " + end[0] + "," + end[1]);

            d.alternatives(List.of(new AlternativeMark(7L, 30.30, -97.62, "+4 min", east)), false);
            MapCamera both = d.mapCamera();
            s = d.nextFrame(NOON);
            check(both.getScale() < framed.getScale(), at + "the alternative is framed too: " + both.getScale());
            int[] far = mapPoint(d, 30.33, -97.50);
            check(onView(far, layout), at + "its furthest point is on the view: " + far[0] + "," + far[1]);
            check("Tap a time to take it".equals(s.getTrip().getRoutesStatus()), at + "and the panel says to tap a time");
            check(s.getAlternativeBubbles().size() == 1, at + "its bubble is on the pane");
            Box bubble = s.getAlternativeBubbles().get(0).getBox();

            // A bubble tapped takes that route, and Routes closes with the map back on the vehicle.
            tap(d, bubble.getCenterX(), bubble.getCenterY());
            check(d.takeAlternativePick() == 7L, at + "the tapped one is taken");
            check(!d.routesOpen() && Boolean.FALSE.equals(d.takeRoutesRequest()), at + "Routes closes and lets them go");
            MapCamera back = d.mapCamera();
            check(d.nextFrame(NOON).getMapFollowing() && back.getScale() == following.getScale(), at + "following again at the old zoom");

            // None found: says so. A second press closes it.
            tap(d, button.getCenterX(), button.getCenterY());
            d.alternatives(List.of(), false);
            check("No other routes".equals(d.nextFrame(NOON).getTrip().getRoutesStatus()), at + "none found says so");
            tap(d, button.getCenterX(), button.getCenterY());
            check(!d.routesOpen() && d.nextFrame(NOON).getMapFollowing() && d.mapCamera().getScale() == following.getScale(),
                at + "a second press closes it");
            check(Boolean.FALSE.equals(d.takeRoutesRequest()), at + "and the caller hears the last word only");

            // Recentre closes it.
            tap(d, button.getCenterX(), button.getCenterY());
            Box recentre = layout.mapBubble(0);
            tap(d, recentre.getCenterX(), recentre.getCenterY());
            check(!d.routesOpen() && d.nextFrame(NOON).getMapFollowing(), at + "recentre closes it");

            // A new route closes it: what it framed was the old one's.
            tap(d, button.getCenterX(), button.getCenterY());
            d.followedRoute(east);
            check(!d.routesOpen() && d.nextFrame(NOON).getMapFollowing(), at + "a new route closes it");

            // A map the driver moves is theirs: alternatives arriving do not move it, nor does closing.
            tap(d, button.getCenterX(), button.getCenterY());
            d.mapCamera();
            Box view = layout.getRoutesView();
            int x = view.getX() + view.getWidth() * 3 / 4;
            int y = view.getCenterY();
            d.touch("down", x, y);
            d.touch("move", x - 100, y);
            d.touch("up", x - 100, y);
            MapCamera moved = d.mapCamera();
            d.alternatives(List.of(new AlternativeMark(8L, 30.30, -97.62, "+4 min", east)), false);
            check(d.mapCamera().equals(moved), at + "alternatives do not move a map the driver moved");
            tap(d, button.getCenterX(), button.getCenterY());
            check(!d.routesOpen() && !d.nextFrame(NOON).getMapFollowing() && d.mapCamera().equals(moved),
                at + "nor does closing Routes");

            // No route any more closes it.
            tap(d, recentre.getCenterX(), recentre.getCenterY());
            tap(d, button.getCenterX(), button.getCenterY());
            d.upcomingTurn(null);
            check(!d.routesOpen() && d.nextFrame(NOON).getMapFollowing(), at + "the route ending closes it");
            check(d.report().contains("dashboard_routes_presses=8 "), at + "every press counted: " + d.report());
        }
    }

    /** A route through [latLon] pairs, as the engine would give it, with no maneuvers. */
    private static Route line(double... latLon) {
        double[] lats = new double[latLon.length / 2];
        double[] lons = new double[latLon.length / 2];
        for (int i = 0; i < lats.length; i++) {
            lats[i] = latLon[2 * i];
            lons[i] = latLon[2 * i + 1];
        }
        return new Route(lats, lons, 14000, 900, new int[0], new int[0]);
    }

    /**
     * Where the map draws a point on the current camera, read as the vehicle marker: the
     * phone's fix moved there for one frame and back. {-1, -1} off the pane.
     */
    private static int[] mapPoint(Dashboard d, double lat, double lon) {
        d.phone(new PhoneSnapshot(60, false, 3, "wifi", lat, lon, null, null, null, true));
        d.mapCamera();
        kotlin.Pair<Integer, Integer> marker = d.nextFrame(NOON).getMapMarker();
        d.phone(new PhoneSnapshot(60, false, 3, "wifi", 30.27, -97.74, null, null, null, true));
        return marker == null ? new int[] {-1, -1} : new int[] {marker.getFirst(), marker.getSecond()};
    }

    /** Whether a drawn point is in [DashboardLayout.routesView], a pixel's rounding allowed at its edges. */
    private static boolean onView(int[] p, DashboardLayout layout) {
        Box v = layout.getRoutesView();
        return p[0] >= v.getX() - 1 && p[0] <= v.getRight() + 1 && p[1] >= v.getY() - 1 && p[1] <= v.getBottom() + 1;
    }

    // --- helpers ---------------------------------------------------------------------

    private static Dashboard dashboard(int width, int height) {
        return new Dashboard(new DashboardLayout(0, 0, width, height, true), "t", ZoneId.of("UTC"), Wording.WORDS);
    }

    private static void tap(Dashboard d, int x, int y) {
        d.touch("down", x, y);
        d.touch("up", x, y);
    }

    private static boolean inside(Box inner, Box outer) {
        return inner.getX() >= outer.getX() && inner.getY() >= outer.getY()
            && inner.getRight() <= outer.getRight() && inner.getBottom() <= outer.getBottom();
    }

    private static boolean overlaps(Box a, Box b) {
        return a.getX() < b.getRight() && b.getX() < a.getRight() && a.getY() < b.getBottom() && b.getY() < a.getBottom();
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
