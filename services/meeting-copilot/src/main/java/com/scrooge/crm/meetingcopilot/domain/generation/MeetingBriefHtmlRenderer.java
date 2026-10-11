package com.scrooge.crm.meetingcopilot.domain.generation;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts the bounded Markdown subset the chat prompt template instructs
 * the model to use for a meeting brief - {@code ##} headers and {@code -}
 * bullet lines, nothing else - into HTML for PDF export. Not a general
 * Markdown parser: anything outside that subset (the model's plain prose) is
 * escaped and wrapped in a paragraph, never interpreted as markup.
 *
 * <p>Pure and deterministic: no I/O, no Spring, same input always yields the
 * same output.
 *
 * <p><b>The output must be well-formed XML</b> (every tag closed, e.g. {@code <meta/>}): the PDF engine parses
 * it as XML, so a single unclosed tag fails every export. The "DejaVu Sans" family is the font bundled with the
 * PDF adapter; it can draw characters such as arrows that the engine's built-in fonts replace with '#'.
 */
public final class MeetingBriefHtmlRenderer {

    private MeetingBriefHtmlRenderer() {
    }

    public static String toHtml(String title, String body) {
        StringBuilder html = new StringBuilder();
        html.append("<html><head><meta charset=\"utf-8\"/><style>")
                .append("body{font-family:'DejaVu Sans',sans-serif;margin:2cm;}h1{font-size:20px;}h2{font-size:16px;margin-top:1.2em;}")
                .append("</style></head><body>");
        html.append("<h1>").append(escape(title)).append("</h1>");

        List<String> pendingListItems = new ArrayList<>();
        for (String line : body.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("## ")) {
                closeList(html, pendingListItems);
                html.append("<h2>").append(escape(trimmed.substring(3))).append("</h2>");
            } else if (trimmed.startsWith("- ")) {
                pendingListItems.add(trimmed.substring(2));
            } else if (trimmed.isEmpty()) {
                closeList(html, pendingListItems);
            } else {
                closeList(html, pendingListItems);
                html.append("<p>").append(escape(trimmed)).append("</p>");
            }
        }
        closeList(html, pendingListItems);

        html.append("</body></html>");
        return html.toString();
    }

    private static void closeList(StringBuilder html, List<String> pendingListItems) {
        if (pendingListItems.isEmpty()) {
            return;
        }
        html.append("<ul>");
        for (String item : pendingListItems) {
            html.append("<li>").append(escape(item)).append("</li>");
        }
        html.append("</ul>");
        pendingListItems.clear();
    }

    private static String escape(String text) {
        return withoutXmlInvalidCharacters(text)
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * Drops what XML 1.0 cannot carry - control characters other than tab/LF/CR, U+FFFE/U+FFFF and unpaired
     * surrogates - so a stray character in model or email text cannot make the PDF engine's XML parse (and so the
     * whole export) fail. Escaping cannot help: these are not representable even as character references.
     * Valid surrogate pairs (emoji) are kept.
     */
    private static String withoutXmlInvalidCharacters(String text) {
        StringBuilder kept = new StringBuilder(text.length());
        text.codePoints().filter(MeetingBriefHtmlRenderer::isXmlCharacter).forEach(kept::appendCodePoint);
        return kept.toString();
    }

    /** {@code codePoints()} yields a lone surrogate as its own code point, which falls outside every range below. */
    private static boolean isXmlCharacter(int codePoint) {
        return codePoint == 0x9 || codePoint == 0xA || codePoint == 0xD
                || (codePoint >= 0x20 && codePoint <= 0xD7FF)
                || (codePoint >= 0xE000 && codePoint <= 0xFFFD)
                || (codePoint >= 0x10000 && codePoint <= 0x10FFFF);
    }
}
