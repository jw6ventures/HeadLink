// The minimum text size (docs/dashboard.md, "Minimum text size") on a desktop JVM: the steps, what
// the settings screen says of each, and what the model gives a text that is under the floor, too
// wide for its room or in a space too short for all its lines. DashboardTextTest holds what the
// dashboard draws to it.
import java.util.List;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.ExemptText;
import com.jw6ventures.headlink.PlacedLine;
import com.jw6ventures.headlink.ProjectedScreen;
import com.jw6ventures.headlink.TextFloor;
import com.jw6ventures.headlink.TextLine;
import com.jw6ventures.headlink.TextSize;
import com.jw6ventures.headlink.WeatherParts;
import com.jw6ventures.headlink.WeatherSpace;

public final class TextFloorTest {
    private static int passed;

    public static void main(String[] args) {
        theStepsAreSharesOfTheHeight();
        theChoicesSayPercentAndPixels();
        theProjectedScreenReadsBack();
        onlySmallTextIsRaised();
        shrinkingStopsAtTheFloor();
        linesAreMovedOnlyWhenTheyCollide();
        linesWithNoRoomGoFromTheLast();
        theWeatherGivesThingsUpInOrder();
        System.out.println("jni-host-test: ok " + passed + " minimum text size checks");
    }

    private static void theStepsAreSharesOfTheHeight() {
        near(TextFloor.STANDARD.pixels(480), 13.33, "standard at 480");
        near(TextFloor.LARGE.pixels(480), 16, "large at 480");
        near(TextFloor.LARGER.pixels(480), 18.46, "larger at 480");
        near(TextFloor.STANDARD.pixels(1080), 30, "standard at 1080");
        near(TextFloor.LARGE.pixels(1080), 36, "large at 1080");
        near(TextFloor.LARGER.pixels(1080), 41.54, "larger at 1080");
        check(TextFloor.Companion.getDEFAULT() == TextFloor.STANDARD, "standard unless chosen");
        for (TextFloor floor : TextFloor.values()) check(TextFloor.Companion.of(floor.getKey()) == floor, "read by its key: " + floor);
        check(TextFloor.Companion.of(null) == TextFloor.STANDARD && TextFloor.Companion.of("huge") == TextFloor.STANDARD, "anything else is standard");
    }

    private static void theChoicesSayPercentAndPixels() {
        check(TextFloor.Companion.choices(null).equals(List.of("Standard · 100%", "Large · 120%", "Larger · 138%")),
            "percents alone before a projection: " + TextFloor.Companion.choices(null));
        List<String> small = TextFloor.Companion.choices(new ProjectedScreen(800, 480, 480));
        check(small.equals(List.of("Standard · 100% · 13.3 px on 800×480", "Large · 120% · 16 px on 800×480", "Larger · 138% · 18.5 px on 800×480")),
            "with pixels after: " + small);
        // The share is of the rectangle the dashboard is in, and the name is the whole screen's.
        check(TextFloor.LARGE.choice(new ProjectedScreen(800, 480, 450)).equals("Large · 120% · 15 px on 800×480"), "inside a smaller rectangle");
    }

    private static void theProjectedScreenReadsBack() {
        ProjectedScreen screen = new ProjectedScreen(1920, 1080, 1000);
        check(screen.equals(ProjectedScreen.Companion.of(screen.getStored())), "stored as " + screen.getStored());
        for (String odd : new String[] {null, "", "800x480", "800x480/0", "800x480/-1", "axb/c", "800x480/480/480", "99999999999x1/1"}) {
            check(ProjectedScreen.Companion.of(odd) == null, "not a screen: " + odd);
        }
    }

    private static TextSize.Scale scale() { return new TextSize.Scale(480, TextFloor.LARGE); }

    private static void onlySmallTextIsRaised() {
        near(scale().of(9).getPx(), 16, "raised to the floor");
        near(scale().of(16).getPx(), 16, "at the floor");
        near(scale().of(40).getPx(), 40, "over it, as it is");
        check(scale().raises(15.9f) && !scale().raises(16), "and says which");
        for (ExemptText text : ExemptText.values()) {
            TextSize size = scale().exempt(text, 9);
            check(size.getPx() == 9 && size.getExempt() == text, "but not " + text);
        }
        check(scale().of(9).getExempt() == null, "nothing else is exempt");
    }

    private static void shrinkingStopsAtTheFloor() {
        near(scale().shrunk(40, 100, 100, 1, 0).getPx(), 40, "a text that fits is left");
        near(scale().shrunk(40, 200, 100, 1, 0).getPx(), 20, "one twice too wide is halved");
        near(scale().shrunk(40, 400, 100, 1, 0).getPx(), 16, "and never goes under the floor");
        near(scale().shrunk(40, 200, 100, 1, 0.8f).getPx(), 32, "nor under the share its drawing keeps");
        near(scale().shrunk(40, 200, 0, 1, 0).getPx(), 16, "with no room at all");
    }

    private static void linesAreMovedOnlyWhenTheyCollide() {
        List<PlacedLine> big = scale().stack(0, 100, new TextLine(30, 30), new TextLine(20, 32));
        check(big.get(0).getBaseline() == 30 && big.get(1).getBaseline() == 32, "lines the floor leaves alone stay, even touching");
        List<PlacedLine> clear = scale().stack(0, 100, new TextLine(30, 30), new TextLine(10, 80));
        check(clear.get(0).getBaseline() == 30 && clear.get(1).getBaseline() == 80, "and so do raised ones with room");
        near(clear.get(1).getSize().getPx(), 16, "at the floor");
        List<PlacedLine> moved = scale().stack(0, 40, new TextLine(12, 14), new TextLine(10, 26));
        check(moved.size() == 2, "both lines kept");
        apart(moved, 0, 40);
        List<PlacedLine> header = scale().stack(0, 60, new TextLine(27, 33), new TextLine(13, 47));
        check(header.get(0).getBaseline() == 33 && header.get(1).getBaseline() > 47, "a line that was large enough stays if the raised one can move");
        apart(header, 0, 60);
    }

    private static void linesWithNoRoomGoFromTheLast() {
        List<PlacedLine> two = scale().stack(0, 33, new TextLine(10, 8), new TextLine(10, 16), new TextLine(10, 24));
        check(two.size() == 2, "the third goes: " + two.size());
        apart(two, 0, 33);
        check(scale().stack(0, 5, new TextLine(10, 4), new TextLine(10, 8)).size() == 1, "never the first");
    }

    private static void apart(List<PlacedLine> lines, float top, float bottom) {
        float free = top;
        for (PlacedLine line : lines) {
            check(line.getBaseline() - TextSize.ASCENT * line.getSize().getPx() >= free - 0.01f, "under what is over it");
            free = line.getBaseline() + TextSize.DESCENT * line.getSize().getPx();
        }
        check(free <= bottom + 0.01f, "and in the space");
    }

    private static void theWeatherGivesThingsUpInOrder() {
        WeatherParts all = new WeatherParts(false, true, true, true, true, 2, 16, 33);
        DashboardLayout layout = new DashboardLayout(0, 0, 800, 480, true, com.jw6ventures.headlink.OfferLayout.values()[0],
            new com.jw6ventures.headlink.Arrangement(), false, TextFloor.LARGE);
        int before = 4;
        boolean lost = false;
        for (int height = 480; height > 40; height -= 4) {
            WeatherSpace space = WeatherSpace.Companion.of(layout, new Box(0, 0, 300, height), all);
            int shown = (space.getHours() ? 1 : 0) + (space.getCondition() ? 1 : 0) + (space.getPlaceLines() > 0 ? 1 : 0) + 1;
            check(shown <= before, "a shorter tile shows no more: " + height);
            check(space.getLineSize().getPx() >= 16 && space.getHourSize().getPx() >= 16 && space.getRainSize().getPx() >= 16, "every line at the floor at " + height);
            if (space.getHours()) check(space.getHoursTop() >= space.getNowTop() + space.getNowHeight(), "the hours under the reading at " + height);
            lost |= shown < before;
            before = shown;
        }
        check(lost, "and the shortest shows less");
        WeatherSpace tall = WeatherSpace.Companion.of(layout, new Box(0, 0, 300, 480), all);
        check(tall.getHours() && tall.getCondition() && tall.getDetail() && tall.getPlaceLines() == 2, "a tall one shows it all");
        check(tall.hoursShown(4, 300, 200) == 4, "and every hour where none was raised");
    }

    private static void near(double value, double wanted, String what) { check(Math.abs(value - wanted) < 0.01, what + ": " + value); }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
