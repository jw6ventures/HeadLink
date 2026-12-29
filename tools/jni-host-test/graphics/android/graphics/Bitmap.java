// Part of the host-JVM stand-in for the android.graphics classes the dashboard draws with
// (DashboardTextTest). Only what the drawing calls is here.
package android.graphics;

/** A size and no pixels. */
public class Bitmap {
    /** The pixel formats the drawing asks for. */
    public enum Config { ARGB_8888 }

    private final int width;
    private final int height;

    private Bitmap(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public static Bitmap createBitmap(int width, int height, Config config) { return new Bitmap(width, height); }

    public int getWidth() { return width; }

    public int getHeight() { return height; }

    public boolean isRecycled() { return false; }
}
