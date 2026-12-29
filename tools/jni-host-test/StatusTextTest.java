// P7.7's status in words on a desktop JVM: every row of the status table in docs/phone-app.md, the
// raw-name fallback for categories it does not know, the route summary, and the Setup
// checklist. StatusText and SetupCheck are pure Kotlin; the Home card and the buttons
// that act on them need a phone.
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import kotlin.Pair;
import com.jw6ventures.headlink.RouteFigures;
import com.jw6ventures.headlink.SetupCheck;
import com.jw6ventures.headlink.SetupItem;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.Stage;
import com.jw6ventures.headlink.Status;
import com.jw6ventures.headlink.StatusAction;
import com.jw6ventures.headlink.StatusText;
import com.jw6ventures.headlink.StatusTone;

public final class StatusTextTest {
    private static int passed;
    private static final StatusText TEXT = StatusText.INSTANCE;
    private static final SetupCheck SETUP = SetupCheck.INSTANCE;

    public static void main(String[] args) throws Exception {
        theTable();
        labels();
        firstUse();
        expiredIdentity();
        unknownCategories();
        unplugOverridesTheEnding();
        everyStageSaysSomething();
        notification();
        routeSummary();
        durations();
        routeFigures();
        setupChecklist();
        System.out.println("jni-host-test: ok " + passed + " status text checks");
    }

    private static Status idle(String category, boolean autoStart) {
        return TEXT.of(Stage.IDLE, category, null, autoStart, null, false, false);
    }

    private static void is(Status status, String sentence, StatusAction action, String row) {
        check(sentence.equals(status.getSentence()), row + ": says \"" + status.getSentence() + "\"");
        check(status.getAction() == action, row + ": action " + status.getAction());
    }

    private static Status refusal(String category, String authStatus, boolean expired) {
        return TEXT.of(Stage.IDLE, category, authStatus, true, null, false, false, false, true, false, null, expired);
    }

    /** The words on the buttons, and the switch named in a sentence as Settings shows it. */
    private static void labels() throws Exception {
        check("Import certificate".equals(StatusAction.IMPORT_IDENTITY.getLabel()), "the import action");
        check("Allow an expired certificate".equals(StatusText.ALLOW_EXPIRED), "the setting as sentences name it");
        String strings = Files.readString(Path.of("app/src/main/res/values/strings.xml"));
        check(strings.contains("name=\"allow_expired_identity_label\">" + StatusText.ALLOW_EXPIRED + "</string>"),
                "and as Settings shows it");
        check(strings.contains("name=\"settings_identity\">Phone certificate</string>"), "the Settings card's title");
        check(strings.contains("name=\"import_identity\">Import certificate</string>"), "and its import button");
        check(strings.contains("name=\"identity_installed\">Phone certificate installed</string>"), "and what the import says when it is done");
    }

    private static void expiredIdentity() {
        String unusable = "This phone's certificate expired on 15 Dec 2026. It can't be used unless you import a new one"
                + " or turn on Allow an expired certificate";
        for (String category : List.of("-", "CANCELLED", "TLS_CERT_POLICY", "IO_ERROR")) {
            Status status = TEXT.of(Stage.IDLE, category, null, true, null, false, false, false, true, false,
                    "15 Dec 2026", false);
            is(status, unusable, StatusAction.IMPORT_IDENTITY, "expired, not allowed, after " + category);
            check(status.getTone() == StatusTone.PROBLEM, "and it is a problem");
        }
        check(unusable.equals(TEXT.expiredUnusable("15 Dec 2026")), "the card says the same");

        String warning = "This phone's certificate expired on 15 Dec 2026. The car may refuse it";
        check(warning.equals(TEXT.expiredWarning("15 Dec 2026")), "the card's warning");
        for (Stage stage : Stage.values()) {
            boolean shown = stage != Stage.PROJECTING && stage != Stage.STOPPING;
            check(java.util.Objects.equals(TEXT.homeWarning(stage, "15 Dec 2026"), shown ? warning : null),
                    "Home warns while idle and connecting: " + stage);
            check(TEXT.homeWarning(stage, null) == null, "and not without an expired identity: " + stage);
        }

        String why = ". The certificate has expired, which may be why the car refused it";
        for (String[] ending : new String[][] {{"AUTH_FAILED", "-3"}, {"TLS_ALERT_PEER", null}}) {
            Status plain = refusal(ending[0], ending[1], false);
            is(refusal(ending[0], ending[1], true), plain.getSentence() + why, StatusAction.IMPORT_IDENTITY,
                    ending[0] + " with an expired identity");
            check(!plain.getSentence().contains("expired"), ending[0] + " is unchanged with one that had not");
        }
        for (boolean expired : new boolean[] {false, true}) {
            Status unknownCar = TEXT.of(Stage.IDLE, "TLS_ALERT_PEER", null, true, null, false, false, false, true, true,
                    null, expired);
            is(unknownCar, "This car is new to HeadLink. Tap Trust and connect to use it" + (expired ? why : ""),
                    expired ? StatusAction.IMPORT_IDENTITY : StatusAction.TRUST_AND_CONNECT, "a refused car's TLS alert");
            check(unknownCar.getLargeButton() == StatusAction.TRUST_AND_CONNECT,
                    "the large button is the one the sentence names, expired " + expired);
        }
        check(refusal("TLS_ALERT_PEER", null, true).getLargeButton() == StatusAction.CONNECT,
                "with a trusted car it stays Connect");
        check(idle("USB_PERMISSION_DENIED", true).getLargeButton() == StatusAction.TRY_AGAIN
                && idle("-", true).getLargeButton() == StatusAction.CONNECT, "and otherwise follows the action");
        for (String[] ending : new String[][] {{"AUTH_FAILED", "-1"}, {"AUTH_FAILED", null}, {"TLS_CERT_POLICY", null},
                {"CANCELLED", null}, {"IO_ERROR", null}, {"NATIVE_START_FAILED", null}}) {
            Status plain = refusal(ending[0], ending[1], false);
            is(refusal(ending[0], ending[1], true), plain.getSentence(), plain.getAction(),
                    ending[0] + " " + ending[1] + " says nothing of expiry");
        }
    }

    /** The status table in docs/phone-app.md, one row at a time, in its order and wording. */
    private static void theTable() {
        is(idle("-", true), "Plug in to connect", StatusAction.NONE, "IDLE, auto-start on");
        is(idle("-", false), "Ready to connect", StatusAction.CONNECT, "IDLE, auto-start off");
        is(TEXT.of(Stage.ARMED, "-", null, true, null, false, false),
                "Waiting for the car \u2014 plug in the USB cable", StatusAction.STOP, "ARMED");
        is(TEXT.of(Stage.PERMISSION, "-", null, true, null, false, false),
                "Allow USB access on the prompt", StatusAction.NONE, "PERMISSION");
        for (Stage stage : List.of(Stage.VERSION, Stage.TLS, Stage.AUTH, Stage.DISCOVERY, Stage.READY, Stage.SETUP)) {
            is(TEXT.of(stage, "-", null, true, null, false, false),
                    "Connecting to the car\u2026", StatusAction.STOP, "handshake stage " + stage);
        }
        is(TEXT.of(Stage.PROJECTING, "-", null, true, "Home", false, false),
                "Connected to the car \u00b7 routing to Home", StatusAction.STOP, "PROJECTING with a destination");
        is(TEXT.of(Stage.PROJECTING, "-", null, true, null, false, false),
                "Connected to the car", StatusAction.STOP, "PROJECTING with none");
        is(TEXT.of(Stage.PROJECTING, "-", null, true, " ", false, false),
                "Connected to the car", StatusAction.STOP, "PROJECTING with a blank destination");
        is(idle("USB_PERMISSION_DENIED", true), "USB access was refused", StatusAction.TRY_AGAIN, "USB_PERMISSION_DENIED");
        is(TEXT.of(Stage.IDLE, "AUTH_FAILED", "-3", true, null, false, false),
                "The car didn't accept this phone's certificate. It may need one you import",
                StatusAction.IMPORT_IDENTITY, "AUTH_FAILED -3");
        is(idle("NO_ACCESSORY", false), "Unplugged", StatusAction.NONE, "NO_ACCESSORY");
        is(idle("TLS_CERT_POLICY", true), "This car is new to HeadLink. Tap Trust and connect to use it",
                StatusAction.TRUST_AND_CONNECT, "certificate policy failure");
        check(StatusText.CERT_POLICY.equals("TLS_CERT_POLICY"), "the native category name for a pin failure");
        // Beyond the table: an armed attempt that found only a non-matching accessory.
        is(TEXT.of(Stage.ARMED, "-", null, true, null, false, true),
                "A USB device is connected, but it doesn't look like a car", StatusAction.USE_LISTED,
                "ARMED with a mismatch");
        is(TEXT.of(Stage.STOPPING, "-", null, true, null, false, false), "Stopping\u2026", StatusAction.NONE, "STOPPING");
        // Ordinary endings go back to what happens next.
        for (String ending : List.of("CANCELLED", "PROJECTION_COMPLETE", "PEER_SHUTDOWN", "HOLD_COMPLETE", "STAGE_LIMIT")) {
            is(idle(ending, true), "Plug in to connect", StatusAction.NONE, ending + " with auto-start");
            is(idle(ending, false), "Ready to connect", StatusAction.CONNECT, ending + " without");
            check(idle(ending, true).getTone() == StatusTone.QUIET, ending + " is not a problem");
        }
        check(TEXT.of(Stage.PROJECTING, "-", null, true, null, false, false).getTone() == StatusTone.GOOD, "projecting is good");
        check(idle("USB_PERMISSION_DENIED", true).getTone() == StatusTone.PROBLEM, "a refusal is a problem");
        check(TEXT.of(Stage.ARMED, "-", null, true, null, false, false).getTone() == StatusTone.BUSY, "waiting is busy");
        // Beyond the table: Connect is off while the identity prepares, so idle does not say Ready.
        for (boolean auto : new boolean[] {true, false}) {
            Status preparing = TEXT.of(Stage.IDLE, "-", null, auto, null, false, false, true);
            is(preparing, "Getting ready to connect\u2026", StatusAction.NONE, "identity preparing, auto-start " + auto);
            check(preparing.getTone() == StatusTone.BUSY, "preparing is busy");
        }
        is(TEXT.of(Stage.IDLE, "USB_PERMISSION_DENIED", null, true, null, false, false, true), "USB access was refused",
                StatusAction.TRY_AGAIN, "a refusal still shows while the identity prepares");
        is(TEXT.of(Stage.IDLE, "-", null, true, null, true, false, true), "Unplugged", StatusAction.NONE,
                "so does an unplug");
    }

    /**
     * With no head unit pinned, a plug-in starts nothing (AutoStart.NO_PINS), so an idle
     * Home says to trust one first, whatever auto-start is set to; failures still say
     * what they are, and every other stage is unchanged.
     */
    private static void firstUse() {
        String first = "First time with this car? Tap Trust and connect, then plug in the USB cable";
        for (String ending : List.of("-", "CANCELLED", "PROJECTION_COMPLETE", "PEER_SHUTDOWN", "HOLD_COMPLETE", "STAGE_LIMIT")) {
            for (boolean auto : new boolean[] {true, false}) {
                Status status = TEXT.of(Stage.IDLE, ending, null, auto, null, false, false, false, false);
                is(status, first, StatusAction.TRUST_AND_CONNECT, ending + " untrusted, auto-start " + auto);
                check(status.getTone() == StatusTone.QUIET, ending + " untrusted is not a problem");
            }
        }
        is(TEXT.of(Stage.IDLE, "USB_PERMISSION_DENIED", null, true, null, false, false, false, false),
                "USB access was refused", StatusAction.TRY_AGAIN, "a refusal untrusted");
        is(TEXT.of(Stage.IDLE, "TLS_CERT_POLICY", null, true, null, false, false, false, false),
                "This car is new to HeadLink. Tap Trust and connect to use it", StatusAction.TRUST_AND_CONNECT,
                "pin failure untrusted");
        is(TEXT.of(Stage.IDLE, "-", null, true, null, true, false, false, false), "Unplugged", StatusAction.NONE, "unplug untrusted");
        is(TEXT.of(Stage.ARMED, "-", null, true, null, false, false, false, false),
                "Waiting for the car \u2014 plug in the USB cable", StatusAction.STOP, "ARMED untrusted");
        // An identity still loading says so before anything else: Connect is off meanwhile.
        is(TEXT.of(Stage.IDLE, "-", null, true, null, false, false, true, false),
                "Getting ready to connect\u2026", StatusAction.NONE, "identity preparing, untrusted");
        // A refusal stands until a head unit connects: the car re-attaching and failing some
        // other way, or Stop, still says to trust it (reports 656a6d60 to 850691d9).
        for (String later : List.of("-", "CANCELLED", "IO_ERROR", "VERSION_TIMEOUT", "TLS_CERT_POLICY")) {
            Status status = TEXT.of(Stage.IDLE, later, null, true, null, false, false, false, true, true);
            is(status, "This car is new to HeadLink. Tap Trust and connect to use it", StatusAction.TRUST_AND_CONNECT,
                    later + " after a refusal");
            check(status.getTone() == StatusTone.PROBLEM, later + " after a refusal is a problem");
        }
        is(TEXT.of(Stage.IDLE, "IO_ERROR", null, true, null, true, false, false, true, true), "Unplugged",
                StatusAction.NONE, "unplugged after a refusal");
        is(TEXT.of(Stage.IDLE, "USB_PERMISSION_DENIED", null, true, null, false, false, false, true, true),
                "USB access was refused", StatusAction.TRY_AGAIN, "a USB refusal after a pin refusal");
        is(TEXT.of(Stage.VERSION, "-", null, true, null, false, false, false, true, true),
                "Connecting to the car\u2026", StatusAction.STOP, "connecting after a refusal");
    }

    /** Nothing gets less visible than it was: an unknown category keeps its raw name. */
    private static void unknownCategories() {
        for (String category : List.of("TLS_TIMEOUT", "IO_EOF", "FGS_START_FAILED", "USB_OPEN_FAILED", "NATIVE_START_FAILED",
                "VIDEO_FOCUS_DENIED", "SOMETHING_NEW")) {
            Status status = idle(category, true);
            check(status.getSentence().contains(category), category + " is named: " + status.getSentence());
            check(status.getAction() == StatusAction.OPEN_DIAGNOSTICS, category + " offers Open Diagnostics");
            check(status.getTone() == StatusTone.PROBLEM, category + " is a problem");
        }
        // AUTH_FAILED is only the table's row with the -3 status; any other is unknown.
        Status other = TEXT.of(Stage.IDLE, "AUTH_FAILED", "-1", true, null, false, false);
        check(other.getSentence().contains("AUTH_FAILED"), "AUTH_FAILED without -3 keeps its raw name");
        check(other.getAction() == StatusAction.OPEN_DIAGNOSTICS, "and offers Open Diagnostics");
        Status none = TEXT.of(Stage.IDLE, "AUTH_FAILED", null, true, null, false, false);
        check(none.getSentence().contains("AUTH_FAILED"), "AUTH_FAILED with no status keeps its raw name");
    }

    /** An unplug mid-session ends as a stop or an I/O error; to the driver it is an unplug. */
    private static void unplugOverridesTheEnding() {
        for (String category : List.of("CANCELLED", "IO_EOF", "IO_ERROR", "-")) {
            is(TEXT.of(Stage.IDLE, category, null, true, null, true, false), "Unplugged", StatusAction.NONE,
                    category + " after a detach");
        }
        // Only when idle: a detach mid-session still shows the stage it is in.
        is(TEXT.of(Stage.STOPPING, "-", null, true, null, true, false), "Stopping\u2026", StatusAction.NONE, "stopping after a detach");
    }

    private static void everyStageSaysSomething() {
        for (Stage stage : Stage.values()) {
            for (boolean auto : new boolean[] {true, false}) {
                Status status = TEXT.of(stage, "-", null, auto, null, false, false);
                check(!status.getSentence().isEmpty(), stage + " says something");
                check(!status.getSentence().contains("Stage:"), stage + " is not the old stage line");
            }
        }
    }

    private static void notification() {
        check("Connected to the car \u00b7 routing to Home".equals(TEXT.notification(Stage.PROJECTING, "Home")),
                "the notification says what Home says");
        check("Connecting to the car\u2026".equals(TEXT.notification(Stage.TLS, null)), "while connecting too");
        check("Waiting for the car \u2014 plug in the USB cable".equals(TEXT.notification(Stage.ARMED, null)),
                "and while armed");
    }

    private static void routeSummary() {
        SpeedUnit mph = SpeedUnit.MPH;
        String full = TEXT.routeSummary("Home", false, false, false, 19312.0, 18 * 60, "6:40 PM", mph, Wording.WORDS);
        check("Routing to Home \u00b7 12 mi \u00b7 18 min \u00b7 arrive 6:40 PM".equals(full), "the documented example: " + full);
        String noClock = TEXT.routeSummary("Home", false, false, false, 19312.0, 18 * 60, null, mph, Wording.WORDS);
        check("Routing to Home \u00b7 12 mi \u00b7 18 min".equals(noClock), "no arrival when the time is unknown: " + noClock);
        String metric = TEXT.routeSummary("Home", false, false, false, 19312.0, 18 * 60, null, SpeedUnit.KMH, Wording.WORDS);
        check("Routing to Home \u00b7 19 km \u00b7 18 min".equals(metric), "kilometres beside km/h: " + metric);
        check(TEXT.routeSummary(null, false, false, false, null, null, null, mph, Wording.WORDS) == null, "nothing to say, nothing said");
        check("Routing to Work \u00b7 finding a route\u2026".equals(TEXT.routeSummary("Work", false, true, false, null, null, null, mph, Wording.WORDS)),
                "computing");
        check("Routing to Work \u00b7 waiting for a position to route from"
                .equals(TEXT.routeSummary("Work", true, false, false, null, null, null, mph, Wording.WORDS)), "waiting");
        check("Routing to Work \u00b7 no route found".equals(TEXT.routeSummary("Work", false, false, true, null, null, null, mph, Wording.WORDS)),
                "failed");
        // A new search replaces the old one's failure in the words.
        check("Routing to Work \u00b7 finding a route\u2026".equals(TEXT.routeSummary("Work", false, true, true, null, null, null, mph, Wording.WORDS)),
                "computing wins over an older failure");
        // The lab's two-point route has no destination.
        String lab = TEXT.routeSummary(null, false, false, false, 800.0, 90, null, mph, Wording.WORDS);
        check("Route \u00b7 0.5 mi \u00b7 2 min".equals(lab), "a route with no destination: " + lab);
        check("Route \u00b7 finding a route\u2026".equals(TEXT.routeSummary(null, false, true, false, null, null, null, mph, Wording.WORDS)),
                "a lab route computing");
    }

    private static void durations() {
        check("under 1 min".equals(TEXT.duration(20, Wording.WORDS)), "under a minute");
        check("1 min".equals(TEXT.duration(45, Wording.WORDS)), "rounded to the nearest minute");
        check("18 min".equals(TEXT.duration(18 * 60, Wording.WORDS)), "minutes");
        check("1 h".equals(TEXT.duration(3600, Wording.WORDS)), "a whole hour");
        check("1 h 5 min".equals(TEXT.duration(3900, Wording.WORDS)), "hours and minutes");
        check("under 1 min".equals(TEXT.duration(-5, Wording.WORDS)), "never negative");
    }

    /** Home's numbers: Guide's live figures while following, else the route's totals. */
    private static void routeFigures() {
        RouteFigures.Companion f = RouteFigures.Companion;
        long now = 1_000_000L;
        RouteFigures live = f.choose(new Pair<>(1500.0, 120), 4059, 518, now - 60_000L, now);
        check(live != null && live.getMetres() == 1500.0 && live.getSeconds() == 120, "live figures win over the totals");
        check(live.getArrivalMillis() == now + 120_000L, "and the arrival is now plus the time to go");
        RouteFigures totals = f.choose(null, 4059, 518, now - 60_000L, now);
        check(totals != null && totals.getMetres() == 4059.0 && totals.getSeconds() == 518, "no live figures: the totals");
        check(totals.getArrivalMillis() == now - 60_000L + 518_000L, "arriving the estimate after the route came back");
        check(f.choose(null, 4059, 518, -1L, now).getArrivalMillis() == null, "an unseen finish time: no arrival");
        check(f.choose(null, 4059, 518, now - 600_000L, now).getArrivalMillis() == null, "a spent estimate: no arrival");
        check(f.choose(null, null, null, now, now) == null, "no route, no live figures: nothing");
        RouteFigures clamped = f.choose(new Pair<>(-3.0, -5), null, null, -1L, now);
        check(clamped.getMetres() == 0.0 && clamped.getSeconds() == 0 && clamped.getArrivalMillis() == now, "never negative");
    }

    private static List<SetupItem> items(boolean folder, boolean wanted, boolean access, boolean location, int pins,
            boolean notifications) {
        return SETUP.items(folder, wanted, access, location, pins, notifications);
    }

    /** Everything else in place, and P10's two weather parameters as given. */
    private static List<SetupItem> weather(boolean location, boolean on, boolean permission) {
        return SETUP.items(true, true, true, location, 1, true, on, permission);
    }

    private static void setupChecklist() {
        check(items(true, true, true, true, 1, true).isEmpty(), "everything in place is Ready");
        check(items(false, true, false, false, 0, false).equals(List.of(
                SetupItem.NO_PINS, SetupItem.NO_OSMAND_MAPS, SetupItem.NOTIFICATION_ACCESS,
                SetupItem.LOCATION, SetupItem.SESSION_NOTIFICATIONS)), "everything missing: trust first, optional last");
        check(items(false, true, true, true, 1, true).equals(List.of(SetupItem.NO_OSMAND_MAPS)),
                "no maps folder is the one item: the map and routes read nothing else");
        check(items(true, false, false, true, 1, true).isEmpty(), "access is only missing when something wants it");
        // P10 (docs/dashboard.md, "Weather"): only while Show weather is on, after location.
        check(weather(true, true, false).equals(List.of(SetupItem.WEATHER_PERMISSION)),
                "weather on without Breezy's permission is the one item");
        check(weather(true, true, true).isEmpty(), "weather on with the permission is Ready");
        check(weather(true, false, false).isEmpty(), "weather off adds nothing, permission or not");
        check(weather(true, false, true).isEmpty(), "weather off with the permission adds nothing either");
        check(weather(false, true, false).equals(List.of(SetupItem.WEATHER_PERMISSION, SetupItem.LOCATION)),
                "it comes before the optional location");
        check(SETUP.items(false, true, false, false, 0, false, true, false).equals(List.of(
                SetupItem.NO_PINS, SetupItem.NO_OSMAND_MAPS, SetupItem.NOTIFICATION_ACCESS,
                SetupItem.WEATHER_PERMISSION, SetupItem.LOCATION, SetupItem.SESSION_NOTIFICATIONS)),
                "everything missing with weather on, in order");
        // Declining location or the session notification still leaves Setup Ready.
        for (SetupItem item : SetupItem.values()) {
            boolean optional = item == SetupItem.LOCATION || item == SetupItem.SESSION_NOTIFICATIONS;
            check(item.getOptional() == optional, item + (optional ? " is optional" : " is required"));
        }
        List<SetupItem> declined = items(true, true, true, false, 1, false);
        check(declined.size() == 2 && declined.stream().allMatch(SetupItem::getOptional),
                "only optional items left");
        check(SetupItem.WEATHER_PERMISSION.getTitle().equals("Weather permission not granted")
                && SetupItem.WEATHER_PERMISSION.getFix().equals("Grant"), "the documented words and one Grant button");
        check(SetupItem.NO_PINS.getTitle().equals("No car trusted yet") && SetupItem.NO_PINS.getDetail()
                .equals("Plug the phone into the car's USB port, then tap Trust and connect."), "trust is asked for in these words");
        check(SetupItem.LOCATION.getDetail()
                .equals("Routes start from the car's position. Allowed, the phone's own position works too."),
                "and location in these");
        check(SETUP.notificationAccessWanted(true, false, false, false), "media info wants it");
        check(SETUP.notificationAccessWanted(false, true, false, false), "dashboard notifications want it");
        check(SETUP.notificationAccessWanted(false, false, true, false), "call controls without the grant want it");
        check(!SETUP.notificationAccessWanted(false, false, true, true), "call controls with the grant do not");
        check(!SETUP.notificationAccessWanted(false, false, false, false), "nothing on wants nothing");
        for (SetupItem item : SetupItem.values()) {
            check(!item.getTitle().isEmpty() && !item.getDetail().isEmpty() && !item.getFix().isEmpty(),
                    item + " has a title, a detail and one fixing button");
        }
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
