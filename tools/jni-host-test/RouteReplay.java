// Replays a route capture (Diagnostics → Route capture; docs/navigation.md, "Route capture")
// on a desktop: each route the phone asked for, asked again of OsmAndRouter over the maps in
// OBF_DIR, with and without the re-route guard. Run by hand, not by jni-host-test.sh:
//
//   java -Xmx1g -cp <the test classpath> RouteReplay <capture.txt> <OBF_DIR>
//
// One line per entry: when, who asked, the phone's answer, the plain search's, and the
// guard's with what it did. The capture holds no traffic, so routes the phone found with
// traffic points ("traffic N points") are replayed without them; the line says so. Its
// output holds road names from the capture, so it is for the desk, not for a report.
import java.io.File;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import com.jw6ventures.headlink.ObfFile;
import com.jw6ventures.headlink.ObfRules;
import com.jw6ventures.headlink.OsmAndRouter;
import com.jw6ventures.headlink.RoadAhead;
import com.jw6ventures.headlink.Route;
import com.jw6ventures.headlink.RouteCapture;
import com.jw6ventures.headlink.RoutePlanner;
import com.jw6ventures.headlink.RouteRequest;
import com.jw6ventures.headlink.RoutingException;
import kotlin.Unit;

public final class RouteReplay {
    /**
     * The maps in [dir] the phone would open from the same folder (ObfRules.readable: any
     * case, no hidden files, contours, Wikipedia or basemap), regular files only, by name,
     * and only those the phone's reader takes (ObfRules.check: no newer format, none cut short).
     */
    static List<File> mapFiles(File dir) {
        File[] files = dir.listFiles((File f) -> f.isFile() && ObfRules.INSTANCE.readable(f.getName()) && opens(f));
        if (files == null) return List.of();
        Arrays.sort(files, Comparator.comparing(File::getName));
        return Arrays.asList(files);
    }

    /** Whether the phone would open [f]: as ObfLibrary does, any failure refuses it. */
    private static boolean opens(File f) {
        try (FileChannel channel = FileChannel.open(f.toPath(), StandardOpenOption.READ); ObfFile obf = new ObfFile(channel, f.getName())) {
            ObfRules.INSTANCE.check(obf.getToc());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("usage: RouteReplay <capture.txt> <OBF_DIR>");
            System.exit(2);
        }
        String text = Files.readString(new File(args[0]).toPath(), StandardCharsets.UTF_8);
        List<RouteCapture.Entry> entries = RouteCapture.INSTANCE.read(text);
        List<OsmAndRouter.MapFile> maps = new ArrayList<>();
        for (File f : mapFiles(new File(args[1]))) maps.add(OsmAndRouter.MapFile.of(f));
        OsmAndRouter router = new OsmAndRouter(() -> maps);
        try {
            System.out.println(entries.size() + " entries; " + maps.size() + " maps");
            for (RouteCapture.Entry e : entries) {
                RouteRequest request = e.getRequest();
                String phone = e.getSeconds() != null ? e.getSeconds() + " s" : "failed (" + e.getError() + ")";
                String plain;
                String guarded;
                try {
                    Route route = router.compute(request, RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
                    plain = route.getSeconds() + " s" + (route.getTollCheck() != null ? " [" + route.getTollCheck() + "]" : "");
                } catch (RoutingException x) {
                    plain = "failed (" + x.getMessage() + ")";
                }
                try {
                    kotlin.Pair<Route, RoadAhead.Outcome> g =
                        RoadAhead.INSTANCE.route(router, request, RoutePlanner.MAX_RUNNING_MS, h -> Unit.INSTANCE);
                    guarded = g.getFirst().getSeconds() + " s, " + g.getSecond();
                } catch (RoutingException x) {
                    guarded = "failed (" + x.getMessage() + ")";
                }
                System.out.println(java.time.Instant.ofEpochMilli(e.getAtMs()) + " " + e.getOrigin()
                    + (e.getTrafficPoints() > 0 ? " (phone had " + e.getTrafficPoints() + " traffic points; replayed without)" : "")
                    + ": phone " + phone + (e.getGuard() != null ? " [" + e.getGuard() + "]" : "")
                    + (e.getTolls() != null ? " [" + e.getTolls() + "]" : "")
                    + "; plain " + plain + "; guarded " + guarded
                    + (e.getRoads().isEmpty() ? "" : "; phone's roads " + String.join(" > ", e.getRoads())));
            }
        } finally {
            router.close();
        }
    }
}
