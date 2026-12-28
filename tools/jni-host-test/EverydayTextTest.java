// Text shared with reports and the event log, as Home, Settings and the toasts say it: the
// technical terms replaced, and codes, categories and everything else left alone.
import com.jw6ventures.headlink.AutoStart;
import com.jw6ventures.headlink.EverydayText;

public final class EverydayTextTest {
    private static int passed;

    public static void main(String[] args) {
        wirelessReasons();
        nativeErrors();
        importMessages();
        leftAlone();
        System.out.println("jni-host-test: ok " + passed + " everyday text checks");
    }

    private static void wirelessReasons() {
        says("the head unit's Wi-Fi was lost", "the car's Wi-Fi was lost");
        says("the head unit's Wi-Fi security mode 9 is not supported", "the car's Wi-Fi security mode 9 is not supported");
        says("TCP to the head unit failed", "TCP to the car failed");
        says("the source identity is not ready", "the phone certificate is not ready");
        says(AutoStart.IDENTITY_EXPIRED.getReason(),
                "the phone certificate has expired and the setting that allows it is off");
        says("the projection service did not start", "the connection service did not start");
        says("identity_expired", "certificate_expired");
        says("identity_not_ready", "certificate_not_ready");
    }

    private static void nativeErrors() {
        String file = "/data/user/0/com.jw6ventures.headlink/files/identity/source-identity.pem: ";
        says(file + "identity certificate is not yet valid; it starts on Jan 1 00:00:00 2027 GMT",
                "certificate is not yet valid; it starts on Jan 1 00:00:00 2027 GMT");
        says(file + "identity certificate does not match its private key", "certificate does not match its private key");
        says(file + "identity chain is not in verified leaf-to-issuer order",
                "certificate chain is not in verified leaf-to-issuer order");
        says(file + "identity key is not RSA-2048 (Id(6), 1024 bits)", "certificate key is not RSA-2048 (Id(6), 1024 bits)");
        says("encrypted identity PEM is unsupported", "encrypted certificate PEM is unsupported");
        says("/data/user/0/com.jw6ventures.headlink/files/identity: No space left on device", "No space left on device");
    }

    private static void importMessages() {
        says("identity must contain 1\u201365536 bytes", "certificate must contain 1\u201365536 bytes");
        says("cannot open identity", "cannot open certificate");
        says("The identity expired on 15 Dec 2026", "The certificate expired on 15 Dec 2026");
        says("Use an identity. An identity", "Use a certificate. A certificate");
        says("Vehicles and head units", "Cars and cars");
    }

    private static void leftAlone() {
        for (String same : new String[] {"session ended: PROJECTION_COMPLETE", "session ended: PEER_SHUTDOWN", "session_started",
                "source_identity_expired=true", "source-identity.pem", "requestNetwork threw java.io.IOException: identity/a.pem",
                "the car's Bluetooth is not connected", ""}) {
            says(same, same);
        }
    }

    private static void says(String technical, String everyday) {
        String shown = EverydayText.INSTANCE.of(technical);
        if (!everyday.equals(shown)) throw new AssertionError("\"" + technical + "\" is shown as \"" + shown + "\"");
        passed++;
    }
}
