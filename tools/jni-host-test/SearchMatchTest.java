// What a destination search does when the name typed is not in the map as typed, is far away,
// or is a place (docs/navigation.md, "OsmAnd maps: search and places"): similar street, town
// and place names and what they say of themselves, streets in every loaded town, places next
// to addresses, the kinds of place, and every filter of the phone's search screen. Over the
// synthetic FakeMap; with OBF_DIR given, over the real Texas files there too, with host timings.
import java.io.File;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import com.jw6ventures.headlink.AddressSearch;
import com.jw6ventures.headlink.AheadCorridor;
import com.jw6ventures.headlink.CityType;
import com.jw6ventures.headlink.MatchQuality;
import com.jw6ventures.headlink.ObfCity;
import com.jw6ventures.headlink.ObfFile;
import com.jw6ventures.headlink.ObfPoi;
import com.jw6ventures.headlink.ObfSource;
import com.jw6ventures.headlink.PoiKind;
import com.jw6ventures.headlink.ResultType;
import com.jw6ventures.headlink.Route;
import com.jw6ventures.headlink.SavedPlace;
import com.jw6ventures.headlink.SearchArea;
import com.jw6ventures.headlink.SearchRequest;
import com.jw6ventures.headlink.Spelling;
import com.jw6ventures.headlink.Suggestion;
import com.jw6ventures.headlink.SuggestionKind;

public final class SearchMatchTest {
    private static int passed;

    /** Downtown Austin, where the phone is. */
    private static final double LAT = 30.2747;
    private static final double LON = -97.7404;
    private static final SearchArea HERE = new SearchArea.Around(LAT, LON);

    /** Sunday 27 December 2026, noon in Texas. */
    private static final long SUNDAY_NOON = 1_798_394_400_000L;
    private static final ZoneId TEXAS = ZoneId.of("America/Chicago");

    public static void main(String[] args) throws Exception {
        spellingCountsEdits();
        aMisspelledStreetIsOfferedAsSimilar();
        aDirectMatchIsNeverMarked();
        aMisspelledTownAndPlace();
        aSimilarNameKeepsToTheTownNamed();
        aRoadNumberIsNotASpelling();
        aStreetInAnyTownIsFound();
        placesComeWithAddresses();
        placesWidenOutward();
        aKindOfPlaceNeedsNoName();
        aPlaceInANamedTown();
        savedPlacesComeFirst();
        savedPlacesMatchShortStreetWords();
        aBusStopIsNotThePlace();
        theFiltersNarrow();
        aTownHoldsEveryKindOfResult();
        whatIsOutOfReachTakesNoPlace();
        aDistanceNeedsAPosition();
        openNowLeavesOutUnknownHours();
        alongTheRoute();
        unfinishedAnswersComeWhileNamesAreRead();
        String dir = args.length > 0 ? args[0] : "";
        File[] maps = dir.isEmpty() ? null : new File(dir).listFiles((d, n) -> n.startsWith("Us_texas_") && n.endsWith(".obf"));
        if (maps != null && maps.length > 0) theRealFiles(maps);
        System.out.println("jni-host-test: ok " + passed + " search match checks"
            + (maps != null && maps.length > 0 ? "" : " (real-file checks skipped: need OBF_DIR with Us_texas_*.obf)"));
    }

    // ---- similar names ---------------------------------------------------------------------

    private static void spellingCountsEdits() {
        check(Spelling.INSTANCE.distance("kongress", "congress", 2) == 1, "one letter changed");
        check(Spelling.INSTANCE.distance("congres", "congress", 2) == 1, "one dropped");
        check(Spelling.INSTANCE.distance("autsin", "austin", 2) == 1, "two swapped are one edit");
        check(Spelling.INSTANCE.distance("elm", "oak", 1) == 2, "more than the limit is the limit and one");
        check(Spelling.INSTANCE.distance("", "ab", 2) == 2, "from nothing");
        check(Spelling.INSTANCE.allowance(3) == 0 && Spelling.INSTANCE.allowance(4) == 1 && Spelling.INSTANCE.allowance(8) == 2,
            "short names allow less");
    }

    private static void aMisspelledStreetIsOfferedAsSimilar() {
        AddressSearch s = engine(FakeMap.texas());
        for (String typed : new String[] {"Kongress Ave", "Congres Avenue", "Congress Avnue"}) {
            Suggestion top = first(ask(s, typed), typed);
            check(top.getLabel().equals("Congress Avenue, Austin") && top.getMatch() == MatchQuality.SIMILAR_NAME,
                "'" + typed + "' offers Congress Avenue as a near match: " + show(ask(s, typed)));
            check(top.getReason().equals("Closest street name to '" + typed + "'.") && top.getAsked().equals(typed),
                "and says why: " + top.getReason());
        }
        Suggestion top = first(ask(s, "1100 Kongress Ave"), "with a number");
        check(top.getLabel().equals("1100 Congress Avenue, Austin") && top.getMatch() == MatchQuality.SIMILAR_NAME
            && top.getAsked().equals("1100 Kongress Ave"), "a number that is there is still a near match: " + top.getReason());
        top = first(ask(s, "1101 Kongress Ave"), "with a number that isn't there");
        check(top.getMatch() == MatchQuality.SIMILAR_NAME
            && top.getReason().equals("Closest street name to 'Kongress Ave'. No 1101 on this street. Nearest is 1099."),
            "both reasons are given: " + top.getReason());
        check(ask(s, "Qwertyuiop Blvd").isEmpty(), "nothing like it is nothing");
    }

    private static void aDirectMatchIsNeverMarked() {
        AddressSearch s = engine(FakeMap.texas());
        for (String typed : new String[] {"Congress Ave", "1100 Congress Ave", "Austin", "78701", "HEB", "Torchy", "gas", "Main"}) {
            for (Suggestion x : ask(s, typed)) {
                boolean direct = x.getMatch() == MatchQuality.DIRECT;
                check(direct && x.getReason().isEmpty() && x.getAsked().isEmpty(), "'" + typed + "' is direct: " + show(List.of(x)));
            }
        }
        check(first(ask(s, "Congress Ave"), "direct").getLabel().equals("Congress Avenue, Austin"), "Congress Ave is Congress Avenue");
        for (String typed : new String[] {"1101 Congress Ave", "123 Oak Ln Austin", "5 Quiet Trl", "Kongress Ave", "Walmrt"}) {
            for (Suggestion x : ask(s, typed)) {
                check(x.isDirect() == x.getReason().isEmpty() && x.isDirect() == x.getAsked().isEmpty(),
                    "'" + typed + "': the marker and the reason go together: " + show(List.of(x)));
            }
        }
        Suggestion nearest = first(ask(s, "1101 Congress Ave"), "nearest number");
        check(nearest.getMatch() == MatchQuality.NEAREST_NUMBER && nearest.getReason().startsWith("No 1101 on this street. Nearest is "),
            "a house number has its own: " + nearest.getReason());
    }

    private static void aMisspelledTownAndPlace() {
        AddressSearch s = engine(FakeMap.texas());
        Suggestion top = first(ask(s, "Autsin"), "a town");
        check(top.getKind() == SuggestionKind.CITY && top.getLabel().equals("Austin") && top.getMatch() == MatchQuality.SIMILAR_NAME
            && top.getReason().equals("Closest town name to 'Autsin'."), "a town: " + show(ask(s, "Autsin")));
        top = first(ask(s, "1100 Congress Ave, Autsin"), "a street in one");
        check(top.getLabel().equals("1100 Congress Avenue, Austin") && top.getReason().equals("Closest town name to 'Autsin'."),
            "a street in a misspelled town: " + show(List.of(top)));
        top = first(ask(s, "Walmrt"), "a place");
        check(top.getKind() == SuggestionKind.POI && top.getLabel().startsWith("Walmart") && top.getMatch() == MatchQuality.SIMILAR_NAME
            && top.getReason().equals("Closest place name to 'walmrt'."), "a place: " + show(List.of(top)));
        check(ask(s, "HEV").stream().noneMatch(x -> x.getLabel().equals("H-E-B")), "three letters are too few to guess from");
    }

    private static void aSimilarNameKeepsToTheTownNamed() {
        AddressSearch s = engine(FakeMap.texas());
        check(ask(s, "1100 Congress Ave, Round Rock").stream().noneMatch(x -> x.getLabel().contains("Austin")),
            "the same street in another town is not offered");
        check(ask(s, "Kongress Ave, Round Rock").stream().noneMatch(x -> x.getLabel().contains("Austin")), "nor one like it");
        Suggestion top = first(ask(s, "Mian Street, Round Rock"), "in the town");
        check(top.getLabel().equals("Main Street, Round Rock") && top.getMatch() == MatchQuality.SIMILAR_NAME, "similar, there: " + show(List.of(top)));
    }

    private static void aRoadNumberIsNotASpelling() {
        AddressSearch s = engine(FakeMap.texas());
        check(ask(s, "FM 1432").stream().noneMatch(x -> x.getLabel().contains("1431")), "FM 1432 is not nearly FM 1431");
    }

    // ---- farther and wider -----------------------------------------------------------------

    private static void aStreetInAnyTownIsFound() {
        FakeMap f = FakeMap.texas();
        // Eight towns nearer the phone than the one that has the street.
        for (int i = 0; i < 8; i++) f.city("Nearby " + (char) ('A' + i), CityType.VILLAGE, 30.30 + i * 0.01, -97.74);
        ObfCity far = f.city("Farville", CityType.VILLAGE, 31.40, -96.20);
        f.street(far, "Bluebonnet Trail", 31.401, -96.201, FakeMap.house("12", 31.4011, -96.2011));
        f.street(far, "Main Street", 31.402, -96.202);
        AddressSearch s = engine(f);
        Suggestion top = first(ask(s, "12 Bluebonnet Trail"), "a far street");
        check(top.getLabel().equals("12 Bluebonnet Trail, Farville") && top.isDirect(), "found with no town typed: " + show(List.of(top)));
        List<Suggestion> r = everything(s, "Main St");
        check(r.get(0).getLabel().equals("Main Street, Austin"), "the nearest first: " + show(r));
        check(labels(r).indexOf("Main Street, Round Rock") < labels(r).indexOf("Main Street, Farville")
            && labels(r).contains("Main Street, Farville"), "then by distance, the far ones too: " + show(r));
        check(everything(s, "Main St, Austin").stream().noneMatch(x -> x.getLabel().contains("Farville")), "a town typed still restricts");
        check(ask(s, "14 Bluebonnet Trail").get(0).getLabel().equals("12 Bluebonnet Trail, Farville"), "a nearest number, when the street is only there");
        f.street(far, "Congress Avenue", 31.403, -96.203, FakeMap.house("1103", 31.4031, -96.2031));
        s = engine(f);
        check(ask(s, "1101 Congress Ave").stream().noneMatch(x -> x.getLabel().contains("Farville")), "but not when it is here too");
        top = first(ask(s, "Bluebonet Trail"), "far and misspelled");
        check(top.getLabel().equals("Bluebonnet Trail, Farville") && !top.isDirect(), "a near match is looked for as far: " + show(List.of(top)));
    }

    private static void placesComeWithAddresses() {
        FakeMap f = FakeMap.texas();
        f.pois.add(shop(50, 30.28, -97.75, "Oak Lane Books", null));
        f.pois.add(shop(51, 30.28, -97.76, "Oak Lane", null));
        List<Suggestion> r = everything(engine(f), "Oak Lane");
        check(labels(r).contains("Oak Lane, Austin") && labels(r).contains("Oak Lane Books"), "a street and a business: " + show(r));
        check(labels(r).indexOf("Oak Lane, Round Rock") < labels(r).indexOf("Oak Lane"), "a direct address above as good a place: " + show(r));
        check(engine(f).suggest("123 Oak Lane", LAT, LON, 8, () -> false).stream().noneMatch(x -> x.getKind() == SuggestionKind.POI),
            "a house number asks for no place");
        f.pois.add(shop(52, 30.29, -97.75, "7-Eleven", null));
        check(first(ask(engine(f), "7 eleven"), "7-Eleven").getLabel().equals("7-Eleven"), "but a name that starts with one is found");
    }

    private static void placesWidenOutward() {
        FakeMap f = FakeMap.texas();
        f.pois.add(shop(61, 30.28, LON, "Congress Avenue Grocery", null));
        check(ask(engine(f), "Congres Avenue").stream().noneMatch(Suggestion::isDirect),
            "only the last word may be half typed; an earlier one is misspelled");
        f.pois.add(shop(60, 30.5447, LON, "Hill Country Outfitters", null)); // 30 km north
        AddressSearch s = engine(f);
        Suggestion top = first(ask(s, "Hill Country Outfitters"), "30 km away");
        check(top.getLabel().equals("Hill Country Outfitters") && Math.abs(top.getMetres() - 30_000) < 300, "found, with its distance: " + top.getMetres());
        List<Suggestion> r = ask(s, "HEB");
        check(r.get(0).getLabel().equals("H-E-B") && r.get(0).isDirect(), "HEB is H-E-B: " + show(r));
        check(ask(s, "Torchys Tacos").size() == 1, "a voice search stops at the nearest ring that has one: " + show(ask(s, "Torchys Tacos")));
        check(everything(s, "Torchys Tacos").size() == 2, "the phone's goes on");
    }

    private static void aKindOfPlaceNeedsNoName() {
        FakeMap f = FakeMap.texas();
        f.pois.add(gas(70, 30.40, LON, "Far Fuel", null));
        f.pois.add(gas(71, 30.28, LON, "Near Fuel", null));
        f.pois.add(gas(72, 30.29, LON, "", null));
        AddressSearch s = engine(f);
        for (String typed : new String[] {"gas", "Gas Station", "nearest gas station", "the nearest gas station", "gas near me"}) {
            List<Suggestion> r = ask(s, typed);
            check(r.size() == 3 && r.get(0).getLabel().equals("Near Fuel") && r.get(1).getLabel().equals("Gas station")
                && r.get(2).getLabel().equals("Far Fuel"), "'" + typed + "' lists fuel, nearest first: " + show(r));
        }
        check(ask(s, "food").stream().allMatch(x -> x.getPoi().getKind() == PoiKind.FOOD) && !ask(s, "food").isEmpty(), "food");
        check(ask(s, "shops").stream().allMatch(x -> x.getPoi().getKind() == PoiKind.SHOP) && !ask(s, "shops").isEmpty(), "shops");
        check(first(ask(s, "nearest HEB"), "nearest").getLabel().equals("H-E-B"), "'nearest' is not part of a name");
    }

    private static void aPlaceInANamedTown() {
        FakeMap f = FakeMap.texas();
        f.pois.add(gas(80, 30.656, -97.002, "Rockdale Fuel", null));
        f.pois.add(gas(81, 30.28, LON, "Near Fuel", null));
        AddressSearch s = engine(f);
        List<Suggestion> r = ask(s, "Walmart Rockdale");
        check(r.size() == 2 && r.get(0).getLabel().startsWith("Walmart"), "a place, then its town: " + show(r));
        // A Walmart by the driver too: the town typed, though misspelled, is where one is wanted.
        f.pois.add(shop(82, 30.28, LON, "Walmart", null));
        s = engine(f);
        for (String typed : new String[] {"Walmart Rokdale", "Walmart, Rokdale", "Walmart in Rokdale"}) {
            r = ask(s, typed);
            check(r.size() == 2 && r.stream().allMatch(x -> x.getLongitude() > -97.1 && x.getMatch() == MatchQuality.SIMILAR_NAME
                && x.getReason().equals("In Rockdale, the closest town name to 'Rokdale'.")), "'" + typed + "' is in the town like it: " + show(r));
        }
        r = ask(s, "Walmrt Rokdale");
        check(r.size() == 2 && r.stream().allMatch(x -> x.getLongitude() > -97.1 && x.getMatch() == MatchQuality.SIMILAR_NAME
            && x.getReason().equals("Closest place name to 'walmrt, Rokdale'.")), "both misspelled, still in that town: " + show(r));
        check(ask(s, "Walmart").get(0).getLatitude() == 30.28, "with no town, the nearest");
        r = ask(s, "gas station in Rockdale");
        check(r.size() == 1 && r.get(0).getLabel().equals("Rockdale Fuel"), "and a kind: " + show(r));
    }

    // ---- the driver's own, and filters -----------------------------------------------------

    private static void savedPlacesMatchShortStreetWords() {
        AddressSearch s = engine(FakeMap.texas());
        String full = "1100 North Congress Avenue, Austin";
        String brief = "1100 N Congress Ave, Austin";
        Ask a = new Ask("");
        for (String name : new String[] {full, brief}) {
            a.saved = List.of(new SavedPlace(name, 30.30, -97.70, true));
            for (String typed : new String[] {full, brief, "1100 N Congress Avenue Austin", "1100 North Congress Ave Aus", "N Congress Ave"}) {
                a.text = typed;
                check(a.of(s).stream().anyMatch(x -> x.getKind() == SuggestionKind.RECENT), "'" + typed + "' finds the recent '" + name + "'");
            }
            a.text = "1100 S Congress Ave";
            check(a.of(s).stream().noneMatch(x -> x.getKind() == SuggestionKind.RECENT), "another direction doesn't");
        }
        a.saved = List.of(new SavedPlace("Walmart", 30.30, -97.70, false));
        a.text = "West";
        check(a.of(s).stream().noneMatch(x -> x.getKind() == SuggestionKind.FAVORITE), "west, short for which is w, is not the start of Walmart");
    }

    private static void aBusStopIsNotThePlace() {
        FakeMap f = FakeMap.texas();
        f.pois.add(new ObfPoi(80, 30.28, LON, "Target", null, "transportation", "bus_stop", null, null, null, f.name));
        f.pois.add(shop(81, 30.45, LON, "Target Store", null));
        List<Suggestion> r = engine(f).suggest("Target", LAT, LON, 5, () -> false);
        check(labels(r).equals(List.of("Target Store", "Target")), "a stop near by doesn't end the search, nor come first: " + show(r));
    }

    private static void savedPlacesComeFirst() {
        AddressSearch s = engine(FakeMap.texas());
        List<SavedPlace> saved = List.of(new SavedPlace("Congress Ave office", 30.30, -97.70, false),
            new SavedPlace("Mum", 30.31, -97.71, false), new SavedPlace("Congress Avenue", 30.32, -97.72, true),
            new SavedPlace("Mum's", 30.31, -97.71, true));
        Ask a = new Ask("Congress Ave");
        a.saved = saved;
        List<Suggestion> r = a.of(s);
        check(r.get(0).getKind() != SuggestionKind.FAVORITE || r.get(0).getLabel().equals("Congress Ave office"), "saved: " + show(r));
        check(labels(r).contains("Congress Ave office") && labels(r).contains("Congress Avenue"), "favorites and recents are found: " + show(r));
        a.text = "Mum";
        r = a.of(s);
        check(r.size() == 1 && r.get(0).getKind() == SuggestionKind.FAVORITE, "a recent trip to a favorite is given once: " + show(r));
        a.text = "";
        check(a.of(s).size() == 3, "nothing typed lists them");
        a.type = ResultType.PLACES;
        check(a.of(s).isEmpty(), "but not under another type");
        FakeMap f = FakeMap.texas();
        f.pois.add(shop(90, 30.275, LON, "Gym", null));
        a = new Ask("gym");
        a.saved = List.of(new SavedPlace("Gym", 30.40, -97.70, false));
        r = a.of(engine(f));
        check(r.size() == 2 && r.get(0).getKind() == SuggestionKind.FAVORITE, "above a map result as good, though farther: " + show(r));
    }

    private static void aTownHoldsEveryKindOfResult() {
        FakeMap f = FakeMap.texas();
        // The same first word on a town and a ZIP code by Rockdale and by Austin.
        f.city("Milano", CityType.VILLAGE, 30.70, -96.95);
        f.city("Milam", CityType.CITY, 30.30, -97.70);
        f.city("76567", CityType.POSTCODE, 30.655, -97.00);
        f.city("76599", CityType.POSTCODE, 30.30, -97.70);
        for (int i = 0; i < 10; i++) f.city("Mil" + (char) ('a' + i), CityType.CITY, 31.2 + i * 0.01, -98.5);
        AddressSearch s = engine(f);
        Ask a = new Ask("");
        a.area = new SearchArea.Town("Rockdale", 30.6555, -97.0014);
        a.saved = List.of(new SavedPlace("Mill here", 30.66, -97.00, false), new SavedPlace("Mill Austin", 30.28, LON, false),
            new SavedPlace("Mill trip here", 30.65, -97.01, true), new SavedPlace("Mill trip Austin", 30.29, LON, true));
        check(new java.util.HashSet<>(labels(a.of(s))).equals(java.util.Set.of("Mill here", "Mill trip here")), "saved places, nothing typed: " + show(a.of(s)));
        a.text = "mil";
        check(new java.util.HashSet<>(labels(a.of(s))).equals(java.util.Set.of("Mill here", "Mill trip here", "Milano")),
            "saved places and towns by name, the far ones not crowding out the near: " + show(a.of(s)));
        a.text = "765";
        check(labels(a.of(s)).equals(List.of("76567")), "ZIP codes: " + show(a.of(s)));
        a.text = "Austin";
        check(a.of(s).isEmpty(), "nothing of another town: " + show(a.of(s)));
        a.text = "Main St";
        check(labels(a.of(s)).equals(List.of("Main Street, Rockdale")), "streets as before: " + show(a.of(s)));
    }

    /** A limit on how many are shown or looked in counts those within reach alone. */
    private static void whatIsOutOfReachTakesNoPlace() {
        FakeMap f = FakeMap.texas();
        ObfCity milano = f.city("Milano", CityType.VILLAGE, 30.70, -96.98);
        f.street(milano, "Main Street", 30.70, -96.98, FakeMap.house("5", 30.70, -96.98));
        // Larger and as like the name typed, but 21 km from Rockdale: near enough for their streets to run into reach.
        for (char c = 'a'; c <= 'j'; c++) {
            ObfCity city = f.city("Milan" + c, CityType.CITY, 30.8455, -97.0014);
            f.street(city, "Main Street", 30.8455, -97.0014, FakeMap.house("5", 30.8455, -97.0014));
        }
        // ZIP codes with their own point in Rockdale and all their streets in Austin, and one the other way about.
        for (int i = 0; i < 10; i++) f.street(f.city("7650" + i, CityType.POSTCODE, 30.6555, -97.0014), "Main Street", 30.28, LON);
        f.street(f.city("76567", CityType.POSTCODE, 30.8455, -97.0014), "Main Street", 30.6560, -97.0030);
        // A larger town of Milano's name, across the state.
        f.city("Milano", CityType.CITY, 31.4, -98.9);
        AddressSearch s = engine(f);
        Ask a = new Ask("mil");
        a.area = new SearchArea.Town("Rockdale", 30.6555, -97.0014);
        check(labels(a.of(s)).equals(List.of("Milano")), "a town by the start of its name: " + show(a.of(s)));
        a.text = "Milanp";
        check(labels(a.of(s)).equals(List.of("Milano")) && !a.of(s).get(0).isDirect(), "misspelled: " + show(a.of(s)));
        a.text = "765";
        check(labels(a.of(s)).equals(List.of("76567")), "a ZIP code, by where its streets are: " + show(a.of(s)));
        a.area = new SearchArea.Town("Milano", 30.70, -96.98);
        a.text = "Main St, Mil";
        check(labels(a.of(s)).equals(List.of("Main Street, Milano")), "a street of the town searched: " + show(a.of(s)));

        a.area = new SearchArea.Around(30.6555, -97.0014);
        a.metres = 10_000.0;
        a.text = "mil";
        check(labels(a.of(s)).equals(List.of("Milano")), "a town within a distance: " + show(a.of(s)));
        for (String typed : new String[] {"Main St, Mil", "Main St, Milanp"}) {
            a.text = typed;
            check(labels(a.of(s)).equals(List.of("Main Street, Milano")), "'" + typed + "', a street in one: " + show(a.of(s)));
        }
        a.text = "5 Main St, Mil";
        check(labels(a.of(s)).equals(List.of("5 Main Street, Milano")), "and a number on it: " + show(a.of(s)));
        a.text = "Walmart Milanp";
        check(a.of(s).size() == 2 && a.of(s).stream().allMatch(x -> x.getReason().startsWith("In Milano, ")), "a place in one: " + show(a.of(s)));
        a.text = "Walmart Milano";
        check(a.of(s).size() == 2 && a.of(s).get(0).isDirect(), "of two towns of one name, the one in reach: " + show(a.of(s)));
    }

    private static void aDistanceNeedsAPosition() {
        AddressSearch s = engine(FakeMap.texas());
        List<SavedPlace> saved = List.of(new SavedPlace("Austin home", 30.28, LON, false));
        for (String typed : new String[] {"", "Austin", "Main St", "1100 Congress Ave", "Torchy", "78701", "gas"}) {
            Ask a = new Ask(typed);
            a.saved = saved;
            a.area = SearchArea.Anywhere.INSTANCE;
            a.metres = 1_000.0;
            check(a.of(s).isEmpty(), "'" + typed + "' within a distance of nowhere is nothing: " + show(a.of(s)));
        }
        Ask a = new Ask("Main St");
        a.area = new SearchArea.Town("Rockdale", 30.6555, -97.0014);
        a.metres = 1_000.0;
        check(labels(a.of(s)).equals(List.of("Main Street, Rockdale")), "a town is a position: " + show(a.of(s)));
    }

    private static void theFiltersNarrow() {
        FakeMap f = FakeMap.texas();
        f.pois.add(gas(100, 30.28, LON, "Austin Fuel", null));
        f.pois.add(gas(101, 30.656, -97.002, "Rockdale Fuel", null));
        f.pois.add(shop(102, 30.28, LON, "Austin Books", null));
        AddressSearch s = engine(f);
        Ask a = new Ask("Austin");
        for (ResultType type : ResultType.values()) {
            a.type = type;
            check(a.of(s).stream().allMatch(x -> type.getKinds().contains(x.getKind())), type + " only: " + show(a.of(s)));
        }
        a.type = ResultType.ADDRESSES;
        check(first(a.of(s), "addresses").getLabel().equals("Austin Avenue, Austin"), "addresses: " + show(a.of(s)));
        a.type = null;
        a.kind = PoiKind.GAS;
        check(labels(a.of(s)).equals(List.of("Austin Fuel")), "a category with a name: " + show(a.of(s)));
        a.text = "";
        check(labels(a.of(s)).equals(List.of("Austin Fuel", "Rockdale Fuel")), "a category alone, nearest first: " + show(a.of(s)));
        a.metres = 20_000.0;
        check(labels(a.of(s)).equals(List.of("Austin Fuel")), "within a distance: " + show(a.of(s)));
        a.metres = null;
        a.area = new SearchArea.Town("Rockdale", 30.6555, -97.0014);
        check(labels(a.of(s)).equals(List.of("Rockdale Fuel")), "in a town: " + show(a.of(s)));
        check(a.of(s).get(0).getMetres() < 1_000, "measured from it");
        a.kind = null;
        a.text = "Main St";
        check(labels(a.of(s)).equals(List.of("Main Street, Rockdale")), "a street in it alone: " + show(a.of(s)));
        a.text = "Mian Street";
        check(labels(a.of(s)).equals(List.of("Main Street, Rockdale")) && !a.of(s).get(0).isDirect(), "misspelled too: " + show(a.of(s)));
        a.area = new SearchArea.Around(30.6555, -97.0014);
        a.text = "Main St";
        check(a.of(s).get(0).getLabel().equals("Main Street, Rockdale"), "around another point: " + show(a.of(s)));
    }

    private static void openNowLeavesOutUnknownHours() {
        FakeMap f = new FakeMap("Us_texas_test_northamerica.obf");
        f.pois.add(gas(110, 30.28, LON, "Always", "24/7"));
        f.pois.add(gas(111, 30.28, LON, "Weekdays", "Mo-Fr 08:00-17:00"));
        f.pois.add(gas(112, 30.28, LON, "Unknown", null));
        f.pois.add(gas(113, 30.28, LON, "Unreadable", "sunrise-sunset"));
        Ask a = new Ask("");
        a.openAt = SUNDAY_NOON;
        check(labels(a.of(engine(f))).equals(List.of("Always")), "open now, on a Sunday: " + show(a.of(engine(f))));
    }

    private static void alongTheRoute() {
        FakeMap f = FakeMap.texas();
        f.pois.add(gas(120, 30.40, -97.7404, "On The Way", null));
        f.pois.add(gas(121, 30.35, -97.7420, "Sooner", null));
        f.pois.add(gas(122, 30.35, -97.8000, "Off To The Side", null));
        f.pois.add(gas(123, 30.20, -97.7404, "Behind", null));
        double[] lats = new double[31];
        double[] lons = new double[31];
        for (int i = 0; i < lats.length; i++) {
            lats[i] = LAT + i * 0.01;
            lons[i] = LON;
        }
        AheadCorridor corridor = new AheadCorridor(
            new Route(lats, lons, 33_359, 1_500, new int[0], new int[0], new int[0]), 0.0, 40_000.0);
        Ask a = new Ask("");
        a.kind = PoiKind.GAS;
        a.area = new SearchArea.AlongRoute(corridor, 800.0);
        List<Suggestion> r = a.of(engine(f));
        check(labels(r).equals(List.of("Sooner", "On The Way")), "near the road ahead, in the order reached: " + show(r));
        check(Math.abs(r.get(1).getMetres() - 13_932) < 60, "the distance is along the road: " + r.get(1).getMetres());
    }

    private static void unfinishedAnswersComeWhileNamesAreRead() {
        AddressSearch s = engine(FakeMap.texas());
        AtomicInteger told = new AtomicInteger();
        Ask a = new Ask("Main St");
        a.partial = r -> {
            check(!r.isEmpty(), "never an empty one, which would read as nothing found");
            told.incrementAndGet();
        };
        a.of(s);
        check(told.get() > 0, "the first search tells what it has");
        told.set(0);
        a.of(s);
        check(told.get() == 0, "the next has it all at once");
    }

    // ---- the real files --------------------------------------------------------------------

    private static void theRealFiles(File[] files) throws Exception {
        List<ObfFile> open = new ArrayList<>();
        try {
            for (File file : files) open.add(ObfFile.Companion.open(file));
            AddressSearch s = new AddressSearch(() -> List.copyOf(open));
            long t0 = System.nanoTime();
            s.warm(LAT, LON, () -> false);
            System.out.printf(Locale.ROOT, "search-match: %d files, names read in %.0f ms%n", open.size(), (System.nanoTime() - t0) / 1e6);
            String[] typed = {"Congress Ave", "Kongress Ave", "Congres Avenue", "Congress Avnue", "1101 Congress Ave", "1101 Kongress Ave",
                "HEB", "gas station", "Whatabuger", "whataburger round rock", "Main St", "Autsin", "Torchys", "Barton Springs Pool", "zzzzzz"};
            List<Double> times = new ArrayList<>();
            for (String q : typed) {
                List<Suggestion> r = List.of();
                for (int i = 0; i < 3; i++) {
                    long k0 = System.nanoTime();
                    r = everything(s, q);
                    times.add((System.nanoTime() - k0) / 1e6);
                }
                System.out.printf(Locale.ROOT, "search-match: %-24s %4.0f ms %3d %s%n", q, times.get(times.size() - 1), r.size(),
                    r.stream().limit(3).map(x -> (x.isDirect() ? "" : "~") + x.getLabel()).toList());
                if (q.startsWith("Kong") || q.startsWith("Congr")) {
                    boolean direct = q.equals("Congress Ave");
                    check(r.get(0).getLabel().startsWith("Congress Avenue") && r.get(0).isDirect() == direct, "real: " + q + ": " + show(r.subList(0, 2)));
                }
                if (q.equals("HEB")) check(r.get(0).getLabel().contains("H-E-B") || r.get(0).getLabel().contains("HEB"), "real: HEB: " + show(r.subList(0, 2)));
                if (q.equals("gas station")) check(r.get(0).getPoi().getKind() == PoiKind.GAS && r.get(0).getMetres() < 5_000, "real: gas");
                if (q.equals("Autsin")) check(r.get(0).getLabel().equals("Austin"), "real: Autsin: " + show(r));
                if (q.equals("zzzzzz")) check(r.isEmpty(), "real: nothing: " + show(r));
            }
            times.sort(null);
            System.out.printf(Locale.ROOT, "search-match: warm median %.0f ms, p95 %.0f ms%n", times.get(times.size() / 2), times.get(times.size() * 95 / 100));
        } finally {
            for (ObfFile obf : open) obf.close();
        }
    }

    // ---- helpers ---------------------------------------------------------------------------

    /** One request, every filter off until set. */
    private static final class Ask {
        String text;
        SearchArea area = HERE;
        ResultType type;
        PoiKind kind;
        Double metres;
        Long openAt;
        List<SavedPlace> saved = List.of();
        java.util.function.Consumer<List<Suggestion>> partial;

        Ask(String text) {
            this.text = text;
        }

        List<Suggestion> of(AddressSearch s) {
            SearchRequest request = new SearchRequest(text, area, type, kind, metres, openAt, TEXAS, saved, 100, 25);
            return s.search(request, () -> false, partial == null ? null : r -> {
                partial.accept(r);
                return kotlin.Unit.INSTANCE;
            });
        }
    }

    private static AddressSearch engine(ObfSource... files) {
        return new AddressSearch(() -> List.of(files));
    }

    /** As the voice assistant asks: the first good answer. */
    private static List<Suggestion> ask(AddressSearch s, String text) {
        return s.suggest(text, LAT, LON, 8, () -> false);
    }

    /** As the phone asks. */
    private static List<Suggestion> everything(AddressSearch s, String text) {
        return new Ask(text).of(s);
    }

    private static ObfPoi gas(long id, double lat, double lon, String name, String hours) {
        return new ObfPoi(id, lat, lon, name, null, "transportation", "fuel", PoiKind.GAS, null, hours, "f");
    }

    private static ObfPoi shop(long id, double lat, double lon, String name, String hours) {
        return new ObfPoi(id, lat, lon, name, null, "shop", "books", PoiKind.SHOP, null, hours, "f");
    }

    private static List<String> labels(List<Suggestion> r) {
        return r.stream().map(Suggestion::getLabel).toList();
    }

    private static Suggestion first(List<Suggestion> r, String what) {
        check(!r.isEmpty(), what + ": something is found");
        return r.get(0);
    }

    private static String show(List<Suggestion> r) {
        StringBuilder sb = new StringBuilder("[");
        for (Suggestion s : r) {
            sb.append(String.format(Locale.ROOT, "%n  %s %s '%s' / '%s' %s", s.getKind(), s.getMatch(), s.getLabel(), s.getReason(), s.getMetres()));
        }
        return sb.append(" ]").toString();
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        passed++;
    }
}
