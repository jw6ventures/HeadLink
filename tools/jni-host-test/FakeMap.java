import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import com.jw6ventures.headlink.CityType;
import com.jw6ventures.headlink.GeoBox;
import com.jw6ventures.headlink.Interpolation;
import com.jw6ventures.headlink.ObfBuilding;
import com.jw6ventures.headlink.ObfCity;
import com.jw6ventures.headlink.ObfPoi;
import com.jw6ventures.headlink.ObfSource;
import com.jw6ventures.headlink.ObfStreet;
import com.jw6ventures.headlink.PlaceVisitor;
import com.jw6ventures.headlink.PoiKind;

/** A hand-built file: Austin, Round Rock, Aubrey and the ZIP 78701 in Texas. */
final class FakeMap implements ObfSource {
    final String name;
    final List<ObfCity> cities = new ArrayList<>();
    final Map<ObfCity, List<ObfStreet>> streets = new HashMap<>();
    final Map<ObfStreet, List<ObfBuilding>> buildings = new HashMap<>();
    final List<ObfPoi> pois = new ArrayList<>();
    final AtomicInteger reads = new AtomicInteger();
    final AtomicInteger placeReads = new AtomicInteger();
    Runnable onStreets = () -> { };
    Runnable onPlaces = () -> { };
    boolean failCities;
    long handles;

    FakeMap(String name) {
        this.name = name;
    }

    @Override public String getVersion() { return name; }
    @Override public String getName() {
        return name;
    }

    @Override public GeoBox getBounds() {
        return new GeoBox(29.0, -99.0, 31.5, -96.0);
    }

    @Override public List<ObfCity> cities() {
        reads.incrementAndGet();
        if (failCities) throw sneaky(new IOException("short read"));
        return cities;
    }

    @Override public List<ObfStreet> streets(ObfCity city) {
        reads.incrementAndGet();
        onStreets.run();
        return streets.getOrDefault(city, List.of());
    }

    @Override public List<ObfBuilding> buildings(ObfStreet street) {
        reads.incrementAndGet();
        return buildings.getOrDefault(street, List.of());
    }

    @Override public List<ObfPoi> pois(GeoBox box, Set<? extends PoiKind> kinds, int limit, double centreLat, double centreLon) {
        throw new AssertionError("search reads places() only");
    }

    @Override public void places(PlaceVisitor visitor) {
        reads.incrementAndGet();
        placeReads.incrementAndGet();
        onPlaces.run();
        pois.forEach(visitor::visit);
    }

    ObfCity city(String n, CityType type, double lat, double lon) {
        ObfCity c = new ObfCity(n, null, type, lat, lon, name, ++handles);
        cities.add(c);
        streets.put(c, new ArrayList<>());
        return c;
    }

    ObfStreet street(ObfCity c, String n, double lat, double lon, ObfBuilding... bs) {
        ObfStreet s = new ObfStreet(n, null, lat, lon, c, ++handles);
        streets.get(c).add(s);
        buildings.put(s, List.of(bs));
        return s;
    }

    /** Kotlin declares no checked exceptions, as the reader's IOException arrives. */
    @SuppressWarnings("unchecked")
    private static <T extends Throwable> RuntimeException sneaky(Throwable t) throws T {
        throw (T) t;
    }

    static ObfBuilding house(String number, double lat, double lon) {
        return new ObfBuilding(number, lat, lon, null, null, null, Interpolation.NONE, 0, null);
    }

    static ObfBuilding house(String number, double lat, double lon, String postcode) {
        return new ObfBuilding(number, lat, lon, null, null, null, Interpolation.NONE, 0, postcode);
    }

    static ObfBuilding range(String from, double lat, double lon, String to, double lat2, double lon2,
            Interpolation kind, int step) {
        return new ObfBuilding(from, lat, lon, to, lat2, lon2, kind, step, null);
    }

    static FakeMap texas() {
        FakeMap f = new FakeMap("Us_texas_test_northamerica.obf");
        ObfCity austin = f.city("Austin", CityType.CITY, 30.2711, -97.7437);
        // Main Street in two stretches: north has 101..200, south 1001 and 1050.
        f.street(austin, "Main Street (North)", 30.300, -97.740,
            house("101", 30.3001, -97.7401), house("103", 30.3003, -97.7401), house("105", 30.3005, -97.7401),
            house("200", 30.3020, -97.7402));
        f.street(austin, "Main Street (South)", 30.250, -97.740,
            house("1001", 30.2501, -97.7401), house("1050", 30.2550, -97.7402));
        // Oak Lane: TIGER-style odd and even ranges, 101..199 and 100..198.
        f.street(austin, "Oak Lane", 30.285, -97.750,
            range("101", 30.280, -97.750, "199", 30.290, -97.750, Interpolation.ODD, 0),
            range("100", 30.280, -97.7502, "198", 30.290, -97.7502, Interpolation.EVEN, 0));
        // Elm Court: every 4th number from 10 to 50.
        f.street(austin, "Elm Court", 30.260, -97.760,
            range("10", 30.260, -97.760, "50", 30.264, -97.760, Interpolation.STEP, 4));
        // Pine Road: 12A to 12F.
        f.street(austin, "Pine Road", 30.270, -97.770,
            range("12A", 30.270, -97.770, "12F", 30.275, -97.770, Interpolation.ALPHABETIC, 0));
        // Cedar Way: an all-numbers range, and a descending one.
        f.street(austin, "Cedar Way", 30.240, -97.730,
            range("300", 30.240, -97.730, "310", 30.241, -97.730, Interpolation.ALL, 0),
            range("420", 30.245, -97.730, "400", 30.244, -97.730, Interpolation.EVEN, 0));
        f.street(austin, "Quiet Trail", 30.231, -97.721);
        f.street(austin, "Congress Avenue", 30.276, -97.740, house("1100", 30.2747, -97.7404, "78701"),
            house("1099", 30.2726, -97.7411), house("1301", 30.2765, -97.7396));
        // As in the real file: a range on South Congress holds 1101, downtown Congress has none.
        f.street(austin, "South Congress Avenue", 30.250, -97.749, house("1100", 30.2520, -97.7490),
            range("1001", 30.2540, -97.7480, "1199", 30.2500, -97.7500, Interpolation.ODD, 0));
        f.street(austin, "Congressional Circle", 30.282, -97.842, house("1100", 30.2820, -97.8420));
        f.street(austin, "Farm to Market Road 1431", 30.500, -97.900, house("500", 30.5001, -97.9001));
        f.street(austin, "Austin Avenue", 30.264, -97.730);
        ObfCity roundRock = f.city("Round Rock", CityType.CITY, 30.5083, -97.6789);
        f.street(roundRock, "Main Street", 30.508, -97.679, house("123", 30.5081, -97.6791));
        f.street(roundRock, "Oak Lane", 30.510, -97.680, house("123", 30.5101, -97.6801));
        ObfCity aubrey = f.city("Aubrey", CityType.VILLAGE, 33.30, -96.98);
        f.street(aubrey, "Main Street", 33.30, -96.98, house("123", 33.3001, -96.9801));
        // The file's own point for a postcode can be far off, as the real 78701's is.
        ObfCity zip = f.city("78701", CityType.POSTCODE, 30.3410, -97.7045);
        f.street(zip, "Congress Avenue", 30.276, -97.740, house("1100", 30.2747, -97.7404, "78701"));
        f.street(zip, "East 6th Street", 30.267, -97.738);
        f.street(zip, "North Lamar Boulevard", 30.421, -97.674);
        f.pois.add(new ObfPoi(1, 30.2657, -97.7497, "Torchy's Tacos", null, "sustenance", "fast_food", PoiKind.FOOD,
            "Torchy's Tacos", null, f.name));
        f.pois.add(new ObfPoi(2, 30.2591, -97.7117, "H-E-B", null, "shop", "supermarket", PoiKind.SHOP, "H-E-B", null, f.name));
        f.pois.add(new ObfPoi(3, 30.2394, -97.7546, "Oltorf (HEB)", null, "transportation", "bus_stop", null, null, null, f.name));
        f.pois.add(new ObfPoi(4, 32.0, -97.0, "Torchy's Tacos", null, "sustenance", "fast_food", PoiKind.FOOD, null, null, f.name));
        // Rockdale, about 90 km from the phone, with US 79 through it and two Walmarts.
        ObfCity rockdale = f.city("Rockdale", CityType.CITY, 30.6555, -97.0014);
        f.street(rockdale, "US 79", 30.6510, -97.0010);
        f.street(rockdale, "US 79", 30.6480, -96.9850);
        f.street(rockdale, "Main Street", 30.6560, -97.0030);
        f.pois.add(new ObfPoi(5, 30.6490, -96.9900, "Walmart Supercenter", null, "shop", "supermarket", PoiKind.SHOP,
            "Walmart", null, f.name));
        f.pois.add(new ObfPoi(6, 30.6700, -97.0200, "Walmart Neighborhood Market", null, "shop", "supermarket", PoiKind.SHOP,
            "Walmart", null, f.name));
        return f;
    }
}
