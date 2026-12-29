// Part of the host-JVM stand-in for the android.graphics classes the dashboard draws with
// (DashboardTextTest). Only what the drawing calls is here.
package android.graphics;

/** Four whole numbers. */
public class Rect {
    public int left, top, right, bottom;

    public Rect(int left, int top, int right, int bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }
}
