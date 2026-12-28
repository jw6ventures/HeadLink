// Whether the source identity may be used now, on a desktop JVM: the state every start is
// gated on (Connect, plug-in, wireless and lab), as the clock passes the identity's expiry
// while the app runs. JniContractTest covers the same class over real native reports; the
// buttons, dialogs and the lab intent need a phone.
import java.time.Instant;
import java.time.ZoneOffset;
import com.jw6ventures.headlink.AutoStart;
import com.jw6ventures.headlink.EverydayText;
import com.jw6ventures.headlink.IdentityImport;
import com.jw6ventures.headlink.SourceIdentity;
import com.jw6ventures.headlink.Stage;
import com.jw6ventures.headlink.StatusText;
import com.jw6ventures.headlink.WirelessAutoStart;

public final class SourceIdentityTest {
    private static final long NOT_AFTER = Instant.parse("2026-12-15T12:00:00Z").getEpochSecond();
    private static final long BEFORE = NOT_AFTER * 1000;
    private static final long AFTER = (NOT_AFTER + 1) * 1000;
    private static final String LOADED = "identity_created=false\nsource_identity_fingerprint_sha256=" + "ab".repeat(32)
            + "\nsource_identity_expired=false\nsource_identity_not_after_unix=" + NOT_AFTER
            + "\ntls_self_test=pass version=TLSv1.2\n";
    private static final String REFUSED = "identity_error=identity certificate expired on Dec 15 12:00:00 2026 GMT\n"
            + "identity_error_kind=expired\nsource_identity_expired=true\nsource_identity_not_after_unix=" + NOT_AFTER + "\n";
    private static int passed;

    public static void main(String[] args) {
        expiresWhileRunning();
        theCallersPolicyDecides();
        otherStates();
        reportLines();
        System.out.println("jni-host-test: ok " + passed + " source identity checks");
    }

    private static void expiresWhileRunning() {
        SourceIdentity off = new SourceIdentity(LOADED, false);
        SourceIdentity on = new SourceIdentity(LOADED, true);
        check(off.state(BEFORE) == AutoStart.Identity.READY && !off.expired(BEFORE), "valid through its last second");
        check(off.state(AFTER) == AutoStart.Identity.EXPIRED, "loaded while valid, then expired: refused without a restart");
        check(on.state(AFTER) == AutoStart.Identity.READY && on.expired(AFTER), "allowed: ready, and known to be expired");
        check(AutoStart.Companion.decide(Stage.IDLE, true, AutoStart.Attached.MATCH, 1, true, off.state(AFTER))
                == AutoStart.IDENTITY_EXPIRED, "a plug-in then starts nothing and says why");
        check(WirelessAutoStart.Companion.decide(Stage.IDLE, false, false, true, 1, true, off.state(AFTER))
                == WirelessAutoStart.IDENTITY_EXPIRED, "nor does a wireless auto-start");
        check(AutoStart.Companion.decide(Stage.IDLE, true, AutoStart.Attached.MATCH, 1, true, on.state(AFTER))
                == AutoStart.START, "allowed, a plug-in starts");
        check("15 Dec 2026".equals(off.expiryDate(ZoneOffset.UTC)), "the date: " + off.expiryDate(ZoneOffset.UTC));
    }

    private static void theCallersPolicyDecides() {
        for (boolean saved : new boolean[] {false, true}) {
            for (String report : new String[] {LOADED, REFUSED}) {
                SourceIdentity identity = new SourceIdentity(report, saved);
                check(identity.state(AFTER, false) == AutoStart.Identity.EXPIRED,
                        "a lab run without its extra is refused, setting " + saved);
                check(identity.state(AFTER, true) == AutoStart.Identity.READY,
                        "and with it goes ahead, setting " + saved);
            }
        }
    }

    private static void otherStates() {
        check(new SourceIdentity("", true).state(AFTER) == AutoStart.Identity.LOADING, "no report yet");
        for (String kind : new String[] {"not_yet_valid", "other"}) {
            SourceIdentity bad = new SourceIdentity("identity_error=no\nidentity_error_kind=" + kind + "\n", true);
            check(bad.state(AFTER, true) == AutoStart.Identity.FAILED && !bad.expired(AFTER), kind + " is never allowed");
        }
        SourceIdentity untested = new SourceIdentity(LOADED.replace("=pass", "=fail"), true);
        check(untested.state(BEFORE) == AutoStart.Identity.FAILED && untested.state(AFTER) == AutoStart.Identity.FAILED,
                "a failed self-test is a failure, expired or not");
        String why = IdentityImport.INSTANCE.refusal(untested, AFTER);
        check(why.equals("identity validation failed: tls_self_test=fail version=TLSv1.2"),
                "an import refused for that says so, not that it expired: " + why);
        check(IdentityImport.INSTANCE.refusal(new SourceIdentity(REFUSED, false), AFTER)
                .contains("turn on Allow an expired identity"), "one refused as expired is logged as before");
        String shown = EverydayText.INSTANCE.of(IdentityImport.INSTANCE.refusal(new SourceIdentity(REFUSED, false), AFTER));
        check(shown.startsWith("The certificate expired on ") && shown.endsWith("turn on " + StatusText.ALLOW_EXPIRED),
                "and shown pointing to the setting by its name: " + shown);
    }

    private static void reportLines() {
        SourceIdentity identity = new SourceIdentity(LOADED, false);
        check(identity.reportLines(BEFORE).equals(LOADED.trim()), "the report as loaded");
        check(identity.reportLines(AFTER).equals(LOADED.trim().replace("expired=false", "expired=true")),
                "expiry as of now, and nothing else changed");
        check(new SourceIdentity("", false).reportLines(BEFORE).equals("identity=-"), "nothing loaded");
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
