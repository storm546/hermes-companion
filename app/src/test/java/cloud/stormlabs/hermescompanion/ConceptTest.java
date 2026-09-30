package cloud.stormlabs.hermescompanion;

import static org.junit.Assert.*;
import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

public class ConceptTest {
    @Test public void unknownOrMissingIdIsGraphite() {
        assertSame(Concept.GRAPHITE, Concept.byId(null));
        assertSame(Concept.GRAPHITE, Concept.byId(""));
        assertSame(Concept.GRAPHITE, Concept.byId("neon"));
        for (Concept c : Concept.ALL) assertSame(c, Concept.byId(c.id));
    }

    @Test public void graphiteKeepsTheOriginalLook() {
        Concept g = Concept.GRAPHITE;
        assertEquals(0xff101214, g.bg); assertEquals(0xfff1f3f5, g.text); assertEquals(0xff5a9cf4, g.blue);
        assertEquals(1f, g.radius, 0); assertEquals(1f, g.density, 0); assertEquals(1f, g.type, 0);
        assertEquals(Concept.Chat.BUBBLES, g.chat); assertFalse(g.light); assertFalse(g.mono);
    }

    @Test public void conceptsDifferInColourAndLayout() {
        Set<String> ids = new HashSet<>();
        for (Concept c : Concept.ALL) {
            assertTrue(ids.add(c.id));
            if (c == Concept.GRAPHITE) continue;
            assertNotEquals(c.id, Concept.GRAPHITE.bg, c.bg);
            boolean layout = c.chat != Concept.GRAPHITE.chat || c.radius != 1f || c.density != 1f || c.type != 1f || c.mono;
            assertTrue(c.id, layout);
        }
        assertEquals(Concept.Chat.FLAT, Concept.PAPER.chat);
        assertEquals(Concept.Chat.CONSOLE, Concept.TERMINAL.chat);
        assertTrue(Concept.TERMINAL.mono); assertEquals(0f, Concept.TERMINAL.radius, 0);
        assertEquals(0xff000000, Concept.MIDNIGHT.bg);
        assertTrue(Concept.MIDNIGHT.density < 1f && Concept.MIDNIGHT.radius < 1f);
    }

    @Test public void lightnessMatchesTheBackground() {
        for (Concept c : Concept.ALL) {
            assertEquals(c.id, c.light, luminance(c.bg) > .5);
            assertTrue(c.id + " text contrast", contrast(c.text, c.bg) >= 7);
            assertTrue(c.id + " sub contrast", contrast(c.sub, c.surface) >= 4.5);
            assertTrue(c.id + " faint contrast", contrast(c.faint, c.bg) >= 3);
        }
    }

    @Test public void storeMapsIdsAndFallsBack() {
        SettingsStore store = new SettingsStore(NotificationOriginTest.preferences());
        assertEquals("graphite", store.uiConcept());
        store.uiConcept("paper");
        assertEquals("paper", store.uiConcept());
        store.uiConcept("bogus");
        assertEquals("graphite", store.uiConcept());
    }

    private static double luminance(int c) {
        double[] v = {(c >> 16) & 255, (c >> 8) & 255, c & 255};
        for (int i = 0; i < 3; i++) { double s = v[i] / 255; v[i] = s <= .03928 ? s / 12.92 : Math.pow((s + .055) / 1.055, 2.4); }
        return .2126 * v[0] + .7152 * v[1] + .0722 * v[2];
    }

    private static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + .05) / (Math.min(x, y) + .05);
    }
}
