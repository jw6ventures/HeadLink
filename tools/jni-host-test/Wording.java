import com.jw6ventures.headlink.DashboardWord;
import com.jw6ventures.headlink.DashboardWords;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * The app's English for the host tests, read from the same `res/values` XML the app is built
 * from, so no test keeps a copy of it. {@link #WORDS} is the dashboard's table; run from the
 * repository's root, as tools/jni-host-test.sh does.
 */
final class Wording {
    static final String FILE = "strings_dashboard.xml";

    /** The dashboard's wording as the app has it. */
    static final DashboardWords WORDS = table(strings(FILE));

    private Wording() {
    }

    /** The resource that holds a key's text, by the naming rule DashboardResources.kt follows. */
    static String resource(DashboardWord word) {
        return "dashboard_" + word.name().toLowerCase(Locale.ROOT);
    }

    /** A table from {@code strings}, by resource name; it throws when one is missing. */
    static DashboardWords table(Map<String, String> strings) {
        return new DashboardWords(word -> strings.get(resource(word)));
    }

    /** The strings of one `res/values` file by name, in its order, unescaped as Android does. */
    static Map<String, String> strings(String file) {
        try {
            NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new File("app/src/main/res/values", file)).getElementsByTagName("string");
            Map<String, String> strings = new LinkedHashMap<>();
            for (int i = 0; i < nodes.getLength(); i++) {
                Element string = (Element) nodes.item(i);
                String name = string.getAttribute("name");
                if (strings.put(name, unescape(string.getTextContent())) != null) throw new IllegalStateException("twice: " + name);
            }
            return strings;
        } catch (Exception e) {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }

    /**
     * Android's own reading of a string resource: whitespace runs as one space, none at the
     * ends, quotes keeping what is between them, and the backslash escapes.
     */
    static String unescape(String text) {
        StringBuilder out = new StringBuilder();
        boolean quoted = false;
        boolean space = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!quoted && (c == ' ' || c == '\n' || c == '\t' || c == '\r')) {
                space = out.length() > 0;
                continue;
            }
            if (space) out.append(' ');
            space = false;
            if (c == '"') {
                quoted = !quoted;
            } else if (c == '\\' && i + 1 < text.length()) {
                char escaped = text.charAt(++i);
                switch (escaped) {
                    case 'n' -> out.append('\n');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        out.append((char) Integer.parseInt(text.substring(i + 1, i + 5), 16));
                        i += 4;
                    }
                    default -> out.append(escaped);
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
