// The drive details tile's figures on a desktop JVM (docs/dashboard.md, "Drive details"): time and
// distance added up from the speed, the average while driving, and a dash wherever the head unit
// or the phone gives no reading. The figures are drawn and never printed.
import com.jw6ventures.headlink.DriveDetails;
import com.jw6ventures.headlink.DrivePanel;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.VehicleReading;

public final class DriveDetailsTest {
    private static int passed;

    private static final long START = 1_000_000L;
    private static final String NONE = DriveDetails.NONE;

    public static void main(String[] args) {
        nothingReadIsADash();
        aSteadyDriveAddsUp();
        stopsAreLeftOutOfTheTime();
        aSilenceIsNotDriven();
        manyFramesASecondAreOneStep();
        theAltitudeIsReadInMetres();
        theGearIsNamedOrADash();
        System.out.println("jni-host-test: ok " + passed + " drive details checks");
    }

    private static void nothingReadIsADash() {
        DrivePanel p = panel(new DriveDetails());
        check(p.getTime().equals(NONE) && p.getDistance().equals(NONE) && p.getAverageSpeed().equals(NONE)
            && p.getAltitude().equals(NONE) && p.getGear().equals(NONE), "no speed, altitude or gear: five dashes");
        check(p.getRows().size() == 5, "time, distance, average, altitude and gear");
        DriveDetails d = new DriveDetails();
        d.advance(START, null);
        d.advance(START + 1_000, null);
        check(panel(d).getDistance().equals(NONE), "no reading is not a distance of nothing");
    }

    private static void aSteadyDriveAddsUp() {
        DriveDetails d = new DriveDetails();
        drive(d, START, 600, 20.0);
        DrivePanel km = d.panel(new VehicleReading(), SpeedUnit.KMH);
        check(km.getDistance().equals(SpeedUnit.KMH.distance(12_000)), "20 m/s for ten minutes is 12 km: " + km.getDistance());
        check(km.getAverageSpeed().equals("72 km/h"), "at 72 km/h: " + km.getAverageSpeed());
        check(km.getTime().equals("10 min"), "in ten minutes: " + km.getTime());
        check(panel(d).getAverageSpeed().equals("45 mph"), "or 45 mph: " + panel(d).getAverageSpeed());
    }

    private static void stopsAreLeftOutOfTheTime() {
        DriveDetails d = new DriveDetails();
        drive(d, START, 300, 20.0);
        // Standing: a parked GPS speed is not quite zero.
        drive(d, START + 301_000, 600, 0.2);
        DrivePanel p = d.panel(new VehicleReading(), SpeedUnit.KMH);
        check(p.getTime().equals("5 min"), "ten minutes at a light are not driven: " + p.getTime());
        check(p.getAverageSpeed().equals("72 km/h"), "nor do they bring the average down: " + p.getAverageSpeed());
        DriveDetails parked = new DriveDetails();
        drive(parked, START, 60, 0.0);
        check(panel(parked).getAverageSpeed().equals(NONE) && !panel(parked).getDistance().equals(NONE),
            "standing since the start has a distance of nothing, and no average");
    }

    private static void aSilenceIsNotDriven() {
        DriveDetails d = new DriveDetails();
        drive(d, START, 60, 20.0);
        String before = panel(d).getDistance();
        d.advance(START + 60_000 + 600_000, 20.0);
        check(panel(d).getDistance().equals(before), "ten minutes with no reading add nothing");
        d.advance(START, 20.0);
        check(panel(d).getDistance().equals(before), "nor does a clock set back");
        d.advance(START + 1_000, null);
        d.advance(START + 2_000, 20.0);
        check(panel(d).getDistance().equals(before), "nor a second either side of a lost reading");
    }

    private static void manyFramesASecondAreOneStep() {
        DriveDetails each = new DriveDetails();
        DriveDetails often = new DriveDetails();
        drive(each, START, 600, 20.0);
        for (long at = START; at <= START + 600_000; at += 33) often.advance(at, 20.0);
        each.advance(START + 602_000, 20.0);
        often.advance(START + 602_000, 20.0);
        check(panel(each).equals(panel(often)), "thirty frames a second come to the same drive");
    }

    private static void theAltitudeIsReadInMetres() {
        // The one value the truck has recorded, as hundredths of a metre: about 115 m.
        check(near(DriveDetails.Companion.altitudeMetres(altitude(11_490)), 114.9), "11490 is 114.9 m");
        DriveDetails d = new DriveDetails();
        check(d.panel(altitude(11_490), SpeedUnit.KMH).getAltitude().equals("115 m"), "in steps of 5 m");
        check(d.panel(altitude(11_490), SpeedUnit.MPH).getAltitude().equals("380 ft"), "or 10 ft: " + d.panel(altitude(11_490), SpeedUnit.MPH).getAltitude());
        check(near(DriveDetails.Companion.altitudeMetres(altitude(-8_600)), -86.0), "below the sea is a place roads go");
        for (int nowhere : new int[] {-60_000, 700_000, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
            check(DriveDetails.Companion.altitudeMetres(altitude(nowhere)) == null, nowhere + " is no road's: a dash");
        }
    }

    private static void theGearIsNamedOrADash() {
        for (int gear = 0; gear < 120; gear++) {
            String name = gear(gear).gearName();
            String shown = new DriveDetails().panel(gear(gear), SpeedUnit.MPH).getGear();
            check(shown.equals(name.startsWith("?") || name.equals("-") ? NONE : name), "gear " + gear + " is " + shown);
        }
        check(new DriveDetails().panel(gear(101), SpeedUnit.MPH).getGear().length() > 0, "park has a name");
    }

    /** [seconds] readings of [speed], one a second from [from]. */
    private static void drive(DriveDetails d, long from, int seconds, double speed) {
        for (int i = 0; i <= seconds; i++) d.advance(from + i * 1_000L, speed);
    }

    private static DrivePanel panel(DriveDetails d) { return d.panel(new VehicleReading(), SpeedUnit.MPH); }

    private static VehicleReading altitude(int raw) {
        return new VehicleReading(null, null, null, null, null, null, raw, null, null, null, null);
    }

    private static VehicleReading gear(int gear) {
        return new VehicleReading(null, null, null, null, null, null, null, gear, null, null, null);
    }

    private static boolean near(Double value, double wanted) { return value != null && Math.abs(value - wanted) < 1e-6; }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        passed++;
    }
}
