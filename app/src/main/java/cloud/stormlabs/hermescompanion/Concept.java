package cloud.stormlabs.hermescompanion;

/**
 * A switchable UI concept: palette plus the layout tokens that differ between concepts.
 * Pure data so the tables can be unit-tested; Ui copies the active one into its fields.
 */
public final class Concept {
    public enum Chat { BUBBLES, FLAT, CONSOLE }

    public final String id, name, blurb;
    public final int bg, bar, surface, raised, line, text, sub, faint;
    public final int blue, blueDark, green, amber, red;
    /** Links, inline code, code-block fill and text, and the user's message fill (top/bottom) and meta line. */
    public final int link, code, codeBg, codeText, mineTop, mineBottom, mineMeta;
    public final boolean light, mono;
    /** Multipliers for corner radii, paddings and type size. */
    public final float radius, density, type;
    public final Chat chat;

    private Concept(String id, String name, String blurb, int[] p, boolean light, boolean mono,
                    float radius, float density, float type, Chat chat) {
        this.id = id; this.name = name; this.blurb = blurb;
        bg = p[0]; bar = p[1]; surface = p[2]; raised = p[3]; line = p[4]; text = p[5]; sub = p[6]; faint = p[7];
        blue = p[8]; blueDark = p[9]; green = p[10]; amber = p[11]; red = p[12];
        link = p[13]; code = p[14]; codeBg = p[15]; codeText = p[16]; mineTop = p[17]; mineBottom = p[18]; mineMeta = p[19];
        this.light = light; this.mono = mono; this.radius = radius; this.density = density; this.type = type; this.chat = chat;
    }

    public static final Concept GRAPHITE = new Concept("graphite", "Graphite",
            "Dark graphite, blue accent, rounded chat bubbles",
            new int[]{0xff101214, 0xff171a1e, 0xff1d2126, 0xff252a31, 0xff30363f, 0xfff1f3f5, 0xffa1a9b4, 0xff8590a0,
                    0xff5a9cf4, 0xff23578f, 0xff38c992, 0xffe7b24c, 0xffed6b72,
                    0xff8cc0ff, 0xffffd28a, 0xff0c0e11, 0xffdfe6ee, 0xff4a7ae8, 0xff3b61c2, 0xff9dc7f3},
            false, false, 1f, 1f, 1f, Chat.BUBBLES);

    public static final Concept PAPER = new Concept("paper", "Paper",
            "Light and roomy, larger type, flat full-width chat",
            new int[]{0xfff7f4ee, 0xfffbf9f5, 0xffffffff, 0xffefeae1, 0xffdcd5c9, 0xff1f1d1a, 0xff57524b, 0xff736d64,
                    0xff2f6fd6, 0xff2a5fb8, 0xff1f8a5b, 0xff9a6200, 0xffc7353e,
                    0xff2f6fd6, 0xff9a4f00, 0xfff0ece4, 0xff2b2925, 0xffe9e3d8, 0xffe9e3d8, 0xff736d64},
            true, false, 1f, 1.2f, 1.1f, Chat.FLAT);

    public static final Concept MIDNIGHT = new Concept("midnight", "Midnight",
            "Pure black for OLED, teal accent, compact and square",
            new int[]{0xff000000, 0xff000000, 0xff0e0f10, 0xff17191b, 0xff2a2d31, 0xffffffff, 0xffc2c7cd, 0xff979ea8,
                    0xff19a89a, 0xff0f5c55, 0xff4ade80, 0xfffacc15, 0xffff5c66,
                    0xff5eead4, 0xfffacc15, 0xff0a0a0a, 0xffe8e8e8, 0xff0f766e, 0xff0f766e, 0xffa7f3d0},
            false, false, .35f, .8f, 1f, Chat.BUBBLES);

    public static final Concept TERMINAL = new Concept("terminal", "Terminal",
            "Monospace console, green and amber on black, no corners",
            new int[]{0xff050805, 0xff0a0f0a, 0xff0c140c, 0xff132013, 0xff1f3a1f, 0xff9dfca4, 0xff66c46e, 0xff55a05c,
                    0xffffb000, 0xff5c4000, 0xff39ff6a, 0xffffb000, 0xffff5f56,
                    0xffffc84a, 0xffffb000, 0xff000000, 0xff9dfca4, 0xff0c140c, 0xff0c140c, 0xff55a05c},
            false, true, 0f, .8f, .95f, Chat.CONSOLE);

    public static final Concept[] ALL = {GRAPHITE, PAPER, MIDNIGHT, TERMINAL};

    /** Stored id → concept; anything unknown (or missing) is the default. */
    public static Concept byId(String id) {
        for (Concept c : ALL) if (c.id.equals(id)) return c;
        return GRAPHITE;
    }
}
