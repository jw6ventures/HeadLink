// A destination search while another thread is still reading the maps' names, as when the search
// screen opens or the voice assistant starts (docs/navigation.md, "OsmAnd maps: search and
// places"): every healthy file is searched, what is known comes without waiting for the
// places, and a search no longer wanted stops waiting. Over synthetic FakeMaps.
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import com.jw6ventures.headlink.AddressSearch;
import com.jw6ventures.headlink.CityType;
import com.jw6ventures.headlink.ObfCity;
import com.jw6ventures.headlink.ObfSource;
import com.jw6ventures.headlink.SearchArea;
import com.jw6ventures.headlink.SearchRequest;
import com.jw6ventures.headlink.Suggestion;

public final class SearchLoadingTest {
    private static final double LAT = 30.2747;
    private static final double LON = -97.7404;
    /** Far longer than any step takes: reached only when something is stuck. */
    private static final long STUCK_S = 30;
    private static int passed;

    public static void main(String[] args) throws Exception {
        noFileIsLostWhileNamesLoad();
        placesBeingReadHoldNothingElseUp();
        System.out.println("jni-host-test: ok " + passed + " search loading checks");
    }

    /** Reading ahead and searching at once, over files with enough towns for the two to overlap. */
    private static void noFileIsLostWhileNamesLoad() throws Exception {
        for (int run = 0; run < 25; run++) {
            List<ObfSource> files = new ArrayList<>();
            for (int i = 0; i < 4; i++) files.add(manyTowns(i));
            AddressSearch search = new AddressSearch(() -> files);
            CyclicBarrier together = new CyclicBarrier(2);
            CompletableFuture<Void> warming = CompletableFuture.runAsync(() -> {
                await(together);
                search.warm(LAT, LON, () -> false);
            });
            await(together);
            List<Suggestion> found = search.search(request("Zebra St"), () -> false, null);
            warming.get(STUCK_S, TimeUnit.SECONDS);
            check(search.getStats().snapshot().getSourcesFailed() == 0, "no healthy file is taken for a broken one, run " + run);
            check(found.size() == files.size(), "the street is found in every file, run " + run + ": " + found.size());
        }
    }

    private static void placesBeingReadHoldNothingElseUp() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        FakeMap map = FakeMap.texas();
        map.onPlaces = () -> {
            reading.countDown();
            await(finish);
        };
        AddressSearch search = new AddressSearch(() -> List.of(map));
        CompletableFuture<Void> warming = CompletableFuture.runAsync(() -> search.warm(LAT, LON, () -> false));
        check(reading.await(STUCK_S, TimeUnit.SECONDS), "the places are being read");

        CompletableFuture<List<Suggestion>> soFar = new CompletableFuture<>();
        AtomicBoolean unwanted = new AtomicBoolean();
        CompletableFuture<List<Suggestion>> whole = CompletableFuture.supplyAsync(() ->
            search.search(request("Main St"), unwanted::get, found -> {
                soFar.complete(found);
                return kotlin.Unit.INSTANCE;
            }));
        check(soFar.get(STUCK_S, TimeUnit.SECONDS).stream().anyMatch(x -> x.getLabel().equals("Main Street, Austin")),
            "streets are told meanwhile");
        check(!whole.isDone(), "the whole answer waits for the places");
        unwanted.set(true);
        check(whole.get(STUCK_S, TimeUnit.SECONDS).isEmpty() && finish.getCount() == 1, "a search overtaken stops waiting for them");

        finish.countDown();
        warming.get(STUCK_S, TimeUnit.SECONDS);
        check(!search.search(request("Torchy"), () -> false, null).isEmpty(), "and once read they are found");
        check(map.placeReads.get() == 1, "read once for both");
    }

    private static FakeMap manyTowns(int file) {
        FakeMap map = new FakeMap("Us_texas_" + file + "_northamerica.obf");
        for (int i = 0; i < 1_500; i++) {
            double lat = 30.0 + i * 0.0005;
            map.street(map.city("Town" + file + "x" + i, CityType.VILLAGE, lat, -97.7), "Main Street", lat, -97.7);
        }
        ObfCity last = map.city("Last" + file, CityType.VILLAGE, 30.99, -97.7);
        map.street(last, "Zebra Street", 30.99, -97.7 - file * 0.1);
        return map;
    }

    private static SearchRequest request(String text) {
        return new SearchRequest(text, new SearchArea.Around(LAT, LON), null, null, null, null, ZoneId.of("UTC"), List.of(), 100, 25);
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(STUCK_S, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(STUCK_S, TimeUnit.SECONDS)) throw new AssertionError("stuck");
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        passed++;
    }
}
