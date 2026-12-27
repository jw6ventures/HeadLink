// The recent destinations on a desktop JVM: how many are kept and in which order, what
// replaces what, that a saved favorite is never one, the stored list an earlier build's
// single place reads back from, and that the event log's words hold no place. Recents is
// pure Kotlin with no Android API; the SharedPreferences store around it needs a device.
import java.util.ArrayList;
import java.util.List;
import com.jw6ventures.headlink.DestinationSource;
import com.jw6ventures.headlink.Favorite;
import com.jw6ventures.headlink.Recents;

public final class RecentsTest {
    private static final Recents R = Recents.INSTANCE;
    private static final Favorite HOME = new Favorite("Home", 30.2672, -97.7431);
    /** 0.0003 degrees of latitude is about 33 m; 0.0006 about 67 m. */
    private static final double NEAR = 0.0003;
    private static int passed;

    public static void main(String[] args) {
        theNewestIsOnTopAndFiveAreKept();
        theSamePlaceIsListedOnce();
        aSavedPlaceIsNeverARecent();
        savingAPlaceTakesItOutOfTheRecents();
        theStoredListReadsBackWhole();
        anEarlierBuildsPlaceIsTheFirstEntry();
        theNotesHoldNoPlace();
        System.out.println("jni-host-test: ok " + passed + " recent destinations checks");
    }

    private static void theNewestIsOnTopAndFiveAreKept() {
        List<Favorite> recents = List.of();
        for (String name : new String[] {"A", "B", "C", "D", "E"}) recents = R.recorded(recents, List.of(), far(name));
        check("EDCBA".equals(names(recents)), "five places are listed newest first: " + names(recents));
        List<Favorite> six = R.recorded(recents, List.of(), far("F"));
        check(Recents.MAX == 5 && "FEDCB".equals(names(six)), "a sixth drops the oldest: " + names(six));
        check("EDCBA".equals(names(recents)), "and the list recorded into is left as it was");
    }

    private static void theSamePlaceIsListedOnce() {
        List<Favorite> recents = List.of(far("C"), far("B"), far("A"));
        check("ACB".equals(names(R.recorded(recents, List.of(), far("A")))), "a place set again moves to the top");

        Favorite a = far("A");
        Favorite again = new Favorite("A2", a.getLatitude() + NEAR, a.getLongitude());
        List<Favorite> replaced = R.recorded(recents, List.of(), again);
        check("A2CB".equals(names(replaced)) && replaced.get(0).equals(again), "33 m off replaces the entry, name and point");
        Favorite other = new Favorite("A3", a.getLatitude() + 2 * NEAR, a.getLongitude());
        check("A3CBA".equals(names(R.recorded(recents, List.of(), other))), "67 m off is another place");

        // Between two entries 67 m apart, each within 50 m of it: one place now, not three.
        check("A2CB".equals(names(R.recorded(List.of(other, far("C"), far("B"), a), List.of(), again))),
                "a place near two entries replaces both");
        List<Favorite> full = List.of(far("E"), far("D"), far("C"), far("B"), far("A"));
        check("AEDCB".equals(names(R.recorded(full, List.of(), far("A")))), "a full list loses none to a place it holds");
    }

    private static void aSavedPlaceIsNeverARecent() {
        List<Favorite> recents = List.of(far("B"), far("A"));
        List<Favorite> saved = List.of(HOME);
        check(R.recorded(recents, saved, HOME) == recents, "a saved place set as a destination changes nothing");
        Favorite nearHome = new Favorite("12 Main St", HOME.getLatitude() + NEAR, HOME.getLongitude());
        check(R.recorded(recents, saved, nearHome) == recents, "nor does one 33 m from it");
        check("CBA".equals(names(R.recorded(recents, saved, far("C")))), "any other place is recorded beside saved ones");
    }

    private static void savingAPlaceTakesItOutOfTheRecents() {
        List<Favorite> recents = List.of(far("C"), far("B"), far("A"));
        Favorite nearB = new Favorite("Work", far("B").getLatitude() + NEAR, far("B").getLongitude());
        check("CA".equals(names(R.apartFrom(recents, List.of(HOME, nearB)))), "the recent within 50 m of a saved place goes");
        check(R.apartFrom(recents, List.of(HOME)).equals(recents), "and one far from every saved place stays");
    }

    private static void theStoredListReadsBackWhole() {
        List<Favorite> recents = List.of(far("E"), far("D"), far("C"), far("B"), far("A"));
        String stored = Favorite.Companion.encode(recents);
        check(R.decode(stored, List.of()).equals(recents), "five places read back exactly, order kept");
        check(R.decode(null, List.of()).isEmpty() && R.decode("", List.of()).isEmpty(), "nothing stored is an empty list");
        check(R.decode(Favorite.Companion.encode(new ArrayList<>()), List.of()).isEmpty(), "so is a cleared one");
        List<Favorite> more = new ArrayList<>(recents);
        more.add(far("F"));
        check(R.decode(Favorite.Companion.encode(more), List.of()).equals(recents), "a store past the bound reads back the newest five");
        check("BA".equals(names(R.decode("garbage\n" + Favorite.Companion.encode(List.of(far("B"), far("A"))), List.of()))),
                "a bad line drops only itself");
    }

    /** The store before the list held one line: the place last arrived at, a saved one or not. */
    private static void anEarlierBuildsPlaceIsTheFirstEntry() {
        String stored = "30.3072\t-97.756\tH-E-B";
        List<Favorite> recents = R.decode(stored, List.of(HOME));
        check(recents.equals(List.of(new Favorite("H-E-B", 30.3072, -97.7560))), "the one place kept before is the list");
        check("AH-E-B".equals(names(R.recorded(recents, List.of(HOME), far("A")))), "and the next destination goes above it");
        check(R.decode(Favorite.Companion.encode(List.of(HOME)), List.of(HOME)).isEmpty(),
                "one that is a saved place is no recent");
    }

    private static void theNotesHoldNoPlace() {
        Favorite clinic = new Favorite("Clinicmarker 1600", 30.2849, -97.7341);
        for (String change : new String[] {"recorded", "removed"}) {
            String note = R.note(change, List.of(clinic, far("A")));
            check(note.equals("recent destination " + change + " (2 kept)"), "a note is what changed and a count: " + note);
            check(!note.contains("Clinicmarker") && !note.contains("30.28") && !note.contains("97.73"), "and no place: " + note);
        }
        check("recent".equals(DestinationSource.RECENT.getLabel()), "the report says a recent row set the destination");
    }

    /** A place of its own for each single-letter [name], kilometres from the next. */
    private static Favorite far(String name) {
        return new Favorite(name, 31.0 + (name.charAt(0) - 'A') * 0.1, -97.0);
    }

    private static String names(List<Favorite> places) {
        StringBuilder all = new StringBuilder();
        for (Favorite place : places) all.append(place.getName());
        return all.toString();
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
