// Part of the host-JVM stand-in for the android.graphics classes the dashboard draws with
// (DashboardTextTest). Only what the drawing calls is here.
package android.graphics;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Keeps the text drawn on it, the filled plates around it and the strokes beside it, in order. What a later plate or
 * the map pane's clearing covers is dropped, as it cannot be seen. Moving the canvas is only
 * allowed while no text is drawn, and there is no scaling, which would change a text's size.
 */
public class Canvas {
    /** A text as drawn: its size, and the box its own letters fill, cut to the clip. */
    public record Text(String text, float size, float left, float top, float right, float bottom, boolean clipped) { }

    /** A filled rectangle, rounded or not. */
    public record Plate(float left, float top, float right, float bottom) {
        public boolean holds(float x, float y) { return x >= left && x < right && y >= top && y < bottom; }
    }

    private static final float DESCENT = 0.21f;

    public final List<Text> texts = new ArrayList<>();
    public final List<Plate> plates = new ArrayList<>();
    /** The box of every line and ring drawn, its stroke's width included. */
    public final List<Plate> strokes = new ArrayList<>();
    private final Deque<Object[]> saved = new ArrayDeque<>();
    private RectF clip;
    private boolean moved;

    public Canvas() { }

    public Canvas(Bitmap bitmap) { }

    public void drawText(String text, float x, float baseline, Paint paint) {
        if (moved) throw new IllegalStateException("text on a moved canvas");
        if (text.isEmpty()) return;
        float width = paint.measureText(text);
        float left = switch (paint.getTextAlign()) {
            case LEFT -> x;
            case CENTER -> x - width / 2;
            case RIGHT -> x - width;
        };
        float size = paint.getTextSize();
        float top = baseline - ascent(text) * size;
        float bottom = baseline + (text.chars().anyMatch(c -> "gjpqy,;()Q".indexOf(c) >= 0) ? DESCENT : 0.01f) * size;
        if (clip == null) {
            texts.add(new Text(text, size, left, top, left + width, bottom, false));
        } else if (left < clip.right && left + width > clip.left && top < clip.bottom && bottom > clip.top) {
            texts.add(new Text(text, size, Math.max(left, clip.left), Math.max(top, clip.top),
                Math.min(left + width, clip.right), Math.min(bottom, clip.bottom), true));
        }
    }

    /** Roboto's: a tall letter, a capital or a digit, or neither. */
    private static float ascent(String text) {
        if (text.chars().anyMatch(c -> "bdfhkl()'\"|".indexOf(c) >= 0)) return 0.745f;
        return text.chars().anyMatch(c -> c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' || c == 't' || c == 'i') ? 0.715f : 0.54f;
    }

    private void fill(float left, float top, float right, float bottom, Paint paint) {
        if (moved || paint.getStyle() != Paint.Style.FILL || right <= left || bottom <= top) return;
        boolean clears = paint.getXfermode() != null;
        if (!clears && paint.getAlpha() < 255) return;
        Plate plate = new Plate(left, top, right, bottom);
        texts.removeIf(t -> t.left >= left - 0.5f && t.right <= right + 0.5f && t.top >= top - 0.5f && t.bottom <= bottom + 0.5f);
        plates.removeIf(p -> p.left >= left && p.right <= right && p.top >= top && p.bottom <= bottom);
        strokes.removeIf(p -> p.left >= left && p.right <= right && p.top >= top && p.bottom <= bottom);
        plates.add(plate);
    }

    public void drawRect(float left, float top, float right, float bottom, Paint paint) { fill(left, top, right, bottom, paint); }

    public void drawRoundRect(float left, float top, float right, float bottom, float rx, float ry, Paint paint) {
        fill(left, top, right, bottom, paint);
    }

    public void drawRoundRect(RectF box, float rx, float ry, Paint paint) { fill(box.left, box.top, box.right, box.bottom, paint); }

    public void drawColor(int color, PorterDuff.Mode mode) { }

    public void drawCircle(float x, float y, float radius, Paint paint) {
        if (moved || paint.getStyle() != Paint.Style.STROKE) return;
        float reach = radius + paint.getStrokeWidth() / 2;
        strokes.add(new Plate(x - reach, y - reach, x + reach, y + reach));
    }

    public void drawLine(float x1, float y1, float x2, float y2, Paint paint) {
        if (moved) return;
        float half = paint.getStrokeWidth() / 2;
        strokes.add(new Plate(Math.min(x1, x2) - half, Math.min(y1, y2) - half, Math.max(x1, x2) + half, Math.max(y1, y2) + half));
    }

    public void drawPath(Path path, Paint paint) { }

    public void drawArc(RectF box, float start, float sweep, boolean wedge, Paint paint) { }

    public void drawArc(float left, float top, float right, float bottom, float start, float sweep, boolean wedge, Paint paint) { }

    public void drawBitmap(Bitmap bitmap, float left, float top, Paint paint) { }

    public void drawBitmap(Bitmap bitmap, Rect from, RectF to, Paint paint) { }

    public int save() {
        saved.push(new Object[] {clip, moved});
        return saved.size();
    }

    public void restore() {
        Object[] state = saved.pop();
        clip = (RectF) state[0];
        moved = (Boolean) state[1];
    }

    public boolean clipRect(RectF box) {
        clip = clip == null ? box : new RectF(Math.max(clip.left, box.left), Math.max(clip.top, box.top),
            Math.min(clip.right, box.right), Math.min(clip.bottom, box.bottom));
        return clip.right > clip.left && clip.bottom > clip.top;
    }

    public void translate(float x, float y) { moved = true; }

    public void rotate(float degrees) { moved = true; }
}
