// The smallest text on the dashboard (docs/dashboard.md, "Minimum text size"), on a desktop JVM: the
// app's own drawing, over a canvas that records what it writes, at every step, in every arrangement
// PaneLayoutTest covers, at every display the project renders and on both sides. No text is under the
// floor but the ones named here, none runs into another or out of its tile, and no box moves. A size
// set in the app's drawing that is not one of its model's (TextSize) fails here as well.
import android.graphics.Canvas;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import com.jw6ventures.headlink.Arrangement;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.DashboardWord;
import com.jw6ventures.headlink.TextFloor;
import com.jw6ventures.headlink.TileView;

public final class DashboardTextTest {
    private static final LongAdder PASSED = new LongAdder();

    /**
     * The only text that may be smaller than the floor, by what it says: the map data's credit,
     * the traffic provider's, and the words on the US speed limit sign.
     */
    private static final Set<String> EXEMPT = Set.of(
        "© OpenStreetMap contributors (ODbL)", DrawnFrames.TRAFFIC_CREDIT,
        DrawnFrames.word(DashboardWord.SIGN_SPEED), DrawnFrames.word(DashboardWord.SIGN_LIMIT));

    /** A paint's size set by hand. A phone view's takes a unit as well, so it is not one. */
    private static final Pattern SIZE_SET = Pattern.compile("\\btextSize\\s*[-+*/]?=(?!=)|\\bsetTextSize\\((?!TypedValue)");

    /** Where that is right: the one way to a TextSize, the phone's own screens, and the test scene. */
    private static final Set<String> SIZE_SETTERS = Set.of("TextDrawing.kt", "ConnectionActivity.kt", "SceneRenderer.kt");

    private static final Path SOURCES = Path.of("app/src/main/kotlin");

    /** A pixel is where the drawing rounds to, and a text's own box is an estimate as close. */
    private static final float SLACK = 1f;

    public static void main(String[] args) throws Exception {
        everySizeComesFromTheModel();
        Set<Arrangement> all = PaneLayoutTest.arrangements();
        // The drawing keeps the icons it has made, for its one thread: made here before there are more.
        for (int[] size : PaneLayoutTest.SIZES) {
            DrawnFrames.draw(new DashboardLayout(size[0], size[1], size[2], size[3], true), DrawnFrames.Content.ORDINARY);
        }
        // Each arrangement on its own, over the machine's cores: there are tens of thousands of frames.
        long texts = all.parallelStream().mapToLong(DashboardTextTest::everyFrameOf).sum();
        check(texts > 100_000, "the frames have text on them: " + texts);
        theLinesThatWereTooSmallAreDrawn();
        aCardOfThreePlacesShowsTwoAt480Lines();
        System.out.println("jni-host-test: ok " + PASSED.sum() + " dashboard text checks over " + all.size() + " arrangements");
    }

    private static void everySizeComesFromTheModel() throws IOException {
        for (String set : List.of("paint.textSize = 9f", "textSize *= 0.9f", "it.textSize=h", "paint.setTextSize(9f)")) {
            check(SIZE_SET.matcher(set).find(), "a size set by hand is seen: " + set);
        }
        for (String not : List.of("if (paint.textSize == h)", "val size = paint.textSize", "setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)")) {
            check(!SIZE_SET.matcher(not).find(), "and nothing else is: " + not);
        }
        List<Path> sources;
        try (Stream<Path> files = Files.walk(SOURCES)) {
            sources = files.filter(f -> f.toString().endsWith(".kt")).toList();
        }
        check(sources.stream().filter(f -> SIZE_SETTERS.contains(f.getFileName().toString())).count() == SIZE_SETTERS.size(), "the app's sources are here");
        for (Path source : sources) {
            if (SIZE_SETTERS.contains(source.getFileName().toString())) continue;
            List<String> lines = Files.readAllLines(source);
            for (int i = 0; i < lines.size(); i++) {
                check(!SIZE_SET.matcher(lines.get(i)).find(), source.getFileName() + ":" + (i + 1) + " sets a text size; use a TextSize from the layout's scale");
            }
        }
    }

    /** The four the rule was asked for, by what they say, wherever they are on show. */
    private static void theLinesThatWereTooSmallAreDrawn() {
        Set<Arrangement> all = PaneLayoutTest.arrangements();
        for (int[] size : PaneLayoutTest.SIZES) {
            for (TextFloor floor : TextFloor.values()) {
                float least = (float) size[3] / floor.getShare();
                for (String start : List.of("The phone can list more", "Gas station", "Waco", "+7 min")) {
                    long seen = all.parallelStream().filter(a -> a.getExpanded() == null)
                        .map(a -> new DashboardLayout(size[0], size[1], size[2], size[3], true).arranged(a).withTextFloor(floor))
                        .flatMap(l -> Stream.of(DrawnFrames.Content.QUIET, DrawnFrames.Content.ORDINARY).flatMap(c -> DrawnFrames.draw(l, c).texts.stream()))
                        .filter(t -> t.text().startsWith(start) && t.size() >= least - 0.001f).count();
                    check(seen > 0, size[2] + "x" + size[3] + " " + floor + ": no \"" + start + "\"");
                }
            }
        }
    }

    private static void aCardOfThreePlacesShowsTwoAt480Lines() {
        Arrangement card = PaneLayoutTest.arrangements().stream().filter(a -> a.shows(TileView.POI_CARD) && a.getExpanded() == null).findFirst().orElseThrow();
        for (int[] size : PaneLayoutTest.SIZES) {
            if (size[3] != 480) continue;
            for (TextFloor floor : TextFloor.values()) {
                DashboardLayout l = new DashboardLayout(size[0], size[1], size[2], size[3], true).arranged(card).withTextFloor(floor);
                List<String> texts = DrawnFrames.draw(l, DrawnFrames.Content.FULL).texts.stream().map(Canvas.Text::text).toList();
                String at = size[2] + "x480 " + floor + ": " + texts;
                check(l.poiPlacesShown(3) == 2, at);
                check(texts.stream().filter(t -> t.startsWith("Gas station")).count() == 2, "both places' details, " + at);
                check(texts.contains("Gas") && texts.stream().anyMatch(t -> t.startsWith("Highway")) && texts.stream().noneMatch(t -> t.startsWith("Corner")), "and names, " + at);
            }
        }
    }

    /** Every box the layout has, its lists as rows and its buttons by number among them. */
    private static List<String> boxes(DashboardLayout l) {
        List<String> all = new ArrayList<>();
        for (Method box : BOXES) {
            try {
                if (box.getParameterCount() == 0) all.add(box.getName() + "=" + box.invoke(l));
                else for (int i = 0; i < 3; i++) all.add(box.getName() + i + "=" + box.invoke(l, i));
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(box.getName(), e);
            }
        }
        return all;
    }

    private static final List<Method> BOXES = Arrays.stream(DashboardLayout.class.getMethods()).filter(m -> m.getReturnType() == Box.class)
        .filter(m -> m.getParameterCount() == 0 || m.getParameterCount() == 1 && m.getParameterTypes()[0] == int.class).toList();

    private static long everyFrameOf(Arrangement arrangement) {
        long texts = 0;
        for (int[] size : PaneLayoutTest.SIZES) {
            for (boolean left : new boolean[] {true, false}) {
                DashboardLayout bare = new DashboardLayout(size[0], size[1], size[2], size[3], left).arranged(arrangement);
                List<String> boxes = boxes(bare);
                for (TextFloor floor : TextFloor.values()) {
                    check(boxes(bare.withTextFloor(floor)).equals(boxes), floor + " moves nothing in " + size[2] + "x" + size[3] + " " + arrangement);
                }
                for (boolean lanes : new boolean[] {false, true}) {
                    for (TextFloor floor : TextFloor.values()) {
                        DashboardLayout l = bare.withLaneRow(lanes).withTextFloor(floor);
                        for (DrawnFrames.Content content : DrawnFrames.Content.values()) {
                            String at = size[2] + "x" + size[3] + (left ? "L " : "R ") + floor + " " + content + (lanes ? " lanes " : " ") + arrangement + ": ";
                            texts += everyTextIsReadable(DrawnFrames.draw(l, content), (float) size[3] / floor.getShare(), at);
                        }
                    }
                }
            }
        }
        return texts;
    }

    private static int everyTextIsReadable(Canvas canvas, float least, String at) {
        List<Canvas.Text> texts = canvas.texts;
        for (int i = 0; i < texts.size(); i++) {
            Canvas.Text text = texts.get(i);
            // The words are put together only for a failure: there are millions of these.
            if (!EXEMPT.contains(text.text()) && text.size() < least - 0.001f) fail(at + text + " is under " + least + " px");
            Canvas.Plate plate = ground(canvas, text);
            if (plate == null || !holds(plate, text)) fail(at + text + " is outside " + plate);
            for (Canvas.Plate other : canvas.plates) {
                if (other != plate && !thin(other) && !holds(other, text) && overlap(text, other)) fail(at + text + " runs into " + other);
            }
            for (Canvas.Plate stroke : canvas.strokes) if (!mayTouch(text, stroke) && overlap(text, stroke)) fail(at + text + " runs into the drawing at " + stroke);
            for (int j = 0; j < i; j++) {
                if (overlap(text, texts.get(j))) fail(at + text + " runs into " + texts.get(j));
                if (oneNumber(text, texts.get(j)) || oneNumber(texts.get(j), text)) fail(at + text + " and " + texts.get(j) + " read as one number");
            }
        }
        PASSED.add(texts.size());
        return texts.size();
    }

    /**
     * A ring may have its number in it. The map's status, there only until the map is, has always run
     * under a map button on the narrowest 1080-line map, at its own size and not the floor's.
     */
    private static boolean mayTouch(Canvas.Text text, Canvas.Plate stroke) {
        return holds(stroke, text) || text.text().startsWith("map: ");
    }

    /** A roundabout's exit right before a distance: "3" and "1.4 km" with no space between them. */
    private static boolean oneNumber(Canvas.Text a, Canvas.Text b) {
        float gap = b.left() - a.right();
        return a.top() < b.bottom() && b.top() < a.bottom() && gap > -SLACK && gap < Math.min(a.size(), b.size()) / 4
            && Character.isDigit(a.text().charAt(a.text().length() - 1)) && Character.isDigit(b.text().charAt(0));
    }

    /** The smallest plate a text's middle is on: its button, its tile or the header. */
    private static Canvas.Plate ground(Canvas canvas, Canvas.Text text) {
        Canvas.Plate ground = null;
        float x = (text.left() + text.right()) / 2, y = (text.top() + text.bottom()) / 2;
        for (Canvas.Plate plate : canvas.plates) {
            if (!thin(plate) && plate.holds(x, y) && (ground == null || area(plate) < area(ground))) ground = plate;
        }
        return ground;
    }

    /** A hairline, a scrollbar or a progress bar: nothing a text stands on or is kept off. */
    private static boolean thin(Canvas.Plate plate) { return Math.min(plate.right() - plate.left(), plate.bottom() - plate.top()) < 10; }

    private static boolean holds(Canvas.Plate plate, Canvas.Text text) {
        return text.left() >= plate.left() - SLACK && text.right() <= plate.right() + SLACK
            && text.top() >= plate.top() - SLACK && text.bottom() <= plate.bottom() + SLACK;
    }

    private static float area(Canvas.Plate plate) { return (plate.right() - plate.left()) * (plate.bottom() - plate.top()); }

    private static boolean overlap(Canvas.Text a, Canvas.Text b) {
        return a.left() < b.right() - SLACK && b.left() < a.right() - SLACK && a.top() < b.bottom() - SLACK && b.top() < a.bottom() - SLACK;
    }

    private static boolean overlap(Canvas.Text a, Canvas.Plate b) {
        return a.left() < b.right() - SLACK && b.left() < a.right() - SLACK && a.top() < b.bottom() - SLACK && b.top() < a.bottom() - SLACK;
    }

    private static void check(boolean ok, String what) {
        if (!ok) fail(what);
        PASSED.increment();
    }

    private static void fail(String what) { throw new AssertionError(what); }
}
