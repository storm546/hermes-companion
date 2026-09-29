package cloud.stormlabs.hermescompanion;

import java.util.List;
import java.util.Locale;

/** Plain screen data, shared by accessibility formatting and target lookup. */
final class ScreenNodes {
    static final int LIMIT = 6000;
    static final class Node {
        final String text, description, id;
        final boolean clickable, editable, password;
        Node(String text, String description, String id, boolean clickable, boolean editable, boolean password) {
            this.text = clean(text); this.description = clean(description); this.id = shortId(id);
            this.clickable = clickable; this.editable = editable; this.password = password;
        }
    }

    static String format(String pkg, List<Node> nodes) {
        StringBuilder out = new StringBuilder("App: ").append(clean(pkg)).append('\n');
        for (Node n : nodes) {
            if (out.length() >= LIMIT) break;
            if (n.text.isEmpty() && n.description.isEmpty() && n.id.isEmpty() && !n.editable) continue;
            StringBuilder line = new StringBuilder("- ");
            if (!n.text.isEmpty() && !n.password) line.append("text=").append(n.text);
            if (!n.description.isEmpty() && !n.password) line.append(line.length() > 2 ? " " : "").append("desc=").append(n.description);
            if (!n.id.isEmpty()) line.append(line.length() > 2 ? " " : "").append("id=").append(n.id);
            if (n.clickable) line.append(" clickable");
            if (n.editable) line.append(" editable");
            if (n.password) line.append(" password");
            line.append('\n');
            out.append(line, 0, Math.min(line.length(), LIMIT - out.length()));
        }
        return out.toString();
    }

    static boolean matches(Node n, String target) {
        String q = clean(target).toLowerCase(Locale.ROOT);
        return !q.isEmpty() && (q.equals(n.text.toLowerCase(Locale.ROOT))
                || q.equals(n.description.toLowerCase(Locale.ROOT)) || q.equals(n.id.toLowerCase(Locale.ROOT)));
    }

    static boolean canType(Node n) { return n.editable; }

    /** An actionable element captured for the Jev fast-step table: plain data, on-screen bounds
     *  from the same snapshot the id/target lookup uses (no Android dependency, testable). */
    static final class Element {
        final String id, text, description, viewId, className;
        final boolean clickable, editable, scrollable;
        final int left, top, right, bottom;
        Element(String id, String text, String description, String viewId, String className,
                boolean clickable, boolean editable, boolean scrollable, int left, int top, int right, int bottom) {
            this.id = id; this.text = clean(text); this.description = clean(description);
            this.viewId = shortId(viewId); this.className = shortClass(clean(className));
            this.clickable = clickable; this.editable = editable; this.scrollable = scrollable;
            this.left = left; this.top = top; this.right = right; this.bottom = bottom;
        }

        /** One line for Jev's "target" choice criteria and the state's element table. */
        String describe() {
            StringBuilder b = new StringBuilder();
            if (!text.isEmpty()) b.append("text=").append(text);
            if (!description.isEmpty()) b.append(b.length() > 0 ? " " : "").append("desc=").append(description);
            if (!viewId.isEmpty()) b.append(b.length() > 0 ? " " : "").append("id=").append(viewId);
            if (!className.isEmpty()) b.append(b.length() > 0 ? " " : "").append("class=").append(className);
            if (clickable) b.append(" clickable");
            if (editable) b.append(" editable");
            if (scrollable) b.append(" scrollable");
            return b.length() == 0 ? "(unlabeled)" : b.toString().trim();
        }
    }

    private static String shortClass(String className) {
        int dot = className.lastIndexOf('.');
        return dot < 0 ? className : className.substring(dot + 1);
    }

    private static String shortId(String id) {
        String value = clean(id);
        int slash = value.lastIndexOf('/');
        return slash < 0 ? value : value.substring(slash + 1);
    }

    private static String clean(String value) {
        String cleaned = value == null ? "" : value.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        return cleaned.length() > 180 ? cleaned.substring(0, 180) + "…" : cleaned;
    }
}
