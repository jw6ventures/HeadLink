// Part of the host-JVM stand-in for the android.graphics classes the dashboard draws with
// (DashboardTextTest). Only what the drawing calls is here.
package android.graphics;

/**
 * A paint that measures text with Roboto's advances, the platform's sans-serif, so what fits
 * here is what fits on a phone to within a pixel or two.
 */
public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1;

    /** Fill or outline. */
    public enum Style { FILL, STROKE }

    /** Line ends. */
    public enum Cap { BUTT, ROUND }

    /** Line corners. */
    public enum Join { MITER, ROUND }

    /** Which end of the text the given x is. */
    public enum Align { LEFT, CENTER, RIGHT }

    /** Thousandths of an em for the characters from the space to the tilde. */
    private static final int[] REGULAR = {
        248, 257, 320, 616, 562, 732, 622, 174, 342, 348, 431, 567, 196, 276, 263, 412, 562, 562, 562,
        562, 562, 562, 562, 562, 562, 562, 242, 211, 508, 549, 522, 472, 898, 652, 623, 651, 656, 568,
        553, 681, 713, 272, 552, 627, 538, 873, 713, 688, 631, 688, 616, 593, 597, 648, 636, 887, 627,
        601, 599, 265, 410, 265, 418, 451, 309, 544, 561, 523, 564, 530, 347, 561, 551, 243, 239, 507,
        243, 876, 552, 570, 561, 568, 338, 516, 327, 551, 484, 751, 496, 473, 496, 338, 244, 338, 680,
    };
    private static final int[] BOLD = {
        249, 272, 321, 596, 574, 738, 656, 162, 351, 353, 453, 546, 244, 388, 291, 374, 574, 574, 574,
        574, 574, 574, 574, 574, 574, 574, 282, 262, 509, 572, 517, 498, 895, 673, 638, 654, 650, 562,
        548, 681, 707, 292, 559, 635, 542, 876, 706, 690, 645, 690, 638, 615, 619, 658, 654, 875, 635,
        618, 606, 278, 422, 278, 437, 446, 331, 536, 563, 521, 563, 541, 358, 571, 560, 265, 260, 534,
        265, 866, 560, 565, 563, 565, 365, 514, 338, 560, 505, 735, 509, 502, 509, 330, 253, 330, 648,
    };

    /** For the few characters outside ASCII the dashboard writes, the widest of them. */
    private static final int OTHER = 780;
    private static final int MONOSPACED = 600;

    private Style style = Style.FILL;
    private Cap cap = Cap.BUTT;
    private Join join = Join.MITER;
    private Align align = Align.LEFT;
    private Typeface typeface = Typeface.DEFAULT;
    private Xfermode xfermode;
    private float textSize = 12;
    private float strokeWidth;
    private int color = Color.BLACK;

    public Paint() { }

    public Paint(int flags) { }

    public float measureText(String text) { return measureText(text, 0, text.length()); }

    public float measureText(String text, int start, int end) {
        int width = 0;
        for (int i = start; i < end; i++) width += advance(text.charAt(i));
        return width * textSize / 1000f;
    }

    private int advance(char c) {
        if (typeface == Typeface.MONOSPACE) return MONOSPACED;
        if (c == '\u00b7' || c == '\u00b0') return 390;
        if (c < ' ' || c > '~') return OTHER;
        return (typeface == Typeface.DEFAULT_BOLD ? BOLD : REGULAR)[c - ' '];
    }

    public int breakText(String text, boolean forwards, float room, float[] measured) {
        if (!forwards || measured != null) throw new UnsupportedOperationException();
        int count = 0;
        while (count < text.length() && measureText(text, 0, count + 1) <= room) count++;
        return count;
    }

    public float getTextSize() { return textSize; }

    public void setTextSize(float size) { textSize = size; }

    public Typeface getTypeface() { return typeface; }

    public Typeface setTypeface(Typeface face) { return typeface = face; }

    public Align getTextAlign() { return align; }

    public void setTextAlign(Align value) { align = value; }

    public Style getStyle() { return style; }

    public void setStyle(Style value) { style = value; }

    public Cap getStrokeCap() { return cap; }

    public void setStrokeCap(Cap value) { cap = value; }

    public Join getStrokeJoin() { return join; }

    public void setStrokeJoin(Join value) { join = value; }

    public float getStrokeWidth() { return strokeWidth; }

    public void setStrokeWidth(float width) { strokeWidth = width; }

    public int getColor() { return color; }

    public void setColor(int value) { color = value; }

    public int getAlpha() { return color >>> 24; }

    public void setAlpha(int alpha) { color = color & 0xFFFFFF | alpha << 24; }

    public Xfermode getXfermode() { return xfermode; }

    public Xfermode setXfermode(Xfermode mode) { return xfermode = mode; }

    public void setFilterBitmap(boolean filter) { }
}
