// The phone search screen's own rules (docs/phone-app.md, "Search"): how its filters combine
// and what search they make, what it says when there is nothing to list, and how a result reads.
// What each search finds is SearchMatchTest's.
import java.time.ZoneId;
import java.util.List;
import com.jw6ventures.headlink.AheadCorridor;
import com.jw6ventures.headlink.MatchQuality;
import com.jw6ventures.headlink.ObfPoi;
import com.jw6ventures.headlink.PoiKind;
import com.jw6ventures.headlink.ResultType;
import com.jw6ventures.headlink.Route;
import com.jw6ventures.headlink.SavedPlace;
import com.jw6ventures.headlink.SearchArea;
import com.jw6ventures.headlink.SearchFilters;
import com.jw6ventures.headlink.SearchNote;
import com.jw6ventures.headlink.SearchPoints;
import com.jw6ventures.headlink.SearchRequest;
import com.jw6ventures.headlink.SearchRow;
import com.jw6ventures.headlink.SearchWhere;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.Suggestion;
import com.jw6ventures.headlink.SuggestionKind;
import kotlin.Pair;

public final class SearchFiltersTest {
    private static final ZoneId UTC = ZoneId.of("UTC");
    /** Thursday 1 January 1970, 12:00. */
    private static final long NOON = 12 * 3_600_000L;
    private static final SearchFilters NONE = SearchFilters.Companion.getNONE();
    private static final Pair<Double, Double> HERE = new Pair<>(30.0, -97.0);
    private static final Pair<Double, Double> THERE = new Pair<>(31.0, -98.0);
    private static final List<SavedPlace> SAVED = List.of(new SavedPlace("Home", 30.1, -97.1, false));
    private static int passed;

    public static void main(String[] args) {
        combining();
        where();
        distance();
        notes();
        rows();
        System.out.println("jni-host-test: ok " + passed + " search filter checks");
    }

    private static void combining() {
        SearchRequest plain = request(NONE, "main st", points(null));
        check(plain.getText().equals("main st") && plain.getType() == null && plain.getCategory() == null
            && plain.getMaxMetres() == null && plain.getOpenAt() == null && plain.getSaved() == SAVED, "no filter asks for everything");
        check(plain.getLimit() > 8 && plain.getEnough() > 8, "and for more than eight");
        check(!NONE.getAny(), "nothing chosen is nothing to clear");

        SearchFilters gasOpen = NONE.withCategory(PoiKind.GAS).withOpenNow(true);
        SearchRequest r = request(gasOpen.withType(ResultType.PLACES), " shell ", points(null));
        check(r.getText().equals("shell") && r.getCategory() == PoiKind.GAS && r.getOpenAt() == NOON && r.getType() == ResultType.PLACES,
            "type, category and hours together");
        check(gasOpen.getAny() && gasOpen.getListsPlaces(), "a category lists places by itself");
        check(request(gasOpen, "ab", points(null)).getText().isEmpty(), "text too short to search is no text");

        SearchFilters addresses = gasOpen.withType(ResultType.ADDRESSES);
        check(addresses.getCategory() == null && !addresses.getOpenNow(), "an address has no category or hours");
        check(addresses.withCategory(PoiKind.FOOD).getType() == null, "a category lets go of a type that has none");
        check(addresses.withOpenNow(true).getType() == null, "and so do hours");
        check(gasOpen.withType(ResultType.PLACES).withCategory(null).getType() == ResultType.PLACES, "the type stays when a category goes");
        check(!gasOpen.toString().contains("97") && !points(null).toString().contains("97"), "nothing of where in text");
    }

    private static void where() {
        SearchArea near = request(NONE, "", points(null)).getArea();
        check(near instanceof SearchArea.Around a && a.getLatitude() == 30.0 && a.getLongitude() == -97.0, "near me at first");
        check(request(NONE, "", new SearchPoints(null, null, null)).getArea() instanceof SearchArea.Anywhere, "anywhere with no position");

        SearchArea.Town town = new SearchArea.Town("Austin", 30.27, -97.74);
        check(request(at(SearchWhere.TOWN, town), "", points(null)).getArea() == town, "in a town");

        SearchFilters atEnd = at(SearchWhere.NEAR_DESTINATION, null);
        check(request(atEnd, "", points(null)).getArea() instanceof SearchArea.Around a && a.getLatitude() == 31.0, "near the destination");
        SearchArea.AlongRoute route = new SearchArea.AlongRoute(new AheadCorridor(
            new Route(new double[] {30, 30.1}, new double[] {-97, -97}, 11_000, 600, new int[0], new int[0], new int[0]), 0, 1e9), 800);
        SearchFilters along = at(SearchWhere.ALONG_ROUTE, null);
        check(request(along, "", points(route)).getArea() == route, "along the route");
        check(along.fitting(points(null)).equals(NONE), "a route that is gone is near me again");
        check(along.fitting(points(route)).equals(along), "one that is not stays");
        check(atEnd.fitting(new SearchPoints(HERE, null, null)).equals(NONE), "and so for the destination");
    }

    private static void distance() {
        check(Math.abs(SearchFilters.Companion.metres(5, SpeedUnit.MPH) - 8046.72) < 0.01, "five miles");
        check(SearchFilters.Companion.metres(10, SpeedUnit.KMH) == 10_000.0, "ten kilometres");
        check(!SearchFilters.Companion.distances(SpeedUnit.MPH).equals(SearchFilters.Companion.distances(SpeedUnit.KMH)), "round in either unit");
    }

    private static void notes() {
        SearchFilters gas = NONE.withCategory(PoiKind.GAS);
        check(NONE.note(0, "main", false, points(null)) == SearchNote.NO_MAPS && NONE.note(3, "", false, points(null)) == SearchNote.NO_MAPS,
            "no maps is said over saved places too");
        check(NONE.note(0, "", true, points(null)) == SearchNote.START && NONE.note(0, "ma", true, points(null)) == SearchNote.START, "nothing typed yet");
        check(NONE.note(2, "", true, points(null)) == null && gas.note(2, "main", true, points(null)) == null, "results speak for themselves");
        check(NONE.note(0, "main", true, points(null)) == SearchNote.NOTHING, "nothing found");
        check(gas.note(0, "", true, points(null)) == SearchNote.NOTHING_FILTERED, "nothing found with filters");
        check(gas.withOpenNow(true).note(0, "", true, points(null)) == SearchNote.NOTHING_OPEN, "and with hours, which few places have");

        SearchPoints lost = new SearchPoints(null, null, null);
        SearchFilters near = new SearchFilters(null, null, SearchWhere.NEAR_ME, null, 1_000.0, false);
        check(!near.measures(lost) && near.note(0, "", true, lost) == SearchNote.NO_LOCATION, "a limit with nothing to measure from says so");
        check(near.fitting(lost).equals(near), "and is not dropped behind the driver's back");
        check(near.note(0, "main", true, points(null)) == SearchNote.NOTHING_FILTERED, "with a position it is a filter like others");
        check(NONE.note(0, "main", true, lost) == SearchNote.NOTHING, "without a limit no position is needed");
        SearchFilters inTown = new SearchFilters(null, null, SearchWhere.TOWN, new SearchArea.Town("Austin", 30.27, -97.74), 1_000.0, false);
        check(inTown.measures(lost) && inTown.note(0, "", true, lost) != SearchNote.NO_LOCATION, "a town is something to measure from");
    }

    private static void rows() {
        SearchRow address = row(new Suggestion("1100 Congress Avenue, Austin", "Downtown", 30, -97, SuggestionKind.CLOSEST, "a.obf",
            MatchQuality.NEAREST_NUMBER, "1101 Congress Avenue", "1101 isn't in the map.", 3218.7, null));
        check(address.getTitle().equals("1100 Congress Avenue") && address.getSecondary().equals("Austin · Downtown"), "an address over its town");
        check(address.getDistance().equals("2.0 mi") && "1101 isn't in the map.".equals(address.getCallOut()), "how far, and why it isn't exact");
        check(address.getHours() == null, "an address has no hours");

        SearchRow open = row(gas("Mo-Su 08:00-20:00"));
        check("Open now".equals(open.getHours()) && open.getCallOut() == null, "open: " + open.getHours());
        check(open.getTitle().equals("Smith, Jones") && open.getSecondary().equals("Gas station"), "a place keeps its commas");
        check("Closed now".equals(row(gas("Mo-Su 13:00-20:00")).getHours()), "closed");
        check(row(gas(null)).getHours() == null && row(gas("by appointment")).getHours() == null, "hours not known are not said");
        check(open.getDistance().isEmpty(), "no distance without a position");
        check(!address.toString().contains("Congress"), "nothing of the result in text");
    }

    private static Suggestion gas(String hours) {
        ObfPoi poi = new ObfPoi(1, 30, -97, "Smith, Jones", null, "transportation", "fuel", PoiKind.GAS, null, hours, "a.obf");
        return new Suggestion("Smith, Jones", "gas station", 30, -97, SuggestionKind.POI, "a.obf", MatchQuality.DIRECT, "", "", null, poi);
    }

    private static SearchRow row(Suggestion s) {
        return SearchRow.Companion.of(s, SpeedUnit.MPH, NOON, UTC, Wording.WORDS);
    }

    private static SearchFilters at(SearchWhere where, SearchArea.Town town) {
        return new SearchFilters(null, null, where, town, null, false);
    }

    private static SearchPoints points(SearchArea.AlongRoute route) {
        return new SearchPoints(HERE, THERE, route);
    }

    private static SearchRequest request(SearchFilters filters, String text, SearchPoints points) {
        return filters.request(text, points, SAVED, NOON, UTC);
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        passed++;
    }
}
