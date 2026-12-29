// Part of the host-JVM stand-in for the android.graphics classes the dashboard draws with
// (DashboardTextTest). Only what the drawing calls is here.
package android.graphics;

/** Four numbers. */
public class RectF {
    public float left, top, right, bottom;

    public RectF(float left, float top, float right, float bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    public final float width() { return right - left; }

    public final float height() { return bottom - top; }
}
