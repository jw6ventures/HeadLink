import com.jw6ventures.headlink.AheadSearch;
import com.jw6ventures.headlink.AlternativeMark;
import com.jw6ventures.headlink.Dashboard;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.DashboardWord;
import com.jw6ventures.headlink.DashboardWords;
import com.jw6ventures.headlink.DisplayChange;
import com.jw6ventures.headlink.Maneuvers;
import com.jw6ventures.headlink.ObfPoi;
import com.jw6ventures.headlink.OpenNow;
import com.jw6ventures.headlink.PoiCardContent;
import com.jw6ventures.headlink.PoiEntry;
import com.jw6ventures.headlink.PoiKind;
import com.jw6ventures.headlink.PoiPrimary;
import com.jw6ventures.headlink.PoiRules;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.TurnState;
import com.jw6ventures.headlink.UpcomingTurn;
import com.jw6ventures.headlink.WeatherAlert;
import com.jw6ventures.headlink.WeatherText;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The dashboard's wording: one entry for every key and no other, checked when the table is
 * built, and wording that decides nothing - a dashboard given other words for everything
 * behaves and is coloured as it was. Run from the repository's root.
 */
public final class DashboardWordsTest {
    private static final long NOON = 1_800_014_400_000L;
    private static final ZoneId UTC = ZoneId.of("UTC");

    /** Put before every entry, so no text on this dashboard is one the code could know. */
    private static final String MARK = "\u00a7";
    private static final DashboardWords MARKED = marked();

    private static int passed;

    private DashboardWordsTest() {
    }

    public static void main(String[] args) throws Exception {
        everyKeyHasOneEntryAndEveryEntryAKey();
        theAppReadsEachKeysOwnResource();
        aWrongTableIsRefusedWhenItIsBuilt();
        patternsTakeTheirPartsInAnyOrder();
        androidsEscapesAreRead();
        aTripIsWhatItsStateSays();
        whatIsPlayingIsNotReadFromItsText();
        theLastMediaButtonIsDrawnInTheTablesWords();
        aUnitChangedMidSessionKeepsTheTablesWords();
        routesToPickAreMarkedAsSuch();
        aClosedPlaceIsMarkedAsSuch();
        whatIsSpokenStaysAsItWas();
        System.out.println("jni-host-test: ok " + passed + " dashboard words checks");
    }

    // --- the table -------------------------------------------------------------------

    private static void everyKeyHasOneEntryAndEveryEntryAKey() {
        Set<String> keys = new HashSet<>();
        for (DashboardWord word : DashboardWord.values()) keys.add(Wording.resource(word));
        Set<String> entries = Wording.strings(Wording.FILE).keySet();
        Set<String> missing = new HashSet<>(keys);
        missing.removeAll(entries);
        check(missing.isEmpty(), "keys with no entry in " + Wording.FILE + ": " + missing);
        Set<String> unused = new HashSet<>(entries);
        unused.removeAll(keys);
        check(unused.isEmpty(), "entries of " + Wording.FILE + " no key uses: " + unused);
    }

    /** The compiler makes the app's mapping whole; that each key has its own entry is checked here. */
    private static void theAppReadsEachKeysOwnResource() throws Exception {
        String mapping = Files.readString(Path.of("app/src/main/kotlin/com/jw6ventures/headlink/DashboardResources.kt"));
        for (DashboardWord word : DashboardWord.values()) {
            check(mapping.contains("DashboardWord." + word + " -> R.string." + Wording.resource(word) + "\n"), word + " is read from its own entry");
        }
    }

    private static void aWrongTableIsRefusedWhenItIsBuilt() {
        check(refused(DashboardWord.CLOSE, null), "a missing entry");
        check(refused(DashboardWord.DISTANCE_MILES, "mi"), "a pattern without its placeholder");
        check(refused(DashboardWord.DISTANCE_MILES, "%1$s %2$s mi"), "one placeholder too many");
        check(refused(DashboardWord.DISTANCE_MILES, "%s mi"), "a placeholder with no position");
        check(refused(DashboardWord.DISTANCE_MILES, "%1$d mi"), "a placeholder of another kind");
        check(refused(DashboardWord.PERCENT, "%1$s%"), "a stray percent sign in a pattern");
        check(refused(DashboardWord.HEADING, "%1$s"), "a pattern missing one of two");
    }

    private static boolean refused(DashboardWord word, String text) {
        Map<String, String> strings = Wording.strings(Wording.FILE);
        strings.put(Wording.resource(word), text);
        try {
            Wording.table(strings);
            return false;
        } catch (IllegalArgumentException expected) {
            return expected.getMessage().contains(word.name());
        }
    }

    private static void patternsTakeTheirPartsInAnyOrder() {
        Map<String, String> strings = Wording.strings(Wording.FILE);
        strings.put(Wording.resource(DashboardWord.HEADING), "%2$s\u00b0 %1$s, 100%%");
        strings.put(Wording.resource(DashboardWord.CLOSE), "100% closed");
        DashboardWords words = Wording.table(strings);
        check("90\u00b0 E, 100%".equals(words.format(DashboardWord.HEADING, "E", 90)), "placed by position");
        check("100% closed".equals(words.get(DashboardWord.CLOSE)), "a plain entry is drawn as written");
        check("5% %1$s".equals(Wording.WORDS.format(DashboardWord.PERCENT, 5) + " %1$s"), "a percent sign after a figure");
        check("Queue on %1$s 50%".equals(Wording.WORDS.format(DashboardWord.OFFER_QUEUE, "%1$s 50%")), "a name is never read as a pattern");
    }

    private static void androidsEscapesAreRead() {
        check("Couldn't resume".equals(Wording.unescape("Couldn\\'t resume")), "an apostrophe");
        check("a b".equals(Wording.unescape("  a \n   b ")), "whitespace");
        check(" a  b ".equals(Wording.unescape("\" a  b \"")), "quoted whitespace");
        check("\u2212 \\ \"\n".equals(Wording.unescape("\\u2212 \\\\ \\\"\\n")), "a code point, a backslash, a quote and a new line");
    }

    // --- state is not read from the wording ------------------------------------------

    private static void aTripIsWhatItsStateSays() {
        for (DashboardWords words : List.of(Wording.WORDS, MARKED)) {
            Dashboard d = dashboard(words);
            Dashboard.Snapshot s = with(d, new UpcomingTurn(TurnState.ARRIVED, Maneuvers.DESTINATION, 0.0, 0));
            check(s.getTrip().getArrived() && !s.getTrip().getRerouting() && !s.getTurnCard().getRerouting()
                && s.getTurnCard().getManeuver() == Maneuvers.DESTINATION, "arrived");
            check(words.get(DashboardWord.TURN_ARRIVED).equals(s.getTurnCard().getLine()), "and says so in the table's words");

            s = with(d, new UpcomingTurn(TurnState.REROUTING));
            check(s.getTrip().getRerouting() && !s.getTrip().getArrived() && s.getTurnCard().getRerouting()
                && s.getTrip().getArrival() == null, "re-routing: no figures, the card in the warning colour");
            check(words.get(DashboardWord.TURN_REROUTING).equals(s.getTurnCard().getLine()), "and says so in the table's words");

            for (TurnState state : List.of(TurnState.FINDING, TurnState.NO_ROUTE, TurnState.NO_MAP, TurnState.TRACK_ONLY)) {
                s = with(d, new UpcomingTurn(state));
                check(s.getTrip().getSearching() && s.getTrip().getNoMap() == (state == TurnState.NO_MAP)
                    && s.getTrip().getTrackOnly() == (state == TurnState.TRACK_ONLY) && !s.getTurnCard().getRerouting(), state.toString());
            }
            s = with(d, new UpcomingTurn(TurnState.WAITING));
            check(s.getTurnCard() == null && s.getTrip() != null, "a route with no fix yet: no card");

            // An instruction or a street that reads like one of them is still a turn.
            for (String text : List.of("Rerouting\u2026", "You have arrived", "No map covers this place", "")) {
                s = with(d, new UpcomingTurn(text, 400.0));
                check(s.getTurnCard() != null && s.getTurnCard().getDistance() != null && !s.getTurnCard().getRerouting()
                    && !s.getTrip().getArrived() && !s.getTrip().getRerouting() && !s.getTrip().getSearching(), "guided by \"" + text + "\"");
            }
        }
    }

    private static void whatIsPlayingIsNotReadFromItsText() {
        for (DashboardWords words : List.of(Wording.WORDS, MARKED)) {
            Dashboard d = dashboard(words);
            check(d.nextFrame(NOON).getMediaIdle(), "nothing yet: idle");
            check(idle(d, true, "stopped", "") && words.get(DashboardWord.MEDIA_NONE).equals(d.nextFrame(NOON).getNowPlaying()), "no media: idle");
            check(idle(d, false, "stopped", "") && words.get(DashboardWord.MEDIA_NO_ACCESS).equals(d.nextFrame(NOON).getNowPlaying()), "no access: idle");
            check(!idle(d, true, "paused", "") && words.get(DashboardWord.MEDIA_PAUSED).equals(d.nextFrame(NOON).getNowPlaying()),
                "a session with no track: its state, and not idle");
            check(!idle(d, true, "playing", "no media") && "no media".equals(d.nextFrame(NOON).getNowPlaying()), "a track of that name is a track");
        }
    }

    private static boolean idle(Dashboard d, boolean access, String state, String title) {
        d.nowPlaying(access, state, "", title, "");
        return d.nextFrame(NOON).getMediaIdle();
    }

    /** Drawn on the artist's line when a track names none; the report keeps the button's own name. */
    private static void theLastMediaButtonIsDrawnInTheTablesWords() {
        Map<String, String> reversed = markedStrings();
        reversed.put(Wording.resource(DashboardWord.MEDIA_LAST_BUTTON), "%2$s \u00d7 %1$s");
        Dashboard english = dashboard(Wording.WORDS);
        Dashboard other = dashboard(Wording.table(reversed));
        for (Dashboard d : List.of(english, other)) {
            d.nowPlaying(true, "playing", "", "A track", "");
            Dashboard.Snapshot s = d.nextFrame(NOON);
            check(s.getArtist() == null && s.getTransport() == null, "no artist, and no button yet");
        }
        String[] buttons = {"play-pause", "play", "pause", "stop", "previous", "rewind", "fast-forward", "next", "next"};
        for (int i = 0; i < buttons.length; i++) {
            english.transport(buttons[i]);
            other.transport(buttons[i]);
            check((buttons[i] + " x" + (i + 1)).equals(english.nextFrame(NOON).getTransport()), "in English: " + buttons[i]);
            check(((i + 1) + " \u00d7 " + MARK + buttons[i]).equals(other.nextFrame(NOON).getTransport()), "in other words, the count first: " + buttons[i]);
        }
        check(english.report().contains("dashboard_last_transport=next\n") && english.report().equals(other.report()), "the report is the same");
    }

    /** The unit can change while the dashboard runs; the table it was built with does not. */
    private static void aUnitChangedMidSessionKeepsTheTablesWords() {
        Dashboard d = dashboard(MARKED);
        d.upcomingTurn(new UpcomingTurn("Turn left", 480.0));
        d.showPoiCard(new PoiCardContent("gas ahead", List.of(), PoiPrimary.GO, "ahead",
            unit -> AheadSearch.INSTANCE.noneLine(unit, 80_000, false, false, MARKED)), NOON);
        for (SpeedUnit unit : List.of(SpeedUnit.MPH, SpeedUnit.KMH)) {
            d.displayChanged(new DisplayChange(unit, null, null, null, null, null, null, null));
            Dashboard.Snapshot s = d.nextFrame(NOON);
            String distance = s.getTurnCard().getDistance();
            check(distance.startsWith(MARK) && distance.equals(unit.distance(480, MARKED)), "the turn: " + distance);
            String line = s.getPoiCard().getMessage();
            check(line.startsWith(MARK) && line.equals(AheadSearch.INSTANCE.noneLine(unit, 80_000, false, false, MARKED)), "the card on show: " + line);
        }
        check(!SpeedUnit.MPH.distance(480, MARKED).equals(SpeedUnit.KMH.distance(480, MARKED)), "in another unit each time");
    }

    private static void routesToPickAreMarkedAsSuch() {
        for (DashboardWords words : List.of(Wording.WORDS, MARKED)) {
            Dashboard d = dashboard(words);
            d.upcomingTurn(new UpcomingTurn("Turn left", 400.0));
            check(!d.nextFrame(NOON).getTrip().getRoutesToPick(), "Routes closed: nothing to pick");
            int x = d.getLayout().getRoutesButton().getCenterX();
            int y = d.getLayout().getRoutesButton().getCenterY();
            d.touch("down", x, y);
            d.touch("up", x, y);
            check(status(d, words, DashboardWord.ROUTES_FINDING) && !d.nextFrame(NOON).getTrip().getRoutesToPick(), "finding");
            d.alternatives(List.of(new AlternativeMark(7L, 30.30, -97.62, "+4 min")), false);
            check(status(d, words, DashboardWord.ROUTES_PICK) && d.nextFrame(NOON).getTrip().getRoutesToPick(), "one to pick: the accent");
            d.alternatives(List.of(), false);
            check(status(d, words, DashboardWord.ROUTES_NONE) && !d.nextFrame(NOON).getTrip().getRoutesToPick(), "none");
        }
    }

    private static boolean status(Dashboard d, DashboardWords words, DashboardWord word) {
        return words.get(word).equals(d.nextFrame(NOON).getTrip().getRoutesStatus());
    }

    private static void aClosedPlaceIsMarkedAsSuch() {
        for (DashboardWords words : List.of(Wording.WORDS, MARKED)) {
            Dashboard d = dashboard(words);
            for (String hours : new String[] {"24/7", "Mo-Su 00:00-00:01", null}) {
                ObfPoi poi = place(hours);
                d.showPoiCard(new PoiCardContent("gas", List.of(new PoiEntry(poi))), NOON);
                var row = d.nextFrame(NOON).getPoiCard().getRows().get(0);
                OpenNow open = PoiRules.INSTANCE.openNow(hours, NOON, UTC);
                check(row.getClosed() == (open == OpenNow.CLOSED), "closed only when it is: " + hours);
                check(open == null ? row.getOpen() == null : words.get(open.getWord()).equals(row.getOpen()), "and says so: " + hours);
            }
            check(PoiRules.INSTANCE.openNow("Mo-Su 00:00-00:01", NOON, UTC) == OpenNow.CLOSED, "shut at noon");
        }
    }

    private static void whatIsSpokenStaysAsItWas() {
        ObfPoi unnamed = place(null);
        check("Gas station".equals(PoiRules.INSTANCE.title(unnamed)) && "Gas station".equals(PoiRules.INSTANCE.kindWord(unnamed)),
            "a place with no name, for the search and the voice");
        check((MARK + "Gas station").equals(PoiRules.INSTANCE.drawnTitle(unnamed, MARKED)), "and as the card draws it");
        WeatherAlert alert = new WeatherAlert("a", null, null, null, 3, null);
        check("Weather alert. Weather alert".equals(WeatherText.INSTANCE.spoken(alert)), "an alert with no headline, spoken");
        check((MARK + "Weather alert").equals(WeatherText.INSTANCE.headline(alert, MARKED)), "and drawn");
    }

    // --- helpers ---------------------------------------------------------------------

    private static DashboardWords marked() {
        return Wording.table(markedStrings());
    }

    private static Map<String, String> markedStrings() {
        Map<String, String> strings = new LinkedHashMap<>();
        Wording.strings(Wording.FILE).forEach((name, text) -> strings.put(name, MARK + text));
        return strings;
    }

    private static Dashboard dashboard(DashboardWords words) {
        return new Dashboard(new DashboardLayout(0, 0, 1920, 1080, true), "t", UTC, words);
    }

    private static Dashboard.Snapshot with(Dashboard d, UpcomingTurn turn) {
        d.upcomingTurn(turn);
        return d.nextFrame(NOON);
    }

    private static ObfPoi place(String hours) {
        return new ObfPoi(1, 30, -97, "", null, "transportation", "fuel", PoiKind.GAS, null, hours, "a.obf");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        passed++;
    }
}
