// Where the dashboard's panes go, on a desktop JVM: every arrangement PaneRules can decide on, at
// every display the project renders, on both sides. Nothing overlaps, nothing is cut off, no pane
// is left empty and no target is smaller than it is at half share (docs/dashboard.md, "Panes").
// Text widths are not measured here: the frames in the lab are the check of the drawing.
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.jw6ventures.headlink.Arrangement;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.FlexRules;
import com.jw6ventures.headlink.FlexSource;
import com.jw6ventures.headlink.MapShare;
import com.jw6ventures.headlink.MediaForm;
import com.jw6ventures.headlink.OfferLayout;
import com.jw6ventures.headlink.Pane;
import com.jw6ventures.headlink.PaneRules;
import com.jw6ventures.headlink.PaneSettings;
import com.jw6ventures.headlink.PaneState;
import com.jw6ventures.headlink.PoiRules;
import com.jw6ventures.headlink.SpeedLimitSign;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.TileContent;
import com.jw6ventures.headlink.TileView;

public final class PaneLayoutTest {
    private static int passed;

    /** Ford's 726x480 inside its 800x480 frame, and the two others the project renders. */
    private static final int[][] SIZES = {{74, 0, 726, 480}, {0, 0, 800, 480}, {0, 0, 1920, 1080}};

    private static final TileView[] CARDS = {
        null, TileView.CALL_CARD, TileView.POI_CARD, TileView.WEATHER_CARD, TileView.ALERT_CARD,
        TileView.NOTIFICATION_CARD};

    public static void main(String[] args) {
        Set<Arrangement> all = arrangements();
        check(all.size() > 100, "the sweep reaches the arrangements there are: " + all.size());
        for (int[] size : SIZES) {
            for (boolean left : new boolean[] {true, false}) {
                DashboardLayout today = new DashboardLayout(size[0], size[1], size[2], size[3], left);
                for (Arrangement arrangement : all) {
                    DashboardLayout l = today.arranged(arrangement);
                    String at = size[2] + "x" + size[3] + (left ? "L " : "R ") + arrangement + ": ";
                    thePanesFillTheScreen(l, at);
                    everyTargetIsInItsPaneAndApart(l, at);
                    noTargetIsSmallerThanAtHalf(l, today, at);
                    theMapsOwnControlsAreApart(l, at);
                }
            }
        }
        theSharesAreTheSharesOfTheWidth();
        theDefaultArrangementIsTheOneThereWas();
        System.out.println("jni-host-test: ok " + passed + " pane layout checks over " + all.size() + " arrangements");
    }

    /** Every arrangement the rules give for any settings and any state. */
    private static Set<Arrangement> arrangements() {
        Set<Arrangement> all = new LinkedHashSet<>();
        Pane[] expansions = {null, Pane.MAP, Pane.MEDIA, Pane.TRIP};
        for (TileContent left : TileContent.values()) {
            for (TileContent right : TileContent.values()) {
                for (MapShare share : MapShare.values()) {
                    PaneSettings settings = new PaneSettings(left, right, share, true, true, true, true);
                    for (int bits = 0; bits < 16; bits++) {
                        for (TileView card : CARDS) {
                            for (Pane expanded : expansions) {
                                for (int popup = 0; popup < 4; popup++) {
                                    all.add(PaneRules.arrange(new PaneState(settings, (bits & 1) != 0, (bits & 2) != 0,
                                        (bits & 4) != 0, (bits & 8) != 0, card, expanded, popup == 1, popup == 2, popup == 3)));
                                }
                            }
                        }
                    }
                }
            }
        }
        return all;
    }

    private static void thePanesFillTheScreen(DashboardLayout l, String at) {
        int m = l.getMargin();
        int top = l.getY() + l.getHeader() + m;
        int bottom = l.getY() + l.getHeight() - m;
        int right = l.getX() + l.getWidth() - m;
        Box map = l.getMap();
        check(map.getY() == top && map.getBottom() == bottom, at + "the map is the height there is");
        List<Box> panes = panes(l);
        if (l.getArrangement().getExpanded() == Pane.MAP) {
            check(panes.isEmpty() && map.getX() == l.getX() + m && map.getRight() == right, at + "the map alone has all the width");
            return;
        }
        Box side = l.getKeypad();
        check(side.getY() == top && side.getBottom() == bottom, at + "the side is the height there is");
        Box first = l.getMapOnLeft() ? map : side;
        Box second = l.getMapOnLeft() ? side : map;
        check(first.getX() == l.getX() + m && first.getRight() + m == second.getX() && second.getRight() == right,
            at + "map and side meet the margins and each other's");
        check(!panes.isEmpty(), at + "something is on the side");
        // Apart, inside, and with nothing but margins between them: no pane-sized hole is left.
        long area = 0;
        for (Box pane : panes) {
            check(inside(pane, side) && pane.getWidth() > 0 && pane.getHeight() > 0, at + "a pane is in the side: " + pane);
            area += (long) pane.getWidth() * pane.getHeight();
        }
        apart(panes, at + "the panes");
        long gaps = (long) (panes.size() - 1) * m * Math.max(side.getWidth(), side.getHeight());
        check(area + gaps >= (long) side.getWidth() * side.getHeight(), at + "no part of the side is empty: " + panes);
    }

    private static List<Box> panes(DashboardLayout l) {
        List<Box> panes = new ArrayList<>();
        if (l.getArrangement().getMedia() != MediaForm.HIDDEN) panes.add(l.getMedia());
        for (int i = 0; i < DashboardLayout.TILES; i++) {
            if (l.getArrangement().getTiles().get(i) != null) panes.add(l.getTiles().get(i));
        }
        return panes;
    }

    /** What can be pressed in one pane, by name, with the pane they must all be inside. */
    private record Targets(Box pane, Map<String, Box> boxes) { }

    private static Targets mediaPlaying(DashboardLayout l) {
        Map<String, Box> boxes = new LinkedHashMap<>();
        for (int i = 0; i < 3; i++) boxes.put("transport" + i, l.mediaButton(i));
        if (l.getArrangement().getMedia() == MediaForm.EXPANDED) boxes.put("players", l.playersList(false));
        return new Targets(l.getMedia(), boxes);
    }

    private static Targets mediaIdle(DashboardLayout l) {
        Map<String, Box> boxes = new LinkedHashMap<>();
        switch (l.getArrangement().getMedia()) {
            case STRIP -> boxes.put("resume", l.getStripResume());
            case EXPANDED -> boxes.put("list", l.playersList(true));
            default -> {
                for (int i = 0; i < l.getPlayerRows(); i++) boxes.put("player" + i, l.playerRow(i, true));
            }
        }
        return new Targets(l.getMedia(), boxes);
    }

    private static List<Targets> tile(DashboardLayout l, TileView view, Box tile) {
        List<Targets> all = new ArrayList<>();
        Map<String, Box> boxes = new LinkedHashMap<>();
        switch (view) {
            case FAVORITES -> {
                for (int i = 0; i * l.getFavoriteRowHeight() < l.getFavoritesList().getHeight() - l.getFavoriteRowHeight() / 2; i++) {
                    boxes.put("favourite", l.favoriteRow(i, 0));
                }
            }
            case TRIP -> {
                boxes.put("end", l.getEndRoute());
                boxes.put("routes", l.getRoutesButton());
                boxes.put("voice", l.getVoiceToggle());
            }
            case NOTIFICATIONS -> boxes.put("notification", l.notificationRow(0, 0));
            case CALL_CARD -> {
                for (List<String> actions : List.of(FlexRules.INSTANCE.getRING_ACTIONS(), FlexRules.INSTANCE.getCALL_ACTIONS(),
                        FlexRules.INSTANCE.getHANG_UP_ONLY())) {
                    Map<String, Box> call = new LinkedHashMap<>();
                    for (int i = 0; i < actions.size(); i++) call.put("call" + actions.size() + actions.get(i), l.callActionBox(actions, i));
                    all.add(new Targets(tile, call));
                }
            }
            case POI_CARD -> {
                boxes.put("poi-go", l.poiCardButton(0));
                boxes.put("poi-close", l.poiCardButton(1));
                boxes.put("poi-row", l.poiCardRow(0, 3));
            }
            case NOTIFICATION_CARD -> {
                Box text = l.getNotificationCardText();
                check(inside(text, tile) && text.getWidth() > 0, "a notification's words are in its tile");
                // The name, and at least two lines under it, at the sizes DashboardDrawing uses.
                check(text.getHeight() >= l.getNotificationTextHeight() * (0.25f + 2 * 0.18f * 1.2f), "and have three lines: " + text);
                for (int count = 2; count <= 3; count++) {
                    Map<String, Box> card = new LinkedHashMap<>();
                    for (int i = 0; i < count; i++) card.put("notification-card" + count + i, l.callRowButton(i, count));
                    card.put("words", text);
                    all.add(new Targets(tile, card));
                }
            }
            default -> { }
        }
        all.add(new Targets(tile, boxes));
        return all;
    }

    /** Every pressable thing there is with nothing over the panes, or on the pop-up that is. */
    private static List<Targets> targets(DashboardLayout l) {
        List<Targets> all = new ArrayList<>();
        Arrangement a = l.getArrangement();
        if (a.getExpanded() == Pane.MAP) return all;
        if (a.getPopup()) {
            all.addAll(popup(l));
            return all;
        }
        if (a.getMedia() != MediaForm.HIDDEN) {
            if (a.getMedia() != MediaForm.STRIP) all.add(mediaPlaying(l));
            all.add(mediaIdle(l));
        }
        for (int i = 0; i < DashboardLayout.TILES; i++) {
            TileView view = a.getTiles().get(i);
            if (view != null) all.addAll(tile(l, view, l.getTiles().get(i)));
        }
        return all;
    }

    private static List<Targets> popup(DashboardLayout l) {
        List<Targets> all = new ArrayList<>();
        Map<String, Box> keys = new LinkedHashMap<>();
        for (int i = 0; i < 12; i++) keys.put("key" + i, l.keypadKey(i));
        keys.put("key-close", l.getKeypadClose());
        all.add(new Targets(l.getKeypad(), keys));
        Map<String, Box> voice = new LinkedHashMap<>();
        for (int i = 0; i < 3; i++) voice.put("voice-row" + i, l.voicePanelRow(i, 3));
        for (int i = 0; i < 2; i++) voice.put("voice-button" + i, l.voicePanelButton(i));
        all.add(new Targets(l.getVoicePanel(), voice));
        for (int count = 1; count <= 3; count++) {
            Map<String, Box> call = new LinkedHashMap<>();
            for (int i = 0; i < count; i++) call.put("popup" + count + i, l.getCallPopup().button(i, count));
            call.put("minimise", l.getCallPopup().getMinimise());
            all.add(new Targets(l.getCallPopup().getBox(), call));
        }
        return all;
    }

    private static void everyTargetIsInItsPaneAndApart(DashboardLayout l, String at) {
        for (Targets targets : targets(l)) {
            for (Map.Entry<String, Box> target : targets.boxes().entrySet()) {
                check(inside(target.getValue(), targets.pane()), at + target.getKey() + " is in its pane: " + target.getValue() + " in " + targets.pane());
            }
            apart(new ArrayList<>(targets.boxes().values()), at + "the targets " + targets.boxes().keySet());
        }
        if (l.getArrangement().getPopup()) return;
        // The expand buttons are over no other button of their pane. They may reach the margin above it.
        for (boolean idle : new boolean[] {true, false}) {
            Box expand = l.mediaExpand(idle);
            if (expand == null) continue;
            for (Box target : (idle ? mediaIdle(l) : mediaPlaying(l)).boxes().values()) {
                check(!expand.overlaps(target), at + "media's expand button is clear of its other targets");
            }
            check(expand.getX() >= l.getMedia().getX() && expand.getRight() <= l.getMedia().getRight()
                && expand.getY() >= l.getMedia().getY() - l.getMargin() && expand.getBottom() <= l.getMedia().getBottom(), at + "and on its pane");
            atLeast(expand, l.getBubbleSize(), l.getBubbleSize(), at + "media's expand button, idle " + idle);
        }
        boolean trip = l.getArrangement().shows(TileView.TRIP);
        if (trip || l.getArrangement().shows(TileView.FAVORITES)) {
            Box expand = l.tripExpand(trip);
            for (Box target : tile(l, trip ? TileView.TRIP : TileView.FAVORITES, l.getFavoritesTile()).get(0).boxes().values()) {
                check(!expand.overlaps(target), at + "the tile's expand button is clear of its other targets");
            }
            for (Box pane : panes(l)) {
                check(pane.equals(l.getFavoritesTile()) || !expand.overlaps(pane), at + "and of the other panes");
            }
            atLeast(expand, l.getBubbleSize(), l.getBubbleSize(), at + "the tile's expand button");
        }
        textFits(l, at);
    }

    /** What is only drawn also stays in its pane and off the buttons. */
    private static void textFits(DashboardLayout l, String at) {
        MediaForm form = l.getArrangement().getMedia();
        if (form != MediaForm.HIDDEN && form != MediaForm.STRIP) {
            check(inside(l.getMediaText(), l.getMedia()) && l.getMediaText().getWidth() > 0, at + "the title is in the pane");
            check(l.getMediaText().getBottom() <= l.mediaButton(0).getY(), at + "and above the buttons");
            check(!l.getMediaText().overlaps(l.getAlbumArt()) && inside(l.getAlbumArt(), l.getMedia()), at + "beside or under the art");
            check(l.getMediaProgress().getHeight() == 0 || l.getMediaProgress().getBottom() <= l.mediaButton(0).getY(), at + "the bar too");
        }
        if (l.getArrangement().shows(TileView.TRIP)) {
            check(inside(l.getTripSummary(), l.getFavoritesTile()) && l.getTripSummary().getBottom() <= l.getEndRoute().getY(),
                at + "the summary is above End route");
            for (int i = 0; i < l.getTripLaterCount(); i++) {
                check(inside(l.tripLater(i), l.getFavoritesTile()) && l.tripLater(i).getBottom() <= l.getEndRoute().getY()
                    && !l.tripLater(i).overlaps(l.getTripSummary()), at + "later maneuver " + i + " is between them");
            }
        }
    }

    /**
     * Each target against the same one today: the arrangement there was before any could move.
     * The strip's Resume is the one exception, one header tall by the setting's own definition,
     * and a player's row spans its pane, however wide that is.
     */
    private static void noTargetIsSmallerThanAtHalf(DashboardLayout l, DashboardLayout today, String at) {
        Map<String, Box> was = new LinkedHashMap<>();
        was.putAll(mediaPlaying(today).boxes());
        was.putAll(mediaIdle(today).boxes());
        for (Targets t : popup(today)) was.putAll(t.boxes());
        for (TileView view : TileView.values()) {
            boolean card = view.getCard() != null;
            TileView left = view == TileView.TRIP ? TileView.TRIP : TileView.FAVORITES;
            TileView right = card || view == TileView.NOTIFICATIONS ? view : TileView.NOTIFICATIONS;
            DashboardLayout t = today.arranged(new Arrangement(MapShare.HALF, MediaForm.FULL, List.of(left, right), null, false, false, false));
            int index = view == left ? 0 : 1;
            for (Targets targets : tile(t, view, t.getTiles().get(index))) was.putAll(targets.boxes());
        }
        for (Targets targets : targets(l)) {
            for (Map.Entry<String, Box> target : targets.boxes().entrySet()) {
                String name = target.getKey();
                // A list with more rows than today's: each is held to the first one's size.
                Box before = was.get(name.startsWith("player") && !was.containsKey(name) ? "player0" : name);
                if (before == null) continue;
                // A player's row is the width of its pane, which is less where the map has two thirds.
                int width = name.startsWith("player") ? Math.min(before.getWidth(), targets.pane().getWidth() - 2 * l.getMargin()) : before.getWidth();
                atLeast(target.getValue(), width, before.getHeight(), at + name);
            }
        }
        check(l.mapBubble(0).getWidth() == today.mapBubble(0).getWidth(), at + "the map's bubbles keep their size");
        for (int i = 0; i < 2; i++) {
            atLeast(l.offerButton(i), today.offerButton(i).getWidth(), today.offerButton(i).getHeight(), at + "offer " + i);
        }
        if (l.getArrangement().shows(TileView.FAVORITES)) {
            check(l.favoritesMaxScroll(9) == Math.max(0, 9 * l.getFavoriteRowHeight() - l.getFavoritesList().getHeight()), at + "the favourites scroll");
        }
    }

    /** A pixel is allowed for a width or a height that does not divide evenly. */
    private static void atLeast(Box box, int width, int height, String what) {
        check(box.getWidth() >= width - 1 && box.getHeight() >= height - 1, what + " is at least " + width + "x" + height + ": " + box);
    }

    private static void theMapsOwnControlsAreApart(DashboardLayout base, String at) {
        for (OfferLayout offerLayout : OfferLayout.values()) {
            DashboardLayout bare = new DashboardLayout(base.getX(), base.getY(), base.getWidth(), base.getHeight(), base.getMapOnLeft(),
                offerLayout, base.getArrangement());
            theMapsOwnControlsAreApart(bare, offerLayout, at);
            DashboardLayout laned = bare.withLaneRow(true);
            theMapsOwnControlsAreApart(laned, offerLayout, at + "lanes, ");
            theLaneRowOnlyAddsItself(bare, laned, at + offerLayout + ": ");
            theLanesAreInTheirPart(laned, at + offerLayout + ": ");
        }
    }

    private static void theMapsOwnControlsAreApart(DashboardLayout l, OfferLayout offerLayout, String at) {
        Box map = l.getMap();
        for (int cards = 0; cards < 3; cards++) {
            // Where there is no room for a lane row under an offer, the dashboard draws none.
            if (cards == 2 && l.getLaneRow() && !l.laneRowFits(1, true)) continue;
            int top = l.poiButtonsTop(cards >= 1, cards == 2);
            String with = at + (cards == 0 ? "no card" : cards == 1 ? "a turn card" : "an offer " + offerLayout);
            List<Box> controls = new ArrayList<>(l.mapControls(top));
            // The last is the whole line the ODbL credit is on; the credit is at its right.
            controls.set(controls.size() - 1, openStreetMapCredit(l));
            if (cards == 1) controls.add(l.getTurnCard());
            if (cards == 2) controls.add(l.getOfferCard());
            for (Box control : controls) check(inside(control, map), with + ": a map control is on the map: " + control + " in " + map);
            apart(controls, with + ": the map's controls");
            if (cards == 2) theOfferFits(l, with);
            if (cards < 2) theBadgeIsClear(l, controls, top, with);
        }
    }

    /**
     * A lane row makes the card its own height taller, moves what is placed from the card's
     * bottom down by as much, and leaves what the card said, and Take and Keep's sizes, alone.
     */
    private static void theLaneRowOnlyAddsItself(DashboardLayout bare, DashboardLayout laned, String at) {
        int row = laned.getTurnCard().getHeight() - bare.getTurnCard().getHeight();
        check(row > 0 && laned.withLaneRow(false).getTurnCard().equals(bare.getTurnCard()), at + "a taller card, and back: " + row);
        check(bare.getTurnWords().equals(bare.getTurnCard()), at + "without a row the words have the whole card");
        check(laned.getTurnWords().equals(bare.getTurnCard()) && laned.getTurnIcon().equals(bare.getTurnIcon())
            && laned.getOfferTurnWords().equals(bare.getOfferTurn()) && laned.getOfferTurnIcon().equals(bare.getOfferTurnIcon()),
            at + "the icon, the distance and the street stay");
        check(laned.getMarkerBelow() - bare.getMarkerBelow() == (laned.getTurnCard().getBottom() - laned.getMap().getY()) / 2
            - (bare.getTurnCard().getBottom() - bare.getMap().getY()) / 2, at + "the marker follows");
        check(laned.poiButtonsTop(true, false) - bare.poiButtonsTop(true, false) == row
            && laned.poiButtonsTop(true, true) - bare.poiButtonsTop(true, true) == row
            && laned.poiButtonsTop(false, false) == bare.poiButtonsTop(false, false), at + "so do the place buttons");
        check(laned.getRoutesView().getY() - bare.getRoutesView().getY() == row
            && laned.getOfferView().getY() - bare.getOfferView().getY() == row, at + "and the framed map");
        for (int i = 0; i < 2; i++) {
            Box now = laned.offerButton(i), was = bare.offerButton(i);
            check(now.getWidth() == was.getWidth() && now.getHeight() == was.getHeight(), at + "offer button " + i + " keeps its size: " + now);
        }
    }

    /** Every number of lanes that fits is inside the row, in order and wide enough; too many do not fit. */
    private static void theLanesAreInTheirPart(DashboardLayout l, String at) {
        for (boolean offer : new boolean[] {false, true}) {
            Box part = offer ? l.getOfferTurn() : l.getTurnCard();
            Box words = offer ? l.getOfferTurnWords() : l.getTurnWords();
            int row = part.getHeight() - words.getHeight();
            check(!l.laneRowFits(0, offer) && !l.laneRowFits(200, offer), at + "no lanes, or far too many: no row");
            boolean room = !offer || l.getHeight() < 1080 || l.getArrangement().getShare() != MapShare.THIRD
                || l.getArrangement().getExpanded() == Pane.MAP;
            check(l.laneRowFits(offer ? 2 : 6, offer) == room, at + (offer ? "two lanes fit beside an offer: " + room : "six lanes fit the card"));
            for (int count = 1; l.laneRowFits(count, offer); count++) {
                List<Box> cells = new ArrayList<>();
                for (int i = 0; i < count; i++) cells.add(l.laneCell(i, count, offer));
                for (Box cell : cells) {
                    check(inside(cell, part) && cell.getY() >= words.getBottom(), at + "a lane is under the words: " + cell + " in " + part);
                    check(cell.getWidth() >= row * DashboardLayout.LANE_MIN_WIDTH_PERCENT / 100, at + "no lane is too narrow: " + cell);
                    if (offer) check(!cell.overlaps(l.offerButton(0)) && !cell.overlaps(l.getOfferText()), at + "clear of the offer: " + cell);
                }
                for (int i = 1; i < count; i++) check(cells.get(i).getX() == cells.get(i - 1).getRight(), at + "left to right");
            }
        }
    }

    /** "© OpenStreetMap contributors (ODbL)", right-aligned, at the half em a character the frames measure. */
    private static Box openStreetMapCredit(DashboardLayout l) {
        int width = l.getAttributionTextSize() * 34 / 2;
        int padding = l.getAttributionTextSize() * 3 / 10;
        int left = l.getMap().getRight() - l.getMargin() - width - padding;
        return new Box(left, l.getAttributionTop(), width + 2 * padding, l.getMap().getBottom() - l.getAttributionTop());
    }

    private static void theOfferFits(DashboardLayout l, String with) {
        List<Box> parts = List.of(l.offerButton(0), l.offerButton(1), l.getOfferText(), l.getOfferTurnIcon());
        for (Box part : parts) check(inside(part, l.getOfferCard()) && part.getWidth() > 0 && part.getHeight() > 0, with + ": part of the card: " + part);
        apart(parts, with + ": the card's parts");
        check(l.getOfferView().getHeight() > l.getBubbleSize(), with + ": some map is left to show the routes in");
    }

    private static void theBadgeIsClear(DashboardLayout l, List<Box> controls, int top, String with) {
        for (SpeedUnit unit : SpeedUnit.values()) {
            Box badge = SpeedLimitSign.Companion.of(l, 65, unit, top).getBox();
            check(inside(badge, l.getMap()), with + ": the limit is on the map");
            for (Box control : controls) check(!badge.overlaps(control), with + ": and clear of the controls: " + badge + " " + control);
        }
    }

    private static void theSharesAreTheSharesOfTheWidth() {
        for (int[] size : SIZES) {
            int[] widths = new int[3];
            for (MapShare share : MapShare.values()) {
                DashboardLayout l = new DashboardLayout(size[0], size[1], size[2], size[3], true).arranged(
                    new Arrangement(share, MediaForm.FULL, java.util.Arrays.asList(TileView.FAVORITES, null), null, false, false, false));
                widths[share.ordinal()] = l.getMap().getWidth();
                int available = size[2] - 3 * l.getMargin();
                int wanted = available * new int[] {2, 3, 4}[share.ordinal()] / 6;
                check(Math.abs(l.getMap().getWidth() - wanted) <= 1, share + " of " + available + " is " + l.getMap().getWidth());
            }
            check(widths[0] < widths[1] && widths[1] < widths[2], "each step is wider than the last");
        }
        check(MapShare.THIRD.next() == MapShare.HALF && MapShare.HALF.next() == MapShare.TWO_THIRDS
            && MapShare.TWO_THIRDS.next() == MapShare.TWO_THIRDS, "a step more, and none beyond two thirds");
    }

    /** The numbers in docs/dashboard.md's size table before there was a choice, at 1080p and Ford's 726x480. */
    private static void theDefaultArrangementIsTheOneThereWas() {
        DashboardLayout big = new DashboardLayout(0, 0, 1920, 1080, true);
        check(big.getArrangement().getMedia() == MediaForm.FULL && big.getArrangement().getShare() == MapShare.HALF, "half, whole panes");
        check(big.getMap().getWidth() == 930 && big.getMap().getHeight() == 920, "the map at 1080p: " + big.getMap());
        check(big.getMedia().getHeight() == big.getTiles().get(0).getHeight(), "two rows of the same height");
        check(big.getFlexTile().equals(big.getTiles().get(1)), "cards take the right tile");
        check(FlexSource.CALL == TileView.CALL_CARD.getCard(), "a card is what takes it");
        check(PoiRules.INSTANCE.getORDER().size() == 3, "three POI buttons");
    }

    // --- helpers ----------------------------------------------------------------------

    private static boolean inside(Box in, Box out) {
        return in.getX() >= out.getX() && in.getY() >= out.getY() && in.getRight() <= out.getRight() && in.getBottom() <= out.getBottom();
    }

    private static void apart(List<Box> boxes, String what) {
        for (int i = 0; i < boxes.size(); i++) {
            for (int j = i + 1; j < boxes.size(); j++) {
                check(!boxes.get(i).overlaps(boxes.get(j)), what + " do not overlap: " + boxes.get(i) + " and " + boxes.get(j));
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        passed++;
    }
}
