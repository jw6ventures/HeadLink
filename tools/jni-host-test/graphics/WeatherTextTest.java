// The weather view at the smallest text sizes (docs/dashboard.md, "Minimum text size"), drawn as
// DashboardTextTest draws the rest. The lines the floor raises find their room without taking it from
// the temperature, which is at the size it had before there was a floor: `designedTemperature` is that
// design, written out here on its own. Also the header's battery figure, whose room is as tight.
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import java.util.List;
import java.util.Map;
import com.jw6ventures.headlink.Arrangement;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.MediaForm;
import com.jw6ventures.headlink.TextFloor;
import com.jw6ventures.headlink.TileView;
import com.jw6ventures.headlink.WeatherPanel;
import com.jw6ventures.headlink.WeatherStrip;

public final class WeatherTextTest {
    private static int passed = 0;

    /** A view to draw: with an alert's strip or not, with rain due or not, and with no hours known. */
    private enum Sky {
        DRY(false, false, true), RAIN(false, true, true), ALERT(true, false, true), ALERT_AND_RAIN(true, true, true), NO_HOURS(false, false, false);

        final boolean strip, rain, hours;

        Sky(boolean strip, boolean rain, boolean hours) {
            this.strip = strip;
            this.rain = rain;
            this.hours = hours;
        }

        WeatherPanel view(String place) {
            return DrawnFrames.weather(strip ? new WeatherStrip(null, "Flood Watch") : null, strip ? null : "Partly cloudy", rain, place, hours);
        }
    }

    private static final String SHORT = "Waco · 40 min ago", LONG = "old · 62 km away · Pflugerville · 4 h ago";

    public static void main(String[] args) {
        for (int[] size : PaneLayoutTest.SIZES) {
            for (Arrangement arrangement : PaneLayoutTest.arrangements()) {
                if (!arrangement.shows(TileView.WEATHER) || arrangement.getExpanded() != null || arrangement.getCallPopup() || arrangement.getKeypad()
                    || arrangement.getVoicePanel()) continue;
                DashboardLayout bare = new DashboardLayout(size[0], size[1], size[2], size[3], true).arranged(arrangement);
                for (TextFloor floor : TextFloor.values()) {
                    DashboardLayout l = bare.withTextFloor(floor);
                    for (Sky sky : Sky.values()) {
                        for (String place : List.of(SHORT, LONG)) {
                            String at = size[2] + "x" + size[3] + " " + floor + " " + sky + " \"" + place + "\" " + arrangement + ": ";
                            view(l, floor, sky, place, size[3], at);
                        }
                    }
                }
            }
        }
        check(passed > 10_000, "the tile is in the arrangements: " + passed);
        System.out.println("jni-host-test: ok " + passed + " weather text checks");
    }

    private static void view(DashboardLayout l, TextFloor floor, Sky sky, String place, int height, String at) {
        Canvas canvas = DrawnFrames.draw(l, DrawnFrames.with(DrawnFrames.snapshot(l, DrawnFrames.Content.ORDINARY), Map.of("weatherView", sky.view(place))));
        DashboardTextTest.everyTextIsReadable(canvas, (float) height / floor.getShare(), at);
        Box box = l.getWeatherContent();
        List<String> texts = canvas.texts.stream().filter(t -> t.top() >= box.getY() && t.left() >= box.getX() - 1 && t.right() <= box.getRight() + 1).map(Canvas.Text::text).toList();
        check(canvas.texts.stream().anyMatch(t -> t.text().equals("100%") && t.top() < l.getHeader()), at + "the battery's 100% is whole");
        float wanted = designedTemperature(l, sky, place);
        if (wanted >= (float) height / floor.getShare()) {
            check(canvas.texts.stream().anyMatch(t -> t.text().equals("104°F") && Math.abs(t.size() - wanted) < 0.02f), at + "the temperature is not at " + wanted + ": " + canvas.texts);
        }
        if (!sky.hours || tooShortForHours(l, sky)) return;
        // A column too narrow for an hour has always cut it to "1…".
        check(texts.stream().anyMatch(t -> t.startsWith("1") && !t.equals("104°F")), at + "no hours in " + texts);
        boolean detail = texts.stream().anyMatch(t -> t.startsWith("Feels"));
        if (floor == TextFloor.STANDARD) check(detail, at + "the feels-like line went in " + texts);
        // Beside a strip of media the tile is shorter, and may have no room for the rain either.
        if (l.getArrangement().getMedia() == MediaForm.STRIP) return;
        if (floor == TextFloor.LARGE && place.equals(SHORT)) check(detail, at + "the feels-like line went in " + texts);
        if (floor == TextFloor.LARGER && place.equals(SHORT)) check(!detail, at + "the feels-like line gives way in " + texts);
        if (!sky.strip) check(texts.contains("Partly cloudy"), at + "no condition in " + texts);
        if (sky.rain) check(texts.contains("100%"), at + "no rain in " + texts);
    }

    private static boolean tooShortForHours(DashboardLayout l, Sky sky) { return sky.hours && l.getWeatherContent().getHeight() < l.getTileLineHeight() * 3.6f; }

    /** The temperature's size where no text has a least one. */
    private static float designedTemperature(DashboardLayout l, Sky sky, String place) {
        Box box = l.getWeatherContent();
        boolean tooShort = tooShortForHours(l, sky);
        float h = tooShort ? box.getHeight() * 1.6f : box.getHeight();
        float row = tooShort ? 0 : sky.hours && sky.rain ? 0.36f : 0.3f;
        float placeAt = h * 0.08f, measured = width(place, placeAt, Typeface.DEFAULT), room = box.getWidth();
        float placeHeight = placeAt * (measured <= room ? 1.3f : measured * 0.85f <= room ? 1.3f * 0.85f : 2.5f);
        float now = box.getHeight() - placeHeight - h * (0.02f + row + 0.03f) - (sky.strip ? 1 : 2) * h * 0.085f * 1.2f - (sky.strip ? h * 0.145f : 0);
        now = Math.max(0, Math.min(now, h * 0.34f));
        float size = now * 0.78f, wide = width("104°F", size, Typeface.DEFAULT_BOLD), left = room - now - l.getMargin();
        return wide > left ? size * left / wide * 0.97f : size;
    }

    private static float width(String text, float size, Typeface typeface) {
        Paint paint = new Paint();
        paint.setTypeface(typeface);
        paint.setTextSize(size);
        return paint.measureText(text);
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        passed++;
    }
}
