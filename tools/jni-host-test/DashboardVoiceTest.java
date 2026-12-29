// The voice assistant on the dashboard, on a desktop JVM: the mic bubble at the top of the
// bottom-left stack, inside the map pane and clear of every other control at Ford's 726x480,
// 800x480 and 1080p; no bubble and no press while Voice input is off, and one press handed
// out once while it is on, never a pan; the conversation panel over the media half taking its
// own taps (a row, the primary button, Cancel) and nothing reaching the media pane under it;
// and a numbered pin drawn on the map where its place is, the map framed on it, a tap on it
// handed out as its row without panning the map, and gone with the panel. The microphone,
// the speech and the actions need a phone.
import java.time.ZoneId;
import java.util.List;
import com.jw6ventures.headlink.AdaptiveZoomSettings;
import com.jw6ventures.headlink.AlertLevel;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.ClockFormat;
import com.jw6ventures.headlink.Dashboard;
import com.jw6ventures.headlink.DashboardChoices;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.DayNightMode;
import com.jw6ventures.headlink.MapCamera;
import com.jw6ventures.headlink.MapOrientation;
import com.jw6ventures.headlink.MarkerColour;
import com.jw6ventures.headlink.PhoneSnapshot;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.VoiceButton;
import com.jw6ventures.headlink.VoicePanelAction;
import com.jw6ventures.headlink.VoicePanelContent;
import com.jw6ventures.headlink.VoicePin;
import com.jw6ventures.headlink.VoicePinView;
import com.jw6ventures.headlink.VoiceRow;

public final class DashboardVoiceTest {
    private static int passed;
    private static final long NOW = 1_000_000L;

    public static void main(String[] args) {
        List<DashboardLayout> layouts = List.of(
            new DashboardLayout(74, 0, 726, 480, true),
            new DashboardLayout(0, 0, 800, 480, true),
            new DashboardLayout(0, 0, 800, 480, false),
            new DashboardLayout(0, 0, 1920, 1080, true),
            new DashboardLayout(0, 0, 1920, 1080, false));
        for (DashboardLayout l : layouts) {
            theBubbleFits(l);
            theBubbleIsAPress(l);
            thePanelTakesItsOwnTaps(l);
            aPinIsItsRow(l);
        }
        theReportCountsTaps();
        System.out.println("jni-host-test: ok " + passed + " dashboard voice bubble, panel and pin checks");
    }

    private static String at(DashboardLayout l) {
        return " at " + l.getWidth() + "x" + l.getHeight() + (l.getMapOnLeft() ? " map left" : " map right");
    }

    private static void theBubbleFits(DashboardLayout l) {
        String at = at(l);
        Box v = l.getVoiceBubble();
        check(inside(v, l.getMap()), "the mic bubble inside the map pane" + at);
        check(v.getWidth() == l.getBubbleSize() && v.getHeight() == l.getBubbleSize(), "a bubble's size" + at);
        for (int i = 0; i < DashboardLayout.Companion.getMAP_ACTIONS().size(); i++) {
            check(!overlaps(v, l.mapBubble(i)), "clear of map bubble " + i + at);
        }
        check(!overlaps(v, l.getHomeAssistantBubble()), "clear of the Home Assistant bubble" + at);
        for (int i = 0; i < DashboardLayout.Companion.getZOOM_ACTIONS().size(); i++) {
            check(!overlaps(v, l.zoomBubble(i)), "clear of zoom bubble " + i + at);
        }
        check(!overlaps(v, l.getTrafficAttribution()), "clear of the traffic credit" + at);
        int[] tops = {l.poiButtonsTop(false, false), l.poiButtonsTop(true, false), l.poiButtonsTop(true, true)};
        for (int top : tops) check(!overlaps(v, l.poiButtonRow(top)), "clear of Gas, Food and Shop" + at);
        check(!overlaps(v, l.getTurnCard()) && !overlaps(v, l.getOfferCard()), "clear of the turn card and the divided card" + at);
        check(l.hitMapBubble(v.getCenterX(), v.getCenterY()) == null, "not a map bubble's target" + at);
        check(!overlaps(v, l.getVoicePanel()), "and not under its own panel" + at);
    }

    private static Dashboard dashboard(boolean voice, DashboardLayout layout) {
        DashboardChoices choices = new DashboardChoices(MarkerColour.BLUE, DayNightMode.AUTO, false, false, null, true, false,
            AlertLevel.SEVERE, ClockFormat.H24, false, AdaptiveZoomSettings.Companion.getOFF(), voice);
        Dashboard d = new Dashboard(layout, "t", ZoneId.of("UTC"), Wording.WORDS, SpeedUnit.MPH,
            MapOrientation.NORTH_UP, o -> kotlin.Unit.INSTANCE, choices);
        d.phone(new PhoneSnapshot(80, false, 3, "lte", 30.27, -97.74, null, null, null, true));
        d.mapCamera(NOW);
        d.nextFrame(NOW);
        return d;
    }

    private static void theBubbleIsAPress(DashboardLayout l) {
        String at = at(l);
        Box b = l.getVoiceBubble();
        Dashboard off = dashboard(false, l);
        check(off.nextFrame(NOW).getVoiceButton() == null, "no bubble while voice input is off" + at);
        tap(off, b.getCenterX(), b.getCenterY());
        check(!off.takeVoicePress(), "and no press" + at);

        Dashboard d = dashboard(true, l);
        check(new VoiceButton(false, false).equals(d.nextFrame(NOW).getVoiceButton()), "shown while on" + at);
        MapCamera before = d.mapCamera(NOW);
        d.touch("down", b.getCenterX(), b.getCenterY(), NOW);
        check(d.nextFrame(NOW).getVoiceButton().getPressed(), "lit while pressed" + at);
        d.touch("move", b.getCenterX() + 2, b.getCenterY() + 2, NOW + 10);
        d.touch("up", b.getCenterX(), b.getCenterY(), NOW + 20);
        check(d.takeVoicePress() && !d.takeVoicePress(), "a tap handed out once" + at);
        check(d.mapCamera(NOW + 20).equals(before), "and the map did not pan under it" + at);
        d.touch("down", b.getCenterX(), b.getCenterY(), NOW + 1_000);
        d.touch("up", l.getMap().getCenterX(), l.getMap().getCenterY(), NOW + 1_010);
        check(!d.takeVoicePress(), "a press that slides off is not a press" + at);
        d.voiceShown(false);
        check(d.nextFrame(NOW).getVoiceButton() == null, "hidden mid-session" + at);
        tap(d, b.getCenterX(), b.getCenterY());
        check(!d.takeVoicePress(), "and no target while hidden" + at);
    }

    private static void thePanelTakesItsOwnTaps(DashboardLayout l) {
        String at = at(l);
        Dashboard d = dashboard(true, l);
        VoicePanelContent content = new VoicePanelContent("Which John?", "Listening…", null,
            List.of(new VoiceRow("John Baker", "mobile"), new VoiceRow("John Smith", "mobile, home")), "Send");
        d.voicePanel(content);
        Dashboard.Snapshot s = d.nextFrame(NOW);
        check(s.getVoicePanel() != null && s.getVoicePanel().getContent().equals(content), "the panel is drawn" + at);
        check(s.getVoiceButton().getActive(), "the bubble shows a conversation open" + at);

        Box row = l.voicePanelRow(1, 2);
        check(inside(row, l.getVoicePanel()) && inside(l.voicePanelButton(0), l.getVoicePanel())
            && inside(l.voicePanelButton(1), l.getVoicePanel()), "rows and buttons inside the panel" + at);
        check(row.getBottom() <= l.voicePanelButton(0).getY(), "rows above the buttons" + at);
        d.touch("down", row.getCenterX(), row.getCenterY(), NOW);
        check(d.nextFrame(NOW).getVoicePanel().getPressedRow() == 1, "the row lit while pressed" + at);
        d.touch("up", row.getCenterX(), row.getCenterY(), NOW);
        check(new VoicePanelAction.Row(1).equals(d.takeVoicePanelAction()), "row 1 tapped" + at);
        check(d.takeVoicePanelAction() == null, "once" + at);

        Box primary = l.voicePanelButton(0);
        d.touch("down", primary.getCenterX(), primary.getCenterY(), NOW);
        check("primary".equals(d.nextFrame(NOW).getVoicePanel().getPressedButton()), "Send lit while pressed" + at);
        d.touch("up", primary.getCenterX(), primary.getCenterY(), NOW);
        check(d.takeVoicePanelAction() == VoicePanelAction.Primary.INSTANCE, "Send tapped" + at);

        Box cancel = l.voicePanelButton(1);
        tap(d, cancel.getCenterX(), cancel.getCenterY());
        check(d.takeVoicePanelAction() == VoicePanelAction.Cancel.INSTANCE, "Cancel tapped" + at);

        // A press slid from one row to another takes neither.
        Box first = l.voicePanelRow(0, 2);
        d.touch("down", first.getCenterX(), first.getCenterY(), NOW);
        d.touch("up", row.getCenterX(), row.getCenterY(), NOW);
        check(d.takeVoicePanelAction() == null, "a press slid to another row takes nothing" + at);

        // The media pane is under the panel's title: a tap there is the panel's, and does nothing.
        Box media = l.getMedia();
        Box title = l.getVoicePanelTitle();
        check(media.contains(title.getCenterX(), title.getCenterY()), "the title lies over the media pane" + at);
        String down = d.touch("down", title.getCenterX(), title.getCenterY(), NOW);
        String up = d.touch("up", title.getCenterX(), title.getCenterY(), NOW);
        check(down == null && up == null && d.takeVoicePanelAction() == null, "a tap over the media pane dispatches nothing" + at);
        // The transport buttons too: no media button fires. Such a tap may land on one of the
        // panel's rows, which is the panel's to answer, so its action is taken here.
        for (int i = 0; i < 3; i++) {
            Box t = l.mediaButton(i);
            if (!l.getVoicePanel().contains(t.getCenterX(), t.getCenterY())) continue;
            String a = d.touch("down", t.getCenterX(), t.getCenterY(), NOW);
            String c = d.touch("up", t.getCenterX(), t.getCenterY(), NOW);
            check(a == null && c == null, "transport button " + i + " under the panel dispatches nothing" + at);
            d.takeVoicePanelAction();
        }

        // Without a primary, its button is not a target.
        d.voicePanel(new VoicePanelContent("Calling John Smith…"));
        tap(d, primary.getCenterX(), primary.getCenterY());
        check(d.takeVoicePanelAction() == null, "no primary, no Primary" + at);
        tap(d, cancel.getCenterX(), cancel.getCenterY());
        check(d.takeVoicePanelAction() == VoicePanelAction.Cancel.INSTANCE, "Cancel still is" + at);

        d.voicePanel(null);
        Dashboard.Snapshot closed = d.nextFrame(NOW);
        check(closed.getVoicePanel() == null && !closed.getVoiceButton().getActive(), "closed" + at);
    }

    private static void aPinIsItsRow(DashboardLayout l) {
        String at = at(l);
        Dashboard d = dashboard(true, l);
        Box map = l.getMap();
        MapCamera centre = d.mapCamera(NOW);
        d.voicePanel(new VoicePanelContent("Go to Walmart?", null, null,
            List.of(new VoiceRow("Walmart Supercenter", "Rockdale")), "Go",
            List.of(new VoicePin(centre.getLatitude(), centre.getLongitude(), "1"))));
        MapCamera before = d.mapCamera(NOW);
        Dashboard.Snapshot s = d.nextFrame(NOW);
        check(!s.getMapFollowing(), "the map is framed on the pin" + at);
        List<VoicePinView> pins = s.getVoicePins();
        check(pins.size() == 1, "one pin drawn" + at);
        VoicePinView pin = pins.get(0);
        check(pin.getIndex() == 0 && "1".equals(pin.getLabel()) && inside(pin.getBox(), map), "numbered, inside the pane: " + pin.getBox() + at);
        int x = pin.getBox().getCenterX();
        int y = pin.getBox().getCenterY();
        d.touch("down", x, y, NOW);
        check(d.nextFrame(NOW).getVoicePins().get(0).getPressed(), "lit while pressed" + at);
        d.touch("move", x - 40, y - 40, NOW + 10);
        d.touch("up", x, y, NOW + 20);
        check(new VoicePanelAction.Row(0).equals(d.takeVoicePanelAction()), "a tap on the pin is its row" + at);
        check(d.takeVoicePanelAction() == null, "once" + at);
        check(d.mapCamera(NOW + 20).equals(before), "and the map did not pan under the finger" + at);
        d.touch("down", x, y, NOW + 1_000);
        d.touch("up", map.getX() + 2, map.getY() + 2, NOW + 1_010);
        check(d.takeVoicePanelAction() == null, "a press dragged off it takes nothing" + at);

        d.voicePanel(null);
        Dashboard.Snapshot closed = d.nextFrame(NOW);
        check(closed.getVoicePins().isEmpty(), "the pins go with the panel" + at);
        check(closed.getMapFollowing(), "and the map follows the vehicle again" + at);
    }

    private static void theReportCountsTaps() {
        DashboardLayout l = new DashboardLayout(0, 0, 800, 480, true);
        Dashboard d = dashboard(true, l);
        Box b = l.getVoiceBubble();
        tap(d, b.getCenterX(), b.getCenterY());
        d.voicePanel(new VoicePanelContent("What can I do?", null, "Say: navigate to…", List.of(), "Done"));
        Box primary = l.voicePanelButton(0);
        tap(d, primary.getCenterX(), primary.getCenterY());
        String report = d.report();
        check(report.contains("dashboard_voice_presses=1 ") && report.contains("dashboard_voice_panel_taps=1 ")
            && report.contains("dashboard_voice_pin_taps=0"), "counted in the report");
        check(!report.contains("What can I do") && !report.contains("navigate to"), "without the panel's words");
    }

    private static void tap(Dashboard d, int x, int y) {
        d.touch("down", x, y, NOW);
        d.touch("up", x, y, NOW);
    }

    private static boolean inside(Box inner, Box outer) {
        return inner.getX() >= outer.getX() && inner.getRight() <= outer.getRight()
            && inner.getY() >= outer.getY() && inner.getBottom() <= outer.getBottom();
    }

    private static boolean overlaps(Box a, Box b) {
        return a.getX() < b.getRight() && b.getX() < a.getRight() && a.getY() < b.getBottom() && b.getY() < a.getBottom();
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError("DashboardVoiceTest: " + what);
        passed++;
    }
}
