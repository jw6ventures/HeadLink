// What a spoken Navigate request finds (docs/audio-and-speech.md, "The voice assistant"): the
// words VoiceCommands hears, through VoicePlaces and the shared search over FakeMap, to what
// VoiceDialog says about it.
import java.util.List;
import com.jw6ventures.headlink.AddressSearch;
import com.jw6ventures.headlink.MatchQuality;
import com.jw6ventures.headlink.ObfPoi;
import com.jw6ventures.headlink.PartState;
import com.jw6ventures.headlink.Place;
import com.jw6ventures.headlink.PlaceQuery;
import com.jw6ventures.headlink.PoiKind;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.Next;
import com.jw6ventures.headlink.Turn;
import com.jw6ventures.headlink.VoiceDialog;
import com.jw6ventures.headlink.VoiceParts;
import com.jw6ventures.headlink.VoicePlaces;
import com.jw6ventures.headlink.VoiceTally;
import com.jw6ventures.headlink.VoiceWorld;

public final class VoicePlacesTest {
    private static int passed;

    /** The vehicle, downtown Austin. */
    private static final kotlin.Pair<Double, Double> HERE = new kotlin.Pair<>(30.2747, -97.7404);

    public static void main(String[] args) {
        FakeMap map = FakeMap.texas();
        map.pois.add(gas(200, 30.29, "Near Fuel"));
        map.pois.add(gas(201, 30.35, "Farther Fuel"));
        AddressSearch search = new AddressSearch(() -> List.of(map));

        List<Place> r = say(search, "navigate to 1100 Congress Avenue");
        check(r.size() >= 1 && r.stream().allMatch(Place::isDirect) && r.get(0).getLabel().equals("1100 Congress Avenue, Austin"),
            "a number that is there, alone: " + labels(r));
        r = say(search, "navigate to 1101 Congress Avenue");
        check(!r.isEmpty() && r.stream().noneMatch(Place::isDirect) && r.get(0).getAsked().equals("1101 Congress Avenue"),
            "one that isn't, as what is closest: " + labels(r));
        r = say(search, "navigate to Kongress Avenue");
        check(r.get(0).getLabel().equals("Congress Avenue, Austin") && r.get(0).getMatch() == MatchQuality.SIMILAR_NAME,
            "a misheard street: " + labels(r));
        r = say(search, "navigate to the nearest gas station");
        check(labels(r).equals(List.of("Near Fuel", "Farther Fuel")), "a kind of place, nearest first: " + labels(r));
        r = say(search, "navigate to HEB");
        check(r.get(0).getLabel().equals("H-E-B") && r.get(0).isDirect(), "HEB: " + labels(r));
        r = say(search, "navigate to walmart");
        check(r.get(0).getLabel().startsWith("Walmart") && r.get(0).getMetres() > 80_000, "far, when there is none nearer: " + labels(r));
        r = say(search, "navigate to the walmart on 79 in Rockdale");
        check(r.size() == 2 && r.get(0).getLabel().equals("Walmart Supercenter"), "in a town, by its road: " + labels(r));
        r = say(search, "navigate to Main Street in Rockdale");
        check(labels(r).equals(List.of("Main Street, Rockdale")), "a town said restricts: " + labels(r));
        r = say(search, "navigate to Quiet Trail in Rockdale");
        check(r.stream().noneMatch(p -> p.getLabel().startsWith("Quiet Trail")), "a street only in another town is not offered: " + labels(r));
        r = say(search, "navigate to HEB in Rockdale");
        check(r.get(0).getLabel().equals("H-E-B"), "a place is looked for outward from the town: " + labels(r));
        map.pois.add(new ObfPoi(202, 30.6556, -97.0015, "Fry's", null, "transportation", "bus_stop", null, null, null, "f"));
        map.pois.add(new ObfPoi(203, 30.40, -97.70, "Fry's", null, "shop", "electronics", PoiKind.SHOP, null, null, "f"));
        AddressSearch later = new AddressSearch(() -> List.of(map));
        r = say(later, "navigate to Frys in Rockdale");
        check(r.size() == 1 && r.get(0).getMetres() < 20_000, "a bus stop in the town is not the place outside it: " + labels(r));
        map.pois.add(new ObfPoi(204, 30.2760, -97.7404, "Tuesday Morning", null, "transportation", "bus_stop", null, null, null, "f"));
        AddressSearch stopOnly = new AddressSearch(() -> List.of(map));
        check(say(stopOnly, "navigate to Tuesday Morning").size() == 1, "a stop is offered when nothing else has the name");
        check(say(search, "navigate to Qwertyuiop").isEmpty(), "nothing close is nothing");
        System.out.println("jni-host-test: ok " + passed + " voice place checks");
    }

    /** The places found for [words], as the assistant would search for them. */
    private static List<Place> say(AddressSearch search, String words) {
        VoiceParts on = new VoiceParts(PartState.ON, PartState.ON, PartState.ON, PartState.ON, PartState.ON);
        VoiceDialog dialog = new VoiceDialog(on, SpeedUnit.MPH, new VoiceTally());
        dialog.start();
        Turn turn = dialog.heard(words, new VoiceWorld(List.of(), List.of(), List.of()));
        PlaceQuery query = ((Next.Search) turn.getNext()).getQuery();
        List<Place> found = VoicePlaces.INSTANCE.find(search, query, HERE);
        String said = dialog.found(found).getSay();
        boolean apologised = said.startsWith("I couldn't find ");
        check(apologised == found.stream().noneMatch(Place::isDirect), "'" + words + "': " + said);
        return found;
    }

    private static ObfPoi gas(long id, double lat, String name) {
        return new ObfPoi(id, lat, -97.7404, name, null, "transportation", "fuel", PoiKind.GAS, null, null, "f");
    }

    private static List<String> labels(List<Place> r) {
        return r.stream().map(Place::getLabel).toList();
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        passed++;
    }
}
