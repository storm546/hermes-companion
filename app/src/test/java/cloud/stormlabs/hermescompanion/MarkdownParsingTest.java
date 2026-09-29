package cloud.stormlabs.hermescompanion;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class MarkdownParsingTest {
    @Test public void fencesWithAndWithoutLanguageAndStreamingEnd() {
        List<Markdown.Block> blocks = Markdown.parse("```java\nint x = 1;\n```\n~~~\nplain\n~~~\n```\npartial");
        assertEquals(3, blocks.size());
        assertEquals(Markdown.Kind.CODE, blocks.get(0).kind);
        assertEquals("java", blocks.get(0).extra);
        assertEquals("int x = 1;", blocks.get(0).text);
        assertEquals("", blocks.get(1).extra);
        assertEquals("plain", blocks.get(1).text);
        assertEquals("", blocks.get(2).extra);
        assertEquals("partial", blocks.get(2).text);
    }

    @Test public void inlineCodeKeepsMarkupLiteral() {
        Markdown.Inline in = Markdown.inline("`a*b_c` and *yes*");
        assertEquals("a*b_c and yes", in.text);
        assertEquals(2, in.spans.size());
        assertEquals(Markdown.Style.CODE, in.spans.get(0).style);
        assertEquals("a*b_c", in.text.substring(in.spans.get(0).start, in.spans.get(0).end));
        assertEquals(Markdown.Style.ITALIC, in.spans.get(1).style);
    }

    @Test public void nestedAndNumberedListsKeepDepthAndNumbers() {
        List<Markdown.Block> blocks = Markdown.parse("- outer\n  - child\n    2. second\n10) tenth");
        assertEquals(4, blocks.size());
        assertEquals(Markdown.Kind.BULLET, blocks.get(0).kind);
        assertEquals(0, blocks.get(0).level);
        assertEquals(1, blocks.get(1).level);
        assertEquals(Markdown.Kind.ORDERED, blocks.get(2).kind);
        assertEquals(2, blocks.get(2).level);
        assertEquals("2", blocks.get(2).extra);
        assertEquals("10", blocks.get(3).extra);
        assertEquals(0, blocks.get(3).level);
    }

    @Test public void tableAlignmentRaggedRowsAndCodePipes() {
        List<Markdown.Block> blocks = Markdown.parse("| Name | Value | Note |\n|:---|---:|:---:|\n| one | `a|b` | yes |\n| two | short |");
        assertEquals(1, blocks.size());
        assertEquals(Markdown.Kind.TABLE, blocks.get(0).kind);
        List<String[]> rows = Markdown.tableRows(blocks.get(0).text);
        assertEquals(3, rows.size());
        assertArrayEquals(new String[]{"Name", "Value", "Note"}, rows.get(0));
        assertArrayEquals(new String[]{"one", "`a|b`", "yes"}, rows.get(1));
        assertArrayEquals(new String[]{"two", "short"}, rows.get(2));
    }

    @Test public void headingsAndBlockquotes() {
        List<Markdown.Block> blocks = Markdown.parse("# Top\n### Detail ###\n> first\n> second\nAfter");
        assertEquals(4, blocks.size());
        assertEquals(Markdown.Kind.HEADING, blocks.get(0).kind);
        assertEquals(1, blocks.get(0).level);
        assertEquals("Detail", blocks.get(1).text);
        assertEquals(3, blocks.get(1).level);
        assertEquals(Markdown.Kind.QUOTE, blocks.get(2).kind);
        assertEquals("first\nsecond", blocks.get(2).text);
        assertEquals("After", blocks.get(3).text);
    }

    @Test public void linkUrlCanContainParentheses() {
        Markdown.Inline in = Markdown.inline("[Article](https://example.com/wiki/Foo_(bar)) next");
        assertEquals("Article next", in.text);
        assertEquals(1, in.spans.size());
        assertEquals(Markdown.Style.LINK, in.spans.get(0).style);
        assertEquals("https://example.com/wiki/Foo_(bar)", in.spans.get(0).url);
    }

    @Test(timeout = 5000) public void veryLongLineStaysWhole() {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < 50000; i++) line.append('x');
        String source = line.toString();
        List<Markdown.Block> blocks = Markdown.parse(source);
        assertEquals(1, blocks.size());
        assertEquals(source, blocks.get(0).text);
        Markdown.Inline in = Markdown.inline(source);
        assertEquals(source, in.text);
        assertTrue(in.spans.isEmpty());
    }
}
