package cloud.stormlabs.hermescompanion;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Very small markdown-to-text conversions. Neither of these is a real parser: they exist so a
 * streamed assistant reply reads well as spoken text and displays without literal `**`/`#`
 * clutter in the places that don't want a full MarkdownView.
 */
public final class Markdown {
    private Markdown() {}

    private static final Pattern FENCE = Pattern.compile("```[a-zA-Z0-9]*\\n?([\\s\\S]*?)```");
    private static final Pattern INLINE_CODE = Pattern.compile("`([^`]*)`");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)\\]\\(([^)]*)\\)");
    private static final Pattern HEADING = Pattern.compile("(?m)^#{1,6}\\s*");
    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*]+)\\*\\*|__([^_]+)__");
    private static final Pattern ITALIC = Pattern.compile("(?<!\\*)\\*([^*]+)\\*(?!\\*)|(?<!_)_([^_]+)_(?!_)");
    private static final Pattern BULLET = Pattern.compile("(?m)^\\s*[-*+]\\s+");
    private static final Pattern NUMBERED = Pattern.compile("(?m)^\\s*\\d+\\.\\s+");
    private static final Pattern BLOCKQUOTE = Pattern.compile("(?m)^>\\s?");
    private static final Pattern HR = Pattern.compile("(?m)^\\s*(-{3,}|\\*{3,}|_{3,})\\s*$");

    /** Strip markdown syntax for plain on-screen display (no bold/italic spans). */
    public static String plain(String md) {
        if (md == null) return "";
        String s = md;
        s = FENCE.matcher(s).replaceAll("$1");
        s = INLINE_CODE.matcher(s).replaceAll("$1");
        s = LINK.matcher(s).replaceAll("$1");
        s = HEADING.matcher(s).replaceAll("");
        s = replaceGroup(BOLD, s);
        s = replaceGroup(ITALIC, s);
        s = BULLET.matcher(s).replaceAll("• ");
        s = BLOCKQUOTE.matcher(s).replaceAll("");
        s = HR.matcher(s).replaceAll("");
        return s.trim();
    }

    /** Replaces every match with whichever of its two capture groups is non-null (the two alt syntaxes of bold/italic). */
    private static String replaceGroup(Pattern p, String s) {
        Matcher m = p.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String g = m.group(1) != null ? m.group(1) : (m.group(2) != null ? m.group(2) : "");
            m.appendReplacement(out, Matcher.quoteReplacement(g));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Text-to-speech friendly rendering: markdown syntax removed, code read as a short aside. */
    public static String speakable(String md) {
        if (md == null || md.isEmpty()) return "";
        String s = md;
        Matcher fence = FENCE.matcher(s);
        StringBuffer withoutFences = new StringBuffer();
        while (fence.find()) {
            String code = fence.group(1) == null ? "" : fence.group(1).trim();
            String repl = code.length() > 160 ? "a block of code" : "code: " + code.replace('\n', ' ');
            fence.appendReplacement(withoutFences, Matcher.quoteReplacement(repl));
        }
        fence.appendTail(withoutFences);
        s = withoutFences.toString();
        s = INLINE_CODE.matcher(s).replaceAll("$1");
        s = LINK.matcher(s).replaceAll("$1");
        s = HEADING.matcher(s).replaceAll("");
        s = replaceGroup(BOLD, s);
        s = replaceGroup(ITALIC, s);
        s = NUMBERED.matcher(s).replaceAll("");
        s = BULLET.matcher(s).replaceAll("");
        s = BLOCKQUOTE.matcher(s).replaceAll("");
        s = HR.matcher(s).replaceAll(". ");
        s = s.replace("`", "").replace("*", "").replace("#", "").replace("_", " ");
        s = s.replaceAll("\\n{2,}", ". ").replace('\n', ' ').replaceAll("\\s{2,}", " ");
        return s.trim();
    }
}
