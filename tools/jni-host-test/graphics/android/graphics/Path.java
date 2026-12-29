// Part of the host-JVM stand-in for the android.graphics classes the dashboard draws with
// (DashboardTextTest). Only what the drawing calls is here.
package android.graphics;

/** Shapes are not recorded: no text is drawn with one. */
public class Path {
    public void moveTo(float x, float y) { }

    public void lineTo(float x, float y) { }

    public void quadTo(float x1, float y1, float x2, float y2) { }

    public void cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) { }

    public void arcTo(RectF oval, float start, float sweep) { }

    public void close() { }
}
