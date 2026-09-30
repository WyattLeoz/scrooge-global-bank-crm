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
 */
public final class MeetingBriefHtmlRenderer {

    private MeetingBriefHtmlRenderer() {
    }

    public static String toHtml(String title, String body) {
        StringBuilder html = new StringBuilder();
        html.append("<html><head><meta charset=\"utf-8\"><style>")
                .append("body{font-family:sans-serif;margin:2cm;}h1{font-size:20px;}h2{font-size:16px;margin-top:1.2em;}")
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
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
