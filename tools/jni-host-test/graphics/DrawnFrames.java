import android.graphics.Canvas;
import android.graphics.Paint;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.jw6ventures.headlink.AlternativeBubble;
import com.jw6ventures.headlink.Arrangement;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.CallPhase;
import com.jw6ventures.headlink.CallSource;
import com.jw6ventures.headlink.CallState;
import com.jw6ventures.headlink.DashNotification;
import com.jw6ventures.headlink.Dashboard;
import com.jw6ventures.headlink.DashboardDrawing;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.DashboardWord;
import com.jw6ventures.headlink.DrivePanel;
import com.jw6ventures.headlink.Favorite;
import com.jw6ventures.headlink.FlexRules;
import com.jw6ventures.headlink.Lane;
import com.jw6ventures.headlink.LaneDirection;
import com.jw6ventures.headlink.MediaProgress;
import com.jw6ventures.headlink.NotificationCardView;
import com.jw6ventures.headlink.OfferCard;
import com.jw6ventures.headlink.PhoneSnapshot;
import com.jw6ventures.headlink.Player;
import com.jw6ventures.headlink.PoiButtons;
import com.jw6ventures.headlink.PoiCardView;
import com.jw6ventures.headlink.PoiKind;
import com.jw6ventures.headlink.PoiRowView;
import com.jw6ventures.headlink.SpeedLimitSign;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.TripPanel;
import com.jw6ventures.headlink.TripStep;
import com.jw6ventures.headlink.TurnCard;
import com.jw6ventures.headlink.VoicePanelContent;
import com.jw6ventures.headlink.VoicePanelView;
import com.jw6ventures.headlink.VoicePinView;
import com.jw6ventures.headlink.VoiceRow;
import com.jw6ventures.headlink.WeatherAlertCard;
import com.jw6ventures.headlink.WeatherCode;
import com.jw6ventures.headlink.WeatherHeader;
import com.jw6ventures.headlink.WeatherHourCell;
import com.jw6ventures.headlink.WeatherPanel;
import com.jw6ventures.headlink.WeatherStrip;

/**
 * Frames of the dashboard for {@link DashboardTextTest}, drawn by the app's own drawing on the
 * recording canvas. Each {@link Content} puts something in every pane there can be, so between
 * them, whatever an arrangement shows, everything the dashboard can write is written.
 */
final class DrawnFrames {
    static final String TRAFFIC_CREDIT = "Traffic © HERE, TomTom";

    /** What the panes hold. */
    enum Content {
        /** Everything there is, with a long text wherever the phone or the map supplies it. */
        FULL,
        /** Nothing playing or saved, a call ringing, a route being looked for again. */
        QUIET,
        /** A route that has ended, an offer, and what a pane says when something is missing. */
        TROUBLE,
        /** What an ordinary drive shows. */
        ORDINARY,
    }

    private DrawnFrames() { }

    static Canvas draw(DashboardLayout layout, Content content) { return draw(layout, snapshot(layout, content)); }

    static Canvas draw(DashboardLayout layout, Dashboard.Snapshot snapshot) {
        Canvas canvas = new Canvas();
        DashboardDrawing.INSTANCE.draw(canvas, new Paint(), layout, snapshot, null);
        return canvas;
    }

    static Dashboard.Snapshot snapshot(DashboardLayout layout, Content content) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("layout", layout);
        values.put("mapStatus", content == Content.QUIET ? "loading the maps folder" : "ok");
        values.put("trafficAttributed", true);
        values.put("trafficCredit", TRAFFIC_CREDIT);
        values.put("keypadOpen", layout.getArrangement().getKeypad());
        switch (content) {
            case FULL -> full(layout, values);
            case QUIET -> quiet(layout, values);
            case TROUBLE -> trouble(layout, values);
            case ORDINARY -> ordinary(layout, values);
        }
        if (!layout.getArrangement().getVoicePanel()) values.remove("voicePanel");
        return with(new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS).nextFrame(0), values);
    }

    private static void full(DashboardLayout l, Map<String, Object> v) {
        header(v, true, "23:58", 359, 28.0, "LTE");
        v.put("dayNight", com.jw6ventures.headlink.DayNightMode.AUTO);
        playing(v, "The Longest Title of Any Track on the Phone", "An Orchestra with a Long Name", "Its Collected Recordings", "Podcast Player", 3727, 7327);
        v.put("trip", trip("12:58 PM", "1 h 25 min", "102 mi", steps(), "+12 min traffic", null, false));
        v.put("favorites", places());
        v.put("recentFavorite", true);
        v.put("notifications", notifications());
        v.put("notificationCard", card(FlexRules.INSTANCE.cardActions(true)));
        call(v, CallPhase.ACTIVE, true, FlexRules.INSTANCE.getCALL_ACTIONS(), "1:02:33", "muted");
        v.put("keypadEcho", "18005550123*42#");
        v.put("poiCard", new PoiCardView(rows(l.poiPlacesShown(3)), 0, word(DashboardWord.PLACE_REPLACE_STOP), null, -1, null));
        v.put("weatherView", weather(null, "Thunderstorms with hail", true, "old · 62 km away · Pflugerville · 4 h ago"));
        v.put("weatherAlert", new WeatherAlertCard("a", null, "Severe Thunderstorm Warning for the northern half of the county until the evening",
            "until 9:45 PM", "+2 more", "old · 62 km away · Pflugerville · 4 h ago", false));
        v.put("drive", new DrivePanel("1 h 25 min", "102.4 mi", "46 mph", "1,034 ft", "drive"));
        v.put("voicePanel", new VoicePanelView(new VoicePanelContent("Which charging station do you mean?", "Listening…", null, voiceRows(5), "Send", List.of()), -1, null));
        turn(l, v, "0.3 mi", "Northwest Loop 1604 Frontage Road", true, 75, SpeedUnit.MPH);
        bubbles(l, v);
    }

    private static void quiet(DashboardLayout l, Map<String, Object> v) {
        header(v, false, "10:42", 45, 31.0, "5G");
        idle(v, players(), false);
        v.put("resumePending", "player1");
        v.put("trip", trip(null, null, null, List.of(), null, null, true));
        v.put("notificationsPaused", true);
        v.put("notificationCard", card(FlexRules.INSTANCE.cardActions(false)));
        call(v, CallPhase.RINGING, false, FlexRules.INSTANCE.getRING_ACTIONS(), null, "incoming call");
        v.put("poiCard", new PoiCardView(rows(1), 0, word(DashboardWord.PLACE_GO), null, -1, null));
        v.put("weatherView", weather(new WeatherStrip(null, "Severe Thunderstorm Warning"), null, false, "Waco · just now"));
        v.put("weatherAlert", new WeatherAlertCard("a", null, "Flood Watch", null, null, "Waco · 40 min ago", false));
        v.put("drive", new DrivePanel("—", "—", "—", "—", "—"));
        v.put("voicePanel", new VoicePanelView(new VoicePanelContent("Message to Alexandra Example", "Sending…",
            "I am running about ten minutes late because of the traffic on the loop, so please start without me and keep me a seat", List.of(), "Send", List.of()), -1, null));
        turn(l, v, null, word(DashboardWord.TURN_REROUTING), false, 100, SpeedUnit.KMH);
    }

    private static void trouble(DashboardLayout l, Map<String, Object> v) {
        header(v, true, "9:07", 180, 0.0, "LTE");
        idle(v, List.of(), true);
        v.put("trip", ended());
        call(v, CallPhase.DIALING, false, FlexRules.INSTANCE.getHANG_UP_ONLY(), null, "calling");
        v.put("poiCard", new PoiCardView(List.of(), 0, "", null, -1, "None before your destination"));
        v.put("weatherView", new WeatherPanel("Breezy Weather version not supported (provider 12.x)", null, false, "", null, null, List.of(), null, null, false, false));
        v.put("weatherAlert", new WeatherAlertCard("a", null, "Tornado Emergency", "until 21:45", null, "Weather · at an unknown time", false));
        v.put("notificationCard", card(FlexRules.INSTANCE.cardActions(false)));
        v.put("voicePanel", new VoicePanelView(new VoicePanelContent("Sorry", null, "No contact by that name", List.of(), null, List.of()), -1, null));
        v.put("offer", new OfferCard(1, "Faster: −12 min", "Queue on Northwest Loop 1604 Frontage Road", null));
        turn(l, v, "1000 ft", "Main Street", true, 0, SpeedUnit.MPH);
    }

    private static void ordinary(DashboardLayout l, Map<String, Object> v) {
        header(v, false, "18:40", 270, 13.0, "wifi");
        playing(v, "A Song", "A Band", null, null, 67, 187);
        v.put("trip", trip("6:40 PM", "12 min", "4.3 mi", steps(), "+7 min traffic", null, false));
        v.put("favorites", places().subList(0, 2));
        v.put("notifications", notifications().subList(0, 1));
        v.put("notificationCard", card(FlexRules.INSTANCE.cardActions(true)));
        call(v, CallPhase.ACTIVE, false, FlexRules.INSTANCE.getCALL_ACTIONS(), "12:05", "call");
        v.put("poiCard", new PoiCardView(rows(Math.min(2, l.poiPlacesShown(3))), 1, word(DashboardWord.PLACE_GO), null, -1, null));
        v.put("weatherView", weather(null, "Partly cloudy", false, "Waco · 40 min ago"));
        v.put("weatherAlert", new WeatherAlertCard("a", null, "Severe Thunderstorm Warning", "until 21:45", "+1 more", "Waco · 40 min ago", false));
        v.put("drive", new DrivePanel("34 min", "12.4 mi", "41 mph", "512 ft", "drive"));
        v.put("voicePanel", new VoicePanelView(new VoicePanelContent("Coffee nearby", "Say a number", null, voiceRows(2), null, List.of()), 0, null));
        turn(l, v, "0.8 mi", "Main Street", false, 55, SpeedUnit.MPH);
        bubbles(l, v);
    }

    // --- parts ------------------------------------------------------------------------

    private static void header(Map<String, Object> v, boolean diagnostics, String clock, double bearing, double speed, String network) {
        v.put("diagnostics", diagnostics);
        v.put("clock", clock);
        v.put("bearing", bearing);
        v.put("speed", speed);
        v.put("phone", new PhoneSnapshot(100, false, 3, network.equals("wifi") ? "wifi" : "lte", null, null, null, null, null, false, List.of(2, -1), network));
        v.put("weatherHeader", new WeatherHeader(WeatherCode.RAIN, false, "104°", false, null, false));
        v.put("homeAssistant", new com.jw6ventures.headlink.HomeAssistantButton(false, com.jw6ventures.headlink.HomeAssistantState.IDLE));
        v.put("voiceButton", new com.jw6ventures.headlink.VoiceButton(false, false));
    }

    private static void playing(Map<String, Object> v, String title, String artist, String album, String player, int at, int of) {
        v.put("mediaIdle", false);
        v.put("title", title);
        v.put("artist", artist);
        v.put("album", album);
        v.put("playerApp", player);
        v.put("playing", true);
        v.put("mediaProgress", new MediaProgress(at, of));
        v.put("players", players());
        v.put("resumeFailed", "player0");
    }

    private static void idle(Map<String, Object> v, List<Player> players, boolean access) {
        v.put("mediaIdle", true);
        v.put("mediaAccess", access);
        v.put("players", players);
    }

    private static List<Player> players() {
        List<Player> all = new ArrayList<>();
        for (String name : List.of("Podcast Player Deluxe", "Radio", "Audiobook Library")) {
            all.add(new Player("player" + all.size(), name, true, true, 0));
        }
        return all;
    }

    private static List<TripStep> steps() {
        List<TripStep> steps = new ArrayList<>();
        for (int i = 0; i < 6; i++) steps.add(new TripStep(i % 2 == 0 ? 34 : 4, i % 2 == 0 ? 3 : 0, i % 2 == 0 ? "12.4 mi" : "0.8 mi", "At the roundabout take the third exit"));
        return steps;
    }

    private static TripPanel trip(String arrival, String remaining, String distance, List<TripStep> later, String traffic, String status, boolean rerouting) {
        return new TripPanel(arrival, remaining, distance, later, false, rerouting, false, false, false, false, true, true, false, traffic,
            status != null, false, status, false);
    }

    private static TripPanel ended() {
        return new TripPanel(null, null, null, List.of(), true, false, false, false, false, false, false, false, false, null, true, false,
            word(DashboardWord.ROUTES_PICK), true);
    }

    private static List<Favorite> places() {
        return List.of(new Favorite("The Office on Congress Avenue", 0, 0), new Favorite("Home", 0, 0), new Favorite("School", 0, 0), new Favorite("Gym", 0, 0));
    }

    private static List<DashNotification> notifications() {
        return List.of(new DashNotification("a", "Messages", "Alexandra Example", "Are you nearly there? We are about to start", 0, "p", null),
            new DashNotification("b", "Calendar", "Calendar", "Planning meeting", 0, "p", null), new DashNotification("c", "Mail", "Gary", "", 0, "p", null));
    }

    private static NotificationCardView card(List<String> actions) { return new NotificationCardView(notifications().get(0), actions, null); }

    private static void call(Map<String, Object> v, CallPhase phase, boolean muted, List<String> actions, String duration, String label) {
        v.put("call", new CallState(phase, "Alexandra Example-Hyphenated", -1, muted, CallSource.TELECOM));
        v.put("callActions", actions);
        v.put("callDuration", duration);
        v.put("flexLabel", label);
    }

    private static List<PoiRowView> rows(int count) {
        return List.of(new PoiRowView("Highway Travel Center and Grill", "Gas station · 1.2 mi", "Open now", PoiKind.GAS, false),
            new PoiRowView("Gas", "Gas station · 12.4 mi", null, PoiKind.GAS, false),
            new PoiRowView("Corner Fuel", "Gas station · 14 mi", "Closed now", PoiKind.GAS, true)).subList(0, count);
    }

    private static List<VoiceRow> voiceRows(int count) {
        return Collections.nCopies(count, new VoiceRow("Highway Travel Center and Grill", "Gas station · 1.2 mi · Northwest Loop 1604"));
    }

    private static WeatherPanel weather(WeatherStrip strip, String text, boolean rain, String place) { return weather(strip, text, rain, place, true); }

    static WeatherPanel weather(WeatherStrip strip, String text, boolean rain, String place, boolean known) {
        List<WeatherHourCell> hours = new ArrayList<>();
        if (known) for (String hour : List.of("10 AM", "11 AM", "12 PM", "1 PM")) hours.add(new WeatherHourCell(hour, WeatherCode.RAIN, false, "104°", rain ? "100%" : null));
        return new WeatherPanel(null, WeatherCode.RAIN, false, "104°F", text, "Feels 109° · H 105° L 78°", hours, strip, place, false, false);
    }

    private static void turn(DashboardLayout l, Map<String, Object> v, String distance, String line, boolean lanes, int limit, SpeedUnit unit) {
        List<Lane> row = lanes && l.getLaneRow() ? List.of(new Lane(List.of(LaneDirection.LEFT), LaneDirection.LEFT), new Lane(List.of(LaneDirection.STRAIGHT), null)) : null;
        v.put("turnCard", new TurnCard(34, 3, distance, line, row, distance == null));
        boolean offer = v.containsKey("offer");
        int top = l.poiButtonsTop(true, offer);
        v.put("poiButtons", new PoiButtons(EnumSet.of(PoiKind.GAS), null, top));
        if (limit > 0) v.put("speedLimit", SpeedLimitSign.Companion.of(l, limit, unit, top, Wording.WORDS));
    }

    private static void bubbles(DashboardLayout l, Map<String, Object> v) {
        Box view = l.getRoutesView();
        v.put("alternativeBubbles", List.of(new AlternativeBubble(1, l.alternativeBubble(view.getCenterX(), view.getCenterY()), "+12 min", false)));
        Box pin = l.voicePin(view.getCenterX(), view.getCenterY() + l.getBubbleSize());
        v.put("voicePins", List.of(new VoicePinView(0, pin, "5", false)));
    }

    static String word(DashboardWord word) { return Wording.WORDS.get(word); }

    /** {@code snapshot} with these of its values changed, by name: Kotlin's copy() with named arguments, which Java has not. */
    static Dashboard.Snapshot with(Dashboard.Snapshot snapshot, Map<String, Object> values) {
        try {
            List<Field> fields = Arrays.stream(Dashboard.Snapshot.class.getDeclaredFields()).filter(f -> !Modifier.isStatic(f.getModifiers())).toList();
            Constructor<?> all = Arrays.stream(Dashboard.Snapshot.class.getConstructors()).filter(c -> c.getParameterCount() == fields.size()).findFirst().orElseThrow();
            Object[] arguments = new Object[fields.size()];
            Map<String, Object> left = new LinkedHashMap<>(values);
            for (int i = 0; i < arguments.length; i++) {
                Field field = fields.get(i);
                field.setAccessible(true);
                arguments[i] = left.containsKey(field.getName()) ? left.remove(field.getName()) : field.get(snapshot);
            }
            if (!left.isEmpty()) throw new AssertionError("no such snapshot values: " + left.keySet());
            return (Dashboard.Snapshot) all.newInstance(arguments);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
