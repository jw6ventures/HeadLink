// Diagnostics → Route capture (docs/navigation.md, "Route capture"): what an entry holds,
// that it reads back as the same request for the replay tool (coordinates and heading
// exactly), that traffic points are counted and never written, that a block cut short or
// malformed is skipped and a write cut mid-line never joins the next entry, that the file
// starts again past its size and keeps the older half, that export and delete wait for
// every save asked before them and a failed delete says so, that every failed attempt is
// recorded only while capture is on, and that RouteReplay opens the maps the phone would.
// RouteCapture is the class the app runs.
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import com.jw6ventures.headlink.Nogo;
import com.jw6ventures.headlink.RoadAhead;
import com.jw6ventures.headlink.Route;
import com.jw6ventures.headlink.RouteCapture;
import com.jw6ventures.headlink.RouteOptions;
import com.jw6ventures.headlink.RouteRequest;
import com.jw6ventures.headlink.RouteResult;
import com.jw6ventures.headlink.TollCheck;

public final class RouteCaptureTest {
    private static int passed;

    public static void main(String[] args) throws Exception {
        anEntryReadsBackAsTheSameRequest();
        aFailedRouteAndNoHeadingReadBack();
        aHeadingNearTheCutoffReadsBackExactly();
        aBlockCutShortIsSkipped();
        aBlockWithAWrongLineIsSkipped();
        aWriteCutMidLineNeverJoinsTheNextEntry();
        aWriteCutAsTheFileFillsNeverJoinsTheNextFile();
        theFileStartsAgainPastItsSize();
        exportAndDeleteFollowEverySaveBefore();
        everyFailedAttemptIsRecordedOnlyWhileOn();
        replayOpensTheMapsThePhoneWould();
        System.out.println("jni-host-test: ok " + passed + " route capture checks");
    }

    private static RouteCapture.Entry reroute() {
        RouteOptions options = new RouteOptions(false, true, false, false, false, 129, 10, true, true, 20);
        List<Nogo> traffic = List.of(
            new Nogo(30.10, -97.70, 8.0, null), new Nogo(30.11, -97.71, 8.0, 2.5), new Nogo(30.12, -97.72, 8.0, null));
        RouteRequest request = new RouteRequest(30.349912, -97.593845, 29.5522, -98.2697, 192.5, options, null, null, traffic);
        Route route = new Route(new double[] {30.35, 29.55}, new double[] {-97.59, -98.27}, 131_700, 4_980, new int[] {1},
            new int[] {0}, new int[] {0}, new float[0], new int[] {0, 1, 1}, new String[] {"SH 130", null, "SH 130"})
            .withTollCheck(new TollCheck(TollCheck.Kind.AVOIDED, 20, 12.34));
        RouteResult result = new RouteResult(7, route, null, 3_500, "aap-route", false, new RoadAhead.Outcome(RoadAhead.Kind.FASTER, 600));
        return RouteCapture.INSTANCE.entry(1_765_656_000_000L, "reroute", "vehicle", request, result);
    }

    /** A request no route was found for, asked again by Navigation's retry. */
    private static RouteCapture.Entry failedRetry(long atMs) {
        RouteRequest request = new RouteRequest(30.0, -97.0, 29.0, -98.0, 90.0, new RouteOptions(), null, null, List.of());
        RouteResult failed = new RouteResult(9, null, "no road near the start", 40, "aap-route", false);
        return RouteCapture.INSTANCE.entry(atMs, "retry", "vehicle", request, failed);
    }

    private static void anEntryReadsBackAsTheSameRequest() {
        String text = RouteCapture.INSTANCE.write(reroute());
        check(!text.contains("30.100000") && !text.contains("30.11") && !text.contains("-97.72"),
            "no traffic point is written: " + text);
        check(text.contains("traffic 3 points 2 closures"), "they are counted, closures apart");
        List<RouteCapture.Entry> back = RouteCapture.INSTANCE.read(text + text);
        check(back.size() == 2, "two blocks, two entries");
        RouteCapture.Entry e = back.get(0);
        RouteRequest r = e.getRequest();
        check(r.getFromLat() == 30.349912 && r.getFromLon() == -97.593845 && r.getToLat() == 29.5522 && r.getToLon() == -98.2697,
            "the start and destination to the metre");
        check(r.getStartBearing() == 192.5 && r.getViaLat() == null && r.getNogos().isEmpty(), "the heading, no via, no traffic");
        check(r.getOptions().equals(new RouteOptions(false, true, false, false, false, 129, 10, true, true, 20)),
            "the Routing settings that shape a route, the toll saving included: " + r.getOptions());
        RouteCapture.Entry older = RouteCapture.INSTANCE.read(text.replace(" tollsave=20", "")).get(0);
        check(older.getRequest().getOptions().getTollSavingPercent() == 0
                && older.getRequest().getOptions().getTopSpeedKmh() == 129,
            "an entry written before the toll saving reads back with none: " + older.getRequest().getOptions());
        check(e.getAtMs() == 1_765_656_000_000L && e.getOrigin().equals("reroute") && e.getStart().equals("vehicle"),
            "when, who asked, and from where");
        check(e.getDistanceM() == 131_700 && e.getSeconds() == 4_980 && e.getComputeMs() == 3_500 && e.getError() == null,
            "what came back");
        check(e.getGuard().equals(new RoadAhead.Outcome(RoadAhead.Kind.FASTER, 600).toString()), "and what the guard did");
        check("toll road saves 12.3%, asked 20%; toll-free route taken".equals(e.getTolls()), "and the toll check: " + e.getTolls());
        check(e.getRoads().equals(List.of("SH 130")), "the roads, once per stretch: " + e.getRoads());
    }

    private static void aFailedRouteAndNoHeadingReadBack() {
        RouteRequest request = new RouteRequest(30.0, -97.0, 29.0, -98.0, null, new RouteOptions(), 29.5, -97.5, List.of());
        RouteResult failed = new RouteResult(3, null, "out of routing memory", 81_000, "aap-route", false);
        RouteCapture.Entry e = RouteCapture.INSTANCE.read(
            RouteCapture.INSTANCE.write(RouteCapture.INSTANCE.entry(0, "closure", "phone", request, failed))).get(0);
        check(e.getRequest().getStartBearing() == null && e.getRequest().getViaLat() == 29.5 && e.getRequest().getViaLon() == -97.5,
            "no heading, and the via point");
        check(e.getDistanceM() == null && "out of routing memory".equals(e.getError()) && e.getGuard() == null && e.getTolls() == null,
            "a failure, with no guard or toll check");
    }

    // The re-route guard's cutoff is 45°: a heading rounded across it replays differently.
    private static void aHeadingNearTheCutoffReadsBackExactly() {
        RouteResult failed = new RouteResult(1, null, "no route", 10, "aap-route", false);
        for (double bearing : new double[] {44.99999, 45.00001, 45.04}) {
            RouteRequest request = new RouteRequest(30.349912345678, -97.593845123456, 29.552212345678, -98.269712345678,
                bearing, new RouteOptions(), 29.912345678901, -97.912345678901, List.of());
            RouteRequest r = RouteCapture.INSTANCE.read(
                RouteCapture.INSTANCE.write(RouteCapture.INSTANCE.entry(0, "reroute", "vehicle", request, failed))).get(0).getRequest();
            check(r.getStartBearing() == bearing, "the heading exactly: " + bearing + " read back as " + r.getStartBearing());
            check(r.getFromLat() == request.getFromLat() && r.getFromLon() == request.getFromLon()
                    && r.getToLat() == request.getToLat() && r.getToLon() == request.getToLon()
                    && r.getViaLat().equals(request.getViaLat()) && r.getViaLon().equals(request.getViaLon()),
                "and every coordinate exactly");
        }
    }

    private static void aBlockCutShortIsSkipped() {
        String whole = RouteCapture.INSTANCE.write(reroute());
        String cut = whole.substring(0, whole.indexOf("\nroute ") + 1);
        List<RouteCapture.Entry> back = RouteCapture.INSTANCE.read(cut + whole);
        check(back.size() == 1 && back.get(0).getSeconds() == 4_980, "the cut block is skipped, the next one read");
        check(RouteCapture.INSTANCE.read(whole.replace("from 30.349912", "from north")).isEmpty(), "and so is one that cannot be read");
    }

    private static void aBlockWithAWrongLineIsSkipped() {
        String whole = RouteCapture.INSTANCE.write(reroute());
        String to = whole.substring(whole.indexOf("\nto ") + 1, whole.indexOf("\nvia ") + 1);
        check(RouteCapture.INSTANCE.read(whole.replace("\nvia ", "\n" + to + "via ")).isEmpty(), "a line twice drops the block");
        check(RouteCapture.INSTANCE.read(whole.replace("\ntook ", "\nfailed no route\ntook ")).isEmpty(),
            "as does a route and a failure in one block");
        check(RouteCapture.INSTANCE.read(whole.replace("\ntook ", "\nSH 130\ntook ")).isEmpty(), "or a line it should not hold");
        check(RouteCapture.INSTANCE.read(whole.replace("\ntook ", "\n\ntook ")).isEmpty(), "or a blank line inside it");
        check(RouteCapture.INSTANCE.read("end\n" + whole + "\n\nroads A\n" + whole).size() == 2,
            "while lines between blocks are passed over");
        String twice = whole.replace(" tollsave=20", " tolls=false");
        List<RouteCapture.Entry> back = RouteCapture.INSTANCE.read(twice + whole);
        check(!twice.equals(whole) && back.size() == 1 && back.get(0).getRequest().getOptions().getAvoidTolls(),
            "a setting twice drops its block, and the next block still loads");
        check(RouteCapture.INSTANCE.read(whole.replace(" tollsave=20", " tollsave=20 tollsave=0")).isEmpty(),
            "as does one setting too many");
    }

    // The phone stopped mid-way through an entry's roads line; the next request appends.
    private static void aWriteCutMidLineNeverJoinsTheNextEntry() throws Exception {
        File dir = Files.createTempDirectory("route-capture").toFile();
        try {
            RouteCapture.INSTANCE.append(dir, reroute());
            File current = new File(dir, "capture.txt");
            String whole = Files.readString(current.toPath(), StandardCharsets.UTF_8);
            Files.writeString(current.toPath(), whole.substring(0, whole.indexOf("roads SH") + "roads SH".length()), StandardCharsets.UTF_8);
            RouteCapture.INSTANCE.append(dir, failedRetry(1_765_656_060_000L));
            List<RouteCapture.Entry> back = RouteCapture.INSTANCE.read(RouteCapture.INSTANCE.exportFrom(dir));
            check(back.size() == 1, "only the whole entry reads back: " + back.size());
            RouteCapture.Entry e = back.get(0);
            check(e.getOrigin().equals("retry") && e.getAtMs() == 1_765_656_060_000L && e.getDistanceM() == null
                    && "no road near the start".equals(e.getError()) && e.getGuard() == null && e.getRoads().isEmpty()
                    && e.getRequest().getFromLat() == 30.0 && e.getRequest().getStartBearing() == 90.0,
                "the request after the cut, with nothing of the cut one");
        } finally {
            deleteTree(dir);
        }
    }

    /**
     * The cut write is the one that takes the file past its size, so the next save begins
     * a new file: the older one is ended first, and the export never joins the new file's
     * first entry onto its cut last line.
     */
    private static void aWriteCutAsTheFileFillsNeverJoinsTheNextFile() throws Exception {
        File dir = Files.createTempDirectory("route-capture").toFile();
        try {
            String block = RouteCapture.INSTANCE.write(reroute());
            int whole = (int) (RouteCapture.MAX_BYTES / block.length());
            String cut = block.substring(0, block.indexOf("roads SH") + "roads SH".length());
            String filled = block.repeat(whole) + cut;
            if (filled.length() < RouteCapture.MAX_BYTES) filled = block + filled;
            int wholeWritten = filled.length() / block.length();
            Files.writeString(new File(dir, "capture.txt").toPath(), filled, StandardCharsets.UTF_8);
            check(new File(dir, "capture.txt").length() >= RouteCapture.MAX_BYTES, "the cut write took the file past its size");
            RouteCapture.Entry retry = failedRetry(1_765_656_060_000L);
            RouteCapture.INSTANCE.append(dir, retry);
            check(new File(dir, "capture.old.txt").isFile()
                    && new File(dir, "capture.txt").length() == RouteCapture.INSTANCE.write(retry).length(),
                "the full file became the older one and the save began a new one");
            List<RouteCapture.Entry> back = RouteCapture.INSTANCE.read(RouteCapture.INSTANCE.exportFrom(dir));
            check(back.size() == wholeWritten + 1,
                "every whole entry and the new one read back: " + back.size() + " of " + (wholeWritten + 1));
            check(back.get(back.size() - 1).getOrigin().equals("retry"), "the new file's first entry is not lost to the cut line");
        } finally {
            deleteTree(dir);
        }
    }

    private static void theFileStartsAgainPastItsSize() throws Exception {
        File dir = Files.createTempDirectory("route-capture").toFile();
        try {
            RouteCapture.Entry entry = reroute();
            long size = RouteCapture.INSTANCE.write(entry).getBytes(StandardCharsets.UTF_8).length;
            long count = RouteCapture.MAX_BYTES / size + 2;
            for (long i = 0; i < count; i++) RouteCapture.INSTANCE.append(dir, entry);
            check(new File(dir, "capture.old.txt").isFile(), "past its size the file becomes the older one");
            int kept = RouteCapture.INSTANCE.read(RouteCapture.INSTANCE.exportFrom(dir)).size();
            check(kept == count, "and the export holds both, oldest first: " + kept + " of " + count);
            for (long i = 0; i < count; i++) RouteCapture.INSTANCE.append(dir, entry);
            kept = RouteCapture.INSTANCE.read(RouteCapture.INSTANCE.exportFrom(dir)).size();
            check(kept < count * 2 && kept >= count - 2, "beyond twice the size the oldest go: " + kept);
        } finally {
            deleteTree(dir);
        }
    }

    // Saves are queued on the capture's thread; export and delete must queue behind them.
    private static void exportAndDeleteFollowEverySaveBefore() throws Exception {
        File files = Files.createTempDirectory("route-capture-files").toFile();
        try {
            RouteCapture.Entry entry = reroute();
            long count = RouteCapture.MAX_BYTES / RouteCapture.INSTANCE.write(entry).getBytes(StandardCharsets.UTF_8).length + 2;
            for (long i = 0; i < count; i++) RouteCapture.INSTANCE.save(files, entry);
            int seen = RouteCapture.INSTANCE.read(RouteCapture.INSTANCE.export(files).get()).size();
            check(seen == count, "an export holds every save asked before it, the file begun again on the way: " + seen + " of " + count);
            check(new File(files, "route-capture/capture.old.txt").isFile(), "(it was begun again)");
            for (int i = 0; i < 5; i++) RouteCapture.INSTANCE.save(files, entry);
            Future<Boolean> deleted = RouteCapture.INSTANCE.delete(files);
            Future<String> after = RouteCapture.INSTANCE.export(files);
            check(deleted.get(), "a delete behind queued saves succeeds");
            check(after.get().isEmpty(), "and an export after it holds nothing, the saves queued before it included");
            RouteCapture.INSTANCE.save(files, entry);
            check(RouteCapture.INSTANCE.read(RouteCapture.INSTANCE.export(files).get()).size() == 1, "a save after it starts afresh");
            // A file that cannot be deleted: a folder that is not empty where the older half goes.
            check(new File(files, "route-capture/capture.old.txt/held").mkdirs(), "(the undeletable file made)");
            check(!RouteCapture.INSTANCE.delete(files).get(), "a delete that leaves a file reports failure");
        } finally {
            deleteTree(files);
        }
    }

    // Navigation retries a failed route every few seconds while the vehicle moves.
    private static void everyFailedAttemptIsRecordedOnlyWhileOn() throws Exception {
        File dir = Files.createTempDirectory("route-capture").toFile();
        try {
            RouteRequest request = new RouteRequest(30.0, -97.0, 29.0, -98.0, 90.0, new RouteOptions(), null, null, List.of());
            for (int i = 0; i < 3; i++) {
                RouteResult failed = new RouteResult(i, null, "no road near the start", 40, "aap-route", false);
                check(RouteCapture.INSTANCE.record(false, true, i * 10_000L, "retry", "vehicle", request, failed) == null,
                    "capture off: nothing for a failed retry");
                RouteCapture.Entry e = RouteCapture.INSTANCE.record(true, true, i * 10_000L, "retry", "vehicle", request, failed);
                check(e != null, "capture on: every failed attempt is an entry");
                RouteCapture.INSTANCE.append(dir, e);
            }
            RouteResult failed = new RouteResult(4, null, "no road near the start", 40, "aap-route", false);
            check(RouteCapture.INSTANCE.record(true, false, 0, "typed", "typed", request, failed) == null,
                "a request not for the destination is not");
            List<RouteCapture.Entry> back = RouteCapture.INSTANCE.read(RouteCapture.INSTANCE.exportFrom(dir));
            check(back.size() == 3, "three failed attempts, three entries: " + back.size());
            for (int i = 0; i < 3; i++) {
                RouteCapture.Entry e = back.get(i);
                check(e.getAtMs() == i * 10_000L && e.getOrigin().equals("retry") && "no road near the start".equals(e.getError()),
                    "each with its time and failure");
            }
        } finally {
            deleteTree(dir);
        }
    }

    private static void replayOpensTheMapsThePhoneWould() throws Exception {
        File dir = Files.createTempDirectory("route-replay-maps").toFile();
        try {
            for (String name : List.of("Us_texas_austin_northamerica.obf", "GERMANY_BERLIN_EUROPE.OBF", ".Hidden_europe.obf",
                    "World_basemap.obf", "Us_texas.srtmf.obf", "France_europe.wiki.obf", "Spain_europe.obf.download", "notes.txt")) {
                Files.write(new File(dir, name).toPath(), obf(2, 2));
            }
            // A newer format, whole (its closing version matches), one cut short, and one not a map.
            Files.write(new File(dir, "Newer_europe.obf").toPath(), obf(3, 3));
            Files.write(new File(dir, "Cut_europe.obf").toPath(), obf(2, 1));
            Files.writeString(new File(dir, "Text_europe.obf").toPath(), "x", StandardCharsets.UTF_8);
            check(new File(dir, "Folder_europe.obf").mkdir(), "(a folder named as a map made)");
            List<String> names = RouteReplay.mapFiles(dir).stream().map(File::getName).collect(Collectors.toList());
            check(names.equals(List.of("GERMANY_BERLIN_EUROPE.OBF", "Us_texas_austin_northamerica.obf")),
                "upper case read; hidden, newer, cut short, unreadable, excluded and folders not: " + names);
        } finally {
            deleteTree(dir);
        }
    }

    /** The smallest map: its opening version (field 1) and closing version (field 32), nothing else. */
    private static byte[] obf(int version, int confirm) {
        return new byte[] {0x08, (byte) version, (byte) 0x80, 0x02, (byte) confirm};
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        file.delete();
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError("route capture: " + what);
        passed++;
    }
}
