// The dashboard's panes on a desktop JVM (docs/dashboard.md, "Panes"): what each tile holds, the
// cards that take one over, what the panes do by themselves and the switch for each, the call
// pop-up, the pane the driver expands, and that nothing moves under a finger. PaneLayoutTest has
// where they all go; the frames in the lab are the check of the drawing.
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import com.jw6ventures.headlink.AdaptiveZoomSettings;
import com.jw6ventures.headlink.AlertLevel;
import com.jw6ventures.headlink.Arrangement;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.CallAction;
import com.jw6ventures.headlink.CallActionKind;
import com.jw6ventures.headlink.CallPhase;
import com.jw6ventures.headlink.CallSource;
import com.jw6ventures.headlink.CallState;
import com.jw6ventures.headlink.ClockFormat;
import com.jw6ventures.headlink.Dashboard;
import com.jw6ventures.headlink.DashboardChoices;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.DashNotification;
import com.jw6ventures.headlink.DayNightMode;
import com.jw6ventures.headlink.Favorite;
import com.jw6ventures.headlink.FlexRules;
import com.jw6ventures.headlink.FlexSource;
import com.jw6ventures.headlink.MapCamera;
import com.jw6ventures.headlink.MapOrientation;
import com.jw6ventures.headlink.MapShare;
import com.jw6ventures.headlink.MarkerColour;
import com.jw6ventures.headlink.MediaForm;
import com.jw6ventures.headlink.Pane;
import com.jw6ventures.headlink.PaneRules;
import com.jw6ventures.headlink.PaneSettings;
import com.jw6ventures.headlink.PhoneSnapshot;
import com.jw6ventures.headlink.Player;
import com.jw6ventures.headlink.PoiCardContent;
import com.jw6ventures.headlink.PoiPrimary;
import com.jw6ventures.headlink.PressGuard;
import com.jw6ventures.headlink.Scaled;
import com.jw6ventures.headlink.SpeedLimitSettings;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.TileContent;
import com.jw6ventures.headlink.TileView;
import com.jw6ventures.headlink.UpcomingTurn;
import com.jw6ventures.headlink.VehicleReading;
import com.jw6ventures.headlink.VoicePanelContent;

public final class DashboardPanesTest {
    private static int passed;

    private static final long NOON = Instant.parse("2026-12-24T12:00:00Z").toEpochMilli();
    private static final String CALLER = "Callermarker Person";
    private static final String ALBUM = "Albummarker";
    private static final String PLAYER = "Playermarker";

    /** Past [PaneRules.PRESS_GUARD_MS], so a press is on what the driver has had time to see. */
    private static final long SEEN = 1_000;

    public static void main(String[] args) {
        thePanesStartAsTheSettingsSay();
        aTileHoldsWhatItWasGiven();
        theTripIsAlwaysOnTheScreen();
        aCardTakesAFreeTileFirst();
        everyCardShowsWithNothingChosen();
        aNotificationsCardStaysInItsListsTile();
        aNotificationsCardGivesWay();
        aWeatherTileIsPermanent();
        aCoveredWeatherTileOpensAsACard();
        idleMediaShrinksAfterAWhile();
        anEmptyTileGivesItsPlace();
        aRouteGivesTheMapAStep();
        eachSwitchOffKeepsWhatThereWas();
        aCallOpensThePopUp();
        thePopUpMinimisesAndReopens();
        aPressIsOnTheCallItBeganOn();
        aCardUnderAHeldExpandButtonIsStillShown();
        aSilenceIsNotDriven();
        thePhoneDrivesOnlyWhenTheVehicleIsSilent();
        aLimitedCallHasOnlyHangUp();
        theKeypadOpensFromThePopUp();
        eachPaneExpandsAndGoesBack();
        aNewCardShowsOverAnExpandedPane();
        aCallShowsOverAnExpandedPane();
        aSecondCallIsShownOverAnExpandedPane();
        nothingExpandsUnderAPopUp();
        theExpandedPlayersResume();
        nothingMovesUnderAFinger();
        aLostLiftIsOverByTheNextPress();
        aLostLiftIsOverWhenTheScreenIsTaken();
        whatHasJustMovedTakesNoPress();
        theGuardTimesEachPartItself();
        aRelayoutKeepsThePanes();
        aFramedMapIsFramedAgain();
        nothingPrintedCarriesWhatIsDrawn();
        System.out.println("jni-host-test: ok " + passed + " dashboard pane checks");
    }

    // --- contents ---------------------------------------------------------

    private static void thePanesStartAsTheSettingsSay() {
        PaneSettings d = new PaneSettings();
        check(d.getLeft() == TileContent.FAVORITES && d.getRight() == TileContent.NOTIFICATIONS && d.getMapShare() == MapShare.HALF,
            "favourites, notifications and half");
        check(d.getShrinkIdleMedia() && d.getHideEmptyTiles() && d.getGrowMapOnRoute() && d.getCallPopup(), "every switch on");
        for (MapShare share : MapShare.values()) {
            Dashboard dash = car(settings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, share));
            check(at(dash, NOON).getShare() == share, "the share chosen is the one drawn: " + share);
        }
        check(TileContent.Companion.of("made up", TileContent.DRIVE) == TileContent.DRIVE, "an unknown tile is the default");
        check(MapShare.Companion.of(null) == MapShare.HALF, "and an unknown share half");
    }

    private static void aTileHoldsWhatItWasGiven() {
        TileView[] views = {TileView.FAVORITES, TileView.NOTIFICATIONS, TileView.WEATHER, TileView.DRIVE, null};
        for (TileContent left : TileContent.values()) {
            for (TileContent right : TileContent.values()) {
                Dashboard d = car(settings(left, right, MapShare.HALF));
                TileView wantedRight = right == left ? null : views[right.ordinal()];
                check(at(d, NOON).getTiles().equals(Arrays.asList(views[left.ordinal()], wantedRight)),
                    left + " and " + right + " give " + at(d, NOON).getTiles());
            }
        }
        // A favourite is pressed in whichever tile the list is, and a notification read.
        Dashboard d = car(settings(TileContent.NOTIFICATIONS, TileContent.FAVORITES, MapShare.HALF));
        at(d, NOON);
        Box row = d.getLayout().favoriteRow(1, 0);
        check(inside(row, d.getLayout().getTiles().get(1)), "the favourites are on the right");
        tap(d, row, NOON + SEEN);
        check("Place 1".equals(d.takeFavoritePick().getName()), "and pressed there");
        tap(d, d.getLayout().notificationRow(0, 0), NOON + SEEN);
        check(d.takeReadAloud() != null, "a notification on the left is read aloud");
    }

    private static void theTripIsAlwaysOnTheScreen() {
        for (TileContent left : TileContent.values()) {
            for (TileContent right : TileContent.values()) {
                for (MapShare share : MapShare.values()) {
                    Dashboard d = car(settings(left, right, share));
                    d.upcomingTurn(turn());
                    String with = left + "/" + right + "/" + share + ": ";
                    check(at(d, NOON).shows(TileView.TRIP), with + "the trip panel is up");
                    d.showPoiCard(card(), NOON);
                    check(at(d, NOON).shows(TileView.TRIP) && at(d, NOON).shows(TileView.POI_CARD), with + "with a card beside it");
                    d.call(ringing());
                    check(at(d, NOON).shows(TileView.TRIP), with + "and under a call");
                    d.call(CallState.Companion.getNONE());
                    at(d, NOON);
                    tap(d, d.getLayout().getEndRoute(), NOON + SEEN);
                    check(d.takeEndRoute(), with + "End route ends it");
                }
            }
        }
        Dashboard d = car(settings(TileContent.WEATHER, TileContent.NOTHING, MapShare.HALF));
        d.upcomingTurn(turn());
        check(at(d, NOON).getTiles().equals(List.of(TileView.TRIP, TileView.WEATHER)), "what the trip displaces moves to a free tile");
    }

    private static void aCardTakesAFreeTileFirst() {
        PaneSettings half = settings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.HALF);
        Dashboard d = car(half);
        d.showPoiCard(card(), NOON);
        check(at(d, NOON).getTiles().equals(List.of(TileView.FAVORITES, TileView.POI_CARD)), "both in use: the right one");
        d.closePoiCard();
        check(at(d, NOON).getTiles().equals(List.of(TileView.FAVORITES, TileView.NOTIFICATIONS)), "and back afterwards");

        d = car(settings(TileContent.NOTHING, TileContent.DRIVE, MapShare.HALF));
        d.showPoiCard(card(), NOON);
        check(at(d, NOON).getTiles().equals(List.of(TileView.POI_CARD, TileView.DRIVE)), "a free left tile is used before the right one");

        d = car(settings(TileContent.WEATHER, TileContent.FAVORITES, MapShare.HALF));
        d.upcomingTurn(turn());
        d.showPoiCard(card(), NOON);
        check(at(d, NOON).getTiles().equals(List.of(TileView.POI_CARD, TileView.TRIP)), "never over the trip, on the right as well");
    }

    private static void everyCardShowsWithNothingChosen() {
        Dashboard d = car(settings(TileContent.NOTHING, TileContent.NOTHING, MapShare.HALF));
        check(at(d, NOON).getMedia() == MediaForm.WHOLE, "no tiles: the media pane has the side");
        d.showPoiCard(card(), NOON);
        check(at(d, NOON).shows(TileView.POI_CARD) && at(d, NOON).getMedia() == MediaForm.FULL, "a card has the row under it");
        Dashboard.Snapshot s = d.nextFrame(NOON);
        check(s.getFlex() == FlexSource.POI && s.getPoiCard() != null, "and is drawn");
        tap(d, d.getLayout().poiCardButton(1), NOON + SEEN);
        check(d.poiCard() == null && at(d, NOON + SEEN).getMedia() == MediaForm.WHOLE, "closed, the pane has its side back");

        // Without the pop-up a call is a card too, over whatever is there.
        d = car(new PaneSettings(TileContent.NOTHING, TileContent.NOTHING, MapShare.HALF, true, true, true, false));
        d.call(ringing());
        check(at(d, NOON).shows(TileView.CALL_CARD), "a call needs no tile of its own");
        tap(d, d.getLayout().ringButton(0), NOON + SEEN);
        check(d.takeCallActions().equals(List.of(new CallAction(CallActionKind.ANSWER, ' '))), "and is answered on it");
    }

    /** Opens the first notification's card in the tile its list is in. */
    private static void openNotification(Dashboard d, long now) {
        at(d, now);
        tap(d, d.getLayout().notificationRow(0, 0), now);
    }

    private static void aNotificationsCardStaysInItsListsTile() {
        Dashboard d = car(settings(TileContent.NOTIFICATIONS, TileContent.NOTHING, MapShare.HALF));
        openNotification(d, NOON);
        check(at(d, NOON).getTiles().equals(Arrays.asList(TileView.NOTIFICATION_CARD, null)), "not in the free tile beside it");
        check(d.nextFrame(NOON).getNotificationCard() != null, "and it is drawn");
        // Its Back lies where rows were: the same press twice must not reach it.
        Box back = d.getLayout().callRowButton(0, 2);
        tap(d, back, NOON + 100);
        check(at(d, NOON + 100).shows(TileView.NOTIFICATION_CARD), "a card that has just opened takes no press");
        tap(d, back, NOON + SEEN);
        check(at(d, NOON + SEEN).getTiles().equals(Arrays.asList(TileView.NOTIFICATIONS, null)), "then Back brings the list");

        // Beside a map of two thirds it has a card's room, and the trip panel still stays.
        d = car(settings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.TWO_THIRDS));
        d.upcomingTurn(turn());
        openNotification(d, NOON);
        Arrangement a = at(d, NOON);
        check(a.shows(TileView.NOTIFICATION_CARD) && a.shows(TileView.TRIP) && a.getMedia() == MediaForm.HIDDEN, "stacked, with the trip");

        // Dismissing the last one leaves nothing to show, so the tile goes too.
        d = car(new PaneSettings());
        d.notifications(notifications(1));
        openNotification(d, NOON);
        at(d, NOON);
        tap(d, d.getLayout().callRowButton(1, 2), NOON + SEEN);
        check(d.takeNotificationCardAction() != null && at(d, NOON + SEEN).getTiles().get(1) == null, "Dismiss empties and hides the tile");
    }

    private static void aNotificationsCardGivesWay() {
        // The call is on the pop-up and not in the tile, but closes the card as it always has.
        Dashboard d = car(new PaneSettings());
        openNotification(d, NOON);
        d.call(ringing());
        check(at(d, NOON + SEEN).getCallPopup(), "a call's pop-up comes over it");
        d.call(CallState.Companion.getNONE());
        check(at(d, NOON + 2 * SEEN).shows(TileView.NOTIFICATIONS), "and the list is there afterwards");

        // The trip panel takes the list's tile when no tile is Favourites and the other is in use.
        d = car(settings(TileContent.NOTIFICATIONS, TileContent.DRIVE, MapShare.HALF));
        openNotification(d, NOON);
        d.upcomingTurn(turn());
        check(at(d, NOON + SEEN).getTiles().equals(List.of(TileView.TRIP, TileView.DRIVE)), "the trip displaces the card with its list");
        d.upcomingTurn(null);
        check(at(d, NOON + 2 * SEEN).getTiles().equals(List.of(TileView.NOTIFICATIONS, TileView.DRIVE)), "and it does not come back");

        // Under a pane the driver expands it keeps its place until its own time is up.
        d = car(new PaneSettings());
        openNotification(d, NOON);
        at(d, NOON);
        tap(d, d.getLayout().getMapExpand(), NOON + SEEN);
        check(at(d, NOON + SEEN).getExpanded() == Pane.MAP, "the map expands over it");
        tap(d, d.getLayout().getMapExpand(), NOON + 2 * SEEN);
        check(at(d, NOON + 2 * SEEN).shows(TileView.NOTIFICATION_CARD), "and it is there when the map is put back");
        check(at(d, NOON + 60_000).shows(TileView.NOTIFICATIONS), "until its time is up");
    }

    private static void aWeatherTileIsPermanent() {
        Dashboard d = car(settings(TileContent.FAVORITES, TileContent.WEATHER, MapShare.HALF));
        Box item = d.getLayout().getHeaderWeather();
        d.nextFrame(NOON);
        check(d.nextFrame(NOON).getWeatherView() != null, "the tile has the weather's view");
        tap(d, item, NOON + SEEN);
        check(at(d, NOON + SEEN).getTiles().equals(List.of(TileView.FAVORITES, TileView.WEATHER)), "the header opens no second one");
        check(at(d, NOON + 60_000).shows(TileView.WEATHER) && d.nextFrame(NOON + 60_000).getWeatherView() != null,
            "and it does not close by itself");
        tap(d, d.getLayout().getWeatherContent(), NOON + 61_000);
        check(at(d, NOON + 61_000).shows(TileView.WEATHER), "nor at a touch");

        // With no weather tile the header's item is the view it always was.
        d = car(settings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.HALF));
        d.nextFrame(NOON);
        tap(d, item, NOON + SEEN);
        check(at(d, NOON + SEEN).shows(TileView.WEATHER_CARD), "a card without one");
        check(!at(d, NOON + SEEN + 30_000).shows(TileView.WEATHER_CARD), "which closes after 30 s");
    }

    private static void aCoveredWeatherTileOpensAsACard() {
        // The trip panel has the Weather tile's place.
        Dashboard d = car(settings(TileContent.WEATHER, TileContent.NOTIFICATIONS, MapShare.HALF));
        d.upcomingTurn(turn());
        Box item = d.getLayout().getHeaderWeather();
        check(at(d, NOON).getTiles().equals(List.of(TileView.TRIP, TileView.NOTIFICATIONS)), "a route covers the weather");
        tap(d, item, NOON + SEEN);
        check(at(d, NOON + SEEN).getTiles().equals(List.of(TileView.TRIP, TileView.WEATHER_CARD)), "so the header opens it as a card");
        check(at(d, NOON + 20_000).shows(TileView.WEATHER_CARD), "which stays");
        check(at(d, NOON + SEEN + 30_000).getTiles().equals(List.of(TileView.TRIP, TileView.NOTIFICATIONS)), "for its 30 s");
        tap(d, item, NOON + 40_000);
        at(d, NOON + 40_000);
        d.upcomingTurn(null);
        check(at(d, NOON + 41_000).getTiles().equals(List.of(TileView.WEATHER_CARD, TileView.NOTIFICATIONS)), "and never beside its own tile");

        // An expanded map covers it too.
        d = car(settings(TileContent.WEATHER, TileContent.NOTIFICATIONS, MapShare.HALF));
        at(d, NOON);
        tap(d, d.getLayout().getMapExpand(), NOON + SEEN);
        check(at(d, NOON + SEEN).getExpanded() == Pane.MAP, "the map is expanded");
        tap(d, item, NOON + 2 * SEEN);
        Arrangement a = at(d, NOON + 2 * SEEN);
        check(a.getExpanded() == null && a.getTiles().equals(List.of(TileView.WEATHER_CARD, TileView.NOTIFICATIONS)), "the weather shows");
        check(at(d, NOON + 2 * SEEN + 30_000).getExpanded() == Pane.MAP, "and the map is back after 30 s");
    }

    // --- by themselves ----------------------------------------------------

    private static void idleMediaShrinksAfterAWhile() {
        Dashboard d = car(new PaneSettings());
        check(at(d, NOON).getMedia() == MediaForm.FULL, "playing: the whole pane");
        stop(d);
        check(at(d, NOON + 1_000).getMedia() == MediaForm.FULL, "stopped: not at once");
        check(at(d, NOON + 5_999).getMedia() == MediaForm.FULL, "nor just before five seconds");
        check(at(d, NOON + 6_000).getMedia() == MediaForm.STRIP, "then a strip");
        DashboardLayout l = d.getLayout();
        check(l.getMedia().getHeight() == l.getHeader(), "one header tall");
        check(l.getTiles().get(0).getHeight() > 2 * l.getMedia().getHeight(), "and the tiles have the rest");
        tap(d, l.getStripResume(), NOON + 6_000 + SEEN);
        check("First".equals(d.takeResumePick().getLabel()), "its Resume is the most recent player's");
        play(d);
        check(at(d, NOON + 8_000).getMedia() == MediaForm.FULL, "playing again: back at once");
        // A gap between tracks starts the five seconds afresh.
        stop(d);
        at(d, NOON + 9_000);
        play(d);
        at(d, NOON + 13_000);
        stop(d);
        at(d, NOON + 13_100);
        check(at(d, NOON + 15_000).getMedia() == MediaForm.FULL, "each stop is timed by itself");
    }

    private static void anEmptyTileGivesItsPlace() {
        Dashboard d = car(new PaneSettings());
        at(d, NOON);
        int width = d.getLayout().getTiles().get(0).getWidth();
        d.notifications(List.of());
        check(at(d, NOON).getTiles().equals(Arrays.asList(TileView.FAVORITES, null)), "no notifications: no tile");
        check(d.getLayout().getTiles().get(0).getWidth() > 2 * width, "and the favourites have the row");
        d.notifications(notifications(1));
        check(at(d, NOON).shows(TileView.NOTIFICATIONS), "one arrives: it is back");
        Box pause = d.getLayout().headerIcon(0);
        tap(d, pause, NOON + SEEN);
        check(!at(d, NOON + SEEN).shows(TileView.NOTIFICATIONS), "paused is as good as none");
        tap(d, pause, NOON + 3 * SEEN);
        d.favorites(List.of());
        check(at(d, NOON).getTiles().equals(Arrays.asList(null, TileView.NOTIFICATIONS)), "nor favourites with none saved");
        d.notifications(List.of());
        check(at(d, NOON).getMedia() == MediaForm.WHOLE, "both empty: the media pane has the side");
        stop(d);
        at(d, NOON + 10_000);
        check(at(d, NOON + 20_000).getMedia() == MediaForm.WHOLE && d.nextFrame(NOON + 20_000).getMediaIdle(),
            "which idle media keeps, as the list of players");
        Box row = d.getLayout().playerRow(0, false);
        tap(d, row, NOON + 21_000);
        check(d.takeResumePick() != null, "each with its Resume");
        d.upcomingTurn(turn());
        check(at(d, NOON + 22_000).shows(TileView.TRIP), "a route fills the favourites' place");
    }

    private static void aRouteGivesTheMapAStep() {
        MapShare[] with = {MapShare.HALF, MapShare.TWO_THIRDS, MapShare.TWO_THIRDS};
        for (MapShare share : MapShare.values()) {
            Dashboard d = car(settings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, share));
            check(at(d, NOON).getShare() == share, "no route: as chosen");
            int before = d.getLayout().getMap().getWidth();
            d.upcomingTurn(turn());
            check(at(d, NOON).getShare() == with[share.ordinal()], share + " on a route is " + with[share.ordinal()]);
            check(d.getLayout().getMap().getWidth() >= before, "never narrower");
            d.upcomingTurn(null);
            check(at(d, NOON).getShare() == share, "and back when it ends");
        }
    }

    private static void eachSwitchOffKeepsWhatThereWas() {
        Dashboard d = car(new PaneSettings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.HALF, false, true, true, true));
        stop(d);
        at(d, NOON);
        check(at(d, NOON + 60_000).getMedia() == MediaForm.FULL, "idle media keeps its pane");

        d = car(new PaneSettings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.HALF, true, false, true, true));
        d.notifications(List.of());
        d.favorites(List.of());
        check(at(d, NOON).getTiles().equals(List.of(TileView.FAVORITES, TileView.NOTIFICATIONS)), "empty tiles keep their places");

        d = car(new PaneSettings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.HALF, true, true, false, true));
        d.upcomingTurn(turn());
        check(at(d, NOON).getShare() == MapShare.HALF, "the map keeps its share");

        d = car(new PaneSettings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.HALF, true, true, true, false));
        d.call(ringing());
        check(!at(d, NOON).getCallPopup() && at(d, NOON).getTiles().get(1) == TileView.CALL_CARD, "a call is the card it was");
        d.call(ended());
        check(at(d, NOON).shows(TileView.CALL_CARD), "which says it has ended, as before");
    }

    // --- the call pop-up ----------------------------------------------------------

    private static void aCallOpensThePopUp() {
        Dashboard d = car(new PaneSettings());
        d.call(ringing());
        Dashboard.Snapshot s = d.nextFrame(NOON);
        DashboardLayout l = d.getLayout();
        check(l.getArrangement().getCallPopup() && s.getCallActions().equals(FlexRules.INSTANCE.getRING_ACTIONS()), "ringing: the pop-up, with both");
        check(CALLER.equals(s.getCall().getCaller()), "and the caller");
        check(!l.getCallPopup().getBox().overlaps(l.getMap()), "the map is clear of it");
        tap(d, l.getCallPopup().button(0, 2), NOON + SEEN);
        check(d.takeCallActions().equals(List.of(new CallAction(CallActionKind.ANSWER, ' '))), "Answer answers");
        d.call(active(CallSource.TELECOM));
        s = d.nextFrame(NOON + SEEN);
        check(d.getLayout().getArrangement().getCallPopup() && s.getCallActions().size() == 3 && s.getCallDuration() != null, "connected: three and the time");
        tap(d, l.getCallPopup().button(0, 3), NOON + 3 * SEEN);
        tap(d, l.getCallPopup().button(2, 3), NOON + 3 * SEEN);
        check(d.takeCallActions().equals(List.of(new CallAction(CallActionKind.MUTE, ' '), new CallAction(CallActionKind.HANG_UP, ' '))),
            "Mute and Hang up");
        // Nothing under it is pressed.
        for (int i = 0; i < 2; i++) {
            Box tile = d.getLayout().getTiles().get(i);
            tap(d, tile.getX() + 2, tile.getY() + 2, NOON + 3 * SEEN);
        }
        check(d.takeFavoritePick() == null && d.takeReadAloud() == null, "what is under it takes nothing");
        d.call(ended());
        check(!at(d, NOON + 4 * SEEN).getCallPopup() && at(d, NOON + 4 * SEEN).getCard() == null, "it closes with the call");
        d.call(CallState.Companion.getNONE());
        d.call(new CallState(CallPhase.DIALING, CALLER, -1, false, CallSource.TELECOM));
        check(at(d, NOON + 5 * SEEN).getCallPopup(), "a call out opens it as well");
    }

    private static void thePopUpMinimisesAndReopens() {
        Dashboard d = car(new PaneSettings());
        d.call(ringing());
        at(d, NOON);
        tap(d, d.getLayout().getCallPopup().getMinimise(), NOON + SEEN);
        check(d.takeCallActions().isEmpty(), "Minimise does nothing to the call");
        Arrangement a = at(d, NOON + SEEN);
        check(!a.getCallPopup() && a.getTiles().equals(List.of(TileView.FAVORITES, TileView.CALL_CARD)), "the normal view, with the card");
        d.call(active(CallSource.TELECOM));
        check(!at(d, NOON + SEEN).getCallPopup(), "it stays minimised for the call it was minimised for");
        Dashboard.Snapshot s = d.nextFrame(NOON + SEEN);
        check(s.getCallReopens(), "the card says it opens");
        // Its buttons are still buttons.
        tap(d, d.getLayout().callActionBox(s.getCallActions(), 0), NOON + 3 * SEEN);
        check(d.takeCallActions().equals(List.of(new CallAction(CallActionKind.MUTE, ' '))) && !at(d, NOON + 3 * SEEN).getCallPopup(), "Mute is Mute");
        tap(d, d.getLayout().getCallName(), NOON + 3 * SEEN);
        check(at(d, NOON + 3 * SEEN).getCallPopup(), "the card itself opens the pop-up");
        tap(d, d.getLayout().getCallPopup().getMinimise(), NOON + 5 * SEEN);
        check(!at(d, NOON + 5 * SEEN).getCallPopup(), "minimised again");
        // Another call ringing during it is a new one, and so is the next.
        d.call(ringing());
        check(at(d, NOON + 6 * SEEN).getCallPopup(), "a second call ringing opens it");
        tap(d, d.getLayout().getCallPopup().getMinimise(), NOON + 8 * SEEN);
        d.call(CallState.Companion.getNONE());
        check(at(d, NOON + 9 * SEEN).getCard() == null, "the call over, the card goes");
        d.call(ringing());
        check(at(d, NOON + 10 * SEEN).getCallPopup(), "and the next opens it");
        String report = d.report();
        check(report.contains("dashboard_call_popups=3 dashboard_call_minimises=3 dashboard_call_reopens=1"), "counted: " + paneLines(report));
    }

    private static void aPressIsOnTheCallItBeganOn() {
        CallState dialing = new CallState(CallPhase.DIALING, CALLER, -1, false, CallSource.TELECOM);
        for (CallState second : List.of(ringing(), dialing)) {
            // Minimise or a button of the call itself, held while another call comes.
            for (int button = -1; button < 3; button++) {
                Dashboard d = car(new PaneSettings());
                d.call(active(CallSource.TELECOM));
                at(d, NOON);
                Box held = button < 0 ? d.getLayout().getCallPopup().getMinimise() : d.getLayout().getCallPopup().button(button, 3);
                d.touch("down", held.getCenterX(), held.getCenterY(), NOON + SEEN);
                d.call(second);
                d.touch("up", held.getCenterX(), held.getCenterY(), NOON + 2 * SEEN);
                check(at(d, NOON + 2 * SEEN).getCallPopup(), "the new call's pop-up stays open, button " + button);
                check(d.takeCallActions().isEmpty(), "and nothing is done to either call, button " + button);
            }
        }
        // The same card on a tile, with Hang up held.
        Dashboard d = car(new PaneSettings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.HALF, true, true, true, false));
        d.call(active(CallSource.TELECOM));
        at(d, NOON);
        Box hangUp = d.getLayout().callRowButton(2, 3);
        d.touch("down", hangUp.getCenterX(), hangUp.getCenterY(), NOON + SEEN);
        d.call(dialing);
        d.touch("up", hangUp.getCenterX(), hangUp.getCenterY(), NOON + 2 * SEEN);
        check(d.takeCallActions().isEmpty(), "a held Hang up does not end the next call");
    }

    /** The driver had not seen it, so expanding does not set it aside. */
    private static void aCardUnderAHeldExpandButtonIsStillShown() {
        for (boolean call : new boolean[] {true, false}) {
            Dashboard d = car(new PaneSettings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.HALF, true, true, true, false));
            at(d, NOON);
            Box expand = d.getLayout().getMapExpand();
            d.touch("down", expand.getCenterX(), expand.getCenterY(), NOON + SEEN);
            if (call) d.call(ringing()); else d.showPoiCard(card(), NOON + SEEN);
            d.touch("up", expand.getCenterX(), expand.getCenterY(), NOON + 2 * SEEN);
            Arrangement a = at(d, NOON + 2 * SEEN);
            check(a.getExpanded() == null && a.shows(call ? TileView.CALL_CARD : TileView.POI_CARD), "the card is shown, a call: " + call);
            if (call) d.call(CallState.Companion.getNONE()); else d.closePoiCard();
            check(at(d, NOON + 3 * SEEN).getExpanded() == Pane.MAP, "and the pane asked for follows it");
        }
    }

    // --- the drive ----------------------------------------------------------------------

    private static PhoneSnapshot fix(int battery, double latitude, Double speed) {
        return new PhoneSnapshot(battery, false, 3, "wifi", latitude, -97.74, null, speed, null, true);
    }

    private static VehicleReading at20(int latitude, Integer gear) {
        return new VehicleReading(new Scaled(latitude / 1e7, 1e7, true, latitude), new Scaled(-97.7, 1e7, true, -977_000_000), null, null,
            new Scaled(20.0, 1000.0, true, 20_000), null, null, gear, null, null, null);
    }

    private static String distance(Dashboard d, long now) {
        at(d, now);
        return d.nextFrame(now).getDrive().getDistance();
    }

    /** Frames go on through a silence, and so do the phone's battery and the vehicle's gear. */
    private static void aSilenceIsNotDriven() {
        String minute = SpeedUnit.MPH.distance(1_200, Wording.WORDS);
        for (boolean phone : new boolean[] {true, false}) {
            Dashboard d = car(settings(TileContent.FAVORITES, TileContent.DRIVE, MapShare.HALF));
            for (int s = 0; s <= 60; s++) {
                // A steady speed: only the position changes.
                if (phone) d.phone(fix(60, 30.0 + s * 1e-4, 20.0), NOON + s * 1_000L);
                else d.vehicle(at20(300_000_000 + s, null), NOON + s * 1_000L);
                d.nextFrame(NOON + s * 1_000L + 500);
            }
            String which = phone ? "the phone's" : "the vehicle's";
            check(distance(d, NOON + 60_000).equals(minute), which + " minute at 20 m/s: " + distance(d, NOON + 60_000));
            for (int s = 61; s <= 120; s++) {
                if (phone) d.phone(fix(s % 100, 30.0 + 60 * 1e-4, 20.0), NOON + s * 1_000L);
                else d.vehicle(at20(300_000_060, s % 8), NOON + s * 1_000L);
                for (int f = 0; f < 5; f++) d.nextFrame(NOON + s * 1_000L + f * 200);
            }
            check(distance(d, NOON + 121_000).equals(minute), which + " silence adds nothing: " + distance(d, NOON + 121_000));
            if (phone) d.phone(fix(60, 31.0, 20.0), NOON + 122_000);
            else d.vehicle(at20(310_000_000, null), NOON + 122_000);
            check(distance(d, NOON + 122_000).equals(minute), "nor does the reading that ends it");
            for (int s = 123; s <= 182; s++) {
                if (phone) d.phone(fix(60, 31.0 + s * 1e-4, 20.0), NOON + s * 1_000L);
                else d.vehicle(at20(310_000_000 + s, null), NOON + s * 1_000L);
            }
            check(distance(d, NOON + 182_000).equals(SpeedUnit.MPH.distance(2_400, Wording.WORDS)), "and the drive goes on from there");
        }
    }

    private static void thePhoneDrivesOnlyWhenTheVehicleIsSilent() {
        Dashboard d = car(settings(TileContent.FAVORITES, TileContent.DRIVE, MapShare.HALF));
        for (int s = 0; s <= 60; s++) {
            d.vehicle(at20(300_000_000 + s, null), NOON + s * 1_000L);
            d.phone(fix(60, 30.0 + s * 1e-4, 40.0), NOON + s * 1_000L + 500);
        }
        check(distance(d, NOON + 61_000).equals(SpeedUnit.MPH.distance(1_200, Wording.WORDS)), "the vehicle's speed is the one added up");
        // It stops sending; ten seconds on the phone's is the only one there is.
        for (int s = 61; s <= 131; s++) d.phone(fix(60, 30.0 + s * 1e-4, 20.0), NOON + s * 1_000L);
        check(distance(d, NOON + 131_000).equals(SpeedUnit.MPH.distance(2_400, Wording.WORDS)), "then the phone's: " + distance(d, NOON + 131_000));
    }

    private static void aLimitedCallHasOnlyHangUp() {
        Dashboard d = car(new PaneSettings());
        d.call(active(CallSource.NOTIFICATION));
        Dashboard.Snapshot s = d.nextFrame(NOON);
        check(s.getCallActions().equals(FlexRules.INSTANCE.getHANG_UP_ONLY()), "no Mute or Keypad where the phone allows neither");
        tap(d, d.getLayout().getCallPopup().button(0, 1), NOON + SEEN);
        check(d.takeCallActions().equals(List.of(new CallAction(CallActionKind.HANG_UP, ' '))), "Hang up alone");
    }

    private static void theKeypadOpensFromThePopUp() {
        Dashboard d = car(settings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.TWO_THIRDS));
        d.call(active(CallSource.TELECOM));
        Arrangement a = at(d, NOON);
        check(a.getShare() == MapShare.HALF, "the side is as wide as at half while a pop-up is over it");
        tap(d, d.getLayout().getCallPopup().button(1, 3), NOON + SEEN);
        check(d.nextFrame(NOON + SEEN).getKeypadOpen(), "the keypad opens over it");
        tap(d, d.getLayout().keypadKey(4), NOON + 3 * SEEN);
        check("5".equals(d.nextFrame(NOON + 3 * SEEN).getKeypadEcho()), "and types");
        tap(d, d.getLayout().getKeypadClose(), NOON + 3 * SEEN);
        check(!d.nextFrame(NOON + 3 * SEEN).getKeypadOpen() && at(d, NOON + 3 * SEEN).getCallPopup(), "Close goes back to the pop-up");
        d.call(CallState.Companion.getNONE());
        check(at(d, NOON + 3 * SEEN).getShare() == MapShare.TWO_THIRDS, "and the map has its share again afterwards");
        d.voicePanel(new VoicePanelContent("Voice", "Listening…"));
        check(at(d, NOON + 4 * SEEN).getVoicePanel() && at(d, NOON + 4 * SEEN).getShare() == MapShare.HALF, "the voice panel is the same");
        d.voicePanel(null);
        check(!at(d, NOON + 5 * SEEN).getPopup(), "and goes");
    }

    // --- expanded by the driver -------------------------------------------

    private static void eachPaneExpandsAndGoesBack() {
        for (boolean route : new boolean[] {false, true}) {
            for (MapShare share : MapShare.values()) {
                Dashboard d = car(settings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, share));
                if (route) d.upcomingTurn(turn());
                Arrangement normal = at(d, NOON);
                long now = NOON;
                for (Pane pane : Pane.values()) {
                    now += 2 * SEEN;
                    tap(d, expandButton(d, pane, route), now);
                    Arrangement a = at(d, now);
                    check(a.getExpanded() == pane, pane + " expands, route " + route + " at " + share);
                    if (pane == Pane.TRIP) check(a.shows(route ? TileView.TRIP : TileView.FAVORITES), "whichever is in the tile");
                    if (pane == Pane.MEDIA) check(a.getMedia() == MediaForm.EXPANDED, "with its players");
                    check(at(d, now + 600_000).getExpanded() == pane, "and stays, however long");
                    if (route && pane == Pane.MAP) check(d.nextFrame(now).getTurnCard() != null, "the turn card stays on the whole map");
                    now += 2 * SEEN;
                    tap(d, expandButton(d, pane, route), now);
                    check(at(d, now).equals(normal), "the same button puts it back");
                }
            }
        }
        // One at a time: with a pane over the others, only the map's button is still there.
        Dashboard d = car(new PaneSettings());
        at(d, NOON);
        tap(d, expandButton(d, Pane.TRIP, false), NOON + SEEN);
        at(d, NOON + SEEN);
        tap(d, expandButton(d, Pane.MAP, false), NOON + 3 * SEEN);
        check(at(d, NOON + 3 * SEEN).getExpanded() == Pane.MAP, "another takes over from the one there was");
        tap(d, expandButton(d, Pane.MAP, false), NOON + 5 * SEEN);
        check(at(d, NOON + 5 * SEEN).getExpanded() == null, "and goes back to the normal view");
        // The route starting or ending turns an expanded tile to what it now holds.
        tap(d, expandButton(d, Pane.TRIP, false), NOON + 7 * SEEN);
        d.upcomingTurn(turn());
        check(at(d, NOON + 8 * SEEN).getExpanded() == Pane.TRIP && at(d, NOON + 8 * SEEN).shows(TileView.TRIP), "favourites become the trip");
        tap(d, d.getLayout().getEndRoute(), NOON + 10 * SEEN);
        check(d.takeEndRoute(), "whose End route works there");
        check(new Dashboard(layout(), "t", ZoneId.of("UTC"), Wording.WORDS).getLayout().getArrangement().getExpanded() == null, "none is saved for the next session");
    }

    private static Box expandButton(Dashboard d, Pane pane, boolean route) {
        DashboardLayout l = d.getLayout();
        return switch (pane) {
            case MAP -> l.getMapExpand();
            case MEDIA -> l.mediaExpand(false);
            case TRIP -> l.tripExpand(route);
        };
    }

    private static void aNewCardShowsOverAnExpandedPane() {
        Dashboard d = car(new PaneSettings());
        at(d, NOON);
        tap(d, d.getLayout().getMapExpand(), NOON + SEEN);
        check(at(d, NOON + SEEN).getExpanded() == Pane.MAP, "the map is expanded");
        d.showPoiCard(card(), NOON + 2 * SEEN);
        check(at(d, NOON + 2 * SEEN).getExpanded() == null && at(d, NOON + 2 * SEEN).shows(TileView.POI_CARD), "a card shows the normal view with it");
        tap(d, d.getLayout().poiCardButton(1), NOON + 4 * SEEN);
        check(at(d, NOON + 4 * SEEN).getExpanded() == Pane.MAP, "dealt with, the map is expanded again");
        tap(d, d.getLayout().getMapExpand(), NOON + 6 * SEEN);
        // Expanding with a card already up is the driver putting the card aside.
        d.showPoiCard(card(), NOON + 6 * SEEN);
        at(d, NOON + 6 * SEEN);
        tap(d, d.getLayout().getMapExpand(), NOON + 8 * SEEN);
        check(at(d, NOON + 8 * SEEN).getExpanded() == Pane.MAP, "the button works over a card");
    }

    private static void aCallShowsOverAnExpandedPane() {
        for (Pane pane : Pane.values()) {
            Dashboard d = car(new PaneSettings());
            at(d, NOON);
            tap(d, expandButton(d, pane, false), NOON + SEEN);
            check(at(d, NOON + SEEN).getExpanded() == pane, "expanded: " + pane);
            d.call(ringing());
            Arrangement a = at(d, NOON + 2 * SEEN);
            check(a.getCallPopup() && a.getExpanded() == null, "a call is seen whatever is expanded: " + pane);
            tap(d, d.getLayout().getCallPopup().getMinimise(), NOON + 4 * SEEN);
            a = at(d, NOON + 4 * SEEN);
            check(a.getExpanded() == null && a.shows(TileView.CALL_CARD), "minimised, the normal view has the card");
            d.call(CallState.Companion.getNONE());
            check(at(d, NOON + 5 * SEEN).getExpanded() == pane, "and the call over, the pane is as the driver left it");
        }
    }

    private static void aSecondCallIsShownOverAnExpandedPane() {
        PaneSettings noPopup = new PaneSettings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.HALF, true, true, true, false);
        for (Pane pane : Pane.values()) {
            for (CallState second : List.of(ringing(), new CallState(CallPhase.DIALING, CALLER, -1, false, CallSource.TELECOM))) {
                Dashboard d = car(noPopup);
                d.call(active(CallSource.TELECOM));
                at(d, NOON);
                DashboardLayout l = d.getLayout();
                Box button = switch (pane) {
                    case MAP -> l.getMapExpand();
                    case MEDIA -> l.mediaExpand(false);
                    case TRIP -> l.tripExpand(false);
                };
                tap(d, button, NOON + SEEN);
                check(at(d, NOON + SEEN).getExpanded() == pane, pane + " expands over a call");
                d.call(second);
                Arrangement a = at(d, NOON + 2 * SEEN);
                check(a.getExpanded() == null && a.shows(TileView.CALL_CARD), "another call shows its card over " + pane);
                d.call(active(CallSource.TELECOM));
                check(at(d, NOON + 3 * SEEN).shows(TileView.CALL_CARD), "and keeps it once connected");
            }
        }
    }

    private static void nothingExpandsUnderAPopUp() {
        for (String popup : List.of("call", "keypad", "voice")) {
            for (boolean expanded : new boolean[] {false, true}) {
                Dashboard d = car(new PaneSettings());
                at(d, NOON);
                if (expanded) tap(d, d.getLayout().getMapExpand(), NOON + SEEN);
                Arrangement before = at(d, NOON + SEEN);
                if (popup.equals("voice")) {
                    d.voicePanel(new VoicePanelContent("Voice", "Listening…"));
                } else {
                    d.call(active(CallSource.TELECOM));
                    at(d, NOON + 2 * SEEN);
                    if (popup.equals("keypad")) tap(d, d.getLayout().getCallPopup().button(1, 3), NOON + 3 * SEEN);
                }
                check(at(d, NOON + 4 * SEEN).getPopup(), popup + " is open");
                tap(d, d.getLayout().getMapExpand(), NOON + 5 * SEEN);
                check(at(d, NOON + 5 * SEEN).getPopup(), popup + " stays open");
                d.voicePanel(null);
                d.call(CallState.Companion.getNONE());
                check(at(d, NOON + 6 * SEEN).equals(before), popup + ": the press under it changed nothing, expanded=" + expanded);
            }
        }
    }

    private static void theExpandedPlayersResume() {
        Dashboard d = car(new PaneSettings());
        at(d, NOON);
        tap(d, d.getLayout().mediaExpand(false), NOON + SEEN);
        Dashboard.Snapshot s = d.nextFrame(NOON + SEEN);
        DashboardLayout l = s.getLayout();
        check(ALBUM.equals(s.getAlbum()) && PLAYER.equals(s.getPlayerApp()), "the album and the player's name are there to draw");
        check(l.getAlbumArt().getHeight() > layout().getAlbumArt().getHeight(), "larger art");
        check(s.getPlayers().size() == 4 && "First".equals(s.getPlayers().get(0).getLabel()), "the same players in the same order");
        Box list = l.playersList(false);
        int row = l.playersRowHeight(false);
        tap(d, list.getCenterX(), list.getY() + row + row / 2, NOON + 3 * SEEN);
        check("Second".equals(d.takeResumePick().getLabel()), "a row resumes its player");
        // Two at once; the rest are a scroll away, and a scroll resumes nothing.
        drag(d, list.getCenterX(), list.getBottom() - 2, list.getY() + 2 - row, NOON + 4 * SEEN);
        check(d.takeResumePick() == null && d.nextFrame(NOON + 4 * SEEN).getPlayersScroll() == l.playersMaxScroll(false, 4), "it scrolls");
        tap(d, list.getCenterX(), list.getBottom() - row / 2, NOON + 5 * SEEN);
        check("Fourth".equals(d.takeResumePick().getLabel()), "to the last");
        tap(d, l.mediaButton(2), NOON + 5 * SEEN);
        stop(d);
        at(d, NOON + 6 * SEEN);
        list = d.getLayout().playersList(true);
        tap(d, list.getCenterX(), list.getY() + 5, NOON + 8 * SEEN);
        check(d.takeResumePick() != null, "idle, the expanded pane is the list");
        check(at(d, NOON + 60_000).getMedia() == MediaForm.EXPANDED, "and what the driver expanded does not shrink");
    }

    // --- nothing moves under a finger ----------------------------------------------

    private static void nothingMovesUnderAFinger() {
        Dashboard d = car(new PaneSettings());
        at(d, NOON);
        DashboardLayout before = d.getLayout();
        Box row = before.favoriteRow(1, 0);
        d.touch("down", row.getCenterX(), row.getCenterY(), NOON + SEEN);
        // A call, an empty tile and idle media, all while the finger is down.
        d.call(ringing());
        d.notifications(List.of());
        stop(d);
        d.mapCamera(NOON + SEEN + 100);
        check(d.nextFrame(NOON + SEEN + 10_000).getLayout() == before && d.getLayout() == before, "the panes wait for the finger");
        d.touch("move", row.getCenterX() + 1, row.getCenterY(), NOON + SEEN + 10_100);
        check(d.nextFrame(NOON + SEEN + 10_200).getLayout() == before, "through its moves");
        // A second finger coming and going leaves the first one down.
        d.touch("pointer-up", row.getCenterX(), row.getCenterY(), NOON + SEEN + 10_300);
        check(d.nextFrame(NOON + SEEN + 10_400).getLayout() == before, "and a second finger's lift");
        d.touch("up", row.getCenterX(), row.getCenterY(), NOON + SEEN + 10_500);
        check("Place 1".equals(d.takeFavoritePick().getName()), "the press is on what was under it");
        Arrangement a = at(d, NOON + SEEN + 10_600);
        check(a.getCallPopup() && a.getMedia() == MediaForm.STRIP && a.getTiles().get(1) == null, "then everything takes its place at once");
        // A route starting under a finger on a favourite drops that press, but moves nothing either.
        d = car(new PaneSettings());
        at(d, NOON);
        d.touch("down", row.getCenterX(), row.getCenterY(), NOON + SEEN);
        d.upcomingTurn(turn());
        check(at(d, NOON + SEEN + 100).shows(TileView.FAVORITES), "the favourites stay until the lift");
        d.touch("up", row.getCenterX(), row.getCenterY(), NOON + SEEN + 200);
        check(d.takeFavoritePick() == null && !d.takeEndRoute() && at(d, NOON + SEEN + 300).shows(TileView.TRIP), "which chooses nothing");

        // The same for a drag of the map, and for a press the head unit cancels.
        d = car(new PaneSettings());
        at(d, NOON);
        before = d.getLayout();
        int x = before.getMap().getCenterX();
        int y = before.getMap().getCenterY();
        d.touch("down", x, y, NOON + SEEN);
        d.upcomingTurn(turn());
        d.touch("move", x + 60, y, NOON + SEEN + 50);
        check(d.nextFrame(NOON + SEEN + 60).getLayout() == before && !d.nextFrame(NOON + SEEN + 60).getMapFollowing(), "a drag goes on in the map it began in");
        d.touch("cancel", x + 60, y, NOON + SEEN + 70);
        check(at(d, NOON + SEEN + 80).getShare() == MapShare.TWO_THIRDS, "a cancel lets go as well");
    }

    /** The head unit can take the screen mid-press, and then the lift never comes. */
    private static void aLostLiftIsOverByTheNextPress() {
        Dashboard d = car(new PaneSettings());
        at(d, NOON);
        Box map = d.getLayout().getMap();
        d.touch("down", map.getCenterX(), map.getCenterY(), NOON + SEEN);
        d.call(ringing());
        check(!at(d, NOON + 2 * SEEN).getCallPopup(), "the finger still holds the panes");
        d.touch("down", map.getCenterX(), map.getCenterY(), NOON + 3 * SEEN);
        check(d.getLayout().getArrangement().getCallPopup(), "a new first finger ends the gesture whose lift was lost");
    }

    /** The video focus goes and comes back with no lift, and nobody touches the screen again. */
    private static void aLostLiftIsOverWhenTheScreenIsTaken() {
        Dashboard d = car(new PaneSettings());
        at(d, NOON);
        Box map = d.getLayout().getMap();
        d.touch("down", map.getCenterX(), map.getCenterY(), NOON + SEEN);
        d.cancelTouch(NOON + 2 * SEEN);
        d.call(ringing());
        check(at(d, NOON + 3 * SEEN).getCallPopup(), "a call shows without a touch");

        // A finger lost on one of the pop-up's own buttons: it does not act, and holds nothing.
        Box answer = d.getLayout().getCallPopup().button(0, 2);
        d.touch("down", answer.getCenterX(), answer.getCenterY(), NOON + 4 * SEEN);
        d.cancelTouch(NOON + 5 * SEEN);
        check(d.takeCallActions().isEmpty(), "a cancelled Answer answers nothing");
        tap(d, answer, NOON + 6 * SEEN);
        check(d.takeCallActions().size() == 1, "and the next press works");

        // One lost on a key stops its tone.
        d.call(active(CallSource.TELECOM));
        at(d, NOON + 7 * SEEN);
        tap(d, d.getLayout().getCallPopup().button(1, 3), NOON + 8 * SEEN);
        at(d, NOON + 8 * SEEN);
        Box key = d.getLayout().keypadKey(4);
        d.touch("down", key.getCenterX(), key.getCenterY(), NOON + 9 * SEEN);
        d.cancelTouch(NOON + 10 * SEEN);
        List<CallAction> tones = d.takeCallActions();
        check(tones.size() == 2 && tones.get(1).getKind() == CallActionKind.KEY_UP, "a held tone stops");

        // With no finger down there is nothing to cancel.
        Arrangement before = at(d, NOON + 11 * SEEN);
        d.cancelTouch(NOON + 12 * SEEN);
        check(at(d, NOON + 12 * SEEN).equals(before) && d.takeCallActions().isEmpty(), "and without a finger nothing happens");
    }

    private static void whatHasJustMovedTakesNoPress() {
        Dashboard d = car(new PaneSettings());
        at(d, NOON);
        Box row = d.getLayout().favoriteRow(2, 0);
        // The driver aims at a favourite; the trip panel takes its place just before the finger lands.
        d.upcomingTurn(turn());
        at(d, NOON + SEEN);
        Box end = d.getLayout().getEndRoute();
        tap(d, end, NOON + SEEN + 299);
        check(!d.takeEndRoute(), "End route takes no press in its first 300 ms");
        tap(d, row, NOON + SEEN + 299);
        check(d.takeFavoritePick() == null, "nor does what it took the place of");
        check(d.report().contains("dashboard_presses_held=2 "), "counted: " + paneLines(d.report()));
        tap(d, end, NOON + SEEN + 300);
        check(d.takeEndRoute(), "and takes one after");

        // The press may be what finds the panes changed: it is checked before it is read.
        d = car(new PaneSettings());
        at(d, NOON);
        d.call(ringing());
        Box answer = d.getLayout().getCallPopup().button(0, 2);
        tap(d, answer, NOON + SEEN);
        check(d.takeCallActions().isEmpty() && at(d, NOON + SEEN).getCallPopup(), "a pop-up not yet drawn is not answered");
        // All of that gesture is dropped, so a drag that starts in it does not pan the map.
        d = car(new PaneSettings());
        at(d, NOON);
        MapCamera camera = d.mapCamera(NOON);
        d.upcomingTurn(turn());
        camera = d.mapCamera(NOON + SEEN);
        drag(d, d.getLayout().getMap().getCenterX(), d.getLayout().getMap().getCenterY(), d.getLayout().getMap().getY() + 100, NOON + SEEN + 10);
        check(d.nextFrame(NOON + SEEN + 40).getMapFollowing() && camera != null, "nor is the map moved");
        // What has not moved is pressed at any time.
        d.call(ringing());
        at(d, NOON + 5 * SEEN);
        tap(d, d.getLayout().headerIcon(1), NOON + 5 * SEEN + 1);
        check(d.nextFrame(NOON + 5 * SEEN + 2).getDayNight() != DayNightMode.Companion.getDEFAULT(), "the header has not moved");
    }

    private static void theGuardTimesEachPartItself() {
        PressGuard guard = new PressGuard(300);
        PressGuard.Region a = new PressGuard.Region("a", new Box(0, 0, 10, 10), "");
        PressGuard.Region b = new PressGuard.Region("b", new Box(20, 0, 10, 10), "");
        check(!guard.blocks(5, 5, 0), "nothing shown yet, nothing held");
        guard.show(List.of(a), 1_000);
        check(!guard.blocks(5, 5, 1_000), "the first of a session is not new");
        guard.show(List.of(a, b), 2_000);
        check(!guard.blocks(5, 5, 2_100) && guard.blocks(25, 5, 2_100), "the new one alone is held");
        guard.show(List.of(a, b), 2_200);
        check(guard.blocks(25, 5, 2_299) && !guard.blocks(25, 5, 2_300), "from when it came, not from the last frame");
        guard.show(List.of(new PressGuard.Region("a", new Box(0, 0, 10, 10), "changed"), b), 3_000);
        check(guard.blocks(5, 5, 3_001) && !guard.blocks(25, 5, 3_001), "and one that now holds something else");
        check(!guard.blocks(15, 5, 3_001), "between them nothing is held");
    }

    // --- relayout, a framed map and what is printed ----------------------------------------

    private static void aRelayoutKeepsThePanes() {
        Dashboard d = car(new PaneSettings());
        d.upcomingTurn(turn());
        Arrangement a = at(d, NOON);
        d.relayout(new DashboardLayout(74, 0, 726, 480, false));
        check(d.getLayout().getArrangement().equals(a) && d.getLayout().getWidth() == 726 && !d.getLayout().getMapOnLeft(),
            "a new content rectangle keeps the panes there were");
        check(at(d, NOON).equals(a), "and the next frame agrees");
        tap(d, d.getLayout().getMapExpand(), NOON + 1);
        check(at(d, NOON + 2).getExpanded() == null, "what the head unit moved takes no press at first either");
        tap(d, d.getLayout().getMapExpand(), NOON + 2 * SEEN);
        check(at(d, NOON + 2 * SEEN).getExpanded() == Pane.MAP, "and does soon after");
        d.relayout(new DashboardLayout(0, 0, 1920, 1080, true));
        check(at(d, NOON + 3 * SEEN).getExpanded() == Pane.MAP && d.getLayout().getMap().getWidth() == 1920 - 2 * 20, "an expanded pane stays so, at its new size");
    }

    private static void aFramedMapIsFramedAgain() {
        Dashboard d = car(settings(TileContent.FAVORITES, TileContent.NOTIFICATIONS, MapShare.HALF));
        d.upcomingTurn(turn());
        com.jw6ventures.headlink.Route route = new com.jw6ventures.headlink.Route(
            new double[] {30.27, 30.30, 30.40}, new double[] {-97.74, -97.60, -97.30}, 40_000, 2_000, new int[0], new int[0]);
        d.followedRoute(route);
        at(d, NOON);
        tap(d, d.getLayout().getRoutesButton(), NOON + SEEN);
        double framed = d.mapCamera(NOON + SEEN).getScale();
        tap(d, d.getLayout().getMapExpand(), NOON + 3 * SEEN);
        MapCamera wide = d.mapCamera(NOON + 3 * SEEN);
        check(d.routesOpen() && d.getLayout().getArrangement().getExpanded() == Pane.MAP, "Routes stays open on the whole map");
        check(wide.getScale() > framed, "and is framed to it: " + framed + " then " + wide.getScale());
    }

    private static void nothingPrintedCarriesWhatIsDrawn() {
        Dashboard d = car(settings(TileContent.DRIVE, TileContent.WEATHER, MapShare.HALF));
        d.call(active(CallSource.TELECOM));
        for (int i = 0; i < 100; i++) d.vehicle(moving(31_337), NOON + i * 1_000L);
        Dashboard.Snapshot s = d.nextFrame(NOON + 100_000);
        check(CALLER.equals(s.getCall().getCaller()) && s.getDrive() != null, "they are there to draw");
        String altitude = s.getDrive().getAltitude();
        for (String text : List.of(s.toString(), d.report(), d.getLayout().toString())) {
            for (String secret : List.of(CALLER, ALBUM, PLAYER, "First", "Place 1", altitude, s.getDrive().getDistance())) {
                check(!text.contains(secret), "nothing printed has \"" + secret + "\"");
            }
        }
        check(d.report().contains("dashboard_pane_tiles=drive,weather ") && d.report().contains("dashboard_pane_share=half "), "only which panes: " + paneLines(d.report()));
    }

    // --- helpers --------------------------------------------------------------------------

    private static DashboardLayout layout() { return new DashboardLayout(0, 0, 1920, 1080, true); }

    private static PaneSettings settings(TileContent left, TileContent right, MapShare share) {
        return new PaneSettings(left, right, share, true, true, true, true);
    }

    /** A dashboard as the service builds it: playing, with places, notifications and a position. */
    private static Dashboard car(PaneSettings panes) {
        DashboardChoices choices = new DashboardChoices(MarkerColour.BLUE, DayNightMode.Companion.getDEFAULT(), false, false, null, true, true,
            AlertLevel.Companion.getDEFAULT(), ClockFormat.Companion.getDEFAULT(), false, AdaptiveZoomSettings.Companion.getOFF(), false, new SpeedLimitSettings(), panes, PaneRules.PRESS_GUARD_MS);
        Dashboard d = new Dashboard(layout(), "t", ZoneId.of("UTC"), Wording.WORDS, SpeedUnit.MPH, MapOrientation.NORTH_UP, o -> kotlin.Unit.INSTANCE, choices);
        d.phone(new PhoneSnapshot(60, false, 3, "wifi", 30.27, -97.74, null, null, null, true));
        List<Favorite> places = new ArrayList<>();
        for (int i = 0; i < 5; i++) places.add(new Favorite("Place " + i, 30.2, -97.7));
        d.favorites(places);
        d.notifications(notifications(2));
        d.players(List.of(player("First"), player("Second"), player("Third"), player("Fourth")));
        play(d);
        return d;
    }

    private static Player player(String label) { return new Player("com.example." + label, label, false, true, 0); }

    private static void play(Dashboard d) {
        d.nowPlaying(true, "playing", PLAYER, "Song", "Artist", "art", 10_000L, 200_000L, NOON, ALBUM);
    }

    private static void stop(Dashboard d) { d.nowPlaying(true, "stopped", "", "", ""); }

    private static List<DashNotification> notifications(int count) {
        List<DashNotification> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(new DashNotification("key" + i, "Chat", "Sender " + i, "Text " + i, NOON - i * 1_000L, "com.example.chat"));
        }
        return list;
    }

    private static UpcomingTurn turn() { return new UpcomingTurn("Turn left", 400.0, 7, 0, "First Street", 12_000.0, 900); }

    private static PoiCardContent card() { return new PoiCardContent("fuel ahead", List.of(), PoiPrimary.GO, "ahead", "None in the next 50 mi"); }

    private static CallState ringing() { return new CallState(CallPhase.RINGING, CALLER, -1, false, CallSource.TELECOM); }

    private static CallState ended() { return new CallState(CallPhase.ENDED, CALLER, -1, false, CallSource.TELECOM); }

    private static CallState active(CallSource source) { return new CallState(CallPhase.ACTIVE, CALLER, NOON, false, source); }

    private static VehicleReading moving(int altitude) {
        return new VehicleReading(null, null, null, null, new Scaled(20.0, 1000.0, true, 20_000), null, altitude, null, null, null, null);
    }

    /** What is on the screen at [now], as the frame that starts then finds it. */
    private static Arrangement at(Dashboard d, long now) {
        d.mapCamera(now);
        return d.nextFrame(now).getLayout().getArrangement();
    }

    private static void tap(Dashboard d, Box box, long now) { tap(d, box.getCenterX(), box.getCenterY(), now); }

    private static void tap(Dashboard d, int x, int y, long now) {
        d.touch("down", x, y, now);
        d.touch("up", x, y, now);
    }

    private static void drag(Dashboard d, int x, int from, int to, long now) {
        d.touch("down", x, from, now);
        for (int i = 1; i <= 4; i++) d.touch("move", x, from + (to - from) * i / 4, now + i);
        d.touch("up", x, to, now + 5);
    }

    private static boolean inside(Box in, Box out) {
        return in.getX() >= out.getX() && in.getY() >= out.getY() && in.getRight() <= out.getRight() && in.getBottom() <= out.getBottom();
    }

    private static String paneLines(String report) {
        StringBuilder lines = new StringBuilder();
        for (String line : report.split("\n")) if (line.contains("dashboard_pane") || line.contains("dashboard_call_popups")) lines.append(line).append('\n');
        return lines.toString();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        passed++;
    }
}
