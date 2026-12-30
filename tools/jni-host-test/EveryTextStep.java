import java.util.Arrays;
import java.util.List;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.TextFloor;

/** Layouts at every step of the minimum text size, for the tests of where the dashboard puts things: no step moves them. */
final class EveryTextStep {
    private EveryTextStep() { }

    static List<DashboardLayout> of(DashboardLayout... layouts) {
        return Arrays.stream(layouts).flatMap(l -> Arrays.stream(TextFloor.values()).map(l::withTextFloor)).toList();
    }
}
